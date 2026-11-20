package scholarchain.storage

import scholarchain.core.*
import scholarchain.storage.fake.*

/** Deterministic clock and sleeper: sleeping advances the clock; no wall-clock time passes. */
final class FakeTime(start: Long) extends Clock with Sleeper:
  private var now                 = start
  val sleeps                      = scala.collection.mutable.ArrayBuffer.empty[Long]
  def nowMillis(): Long           = now
  def advance(millis: Long): Unit = now += millis
  def sleep(millis: Long): Unit   =
    sleeps += millis
    now += millis

/** Small hand-built core records and settings for the storage tests (no slice data). */
object Fixtures:
  def right[A](e: Either[String, A]): A = e.fold(m => throw new IllegalStateException(m), identity)

  val Policy   = "graph-v1"
  val RunA     = "run-" + "a" * 32
  val RunB     = "run-" + "b" * 32
  val Snapshot = "2026-11-01"
  val Window   = YearWindow(2015, 2026)
  val WindowNm = "2015-2026"
  val R1       = "openalex:A1"
  val R2       = "openalex:A2"
  val R3       = "openalex:A3"
  val Work1    = "dblp:conf/icse/A21"

  def prov(version: String, id: String, run: String = RunA): Provenance =
    Provenance(SourceType.ScholarChain, Snapshot, id, run, Some(Policy), None, version)

  def component(anchor: String, size: Long, recordId: String = "components/x"): ComponentRecord =
    ComponentRecord(
      "component-v1",
      ComponentId.prefix + anchor,
      Window,
      size,
      prov("component-v1", recordId)
    )

  def membership(researcher: String): CommunityMembership =
    CommunityMembership(
      "community-membership-v1",
      researcher,
      Window,
      CommunityId.prefix + R1,
      2,
      prov("community-membership-v1", s"m/$researcher")
    )

  val Edge12 = right(CoauthorEdgeId.derive(R1, R2, Window, Policy))

  val EdgeRec = CoauthorEdge(
    "coauthor-edge-v1",
    Edge12,
    R1,
    R2,
    Window,
    2,
    YearWindow(2016, 2020),
    1.5,
    Vector(Work1),
    prov("coauthor-edge-v1", "pairs/1")
  )

  val MetricsRec = ResearcherMetrics(
    "researcher-metrics-v1",
    R1,
    Window,
    3,
    1,
    2,
    1.5,
    2,
    Vector(Work1),
    1.5,
    ComponentId.prefix + R1,
    Some(CommunityId.prefix + R1),
    Some(BridgeMetric("approx", 0.25)),
    Some(1),
    prov("researcher-metrics-v1", "metrics/1")
  )

  val CommunityRec = CommunityRecord(
    "community-v1",
    CommunityId.prefix + R1,
    Window,
    2,
    1,
    1.5,
    2,
    3.0,
    "label-propagation",
    Map("maxIterations" -> "20"),
    3,
    true,
    prov("community-v1", "communities/1")
  )

  val BridgeRec = ResearcherBridge(
    "researcher-bridge-v1",
    R1,
    Window,
    CommunityId.prefix + R1,
    1,
    1.5,
    0,
    0.0,
    0,
    Some(0.0),
    Some(0.0),
    prov("researcher-bridge-v1", "bridges/1")
  )

  val PathId = right(PathResultId.derive(R1, R2, Window, 3, 100L, Policy))

  val PathRec = PathResult(
    "path-result-v1",
    PathId,
    "pair-000",
    "CONFIGURED",
    R1,
    R2,
    Window,
    PathStatus.Found,
    Some(1),
    Vector(R1, R2),
    Vector(Edge12),
    Some(1),
    3,
    100L,
    prov("path-result-v1", "paths/1")
  )

  val HopRec = PathHopEvidence(
    "path-hop-v1",
    PathId,
    1,
    R1,
    R2,
    Window,
    Edge12,
    2,
    Vector(Work1),
    "pairs/1",
    prov("path-hop-v1", "hops/1")
  )

  // ---- Settings ------------------------------------------------------------------------------

  val retry = RetrySettings(
    maxAttempts = 4,
    baseDelayMillis = 100,
    maxDelayMillis = 1000,
    totalDeadlineMillis = 60000
  )

  def dynamo(
      maxItemBytes: Long = ServiceLimits.DynamoDbMaxItemBytes,
      maxRejects: Int = 10
  ): DynamoDbSettings =
    DynamoDbSettings("sc-test-", 25, 100, maxItemBytes, maxRejects, 3600, 7200)

  val s3 = S3Settings(
    S3Location("raw-b", "raw/"),
    S3Location("cur-b", "curated/"),
    S3Location("graph-b", "graph/"),
    S3Location("rag-b", "semantic-context/"),
    S3Location("rep-b", "reports/"),
    S3Location("log-b", "logs/"),
    maxMetadataBytes = 2048,
    listPageSize = 2
  )

  val names = TableNames("sc-test-")

  def retrier(time: FakeTime, settings: RetrySettings = retry): Retrier =
    Retrier(settings, time, time, java.util.Random(7L))

  def physical(logical: String): String = right(names.physical(logical))

  def pointers(store: KeyValueStore, time: FakeTime): ActiveRunPointers =
    ActiveRunPointers(store, names, retrier(time), time)

  /** A run scope made directly, as only tests may (production code gets one from the pointer). */
  def scopeOf(target: RunTarget, runId: String): RunScope = RunScope(target, runId)

  def runtimeSchemas: Map[String, KeySchema] =
    RuntimeTableSpecs.all.map(t => physical(t.logical) -> t.keySchema).toMap

  // ---- Manifests -----------------------------------------------------------------------------

  val runManifest =
    RunManifest("run-manifest-v1", "spark-graph", "abc123", 1, Vector("in"), Map.empty, "nonce-1")

  /** A table of one manifest: its records and its DynamoDB details. */
  final case class Table(
      name: String,
      kind: RecordKind,
      spec: DynamoDbLoadSpec,
      lines: Vector[String],
      records: Vector[Product],
      windowed: Boolean = true
  ):
    def dir: String = s"load/dynamodb/${spec.logicalTable}"

    def files: Map[String, String] =
      val sub = if windowed then s"$dir/windowName=$WindowNm" else dir
      Map(s"$sub/part-00000-c000.json" -> lines.map(_ + "\n").mkString)

  def table[A <: Product: upickle.default.ReadWriter](
      kind: RecordKind,
      logical: String,
      pk: String,
      sk: Option[String],
      records: Vector[A]
  ): Table =
    Table(
      s"t/$logical",
      kind,
      DynamoDbLoadSpec(logical, pk, sk),
      records.map(Json.encode(_)),
      records
    )

  def components(records: ComponentRecord*): Table =
    table(RecordKind.Component, "components", "componentId", Some("windowKey"), records.toVector)

  def memberships(records: CommunityMembership*): Table =
    table(
      RecordKind.CommunityMembership,
      "community-membership",
      "researcherId",
      Some("windowKey"),
      records.toVector
    )

  def entry(t: Table, rowCountOverride: Option[Long] = None): LoadManifestEntry =
    LoadManifestEntry(
      tableName = t.name,
      recordKind = t.kind.family,
      recordSchemaVersion = t.kind.current,
      format = FileFormat.JsonLines,
      path = t.dir,
      partitionColumns = if t.windowed then Vector("windowName") else Vector.empty,
      // rowCount counts the lines Spark wrote, rejected lines included (repair 01, M1)
      rowCount = rowCountOverride.getOrElse(t.lines.size.toLong),
      fileCount = 1,
      fileContentHash = StableHash.contentHash(t.lines.mkString("\n")),
      logicalContentHash =
        if t.records.isEmpty then LogicalTableHash.Empty else LogicalTableHash.compute(t.records),
      logicalHashVersion = LogicalTableHash.Version,
      neptune = None,
      dynamoDb = Some(t.spec),
      s3Vectors = None
    )

  /** The expected counts of a run whose only serving store is `target`, with `rows` rows there. */
  def countsOnly(target: LoadTarget, rows: Long): StoreCounts = target match
    case LoadTarget.Neptune   => StoreCounts(rows, 0L, 0L)
    case LoadTarget.DynamoDb  => StoreCounts(0L, rows, 0L)
    case LoadTarget.S3Vectors => StoreCounts(0L, 0L, rows)
    case LoadTarget.S3        => StoreCounts(0L, 0L, 0L)

  /**
   * A `load-manifest-v3.1` manifest of `target` (Phase 11): `runId` and `expectedCounts` set. With
   * no `counts`, the run's only serving store is `target`, which expects the entries' rows.
   */
  def manifest(
      entries: Vector[LoadManifestEntry],
      rm: RunManifest = runManifest,
      target: LoadTarget = LoadTarget.DynamoDb,
      counts: Option[StoreCounts] = None
  ): LoadManifest =
    val runId = RunId.derive(rm)
    val hash  = RunManifestHash.compute(rm)
    new LoadManifest(
      LoadManifest.V3_1,
      LoadManifestId.derive(target, runId, hash, Policy),
      target,
      hash,
      "abc123",
      Vector(NamedYearWindow(WindowNm, Window)),
      entries,
      Provenance(
        SourceType.ScholarChain,
        Snapshot,
        "run-manifest.json",
        runId,
        Some(Policy),
        None,
        LoadManifest.V3_1
      ),
      Some(runId),
      Some(counts.getOrElse(countsOnly(target, entries.map(_.rowCount).sum)))
    )

  /** Record a load state directly, as only a test may (production code records it by loading). */
  def putState(store: KeyValueStore, p: ActiveRunPointers, s: LoadState): Unit =
    store
      .put(physical("artifact-registry"), p.states.toItem(s), None)
      .fold(e => throw IllegalStateException(e.message), identity)

  def completeState(target: RunTarget, runId: String, manifestId: String = "lm:test"): LoadState =
    LoadState(
      target,
      runId,
      manifestId,
      LoadRunStatus.Complete,
      0L,
      0L,
      1L,
      "2026-11-18T00:00:00Z",
      None
    )

  /** A fake store with the runtime tables and the tables of `ts`. */
  def store(ts: Table*): InMemoryKeyValueStore =
    val analytics = ts.map { t =>
      val codec = AnalyticsCodecs.forFamily(t.kind.family).get
      physical(t.spec.logicalTable) -> right(codec.keySchema(t.spec))
    }
    val rank = ts.map(t =>
      physical(t.spec.logicalTable) -> right(RankIndexes.indexesOf(t.spec.logicalTable, indexNames))
    )
    InMemoryKeyValueStore(
      runtimeSchemas ++ analytics,
      ServiceLimits.DynamoDbQueryPageBytes,
      rank.filter(_._2.nonEmpty).toMap + (physical(RuntimeTableSpecs.EntityLinkCache.logical) ->
        Vector(EntityLinkCache.byTarget(byTargetIndex)))
    )

  /** Physical secondary index names of the tests (`dynamodb.index-prefix` = `ix-`). */
  val indexNames    = IndexNames("ix-")
  val byTargetIndex = right(indexNames.physical(EntityLinkCache.ByTargetIndex))

  // ---- Runtime records -----------------------------------------------------------------------

  val Decision = MatchDecision(
    "match-decision-v1",
    "dblp-person:Ada%20Lovelace",
    R1,
    Map("name" -> 0.9),
    Vector("r1"),
    None,
    None,
    MatchOutcome.Accepted,
    0.95,
    Vector("EXACT_NAME"),
    "2026-11-17T00:00:00Z",
    Provenance(
      SourceType.ScholarChain,
      Snapshot,
      "er/1",
      RunA,
      Some("er-v3"),
      None,
      "match-decision-v1"
    )
  )

  val Plan = QueryPlan(
    "query-plan-v1",
    "q-1",
    QueryOperation.ResearcherProfile,
    Window,
    Vector(R1),
    Vector.empty,
    Vector.empty,
    Vector.empty,
    None,
    Map.empty,
    QueryBounds(10, 5, 3),
    Provenance(SourceType.ScholarChain, Snapshot, "q-1", RunA, None, None, "query-plan-v1")
  )

  val EvidenceText = "Ada has three publications."
  val EvidenceHash = StableHash.contentHash(EvidenceText)
  val Evidence     = EvidenceItem(
    "evidence-v1",
    EvidenceId.derive(R1, Snapshot, EvidenceType.MetricRecord.wire, 0, EvidenceHash),
    EvidenceType.MetricRecord,
    R1,
    None,
    0,
    "dynamodb://researcher-metrics/1",
    None,
    None,
    1.0,
    Some(EvidenceText),
    Provenance(
      SourceType.ScholarChain,
      Snapshot,
      "metrics/1",
      RunA,
      None,
      Some(EvidenceHash),
      "evidence-v1"
    )
  )

  val Bundle = EvidenceBundle(
    "evidence-bundle-v1",
    EvidenceBundleId.derive("q-1", Vector(Evidence.evidenceId)),
    "q-1",
    Vector(Evidence),
    Vector.empty,
    Provenance(SourceType.ScholarChain, Snapshot, "q-1", RunA, None, None, "evidence-bundle-v1")
  )

  def answer(summary: String): AnswerResponse =
    AnswerResponse(
      "answer-response-v2",
      "q-1",
      summary,
      Window,
      Vector.empty,
      Vector.empty,
      Vector(Evidence.evidenceId),
      Provenance(
        SourceType.ScholarChain,
        Snapshot,
        "q-1",
        RunA,
        None,
        Some(StableHash.contentHash(summary)),
        "answer-response-v2"
      )
    )
