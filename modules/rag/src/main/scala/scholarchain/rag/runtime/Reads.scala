package scholarchain.rag.runtime

import scholarchain.core.*
import scholarchain.rag.config.RagConfig
import scholarchain.rag.embedding.EmbeddingModelSpec
import scholarchain.rag.ingest.LocalSettings
import scholarchain.storage.*
import scholarchain.storage.local.{LocalRuntime, LocalRuntimeSettings}

// ---------------------------------------------------------------------------------------------
// The read surface of the runtime stages. Every method delegates to one public storage read of
// work orders 02 and 03 (`GraphReader`, `AnalyticsReads`, `CollaborationReads`, `IdentityReads`,
// `VectorSearch`, `SemanticContextStore`), which run only the allowlisted parameterized openCypher
// templates or run-scoped key-value reads. The stages never see a query text, a table name, or an
// SDK type. Tests implement this trait over small fixtures.
// ---------------------------------------------------------------------------------------------

// The graph template behind each graph read, for the audit and the report.
object GraphTemplates:
  val ResearcherById: String     = CypherTemplate.ResearcherById.name
  val ResearchersByName: String  = CypherTemplate.ResearchersByName.name
  val CoauthorsInWindow: String  = CypherTemplate.CoauthorsInWindow.name
  val CoauthorEdgeOfPair: String = CypherTemplate.CoauthorEdgeOfPair.name
  val WorksOfResearcher: String  = CypherTemplate.WorksOfResearcher.name
  val BoundedPath: String        = CypherTemplate.BoundedPath.name

type Read[A] = Either[StorageError, A]

trait RuntimeReads:
  // The active graph run (the `neptune` pointer); every fact must belong to it.
  def graphRunId: Read[String]

  // The one COMPLETE run that the graph and DynamoDB both serve (Phase 11 rulings 3 and 4), or a
  // fail-closed `StorageError` (`NoActiveRun`, `RunNotComplete`, `RunMismatch`). The workflow
  // starts a question on it and re-checks it before synthesis and before answering. A port with a
  // single store (test fakes) serves its graph run.
  def servingRun: Read[String] = graphRunId

  // The graph snapshot recorded in provenance (the Spark run's dataset snapshot).
  def snapshot: String

  def researcher(id: String): Read[Option[ResearcherNode]]

  def researchersByName(normalizedName: String, limit: Int): Read[Vector[ResearcherNode]]

  def directCoauthors(id: String, w: YearWindow, limit: Int): Read[Vector[EvidencedLink]]

  def pairEdge(a: String, b: String, w: YearWindow): Read[Option[EvidencedLink]]

  def works(id: String, w: YearWindow, limit: Int): Read[Vector[WorkNode]]

  def shortestPaths(
      a: String,
      b: String,
      w: YearWindow,
      depth: Int,
      limit: Int
  ): Read[Vector[EvidencedPath]]

  def metrics(id: String, w: YearWindow): Read[Option[ResearcherMetrics]]

  def compareWindows(id: String, a: YearWindow, b: YearWindow): Read[TemporalComparison]

  def rankResearchers(
      m: CollaborationMetric,
      w: YearWindow,
      limit: Int
  ): Read[Ranking[ResearcherMetrics]]

  def rankBridges(w: YearWindow, limit: Int): Read[Ranking[ResearcherBridge]]

  def membership(id: String, w: YearWindow): Read[Option[CommunityMembership]]

  def bridge(id: String, w: YearWindow): Read[Option[ResearcherBridge]]

  def component(componentId: String, w: YearWindow): Read[Option[ComponentRecord]]

  def community(communityId: String, w: YearWindow): Read[Option[CommunityRecord]]

  def neighbourCommunities(
      id: String,
      w: YearWindow,
      limit: Int
  ): Read[(CrossCommunityView, Vector[NeighbourCommunity])]

  // ER decisions in which `id` takes part, or `None` when the runtime has no identity reads. The
  // decisions are between author mentions, so a canonical researcher ID normally has none
  // (rulings-03).
  def decisionsFor(id: String, limit: Int): Read[Option[Vector[MatchDecision]]]

  def searchVectors(
      kind: SummaryKind,
      vector: Vector[Float],
      topK: Int,
      filter: Option[VectorFilter]
  ): Read[Vector[VectorHit]]

  // [[searchVectors]] within `runId`, the run the question resolved through [[servingRun]] (Phase
  // 11 ruling 3, work order 37). An index that serves another run fails closed with
  // `StorageError.RunMismatch` and sends no query, so semantic context of one run never joins the
  // graph facts of another. The default is for ports with a single store (test fakes), whose
  // index serves their one run; the storage-backed port overrides it with
  // `VectorSearch.searchInRun`.
  def searchVectorsInRun(
      runId: String,
      kind: SummaryKind,
      vector: Vector[Float],
      topK: Int,
      filter: Option[VectorFilter]
  ): Read[Vector[VectorHit]] = searchVectors(kind, vector, topK, filter)

  def readContext(textRef: String): Read[SemanticContextDocument]

// The run a question may use (Phase 11 rulings 3 and 4): the graph and DynamoDB must each serve a
// COMPLETE run (pointer plus load state, storage `ActiveRunPointers.served`), and it must be the
// same run. Fails closed with the storage error otherwise.
object ServingRun:
  def agreed(p: ActiveRunPointers): Read[String] = agreed(p, p)

  // The hybrid (Phase 15, prep-interfaces section 4): the graph's serving state comes from `graph`
  // (the AWS registry, `AwsReads.pointers`), DynamoDB's from `analytics` (the baked pointers).
  def agreed(graph: ActiveRunPointers, analytics: ActiveRunPointers): Read[String] =
    for
      g <- graph.served(RunTarget.Neptune)
      d <- analytics.served(RunTarget.DynamoDb)
      _ <- Either.cond(
        g.runId == d.runId,
        (),
        StorageError.RunMismatch(s"neptune serves run ${g.runId}, dynamodb serves run ${d.runId}")
      )
    yield g.runId

// The storage ports behind [[LocalRuntimeReads]] (Phase 15): the image stand-in and the `aws` hybrid
// differ only in which ports these are. `graphPointers` say which run the graph serves,
// `analyticsPointers` which run the analytics tables serve; in the stand-in they are the same.
final case class RuntimeReadPorts(
    graph: GraphReader,
    analytics: AnalyticsReads,
    collaboration: CollaborationReads,
    identity: Option[IdentityReads],
    vectorSearch: VectorSearch,
    semanticContext: SemanticContextStore,
    graphPointers: ActiveRunPointers,
    analyticsPointers: ActiveRunPointers
)

object RuntimeReadPorts:
  // Every port of the baked stand-in. The hybrid is this value with `graph`, `collaboration`,
  // `vectorSearch`, `semanticContext`, and `graphPointers` replaced by those of `AwsReads`.
  def of(rt: LocalRuntime): RuntimeReadPorts =
    RuntimeReadPorts(
      rt.graph,
      rt.analytics,
      rt.collaboration,
      rt.identity,
      rt.vectorSearch,
      rt.semanticContext,
      rt.pointers,
      rt.pointers
    )

object LocalRuntimeReads:
  def apply(rt: LocalRuntime, snapshot: String): LocalRuntimeReads =
    new LocalRuntimeReads(RuntimeReadPorts.of(rt), snapshot)

  def apply(ports: RuntimeReadPorts, snapshot: String): LocalRuntimeReads =
    new LocalRuntimeReads(ports, snapshot)

// [[RuntimeReads]] over the storage ports (the only production adapter here): the image stand-in and
// the `aws` hybrid share it.
final class LocalRuntimeReads private (rt: RuntimeReadPorts, val snapshot: String)
    extends RuntimeReads:

  def graphRunId: Read[String] = rt.graphPointers.scope(RunTarget.Neptune).map(_.runId)

  override def servingRun: Read[String] = ServingRun.agreed(rt.graphPointers, rt.analyticsPointers)

  def researcher(id: String): Read[Option[ResearcherNode]] = rt.graph.researcher(id)

  def researchersByName(n: String, limit: Int): Read[Vector[ResearcherNode]] =
    rt.graph.researchersByName(n, limit)

  def directCoauthors(id: String, w: YearWindow, limit: Int): Read[Vector[EvidencedLink]] =
    rt.collaboration.directCoauthors(id, w, limit)

  def pairEdge(a: String, b: String, w: YearWindow): Read[Option[EvidencedLink]] =
    rt.graph.coauthorEdge(a, b, w).flatMap {
      case None    => Right(None)
      case Some(l) =>
        val missing = StorageError.Invalid(s"edge ${l.graphEdgeId} has no coauthor-edge record")
        rt.analytics
          .coauthorEdge(l.coauthorEdgeId)
          .flatMap(_.toRight(missing).map(e => Some(EvidencedLink(l, e))))
    }

  def works(id: String, w: YearWindow, limit: Int): Read[Vector[WorkNode]] =
    rt.graph.works(id, w, limit)

  def shortestPaths(
      a: String,
      b: String,
      w: YearWindow,
      depth: Int,
      limit: Int
  ): Read[Vector[EvidencedPath]] =
    rt.collaboration.shortestPaths(a, b, w, depth, limit)

  def metrics(id: String, w: YearWindow): Read[Option[ResearcherMetrics]] =
    rt.analytics.metrics(id, w)

  def compareWindows(id: String, a: YearWindow, b: YearWindow): Read[TemporalComparison] =
    rt.analytics.compareWindows(id, a, b)

  def rankResearchers(
      m: CollaborationMetric,
      w: YearWindow,
      limit: Int
  ): Read[Ranking[ResearcherMetrics]] =
    rt.analytics.rankResearchers(m, w, limit)

  def rankBridges(w: YearWindow, limit: Int): Read[Ranking[ResearcherBridge]] =
    rt.analytics.rankBridges(w, limit)

  def membership(id: String, w: YearWindow): Read[Option[CommunityMembership]] =
    rt.analytics.membership(id, w)

  def bridge(id: String, w: YearWindow): Read[Option[ResearcherBridge]] =
    rt.analytics.bridge(id, w)

  def component(cid: String, w: YearWindow): Read[Option[ComponentRecord]] =
    rt.analytics.component(cid, w)

  def community(cid: String, w: YearWindow): Read[Option[CommunityRecord]] =
    rt.analytics.community(cid, w)

  def neighbourCommunities(
      id: String,
      w: YearWindow,
      limit: Int
  ): Read[(CrossCommunityView, Vector[NeighbourCommunity])] =
    rt.collaboration.neighbourCommunities(id, w, limit)

  def decisionsFor(id: String, limit: Int): Read[Option[Vector[MatchDecision]]] =
    rt.identity match
      case None    => Right(None)
      case Some(r) => r.byIdentifier(id, limit).map(Some(_))

  def searchVectors(
      kind: SummaryKind,
      vector: Vector[Float],
      topK: Int,
      filter: Option[VectorFilter]
  ): Read[Vector[VectorHit]] =
    rt.vectorSearch.search(kind, vector, topK, filter)

  override def searchVectorsInRun(
      runId: String,
      kind: SummaryKind,
      vector: Vector[Float],
      topK: Int,
      filter: Option[VectorFilter]
  ): Read[Vector[VectorHit]] =
    rt.vectorSearch.searchInRun(runId, kind, vector, topK, filter)

  def readContext(textRef: String): Read[SemanticContextDocument] =
    rt.semanticContext.read(textRef)

// Builds the storage settings of the local runtime from the rag configuration.
object LocalRuntimeSetup:
  def settings(
      rag: RagConfig,
      rc: RuntimeConfig,
      spec: EmbeddingModelSpec
  ): Either[Vector[String], LocalRuntimeSettings] =
    val l = rc.local
    LocalSettings.vectors(rag.vectors, spec).flatMap { vset =>
      val aws = AwsClientSettings(
        l.awsRegion,
        None,
        l.apiCallTimeoutMillis,
        l.apiCallAttemptTimeoutMillis,
        l.connectionTimeoutMillis,
        l.socketTimeoutMillis
      )
      val dynamo = DynamoDbSettings(
        l.tablePrefix,
        l.batchWriteSize,
        l.batchGetSize,
        ServiceLimits.DynamoDbMaxItemBytes,
        l.maxRejectsPerTable,
        l.querySessionTtlSeconds,
        l.entityLinkCacheTtlSeconds
      )
      val st   = StorageSettings(aws, LocalSettings.s3(rag.store), dynamo, rag.store.retry)
      val s    = LocalRuntimeSettings(st, l.neptune, vset, l.reads, l.indexPrefix, l.identity)
      val errs = LocalRuntimeSettings.errors(s)
      if errs.isEmpty then Right(s) else Left(errs)
    }
