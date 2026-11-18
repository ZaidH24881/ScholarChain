package scholarchain.rag

import scholarchain.core.*
import scholarchain.rag.embedding.EmbeddingModelSpec
import scholarchain.rag.ingest.*
import scholarchain.rag.smoke.*
import scholarchain.storage.*
import scholarchain.storage.fake.*
import scholarchain.storage.local.LocalStandIn
import RagTestSupport.*

class SmokeSuite extends munit.FunSuite:

  private val cfg   = ragConfig
  private val spec  = EmbeddingModelSpec.voyage(cfg.voyage)
  private val vset  = ok(LocalSettings.vectors(cfg.vectors, spec).left.map(_.mkString("; ")))
  private val smoke = ok(SmokeSpec.load(promptsDir))

  /** Fakes behind the storage factories, with the bag-of-words embedder. */
  private final class World:
    val time    = FakeTime(1000)
    val names   = TableNames(cfg.store.tablePrefix)
    val s3      = LocalSettings.s3(cfg.store)
    val objects = InMemoryObjectStore(
      Set(s3.raw, s3.curated, s3.graph, s3.semanticContext, s3.reports, s3.logs).map(_.bucket)
    )
    val kv      = InMemoryKeyValueStore(ok(LocalStandIn.runtimeSchemas(names).left.map(_.message)))
    val vectors = InMemoryVectorStore()
    VectorIndexSpecs.all(vset).foreach(vectors.createIndex(vset.vectorBucket, _))
    val retrier  = ok(LocalSettings.retrier(cfg.store, time, time).left.map(_.mkString))
    val wiring   = StorageWiring(objects, kv, vectors, s3, names, retrier, time, time)
    val eset     = ok(LocalSettings.embedding(vset, cfg, 100, 10000000L).left.map(_.mkString))
    val embedder = BagOfWordsEmbedder(spec.storageModel)
    val search   = wiring.search(vset)
    def ingest(
        records: Vector[SemanticSummary],
        nonce: String
    ): (EmbeddingRunReport, Option[VectorLoadResult]) =
      val (files, m) = RunFixture.exportOf(records, nonce)
      wiring
        .ingestion(vset, eset, scholarchain.rag.embedding.Utf8UpperBoundEstimator(64), embedder)
        .run(m, InMemoryExportFiles(files), EmbeddingRunRequest("test", 1, nonce))
        .fold(e => fail(e.message), identity)
    def query(
        kind: SummaryKind,
        text: String,
        k: Int = 10,
        f: Option[VectorFilter] = None
    ): Vector[VectorHit] =
      search.search(kind, BagOfWords.vector(text, 1024), k, f).fold(e => fail(e.message), identity)

  private val all = RunFixture.all

  test("cases are derived deterministically from the run's records, with every acceptable key") {
    val cases = SmokeCases.derive(smoke, all)
    assertEquals(cases, SmokeCases.derive(smoke, all.reverse))
    val byName = cases.groupBy(_.name).view.mapValues(_.size).toMap
    assertEquals(byName, Map("researcher" -> 5, "topic" -> 2, "community" -> 2, "paper" -> 4))
    val ada          = all.find(_.text.contains("\"Ada Lovelace\" in window")).get
    val profileCases = cases.filter(_.name == "researcher")
    assertEquals(
      profileCases.map(_.sourceKey),
      all.filter(_.summaryKind == SummaryKind.ResearcherProfile).map(_.summaryId).sorted.take(5)
    )
    assert(
      cases.exists(c => c.query == "Ada Lovelace" && c.expected == Set(ada.summaryId)) ||
        !profileCases.exists(_.query == "Ada Lovelace")
    )
    val community = cases.find(_.name == "community").get
    assert(community.query.contains(", "), community.query)
    assertEquals(
      cases.find(_.query == "Notes on the Analytical Engine").map(_.summaryKind),
      Some(SummaryKind.Work)
    )
    // two units with the same extracted query expect both keys
    val twin = RunFixture.profile(RunFixture.Person("openalex:A9", "Ada Lovelace", "openalex:A4"))
    val both = SmokeCases.derive(smoke, all :+ twin).find(_.query == "Ada Lovelace")
    assert(both.forall(_.expected == Set(ada.summaryId, twin.summaryId)), both.toString)
  }

  test("the expected-neighbor checker: rank, top-k pass, kind pass rate, AUC, percentiles") {
    assertEquals(ExpectedNeighbors.rank(Vector("a", "b", "c"), Set("c", "x")), Some(3))
    assertEquals(ExpectedNeighbors.rank(Vector("a"), Set("z")), None)
    assert(ExpectedNeighbors.passes(Some(10), 10) && !ExpectedNeighbors.passes(Some(11), 10))
    assert(!ExpectedNeighbors.passes(None, 10))
    assertEquals(
      ExpectedNeighbors.kindPasses(Vector(true, true, false, true, false), 0.6),
      (0.6, true)
    )
    assertEquals(ExpectedNeighbors.kindPasses(Vector(true, false, false), 0.6)._2, false)
    assertEquals(ExpectedNeighbors.kindPasses(Vector.empty, 0.0)._2, false)
    assertEquals(ExpectedNeighbors.auc(Vector(0.1, 0.2), Vector(0.3, 0.4)), Some(1.0))
    assertEquals(ExpectedNeighbors.auc(Vector(0.5), Vector(0.5)), Some(0.5))
    assertEquals(ExpectedNeighbors.auc(Vector(0.9), Vector(0.1, 0.95)), Some(0.5))
    assertEquals(ExpectedNeighbors.auc(Vector.empty, Vector(1.0)), None)
    val xs = Vector(5.0, 1.0, 3.0, 2.0, 4.0)
    assertEquals(
      (ExpectedNeighbors.percentile(xs, 50), ExpectedNeighbors.percentile(xs, 100)),
      (3.0, 5.0)
    )
  }

  test("the call-limited port refuses after its limit, retries included, with a final error") {
    val w     = World()
    val port  = CallLimitedPort(w.embedder, 2)
    val calls = (1 to 3).map(_ => port.embedQuery("x"))
    assert(calls.take(2).forall(_.isRight))
    assert(calls(2).left.exists(e => !e.retryable && e.message.contains("call limit")))
    assertEquals((port.calls, w.embedder.calls), (2, 2))
  }

  test("ranking, metadata filters, and run scoping over the fake index") {
    val w        = World()
    val (r1, l1) = w.ingest(all, "run-a")
    assertEquals(r1.outcome, EmbeddingRunOutcome.Completed)
    assert(l1.exists(_.succeeded), l1.toString)
    val ada = all.find(_.text.contains("\"Ada Lovelace\" in window")).get
    assertEquals(w.query(SummaryKind.ResearcherProfile, "Ada Lovelace").head.key, ada.summaryId)
    // metadata filter: works with Ada among their listed authors only
    val adaWorks = w
      .query(SummaryKind.Work, "computer", f = Some(VectorFilter.Researcher("openalex:A1")))
      .map(_.key)
      .toSet
    assertEquals(
      adaWorks,
      all
        .filter(s => s.summaryKind == SummaryKind.Work && s.evidenceIds.contains("openalex:A1"))
        .map(_.summaryId)
        .toSet
    )
    val byModel = w.query(
      SummaryKind.Topic,
      "computing",
      f = Some(VectorFilter.EmbeddingModelIs("voyage-4-lite"))
    )
    assertEquals(byModel.size, 2)
    assert(
      w.query(
        SummaryKind.Topic,
        "computing",
        f = Some(VectorFilter.EmbeddingModelIs("other-model"))
      ).isEmpty
    )
    // run B drops one work; its vector stays stored with run A's stamp and is never returned
    val dropped  = all.find(_.text.contains("Go To Statement")).get
    val runB     = all.filterNot(_ == dropped)
    val (r2, l2) = w.ingest(runB, "run-b")
    assertEquals(r2.outcome, EmbeddingRunOutcome.Completed)
    assert(l2.exists(_.succeeded), l2.toString)
    assertEquals(w.embedder.calls, 1) // run B embedded nothing new: every text was cached
    assert(w.vectors.keys(vset.vectorBucket, "paper-abstract-v1").contains(dropped.summaryId))
    val hits = w.query(SummaryKind.Work, dropped.text)
    assert(!hits.exists(_.key == dropped.summaryId), hits.map(_.key).toString)
    assertEquals(
      hits.map(_.metadata.runId).distinct,
      Vector(RunFixture.exportOf(runB, "run-b")._2.provenance.runId)
    )
  }

  test("the smoke runner checks query cases, self-retrieval, and same-community AUC") {
    val w = World()
    w.ingest(all, "run-a")
    val runner =
      SmokeRunner(smoke, vset, w.search, w.wiring.pointers, () => w.time.nowMillis() * 1000000L)
    val cases = SmokeCases.derive(smoke, all)
    val port  = CallLimitedPort(w.embedder, smoke.maxProviderCalls)
    val res   = runner.runCases(cases, port, w.retrier)
    assertEquals(port.calls, cases.size)
    assert(res.forall(_.passed), res.filterNot(_.passed).toString)
    assert(res.filter(_.c.name == "researcher").forall(_.rank.contains(1)))
    val self = ok(runner.selfChecks(w.vectors).left.map(_.message))
    assertEquals(
      self.size,
      all.groupBy(_.summaryKind).values.map(v => math.min(v.size, smoke.docSamplesPerIndex)).sum
    )
    assert(self.forall(_.passed), self.toString)
    val auc = ok(runner.sameCommunity(w.vectors).left.map(_.message))
    assertEquals(auc.size, 6)
    assert(auc.forall(_._3 > 0.5), auc.toString)
    val report = SmokeReport.json(
      smoke,
      spec.versionToken,
      res,
      self,
      auc,
      Vector(("researcher-profile-v1", 6, 6)),
      port.calls,
      true
    )
    assert(report("passed").bool, ujson.write(report))
    assertEquals(
      report("latency")("label").str,
      "local in-memory index (LocalStandIn), not S3 Vectors"
    )
    // with no active run, the runner fails closed
    val empty = World()
    assert(
      SmokeRunner(smoke, vset, empty.search, empty.wiring.pointers, () => 0L)
        .selfChecks(empty.vectors)
        .isLeft
    )
  }

  test("the smoke spec is bounded: at most 30 provider calls, thresholds fixed before any run") {
    assertEquals(
      (smoke.specVersion, smoke.topK, smoke.maxProviderCalls),
      ("retrieval-smoke-v1", 10, 30)
    )
    assertEquals(smoke.cases.map(_.name), Vector("researcher", "topic", "community", "paper"))
    val text = java.nio.file.Files.readString(promptsDir.resolve(SmokeSpec.RelativePath))
    assert(
      SmokeSpec.parse(text.replace("\"maxProviderCalls\": 30", "\"maxProviderCalls\": 31")).isLeft
    )
    assert(SmokeSpec.parse(text.replace("\"casesPerKind\": 5", "\"casesPerKind\": 9")).isLeft)
    // every marker the cases are extracted after is a literal of the Spark renderer
    val source = java.nio.file.Files.readString(
      repoRoot.resolve("modules/spark/src/main/scala/scholarchain/spark/SemanticSummaries.scala")
    )
    smoke.cases.foreach(c => assert(source.contains("\"" + c.after + "\""), c.after))
  }
