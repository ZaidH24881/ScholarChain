package scholarchain.storage

import scholarchain.core.*

// ---------------------------------------------------------------------------------------------
// Parameterized openCypher (work order 05, item 8). The runtime reads Neptune only through the
// allowlisted read templates below. Every input value travels in the JSON `parameters` map (N5);
// the query text is a constant per template. The one structural bound openCypher cannot take as a
// parameter, the upper bound of a variable-length pattern (`*1..n`), is rendered from a validated
// integer in [1, retrieval.max-path-depth], never from caller text.
//
// Property mapping (prompt names -> exported Neptune properties of `COAUTHORED_WITH`):
//   jointPublicationCount  -> jointPublicationCount (Long)
//   firstCollaborationYear -> firstYear (Int)
//   lastCollaborationYear  -> lastYear (Int)
//   selected time window   -> window (String, the configured window name), startYear and endYear
//                             (Int, the bounds; templates filter on the bounds, as WindowKey does)
//   evidence pointer       -> coauthorEdgeId (String, the CoauthorEdge record ID; the record is in
//                             the DynamoDB coauthor-edges table, key edgeId)
// The templates return the prompt names as column aliases, so callers never see the export names.
//
// Run scope (Phase 8, work order 02): every template takes the parameter `$runId` and requires
// `runId = $runId` on every node and every relationship it matches, so elements that an earlier
// run loaded and the active run no longer has are never returned. The run comes only from a
// [[RunScope]] (the `neptune` active-run pointer); it is validated as a core run ID and travels in
// `parameters` like every other input, never in the query text.
// ---------------------------------------------------------------------------------------------

/** The allowlisted read templates. */
enum CypherTemplate(val name: String):
  case ResearcherById     extends CypherTemplate("researcher-by-id")
  case ResearchersByName  extends CypherTemplate("researchers-by-name")
  case CoauthorsInWindow  extends CypherTemplate("coauthors-in-window")
  case CoauthorEdgeOfPair extends CypherTemplate("coauthor-edge-of-pair")
  case WorksOfResearcher  extends CypherTemplate("works-of-researcher")
  case BoundedPath        extends CypherTemplate("bounded-path")

/**
 * A query built from a template. The constructor is private to `storage`, so code outside this
 * module (rag, services) cannot send arbitrary query text through [[OpenCypherPort]].
 */
final class CypherQuery private[storage] (
    val template: CypherTemplate,
    val text: String,
    val parameters: ujson.Obj
):
  /** The `parameters` JSON of the request (N5), keys in template order. */
  def parametersJson: String = ujson.write(parameters)

  override def toString: String = s"CypherQuery(${template.name}, $parametersJson)"

/**
 * Builds the template queries. `graphLimit` and `maxPathDepth` come from configuration
 * (`retrieval.graph-limit`, `retrieval.max-path-depth`); a caller may ask for less, never more.
 */
final class CypherQueries(graphLimit: Int, maxPathDepth: Int):
  require(graphLimit >= 1 && maxPathDepth >= 1, "graph bounds must be >= 1")

  /** Clauses that write, delete, or call procedures; no template contains one. */
  val WriteClauses: Vector[String] =
    Vector("CREATE", "MERGE", "SET", "DELETE", "DETACH", "REMOVE", "LOAD CSV", "CALL", "DROP")

  /** True when `text` contains none of [[WriteClauses]] as a whole word (case-insensitive). */
  def isReadOnly(text: String): Boolean =
    val upper = text.toUpperCase(java.util.Locale.ROOT)
    !WriteClauses.exists(c => ("(?s).*\\b" + c.replace(" ", "\\s+") + "\\b.*").r.matches(upper))

  val MaxNameChars: Int = 256

  private def limit(n: Int): Either[String, Int] =
    Either.cond(n >= 1 && n <= graphLimit, n, s"limit must be in [1, $graphLimit], was $n")

  private def researcher(id: String): Either[String, String] =
    Option(id).toRight("researcher ID is missing").flatMap(ResearcherId.validate)

  private def window(w: YearWindow): Either[String, YearWindow] =
    WindowKey.windowError(w).toLeft(w)

  /** Parameters are strings and integers only; each becomes one JSON value of `parameters`. */
  private def build(t: CypherTemplate, text: String, ps: (String, String | Int)*): CypherQuery =
    CypherQuery(
      t,
      text,
      ujson.Obj.from(ps.map {
        case (k, s: String) => k -> ujson.Str(s)
        case (k, i: Int)    => k -> ujson.Num(i.toDouble)
      })
    )

  /** The validated run of a `neptune` scope; a missing or foreign scope is refused. */
  private def run(scope: RunScope): Either[String, String] =
    Option(scope)
      .toRight("a run scope is required")
      .flatMap(_.runFor(RunTarget.Neptune).left.map(_.message))
      .flatMap(RunId.validate)

  def researcherById(scope: RunScope, id: String): Either[String, CypherQuery] =
    for
      run <- run(scope)
      r   <- researcher(id)
    yield build(
      CypherTemplate.ResearcherById,
      """MATCH (r:Researcher {`~id`: $researcherId})
        |WHERE r.runId = $runId
        |RETURN id(r) AS researcherId, r.name AS name, r.normalizedName AS normalizedName,
        |  r.mentionCount AS mentionCount
        |LIMIT 1""".stripMargin,
      "researcherId" -> r,
      "runId"        -> run
    )

  /** Name resolution on the exported `normalizedName` (exact match; rulings-01 item 2). */
  def researchersByName(
      scope: RunScope,
      normalizedName: String,
      n: Int
  ): Either[String, CypherQuery] =
    for
      run  <- run(scope)
      name <- Option(normalizedName)
        .filter(s => s.trim.nonEmpty && s.length <= MaxNameChars)
        .toRight(s"normalized name must be non-blank and at most $MaxNameChars characters")
      l <- limit(n)
    yield build(
      CypherTemplate.ResearchersByName,
      """MATCH (r:Researcher)
        |WHERE r.normalizedName = $normalizedName AND r.runId = $runId
        |RETURN id(r) AS researcherId, r.name AS name, r.normalizedName AS normalizedName,
        |  r.mentionCount AS mentionCount
        |ORDER BY mentionCount DESC, researcherId ASC
        |LIMIT $limit""".stripMargin,
      "normalizedName" -> name,
      "runId"          -> run,
      "limit"          -> l
    )

  def coauthorsInWindow(
      scope: RunScope,
      id: String,
      w: YearWindow,
      n: Int
  ): Either[String, CypherQuery] =
    for
      run <- run(scope)
      r   <- researcher(id)
      ww  <- window(w)
      l   <- limit(n)
    yield build(
      CypherTemplate.CoauthorsInWindow,
      """MATCH (r:Researcher {`~id`: $researcherId})-[e:COAUTHORED_WITH]-(c:Researcher)
        |WHERE r.runId = $runId AND e.runId = $runId AND c.runId = $runId
        |  AND e.startYear = $windowStartYear AND e.endYear = $windowEndYear
        |RETURN id(c) AS researcherId, c.name AS name, id(e) AS graphEdgeId, e.window AS windowName,
        |  e.startYear AS windowStartYear, e.endYear AS windowEndYear,
        |  e.jointPublicationCount AS jointPublicationCount, e.weight AS weight,
        |  e.firstYear AS firstCollaborationYear, e.lastYear AS lastCollaborationYear,
        |  e.coauthorEdgeId AS coauthorEdgeId
        |ORDER BY weight DESC, jointPublicationCount DESC, researcherId ASC
        |LIMIT $limit""".stripMargin,
      "researcherId"    -> r,
      "runId"           -> run,
      "windowStartYear" -> ww.startYear,
      "windowEndYear"   -> ww.endYear,
      "limit"           -> l
    )

  /** The coauthor edge of a pair in a window, with its evidence pointer (at most 2 rows read). */
  def coauthorEdgeOfPair(
      scope: RunScope,
      a: String,
      b: String,
      w: YearWindow
  ): Either[String, CypherQuery] =
    for
      run <- run(scope)
      p   <- ResearcherPair.of(Option(a).getOrElse(""), Option(b).getOrElse(""))
      ww  <- window(w)
    yield build(
      CypherTemplate.CoauthorEdgeOfPair,
      """MATCH (a:Researcher {`~id`: $researcherA})-[e:COAUTHORED_WITH]-(b:Researcher {`~id`: $researcherB})
        |WHERE a.runId = $runId AND e.runId = $runId AND b.runId = $runId
        |  AND e.startYear = $windowStartYear AND e.endYear = $windowEndYear
        |RETURN id(b) AS researcherId, b.name AS name, id(e) AS graphEdgeId, e.window AS windowName,
        |  e.startYear AS windowStartYear, e.endYear AS windowEndYear,
        |  e.jointPublicationCount AS jointPublicationCount, e.weight AS weight,
        |  e.firstYear AS firstCollaborationYear, e.lastYear AS lastCollaborationYear,
        |  e.coauthorEdgeId AS coauthorEdgeId
        |LIMIT $limit""".stripMargin,
      "researcherA"     -> p.a,
      "researcherB"     -> p.b,
      "runId"           -> run,
      "windowStartYear" -> ww.startYear,
      "windowEndYear"   -> ww.endYear,
      "limit"           -> 2
    )

  def worksOfResearcher(
      scope: RunScope,
      id: String,
      w: YearWindow,
      n: Int
  ): Either[String, CypherQuery] =
    for
      run <- run(scope)
      r   <- researcher(id)
      ww  <- window(w)
      l   <- limit(n)
    yield build(
      CypherTemplate.WorksOfResearcher,
      """MATCH (r:Researcher {`~id`: $researcherId})-[au:AUTHORED]-(w:Work)
        |WHERE r.runId = $runId AND au.runId = $runId AND w.runId = $runId
        |  AND w.year >= $windowStartYear AND w.year <= $windowEndYear
        |RETURN id(w) AS workId, w.name AS title, w.year AS year, w.doi AS doi
        |ORDER BY year DESC, workId ASC
        |LIMIT $limit""".stripMargin,
      "researcherId"    -> r,
      "runId"           -> run,
      "windowStartYear" -> ww.startYear,
      "windowEndYear"   -> ww.endYear,
      "limit"           -> l
    )

  /**
   * A shortest path of at most `depth` hops in one window: every hop's edge has the window's
   * bounds, and every node and edge of the path belongs to the active run. The precomputed
   * `path-results` table (DynamoDB) answers configured benchmark pairs; this template is the
   * bounded fallback for other pairs, limited by depth, `limit`, and the query timeout.
   */
  def boundedPath(
      scope: RunScope,
      a: String,
      b: String,
      w: YearWindow,
      depth: Int,
      n: Int
  ): Either[String, CypherQuery] =
    for
      run <- run(scope)
      s   <- researcher(a)
      t   <- researcher(b)
      _   <- Either.cond(s != t, (), "a path needs two different researchers")
      ww  <- window(w)
      d   <- Either.cond(
        depth >= 1 && depth <= maxPathDepth,
        depth,
        s"depth must be in [1, $maxPathDepth], was $depth"
      )
      l <- limit(n)
    yield build(
      CypherTemplate.BoundedPath,
      s"""MATCH p = (a:Researcher {`~id`: $$sourceId})-[es:COAUTHORED_WITH*1..$d]-(b:Researcher {`~id`: $$targetId})
         |WHERE ALL(e IN relationships(p) WHERE e.runId = $$runId
         |    AND e.startYear = $$windowStartYear AND e.endYear = $$windowEndYear)
         |  AND ALL(n IN nodes(p) WHERE n.runId = $$runId)
         |RETURN [n IN nodes(p) | id(n)] AS researcherIds,
         |  [e IN relationships(p) | e.coauthorEdgeId] AS coauthorEdgeIds, length(p) AS pathLength
         |ORDER BY pathLength ASC
         |LIMIT $$limit""".stripMargin,
      "sourceId"        -> s,
      "targetId"        -> t,
      "runId"           -> run,
      "windowStartYear" -> ww.startYear,
      "windowEndYear"   -> ww.endYear,
      "limit"           -> l
    )

/**
 * The runtime read port: runs one allowlisted [[CypherQuery]] (`executeOpenCypherQuery` with
 * `parameters`, N5) and returns the result rows. The runtime role holds only
 * `neptune-db:ReadDataViaQuery` (N3). A response that fails after the status line (N4) is a
 * failure, never a partial result. Single attempt per call; never throws.
 */
trait OpenCypherPort:
  def execute(query: CypherQuery): Either[StorageError, Vector[ujson.Obj]]

/** A Researcher node. */
final case class ResearcherNode(
    researcherId: String,
    name: Option[String],
    normalizedName: Option[String],
    mentionCount: Option[Long]
)

/** One `COAUTHORED_WITH` edge seen from a researcher, with the prompt's property names. */
final case class CoauthorLink(
    researcherId: String,
    name: Option[String],
    graphEdgeId: String,
    windowName: String,
    window: YearWindow,
    jointPublicationCount: Long,
    weight: Double,
    firstCollaborationYear: Int,
    lastCollaborationYear: Int,
    coauthorEdgeId: String
)

final case class WorkNode(
    workId: String,
    title: Option[String],
    year: Option[Int],
    doi: Option[String]
)

final case class GraphPath(
    researcherIds: Vector[String],
    coauthorEdgeIds: Vector[String],
    pathLength: Int
)

/**
 * Typed runtime graph reads. This is the only Neptune surface the runtime gets: the allowlisted
 * read templates, under the [[Retrier]], with results decoded strictly (a row that does not decode
 * fails the call, because a deterministic graph fact must never be guessed).
 *
 * Every call first resolves the `neptune` active-run pointer ([[ActiveRunPointers.scope]], one
 * `GetItem`); with no pointer it fails closed with `StorageError.NoActiveRun` and sends no query.
 */
final class GraphReader(
    port: OpenCypherPort,
    queries: CypherQueries,
    pointers: ActiveRunPointers,
    retrier: Retrier
):

  private def run[A](
      q: RunScope => Either[String, CypherQuery],
      decode: ujson.Obj => Either[String, A]
  ) =
    for
      scope <- pointers.scope(RunTarget.Neptune)
      query <- q(scope).left.map(StorageError.Invalid(_))
      rows  <- retrier.run(port.execute(query))
      out   <- rows.foldLeft[Either[StorageError, Vector[A]]](Right(Vector.empty))((acc, r) =>
        acc.flatMap(v =>
          decode(r).map(v :+ _).left.map(m => StorageError.Invalid(s"${query.template.name}: $m"))
        )
      )
    yield out

  def researcher(id: String): Either[StorageError, Option[ResearcherNode]] =
    run(queries.researcherById(_, id), GraphRows.researcher).map(_.headOption)

  def researchersByName(name: String, limit: Int): Either[StorageError, Vector[ResearcherNode]] =
    run(queries.researchersByName(_, name, limit), GraphRows.researcher)

  def coauthors(id: String, w: YearWindow, limit: Int): Either[StorageError, Vector[CoauthorLink]] =
    run(queries.coauthorsInWindow(_, id, w, limit), GraphRows.link)

  /** The edge of a pair, or `None`; two edges for one pair and window is an invariant failure. */
  def coauthorEdge(
      a: String,
      b: String,
      w: YearWindow
  ): Either[StorageError, Option[CoauthorLink]] =
    run(queries.coauthorEdgeOfPair(_, a, b, w), GraphRows.link).flatMap {
      case Vector()  => Right(None)
      case Vector(e) => Right(Some(e))
      case more      =>
        Left(StorageError.Invalid(s"${more.size} COAUTHORED_WITH edges for one pair and window"))
    }

  def works(id: String, w: YearWindow, limit: Int): Either[StorageError, Vector[WorkNode]] =
    run(queries.worksOfResearcher(_, id, w, limit), GraphRows.work)

  def boundedPath(
      a: String,
      b: String,
      w: YearWindow,
      depth: Int
  ): Either[StorageError, Option[GraphPath]] =
    run(queries.boundedPath(_, a, b, w, depth, 1), GraphRows.path).map(_.headOption)

/** Strict decoders of the template result rows. */
object GraphRows:
  private def str(r: ujson.Obj, k: String): Either[String, String] =
    r.value.get(k) match
      case Some(ujson.Str(s)) => Right(s)
      case other              => Left(s"'$k' must be a string, was ${other.getOrElse("missing")}")

  private def optStr(r: ujson.Obj, k: String): Either[String, Option[String]] =
    r.value.get(k) match
      case None | Some(ujson.Null) => Right(None)
      case Some(ujson.Str(s))      => Right(Some(s))
      case Some(other)             => Left(s"'$k' must be a string, was $other")

  private def long(r: ujson.Obj, k: String): Either[String, Long] =
    r.value.get(k) match
      case Some(ujson.Num(d)) if d.isWhole => Right(d.toLong)
      case other => Left(s"'$k' must be an integer, was ${other.getOrElse("missing")}")

  private def optLong(r: ujson.Obj, k: String): Either[String, Option[Long]] =
    r.value.get(k) match
      case None | Some(ujson.Null) => Right(None)
      case _                       => long(r, k).map(Some(_))

  private def num(r: ujson.Obj, k: String): Either[String, Double] =
    r.value.get(k) match
      case Some(ujson.Num(d)) => Right(d)
      case other              => Left(s"'$k' must be a number, was ${other.getOrElse("missing")}")

  private def strs(r: ujson.Obj, k: String): Either[String, Vector[String]] =
    r.value.get(k) match
      case Some(ujson.Arr(xs)) if xs.forall(_.strOpt.nonEmpty) => Right(xs.map(_.str).toVector)
      case other => Left(s"'$k' must be a list of strings, was ${other.getOrElse("missing")}")

  def researcher(r: ujson.Obj): Either[String, ResearcherNode] =
    for
      id <- str(r, "researcherId")
      n  <- optStr(r, "name")
      nn <- optStr(r, "normalizedName")
      mc <- optLong(r, "mentionCount")
    yield ResearcherNode(id, n, nn, mc)

  def link(r: ujson.Obj): Either[String, CoauthorLink] =
    for
      id   <- str(r, "researcherId")
      n    <- optStr(r, "name")
      ge   <- str(r, "graphEdgeId")
      wn   <- str(r, "windowName")
      ws   <- long(r, "windowStartYear")
      we   <- long(r, "windowEndYear")
      jpc  <- long(r, "jointPublicationCount")
      w    <- num(r, "weight")
      fy   <- long(r, "firstCollaborationYear")
      ly   <- long(r, "lastCollaborationYear")
      ceid <- str(r, "coauthorEdgeId")
    yield CoauthorLink(
      id,
      n,
      ge,
      wn,
      YearWindow(ws.toInt, we.toInt),
      jpc,
      w,
      fy.toInt,
      ly.toInt,
      ceid
    )

  def work(r: ujson.Obj): Either[String, WorkNode] =
    for
      id <- str(r, "workId")
      t  <- optStr(r, "title")
      y  <- optLong(r, "year")
      d  <- optStr(r, "doi")
    yield WorkNode(id, t, y.map(_.toInt), d)

  def path(r: ujson.Obj): Either[String, GraphPath] =
    for
      ids <- strs(r, "researcherIds")
      es  <- strs(r, "coauthorEdgeIds")
      len <- long(r, "pathLength")
      _   <- Either.cond(
        ids.size == len + 1 && es.size == len,
        (),
        s"a path of length $len needs ${len + 1} researchers and $len edges"
      )
    yield GraphPath(ids, es, len.toInt)
