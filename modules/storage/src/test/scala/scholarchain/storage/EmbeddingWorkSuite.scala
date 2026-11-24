package scholarchain.storage

import java.nio.charset.StandardCharsets
import scholarchain.core.*
import scholarchain.storage.fake.*
import EmbeddingFixtures.*
import Fixtures.*

class EmbeddingWorkSuite extends munit.FunSuite:

  private def ok[A](e: Either[StorageError, A]): A = e.fold(x => fail(x.message), identity)

  private def plan(env: Env, records: Vector[SemanticSummary]): EmbeddingPlan =
    ok(env.planner.plan(vectorManifest(records), exportOf(records)))

  private def entry(env: Env, runId: String): RunLedgerEntry =
    ok(env.ledger.get(runId)).getOrElse(fail(s"no ledger entry $runId"))

  // Each profile text "Researcher 0001 wrote 0001 papers." has 34 characters: 9 estimated tokens.

  // ---- work manifest ---------------------------------------------------------------------------

  test("the work manifest is deterministic: same inputs, same bytes and ID") {
    val records = profiles(5)
    val a       = plan(Env(), records)
    val b       = plan(Env(), records)
    assertEquals(a.manifest.json, b.manifest.json)
    assert(a.manifest.workManifestId.startsWith(EmbeddingWorkManifest.IdPrefix))
    assertEquals(a.manifest.workManifestId, EmbeddingWorkManifest.deriveId(a.manifest))
    assertEquals(
      a.manifest.batches.map(_.batchId),
      Vector(s"${a.manifest.workManifestId}-b00001")
    )
    assertEquals(a.manifest.items.map(_.vectorKey), records.map(_.summaryId))
    assertEquals(a.manifest.items.map(_.estimatedTokens).distinct, Vector(9))
    // the plan does not depend on the cache: after a run, the same bytes are planned
    val env = Env()
    val p1  = plan(env, records)
    env.run(records)
    assertEquals(plan(env, records).manifest.json, p1.manifest.json)
    // a different estimator or batching bound is a different manifest
    val other = Env(embedding = eset.copy(maxTextsPerBatch = 2))
    assertNotEquals(plan(other, records).manifest.workManifestId, a.manifest.workManifestId)
  }

  test("batches are bounded by text count and by estimated tokens; an over-long text is a reject") {
    val records = profiles(5)
    val byCount = plan(Env(embedding = eset.copy(maxTextsPerBatch = 2)), records)
    assertEquals(byCount.manifest.batches.map(_.cacheKeys.size), Vector(2, 2, 1))
    // 9 tokens each: a 20-token bound fits two texts per batch
    val byTokens =
      plan(Env(embedding = eset.copy(maxTokensPerBatch = 20L, maxTokensPerText = 20)), records)
    assertEquals(byTokens.manifest.batches.map(_.cacheKeys.size), Vector(2, 2, 1))
    assert(byTokens.manifest.batches.forall(_.estimatedTokens <= 20L))
    // a 100-character text (25 tokens) over a 20-token text bound is rejected, never truncated
    val long = profile("openalex:A99", "x" * 100)
    val p    =
      plan(
        Env(embedding = eset.copy(maxTokensPerBatch = 20L, maxTokensPerText = 20)),
        records :+ long
      )
    assertEquals(p.manifest.items.size, 5)
    assertEquals(
      p.manifest.rejects.map(r => (r.key, r.reason)),
      Vector((Some(long.summaryId), VectorRejectReason.TextTooLong))
    )
    assert(!p.texts.values.exists(_.startsWith("xxx")))
    // the bounds themselves are validated against the provider facts (V2, V3, V4)
    assert(EmbeddingSettings.errors(eset.copy(maxTextsPerBatch = 1001)).nonEmpty)
    assert(EmbeddingSettings.errors(eset.copy(maxTokensPerBatch = 1000001L)).nonEmpty)
    assert(EmbeddingSettings.errors(eset.copy(maxTokensPerText = 32001)).nonEmpty)
    assert(EmbeddingSettings.errors(eset.copy(maxCallsPerRun = 0)).nonEmpty)
    assertEquals(EmbeddingSettings.errors(eset), Vector.empty)
  }

  // ---- skip and duplicates ---------------------------------------------------------------------

  test(
    "skip by cache key: identical rerun and a new run make zero calls; a text change re-embeds one"
  ) {
    val env     = Env()
    val records = profiles(4)
    val first   = env.run(records)
    assertEquals(first.outcome, EmbeddingRunOutcome.Completed)
    assertEquals((env.embedder.calls, env.embedder.textsEmbedded), (1, 4))
    // the same run again: SUCCEEDED in the ledger, no call
    val again = env.run(records)
    assertEquals((again.outcome, again.callsThisInvocation), (EmbeddingRunOutcome.Completed, 0))
    // a new run (another nonce) over the same texts: every batch is a cache hit
    val other = env.run(records, request.copy(nonce = "embed-2"))
    assertNotEquals(other.runId, first.runId)
    assertEquals((other.callsThisInvocation, other.progress.cacheHits), (0, 4))
    assertEquals(env.embedder.calls, 1)
    // one changed text: one text embedded
    val edited = records.updated(2, profile("openalex:A3", "Researcher 0003 wrote 0004 papers."))
    val rm2    = runManifest.copy(nonce = "nonce-2")
    val third  = env.run(edited, rm = rm2)
    assertEquals((third.textsEmbeddedThisInvocation, third.progress.cacheHits), (1, 3))
    assertEquals(env.embedder.requests.last._1, Vector("Researcher 0003 wrote 0004 papers."))
  }

  test("a model version or dimension change re-embeds everything") {
    val records = profiles(3)
    val base    = Env()
    base.run(records)
    // same cache and ledger, model version v2
    val v2Set = vset.copy(embeddingModelVersion = "v2")
    val v2    =
      Env(v2Set, eset.copy(model = v2Set.embeddingModel), objects = base.objects, kv = base.kv)
    assertEquals(v2.run(records).textsEmbeddedThisInvocation, 3)
    // same cache and ledger, dimension 16
    val d16Set = vset.copy(dimension = 16)
    val d16    =
      Env(d16Set, eset.copy(model = d16Set.embeddingModel), objects = base.objects, kv = base.kv)
    assertEquals(d16.run(records).textsEmbeddedThisInvocation, 3)
    // and the original model still hits its own cache entries
    assertEquals(base.run(records, request.copy(nonce = "again")).callsThisInvocation, 0)
    // the cache key covers content hash, provider, model ID, version, dimension, and input type
    val k =
      EmbeddingCacheKey(records.head.contentHash, vset.embeddingModel, EmbeddingInputType.Document)
    assertNotEquals(k.id, k.copy(inputType = EmbeddingInputType.Query).id)
    assertNotEquals(k.id, k.copy(model = k.model.copy(provider = "bedrock-titan")).id)
    assertNotEquals(k.id, k.copy(model = k.model.copy(modelId = "voyage-4")).id)
  }

  test("in-run duplicates are embedded once and reused by every unit") {
    val env     = Env()
    val same    = "Both researchers wrote the same text."
    val records = Vector(profile(R1, same), profile(R2, same), profile(R3, "Another text here."))
    val dry     = ok(env.planner.dryRun(vectorManifest(records), exportOf(records)))
    assertEquals((dry.units, dry.uniqueTexts, dry.duplicates, dry.toEmbed), (3, 2, 1, 2))
    val m              = vectorManifest(records)
    val (report, load) = ok(env.ingestion.run(m, exportOf(records), request))
    assertEquals(report.outcome, EmbeddingRunOutcome.Completed)
    assertEquals(env.embedder.textsEmbedded, 2)
    val r = load.get.indexes.head
    assertEquals((r.outcome, r.vectorsWritten, r.vectorsFromCache), (IndexOutcome.Loaded, 3L, 3L))
    assertEquals(
      env.memory.stored("sc-vectors", "researcher-profile-v1", records(0).summaryId).map(_._1),
      env.memory.stored("sc-vectors", "researcher-profile-v1", records(1).summaryId).map(_._1)
    )
  }

  // ---- bounds and resume -----------------------------------------------------------------------

  test(
    "the hard call limit stops cleanly; a resume completes without re-embedding finished batches"
  ) {
    val records = profiles(5)
    val limited = Env(embedding = eset.copy(maxTextsPerBatch = 1, maxCallsPerRun = 2))
    val r1      = limited.run(records)
    r1.outcome match
      case EmbeddingRunOutcome.Stopped(EmbeddingStop.CallLimit, d) =>
        assert(d.contains("max-calls-per-run"), d)
      case other => fail(s"expected a call-limit stop, was $other")
    assertEquals((r1.progress.done, r1.progress.pending, limited.embedder.calls), (2, 3, 2))
    val e1 = entry(limited, r1.runId)
    assertEquals(e1.status, RunStatus.Running)
    val stored = EmbeddingRunProgress.fromJson(e1.progress.get).fold(fail(_), identity)
    assertEquals(stored.limitsReached.size, 1)
    assert(stored.limitsReached.head.startsWith("CALL_LIMIT"), stored.limitsReached.toString)
    // the same request with a raised limit resumes the same run
    val raised = Env(
      embedding = eset.copy(maxTextsPerBatch = 1, maxCallsPerRun = 10),
      objects = limited.objects,
      kv = limited.kv
    )
    val r2 = raised.run(records)
    assertEquals(r2.runId, r1.runId)
    assertEquals(r2.outcome, EmbeddingRunOutcome.Completed)
    // only the three pending texts were sent; counts are not doubled
    assertEquals(raised.embedder.textsEmbedded, 3)
    assertEquals((r2.progress.embedded, r2.progress.callsUsed), (5, 5))
    assertEquals(entry(raised, r1.runId).status, RunStatus.Succeeded)
    // a terminal run takes no more progress
    assert(raised.ledger.recordProgress(r1.runId, "{}", "2026-11-18T00:00:00Z").isLeft)
  }

  test("the token budget stops before a batch that would exceed it; a resume completes") {
    val records = profiles(5)
    // 9 tokens per text, one text per batch: a budget of 20 allows two batches
    val tight = Env(embedding = eset.copy(maxTextsPerBatch = 1, tokenBudgetPerRun = 20L))
    val r1    = tight.run(records)
    assert(r1.outcome.isInstanceOf[EmbeddingRunOutcome.Stopped], r1.outcome.toString)
    assertEquals(
      r1.outcome.asInstanceOf[EmbeddingRunOutcome.Stopped].reason,
      EmbeddingStop.TokenBudget
    )
    assertEquals(
      (r1.progress.done, r1.progress.tokensUsed, tight.embedder.textsEmbedded),
      (2, 18L, 2)
    )
    val wide = Env(
      embedding = eset.copy(maxTextsPerBatch = 1, tokenBudgetPerRun = 100L),
      objects = tight.objects,
      kv = tight.kv
    )
    val r2 = wide.run(records)
    assertEquals(r2.outcome, EmbeddingRunOutcome.Completed)
    assertEquals((wide.embedder.textsEmbedded, r2.progress.tokensUsed), (3, 45L))
  }

  test("calls are paced at least min-call-interval-ms apart") {
    val env = Env(embedding = eset.copy(maxTextsPerBatch = 1, minCallIntervalMillis = 500L))
    env.run(profiles(3))
    assertEquals(env.time.sleeps.toVector, Vector(500L, 500L))
  }

  // ---- retries and failures --------------------------------------------------------------------

  test("429 then success: retried under the policy; attempts are recorded") {
    val env = Env()
    env.embedder.faults.inject("embed", StorageError.Throttled(Service.Embedding, "429", "slow"))
    val r = env.run(profiles(2))
    assertEquals(r.outcome, EmbeddingRunOutcome.Completed)
    assertEquals((r.progress.batches.head.attempts, r.progress.callsUsed), (2, 2))
    assert(ErrorClassifier.embedding(429, "", "").retryable)
    assert(ErrorClassifier.embedding(503, "", "").retryable)
    assert(!ErrorClassifier.embedding(400, "", "input too long").retryable)
    assert(!ErrorClassifier.embedding(401, "", "").retryable)
  }

  test("a non-retryable failure is recorded in the RunLedger with its reason and retry count") {
    val env = Env()
    env.embedder.faults.inject(
      "embed",
      StorageError.Throttled(Service.Embedding, "429", "slow"),
      StorageError.ValidationFailed(Service.Embedding, "400", "bad request")
    )
    val r = env.run(profiles(2))
    r.outcome match
      case EmbeddingRunOutcome.Failed(why) => assert(why.contains("bad request"), why)
      case other                           => fail(s"expected a failure, was $other")
    val e = entry(env, r.runId)
    assertEquals(e.status, RunStatus.Failed)
    val p = EmbeddingRunProgress.fromJson(e.progress.get).fold(fail(_), identity)
    assertEquals(p.batches.head.status, BatchStatus.Failed)
    assertEquals(p.batches.head.attempts, 2)
    assert(p.batches.head.failure.exists(_.contains("bad request")))
    // the failed run is terminal: rerunning it makes no call
    val again = env.run(profiles(2))
    assert(again.outcome.isInstanceOf[EmbeddingRunOutcome.Failed])
    assertEquals(env.embedder.calls, 0)
  }

  test("retries exhausted stops the run (resumable); a later resume completes") {
    val env  = Env()
    val slow = StorageError.Throttled(Service.Embedding, "429", "slow")
    env.embedder.faults.inject("embed", slow, slow, slow, slow) // retry.maxAttempts = 4
    val r1 = env.run(profiles(2))
    assertEquals(
      r1.outcome.asInstanceOf[EmbeddingRunOutcome.Stopped].reason,
      EmbeddingStop.RetriesExhausted
    )
    assertEquals(r1.progress.batches.head.attempts, 4)
    assertEquals(entry(env, r1.runId).status, RunStatus.Running)
    val r2 = env.run(profiles(2))
    assertEquals(r2.outcome, EmbeddingRunOutcome.Completed)
    assertEquals(r2.progress.batches.head.attempts, 5)
  }

  // ---- vector validation -----------------------------------------------------------------------

  test(
    "vector validation: wrong count fails the batch; wrong dimension, NaN, and all-zero are invalid"
  ) {
    assertEquals(
      EmbeddingChecks.resultErrors(EmbeddingResult(Vector(Vector(1f, 2f)), None), 2, 2),
      Left("the provider returned 1 vectors for 2 texts")
    )
    val checks = EmbeddingChecks
      .resultErrors(
        EmbeddingResult(
          Vector(Vector(1f, 2f), Vector(1f), Vector(Float.NaN, 1f), Vector(0f, 0f)),
          None
        ),
        4,
        2
      )
      .fold(fail(_), identity)
    assertEquals(checks.map(_.isDefined), Vector(false, true, true, true))
    val env = Env()
    env.embedder.dropLast = true
    val r = env.run(profiles(3))
    r.outcome match
      case EmbeddingRunOutcome.Failed(why) => assert(why.contains("2 vectors for 3 texts"), why)
      case other                           => fail(s"expected a failure, was $other")
    // nothing of the broken batch was cached
    val p = plan(env, profiles(3))
    assertEquals(ok(env.planner.cached(p)), Set.empty[String])
    // an invalid vector is never cached, even through the cache port directly
    val k = EmbeddingCacheKey(
      profiles(1).head.contentHash,
      vset.embeddingModel,
      EmbeddingInputType.Document
    )
    assert(env.cache.put(k, Vector.fill(Dim)(0f)).isLeft)
    assert(env.cache.put(k, Vector.fill(Dim - 1)(0.5f)).isLeft)
    // the query path validates too
    val bad = DeterministicEmbedder(vset.embeddingModel, Map("q" -> Vector.fill(Dim)(Float.NaN)))
    assert(bad.embedQuery("q").isLeft)
  }

  // ---- dry run ---------------------------------------------------------------------------------

  test("the dry run makes no embedder call and reports the counts") {
    val env     = Env(embedding = eset.copy(maxTextsPerBatch = 2))
    val records = profiles(5) :+ profile("openalex:A9", "Researcher 0001 wrote 0001 papers.")
    val m       = vectorManifest(records)
    val dry     = ok(env.planner.dryRun(m, exportOf(records)))
    assertEquals(env.embedder.calls, 0)
    assertEquals(
      (dry.units, dry.duplicates, dry.uniqueTexts, dry.skipped, dry.toEmbed, dry.rejects.size),
      (6, 1, 5, 0, 5, 0)
    )
    assertEquals((dry.batches, dry.calls, dry.estimatedTokens), (3, 3, 45L))
    env.run(records)
    val after = ok(env.planner.dryRun(m, exportOf(records)))
    assertEquals((after.skipped, after.toEmbed, after.calls, after.estimatedTokens), (5, 0, 0, 0L))
    assertEquals(after.workManifestId, dry.workManifestId)
  }

  // ---- metadata --------------------------------------------------------------------------------

  private val Topic1 = "openalex:T10471"
  private val Comm1  = CommunityId.prefix + R1

  private def summary(
      kind: SummaryKind,
      subjects: Vector[String],
      window: Option[YearWindow],
      template: String,
      evidence: Vector[String]
  ): SemanticSummary =
    val text = s"A ${kind.wire} summary."
    val hash = StableHash.contentHash(text)
    SemanticSummary(
      RecordKind.SemanticSummary.current,
      SemanticSummaryId.derive(kind, subjects, window, template),
      kind,
      subjects,
      window,
      template,
      text,
      hash,
      evidence,
      Provenance(
        SourceType.ScholarChain,
        Snapshot,
        "s/1",
        RunA,
        Some(Policy),
        Some(hash),
        RecordKind.SemanticSummary.current
      )
    )

  private val fiveKinds = Vector(
    summary(
      SummaryKind.ResearcherProfile,
      Vector(R1),
      Some(Window),
      "researcher-profile-v1",
      Vector(s"researcher-metrics/$WindowNm/$R1", R1, "component:openalex:A1", Comm1, Work1)
    ),
    summary(
      SummaryKind.Community,
      Vector(Comm1),
      Some(Window),
      "community-summary-v1",
      Vector(s"communities/$WindowNm/$Comm1", Comm1, R1, R2)
    ),
    summary(
      SummaryKind.CollaborationPath,
      Vector(R1, R2),
      Some(Window),
      "collaboration-path-v1",
      Vector(PathId, R1, R2, Edge12)
    ),
    summary(
      SummaryKind.Work,
      Vector(Work1),
      None,
      "work-summary-v1",
      Vector(Work1, R1, R2, Topic1)
    ),
    summary(SummaryKind.Topic, Vector(Topic1), None, "topic-summary-v1", Vector(Topic1, Work1))
  )

  test("metadata: every required key is present for each of the five kinds, with derived values") {
    val model = vset.embeddingModel
    val mds   = fiveKinds.map { s =>
      assertEquals(summon[Validator[SemanticSummary]].errors(s, ""), Vector.empty, s.summaryKind)
      VectorMetadata.of(
        s,
        SidecarRef("s3://rag-b/semantic-context/x.json", s.contentHash),
        model,
        EmbeddingInputType.Document,
        RunA
      )
    }
    mds.foreach { md =>
      val keys = VectorMetadata.toMap(md).keySet
      assert(VectorMetadata.AlwaysPresentKeys.toSet.subsetOf(keys), s"${md.summaryKind}: $keys")
      assertEquals(VectorMetadata.fromMap(VectorMetadata.toMap(md)), Right(md))
      assertEquals(md.institutionIds, Vector.empty) // documented: no institution field exists
      assertEquals(
        (md.embeddingProvider, md.embeddingModelId, md.embeddingDimension, md.sourceDataset),
        ("voyage", "voyage-4-lite", Dim, "SCHOLARCHAIN")
      )
      assert(VectorMetadata.toMap(md).size <= ServiceLimits.VectorMaxMetadataKeys)
    }
    val (p, c, path, w, t) = (mds(0), mds(1), mds(2), mds(3), mds(4))
    assertEquals(
      (p.researcherIds, p.communityId, p.topicIds),
      (Vector(R1), Some(Comm1), Vector.empty)
    )
    assertEquals((c.researcherIds, c.communityId), (Vector(R1, R2), Some(Comm1)))
    assertEquals((path.researcherIds, path.communityId), (Vector(R1, R2), None))
    assertEquals(
      (w.workId, w.researcherIds, w.topicIds),
      (Some(Work1), Vector(R1, R2), Vector(Topic1))
    )
    assertEquals(
      (t.topicId, t.topicIds, t.researcherIds),
      (Some(Topic1), Vector(Topic1), Vector.empty)
    )
    // windows exist for the windowed kinds only
    assertEquals(mds.map(_.window.isDefined), Vector(true, true, true, false, false))
    assert(VectorMetadata.NonFilterableKeys.size <= ServiceLimits.VectorMaxNonFilterableKeys)
  }

  test("metadata: no kind writes an empty list; absent and [] decode to the same value (P15-R18)") {
    val ListKeys = Vector("researcherIds", "topicIds", "institutionIds")
    val absent   = fiveKinds.map { s =>
      val md = VectorMetadata.of(
        s,
        SidecarRef("s3://rag-b/semantic-context/x.json", s.contentHash),
        vset.embeddingModel,
        EmbeddingInputType.Document,
        RunA
      )
      val map   = VectorMetadata.toMap(md)
      val empty = map.collect { case (k, MetaValue.StrList(xs)) if xs.isEmpty => k }
      assertEquals(empty.toVector, Vector.empty, s.summaryKind)
      val missing = ListKeys.filterNot(map.contains)
      // the form stored before P15-R18 (the baked data) holds [] for each missing key
      val old = map ++ missing.map(_ -> MetaValue.StrList(Vector.empty))
      assertEquals(VectorMetadata.fromMap(old), Right(md))
      assertEquals(VectorMetadata.fromMap(map), Right(md))
      assert(VectorMetadata.fromMap(map - "subjectIds").isLeft)
      // P15-5-1: the list that `of` fills from the subjects may be neither absent nor []
      def refused(k: String): Unit =
        Vector(map - k, old + (k -> MetaValue.StrList(Vector.empty))).foreach { m =>
          val got = VectorMetadata.fromMap(m)
          assert(got.left.exists(_.contains(s"'$k' of a ${s.summaryKind.wire}")), got.toString)
        }
      s.summaryKind match
        case SummaryKind.ResearcherProfile | SummaryKind.CollaborationPath =>
          refused("researcherIds")
        case SummaryKind.Topic                        => refused("topicIds")
        case SummaryKind.Work | SummaryKind.Community =>
          // evidence-derived lists may be empty
          Vector("researcherIds", "topicIds").foreach(k =>
            assert(VectorMetadata.fromMap(map - k).isRight, s"${s.summaryKind} $k")
          )
      s.summaryKind -> missing
    }
    assertEquals(
      absent,
      Vector(
        SummaryKind.ResearcherProfile -> Vector("topicIds", "institutionIds"),
        SummaryKind.Community         -> Vector("topicIds", "institutionIds"),
        SummaryKind.CollaborationPath -> Vector("topicIds", "institutionIds"),
        SummaryKind.Work              -> Vector("institutionIds"),
        SummaryKind.Topic             -> Vector("researcherIds", "institutionIds")
      )
    )
    assertEquals(VectorMetadata.Version, "vector-metadata-v2") // unchanged: both forms are readable
  }

  test("a load of all five kinds is accepted by a store that refuses empty lists (P15-R18)") {
    val parts = fiveKinds.map { s =>
      val windowed = s.window.isDefined
      val dir      = s"load/s3-vectors/${s.summaryKind.wire.toLowerCase.replace('_', '-')}"
      val part     = if windowed then s"$dir/windowName=$WindowNm" else dir
      val e        = LoadManifestEntry(
        tableName = s"summaries/${s.summaryKind.wire.toLowerCase.replace('_', '-')}",
        recordKind = RecordKind.SemanticSummary.family,
        recordSchemaVersion = RecordKind.SemanticSummary.current,
        format = FileFormat.JsonLines,
        path = dir,
        partitionColumns = if windowed then Vector("windowName") else Vector.empty,
        rowCount = 1L,
        fileCount = 1,
        fileContentHash = StableHash.contentHash(Json.encode(s)),
        logicalContentHash = LogicalTableHash.compute(Vector(s)),
        logicalHashVersion = LogicalTableHash.Version,
        neptune = None,
        dynamoDb = None,
        s3Vectors = Some(
          S3VectorsLoadSpec(
            s.summaryKind,
            "summaryId",
            "text",
            "contentHash",
            VectorMetadata.ManifestFields
          )
        )
      )
      (e, s"$part/part-00000-c000.json" -> (Json.encode(s) + "\n"))
    }
    val m =
      manifest(parts.map(_._1), runManifest, LoadTarget.S3Vectors, Some(StoreCounts(5, 5, 5)))
    val env      = Env()
    val ex       = InMemoryExportFiles(parts.map(_._2).toMap)
    val (_, out) = ok(env.ingestion.run(m, ex, request))
    val load     = out.getOrElse(fail("nothing loaded"))
    assertEquals(
      load.indexes.map(i => (i.outcome, i.rejects)),
      Vector.fill(5)((IndexOutcome.Loaded, Vector.empty[VectorReject]))
    )
    assertEquals(
      load.loadState.map(s => (s.status, s.loadedCount)),
      Some((LoadRunStatus.Complete, 5L))
    )
    // the store does refuse the old form, so this test cannot pass on it
    val (key, ix)  = (fiveKinds.head.summaryId, vset.indexes.researchers)
    val (data, md) =
      env.memory.stored(vset.vectorBucket, ix, key).getOrElse(fail("the profile is not stored"))
    val old = PutVector(key, data, md + ("institutionIds" -> MetaValue.StrList(Vector.empty)))
    assert(
      env.memory
        .putVectors(vset.vectorBucket, ix, Vector(old))
        .left
        .exists(_.isInstanceOf[StorageError.ValidationFailed])
    )
    // restored vectors (the baked data) keep their [] and a rerun compares them as unchanged
    ok(env.memory.restore(vset.vectorBucket, ix, key, data, old.metadata))
    ok(env.pointers.states.begin(RunTarget.vectorIndex(ix), RunB, "lm:x", 1L))
    val again = ok(env.loader.load(m, ex)).indexes.head
    assertEquals(
      (again.outcome, again.vectorsUnchanged, again.vectorsWritten),
      (IndexOutcome.Loaded, 1L, 0L)
    )
  }

  test("metadata: the worst-case filterable size stays under the 2 KB bound (S1)") {
    val cap  = vset.maxMetadataListValues
    val rid  = (i: Int) => f"sc:r:v1:$i%032x"                  // 40 characters
    val ids  = Vector.tabulate(cap)(rid)
    val tids = Vector.tabulate(cap)(i => f"openalex:T$i%010d") // 20 characters
    val iids = Vector.tabulate(cap)(i => f"openalex:I$i%014d") // 24 characters
    val base = VectorMetadata(
      "k" * 120,
      SummaryKind.CollaborationPath,
      Vector(rid(1), rid(2)),
      Some(YearWindow(1900, 2099)),
      "collaboration-path-v99",
      ids,
      Some(CommunityId.prefix + rid(1)),
      None,
      None,
      tids,
      iids,
      SourceType.ScholarChain.wire,
      StableHash.contentHash("x"),
      "s3://rag-b/x",
      "s3://rag-b/x#evidenceIds",
      StableHash.contentHash("y"),
      "bedrock-titan",
      "amazon.titan-embed-text-v2:0",
      "titan-v2-2026-11",
      1024,
      EmbeddingInputType.Document,
      "run-" + "f" * 32
    )
    // the worst case of each kind: a work ID of 200 characters, a topic summary's topic, ...
    val cases = Vector(
      base,
      base.copy(
        summaryKind = SummaryKind.Work,
        window = None,
        communityId = None,
        workId = Some("dblp:" + "w" * 195),
        subjectIds = Vector("dblp:" + "w" * 195)
      ),
      base.copy(
        summaryKind = SummaryKind.Topic,
        window = None,
        communityId = None,
        topicId = Some(tids(0)),
        subjectIds = Vector(tids(0))
      ),
      base.copy(summaryKind = SummaryKind.ResearcherProfile, subjectIds = Vector(rid(1)))
    )
    val sizes = cases.map(VectorMetadata.filterableBytes)
    assert(sizes.forall(_ <= ServiceLimits.VectorMaxFilterableMetadataBytes), sizes.toString)
    assert(sizes.max > 1000, sizes.toString) // the case really is large
  }

  // ---- PutVectors request size (Phase 7 review minor 6) -----------------------------------------

  test("the PutVectors size estimate covers the JSON request, not 4 bytes per float") {
    val rnd  = java.util.Random(11L)
    val data = Vector.fill(1024)(rnd.nextFloat() * 2f - 1f) :+ -1.1754943e-38f
    val md   = Map("summaryKind" -> MetaValue.Str("RESEARCHER_PROFILE"))
    val v    = PutVector("k", data, md)
    val json = ujson.write(
      ujson.Obj(
        "key"      -> "k",
        "data"     -> ujson.Obj("float32" -> ujson.Arr.from(data.map(f => ujson.Num(f.toDouble)))),
        "metadata" -> ujson.Obj("summaryKind" -> "RESEARCHER_PROFILE")
      )
    )
    val actual = json.getBytes(StandardCharsets.UTF_8).length.toLong
    assert(
      PutVectorsRequestSize.vector(v) >= actual,
      s"${PutVectorsRequestSize.vector(v)} < $actual"
    )
    assert(4L * data.size < actual) // the Phase 7 estimate undercounted
    // 500 vectors of 1,024 values fit one 20 MiB request (S1)
    assert(500L * PutVectorsRequestSize.vector(v) < ServiceLimits.VectorMaxRequestBytes)
  }

  test("the loader splits PutVectors by the estimated request bytes") {
    val records = profiles(3)
    val one     = Env()
    val probe   = PutVector(
      records.head.summaryId,
      Vector.fill(Dim)(0.5f),
      VectorMetadata.toMap(
        VectorMetadata.of(
          records.head,
          ok(one.contexts.refFor(records.head).left.map(StorageError.Invalid(_))),
          vset.embeddingModel,
          EmbeddingInputType.Document,
          RunId.derive(runManifest)
        )
      )
    )
    val envelope = PutVectorsRequestSize.envelope("sc-vectors", "researcher-profile-v1")
    // room for two vectors per request, not three
    val bound     = envelope + 2L * PutVectorsRequestSize.vector(probe) + 10L
    val env       = Env(vset.copy(maxRequestBytes = bound))
    val m         = vectorManifest(records)
    val (_, load) = ok(env.ingestion.run(m, exportOf(records), request))
    assertEquals(load.map(_.indexes.head.outcome), Some(IndexOutcome.Loaded))
    assertEquals(env.memory.putSizes, Vector(2, 1))
  }

  test("a stopped embedding run loads nothing") {
    val env      = Env(embedding = eset.copy(maxTextsPerBatch = 1, maxCallsPerRun = 1))
    val records  = profiles(3)
    val (r, out) = ok(env.ingestion.run(vectorManifest(records), exportOf(records), request))
    assert(r.outcome.isInstanceOf[EmbeddingRunOutcome.Stopped], r.outcome.toString)
    assertEquals(out, None)
    assertEquals(env.memory.keys("sc-vectors", "researcher-profile-v1"), Vector.empty)
  }
