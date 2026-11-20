package scholarchain.core

import Fixtures.*

/**
 * Phase 6 (work order 04): representative valid Spark export records. IDs and hashes are built with
 * the core functions here; `ExportContractSuite` pins each of them to a frozen known-answer
 * literal, computed with the project's own functions through sbt (as for the Phase 4 pipeline IDs),
 * and the frozen wire examples pin the full encodings.
 */
object ExportFixtures:

  def right[A](e: Either[String, A]): A =
    e.fold(msg => throw new IllegalStateException(msg), identity)

  val Policy     = "graph-v1+er-v3+scholarchain-spark-graph-v2"
  val WindowName = "2015-2026"

  val R1 = OpenAlexAuthor  // openalex:A123
  val R2 = OrcidResearcher // orcid:0000-0002-1825-0097
  val R3 = ScResearcherId  // sc:r:v1:...; ordinal order R1 < R2 < R3

  def dprov(version: String, recordId: String, hash: Option[String] = None): Provenance =
    Provenance(SourceType.ScholarChain, Snapshot, recordId, RunIdValue, Some(Policy), hash, version)

  val CommunityA = right(CommunityId.derive(Seq(R2, R1)))
  val CommunityC = right(CommunityId.derive(Seq(R3)))

  val ComponentRec: ComponentRecord = ComponentRecord(
    schemaVersion = "component-v1",
    componentId = right(ComponentId.derive(Seq(R3, R2, R1))),
    window = Window,
    componentSize = 3,
    provenance = dprov("component-v1", s"components/$WindowName/component:$R1")
  )

  val MembershipRec: CommunityMembership = CommunityMembership(
    schemaVersion = "community-membership-v1",
    researcherId = R2,
    window = Window,
    communityId = CommunityA,
    communitySize = 2,
    provenance = dprov("community-membership-v1", s"community-membership/$WindowName/$R2")
  )

  val CommunityRec: CommunityRecord = CommunityRecord(
    schemaVersion = "community-v1",
    communityId = CommunityA,
    window = Window,
    communitySize = 2,
    internalEdges = 1,
    internalWeight = 3.0,
    degreeSum = 3,
    weightedDegreeSum = 5.0,
    algorithm = "weighted-label-propagation",
    algorithmParameters = Map("maxIterations" -> "30", "minChangeFraction" -> "0.001"),
    iterations = 12,
    converged = true,
    provenance = dprov("community-v1", s"communities/$WindowName/$CommunityA")
  )

  val Edge12 = right(CoauthorEdgeId.derive(R1, R2, Window, Policy))
  val Edge23 = right(CoauthorEdgeId.derive(R2, R3, Window, Policy))

  val CrossEdgeRec: CrossCommunityEdge = CrossCommunityEdge(
    schemaVersion = "cross-community-edge-v1",
    edgeId = Edge23,
    researcherA = R2,
    researcherB = R3,
    window = Window,
    communityA = CommunityA,
    communityB = CommunityC,
    weight = 2.0,
    provenance = dprov("cross-community-edge-v1", s"cross-community-edges/$WindowName/$Edge23")
  )

  // R2: one edge into its own community (weight 3) and one into community C (weight 2), so
  // P = 1 - (1/2)^2 - (1/2)^2 = 0.5 and weighted P = 1 - (3/5)^2 - (2/5)^2 = 0.48.
  val BridgeRec: ResearcherBridge = ResearcherBridge(
    schemaVersion = "researcher-bridge-v1",
    researcherId = R2,
    window = Window,
    communityId = CommunityA,
    degree = 2,
    weightedDegree = 5.0,
    crossCommunityDegree = 1,
    crossCommunityWeight = 2.0,
    distinctNeighbourCommunities = 1,
    participationCoefficient = Some(0.5),
    weightedParticipationCoefficient = Some(0.48),
    provenance = dprov("researcher-bridge-v1", s"researcher-bridges/$WindowName/$R2")
  )

  val MaxDepth    = 12
  val FrontierCap = 100000L

  val PathId = right(PathResultId.derive(R1, R3, Window, MaxDepth, FrontierCap, Policy))

  val PathRec: PathResult = PathResult(
    schemaVersion = "path-result-v1",
    pathResultId = PathId,
    pairId = "sampled-largest-component-000",
    selectionReason = "SAMPLED_LARGEST_COMPONENT",
    sourceResearcherId = R1,
    targetResearcherId = R3,
    window = Window,
    status = PathStatus.Found,
    pathLength = Some(2),
    researcherIds = Vector(R1, R2, R3),
    hopEdgeIds = Vector(Edge12, Edge23),
    searchDepth = Some(2),
    maxDepth = MaxDepth,
    frontierCap = FrontierCap,
    provenance = dprov("path-result-v1", s"path-results/$WindowName/sampled-largest-component-000")
  )

  val Hop1: PathHopEvidence = PathHopEvidence(
    schemaVersion = "path-hop-v1",
    pathResultId = PathId,
    hopIndex = 1,
    fromResearcherId = R1,
    toResearcherId = R2,
    window = Window,
    edgeId = Edge12,
    jointPublicationCount = 3,
    supportingWorkIds = Vector(WorkIdValue, "dblp:conf/example/Example2021"),
    pairWorkPointer = s"coauthor-pair-works/$R1/$R2",
    provenance = dprov("path-hop-v1", s"path-hops/$WindowName/sampled-largest-component-000/1")
  )

  val Hop2: PathHopEvidence = Hop1.copy(
    hopIndex = 2,
    fromResearcherId = R2,
    toResearcherId = R3,
    edgeId = Edge23,
    jointPublicationCount = 2,
    supportingWorkIds = Vector("dblp:conf/example/Example2022"),
    pairWorkPointer = s"coauthor-pair-works/$R2/$R3",
    provenance = dprov("path-hop-v1", s"path-hops/$WindowName/sampled-largest-component-000/2")
  )

  val ProfileText     = "Ada Example has 2 distinct coauthors in the 2015 to 2026 window."
  val ProfileTemplate = "researcher-profile-template-v1"
  val ProfileHash     = StableHash.contentHash(ProfileText)
  val MetricRowKey    = s"researcher-metrics/$WindowName/$R2"

  val SummaryRec: SemanticSummary = SemanticSummary(
    schemaVersion = "semantic-summary-v1",
    summaryId = SemanticSummaryId
      .derive(SummaryKind.ResearcherProfile, Seq(R2), Some(Window), ProfileTemplate),
    summaryKind = SummaryKind.ResearcherProfile,
    subjectIds = Vector(R2),
    window = Some(Window),
    templateVersion = ProfileTemplate,
    text = ProfileText,
    contentHash = ProfileHash,
    evidenceIds = Vector(MetricRowKey, Edge12),
    provenance = dprov("semantic-summary-v1", MetricRowKey, Some(ProfileHash))
  )

  val CanonicalTitle = "Example Distributed Systems Paper"

  val CanonicalWorkRec: CanonicalWork = CanonicalWork(
    schemaVersion = "canonical-work-v1",
    workId = WorkIdValue,
    title = CanonicalTitle,
    normalizedTitle = "example distributed systems paper",
    year = Some(2024),
    venueId = Some("dblp-venue:conf/example"),
    doi = Some("10.1234/example.2024"),
    arxivId = None,
    memberWorkIds = Vector(WorkIdValue, "openalex:W123"),
    sourceRecords =
      Vector(WorkSourceRef(SourceType.Dblp, DblpKey), WorkSourceRef(SourceType.OpenAlex, "W123")),
    sourceRecordCount = 2,
    yearConflict = false,
    provenance = Provenance(
      SourceType.Dblp,
      Snapshot,
      DblpKey,
      RunIdValue,
      Some(Policy),
      Some(StableHash.contentHash(CanonicalTitle)),
      "canonical-work-v1"
    )
  )

  val RunHash = RunManifestHash.compute(Manifest)

  val SummaryTableHash =
    TableContentHash.compute(Seq(ChunkHash, MetricHash, ClaimHash, SummaryHash))

  // Repair 03: a second researcher-profile summary, so the frozen manifest entry describes a real
  // two-row table whose logical hash core can recompute.
  val ProfileText2  = "Example Author A has 1 distinct coauthor in the 2015 to 2026 window."
  val ProfileHash2  = StableHash.contentHash(ProfileText2)
  val MetricRowKey2 = s"researcher-metrics/$WindowName/$R1"

  val SummaryRec2: SemanticSummary = SummaryRec.copy(
    summaryId = SemanticSummaryId
      .derive(SummaryKind.ResearcherProfile, Seq(R1), Some(Window), ProfileTemplate),
    subjectIds = Vector(R1),
    text = ProfileText2,
    contentHash = ProfileHash2,
    evidenceIds = Vector(MetricRowKey2, Edge12),
    provenance = dprov("semantic-summary-v1", MetricRowKey2, Some(ProfileHash2))
  )

  val SummaryRows: Vector[SemanticSummary] = Vector(SummaryRec, SummaryRec2)

  val SummaryLogicalHash: String = LogicalTableHash.compute(SummaryRows)

  val SummaryEntry: LoadManifestEntry = LoadManifestEntry(
    tableName = "summaries/researcher-profiles",
    recordKind = "semantic-summary",
    recordSchemaVersion = "semantic-summary-v1",
    format = FileFormat.JsonLines,
    path = "summaries/researcher-profiles/",
    partitionColumns = Vector("windowName"),
    rowCount = 2,
    fileCount = 4,
    fileContentHash = SummaryTableHash,
    logicalContentHash = SummaryLogicalHash,
    logicalHashVersion = "logical-table-v1",
    neptune = None,
    dynamoDb = None,
    s3Vectors = Some(
      S3VectorsLoadSpec(
        summaryKind = SummaryKind.ResearcherProfile,
        keyField = "summaryId",
        textField = "text",
        contentHashField = "contentHash",
        metadataFields = Vector(
          "summaryKind",
          "subjectIds",
          "windowKey",
          "windowStartYear",
          "windowEndYear",
          "templateVersion",
          "evidenceIds"
        )
      )
    )
  )

  val ManifestWindows: Vector[NamedYearWindow] =
    Vector(
      NamedYearWindow(WindowName, Window),
      NamedYearWindow("all-years", YearWindow(1900, 2100))
    )

  def manifest(target: LoadTarget, entries: Vector[LoadManifestEntry]): LoadManifest =
    LoadManifest(
      schemaVersion = "load-manifest-v3",
      manifestId = LoadManifestId.derive(target, RunIdValue, RunHash, Policy),
      target = target,
      runManifestHash = RunHash,
      codeVersion = "scholarchain-spark-graph-v2",
      windows = ManifestWindows,
      entries = entries,
      provenance = dprov("load-manifest-v3", s"spark-graph/run_id=$RunIdValue/run-manifest.json")
    )

  val VectorManifestRec: LoadManifest = manifest(LoadTarget.S3Vectors, Vector(SummaryEntry))

  val GraphEdgeId12: String = "ge:" + "1" * StableHash.IdHexLength

  /** One Neptune openCypher CSV row: header name to the value the cell is written from. */
  val NeptuneRow: RowValue = RowValue.obj(
    ":ID"                        -> RowValue.Text(GraphEdgeId12),
    ":START_ID"                  -> RowValue.Text(R1),
    ":END_ID"                    -> RowValue.Text(R2),
    ":TYPE"                      -> RowValue.Text("COAUTHORED_WITH"),
    "window:String"              -> RowValue.Text(WindowName),
    "startYear:Int"              -> RowValue.Int64(2015),
    "endYear:Int"                -> RowValue.Int64(2026),
    "jointPublicationCount:Long" -> RowValue.Int64(3),
    "weight:Double"              -> RowValue.Float64(3.0),
    "firstYear:Int"              -> RowValue.Int64(2021),
    "lastYear:Int"               -> RowValue.Int64(2024),
    "coauthorEdgeId:String"      -> RowValue.Text(Edge12)
  )

  val NeptuneEntry: LoadManifestEntry = LoadManifestEntry(
    tableName = "neptune/coauthored-with",
    recordKind = "coauthor-edge",
    recordSchemaVersion = "coauthor-edge-v1",
    format = FileFormat.CsvNeptuneOpenCypher,
    path = "neptune/edges/coauthored-with/",
    partitionColumns = Vector.empty,
    rowCount = 1,
    fileCount = 2,
    fileContentHash = TableContentHash.compute(Seq(ChunkHash, MetricHash)),
    logicalContentHash = LogicalTableHash.computeRows(Seq(NeptuneRow)),
    logicalHashVersion = "logical-table-v1",
    neptune = Some(NeptuneLoadSpec(GraphElementRole.Edge, "COAUTHORED_WITH")),
    dynamoDb = None,
    s3Vectors = None
  )

  val NeptuneManifestRec: LoadManifest = manifest(LoadTarget.Neptune, Vector(NeptuneEntry))

  val DynamoEntry: LoadManifestEntry = LoadManifestEntry(
    tableName = "metrics/researcher-metrics",
    recordKind = "researcher-metrics",
    recordSchemaVersion = "researcher-metrics-v1",
    format = FileFormat.JsonLines,
    path = "metrics/researcher-metrics/",
    partitionColumns = Vector("windowName"),
    rowCount = 0,
    fileCount = 0,
    fileContentHash = TableContentHash.compute(Nil),
    logicalContentHash = LogicalTableHash.Empty,
    logicalHashVersion = "logical-table-v1",
    neptune = None,
    dynamoDb = Some(DynamoDbLoadSpec("researcher-metrics", "researcherId", Some("windowKey"))),
    s3Vectors = None
  )

  val DynamoManifestRec: LoadManifest = manifest(LoadTarget.DynamoDb, Vector(DynamoEntry))

  val S3Entry: LoadManifestEntry =
    DynamoEntry.copy(
      tableName = "paths/path-results",
      recordKind = "path-result",
      recordSchemaVersion = "path-result-v1",
      format = FileFormat.Parquet,
      path = "paths/path-results",
      dynamoDb = None
    )

  val S3ManifestRec: LoadManifest = manifest(LoadTarget.S3, Vector(S3Entry))

  // Phase 11 (work order 23, ruling 3): load-manifest-v3.1, the same run with runId and the
  // expected rows per serving store (Neptune 1, DynamoDB 0, S3 Vectors 2, from the entries above).
  val RunCounts: StoreCounts = StoreCounts(neptune = 1, dynamoDb = 0, s3Vectors = 2)

  def manifestV31(target: LoadTarget, entries: Vector[LoadManifestEntry]): LoadManifest =
    val m = manifest(target, entries)
    m.copy(
      schemaVersion = LoadManifest.V3_1,
      provenance = m.provenance.copy(schemaVersion = LoadManifest.V3_1),
      runId = Some(m.provenance.runId),
      expectedCounts = Some(RunCounts)
    )

  val VectorManifestV31Rec: LoadManifest  = manifestV31(LoadTarget.S3Vectors, Vector(SummaryEntry))
  val NeptuneManifestV31Rec: LoadManifest = manifestV31(LoadTarget.Neptune, Vector(NeptuneEntry))
  val DynamoManifestV31Rec: LoadManifest  = manifestV31(LoadTarget.DynamoDb, Vector(DynamoEntry))
  val S3ManifestV31Rec: LoadManifest      = manifestV31(LoadTarget.S3, Vector(S3Entry))

  /** The complete v3.1 manifest set of the run. */
  val RunManifestSetV31: Vector[LoadManifest] =
    Vector(NeptuneManifestV31Rec, DynamoManifestV31Rec, VectorManifestV31Rec, S3ManifestV31Rec)
