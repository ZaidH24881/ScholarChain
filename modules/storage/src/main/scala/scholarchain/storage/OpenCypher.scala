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

  /** One hop of a bounded neighbourhood (Phase 10, work order 05). */
  case BoundedNeighbourhood extends CypherTemplate("bounded-neighbourhood")

  /** Fixed counts of the run's vertices and edges (Phase 15; `verify-stores` only). */
  case CountNodes extends CypherTemplate("count-nodes")
  case CountEdges extends CypherTemplate("count-edges")

/**
 * The edge types a bounded neighbourhood may follow, in wire order. Every other [[EdgeType]] is
 * refused before a query exists.
 */
object NeighbourhoodEdgeTypes:
  val Allowed: Vector[EdgeType] = Vector(EdgeType.Authored, EdgeType.CoauthoredWith)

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
final class CypherQueries(val graphLimit: Int, val maxPathDepth: Int):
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

  /**
   * Parameters are strings, integers, and lists of strings only; each becomes one JSON value of
   * `parameters`.
   */
  private def build(
      t: CypherTemplate,
      text: String,
      ps: (String, String | Int | Vector[String])*
  ): CypherQuery =
    CypherQuery(
      t,
      text,
      ujson.Obj.from(ps.map {
        case (k, s: String)    => k -> ujson.Str(s)
        case (k, i: Int)       => k -> ujson.Num(i.toDouble)
        case (k, v: Vector[?]) => k -> ujson.Arr.from(v.map(x => ujson.Str(x.toString)))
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
   * Shortest paths of at most `depth` hops in one window, '''shortest first''' (`ORDER BY
   * pathLength ASC`, then `LIMIT`): every hop's edge has the window's bounds, every node and edge
   * of the path belongs to the active run, and no researcher repeats (the `size([...]) = 1`
   * predicate makes every path simple; without it a variable-length match also returns trails that
   * revisit a node). Each row carries the per-hop graph edge ID, evidence pointer, weight, joint
   * publication count, and first and last collaboration years; supporting publication IDs are on
   * the `coauthor-edges` record each `coauthorEdgeId` names. Paths of equal length come in an order
   * the text leaves open. The precomputed `path-results` table (DynamoDB) answers configured
   * benchmark pairs; this template is the bounded path read for any pair, limited by depth,
   * `limit`, and the query timeout.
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
         |  AND ALL(n IN nodes(p) WHERE size([m IN nodes(p) WHERE m = n]) = 1)
         |RETURN [n IN nodes(p) | id(n)] AS researcherIds,
         |  [e IN relationships(p) | id(e)] AS graphEdgeIds,
         |  [e IN relationships(p) | e.coauthorEdgeId] AS coauthorEdgeIds,
         |  [e IN relationships(p) | e.weight] AS hopWeights,
         |  [e IN relationships(p) | e.jointPublicationCount] AS hopJointPublicationCounts,
         |  [e IN relationships(p) | e.firstYear] AS hopFirstCollaborationYears,
         |  [e IN relationships(p) | e.lastYear] AS hopLastCollaborationYears,
         |  length(p) AS pathLength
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
   * One hop of a bounded neighbourhood (Phase 10, work order 05): the researcher's
   * `COAUTHORED_WITH` edges of the window (to researchers of the run) and its `AUTHORED` works with
   * a year inside the window, each branch selected only when its type is in `$edgeTypes` and each
   * cut to at most `$limit` rows in its own order (coauthors: weight DESC, joint publication count
   * DESC, node ID ASC, as `coauthors-in-window`; works: year DESC, node ID ASC, as
   * `works-of-researcher`). The text is one constant: the edge types travel in `parameters` as a
   * list of allowlisted wire names ([[NeighbourhoodEdgeTypes]]), never in the text. Every node and
   * relationship matched is scoped to `$runId`. The breadth-first walk over these hops, its depth,
   * result cap, and lookup budget are [[Neighbourhoods.walk]].
   */
  def boundedNeighbourhood(
      scope: RunScope,
      id: String,
      w: YearWindow,
      edgeTypes: Set[EdgeType],
      n: Int
  ): Either[String, CypherQuery] =
    for
      run <- run(scope)
      r   <- researcher(id)
      ww  <- window(w)
      ts  <- Option(edgeTypes)
        .filter(ts => ts.nonEmpty && ts.forall(NeighbourhoodEdgeTypes.Allowed.contains))
        .toRight(
          s"edge types must be a non-empty subset of ${NeighbourhoodEdgeTypes.Allowed.map(_.wire).mkString(", ")}"
        )
      l <- limit(n)
    yield build(
      CypherTemplate.BoundedNeighbourhood,
      """MATCH (r:Researcher {`~id`: $researcherId})-[e:COAUTHORED_WITH]-(n:Researcher)
        |WHERE 'COAUTHORED_WITH' IN $edgeTypes
        |  AND r.runId = $runId AND e.runId = $runId AND n.runId = $runId
        |  AND e.startYear = $windowStartYear AND e.endYear = $windowEndYear
        |RETURN 'COAUTHORED_WITH' AS edgeType, id(n) AS nodeId, n.name AS label, null AS year,
        |  null AS doi, id(e) AS graphEdgeId, e.window AS windowName,
        |  e.startYear AS windowStartYear, e.endYear AS windowEndYear,
        |  e.jointPublicationCount AS jointPublicationCount, e.weight AS weight,
        |  e.firstYear AS firstCollaborationYear, e.lastYear AS lastCollaborationYear,
        |  e.coauthorEdgeId AS coauthorEdgeId
        |ORDER BY weight DESC, jointPublicationCount DESC, nodeId ASC
        |LIMIT $limit
        |UNION ALL
        |MATCH (r:Researcher {`~id`: $researcherId})-[au:AUTHORED]-(n:Work)
        |WHERE 'AUTHORED' IN $edgeTypes
        |  AND r.runId = $runId AND au.runId = $runId AND n.runId = $runId
        |  AND n.year >= $windowStartYear AND n.year <= $windowEndYear
        |RETURN 'AUTHORED' AS edgeType, id(n) AS nodeId, n.name AS label, n.year AS year,
        |  n.doi AS doi, null AS graphEdgeId, null AS windowName,
        |  null AS windowStartYear, null AS windowEndYear,
        |  null AS jointPublicationCount, null AS weight,
        |  null AS firstCollaborationYear, null AS lastCollaborationYear,
        |  null AS coauthorEdgeId
        |ORDER BY year DESC, nodeId ASC
        |LIMIT $limit""".stripMargin,
      "researcherId"    -> r,
      "runId"           -> run,
      "windowStartYear" -> ww.startYear,
      "windowEndYear"   -> ww.endYear,
      "edgeTypes"       -> ts.toVector.map(_.wire).sorted,
      "limit"           -> l
    )

  /** The number of vertices of the run (one row; a full scan bounded by the query timeout). */
  def countNodes(scope: RunScope): Either[String, CypherQuery] =
    run(scope).map(r =>
      build(
        CypherTemplate.CountNodes,
        """MATCH (n)
          |WHERE n.runId = $runId
          |RETURN count(n) AS elementCount""".stripMargin,
        "runId" -> r
      )
    )

  /** The number of edges of the run (one row; a full scan bounded by the query timeout). */
  def countEdges(scope: RunScope): Either[String, CypherQuery] =
    run(scope).map(r =>
      build(
        CypherTemplate.CountEdges,
        """MATCH ()-[e]->()
          |WHERE e.runId = $runId
          |RETURN count(e) AS elementCount""".stripMargin,
        "runId" -> r
      )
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

/**
 * One hop of a [[GraphPath]]: hop `i` (0-based) joins `researcherIds(i)` and `researcherIds(i +
 * 1)`. The years are the edge's first and last collaboration years inside the queried window;
 * supporting publication IDs are on the `coauthor-edges` record named by `coauthorEdgeId`.
 */
final case class GraphHop(
    fromResearcherId: String,
    toResearcherId: String,
    graphEdgeId: String,
    coauthorEdgeId: String,
    weight: Double,
    jointPublicationCount: Long,
    firstCollaborationYear: Int,
    lastCollaborationYear: Int
)

final case class GraphPath(
    researcherIds: Vector[String],
    coauthorEdgeIds: Vector[String],
    pathLength: Int,
    hops: Vector[GraphHop]
)

/**
 * Typed runtime graph reads. This is the only Neptune surface the runtime gets: the allowlisted
 * read templates, under the [[Retrier]], with results decoded strictly (a row that does not decode
 * fails the call, because a deterministic graph fact must never be guessed).
 *
 * Every call first resolves the `neptune` active-run pointer ([[ActiveRunPointers.scope]], the
 * pointer and the load state); with no pointer it fails closed with `StorageError.NoActiveRun`, and
 * (Phase 11, ruling 4) unless the `neptune` load state is COMPLETE for the pointer's run with
 * `StorageError.RunNotComplete`; either way it sends no query. After the query, an unpinned call
 * checks again that the graph still serves that run at the same revisions
 * ([[ActiveRunPointers.readServed]], B35b-2, work order 36) and fails closed otherwise, so a load
 * that began between the check and the query never yields a short or empty result.
 */
final class GraphReader private[storage] (
    port: OpenCypherPort,
    queries: CypherQueries,
    private[storage] val pointers: ActiveRunPointers,
    retrier: Retrier,
    pin: Option[RunScope]
):

  /** A reader that resolves the `neptune` pointer (and its load state) on every call. */
  def this(
      port: OpenCypherPort,
      queries: CypherQueries,
      pointers: ActiveRunPointers,
      retrier: Retrier
  ) = this(port, queries, pointers, retrier, None)

  /** The same reader pinned to one served run, for composed reads ([[CollaborationReads]]). */
  private[storage] def pinnedTo(scope: RunScope): GraphReader =
    new GraphReader(port, queries, pointers, retrier, Some(scope))

  private def run[A](
      q: RunScope => Either[String, CypherQuery],
      decode: ujson.Obj => Either[String, A]
  ): Either[StorageError, Vector[A]] =
    def in(scope: RunScope): Either[StorageError, Vector[A]] =
      for
        _     <- scope.runFor(RunTarget.Neptune)
        query <- q(scope).left.map(StorageError.Invalid(_))
        rows  <- retrier.run(port.execute(query))
        out   <- rows.foldLeft[Either[StorageError, Vector[A]]](Right(Vector.empty))((acc, r) =>
          acc.flatMap(v =>
            decode(r)
              .map(v :+ _)
              .left
              .map(m => StorageError.Invalid(s"${query.template.name}: $m"))
          )
        )
      yield out
    // unpinned: re-check the served run after the query (B35b-2); pinned: the composed caller does
    pin.fold(pointers.readServed(RunTarget.Neptune)(in))(in)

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

  /** The shortest path of at most `depth` hops, or `None` (one row of `bounded-path`). */
  def boundedPath(
      a: String,
      b: String,
      w: YearWindow,
      depth: Int
  ): Either[StorageError, Option[GraphPath]] =
    shortestPaths(a, b, w, depth, 1).map(_.headOption)

  /**
   * At most `limit` simple paths of at most `depth` hops, shortest first (`bounded-path`). `limit`
   * is bounded by `retrieval.graph-limit`, `depth` by `retrieval.max-path-depth`, and the query by
   * the Neptune query timeout.
   */
  def shortestPaths(
      a: String,
      b: String,
      w: YearWindow,
      depth: Int,
      limit: Int
  ): Either[StorageError, Vector[GraphPath]] =
    run(queries.boundedPath(_, a, b, w, depth, limit), GraphRows.path)

  /** Vertices of the served run (`count-nodes`; `verify-stores`). */
  def countNodes(): Either[StorageError, Long] = count(queries.countNodes(_))

  /** Edges of the served run (`count-edges`; `verify-stores`). */
  def countEdges(): Either[StorageError, Long] = count(queries.countEdges(_))

  private def count(q: RunScope => Either[String, CypherQuery]): Either[StorageError, Long] =
    run(q, GraphRows.elementCount).flatMap {
      case Vector(n) => Right(n)
      case rows      => Left(StorageError.Invalid(s"a count returned ${rows.size} rows"))
    }

  /** `retrieval.max-path-depth`: the deepest path or neighbourhood a read may ask for. */
  def maxPathDepth: Int = queries.maxPathDepth

  /** `retrieval.graph-limit`: the most rows one template query may return. */
  def graphLimit: Int = queries.graphLimit

  /**
   * One hop of a bounded neighbourhood (`bounded-neighbourhood`): at most `limit` coauthor links of
   * the window and at most `limit` works, each in its template order, for the edge types in
   * `edgeTypes` only. A row of a type that was not asked for, an unknown edge type, more than
   * `limit` rows of one type, or a link of another window fails the call.
   */
  def neighbourhoodHop(
      id: String,
      w: YearWindow,
      edgeTypes: Set[EdgeType],
      limit: Int
  ): Either[StorageError, (Vector[CoauthorLink], Vector[WorkNode])] =
    run(queries.boundedNeighbourhood(_, id, w, edgeTypes, limit), GraphRows.neighbourhood)
      .flatMap { rows =>
        val links = rows.collect { case Left(l) => l }
        val works = rows.collect { case Right(x) => x }
        val bad   =
          Vector(
            Option.when(links.nonEmpty && !edgeTypes.contains(EdgeType.CoauthoredWith))(
              "COAUTHORED_WITH rows that were not asked for"
            ),
            Option.when(works.nonEmpty && !edgeTypes.contains(EdgeType.Authored))(
              "AUTHORED rows that were not asked for"
            ),
            Option.when(links.size > limit || works.size > limit)(
              s"more than $limit rows of one edge type"
            ),
            Option.when(links.exists(_.window != w))("a coauthor link of another window")
          ).flatten
        Either.cond(
          bad.isEmpty,
          (links, works),
          StorageError.Invalid(
            s"${CypherTemplate.BoundedNeighbourhood.name}: ${bad.mkString("; ")}"
          )
        )
      }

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

  def elementCount(r: ujson.Obj): Either[String, Long] = long(r, "elementCount")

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

  /**
   * A `bounded-neighbourhood` row: a coauthor link (`Left`) or a work (`Right`), by its `edgeType`
   * column; the shared `nodeId` and `label` columns carry the researcher ID and name, or the work
   * ID and title.
   */
  def neighbourhood(r: ujson.Obj): Either[String, Either[CoauthorLink, WorkNode]] =
    def renamed(id: String, label: String) =
      ujson.Obj.from(
        r.value.toSeq.filterNot((k, _) => k == "nodeId" || k == "label") ++
          Seq(
            id    -> r.value.getOrElse("nodeId", ujson.Null),
            label -> r.value.getOrElse("label", ujson.Null)
          )
      )
    str(r, "edgeType").flatMap {
      case t if t == EdgeType.CoauthoredWith.wire =>
        link(renamed("researcherId", "name")).map(Left(_))
      case t if t == EdgeType.Authored.wire => work(renamed("workId", "title")).map(Right(_))
      case other                            => Left(s"unknown edge type '$other'")
    }

  private def nums(r: ujson.Obj, k: String): Either[String, Vector[Double]] =
    r.value.get(k) match
      case Some(ujson.Arr(xs)) if xs.forall(_.numOpt.nonEmpty) => Right(xs.map(_.num).toVector)
      case other => Left(s"'$k' must be a list of numbers, was ${other.getOrElse("missing")}")

  private def longs(r: ujson.Obj, k: String): Either[String, Vector[Long]] =
    nums(r, k).flatMap(xs =>
      Either.cond(xs.forall(_.isWhole), xs.map(_.toLong), s"'$k' must be a list of integers")
    )

  def path(r: ujson.Obj): Either[String, GraphPath] =
    for
      ids <- strs(r, "researcherIds")
      ges <- strs(r, "graphEdgeIds")
      es  <- strs(r, "coauthorEdgeIds")
      ws  <- nums(r, "hopWeights")
      jc  <- longs(r, "hopJointPublicationCounts")
      fy  <- longs(r, "hopFirstCollaborationYears")
      ly  <- longs(r, "hopLastCollaborationYears")
      len <- long(r, "pathLength")
      _   <- Either.cond(
        ids.size == len + 1 && Vector(ges, es).forall(_.size == len) &&
          Vector(ws.size, jc.size, fy.size, ly.size).forall(_ == len),
        (),
        s"a path of length $len needs ${len + 1} researchers and $len values per hop list"
      )
      _ <- Either.cond(ids.distinct.size == ids.size, (), "a path repeats a researcher")
    yield GraphPath(
      ids,
      es,
      len.toInt,
      es.indices.toVector.map(i =>
        GraphHop(ids(i), ids(i + 1), ges(i), es(i), ws(i), jc(i), fy(i).toInt, ly(i).toInt)
      )
    )
