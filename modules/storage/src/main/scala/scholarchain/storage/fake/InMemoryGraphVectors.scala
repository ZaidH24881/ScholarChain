package scholarchain.storage.fake

import java.nio.charset.StandardCharsets
import scala.collection.mutable
import scholarchain.storage.*

/**
 * In-memory S3 Vectors with the semantics the loader and search rely on: 1 to 500 vectors per put
 * and no duplicate keys in one call (S1, S3), the index dimension, NaN, Infinity, and (cosine) zero
 * vectors refused (S4), keys of 1 to 1,024 characters (S4), filterable metadata of at most 2 KB
 * (S1), at most 100 keys per get (S1), and `QueryVectors` with the S2 filter operators. A refused
 * put is a `ValidationFailed` (the SDK's `ValidationException`, 400), and nothing of that call is
 * written.
 *
 * Unlike the real service, the fake may create indexes ([[createIndex]]), for tests only.
 * `overwriteExisting = false` makes puts of existing keys keep the old vector, to exercise the
 * loader against the unconfirmed overwrite behaviour (S7). `rejectKeys` makes any put containing
 * one of them fail validation, as a vector the service refuses would. Mutable state is confined and
 * `synchronized`; one test at a time.
 */
final class InMemoryVectorStore(var overwriteExisting: Boolean = true)
    extends VectorReader
    with VectorWriter
    with VectorCleanup:
  val faults = Faults()
  private final case class Index(
      spec: IndexDescription,
      metric: DistanceMetric,
      data: mutable.LinkedHashMap[String, (Vector[Float], Map[String, MetaValue])]
  )
  private val indexes         = mutable.Map.empty[(String, String), Index]
  private val putLog          = mutable.ArrayBuffer.empty[Int]
  private var getCount        = 0
  var rejectKeys: Set[String] = Set.empty

  def createIndex(bucket: String, spec: VectorIndexSpec): Unit = synchronized {
    indexes((bucket, spec.indexName)) = Index(
      IndexDescription(
        spec.indexName,
        spec.dataType,
        spec.dimension,
        spec.distanceMetric.wire,
        spec.nonFilterableKeys
      ),
      spec.distanceMetric,
      mutable.LinkedHashMap.empty
    )
  }

  /** Sizes of the put calls that were accepted. */
  def putSizes: Vector[Int]                               = synchronized(putLog.toVector)
  def gets: Int                                           = synchronized(getCount)
  def keys(bucket: String, index: String): Vector[String] =
    synchronized(indexes.get((bucket, index)).fold(Vector.empty)(_.data.keys.toVector))
  def stored(
      bucket: String,
      index: String,
      key: String
  ): Option[(Vector[Float], Map[String, MetaValue])] =
    synchronized(indexes.get((bucket, index)).flatMap(_.data.get(key)))

  private def invalid(msg: String) =
    StorageError.ValidationFailed(Service.S3Vectors, "ValidationException", msg)
  private def index(b: String, i: String): Either[StorageError, Index] =
    indexes
      .get((b, i))
      .toRight(StorageError.NotFound(Service.S3Vectors, "NotFoundException", s"$b/$i"))

  def getIndex(bucket: String, index: String): Either[StorageError, Option[IndexDescription]] =
    synchronized {
      faults.next("getIndex").toLeft(indexes.get((bucket, index)).map(_.spec))
    }

  def putVectors(
      bucket: String,
      index: String,
      vectors: Vector[PutVector]
  ): Either[StorageError, Unit] =
    synchronized {
      faults.next("put").toLeft(()).flatMap { _ =>
        for
          ix <- this.index(bucket, index)
          _  <- Either.cond(
            vectors.nonEmpty && vectors.size <= ServiceLimits.VectorPutMaxVectors,
            (),
            invalid(s"${vectors.size} vectors; 1 to 500 allowed")
          )
          _ <- Either.cond(
            vectors.map(_.key).distinct.size == vectors.size,
            (),
            invalid("duplicate keys")
          )
          _ <- vectors.foldLeft[Either[StorageError, Unit]](Right(())) { (acc, v) =>
            acc.flatMap { _ =>
              val filterable = v.metadata -- ix.spec.nonFilterableKeys
              val bytes      = MetaValue.json(filterable).getBytes(StandardCharsets.UTF_8).length
              if v.key.isEmpty || v.key.length > ServiceLimits.VectorMaxKeyChars then
                Left(invalid(s"key '${v.key}' length"))
              else if rejectKeys.contains(v.key) then Left(invalid(s"vectors[${v.key}] refused"))
              else if bytes > ServiceLimits.VectorMaxFilterableMetadataBytes then
                Left(invalid(s"filterable metadata of ${v.key} is $bytes bytes"))
              else VectorChecks.errors(v.data, ix.spec.dimension, ix.metric).map(invalid).toLeft(())
            }
          }
        yield
          putLog += vectors.size
          vectors.foreach(v =>
            if overwriteExisting || !ix.data.contains(v.key) then
              ix.data(v.key) = (v.data, v.metadata)
          )
      }
    }

  def getVectors(
      bucket: String,
      index: String,
      keys: Vector[String],
      returnData: Boolean,
      returnMetadata: Boolean
  ): Either[StorageError, Vector[StoredVector]] = synchronized {
    faults.next("get").toLeft(()).flatMap { _ =>
      getCount += 1
      for
        ix <- this.index(bucket, index)
        _  <- Either.cond(
          keys.nonEmpty && keys.size <= ServiceLimits.VectorGetMaxVectors,
          (),
          invalid(s"${keys.size} keys; 1 to 100 allowed")
        )
      yield keys.flatMap(k =>
        ix.data
          .get(k)
          .map((d, m) =>
            StoredVector(k, Option.when(returnData)(d), Option.when(returnMetadata)(m))
          )
      )
    }
  }

  def queryVectors(
      bucket: String,
      index: String,
      vector: Vector[Float],
      topK: Int,
      filter: Option[ujson.Value],
      returnMetadata: Boolean
  ): Either[StorageError, Vector[VectorMatch]] = synchronized {
    faults.next("query").toLeft(()).flatMap { _ =>
      for
        ix <- this.index(bucket, index)
        _  <- Either.cond(topK >= 1 && topK <= 10000, (), invalid("topK must be in [1, 10000]"))
        _  <- VectorChecks.errors(vector, ix.spec.dimension, ix.metric).map(invalid).toLeft(())
      yield ix.data.toVector
        .filter((_, v) => filter.forall(f => InMemoryVectorStore.matches(f, v._2)))
        .map((k, v) => (k, InMemoryVectorStore.distance(ix.metric, vector, v._1), v._2))
        .sortBy((k, d, _) => (d, k))
        .take(math.min(topK, ServiceLimits.VectorQueryResultsPerPage))
        .map((k, d, m) => VectorMatch(k, Some(d), Option.when(returnMetadata)(m)))
    }
  }

  def deleteVectors(
      bucket: String,
      index: String,
      keys: Vector[String]
  ): Either[StorageError, Unit] =
    synchronized(this.index(bucket, index).map(ix => keys.foreach(ix.data.remove)))

  /** Put back one stored vector without the put checks (the local stand-in's restore). */
  private[storage] def restore(
      bucket: String,
      index: String,
      key: String,
      data: Vector[Float],
      metadata: Map[String, MetaValue]
  ): Either[StorageError, Unit] =
    synchronized(this.index(bucket, index).map(ix => ix.data(key) = (data, metadata)))

  /** The description of an index, when it exists. */
  def description(bucket: String, index: String): Option[IndexDescription] =
    synchronized(indexes.get((bucket, index)).map(_.spec))

object InMemoryVectorStore:
  def distance(m: DistanceMetric, a: Vector[Float], b: Vector[Float]): Double =
    val dot = a.zip(b).map((x, y) => x.toDouble * y).sum
    m match
      case DistanceMetric.Euclidean =>
        math.sqrt(a.zip(b).map((x, y) => math.pow(x.toDouble - y, 2)).sum)
      case DistanceMetric.Cosine =>
        val na = math.sqrt(a.map(x => x.toDouble * x).sum)
        val nb = math.sqrt(b.map(x => x.toDouble * x).sum)
        1.0 - dot / (na * nb)

  /** Evaluate an S2 filter against one vector's metadata. */
  def matches(f: ujson.Value, md: Map[String, MetaValue]): Boolean =
    f.obj.forall {
      case ("$and", ujson.Arr(xs)) => xs.forall(matches(_, md))
      case ("$or", ujson.Arr(xs))  => xs.exists(matches(_, md))
      case (key, cond)             =>
        cond.obj.forall { (op, arg) =>
          val v                                 = md.get(key)
          def scalar(x: MetaValue): ujson.Value = MetaValue.toJson(x)
          def values: Vector[ujson.Value]       = v match
            case Some(MetaValue.StrList(xs)) => xs.map(ujson.Str(_))
            case Some(x)                     => Vector(scalar(x))
            case None                        => Vector.empty
          def num: Option[Double] = v.collect { case MetaValue.Integer(n) => n.toDouble }
          op match
            case "$eq"     => values.contains(arg) // $eq matches any element of a list (S2)
            case "$ne"     => !values.contains(arg)
            case "$in"     => arg.arr.exists(values.contains)
            case "$nin"    => !arg.arr.exists(values.contains)
            case "$exists" => v.isDefined == arg.bool
            case "$gt"     => num.exists(_ > arg.num)
            case "$gte"    => num.exists(_ >= arg.num)
            case "$lt"     => num.exists(_ < arg.num)
            case "$lte"    => num.exists(_ <= arg.num)
            case other     => throw IllegalArgumentException(s"unsupported operator $other")
        }
    }

/**
 * Deterministic embedder for tests (a batch [[EmbeddingPort]]): each value is derived from the
 * SHA-256 of the text, so equal texts give equal vectors (for documents and queries alike), and no
 * value is zero. `overrides` maps given texts to fixed outputs (for example NaN, a wrong dimension,
 * or zeros); `dropLast` makes the next batches return one vector too few. Records every call's
 * texts and input type; reports one token per four characters.
 */
final class DeterministicEmbedder(
    val model: EmbeddingModel,
    overrides: Map[String, Vector[Float]] = Map.empty
) extends EmbeddingPort:
  val faults                  = Faults()
  private val log             = mutable.ArrayBuffer.empty[(Vector[String], EmbeddingInputType)]
  var dropLast: Boolean       = false
  def calls: Int              = synchronized(log.size)
  def batchSizes: Vector[Int] = synchronized(log.map(_._1.size).toVector)
  def textsEmbedded: Int      = synchronized(log.map(_._1.size).sum)
  def requests: Vector[(Vector[String], EmbeddingInputType)] = synchronized(log.toVector)

  def vectorOf(text: String): Vector[Float] =
    overrides.getOrElse(
      text, {
        val d = java.security.MessageDigest
          .getInstance("SHA-256")
          .digest(text.getBytes(StandardCharsets.UTF_8))
        Vector.tabulate(model.outputDimension)(i => ((d(i % d.length) & 0xff) + 1).toFloat / 257f)
      }
    )

  def embedBatch(
      texts: Vector[String],
      inputType: EmbeddingInputType
  ): Either[StorageError, EmbeddingResult] = synchronized {
    faults.next("embed").toLeft(()).map { _ =>
      log += ((texts, inputType))
      val vs = texts.map(vectorOf)
      EmbeddingResult(
        if dropLast then vs.dropRight(1) else vs,
        Some(texts.map(t => (t.length + 3) / 4).sum.toLong)
      )
    }
  }

/** Token estimate for tests: one token per `charsPerToken` code points, at least one. */
final class CharTokenEstimator(charsPerToken: Int) extends TokenEstimator:
  val estimatorId: String               = s"chars-per-token-$charsPerToken-v1"
  def estimateTokens(text: String): Int =
    math.max(1, (text.codePointCount(0, text.length) + charsPerToken - 1) / charsPerToken)

/**
 * Neptune bulk-loader fake: records each request in order, gives load IDs `load-1`, `load-2`, ...,
 * and reports `LOAD_IN_PROGRESS` for `pollsUntilDone` status calls before `LOAD_COMPLETED`. A
 * request whose `source` contains a string in `failSources` ends `LOAD_FAILED`.
 */
final class InMemoryNeptuneLoader(pollsUntilDone: Int = 1, failSources: Set[String] = Set.empty)
    extends NeptuneBulkLoadPort:
  val faults        = Faults()
  private val reqs  = mutable.ArrayBuffer.empty[(String, NeptuneLoadRequest)]
  private val polls = mutable.Map.empty[String, Int]

  def requests: Vector[(String, NeptuneLoadRequest)] = synchronized(reqs.toVector)

  def startLoad(request: NeptuneLoadRequest): Either[StorageError, String] = synchronized {
    faults.next("start").toLeft {
      val id = s"load-${reqs.size + 1}"
      reqs += id -> request
      id
    }
  }

  def loadStatus(loadId: String): Either[StorageError, LoaderJobState] = synchronized {
    faults.next("status").toLeft(()).flatMap { _ =>
      reqs.find(_._1 == loadId) match
        case None =>
          Left(StorageError.NotFound(Service.Neptune, "BulkLoadIdNotFoundException", loadId))
        case Some((_, r)) =>
          val n = polls.getOrElse(loadId, 0) + 1
          polls(loadId) = n
          if failSources.exists(r.source.contains) then
            Right(LoaderJobState.Failed("LOAD_FAILED", "fake failure"))
          else if n > pollsUntilDone then Right(LoaderJobState.Completed)
          else Right(LoaderJobState.Pending("LOAD_IN_PROGRESS"))
    }
  }

/**
 * An in-memory property graph behind both Neptune ports, for run-scope tests. `startLoad` reads the
 * staged openCypher CSV files under the request's `source` from `objects` (as Neptune reads every
 * object under the prefix, N1) and upserts them the way `updateSingleCardinalityProperties = TRUE`
 * does: given property values replace stored ones, an empty cell leaves a property unchanged, and
 * nothing is ever deleted. A source containing a string in `failSources` ends `LOAD_FAILED` and
 * loads nothing. `execute` answers each allowlisted template from its '''parameters''' with the
 * template's meaning, including `runId = $runId` on every matched node and relationship; it does
 * not parse the query text (the golden tests pin the text). Mutable state is confined and
 * `synchronized`; one test at a time.
 */
final class InMemoryNeptuneGraph(objects: InMemoryObjectStore, failSources: Set[String] = Set.empty)
    extends NeptuneBulkLoadPort
    with OpenCypherPort:
  val faults = Faults()

  final case class Element(
      id: String,
      label: String,
      start: Option[String],
      end: Option[String],
      props: Map[String, ujson.Value]
  )

  private val nodes = mutable.LinkedHashMap.empty[String, Element]
  private val edges = mutable.LinkedHashMap.empty[String, Element]
  private val reqs  = mutable.ArrayBuffer.empty[(String, NeptuneLoadRequest)]
  private val seen  = mutable.ArrayBuffer.empty[CypherQuery]

  def requests: Vector[(String, NeptuneLoadRequest)] = synchronized(reqs.toVector)
  def queries: Vector[CypherQuery]                   = synchronized(seen.toVector)
  def node(id: String): Option[Element]              = synchronized(nodes.get(id))
  def edge(id: String): Option[Element]              = synchronized(edges.get(id))

  def startLoad(request: NeptuneLoadRequest): Either[StorageError, String] = synchronized {
    faults.next("start").toLeft(()).flatMap { _ =>
      val id = s"load-${reqs.size + 1}"
      reqs += id -> request
      if failSources.exists(request.source.contains) then Right(id)
      else load(request.source).map(_ => id)
    }
  }

  def loadStatus(loadId: String): Either[StorageError, LoaderJobState] = synchronized {
    faults.next("status").toLeft(()).flatMap { _ =>
      reqs.find(_._1 == loadId) match
        case None =>
          Left(StorageError.NotFound(Service.Neptune, "BulkLoadIdNotFoundException", loadId))
        case Some((_, r)) =>
          if failSources.exists(r.source.contains) then
            Right(LoaderJobState.Failed("LOAD_FAILED", "fake failure"))
          else Right(LoaderJobState.Completed)
    }
  }

  private def typed(t: String, f: CsvField): Option[ujson.Value] =
    if f.value.isEmpty && !f.quoted then None
    else
      Some(t match
        case "Int" | "Long" | "Short" | "Byte" => ujson.Num(f.value.toLong.toDouble)
        case "Double" | "Float"                => ujson.Num(f.value.toDouble)
        case "Bool" | "Boolean"                => ujson.Bool(f.value.equalsIgnoreCase("true"))
        case _                                 => ujson.Str(f.value))

  private def load(source: String): Either[StorageError, Unit] =
    val rest          = source.stripPrefix("s3://")
    val (bucket, pre) = rest.splitAt(rest.indexOf('/'))
    val prefix        = pre.drop(1)
    val keys = objects.keys.collect { case (b, k) if b == bucket && k.startsWith(prefix) => k }
    keys.foldLeft[Either[StorageError, Unit]](Right(())) { (acc, k) =>
      acc.flatMap(_ =>
        objects.get(bucket, k).flatMap {
          case None    => Left(StorageError.NotFound(Service.S3, "NoSuchKey", k))
          case Some(o) =>
            Csv
              .parse(new String(o.bytes, StandardCharsets.UTF_8))
              .left
              .map((n, m) => StorageError.Invalid(s"$k line $n: $m"))
              .map(records => upsert(records))
        }
      )
    }

  private def upsert(records: Vector[CsvRecord]): Unit =
    val header = records.head.fields.map(_.value)
    records.tail.foreach { r =>
      val cells                          = header.zip(r.fields).toMap
      def sys(n: String): Option[String] = cells.get(n).map(_.value)
      val props                          = header
        .filterNot(_.startsWith(":"))
        .flatMap { h =>
          val (name, t) = h.splitAt(h.indexOf(':'))
          typed(t.drop(1), cells(h)).map(name -> _)
        }
        .toMap
      sys(":START_ID") match
        case Some(start) =>
          val id  = sys(":ID").get
          val old = edges.get(id).fold(Map.empty[String, ujson.Value])(_.props)
          edges(id) = Element(id, sys(":TYPE").get, Some(start), sys(":END_ID"), old ++ props)
        case None =>
          val id  = sys(":ID").get
          val old = nodes.get(id).fold(Map.empty[String, ujson.Value])(_.props)
          nodes(id) = Element(id, sys(":LABEL").get, None, None, old ++ props)
    }

  def execute(query: CypherQuery): Either[StorageError, Vector[ujson.Obj]] = synchronized {
    seen += query
    faults.next("execute").toLeft(answer(query))
  }

  private def answer(q: CypherQuery): Vector[ujson.Obj] =
    val ps                                    = q.parameters.value
    def s(k: String): String                  = ps(k).str
    def i(k: String): Int                     = ps(k).num.toInt
    val run                                   = s("runId")
    def inRun(e: Element)                     = e.props.get("runId").contains(ujson.Str(run))
    def p(e: Element, k: String): ujson.Value = e.props.getOrElse(k, ujson.Null)
    def num(e: Element, k: String): Double    = e.props.get(k).map(_.num).getOrElse(0.0)
    def researcher(id: String)                =
      nodes.get(id).filter(n => n.label == "Researcher" && inRun(n))
    def researcherRow(n: Element) = ujson.Obj(
      "researcherId"   -> n.id,
      "name"           -> p(n, "name"),
      "normalizedName" -> p(n, "normalizedName"),
      "mentionCount"   -> p(n, "mentionCount")
    )
    def inWindow(e: Element) =
      e.label == "COAUTHORED_WITH" && inRun(e) &&
        num(e, "startYear") == i("windowStartYear") && num(e, "endYear") == i("windowEndYear")
    def other(e: Element, id: String): Option[String] =
      if e.start.contains(id) then e.end else if e.end.contains(id) then e.start else None
    def linkRow(e: Element, c: Element) = ujson.Obj(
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
    def links(id: String): Vector[(Element, Element)] =
      researcher(id).toVector.flatMap(r =>
        edges.values.toVector
          .filter(inWindow)
          .flatMap(e => other(e, r.id).flatMap(researcher).map(e -> _))
      )
    q.template match
      case CypherTemplate.ResearcherById =>
        researcher(s("researcherId")).map(researcherRow).toVector
      case CypherTemplate.ResearchersByName =>
        nodes.values.toVector
          .filter(n =>
            n.label == "Researcher" && inRun(n) &&
              n.props.get("normalizedName").contains(ujson.Str(s("normalizedName")))
          )
          .sortBy(n => (-num(n, "mentionCount"), n.id))
          .take(i("limit"))
          .map(researcherRow)
      case CypherTemplate.CoauthorsInWindow =>
        links(s("researcherId"))
          .sortBy((e, c) => (-num(e, "weight"), -num(e, "jointPublicationCount"), c.id))
          .take(i("limit"))
          .map(linkRow)
      case CypherTemplate.CoauthorEdgeOfPair =>
        links(s("researcherA"))
          .filter((_, c) => c.id == s("researcherB"))
          .take(i("limit"))
          .map(linkRow)
      case CypherTemplate.WorksOfResearcher =>
        researcher(s("researcherId")).toVector
          .flatMap(r =>
            edges.values.toVector
              .filter(e => e.label == "AUTHORED" && inRun(e))
              .flatMap(e => other(e, r.id))
              .flatMap(nodes.get)
              .filter(w =>
                w.label == "Work" && inRun(w) &&
                  num(w, "year") >= i("windowStartYear") && num(w, "year") <= i("windowEndYear")
              )
          )
          .sortBy(w => (-num(w, "year"), w.id))
          .take(i("limit"))
          .map(w =>
            ujson.Obj(
              "workId" -> w.id,
              "title"  -> p(w, "name"),
              "year"   -> p(w, "year"),
              "doi"    -> p(w, "doi")
            )
          )
      case CypherTemplate.BoundedPath =>
        val depth =
          "\\*1\\.\\.(\\d+)\\]".r.findFirstMatchIn(q.text).map(_.group(1).toInt).getOrElse(1)
        val target = s("targetId")
        @scala.annotation.tailrec
        def bfs(
            frontier: Vector[(Vector[String], Vector[String])],
            visited: Set[String],
            hops: Int
        ): Option[(Vector[String], Vector[String])] =
          frontier.find(_._1.last == target) match
            case found @ Some(_)                           => found
            case None if hops >= depth || frontier.isEmpty => None
            case None                                      =>
              val next = frontier.flatMap { (ns, es) =>
                links(ns.last)
                  .sortBy(_._1.id)
                  .filterNot((_, c) => visited.contains(c.id))
                  .map((e, c) => (ns :+ c.id, es :+ e.props.get("coauthorEdgeId").fold("")(_.str)))
              }
              bfs(next, visited ++ next.map(_._1.last), hops + 1)
        researcher(s("sourceId")).toVector
          .flatMap(src => bfs(Vector((Vector(src.id), Vector.empty)), Set(src.id), 0))
          .filter(_._1.size > 1)
          .take(i("limit"))
          .map((ns, es) =>
            ujson.Obj(
              "researcherIds"   -> ujson.Arr.from(ns.map(ujson.Str(_))),
              "coauthorEdgeIds" -> ujson.Arr.from(es.map(ujson.Str(_))),
              "pathLength"      -> es.size
            )
          )

/** openCypher fake: records every query and answers with `rows(template)`. */
final class RecordingCypherPort(rows: Map[CypherTemplate, Vector[ujson.Obj]])
    extends OpenCypherPort:
  val faults                       = Faults()
  private val seen                 = mutable.ArrayBuffer.empty[CypherQuery]
  def queries: Vector[CypherQuery] = synchronized(seen.toVector)

  def execute(query: CypherQuery): Either[StorageError, Vector[ujson.Obj]] = synchronized {
    seen += query
    faults.next("execute").toLeft(rows.getOrElse(query.template, Vector.empty))
  }
