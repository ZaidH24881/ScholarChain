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
    manifest(Vector(e), rm, LoadTarget.S3Vectors)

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
    embeddingModelVersion = "v1",
    embeddingProvider = "test-provider",
    maxMetadataListValues = 10
  )

  private val Model = vset.embeddingModel

  private def eset(s: S3VectorsSettings = vset) =
    EmbeddingSettings(s.embeddingModel, 100, 100000L, 4000, 1000, 10000000L, 50L)

  private final class Env(
      settings: S3VectorsSettings = vset,
      overrides: Map[String, Vector[Float]] = Map.empty
  ):
    val time      = FakeTime(1000)
    val r         = retrier(time)
    val vectors   = InMemoryVectorStore()
    val objects   = InMemoryObjectStore(Set("rag-b", "log-b"))
    val kv        = InMemoryKeyValueStore(runtimeSchemas)
    val embedder  = DeterministicEmbedder(settings.embeddingModel, overrides)
    val once      = WriteOnceObjects(objects, s3, r)
    val contexts  = SemanticContextStore(once, s3)
    val cache     = ObjectStoreEmbeddingCache(objects, s3.location(S3Area.SemanticContext), r)
    val registry  = ArtifactRegistry(kv, names, r, ArtifactRegistry.VectorIndexNamespace)
    val pointers  = Fixtures.pointers(kv, time)
    val estimator = CharTokenEstimator(4)
    val planner   = EmbeddingWorkPlanner(settings, eset(settings), contexts, estimator, cache)
    val runner    = EmbeddingWorkRunner(
      planner,
      embedder,
      cache,
      once,
      RunLedger(kv, names, r),
      eset(settings),
      r,
      time,
      time
    )
    VectorIndexSpecs.all(settings).foreach(vectors.createIndex(settings.vectorBucket, _))
    val loader =
      VectorIndexLoader(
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
    val search = VectorSearch(vectors, settings, pointers, r)
    var lastRun: Either[StorageError, EmbeddingRunReport] = Left(StorageError.Invalid("no run"))
    def load(records: Vector[SemanticSummary], rm: RunManifest = runManifest): IndexLoadResult =
      loadLines(records.map(Json.encode(_)), records, rm)
    def loadLines(
        lines: Vector[String],
        records: Vector[SemanticSummary],
        rm: RunManifest = runManifest,
        rows: Option[Long] = None
    ) =
      // rowCount counts the lines written, rejected lines included (repair 01, M1)
      val m  = vectorManifest(records, rm, rows.orElse(Some(lines.size.toLong)))
      val ex = InMemoryExportFiles(files(lines))
      // the bounded embedding work fills the cache; the loader writes vectors from it
      lastRun = runner.run(m, ex, EmbeddingRunRequest("abc123", 1, "embed-1"))
      loader.load(m, ex).fold(e => fail(e.message), _.indexes.head)
    def keys                = vectors.keys("sc-vectors", "researcher-profile-v1")
    def stored(key: String) = vectors.stored("sc-vectors", "researcher-profile-v1", key)

    /** Another embedding model over the same stores (cache, registry, pointers, index). */
    final class WithModel(s: S3VectorsSettings, nonce: String):
      val embedder = DeterministicEmbedder(s.embeddingModel)
      val runner   = EmbeddingWorkRunner(
        EmbeddingWorkPlanner(s, eset(s), contexts, estimator, cache),
        embedder,
        cache,
        once,
        RunLedger(kv, names, r),
        eset(s),
        r,
        time,
        time
      )
      val loader =
        VectorIndexLoader(
          vectors,
          vectors,
          cache,
          contexts,
          once,
          registry,
          pointers,
          s,
          r,
          time,
          time
        )
      val search = VectorSearch(vectors, s, pointers, r)
      def load(records: Vector[SemanticSummary]): IndexLoadResult =
        val m  = vectorManifest(records)
        val ex = InMemoryExportFiles(files(records.map(Json.encode(_))))
        runner
          .run(m, ex, EmbeddingRunRequest("abc123", 1, nonce))
          .fold(e => fail(e.message), _ => ())
        loader.load(m, ex).fold(e => fail(e.message), _.indexes.head)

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
    val md = VectorMetadata.of(s, ref, Model, EmbeddingInputType.Document, RunB)
    assertEquals(VectorMetadata.filterable(md).get("runId"), Some(MetaValue.Str(RunB)))
    assertEquals(VectorMetadata.fromMap(VectorMetadata.toMap(md)), Right(md))
    assertEquals(
      VectorMetadata.toMap(md).keySet,
      // P15-R18: a profile without topic evidence writes no topicIds and no institutionIds
      (VectorMetadata.FilterableKeys.toSet -- Set(
        "communityId",
        "workId",
        "topicId",
        "topicIds",
        "institutionIds"
      )) ++ VectorMetadata.NonFilterableKeys
    )
    assertEquals(VectorMetadata.toMap(md).get("vectorKey"), Some(MetaValue.Str(s.summaryId)))
    // the SDK Document form round-trips too (no network involved)
    val doc = aws.Documents.metadata(VectorMetadata.toMap(md))
    assertEquals(aws.Documents.metadataOf(doc), Right(VectorMetadata.toMap(md)))
  }

  test("missing and malformed metadata are rejected, at read time and at load time") {
    val md = VectorMetadata.toMap(
      VectorMetadata.of(
        three.head,
        SidecarRef("s3://rag-b/x", three.head.contentHash),
        Model,
        EmbeddingInputType.Document,
        RunA
      )
    )
    assert(VectorMetadata.fromMap(md - "embeddingDimension").isLeft)
    assert(VectorMetadata.fromMap(md + ("embeddingInputType" -> MetaValue.Str("x"))).isLeft)
    // P15-R18: an empty optional list is not written, so its key may be absent; subjectIds may not
    assert(VectorMetadata.fromMap(md - "subjectIds").isLeft)
    assert(VectorMetadata.fromMap(md + ("topicIds" -> MetaValue.Str("x"))).isLeft)
    assert(VectorMetadata.fromMap(md - "contentHash").isLeft)
    // the run stamp is required and must be a core run ID
    assert(VectorMetadata.fromMap(md - "runId").isLeft)
    assert(VectorMetadata.fromMap(md + ("runId" -> MetaValue.Str("run-1"))).isLeft)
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
    // scan rejects stop the entry before any write (Phase 8); the embedding work embedded only
    // the one valid unit (it stays cached for a corrected run)
    assertEquals(env.keys, Vector.empty)
    assertEquals(env.embedder.textsEmbedded, 1)
    assertEquals(env.lastRun.map(_.plan.rejects.size), Right(2))
  }

  test("filterable metadata over the configured bound is rejected") {
    val env  = Env(vset.copy(maxFilterableMetadataBytes = 900))
    val long = profile("openalex:A" + "1" * 400, "A long-named researcher.")
    val r    = env.load(Vector(three.head, long))
    assertEquals(r.rejects.map(_.reason), Vector(VectorRejectReason.MetadataTooLarge))
    assertEquals(r.vectorsWritten, 0L)
  }

  test("a key on two lines rejects both lines; nothing is last-writer-wins") {
    val env = Env()
    val a2  = profile(R1, "Ada, second render.")
    val r   = env.loadLines(Vector(three.head, three(1), a2).map(Json.encode(_)), Vector(three(1)))
    assertEquals(
      r.rejects.map(x => (x.line, x.reason)),
      Vector(1L -> VectorRejectReason.DuplicateKey, 3L -> VectorRejectReason.DuplicateKey)
    )
    assertEquals(env.keys, Vector.empty)
  }

  // ---- idempotency and drift -----------------------------------------------------------------

  test(
    "a reload of the same run writes and embeds nothing; a new run with the same texts re-stamps without embedding"
  ) {
    val env = Env()
    val r1  = env.load(three)
    assertEquals(
      (r1.outcome, r1.vectorsWritten, r1.vectorsFromCache),
      (IndexOutcome.Loaded, 3L, 3L)
    )
    val r2 = env.load(three)
    assert(r2.outcome.isInstanceOf[IndexOutcome.Skipped], r2.toString)
    assert(r2.pointer.isInstanceOf[PointerOutcome.Unchanged], r2.pointer.toString)
    val rm2   = runManifest.copy(nonce = "nonce-2")
    val runB  = RunId.derive(rm2)
    val again = three.map(s => s.copy(provenance = s.provenance.copy(runId = runB)))
    val r3    = env.load(again, rm2)
    assertEquals(
      (
        r3.outcome,
        r3.vectorsWritten,
        r3.vectorsUnchanged,
        r3.vectorsRestamped,
        r3.vectorsFromCache
      ),
      (IndexOutcome.Loaded, 3L, 0L, 3L, 0L)
    )
    // one provider call for the three texts of run 1; none for the same texts in run 2
    assertEquals((env.embedder.calls, env.embedder.textsEmbedded), (1, 3))
    assertEquals(env.vectors.putSizes, Vector(3, 3))
    // the stored data is the same vector; only the run stamp changed, and the text reference kept
    // pointing at the run-1 document (same bytes, named by their hash)
    val before =
      three.map(s =>
        VectorMetadata
          .of(s, env.contexts.refFor(s).toOption.get, Model, EmbeddingInputType.Document, RunA)
      )
    three.zip(before).foreach { (s, b) =>
      val md = VectorMetadata.fromMap(env.stored(s.summaryId).get._2).fold(fail(_), identity)
      assertEquals((md.runId, md.textRef), (runB, b.textRef))
    }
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
    // one re-embedded replacement, two re-stamped vectors (no embedding)
    assertEquals(
      (r.vectorsWritten, r.vectorsUnchanged, r.vectorsRestamped, r.vectorsFromCache),
      (3L, 0L, 2L, 1L)
    )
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

  // ---- embedding model changes (work order 07, review M1) -----------------------------------

  test(
    "same run, new embedding model: every vector is replaced, none skipped; an unchanged-model rerun skips with no embedding"
  ) {
    val env = Env()
    val r1  = env.load(three)
    assertEquals(r1.outcome, IndexOutcome.Loaded, r1.toString)
    // the same Spark run, re-executed with a new model version token (same provider, ID, dimension)
    val v2  = vset.copy(embeddingModelVersion = "v2")
    val alt = env.WithModel(v2, "embed-2")
    val r2  = alt.load(three)
    assertEquals(r2.outcome, IndexOutcome.Loaded, r2.toString)
    assertEquals(
      (r2.vectorsWritten, r2.vectorsUnchanged, r2.vectorsRestamped, r2.vectorsFromCache),
      (3L, 0L, 0L, 3L)
    )
    assertEquals(
      r2.replacements.map(x => (x.key, x.previousEmbeddingModel, x.newEmbeddingModel)).toSet,
      three
        .map(s =>
          (
            s.summaryId,
            Some("test-provider/test.embedding-model@v1/8/document"),
            "test-provider/test.embedding-model@v2/8/document"
          )
        )
        .toSet
    )
    // the active-run rules hold: same run and manifest, so the pointer stays
    assert(r2.pointer.isInstanceOf[PointerOutcome.Unchanged], r2.pointer.toString)
    three.foreach { s =>
      val md = VectorMetadata.fromMap(env.stored(s.summaryId).get._2).fold(fail(_), identity)
      assertEquals((md.embeddingModelVersion, md.runId), ("v2", Run1))
    }
    assertEquals(
      env.registry.current("researcher-profile-v1").map(_.flatMap(_.embeddingModel)),
      Right(Some(v2.embeddingModel.label))
    )
    // the new model's vectors are searchable with the new model's settings
    val q = alt.embedder.vectorOf("Grace wrote 2.")
    assertEquals(
      alt.search.search(SummaryKind.ResearcherProfile, q, 10, None).map(_.size),
      Right(3)
    )
    // an unchanged-model rerun of the same run still skips, with zero embedding calls
    val calls = alt.embedder.calls
    val r3    = alt.load(three)
    assert(r3.outcome.isInstanceOf[IndexOutcome.Skipped], r3.toString)
    assertEquals((r3.vectorsWritten, r3.vectorsFromCache), (0L, 0L))
    assertEquals(alt.embedder.calls, calls)
  }

  test("a search over an index holding another model's vectors fails closed") {
    val env = Env()
    env.load(three)
    val q = env.embedder.vectorOf("Grace wrote 2.")
    assertEquals(
      env.search.search(SummaryKind.ResearcherProfile, q, 10, None).map(_.size),
      Right(3)
    )
    // every model field is checked: version token, model ID, provider (dimension: same index size)
    Vector(
      vset.copy(embeddingModelVersion = "v2"),
      vset.copy(embeddingModelId = "other-model"),
      vset.copy(embeddingProvider = "bedrock-titan")
    ).foreach { s =>
      env.WithModel(s, "unused").search.search(SummaryKind.ResearcherProfile, q, 10, None) match
        case Left(StorageError.EmbeddingModelMismatch(_, expected, found)) =>
          assertEquals((expected, found), (s.embeddingModel.label, Model.label))
        case other => fail(s"expected an embedding model mismatch, was $other")
    }
    // a hit stamped with another dimension also fails, even when the query vector fits the index
    val md = VectorMetadata.toMap(
      VectorMetadata
        .of(
          three.head,
          env.contexts.refFor(three.head).toOption.get,
          Model.copy(outputDimension = 16),
          EmbeddingInputType.Document,
          Run1
        )
    )
    env.vectors.putVectors("sc-vectors", "researcher-profile-v1", Vector(PutVector("x", q, md)))
    assert(
      env.search
        .search(SummaryKind.ResearcherProfile, q, 10, None)
        .left
        .exists(_.isInstanceOf[StorageError.EmbeddingModelMismatch])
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
    assertEquals((again.linesRead, again.vectorsWritten, again.vectorsFromCache), (4L, 0L, 0L))
    assertEquals(env.keys, Vector.empty)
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

  test("NaN, wrong-dimension, and all-zero embeddings are never cached; the loader rejects them") {
    val texts = Vector("Ada wrote 3 papers.", "Grace wrote 2.", "Alan wrote 1.")
    val env   = Env(
      overrides = Map(
        texts(0) -> Vector.fill(Dim)(Float.NaN),
        texts(1) -> Vector.fill(Dim - 1)(0.5f),
        texts(2) -> Vector.fill(Dim)(0f)
      )
    )
    val r = env.load(three :+ profile("openalex:A4", "Barbara wrote 5."))
    assertEquals(env.lastRun.map(_.progress.invalid), Right(3))
    assertEquals(r.rejects.map(_.reason), Vector.fill(3)(VectorRejectReason.NotEmbedded))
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
    assertEquals(
      c.compile(VectorFilter.SourceDataset("SCHOLARCHAIN")).map(x => ujson.write(x.json)),
      Right("""{"sourceDataset":{"$eq":"SCHOLARCHAIN"}}""")
    )
    assertEquals(
      c.compile(VectorFilter.Topic("openalex:T1")).map(x => ujson.write(x.json)),
      Right("""{"topicIds":{"$eq":"openalex:T1"}}""")
    )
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
    val search = env.search
    // the retrieval path: one validated query vector
    val q = env.embedder.embedQuery("Grace wrote 2.").fold(e => fail(e.message), identity)
    assertEquals(env.embedder.requests.last._2, EmbeddingInputType.Query)
    val hits = search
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

  // ---- run-scoped search (Phase 8) -----------------------------------------------------------

  private val rm2         = runManifest.copy(nonce = "nonce-2")
  private val Run1        = RunId.derive(runManifest)
  private val Run2        = RunId.derive(rm2)
  private val IndexTarget = RunTarget.vectorIndex("researcher-profile-v1")

  /** Run 2: R1 unchanged, R2 with new text, R3 gone. */
  private val run2 = Vector(
    three(0).copy(provenance = three(0).provenance.copy(runId = Run2)),
    profile(R2, "Grace wrote 3.", Run2)
  )

  private def hits(env: Env, filter: Option[VectorFilter] = None): Vector[VectorHit] =
    val q = env.embedder.vectorOf("Grace wrote 2.")
    env.search
      .search(SummaryKind.ResearcherProfile, q, 10, filter)
      .fold(e => fail(e.message), identity)

  test("no pointer: vector search fails closed") {
    val env = Env()
    val q   = Vector.fill(Dim)(0.5f)
    assertEquals(
      env.search.search(SummaryKind.ResearcherProfile, q, 5, None),
      Left(StorageError.NoActiveRun("s3-vectors/researcher-profile-v1"))
    )
    // a vector already in the index does not make it searchable without a pointer
    env.vectors.putVectors(
      "sc-vectors",
      "researcher-profile-v1",
      Vector(PutVector("stray", q, Map("runId" -> MetaValue.Str(Run1))))
    )
    assert(
      env.search
        .search(SummaryKind.ResearcherProfile, q, 5, None)
        .left
        .exists(_.isInstanceOf[StorageError.NoActiveRun])
    )
    // another index's pointer does not open this one
    env.load(three)
    assert(
      env.search
        .search(SummaryKind.Community, q, 5, None)
        .left
        .exists(_.isInstanceOf[StorageError.NoActiveRun])
    )
  }

  test(
    "two runs: after the pointer moves, search returns only run 2's vectors; an unchanged key is not re-embedded"
  ) {
    val env = Env()
    val r1  = env.load(three)
    assert(r1.pointer.isInstanceOf[PointerOutcome.Advanced], r1.toString)
    assertEquals(hits(env).map(_.key).toSet, three.map(_.summaryId).toSet)
    val calls = env.embedder.calls
    val r2    = env.load(run2, rm2)
    assertEquals(r2.outcome, IndexOutcome.Loaded, r2.toString)
    assert(r2.pointer.isInstanceOf[PointerOutcome.Advanced], r2.pointer.toString)
    // only R2's new text is embedded
    assertEquals((r2.vectorsFromCache, r2.vectorsRestamped), (1L, 1L))
    assertEquals(env.embedder.calls - calls, 1)
    assertEquals(env.embedder.requests.last._1, Vector("Grace wrote 3."))
    // R3 is still in the index (nothing is deleted) but is never returned
    assert(env.keys.contains(three(2).summaryId))
    val got = hits(env)
    assertEquals(got.map(_.key).toSet, Set(three(0).summaryId, three(1).summaryId))
    assert(got.forall(_.metadata.runId == Run2))
    assertEquals(
      got.find(_.key == three(1).summaryId).map(_.metadata.contentHash),
      Some(run2(1).contentHash)
    )
    // a caller filter cannot reach run 1: asking for R3, or for R3 or R1, still yields run 2 only
    assertEquals(hits(env, Some(VectorFilter.Researcher(R3))), Vector.empty)
    assertEquals(
      hits(
        env,
        Some(VectorFilter.AnyOf(Vector(VectorFilter.Researcher(R3), VectorFilter.Researcher(R1))))
      ).map(_.key),
      Vector(three(0).summaryId)
    )
  }

  test("a run with rejects does not move the pointer; search keeps returning the previous run") {
    val env = Env()
    env.load(three)
    val lines = run2.map(Json.encode(_)) :+ "{not json"
    val r2    = env.loadLines(lines, run2, rm2)
    assertEquals(r2.outcome, IndexOutcome.Partial(1), r2.toString)
    assert(r2.pointer.isInstanceOf[PointerOutcome.NotMoved], r2.pointer.toString)
    assertEquals(
      env.pointers.active(IndexTarget).map(_.map(_.runId)),
      Right(Some(Run1))
    )
    val got = hits(env)
    assertEquals(got.map(_.key).toSet, three.map(_.summaryId).toSet)
    assert(got.forall(_.metadata.runId == Run1))
    assertEquals(
      got.find(_.key == three(1).summaryId).map(_.metadata.contentHash),
      Some(three(1).contentHash)
    )
  }

  test(
    "ruling 4: a vector load that fails part-way makes search fail closed; states and searchInRun"
  ) {
    val env = Env()
    val r1  = env.load(three)
    assertEquals(
      r1.loadState.map(s => (s.status, s.loadedCount)),
      Some((LoadRunStatus.Complete, 3L))
    )
    // run 2 adds R4; only R4's text was embedded, so R2's new text has no cached embedding
    val r4   = profile("openalex:A4", "Barbara wrote 4.", Run2)
    val all2 = run2 :+ r4
    val rm3  = runManifest.copy(nonce = "nonce-embed")
    env.runner
      .run(
        vectorManifest(Vector(r4), rm3),
        InMemoryExportFiles(files(Vector(Json.encode(r4)))),
        EmbeddingRunRequest("abc123", 1, "embed-2")
      )
      .fold(e => fail(e.message), identity)
    val res = env.loader
      .load(vectorManifest(all2, rm2), InMemoryExportFiles(files(all2.map(Json.encode(_)))))
      .fold(e => fail(e.message), identity)
    val ix = res.indexes.head
    assertEquals(ix.outcome, IndexOutcome.Partial(1), ix.toString)
    assert(env.keys.contains(r4.summaryId)) // written before the reject: a partial load
    assertEquals(ix.loadState.map(s => (s.runId, s.status)), Some(Run2 -> LoadRunStatus.Incomplete))
    assertEquals(
      res.loadState.map(s => (s.runId, s.status)),
      Some(Run2 -> LoadRunStatus.Incomplete)
    )
    assertEquals(env.pointers.active(IndexTarget).map(_.map(_.runId)), Right(Some(Run1)))
    val q = env.embedder.vectorOf("Grace wrote 2.")
    assertEquals(
      env.search.search(SummaryKind.ResearcherProfile, q, 10, None),
      Left(
        StorageError.RunNotComplete(IndexTarget.id, Some(Run1), Some(Run2), Some("INCOMPLETE"))
      )
    )
    assertEquals(
      env.pointers.served(RunTarget.VectorManifest).left.map(_.failClosedCode),
      Left(Some("RUN_NOT_COMPLETE"))
    )
    // the complete run 2 load: index and manifest COMPLETE at the expected count, pointer moved
    val done = env.load(all2, rm2)
    assertEquals(done.outcome, IndexOutcome.Loaded, done.toString)
    assert(done.pointer.isInstanceOf[PointerOutcome.Advanced], done.pointer.toString)
    assertEquals(
      env.pointers.states.get(RunTarget.VectorManifest).map(_.map(s => (s.status, s.loadedCount))),
      Right(Some((LoadRunStatus.Complete, 3L)))
    )
    assertEquals(env.pointers.served(RunTarget.VectorManifest).map(_.runId), Right(Run2))
    assertEquals(
      env.search.searchInRun(Run2, SummaryKind.ResearcherProfile, q, 10, None).map(_.size),
      Right(3)
    )
    val other = env.search.searchInRun(Run1, SummaryKind.ResearcherProfile, q, 10, None)
    assert(other.left.exists(_.isInstanceOf[StorageError.RunMismatch]), other.toString)
  }

  test(
    "work order 34: a new-model reload with nothing embedded writes nothing and leaves run 1 COMPLETE and served"
  ) {
    val env = Env()
    assertEquals(env.load(three).outcome, IndexOutcome.Loaded)
    val indexBefore    = env.pointers.states.get(IndexTarget)
    val manifestBefore = env.pointers.states.get(RunTarget.VectorManifest)
    assertEquals(
      indexBefore.map(_.map(s => (s.runId, s.status))),
      Right(Some(Run1 -> LoadRunStatus.Complete))
    )
    val puts    = env.vectors.putSizes
    val objects = env.objects.keys
    // run 2 under a v2 model, but the v2 embedding work never ran: every stored key has another
    // model, and none has a v2 vector in the cache
    val again = three.map(s => s.copy(provenance = s.provenance.copy(runId = Run2)))
    val alt   = env.WithModel(vset.copy(embeddingModelVersion = "v2"), "unused")
    val res   = alt.loader
      .load(vectorManifest(again, rm2), InMemoryExportFiles(files(again.map(Json.encode(_)))))
      .fold(e => fail(e.message), identity)
    val ix = res.indexes.head
    assertEquals(ix.outcome, IndexOutcome.Partial(3), ix.toString)
    assert(ix.rejects.forall(_.reason == VectorRejectReason.NotEmbedded), ix.rejects.toString)
    // nothing was written: no vector, no document, no replacement log, no CURRENT, no pointer move
    assertEquals((ix.vectorsWritten, ix.putCalls), (0L, 0))
    assertEquals((ix.replacements, ix.replacementLog), (Vector.empty, None))
    assertEquals(env.vectors.putSizes, puts)
    assertEquals(env.objects.keys, objects)
    assertEquals(
      env.registry.current("researcher-profile-v1").map(_.map(_.runId)),
      Right(Some(Run1))
    )
    assert(ix.pointer.isInstanceOf[PointerOutcome.NotMoved], ix.pointer.toString)
    // ... so the load states are untouched: no LOADING, no INCOMPLETE
    assertEquals((ix.loadState, res.loadState, res.loadStateError), (None, None, None))
    assertEquals(env.pointers.states.get(IndexTarget), indexBefore)
    assertEquals(env.pointers.states.get(RunTarget.VectorManifest), manifestBefore)
    // run 1 is still served; the v2 search sees v1 vectors and fails closed on the model
    assertEquals(hits(env).map(_.metadata.runId).distinct, Vector(Run1))
    val q = env.embedder.vectorOf("Grace wrote 2.")
    assert(
      alt.search
        .search(SummaryKind.ResearcherProfile, q, 10, None)
        .left
        .exists(_.isInstanceOf[StorageError.EmbeddingModelMismatch])
    )
  }

  test(
    "B35b-1: after a partial R2 re-stamp, an R1 reload re-stamps the index before COMPLETE; every R1 vector is found"
  ) {
    val env = Env()
    assertEquals(env.load(three).loadState.map(_.status), Some(LoadRunStatus.Complete))
    // run 2 has the same texts: every vector is re-stamped in pass 3, where PutVectors refuses
    // one key, so two vectors carry run 2 while CURRENT still records run 1
    val again = three.map(s => s.copy(provenance = s.provenance.copy(runId = Run2)))
    env.vectors.rejectKeys = Set(three(2).summaryId)
    val r2 = env.load(again, rm2)
    env.vectors.rejectKeys = Set.empty
    assertEquals(r2.outcome, IndexOutcome.Partial(1), r2.toString)
    assertEquals(r2.loadState.map(s => (s.runId, s.status)), Some(Run2 -> LoadRunStatus.Incomplete))
    assertEquals(
      env.registry.current("researcher-profile-v1").map(_.map(_.runId)),
      Right(Some(Run1))
    )
    assertEquals(
      env.keys
        .flatMap(k => env.stored(k).flatMap(_._2.get("runId")))
        .count(_ == MetaValue.Str(Run2)),
      2
    )
    // the operator reloads run 1: the index must not be skipped on its CURRENT alone
    val back = env.load(three)
    assertEquals(back.outcome, IndexOutcome.Loaded, back.toString)
    assertEquals((back.vectorsRestamped, back.vectorsFromCache), (2L, 0L))
    assertEquals(
      back.loadState.map(s => (s.runId, s.status, s.loadedCount)),
      Some((Run1, LoadRunStatus.Complete, 3L))
    )
    assertEquals(
      env.pointers.states.get(RunTarget.VectorManifest).map(_.map(s => (s.runId, s.status))),
      Right(Some(Run1 -> LoadRunStatus.Complete))
    )
    // every run 1 vector is found again under run 1
    val got = hits(env)
    assertEquals(got.map(_.key).toSet, three.map(_.summaryId).toSet)
    assert(got.forall(_.metadata.runId == Run1), got.toString)
    // now COMPLETE for run 1: a further reload skips the index and writes nothing
    val puts  = env.vectors.putSizes
    val state = env.pointers.states.get(IndexTarget)
    assert(env.load(three).outcome.isInstanceOf[IndexOutcome.Skipped])
    assertEquals(env.vectors.putSizes, puts)
    assertEquals(env.pointers.states.get(IndexTarget), state)
  }

  /** A reader that runs `hook` once, just before the first `QueryVectors`. */
  private final class HookedQueries(inner: InMemoryVectorStore) extends VectorReader:
    var hook: Option[() => Unit]                = None
    def getIndex(bucket: String, index: String) = inner.getIndex(bucket, index)
    def getVectors(
        bucket: String,
        index: String,
        keys: Vector[String],
        returnData: Boolean,
        returnMetadata: Boolean
    ) = inner.getVectors(bucket, index, keys, returnData, returnMetadata)
    def queryVectors(
        bucket: String,
        index: String,
        vector: Vector[Float],
        topK: Int,
        filter: Option[ujson.Value],
        returnMetadata: Boolean
    ) =
      val h = hook
      hook = None
      h.foreach(_())
      inner.queryVectors(bucket, index, vector, topK, filter, returnMetadata)

  test(
    "B35b-2: a vector load that begins between the state check and the query fails search closed"
  ) {
    val env = Env()
    env.load(three)
    val hooked = HookedQueries(env.vectors)
    val search = VectorSearch(hooked, vset, env.pointers, env.r)
    val q      = env.embedder.vectorOf("Grace wrote 2.")
    hooked.hook =
      Some(() => assert(env.pointers.states.begin(IndexTarget, Run2, "lm:x", 3L).isRight))
    assertEquals(
      search.search(SummaryKind.ResearcherProfile, q, 10, None),
      Left(StorageError.RunNotComplete(IndexTarget.id, Some(Run1), Some(Run2), Some("LOADING")))
    )
  }

  test(
    "the run clause is a top-level conjunct: raw caller filters naming another run or using $or cannot widen it"
  ) {
    val env = Env()
    env.load(three)
    env.load(run2, rm2)
    val c                                  = VectorFilterCompiler(10, 100)
    def matching(raw: String): Set[String] =
      val f = c
        .scoped(Run2, Some(CompiledFilter(ujson.read(raw), 2)))
        .fold(fail(_), identity)
      env.keys
        .filter(k => fake.InMemoryVectorStore.matches(f.json, env.stored(k).get._2))
        .toSet
    val run2Keys = Set(three(0).summaryId, three(1).summaryId)
    assertEquals(matching(s"""{"runId":{"$$eq":"$Run1"}}"""), Set.empty[String])
    assertEquals(
      matching(
        s"""{"$$or":[{"runId":{"$$eq":"$Run1"}},{"summaryKind":{"$$eq":"RESEARCHER_PROFILE"}}]}"""
      ),
      run2Keys
    )
    assertEquals(matching(s"""{"runId":{"$$ne":"$Run2"}}"""), Set.empty[String])
    // the run clause cannot be compiled away: a malformed run is refused, and it counts as a constraint
    assert(c.scoped("run-x", None).isLeft)
    val tight = VectorFilterCompiler(10, 1)
    assert(
      tight
        .scoped(Run2, Some(CompiledFilter(ujson.Obj("workId" -> ujson.Obj("$eq" -> "w")), 1)))
        .isLeft
    )
    assertEquals(
      tight.scoped(Run2, None).map(x => ujson.write(x.json)),
      Right(s"""{"runId":{"$$eq":"$Run2"}}""")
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
    assert(GraphVectorSettings.s3VectorsErrors(vset.copy(maxMetadataListValues = 0)).nonEmpty)
    assert(GraphVectorSettings.s3VectorsErrors(vset.copy(embeddingProvider = "Voyage AI")).nonEmpty)
    assertEquals(
      OpenSearchGate.check(OpenSearchConfig(enabled = false, endpoint = None)),
      Right(())
    )
    assert(
      OpenSearchGate.check(OpenSearchConfig(enabled = true, endpoint = Some("https://x"))).isLeft
    )
    val mismatch = Env()
    val wrong    = EmbeddingWorkRunner(
      mismatch.planner,
      DeterministicEmbedder(Model.copy(modelId = "other-model")),
      mismatch.cache,
      mismatch.once,
      RunLedger(mismatch.kv, names, mismatch.r),
      eset(),
      mismatch.r,
      mismatch.time,
      mismatch.time
    )
    assert(
      wrong
        .run(
          vectorManifest(three),
          InMemoryExportFiles(files(three.map(Json.encode(_)))),
          EmbeddingRunRequest("abc123", 1, "n")
        )
        .left
        .exists(_.message.contains("other-model"))
    )
    // a planner whose embedding model differs from the indexes' refuses to plan
    val p2 = EmbeddingWorkPlanner(
      vset,
      eset().copy(model = Model.copy(outputDimension = 16)),
      mismatch.contexts,
      mismatch.estimator,
      mismatch.cache
    )
    assert(
      p2.plan(vectorManifest(three), InMemoryExportFiles(files(three.map(Json.encode(_))))).isLeft
    )
    assertEquals(mismatch.embedder.calls, 0)
  }
