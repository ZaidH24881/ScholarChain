package scholarchain.storage

import scholarchain.core.*
import scholarchain.core.config.{OpenSearchConfig, VectorIndexes}
import scholarchain.storage.fake.*
import Fixtures.*

class S3VectorsSuite extends munit.FunSuite:

  private val Template = "researcher-profile-v1"
  private val Dim      = 8

  private def profile(researcher: String, text: String, run: String = RunA): SemanticSummary =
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

  private val Dir = "load/s3-vectors/researcher-profile"

  private def files(lines: Vector[String]): Map[String, String] =
    Map(
      s"$Dir/windowName=$WindowNm/part-00000-c000.json" -> lines.map(_ + "\n").mkString,
      s"$Dir/_SUCCESS"                                  -> ""
    )

  private def vectorManifest(
      records: Vector[SemanticSummary],
      rm: RunManifest = runManifest,
      rows: Option[Long] = None
  ) =
    val e = LoadManifestEntry(
      tableName = "summaries/researcher-profiles",
      recordKind = RecordKind.SemanticSummary.family,
      recordSchemaVersion = RecordKind.SemanticSummary.current,
      format = FileFormat.JsonLines,
      path = Dir,
      partitionColumns = Vector("windowName"),
      rowCount = rows.getOrElse(records.size.toLong),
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

  private val Indexes = VectorIndexes(
    "researcher-profile-v1",
    "collaboration-community-v1",
    "paper-abstract-v1",
    "collaboration-path-v1",
    "topic-institution-summary-v1"
  )

  private val vset = S3VectorsSettings(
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
    embeddingModelId = "test.embedding-model",
    embeddingModelVersion = "v1"
  )

  private final class Env(
      settings: S3VectorsSettings = vset,
      overrides: Map[String, Vector[Float]] = Map.empty
  ):
    val time     = FakeTime(1000)
    val r        = retrier(time)
    val vectors  = InMemoryVectorStore()
    val objects  = InMemoryObjectStore(Set("rag-b", "log-b"))
    val kv       = InMemoryKeyValueStore(runtimeSchemas)
    val embedder = DeterministicEmbedder(
      settings.embeddingModelId,
      settings.embeddingModelVersion,
      Dim,
      overrides
    )
    val once     = WriteOnceObjects(objects, s3, r)
    val contexts = SemanticContextStore(once, s3)
    val registry = ArtifactRegistry(kv, names, r, ArtifactRegistry.VectorIndexNamespace)
    VectorIndexSpecs.all(settings).foreach(vectors.createIndex(settings.vectorBucket, _))
    val loader =
      VectorIndexLoader(
        vectors,
        vectors,
        embedder,
        contexts,
        once,
        registry,
        settings,
        r,
        time,
        time
      )
    def load(records: Vector[SemanticSummary], rm: RunManifest = runManifest): IndexLoadResult =
      loadLines(records.map(Json.encode(_)), records, rm)
    def loadLines(
        lines: Vector[String],
        records: Vector[SemanticSummary],
        rm: RunManifest = runManifest,
        rows: Option[Long] = None
    ) =
      loader
        // rowCount counts the lines written, rejected lines included (repair 01, M1)
        .load(
          vectorManifest(records, rm, rows.orElse(Some(lines.size.toLong))),
          InMemoryExportFiles(files(lines))
        )
        .fold(e => fail(e.message), _.indexes.head)
    def keys                = vectors.keys("sc-vectors", "researcher-profile-v1")
    def stored(key: String) = vectors.stored("sc-vectors", "researcher-profile-v1", key)

  private val three = Vector(
    profile(R1, "Ada wrote 3 papers."),
    profile(R2, "Grace wrote 2."),
    profile(R3, "Alan wrote 1.")
  )

  // ---- metadata and sidecar ------------------------------------------------------------------

  test("metadata and the semantic-context sidecar round-trip") {
    val env = Env()
    val s   = three.head
    val ref = env.contexts.put(s).fold(e => fail(e.message), identity)
    assertEquals(env.contexts.refFor(s), Right(ref))
    assert(
      ref.uri.startsWith("s3://rag-b/semantic-context/semantic-summaries/researcher-profile/"),
      ref.uri
    )
    assertEquals(env.contexts.read(ref.uri + "#evidenceIds"), Right(env.contexts.document(s)))
    assertEquals(env.contexts.put(s), Right(ref)) // write-once replay
    val md = VectorMetadata.of(s, ref, "m", "v1")
    assertEquals(VectorMetadata.fromMap(VectorMetadata.toMap(md)), Right(md))
    assertEquals(
      VectorMetadata.toMap(md).keySet,
      (VectorMetadata.FilterableKeys.toSet - "communityId" - "workId" - "topicId") ++ VectorMetadata.NonFilterableKeys
    )
    // the SDK Document form round-trips too (no network involved)
    val doc = aws.Documents.metadata(VectorMetadata.toMap(md))
    assertEquals(aws.Documents.metadataOf(doc), Right(VectorMetadata.toMap(md)))
  }

  test("missing and malformed metadata are rejected, at read time and at load time") {
    val md = VectorMetadata.toMap(
      VectorMetadata.of(three.head, SidecarRef("s3://rag-b/x", three.head.contentHash), "m", "v1")
    )
    assert(VectorMetadata.fromMap(md - "contentHash").isLeft)
    assert(VectorMetadata.fromMap(md + ("windowStartYear" -> MetaValue.Str("2015"))).isLeft)
    assert(VectorMetadata.fromMap(md + ("evidenceIds" -> MetaValue.StrList(Vector("x")))).isLeft)
    assert(VectorMetadata.fromMap(md - "windowEndYear").isLeft)
    assert(VectorMetadata.fromMap(md + ("windowKey" -> MetaValue.Str("2015-2020"))).isLeft)
    assert(
      VectorMetadata.fromMap(md + ("metadataVersion" -> MetaValue.Str("vector-metadata-v0"))).isLeft
    )
    val env   = Env()
    val good  = Json.encode(three.head)
    val lines = Vector(
      good,
      Json.encode(three(1)).replace("\"subjectIds\":[\"openalex:A2\"],", ""),
      Json.encode(three(2).copy(templateVersion = "not a version"))
    )
    val r = env.loadLines(lines, Vector(three.head))
    assertEquals(r.outcome, IndexOutcome.Partial(2))
    assertEquals(
      r.rejects.map(x => (x.line, x.reason)),
      Vector(2L -> VectorRejectReason.DecodeFailed, 3L -> VectorRejectReason.InvalidRecord)
    )
    assertEquals(env.keys, Vector(three.head.summaryId))
  }

  test("filterable metadata over the configured bound is rejected") {
    val env  = Env(vset.copy(maxFilterableMetadataBytes = 600))
    val long = profile("openalex:A" + "1" * 400, "A long-named researcher.")
    val r    = env.load(Vector(three.head, long))
    assertEquals(r.rejects.map(_.reason), Vector(VectorRejectReason.MetadataTooLarge))
    assertEquals(r.vectorsWritten, 1L)
  }

  test("a key on two lines rejects both lines; nothing is last-writer-wins") {
    val env = Env()
    val a2  = profile(R1, "Ada, second render.")
    val r   = env.loadLines(Vector(three.head, three(1), a2).map(Json.encode(_)), Vector(three(1)))
    assertEquals(
      r.rejects.map(x => (x.line, x.reason)),
      Vector(1L -> VectorRejectReason.DuplicateKey, 3L -> VectorRejectReason.DuplicateKey)
    )
    assertEquals(env.keys, Vector(three(1).summaryId))
  }

  // ---- idempotency and drift -----------------------------------------------------------------

  test("an idempotent reload writes and embeds nothing, also for a new run with the same texts") {
    val env = Env()
    val r1  = env.load(three)
    assertEquals((r1.outcome, r1.vectorsWritten, r1.embeddings), (IndexOutcome.Loaded, 3L, 3L))
    val r2 = env.load(three)
    assert(r2.outcome.isInstanceOf[IndexOutcome.Skipped], r2.toString)
    val rm2   = runManifest.copy(nonce = "nonce-2")
    val runB  = RunId.derive(rm2)
    val again = three.map(s => s.copy(provenance = s.provenance.copy(runId = runB)))
    val r3    = env.load(again, rm2)
    assertEquals(
      (r3.outcome, r3.vectorsWritten, r3.vectorsUnchanged, r3.embeddings),
      (IndexOutcome.Loaded, 0L, 3L, 0L)
    )
    assertEquals(env.embedder.calls, 3)
    assertEquals(env.vectors.putSizes, Vector(3))
  }

  test("changed text under the same key is re-embedded, replaced, and recorded") {
    val env = Env()
    env.load(three)
    val rm2    = runManifest.copy(nonce = "nonce-2")
    val runB   = RunId.derive(rm2)
    val edited = profile(R1, "Ada wrote 4 papers.", runB)
    val rest   = three.tail.map(s => s.copy(provenance = s.provenance.copy(runId = runB)))
    val r      = env.load(edited +: rest, rm2)
    assertEquals(r.outcome, IndexOutcome.Loaded, r.toString)
    assertEquals((r.vectorsWritten, r.vectorsUnchanged, r.embeddings), (1L, 2L, 1L))
    assertEquals(edited.summaryId, three.head.summaryId)
    assertEquals(
      r.replacements.map(x => (x.key, x.previousContentHash, x.newContentHash)),
      Vector((edited.summaryId, Some(three.head.contentHash), edited.contentHash))
    )
    assert(
      r.replacementLog.exists(
        _.startsWith("s3://log-b/logs/vector-replacements/researcher-profile/")
      ),
      r.toString
    )
    val md = VectorMetadata.fromMap(env.stored(edited.summaryId).get._2).fold(fail(_), identity)
    assertEquals(md.contentHash, edited.contentHash)
    assertEquals(env.contexts.read(md.textRef).map(_.text), Right("Ada wrote 4 papers."))
  }

  test("if PutVectors keeps the old vector, the load fails instead of drifting silently") {
    val env = Env()
    env.load(three)
    env.vectors.overwriteExisting = false
    val rm2 = runManifest.copy(nonce = "nonce-2")
    val r   = env.load(Vector(profile(R1, "Ada wrote 4 papers.", RunId.derive(rm2))), rm2)
    r.outcome match
      case IndexOutcome.Failed(msg) => assert(msg.contains("did not replace"), msg)
      case other                    => fail(s"expected a failure, was $other")
    assertEquals(
      env.registry.current("researcher-profile-v1").map(_.map(_.runId)),
      Right(Some(RunId.derive(runManifest)))
    )
  }

  // ---- batches, retries, rejects -------------------------------------------------------------

  test("vectors are written in batches of at most 500, paced per index") {
    val env  = Env()
    val many = (1 to 501).toVector.map(i => profile(s"openalex:A$i", s"Researcher $i."))
    val r    = env.load(many)
    assertEquals(r.outcome, IndexOutcome.Loaded, r.toString)
    assertEquals(env.vectors.putSizes, Vector(500, 1))
    assertEquals(r.putCalls, 2)
    assert(env.time.sleeps.forall(_ <= vset.minPutIntervalMillis))
  }

  test(
    "a ValidationException is isolated to the bad vector; the load is partial and a reload retries it"
  ) {
    val env  = Env()
    val four = three :+ profile("openalex:A4", "Barbara wrote 5.")
    env.vectors.rejectKeys = Set(four(1).summaryId)
    val r = env.load(four)
    assertEquals(r.outcome, IndexOutcome.Partial(1), r.toString)
    assertEquals(
      r.rejects.map(x => (x.line, x.key, x.reason)),
      Vector((2L, Some(four(1).summaryId), VectorRejectReason.VectorRejected))
    )
    assertEquals(env.keys.toSet, Set(four(0), four(2), four(3)).map(_.summaryId))
    assertEquals(r.vectorsWritten, 3L)
    assertEquals(env.registry.current("researcher-profile-v1"), Right(None))
    // the cause is gone: a reload of the same manifest is not skipped and writes the missing vector
    env.vectors.rejectKeys = Set.empty
    val again = env.load(four)
    assertEquals(again.outcome, IndexOutcome.Loaded, again.toString)
    assertEquals((again.vectorsWritten, again.vectorsUnchanged), (1L, 3L))
    assertEquals(env.keys.toSet, four.map(_.summaryId).toSet)
    assert(env.load(four).outcome.isInstanceOf[IndexOutcome.Skipped])
  }

  test("a truncated part file plus one malformed line within max-rejects fails before any write") {
    val env = Env()
    val r   = env.loadLines(
      Vector(Json.encode(three(0)), "{not json", Json.encode(three(1))),
      three,
      rows = Some(10)
    )
    r.outcome match
      case IndexOutcome.Failed(msg) => assert(msg.contains("rowCount 10"), msg)
      case other                    => fail(s"expected a failure, was $other")
    assertEquals(env.keys, Vector.empty)
    assertEquals(env.registry.current("researcher-profile-v1"), Right(None))
  }

  test("a load with scan rejects is not skipped on reload of the same manifest") {
    val env   = Env()
    val lines = three.map(Json.encode(_)) :+ "{not json"
    assertEquals(env.loadLines(lines, three).outcome, IndexOutcome.Partial(1))
    val again = env.loadLines(lines, three)
    assertEquals(again.outcome, IndexOutcome.Partial(1), again.toString)
    assertEquals((again.linesRead, again.vectorsUnchanged, again.embeddings), (4L, 3L, 0L))
  }

  test("429 then success: the put is retried under the policy") {
    val env = Env()
    env.vectors.faults
      .inject("put", StorageError.Throttled(Service.S3Vectors, "TooManyRequests", "slow down"))
    val r = env.load(three)
    assertEquals((r.outcome, r.vectorsWritten), (IndexOutcome.Loaded, 3L))
    assertEquals(env.vectors.putSizes, Vector(3))
    assert(ErrorClassifier.s3Vectors(503, "ServiceUnavailableException", "").retryable)
    assert(ErrorClassifier.s3Vectors(408, "RequestTimeoutException", "").retryable)
    assert(ErrorClassifier.s3Vectors(500, "InternalServerException", "").retryable)
    assert(!ErrorClassifier.s3Vectors(400, "ValidationException", "").retryable)
    assert(!ErrorClassifier.s3Vectors(402, "ServiceQuotaExceededException", "").retryable)
  }

  test("NaN, wrong-dimension, and all-zero embeddings are rejected") {
    val texts = Vector("Ada wrote 3 papers.", "Grace wrote 2.", "Alan wrote 1.")
    val env   = Env(
      overrides = Map(
        texts(0) -> Vector.fill(Dim)(Float.NaN),
        texts(1) -> Vector.fill(Dim - 1)(0.5f),
        texts(2) -> Vector.fill(Dim)(0f)
      )
    )
    val r = env.load(three :+ profile("openalex:A4", "Barbara wrote 5."))
    assertEquals(r.rejects.map(_.reason), Vector.fill(3)(VectorRejectReason.EmbeddingInvalid))
    assertEquals(r.rejects.map(_.line), Vector(1L, 2L, 3L))
    assertEquals(env.keys.size, 1)
  }

  // ---- filters, specs, search ----------------------------------------------------------------

  test("the filter compiler emits S2 operators and bounds $in sizes and constraints") {
    val c = VectorFilterCompiler(maxInValues = 3, maxConstraints = 5)
    val f = VectorFilter.All(
      Vector(
        VectorFilter.Researcher(R1),
        VectorFilter.WindowWithin(YearWindow(2010, 2026)),
        VectorFilter.DocumentTypes(
          Vector(SummaryKind.ResearcherProfile, SummaryKind.CollaborationPath)
        )
      )
    )
    val got = c.compile(f).fold(fail(_), identity)
    assertEquals(
      ujson.write(got.json),
      """{"$and":[{"researcherIds":{"$eq":"openalex:A1"}},{"$and":[{"windowStartYear":{"$gte":2010}},{"windowEndYear":{"$lte":2026}}]},{"summaryKind":{"$in":["RESEARCHER_PROFILE","COLLABORATION_PATH"]}}]}"""
    )
    assertEquals(got.constraints, 5)
    assert(c.compile(VectorFilter.AnyResearcher(Vector(R1, R2, R3, "openalex:A4"))).isLeft)
    assertEquals(c.compile(VectorFilter.AnyResearcher(Vector(R1, R2))).map(_.constraints), Right(2))
    assert(
      c.compile(VectorFilter.All(Vector(f, VectorFilter.Community(CommunityId.prefix + R1)))).isLeft
    )
    assert(c.compile(VectorFilter.Institution("ror:1")).left.exists(_.contains("not supported")))
    assert(c.compile(VectorFilter.SourceDataset("OPENALEX")).isLeft)
    assertEquals(
      c.compile(VectorFilter.WindowOverlaps(Window)).map(x => ujson.write(x.json)),
      Right("""{"$and":[{"windowStartYear":{"$lte":2026}},{"windowEndYear":{"$gte":2015}}]}""")
    )
  }

  test(
    "index specifications follow the S5 and S6 name rules, and a live index is verified against its spec"
  ) {
    assertEquals(VectorIndexSpecs.indexNameErrors(Indexes), Vector.empty)
    assertEquals(
      VectorIndexSpecs.all(vset).map(s => s.indexName -> s.summaryKind.wire),
      Vector(
        "researcher-profile-v1"        -> "RESEARCHER_PROFILE",
        "collaboration-community-v1"   -> "COMMUNITY",
        "paper-abstract-v1"            -> "WORK",
        "collaboration-path-v1"        -> "COLLABORATION_PATH",
        "topic-institution-summary-v1" -> "TOPIC"
      )
    )
    VectorIndexSpecs
      .all(vset)
      .foreach(s => assertEquals(VectorIndexSpecs.specErrors(s), Vector.empty))
    assert(
      VectorIndexSpecs.indexNameErrors(Indexes.copy(researchers = "Researcher_Profile")).nonEmpty
    )
    assert(VectorIndexSpecs.indexNameErrors(Indexes.copy(researchers = "ab")).nonEmpty)
    assert(VectorIndexSpecs.indexNameErrors(Indexes.copy(paths = Indexes.communities)).nonEmpty)
    assert(VectorIndexSpecs.bucketNameErrors("sc.vectors").nonEmpty)
    val spec = VectorIndexSpecs.forKind(vset, SummaryKind.ResearcherProfile)
    assert(
      VectorIndexSpecs
        .specErrors(spec.copy(nonFilterableKeys = (1 to 11).map(i => s"k$i").toVector))
        .nonEmpty
    )
    assert(VectorIndexSpecs.specErrors(spec.copy(dataType = "float16")).nonEmpty)
    val env = Env()
    assertEquals(VectorIndexVerifier(env.vectors, vset, env.r).verify(), Right(Vector.empty))
    val other = InMemoryVectorStore()
    other.createIndex("sc-vectors", spec.copy(dimension = 16))
    val problems =
      VectorIndexVerifier(other, vset, env.r).verify().fold(e => fail(e.message), identity)
    assert(problems.exists(_.contains("dimension is 16")), problems.toString)
    assertEquals(problems.count(_.contains("does not exist")), 4)
  }

  test("search is bounded, filters by researcher, and returns text references that resolve") {
    val env = Env()
    env.load(three)
    val search = VectorSearch(env.vectors, vset, env.r)
    val q      = env.embedder.embed("Grace wrote 2.").toOption.get
    val hits   = search
      .search(SummaryKind.ResearcherProfile, q, 5, Some(VectorFilter.Researcher(R2)))
      .fold(e => fail(e.message), identity)
    assertEquals(hits.map(_.key), Vector(three(1).summaryId))
    assertEquals(
      env.contexts.read(hits.head.metadata.textRef).map(_.evidenceIds),
      Right(three(1).evidenceIds)
    )
    assertEquals(search.search(SummaryKind.ResearcherProfile, q, 3, None).map(_.size), Right(3))
    assert(search.search(SummaryKind.ResearcherProfile, q, 0, None).isLeft)
    assert(search.search(SummaryKind.ResearcherProfile, q, 51, None).isLeft)
    assert(search.search(SummaryKind.ResearcherProfile, q.take(4), 3, None).isLeft)
    assert(
      search.search(SummaryKind.ResearcherProfile, q, 3, Some(VectorFilter.Institution("x"))).isLeft
    )
  }

  test(
    "settings are validated against the service limits, and OpenSearch fails fast when enabled"
  ) {
    assertEquals(GraphVectorSettings.s3VectorsErrors(vset), Vector.empty)
    assert(
      GraphVectorSettings
        .s3VectorsErrors(vset.copy(minPutIntervalMillis = 10))
        .exists(_.contains("min-put-interval"))
    )
    assert(GraphVectorSettings.s3VectorsErrors(vset.copy(putBatchSize = 501)).nonEmpty)
    assert(
      GraphVectorSettings.s3VectorsErrors(vset.copy(maxFilterableMetadataBytes = 4096)).nonEmpty
    )
    assert(GraphVectorSettings.s3VectorsErrors(vset.copy(maxTopK = 101)).nonEmpty)
    assert(GraphVectorSettings.s3VectorsErrors(vset.copy(dimension = 4097)).nonEmpty)
    assertEquals(
      OpenSearchGate.check(OpenSearchConfig(enabled = false, endpoint = None)),
      Right(())
    )
    assert(
      OpenSearchGate.check(OpenSearchConfig(enabled = true, endpoint = Some("https://x"))).isLeft
    )
    val mismatch = Env()
    val wrong    = VectorIndexLoader(
      mismatch.vectors,
      mismatch.vectors,
      DeterministicEmbedder("other-model", "v1", Dim),
      mismatch.contexts,
      mismatch.once,
      mismatch.registry,
      vset,
      mismatch.r,
      mismatch.time,
      mismatch.time
    )
    assert(
      wrong
        .load(vectorManifest(three), InMemoryExportFiles(files(three.map(Json.encode(_)))))
        .isLeft
    )
  }
