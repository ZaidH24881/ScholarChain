package scholarchain.storage

import scholarchain.core.*

// ---------------------------------------------------------------------------------------------
// Typed runtime reads for the Graph-RAG stages (Phase 9, work order 02). Every read is run-scoped
// (the `dynamodb` or `neptune` active-run pointer), bounded by configuration, and returns core
// records, which carry their own provenance (source dataset, snapshot, source record ID, run ID,
// policy version, schema version). Nothing here ranks, aggregates, or invents a value the Spark
// export does not hold.
// ---------------------------------------------------------------------------------------------

/**
 * Bounds of the runtime reads. No field has a default; values come from configuration
 * ([[RuntimeReadSettings.ConfigKeys]]).
 *
 * @param maxPathResults
 *   upper bound on the paths one `shortestPaths` call returns (and at most `retrieval.graph-limit`)
 * @param maxQueryPages
 *   pages one run-scoped DynamoDB query may read before it fails rather than return a short result
 *   ([[AnalyticsReader]])
 * @param maxWindowsPerResearcher
 *   upper bound on the metric rows of one researcher read across windows
 * @param maxLookupsPerCall
 *   upper bound on the point reads (GetItem) one composed call may make, for example the evidence
 *   records of a path's hops or the community of each coauthor
 * @param maxRankResults
 *   upper bound on the rows one ranking read returns ([[AnalyticsReads.rankResearchers]],
 *   [[AnalyticsReads.rankBridges]])
 */
final case class RuntimeReadSettings(
    maxPathResults: Int,
    maxQueryPages: Int,
    maxWindowsPerResearcher: Int,
    maxLookupsPerCall: Int,
    maxRankResults: Int
)

object RuntimeReadSettings:
  /** Proposed configuration keys, in field order (domain-engineer adds them to core). */
  val ConfigKeys: Vector[(String, String)] = Vector(
    "maxPathResults"          -> "retrieval.max-path-results",
    "maxQueryPages"           -> "retrieval.analytics-max-query-pages",
    "maxWindowsPerResearcher" -> "retrieval.max-windows-per-researcher",
    "maxLookupsPerCall"       -> "retrieval.max-lookups-per-call",
    "maxRankResults"          -> "retrieval.max-rank-results"
  )

  /** Contract sanity bound, so a typo cannot configure an unbounded fan-out. */
  val MaxLookupsLimit: Int = 1000

  /** Contract sanity bound of one ranking read (one result page of a few KB per row). */
  val MaxRankLimit: Int = 100

  def errors(s: RuntimeReadSettings, graphLimit: Int): Vector[String] =
    Vector(
      Option.when(s.maxPathResults < 1 || s.maxPathResults > graphLimit)(
        s"retrieval.max-path-results must be in [1, retrieval.graph-limit = $graphLimit]"
      ),
      Option.when(s.maxQueryPages < 1)("retrieval.analytics-max-query-pages must be >= 1"),
      Option.when(s.maxWindowsPerResearcher < 1)(
        "retrieval.max-windows-per-researcher must be >= 1"
      ),
      Option.when(s.maxLookupsPerCall < 2 || s.maxLookupsPerCall > MaxLookupsLimit)(
        s"retrieval.max-lookups-per-call must be in [2, $MaxLookupsLimit]"
      ),
      Option.when(s.maxRankResults < 1 || s.maxRankResults > MaxRankLimit)(
        s"retrieval.max-rank-results must be in [1, $MaxRankLimit]"
      )
    ).flatten

/**
 * Logical names of the analytics tables of the Spark `DYNAMODB` manifest (its
 * `dynamoDb.logicalTable` values; physical names add `dynamodb.table-prefix`).
 */
object AnalyticsTables:
  val CoauthorEdges: String       = "coauthor-edges"
  val ResearcherMetrics: String   = "researcher-metrics"
  val Components: String          = "components"
  val Communities: String         = "communities"
  val CommunityMembership: String = "community-membership"
  val ResearcherBridges: String   = "researcher-bridges"
  val PathResults: String         = "path-results"
  val PathHops: String            = "path-hops"

/** One researcher's metric rows in two windows (either may be absent: no row in that window). */
final case class TemporalComparison(
    researcherId: String,
    first: YearWindow,
    second: YearWindow,
    firstMetrics: Option[ResearcherMetrics],
    secondMetrics: Option[ResearcherMetrics]
)

private[storage] object Bounds:
  def check(what: String, n: Int, max: Int): Either[StorageError, Int] =
    Either.cond(n >= 1 && n <= max, n, StorageError.Invalid(s"$what must be in [1, $max], was $n"))

/**
 * Typed point reads and bounded queries of the analytics tables (run-scoped through
 * [[AnalyticsReader]]). Keys are the Spark identifiers: `researcherId`, `componentId`,
 * `communityId` with `windowKey` (`WindowKey.of`), `edgeId`, `pathResultId`, and `pathResultId`
 * with `hopIndex`.
 */
final class AnalyticsReads(
    reader: AnalyticsReader,
    settings: RuntimeReadSettings,
    indexNames: IndexNames
):
  import AnalyticsCodecs as C

  private[storage] def pointers: ActiveRunPointers = reader.pointers

  /** The same reads pinned to one served run, for composed reads ([[CollaborationReads]]). */
  private[storage] def pinnedTo(scope: RunScope): AnalyticsReads =
    AnalyticsReads(reader.pinnedTo(scope), settings, indexNames)

  private def ranked[A <: Product](
      codec: AnalyticsCodec[A],
      ix: RankIndex,
      w: YearWindow,
      limit: Int,
      researcherOf: A => String
  ): Either[StorageError, Ranking[A]] =
    for
      n    <- Bounds.check("limit", limit, settings.maxRankResults)
      key  <- WindowKey.of(w).left.map(StorageError.Invalid(_))
      name <- indexNames.physical(ix.logicalIndex).left.map(StorageError.Invalid(_))
      got  <- reader.queryIndex(
        codec,
        ix.logicalTable,
        name,
        RankIndexes.PartitionKey -> AttrValue.S(key),
        descending = true,
        n
      )
      (run, items) = got
      rows <- items.zipWithIndex.foldLeft[Either[StorageError, Vector[RankedRow[A]]]](
        Right(Vector.empty)
      ) { case (acc, ((item, a), i)) =>
        acc.flatMap { v =>
          val expected = ItemAttributes.text(item, ix.rankAttribute).flatMap(RankIndexes.valueOf)
          // the rank key must agree with the record it orders (same researcher, same window)
          item.get(ix.rankAttribute) match
            case Some(AttrValue.S(k)) if k.endsWith("#" + researcherOf(a)) =>
              expected
                .map(value => v :+ RankedRow(i + 1, researcherOf(a), value, a))
                .left
                .map(StorageError.Invalid(_))
            case other =>
              Left(
                StorageError.Invalid(
                  s"${ix.logicalIndex}: rank key $other does not name ${researcherOf(a)}"
                )
              )
        }
      }
    yield Ranking(ix.metric, w, run, rows)

  /**
   * The researchers of window `w` with the highest `metric`, at most `limit` (bounded by
   * `retrieval.max-rank-results`), highest first; equal values in descending researcher ID order.
   * One Query of the metric's rank index on the active run. Each row carries the full metric record
   * (its schema version, policy version, and producing run in `provenance`), and the ranking names
   * the active run. `COMPONENT` and `COMMUNITY` are refused with [[StorageError.NotRankable]];
   * `BRIDGE_SCORE` is ranked by [[rankBridges]].
   */
  def rankResearchers(
      metric: CollaborationMetric,
      w: YearWindow,
      limit: Int
  ): Either[StorageError, Ranking[ResearcherMetrics]] =
    RankIndexes
      .forMetric(metric)
      .flatMap(ranked(C.researcherMetrics, _, w, limit, _.researcherId))

  /**
   * The researchers of window `w` with the highest bridge score (participation coefficient), at
   * most `limit`, highest first, ties in descending researcher ID order; each row carries the full
   * bridge record. A researcher without a participation coefficient is not ranked.
   */
  def rankBridges(w: YearWindow, limit: Int): Either[StorageError, Ranking[ResearcherBridge]] =
    ranked(C.researcherBridge, RankIndexes.bridgeScore, w, limit, _.researcherId)

  private def windowed(pk: String, id: String, w: YearWindow): Either[StorageError, Item] =
    for
      _ <- Option(id).filter(_.trim.nonEmpty).toRight(StorageError.Invalid(s"$pk is blank"))
      k <- WindowKey.of(w).left.map(StorageError.Invalid(_))
    yield Map(pk -> AttrValue.S(id), "windowKey" -> AttrValue.S(k))

  private def single(pk: String, id: String): Either[StorageError, Item] =
    Option(id)
      .filter(_.trim.nonEmpty)
      .toRight(StorageError.Invalid(s"$pk is blank"))
      .map(i => Map(pk -> AttrValue.S(i)))

  /** Every Spark metric of one researcher in one window, with its metric version and run. */
  def metrics(
      researcherId: String,
      w: YearWindow
  ): Either[StorageError, Option[ResearcherMetrics]] =
    windowed("researcherId", researcherId, w).flatMap(
      reader.get(C.researcherMetrics, AnalyticsTables.ResearcherMetrics, _)
    )

  /** The researcher's metric rows of every window, in `windowKey` order, at most `limit`. */
  def metricsAcrossWindows(
      researcherId: String,
      limit: Int
  ): Either[StorageError, Vector[ResearcherMetrics]] =
    for
      n   <- Bounds.check("limit", limit, settings.maxWindowsPerResearcher)
      _   <- single("researcherId", researcherId)
      out <- reader.query(
        C.researcherMetrics,
        AnalyticsTables.ResearcherMetrics,
        "researcherId" -> AttrValue.S(researcherId),
        n
      )
    yield out

  /** Temporal comparison: the researcher's metric rows of two windows (two point reads). */
  def compareWindows(
      researcherId: String,
      first: YearWindow,
      second: YearWindow
  ): Either[StorageError, TemporalComparison] =
    for
      a <- metrics(researcherId, first)
      b <- metrics(researcherId, second)
    yield TemporalComparison(researcherId, first, second, a, b)

  def membership(
      researcherId: String,
      w: YearWindow
  ): Either[StorageError, Option[CommunityMembership]] =
    windowed("researcherId", researcherId, w).flatMap(
      reader.get(C.communityMembership, AnalyticsTables.CommunityMembership, _)
    )

  def bridge(researcherId: String, w: YearWindow): Either[StorageError, Option[ResearcherBridge]] =
    windowed("researcherId", researcherId, w).flatMap(
      reader.get(C.researcherBridge, AnalyticsTables.ResearcherBridges, _)
    )

  def component(componentId: String, w: YearWindow): Either[StorageError, Option[ComponentRecord]] =
    windowed("componentId", componentId, w).flatMap(
      reader.get(C.component, AnalyticsTables.Components, _)
    )

  def community(communityId: String, w: YearWindow): Either[StorageError, Option[CommunityRecord]] =
    windowed("communityId", communityId, w).flatMap(
      reader.get(C.community, AnalyticsTables.Communities, _)
    )

  /** The coauthor edge record: supporting publication IDs, span, weight, and provenance. */
  def coauthorEdge(edgeId: String): Either[StorageError, Option[CoauthorEdge]] =
    single("edgeId", edgeId).flatMap(reader.get(C.coauthorEdge, AnalyticsTables.CoauthorEdges, _))

  /** The records of `edgeIds` (one GetItem each, at most `maxLookupsPerCall`), by edge ID. */
  def coauthorEdges(edgeIds: Vector[String]): Either[StorageError, Map[String, CoauthorEdge]] =
    val ids = edgeIds.distinct
    Bounds.check("edge lookups", ids.size, settings.maxLookupsPerCall).flatMap { _ =>
      ids.foldLeft[Either[StorageError, Map[String, CoauthorEdge]]](Right(Map.empty)) { (acc, id) =>
        acc.flatMap(m => coauthorEdge(id).map(_.fold(m)(e => m + (id -> e))))
      }
    }

  def pathResult(pathResultId: String): Either[StorageError, Option[PathResult]] =
    single("pathResultId", pathResultId).flatMap(
      reader.get(C.pathResult, AnalyticsTables.PathResults, _)
    )

  /** The hop evidence of a precomputed path, in hop order, at most `limit`. */
  def pathHops(pathResultId: String, limit: Int): Either[StorageError, Vector[PathHopEvidence]] =
    for
      n   <- Bounds.check("limit", limit, settings.maxLookupsPerCall)
      _   <- single("pathResultId", pathResultId)
      out <- reader.query(
        C.pathHop,
        AnalyticsTables.PathHops,
        "pathResultId" -> AttrValue.S(pathResultId),
        n
      )
    yield out

/** A path with the coauthor edge record of each hop (its supporting publication IDs). */
final case class EvidencedPath(path: GraphPath, hopEvidence: Vector[CoauthorEdge])

/** A direct coauthor link with its coauthor edge record. */
final case class EvidencedLink(link: CoauthorLink, evidence: CoauthorEdge)

/** A coauthor whose community in the window differs from the researcher's. */
final case class CrossCommunityLink(link: CoauthorLink, coauthorMembership: CommunityMembership)

/**
 * The researcher's cross-community links among its `limit` strongest coauthors in a window.
 * `complete` is true when the researcher has fewer than `limit` coauthors in the window, so every
 * coauthor was examined; otherwise the exact cross-community counts are on [[ResearcherBridge]].
 */
final case class CrossCommunityView(
    researcherId: String,
    window: YearWindow,
    own: Option[CommunityMembership],
    links: Vector[CrossCommunityLink],
    coauthorsExamined: Int,
    complete: Boolean
)

/** One neighbouring community: the links into it and its community record. */
final case class NeighbourCommunity(
    communityId: String,
    links: Vector[CrossCommunityLink],
    record: Option[CommunityRecord]
)

/**
 * Reads that join the graph and the analytics tables, each bounded by configuration. Deterministic
 * facts only: every value is copied from a graph row or an exported record.
 *
 * '''One run per call''' (Phase 11, human ruling 3, B03-2). Every composed read runs inside
 * [[withAgreedRun]]: the graph and DynamoDB must serve the same COMPLETE run, every read of the
 * call is pinned to it, and the call fails closed (`RunMismatch`) if a pointer or load state moved
 * while it ran. An answer can therefore never join graph rows of one run with records of another.
 */
final class CollaborationReads(
    graph: GraphReader,
    analytics: AnalyticsReads,
    settings: RuntimeReadSettings,
    graphLimit: Int
) extends NeighbourhoodReads:

  /**
   * The bounds of [[neighbourhood]]: depth by `retrieval.max-path-depth`, fanout by
   * `retrieval.graph-limit` and `retrieval.max-lookups-per-call` (each link's evidence is one point
   * read), results by `retrieval.graph-limit`, and the lookup budget by
   * `retrieval.max-lookups-per-call`.
   */
  val neighbourhoodLimits: NeighbourhoodLimits = NeighbourhoodLimits(
    maxDepth = graph.maxPathDepth,
    maxFanout = math.min(graphLimit, settings.maxLookupsPerCall),
    maxResults = graphLimit,
    maxLookups = settings.maxLookupsPerCall
  )

  /**
   * The bounded neighbourhood ([[Neighbourhoods.walk]]): the start node is one `researcher-by-id`
   * read; each visited node is one `bounded-neighbourhood` query (at most `fanout` links and
   * `fanout` works) plus one evidence GetItem per link, and every link must trace to an agreeing
   * coauthor-edge record.
   */
  def neighbourhood(request: NeighbourhoodRequest): Either[StorageError, Option[Neighbourhood]] =
    Neighbourhoods.validate(request, neighbourhoodLimits).flatMap { r =>
      withAgreedRun { (graph, analytics, _) =>
        Neighbourhoods.walk(
          r,
          id => graph.researcher(id).map(_.nonEmpty),
          from =>
            for
              got <- graph.neighbourhoodHop(from, r.window, r.edgeTypes, r.fanout)
              (links, works) = got
              records <-
                if links.isEmpty then Right(Map.empty[String, CoauthorEdge])
                else analytics.coauthorEdges(links.map(_.coauthorEdgeId))
              ev <- Neighbourhoods.evidenced(from, links, records)
            yield NeighbourhoodHop(ev, works)
        )
      }
    }

  /**
   * Runs `f` with the graph and the analytics reads pinned to the one run both stores serve (Phase
   * 11, human ruling 3, B03-2), and returns its result only when both stores still serve that run,
   * at the same pointer and load-state revisions, afterwards. Fails closed: `NoActiveRun` or
   * `RunNotComplete` when a store serves no COMPLETE run, and `RunMismatch` when the graph and
   * DynamoDB serve different runs or a pointer or load state changed during the call. The runs are
   * resolved twice per call (four small `GetItem`s each time), not once per read. `f` also receives
   * the agreed run ID.
   */
  def withAgreedRun[A](
      f: (GraphReader, AnalyticsReads, String) => Either[StorageError, A]
  ): Either[StorageError, A] =
    def both: Either[StorageError, (ServedRun, ServedRun)] =
      for
        g <- graph.pointers.served(RunTarget.Neptune)
        d <- analytics.pointers.served(RunTarget.DynamoDb)
        _ <- Either.cond(
          g.runId == d.runId,
          (),
          StorageError.RunMismatch(s"neptune serves run ${g.runId}, dynamodb serves run ${d.runId}")
        )
      yield (g, d)
    for
      before <- both
      (g, d) = before
      out <- f(
        graph.pinnedTo(graph.pointers.scopeOf(g)),
        analytics.pinnedTo(analytics.pointers.scopeOf(d)),
        g.runId
      )
      after <- both
      _     <- Either.cond(
        after == before,
        (),
        StorageError.RunMismatch(s"the served runs changed during the read: $before, then $after")
      )
    yield out

  /** [[withAgreedRun]] for a composed read of the analytics tables only. */
  private def withAnalyticsRun[A](
      f: AnalyticsReads => Either[StorageError, A]
  ): Either[StorageError, A] =
    for
      before <- analytics.pointers.served(RunTarget.DynamoDb)
      out    <- f(analytics.pinnedTo(analytics.pointers.scopeOf(before)))
      after  <- analytics.pointers.served(RunTarget.DynamoDb)
      _      <- Either.cond(
        after == before,
        (),
        StorageError.RunMismatch(s"the served run changed during the read: $before, then $after")
      )
    yield out

  /**
   * At most `limit` simple paths of at most `depth` hops, shortest first, each hop with its
   * coauthor edge record. `depth * limit` evidence reads must fit `maxLookupsPerCall`. A hop whose
   * record is missing or disagrees with the hop (endpoints, window) fails the call: every
   * `COAUTHORED_WITH` edge must trace to its supporting work evidence.
   */
  def shortestPaths(
      a: String,
      b: String,
      w: YearWindow,
      depth: Int,
      limit: Int
  ): Either[StorageError, Vector[EvidencedPath]] =
    for
      n <- Bounds.check("limit", limit, settings.maxPathResults)
      _ <- Either.cond(
        depth.toLong * n <= settings.maxLookupsPerCall,
        (),
        StorageError.Invalid(
          s"depth $depth x limit $n exceeds retrieval.max-lookups-per-call ${settings.maxLookupsPerCall}"
        )
      )
      out <- withAgreedRun((graph, analytics, _) =>
        evidencedPaths(graph, analytics, a, b, w, depth, n)
      )
    yield out

  private def evidencedPaths(
      graph: GraphReader,
      analytics: AnalyticsReads,
      a: String,
      b: String,
      w: YearWindow,
      depth: Int,
      n: Int
  ): Either[StorageError, Vector[EvidencedPath]] =
    for
      paths <- graph.shortestPaths(a, b, w, depth, n)
      edges <-
        if paths.isEmpty then Right(Map.empty[String, CoauthorEdge])
        else analytics.coauthorEdges(paths.flatMap(_.coauthorEdgeIds))
      out <- paths.foldLeft[Either[StorageError, Vector[EvidencedPath]]](Right(Vector.empty)) {
        (acc, p) =>
          acc.flatMap(v =>
            p.hops
              .foldLeft[Either[StorageError, Vector[CoauthorEdge]]](Right(Vector.empty)) {
                (hs, h) =>
                  hs.flatMap(done =>
                    edges.get(h.coauthorEdgeId) match
                      case None =>
                        Left(
                          StorageError.Invalid(s"hop ${h.graphEdgeId} has no coauthor-edge record")
                        )
                      case Some(e)
                          if Set(e.researcherA, e.researcherB) != Set(
                            h.fromResearcherId,
                            h.toResearcherId
                          ) || e.window != w =>
                        Left(
                          StorageError.Invalid(
                            s"coauthor-edge ${e.edgeId} disagrees with hop ${h.graphEdgeId}"
                          )
                        )
                      case Some(e) => Right(done :+ e)
                  )
              }
              .map(hs => v :+ EvidencedPath(p, hs))
          )
      }
    yield out

  /** Direct coauthors in a window (strongest first), each with its coauthor edge record. */
  def directCoauthors(
      researcherId: String,
      w: YearWindow,
      limit: Int
  ): Either[StorageError, Vector[EvidencedLink]] =
    for
      n   <- Bounds.check("limit", limit, math.min(graphLimit, settings.maxLookupsPerCall))
      out <- withAgreedRun { (graph, analytics, _) =>
        for
          links <- graph.coauthors(researcherId, w, n)
          edges <-
            if links.isEmpty then Right(Map.empty[String, CoauthorEdge])
            else analytics.coauthorEdges(links.map(_.coauthorEdgeId))
          out <- links.foldLeft[Either[StorageError, Vector[EvidencedLink]]](
            Right(Vector.empty)
          ) { (acc, l) =>
            acc.flatMap(v =>
              edges
                .get(l.coauthorEdgeId)
                .toRight(
                  StorageError.Invalid(s"edge ${l.graphEdgeId} has no coauthor-edge record")
                )
                .map(e => v :+ EvidencedLink(l, e))
            )
          }
        yield out
      }
    yield out

  /**
   * Cross-community links of a researcher: its community, then the community of each of its `limit`
   * strongest coauthors (one GetItem each). `limit + 1` reads must fit `maxLookupsPerCall`.
   */
  def crossCommunityLinks(
      researcherId: String,
      w: YearWindow,
      limit: Int
  ): Either[StorageError, CrossCommunityView] =
    for
      n   <- Bounds.check("limit", limit, math.min(graphLimit, settings.maxLookupsPerCall - 1))
      out <- withAgreedRun((graph, analytics, _) => cross(graph, analytics, researcherId, w, n))
    yield out

  private def cross(
      graph: GraphReader,
      analytics: AnalyticsReads,
      researcherId: String,
      w: YearWindow,
      n: Int
  ): Either[StorageError, CrossCommunityView] =
    for
      own   <- analytics.membership(researcherId, w)
      links <- graph.coauthors(researcherId, w, n)
      cross <- links.foldLeft[Either[StorageError, Vector[CrossCommunityLink]]](
        Right(Vector.empty)
      ) { (acc, l) =>
        acc.flatMap(v =>
          analytics.membership(l.researcherId, w).map {
            case Some(m) if !own.exists(_.communityId == m.communityId) =>
              v :+ CrossCommunityLink(l, m)
            case _ => v
          }
        )
      }
    yield CrossCommunityView(researcherId, w, own, cross, links.size, links.size < n)

  /**
   * Neighbouring communities of a researcher (from [[crossCommunityLinks]]), each with its
   * community record, ordered by the number of links into it (descending), then community ID.
   * `2 * limit + 1` reads must fit `maxLookupsPerCall`.
   */
  def neighbourCommunities(
      researcherId: String,
      w: YearWindow,
      limit: Int
  ): Either[StorageError, (CrossCommunityView, Vector[NeighbourCommunity])] =
    for
      n <- Bounds.check(
        "limit",
        limit,
        math.min(graphLimit, (settings.maxLookupsPerCall - 1) / 2)
      )
      out <- withAgreedRun { (graph, analytics, _) =>
        for
          view <- cross(graph, analytics, researcherId, w, n)
          groups = view.links
            .groupBy(_.coauthorMembership.communityId)
            .toVector
            .sortBy((id, ls) => (-ls.size, id))
          out <- groups.foldLeft[Either[StorageError, Vector[NeighbourCommunity]]](
            Right(Vector.empty)
          ) { case (acc, (id, ls)) =>
            acc.flatMap(v =>
              analytics.community(id, w).map(r => v :+ NeighbourCommunity(id, ls, r))
            )
          }
        yield (view, out)
      }
    yield out

  /**
   * The component of a researcher in a window and its size (metrics row, then component row), both
   * read in one served `dynamodb` run.
   */
  def componentOf(
      researcherId: String,
      w: YearWindow
  ): Either[StorageError, Option[(ResearcherMetrics, Option[ComponentRecord])]] =
    withAnalyticsRun { analytics =>
      analytics.metrics(researcherId, w).flatMap {
        case None    => Right(None)
        case Some(m) => analytics.component(m.componentId, w).map(c => Some((m, c)))
      }
    }
