package scholarchain.storage

import scholarchain.core.*
import scholarchain.core.config.VectorIndexes
import scholarchain.storage.fake.*
import Fixtures.*

/** Small embedding and vector fixtures (fakes only, no network). */
object EmbeddingFixtures:
  val Dim      = 8
  val Template = "researcher-profile-v1"
  val Dir      = "load/s3-vectors/researcher-profile"

  val Indexes = VectorIndexes(
    "researcher-profile-v1",
    "collaboration-community-v1",
    "paper-abstract-v1",
    "collaboration-path-v1",
    "topic-institution-summary-v1"
  )

  val vset = S3VectorsSettings(
    vectorBucket = "sc-vectors",
    indexes = Indexes,
    dimension = Dim,
    distanceMetric = DistanceMetric.Cosine,
    putBatchSize = 500,
    maxRequestBytes = ServiceLimits.VectorMaxRequestBytes,
    getBatchSize = 100,
    minPutIntervalMillis = 200,
    maxFilterableMetadataBytes = 2048,
    maxInValues = 10,
    maxFilterConstraints = 100,
    maxTopK = 50,
    maxRejects = 10,
    embeddingModelId = "voyage-4-lite",
    embeddingModelVersion = "v1",
    embeddingProvider = "voyage",
    maxMetadataListValues = 10
  )

  val eset = EmbeddingSettings(
    vset.embeddingModel,
    maxTextsPerBatch = 100,
    maxTokensPerBatch = 100000L,
    maxTokensPerText = 4000,
    maxCallsPerRun = 100,
    tokenBudgetPerRun = 1000000L,
    minCallIntervalMillis = 50L
  )

  def profile(researcher: String, text: String, run: String = RunA): SemanticSummary =
    val hash = StableHash.contentHash(text)
    SemanticSummary(
      RecordKind.SemanticSummary.current,
      SemanticSummaryId
        .derive(SummaryKind.ResearcherProfile, Vector(researcher), Some(Window), Template),
      SummaryKind.ResearcherProfile,
      Vector(researcher),
      Some(Window),
      Template,
      text,
      hash,
      Vector(s"researcher-metrics/$WindowNm/$researcher"),
      Provenance(
        SourceType.ScholarChain,
        Snapshot,
        s"summaries/$researcher",
        run,
        Some(Policy),
        Some(hash),
        RecordKind.SemanticSummary.current
      )
    )

  /** `n` profiles with distinct researchers and texts of about 28 characters (7 tokens at 4). */
  def profiles(n: Int, run: String = RunA): Vector[SemanticSummary] =
    (1 to n).toVector.map(i =>
      profile(s"openalex:A$i", f"Researcher $i%04d wrote $i%04d papers.", run)
    )

  def files(lines: Vector[String]): Map[String, String] =
    Map(
      s"$Dir/windowName=$WindowNm/part-00000-c000.json" -> lines.map(_ + "\n").mkString,
      s"$Dir/_SUCCESS"                                  -> ""
    )

  def exportOf(records: Vector[SemanticSummary]): ExportFiles =
    InMemoryExportFiles(files(records.map(Json.encode(_))))

  def vectorManifest(
      records: Vector[SemanticSummary],
      rm: RunManifest = runManifest
  ): LoadManifest =
    val e = LoadManifestEntry(
      tableName = "summaries/researcher-profiles",
      recordKind = RecordKind.SemanticSummary.family,
      recordSchemaVersion = RecordKind.SemanticSummary.current,
      format = FileFormat.JsonLines,
      path = Dir,
      partitionColumns = Vector("windowName"),
      rowCount = records.size.toLong,
      fileCount = 1,
      fileContentHash = StableHash.contentHash(records.map(Json.encode(_)).mkString("\n")),
      logicalContentHash =
        if records.isEmpty then LogicalTableHash.Empty else LogicalTableHash.compute(records),
      logicalHashVersion = LogicalTableHash.Version,
      neptune = None,
      dynamoDb = None,
      s3Vectors = Some(
        S3VectorsLoadSpec(
          SummaryKind.ResearcherProfile,
          "summaryId",
          "text",
          "contentHash",
          VectorMetadata.ManifestFields
        )
      )
    )
    val m = manifest(Vector(e), rm)
    m.copy(
      target = LoadTarget.S3Vectors,
      manifestId =
        LoadManifestId.derive(LoadTarget.S3Vectors, m.provenance.runId, m.runManifestHash, Policy)
    )

  val request = EmbeddingRunRequest("abc123", 1, "embed-1")

  /**
   * One embedding environment over the given stores (the fakes by default). `objects`, `kv`, and
   * `vectors` may be shared between environments, as two runs or two configurations share the cache
   * and the ledger.
   */
  final class Env(
      val settings: S3VectorsSettings = vset,
      val embedding: EmbeddingSettings = eset,
      overrides: Map[String, Vector[Float]] = Map.empty,
      val objects: ObjectStore = InMemoryObjectStore(Set("rag-b", "log-b")),
      val kv: KeyValueStore = InMemoryKeyValueStore(runtimeSchemas),
      vectorStore: Option[VectorReader & VectorWriter] = None,
      val time: FakeTime = FakeTime(1000)
  ):
    val r         = retrier(time)
    val memory    = InMemoryVectorStore()
    val vectors   = vectorStore.getOrElse(memory)
    val embedder  = DeterministicEmbedder(embedding.model, overrides)
    val once      = WriteOnceObjects(objects, s3, r)
    val contexts  = SemanticContextStore(once, s3)
    val cache     = ObjectStoreEmbeddingCache(objects, s3.location(S3Area.SemanticContext), r)
    val registry  = ArtifactRegistry(kv, names, r, ArtifactRegistry.VectorIndexNamespace)
    val pointers  = Fixtures.pointers(kv, time)
    val ledger    = RunLedger(kv, names, r)
    val estimator = CharTokenEstimator(4)
    val planner   = EmbeddingWorkPlanner(settings, embedding, contexts, estimator, cache)
    val runner    =
      EmbeddingWorkRunner(planner, embedder, cache, once, ledger, embedding, r, time, time)
    if vectorStore.isEmpty then
      VectorIndexSpecs.all(settings).foreach(memory.createIndex(settings.vectorBucket, _))
    val loader = VectorIndexLoader(
      vectors,
      vectors,
      cache,
      contexts,
      once,
      registry,
      pointers,
      settings,
      r,
      time,
      time
    )
    val ingestion = VectorIngestion(runner, loader)
    val search    = VectorSearch(vectors, settings, pointers, r)

    def run(
        records: Vector[SemanticSummary],
        req: EmbeddingRunRequest = request,
        rm: RunManifest = runManifest
    ): EmbeddingRunReport =
      runner
        .run(vectorManifest(records, rm), exportOf(records), req)
        .fold(e => throw AssertionError(e.message), identity)
