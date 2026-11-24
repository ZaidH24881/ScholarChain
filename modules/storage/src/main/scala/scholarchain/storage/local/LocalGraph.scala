package scholarchain.storage.local

import java.nio.charset.StandardCharsets
import scala.collection.mutable
import scala.util.control.NonFatal
import scholarchain.storage.*

// ---------------------------------------------------------------------------------------------
// LOCAL STAND-IN FOR NEPTUNE, NOT AN AWS ADAPTER (Phase 9, work order 02).
//
// An in-memory property graph behind both Neptune ports. It is loaded through the real bulk-load
// path (`NeptuneBulkLoader`: validation, staging with the run column, `updateSingleCardinality
// Properties = TRUE` upserts) and answers each allowlisted read template ([[CypherTemplate]]) with
// the meaning of its openCypher text, read from the query's parameters (and, for `bounded-path`,
// the depth rendered into the text). It never parses or runs arbitrary query text. The golden
// equivalence tests (`LocalGraphSuite`) pin the result of every template on a known graph.
// ---------------------------------------------------------------------------------------------

/** One stored node (`start` and `end` empty) or relationship. */
final case class GraphElement(
    id: String,
    label: String,
    start: Option[String],
    end: Option[String],
    props: Map[String, ujson.Value]
)

/**
 * The in-memory graph. `startLoad` reads every object under the request's `source` prefix from
 * `objects` (as Neptune reads every object under the prefix, N1), parses it as openCypher CSV, and
 * upserts it: given property values replace stored ones, an empty cell leaves a property unchanged,
 * and nothing is ever deleted (`updateSingleCardinalityProperties = TRUE`, N2). Jobs complete
 * synchronously, so `loadStatus` reports `LOAD_COMPLETED` for a submitted job.
 *
 * '''Per-query timeout.''' `execute` measures elapsed time on `clock` while it evaluates a template
 * and fails with the error the Neptune adapter reports for a query that ran out of its time budget
 * (`TimeLimitExceededException`, final, never retried) once `queryTimeoutMillis` is exceeded. The
 * value is the configured `neptune.query-timeout-ms`, the same bound the real adapter sets as the
 * request's API call timeout.
 *
 * Template semantics, and where they could differ from Neptune:
 *   - `researcher-by-id`, `researchers-by-name`, `coauthors-in-window`, `works-of-researcher`:
 *     identical filters, run scope, window bounds, `ORDER BY` (openCypher null ordering: a null
 *     sorts after every value ascending, so before every value descending), and `LIMIT`.
 *   - `coauthor-edge-of-pair`: the text has no `ORDER BY`, so with two rows Neptune may return them
 *     in another order; the reader treats two rows as an invariant failure either way.
 *   - `bounded-path`: simple paths of 1 to `depth` hops, shortest first, at most `limit`. The text
 *     orders only by length, so among paths of equal length Neptune may return another selection;
 *     this graph returns them in ascending order of their `(researcher ID, edge ID)` step sequence.
 *     Every returned path is a valid shortest-first answer of the text.
 *   - `bounded-neighbourhood`: the `coauthors-in-window` rows and the `works-of-researcher` rows of
 *     the node, each branch only when its type is in `$edgeTypes` and each cut by `$limit`;
 *     coauthor rows come before work rows. Neptune may return the two UNION ALL branches in either
 *     order; the reader groups rows by their `edgeType` column, so the order between branches does
 *     not matter.
 *
 * Mutable state is confined and `synchronized`.
 */
final class LocalNeptuneGraph(
    objects: ObjectStore,
    listPageSize: Int,
    queryTimeoutMillis: Int,
    clock: Clock
) extends NeptuneBulkLoadPort
    with OpenCypherPort:
  require(listPageSize >= 1, "listPageSize must be >= 1")
  require(queryTimeoutMillis >= 1, "queryTimeoutMillis must be >= 1")

  private val nodes = mutable.LinkedHashMap.empty[String, GraphElement]
  private val edges = mutable.LinkedHashMap.empty[String, GraphElement]
  private val adj   = mutable.HashMap.empty[String, mutable.LinkedHashSet[String]]
  private val jobs  = mutable.ArrayBuffer.empty[NeptuneLoadRequest]
  private val seen  = mutable.ArrayBuffer.empty[CypherQuery]

  def node(id: String): Option[GraphElement] = synchronized(nodes.get(id))
  def edge(id: String): Option[GraphElement] = synchronized(edges.get(id))
  def queries: Vector[CypherQuery]           = synchronized(seen.toVector)

  /** Element count per node label and relationship type. */
  def counts: Map[String, Int] = synchronized {
    (nodes.values ++ edges.values).groupBy(_.label).view.mapValues(_.size).toMap
  }

  def startLoad(request: NeptuneLoadRequest): Either[StorageError, String] = synchronized {
    loadSource(request.source).map { _ =>
      jobs += request
      s"load-${jobs.size}"
    }
  }

  def loadStatus(loadId: String): Either[StorageError, LoaderJobState] = synchronized {
    val n = loadId.stripPrefix("load-").toIntOption
    if n.exists(i => i >= 1 && i <= jobs.size) then Right(LoaderJobState.Completed)
    else Left(StorageError.NotFound(Service.Neptune, "BulkLoadIdNotFoundException", loadId))
  }

  /** Upsert every object under an `s3://bucket/prefix` source. */
  private[storage] def loadSource(source: String): Either[StorageError, Unit] = synchronized {
    val rest = Option(source).getOrElse("").stripPrefix("s3://")
    val cut  = rest.indexOf('/')
    if !source.startsWith("s3://") || cut < 1 then
      Left(StorageError.Invalid(s"source '$source' is not an s3:// prefix"))
    else
      val bucket = rest.take(cut)
      val prefix = rest.drop(cut + 1)
      @scala.annotation.tailrec
      def keys(token: Option[String], acc: Vector[String]): Either[StorageError, Vector[String]] =
        objects.list(bucket, prefix, token, listPageSize) match
          case Left(e)     => Left(e)
          case Right(page) =>
            page.next match
              case None    => Right(acc ++ page.keys)
              case Some(t) => keys(Some(t), acc ++ page.keys)
      keys(None, Vector.empty).flatMap(
        _.foldLeft[Either[StorageError, Unit]](Right(())) { (acc, k) =>
          acc.flatMap(_ =>
            objects.get(bucket, k).flatMap {
              case None    => Left(StorageError.NotFound(Service.S3, "NoSuchKey", k))
              case Some(o) =>
                Csv
                  .parse(new String(o.bytes, StandardCharsets.UTF_8))
                  .left
                  .map((n, m) => StorageError.Invalid(s"$k line $n: $m"))
                  .flatMap(records => upsert(k, records))
            }
          )
        }
      )
  }

  private def typed(t: String, f: CsvField): Option[ujson.Value] =
    if f.value.isEmpty && !f.quoted then None
    else
      Some(t match
        case "Int" | "Long" | "Short" | "Byte" => ujson.Num(f.value.toLong.toDouble)
        case "Double" | "Float"                => ujson.Num(f.value.toDouble)
        case "Bool" | "Boolean"                => ujson.Bool(f.value.equalsIgnoreCase("true"))
        case _                                 => ujson.Str(f.value))

  private def upsert(key: String, records: Vector[CsvRecord]): Either[StorageError, Unit] =
    if records.isEmpty then Right(())
    else
      try
        val header = records.head.fields.map(_.value)
        val props  = header.zipWithIndex.filterNot(_._1.startsWith(":")).map { (h, i) =>
          val cut = h.indexOf(':')
          (h.take(cut), h.drop(cut + 1), i)
        }
        def at(name: String): Int              = header.indexOf(name)
        val (iId, iLabel, iStart, iEnd, iType) =
          (at(":ID"), at(":LABEL"), at(":START_ID"), at(":END_ID"), at(":TYPE"))
        records.tail.foreach { r =>
          val f           = r.fields
          def sys(i: Int) = Option.when(i >= 0)(f(i).value)
          val values      = props.flatMap((n, t, i) => typed(t, f(i)).map(n -> _)).toMap
          val id          = sys(iId).get
          sys(iStart) match
            case Some(start) =>
              val end = sys(iEnd).get
              val old = edges.get(id)
              old.foreach { e =>
                e.start.foreach(adj.get(_).foreach(_ -= id))
                e.end.foreach(adj.get(_).foreach(_ -= id))
              }
              edges(id) = GraphElement(
                id,
                sys(iType).get,
                Some(start),
                Some(end),
                old.fold(Map.empty[String, ujson.Value])(_.props) ++ values
              )
              adj.getOrElseUpdate(start, mutable.LinkedHashSet.empty) += id
              adj.getOrElseUpdate(end, mutable.LinkedHashSet.empty) += id
            case None =>
              val old = nodes.get(id).fold(Map.empty[String, ujson.Value])(_.props)
              nodes(id) = GraphElement(id, sys(iLabel).get, None, None, old ++ values)
        }
        Right(())
      catch case NonFatal(e) => Left(StorageError.Invalid(s"$key does not load: $e"))

  // ---- queries --------------------------------------------------------------------------------

  private final class TimeLimit(val elapsed: Long) extends Exception(null, null, false, false)

  def execute(query: CypherQuery): Either[StorageError, Vector[ujson.Obj]] = synchronized {
    seen += query
    val start         = clock.nowMillis()
    def check(): Unit =
      val elapsed = clock.nowMillis() - start
      if elapsed > queryTimeoutMillis then throw TimeLimit(elapsed)
    try Right(answer(query, () => check()))
    catch
      case t: TimeLimit =>
        Left(
          ErrorClassifier.neptune(
            500,
            "TimeLimitExceededException",
            s"${query.template.name} ran ${t.elapsed} ms; neptune.query-timeout-ms is $queryTimeoutMillis"
          )
        )
      case NonFatal(e) =>
        Left(ErrorClassifier.neptune(400, "MalformedQueryException", s"${query.template.name}: $e"))
  }

  /** openCypher ascending order of numbers: a null sorts after every value. */
  private def asc(a: Option[Double], b: Option[Double]): Int = (a, b) match
    case (None, None)       => 0
    case (None, _)          => 1
    case (_, None)          => -1
    case (Some(x), Some(y)) => java.lang.Double.compare(x, y)

  private def answer(q: CypherQuery, check: () => Unit): Vector[ujson.Obj] =
    val ps                                     = q.parameters.value
    def s(k: String): String                   = ps(k).str
    def i(k: String): Int                      = ps(k).num.toInt
    val run                                    = s("runId")
    def inRun(e: GraphElement)                 = e.props.get("runId").contains(ujson.Str(run))
    def p(e: GraphElement, k: String)          = e.props.getOrElse(k, ujson.Null)
    def num(e: GraphElement, k: String)        = e.props.get(k).collect { case ujson.Num(d) => d }
    def is(e: GraphElement, k: String, v: Int) = num(e, k).contains(v.toDouble)
    def researcher(id: String)                 =
      nodes.get(id).filter(n => n.label == NeptuneSchema.Researcher && inRun(n))
    def other(e: GraphElement, id: String): Option[String] =
      if e.start.contains(id) then e.end else if e.end.contains(id) then e.start else None

    /** Relationships of `label` in the run at `id`, with the node at their other end. */
    def incident(id: String, label: String): Vector[(GraphElement, String)] =
      adj.get(id).toVector.flatMap(_.toVector).flatMap { eid =>
        check()
        edges
          .get(eid)
          .filter(e => e.label == label && inRun(e))
          .flatMap(e => other(e, id).map(e -> _))
      }
    def inWindow(e: GraphElement) =
      is(e, "startYear", i("windowStartYear")) && is(e, "endYear", i("windowEndYear"))
    def researcherRow(n: GraphElement) = ujson.Obj(
      "researcherId"   -> n.id,
      "name"           -> p(n, "name"),
      "normalizedName" -> p(n, "normalizedName"),
      "mentionCount"   -> p(n, "mentionCount")
    )
    def linkRow(e: GraphElement, c: GraphElement) = ujson.Obj(
      "researcherId"           -> c.id,
      "name"                   -> p(c, "name"),
      "graphEdgeId"            -> e.id,
      "windowName"             -> p(e, "window"),
      "windowStartYear"        -> p(e, "startYear"),
      "windowEndYear"          -> p(e, "endYear"),
      "jointPublicationCount"  -> p(e, "jointPublicationCount"),
      "weight"                 -> p(e, "weight"),
      "firstCollaborationYear" -> p(e, "firstYear"),
      "lastCollaborationYear"  -> p(e, "lastYear"),
      "coauthorEdgeId"         -> p(e, "coauthorEdgeId")
    )
    def links(id: String): Vector[(GraphElement, GraphElement)] =
      researcher(id).toVector.flatMap(r =>
        incident(r.id, NeptuneSchema.CoauthoredWith)
          .filter((e, _) => inWindow(e))
          .flatMap((e, c) => researcher(c).map(e -> _))
      )
    // coauthors-in-window order: weight DESC (null first), count DESC (null first), ID ASC
    def strongest(id: String): Vector[(GraphElement, GraphElement)] =
      links(id).sortWith { case ((ea, ca), (eb, cb)) =>
        val w = -asc(num(ea, "weight"), num(eb, "weight"))
        val j = -asc(num(ea, "jointPublicationCount"), num(eb, "jointPublicationCount"))
        if w != 0 then w < 0 else if j != 0 then j < 0 else ca.id.compareTo(cb.id) < 0
      }
    // works-of-researcher: works of the run with a year inside the window, year DESC, ID ASC
    def worksOf(id: String): Vector[GraphElement] =
      researcher(id).toVector
        .flatMap(r => incident(r.id, "AUTHORED").flatMap((_, w) => nodes.get(w)))
        .filter(w =>
          w.label == "Work" && inRun(w) &&
            num(w, "year").exists(y => y >= i("windowStartYear") && y <= i("windowEndYear"))
        )
        .sortWith { (a, b) =>
          val y = -asc(num(a, "year"), num(b, "year"))
          if y != 0 then y < 0 else a.id.compareTo(b.id) < 0
        }
    q.template match
      case CypherTemplate.ResearcherById =>
        researcher(s("researcherId")).map(researcherRow).toVector
      case CypherTemplate.ResearchersByName =>
        nodes.values.toVector
          .filter { n =>
            check()
            n.label == NeptuneSchema.Researcher && inRun(n) &&
            n.props.get("normalizedName").contains(ujson.Str(s("normalizedName")))
          }
          .sortWith { (a, b) =>
            val c = -asc(num(a, "mentionCount"), num(b, "mentionCount"))
            if c != 0 then c < 0 else a.id.compareTo(b.id) < 0
          }
          .take(i("limit"))
          .map(researcherRow)
      case CypherTemplate.CoauthorsInWindow =>
        strongest(s("researcherId")).take(i("limit")).map(linkRow)
      case CypherTemplate.CoauthorEdgeOfPair =>
        links(s("researcherA"))
          .filter((_, c) => c.id == s("researcherB"))
          .take(i("limit"))
          .map(linkRow)
      case CypherTemplate.WorksOfResearcher =>
        worksOf(s("researcherId"))
          .take(i("limit"))
          .map(w =>
            ujson.Obj(
              "workId" -> w.id,
              "title"  -> p(w, "name"),
              "year"   -> p(w, "year"),
              "doi"    -> p(w, "doi")
            )
          )
      case CypherTemplate.BoundedNeighbourhood =>
        // the two UNION ALL branches, each gated by `$edgeTypes` and cut by its own LIMIT
        val types        = ps("edgeTypes").arr.map(_.str).toSet
        val id           = s("researcherId")
        val coauthorRows =
          if !types.contains("COAUTHORED_WITH") then Vector.empty
          else
            strongest(id).take(i("limit")).map { (e, c) =>
              ujson.Obj(
                "edgeType"               -> "COAUTHORED_WITH",
                "nodeId"                 -> c.id,
                "label"                  -> p(c, "name"),
                "year"                   -> ujson.Null,
                "doi"                    -> ujson.Null,
                "graphEdgeId"            -> e.id,
                "windowName"             -> p(e, "window"),
                "windowStartYear"        -> p(e, "startYear"),
                "windowEndYear"          -> p(e, "endYear"),
                "jointPublicationCount"  -> p(e, "jointPublicationCount"),
                "weight"                 -> p(e, "weight"),
                "firstCollaborationYear" -> p(e, "firstYear"),
                "lastCollaborationYear"  -> p(e, "lastYear"),
                "coauthorEdgeId"         -> p(e, "coauthorEdgeId")
              )
            }
        val workRows =
          if !types.contains("AUTHORED") then Vector.empty
          else
            worksOf(id).take(i("limit")).map { w =>
              ujson.Obj(
                "edgeType"               -> "AUTHORED",
                "nodeId"                 -> w.id,
                "label"                  -> p(w, "name"),
                "year"                   -> p(w, "year"),
                "doi"                    -> p(w, "doi"),
                "graphEdgeId"            -> ujson.Null,
                "windowName"             -> ujson.Null,
                "windowStartYear"        -> ujson.Null,
                "windowEndYear"          -> ujson.Null,
                "jointPublicationCount"  -> ujson.Null,
                "weight"                 -> ujson.Null,
                "firstCollaborationYear" -> ujson.Null,
                "lastCollaborationYear"  -> ujson.Null,
                "coauthorEdgeId"         -> ujson.Null
              )
            }
        coauthorRows ++ workRows
      case CypherTemplate.CountNodes =>
        Vector(ujson.Obj("elementCount" -> nodes.values.count(inRun)))
      case CypherTemplate.CountEdges =>
        Vector(ujson.Obj("elementCount" -> edges.values.count(inRun)))
      case CypherTemplate.BoundedPath =>
        val depth = LocalNeptuneGraph.depthOf(q.text)
        val limit = i("limit")
        val tgt   = s("targetId")

        /** The window's coauthor steps at a node of the run, in (node, edge) order. */
        def steps(id: String): Vector[(GraphElement, String)] =
          incident(id, NeptuneSchema.CoauthoredWith)
            .filter((e, n) => inWindow(e) && nodes.get(n).exists(inRun))
            .sortBy((e, n) => (n, e.id))
        val src = researcher(s("sourceId"))
        if src.isEmpty || researcher(tgt).isEmpty then Vector.empty
        else
          // hop distance to the target, up to `depth`, for pruning (sound: never drops a path)
          val dist  = mutable.HashMap(tgt -> 0)
          var front = Vector(tgt)
          var d     = 0
          while front.nonEmpty && d < depth do
            d += 1
            front = front.flatMap(v =>
              steps(v).map(_._2).filter(n => !dist.contains(n)).distinct.map { n =>
                dist(n) = d
                n
              }
            )
          val out = Vector.newBuilder[(Vector[String], Vector[GraphElement])]
          var got = 0
          def dfs(
              at: String,
              left: Int,
              ns: Vector[String],
              es: Vector[GraphElement],
              on: Set[String]
          ): Unit =
            val it = steps(at).iterator
            while got < limit && it.hasNext do
              check()
              val (e, n) = it.next()
              if !on.contains(n) && dist.get(n).exists(_ <= left - 1) then
                if left == 1 then
                  if n == tgt then
                    out += ((ns :+ n, es :+ e))
                    got += 1
                else if n != tgt then dfs(n, left - 1, ns :+ n, es :+ e, on + n)
          var len = 1
          while got < limit && len <= depth do
            if dist.get(src.get.id).exists(_ <= len) then
              dfs(src.get.id, len, Vector(src.get.id), Vector.empty, Set(src.get.id))
            len += 1
          out.result().map { (ns, es) =>
            def list(f: GraphElement => ujson.Value) = ujson.Arr.from(es.map(f))
            ujson.Obj(
              "researcherIds"              -> ujson.Arr.from(ns.map(ujson.Str(_))),
              "graphEdgeIds"               -> list(e => ujson.Str(e.id)),
              "coauthorEdgeIds"            -> list(p(_, "coauthorEdgeId")),
              "hopWeights"                 -> list(p(_, "weight")),
              "hopJointPublicationCounts"  -> list(p(_, "jointPublicationCount")),
              "hopFirstCollaborationYears" -> list(p(_, "firstYear")),
              "hopLastCollaborationYears"  -> list(p(_, "lastYear")),
              "pathLength"                 -> es.size
            )
          }

object LocalNeptuneGraph:
  private val Depth = "\\*1\\.\\.(\\d+)\\]".r

  /**
   * The upper bound `n` of the `*1..n` pattern, which the template renders from a checked value.
   */
  def depthOf(text: String): Int =
    Depth.findFirstMatchIn(text).map(_.group(1).toInt).getOrElse(1)
