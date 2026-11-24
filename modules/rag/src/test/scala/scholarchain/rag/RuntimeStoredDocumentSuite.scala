package scholarchain.rag

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import scholarchain.core.*
import scholarchain.core.config.SemanticQueryVectors
import scholarchain.rag.embedding.EmbeddingModelSpec
import scholarchain.rag.ingest.LocalSettings
import scholarchain.rag.runtime.*
import scholarchain.rag.runtime.benchmark.*
import scholarchain.storage.*
import scholarchain.storage.fake.{InMemoryKeyValueStore, InMemoryVectorStore}
import scholarchain.storage.local.LocalStandIn
import RagTestSupport.{ok, promptsDir}
import RuntimeFixture.*
import RuntimeTestSupport.*

// Phase 15, work order 08: port-typed runtime reads, stored-document query vectors, and the
// retrieval-mode tool of Experiment E.
class RuntimeStoredDocumentSuite extends munit.FunSuite:
  import QueryOperation.*

  private val R2   = "run-" + "c" * 32
  private val rag  = RagTestSupport.ragConfig
  private val spec = EmbeddingModelSpec.voyage(rag.voyage)
  private val vset = ok(LocalSettings.vectors(rag.vectors, spec).left.map(_.mkString("; ")))
  private val dim  = vset.embeddingModel.outputDimension

  private val index: SummaryKind => String = k => VectorIndexSpecs.forKind(vset, k).indexName

  // ------------------------------------------------------------------ item 1: port-typed reads

  // One registry: pointers and load states of `targets`, all on `run` COMPLETE.
  private final class Registry(run: String, targets: Vector[RunTarget]):
    val time     = FakeTime(0)
    val names    = TableNames(rag.store.tablePrefix)
    val kv       = InMemoryKeyValueStore(ok(LocalStandIn.runtimeSchemas(names).left.map(_.message)))
    val retrier  = ok(LocalSettings.retrier(rag.store, time, time).left.map(_.mkString))
    val pointers = ActiveRunPointers(kv, names, retrier, time)

    private val table = ok(names.physical("artifact-registry"))

    private def put(i: Item): Unit = kv.put(table, i, None).fold(e => fail(e.message), _ => ())

    targets.foreach { t =>
      val at = "2026-11-20T00:00:00Z"
      val m  = s"lm:${t.id}"
      val a  = ActiveRun(t, run, m, "sha256:" + "0" * 64, 1L, PointerMove.Advance, at, None, None)
      put(pointers.toItem(a, pointers.Active))
      put(
        pointers.states
          .toItem(LoadState(t, run, m, LoadRunStatus.Complete, 0L, 0L, 1L, at, None))
      )
    }

  // The ports a serving test does not touch are absent on purpose: a read through one fails the
  // test.
  private def ports(graph: ActiveRunPointers, analytics: ActiveRunPointers, search: VectorSearch) =
    RuntimeReadPorts(null, null, null, None, search, null, graph, analytics)

  private def noSearch: VectorSearch = null

  test("the hybrid serves the graph run of the AWS pointers and the baked DynamoDB run") {
    val aws   = Registry(Run, Vector(RunTarget.Neptune))
    val baked = Registry(Run, Vector(RunTarget.DynamoDb))
    val reads = LocalRuntimeReads(ports(aws.pointers, baked.pointers, noSearch), Snapshot)
    assertEquals(reads.servingRun, Right(Run))
    assertEquals(reads.graphRunId, Right(Run))
    assertEquals(reads.snapshot, Snapshot)
    // neither registry alone serves both targets
    assert(ServingRun.agreed(aws.pointers).isLeft && ServingRun.agreed(baked.pointers).isLeft)
    // swapped, each registry lacks its target: fail closed
    val swapped = LocalRuntimeReads(ports(baked.pointers, aws.pointers, noSearch), Snapshot)
    assertEquals(swapped.servingRun.left.toOption.flatMap(_.failClosedCode).isDefined, true)
  }

  test("the hybrid fails closed when the AWS graph serves another run than the baked tables") {
    val aws   = Registry(R2, Vector(RunTarget.Neptune))
    val baked = Registry(Run, Vector(RunTarget.DynamoDb))
    val reads = LocalRuntimeReads(ports(aws.pointers, baked.pointers, noSearch), Snapshot)
    reads.servingRun match
      case Left(e: StorageError.RunMismatch) =>
        assert(e.message.contains(R2) && e.message.contains(Run), e.message)
      case other => fail(s"expected RunMismatch, was $other")
  }

  test("the stand-in (one registry for both) agrees as before") {
    val one   = Registry(Run, Vector(RunTarget.Neptune, RunTarget.DynamoDb))
    val reads = LocalRuntimeReads(ports(one.pointers, one.pointers, noSearch), Snapshot)
    assertEquals(reads.servingRun, ServingRun.agreed(one.pointers))
    assertEquals(reads.servingRun, Right(Run))
  }

  // ------------------------------------------------------------------ item 2: stored documents

  private def textVector(s: SemanticSummary): Vector[Float] = BagOfWords.vector(s.text, dim)

  // The stored vectors of `stored`; every lookup is recorded.
  private final class Stored(stored: Vector[SemanticSummary] = units):
    var keys: Vector[(SummaryKind, String)] = Vector.empty

    def lookup: StoredVectorLookup = (k, key) =>
      keys :+= ((k, key))
      Right(stored.find(s => s.summaryKind == k && s.summaryId == key).map(textVector))

  private def storedDocument(l: StoredVectorLookup): QueryVectorSource =
    ok(QueryVectorSource.configured(SemanticQueryVectors.StoredDocument, l, cfg, promptsDir))

  private def draft(op: QueryOperation): PlanDraft =
    val none = Vector.empty[String]
    val w    = cfg.windows.find(_.window == Recent).get
    PlanDraft(op, none, w, None, none, none, none, None, None, None)

  private def stage(source: QueryVectorSource, reads: RuntimeReads = Reads()): SemanticStage =
    SemanticStage(reads, source, index, DistanceMetric.Cosine, 5, identity)

  test("the derived profile key is the profile unit key of the frozen benchmark") {
    val path   = promptsDir.resolve(RetrievalModes.QuestionsPath)
    val frozen = ok(QuestionSetCodec.parse(Files.readString(path, StandardCharsets.UTF_8)))
    val units  = frozen.questions
      .flatMap(_.units)
      .filter(_.kind == SummaryKind.ResearcherProfile)
      .map(_.key)
      .distinct
    val stored   = Stored()
    val mengying = "sc:r:v1:1a733c6e97358d250d990eb2bbf6d71c"
    storedDocument(stored.lookup).lookup("q", SummaryKind.ResearcherProfile, Vector(mengying))
    assertEquals(stored.keys.map(_._2), units)
  }

  test("the query is the subject's stored vector; the self-hit is kept, listed, and disclosed") {
    val stored = Stored()
    var sent   = Vector.empty[Vector[Float]]
    val reads  = new Reads():
      override def searchVectors(
          k: SummaryKind,
          v: Vector[Float],
          topK: Int,
          f: Option[VectorFilter]
      ) =
        sent :+= v
        super.searchVectors(k, v, topK, f)
    val out = stage(storedDocument(stored.lookup), reads)
      .run("unrelated words", draft(ResearcherProfile), Vector(Ada.id), Run)
    val ada = profile(Ada)
    assertEquals(stored.keys, Vector((SummaryKind.ResearcherProfile, ada.summaryId)))
    assertEquals(sent, Vector(textVector(ada)))
    assertEquals(out.items.map(_.candidate.metadata.vectorKey), Vector(ada.summaryId))
    assertEquals(out.queryKeys, Vector(ada.summaryId))
    assertEquals(out.selfHits, Vector(ada.summaryId))
    assertEquals(out.disclosures, Vector(StoredDocumentVectors.Disclosure))
    assertEquals(out.missing, Vector.empty)
  }

  test("every kind but the topic uses the first subject's profile vector") {
    val stored = Stored()
    val source = storedDocument(stored.lookup)
    val ada    = profile(Ada).summaryId
    SummaryKind.values.foreach { k =>
      source.lookup("q", k, Vector(Ada.id, Alan.id)) match
        case QueryVector.StoredDocument(v, key) =>
          assert(k != SummaryKind.Topic)
          assertEquals((v, key), (textVector(profile(Ada)), ada))
        case QueryVector.Missing(note) =>
          assertEquals(k, SummaryKind.Topic)
          assert(note.contains("TOPIC"), note)
        case other => fail(s"$k: $other")
    }
    assertEquals(stored.keys.map(_._2).distinct, Vector(ada))
  }

  test("a missing stored vector skips the index and is recorded; nothing is searched") {
    val reads = new Reads(failSearch = true)
    val none  = Stored(Vector.empty)
    val out   = stage(storedDocument(none.lookup), reads)
      .run("q", draft(ResearcherProfile), Vector(Ada.id), Run)
    assertEquals(out.items, Vector.empty)
    assertEquals(out.missing.size, 1)
    assert(
      out.missing.head.contains("no stored profile vector") && out.missing.head.contains(Ada.id)
    )
    assertEquals(out.disclosures, Vector.empty)
    assertEquals(out.failClosed, None)
    // no subject: the topic and work indexes are skipped and recorded
    val topics = stage(storedDocument(none.lookup)).run("q", draft(SemanticContext), Vector(), Run)
    assertEquals(topics.missing.size, 2)
    assertEquals(none.keys.size, 1)
  }

  test("a fail-closed lookup fails the stage closed; another error is a missing note") {
    val mismatch = StorageError.RunMismatch("index serves another run")
    val closed   = stage(storedDocument((_, _) => Left(mismatch)))
      .run("q", draft(ResearcherProfile), Vector(Ada.id), Run)
    assertEquals(closed.failClosed, Some(mismatch))
    val invalid = stage(storedDocument((_, _) => Left(StorageError.Invalid("bad vector"))))
      .run("q", draft(ResearcherProfile), Vector(Ada.id), Run)
    assertEquals(invalid.failClosed, None)
    assert(invalid.missing.exists(_.contains("bad vector")), invalid.missing.toString)
  }

  test("storage StoredVectors and VectorSearch over one served index retrieve the self-hit") {
    val target = RunTarget.vectorIndex(index(SummaryKind.ResearcherProfile))
    val reg    = Registry(Run, Vector(target, RunTarget.Neptune, RunTarget.DynamoDb))
    val store  = InMemoryVectorStore()
    VectorIndexSpecs.all(vset).foreach(store.createIndex(vset.vectorBucket, _))
    val ada  = profile(Ada)
    val ref  = s"s3://local-rag/semantic-context/${ada.summaryId.drop(3)}.json"
    val side = SidecarRef(ref, StableHash.contentHash("doc"))
    val meta = VectorMetadata.of(ada, side, vset.embeddingModel, EmbeddingInputType.Document, Run)
    val put  = PutVector(ada.summaryId, textVector(ada), VectorMetadata.toMap(meta))
    store
      .putVectors(vset.vectorBucket, index(SummaryKind.ResearcherProfile), Vector(put))
      .fold(e => fail(e.message), identity)
    val live = LocalRuntimeReads(
      ports(
        reg.pointers,
        reg.pointers,
        VectorSearch(store, vset, reg.pointers, reg.retrier)
      ),
      Snapshot
    )
    // the storage-backed search behind the port type, with the fixture's documents
    val reads = new Reads():
      override def searchVectorsInRun(
          runId: String,
          k: SummaryKind,
          v: Vector[Float],
          topK: Int,
          f: Option[VectorFilter]
      ) = live.searchVectorsInRun(runId, k, v, topK, f)
    val lookup: StoredVectorLookup =
      StoredVectors(store, vset, reg.pointers, reg.retrier).vectorOf
    val source = storedDocument(lookup)
    val out    = stage(source, reads).run("q", draft(ResearcherProfile), Vector(Ada.id), Run)
    assertEquals(out.selfHits, Vector(ada.summaryId))
    assertEqualsDouble(out.items.head.score, 1.0, 1e-5)
    val other = stage(source, reads).run("q", draft(ResearcherProfile), Vector(Ada.id), R2)
    assertEquals(other.failClosed.flatMap(_.failClosedCode), Some(StorageError.RunMismatchCode))
  }

  test("disabled stays disabled: no lookup, no note, no disclosure") {
    val stored = Stored()
    val source = ok(
      QueryVectorSource.configured(SemanticQueryVectors.Disabled, stored.lookup, cfg, promptsDir)
    )
    val out = stage(source).run("q", draft(ResearcherProfile), Vector(Ada.id), Run)
    assertEquals(out, SemanticOutput(Vector.empty, Vector.empty, Vector.empty))
    assertEquals(stored.keys, Vector.empty)
  }

  test("an unknown profile window is refused by the configuration") {
    val bad = cfg.copy(retrieval = cfg.retrieval.copy(profileWindow = "no-such-window"))
    assert(RuntimeConfig.errors(bad).exists(_.contains("profile-window")))
    assertEquals(RuntimeConfig.errors(cfg), Vector.empty)
  }

  // ------------------------------------------------------------------ item 4: the workflow

  private lazy val set: QuestionSet =
    val bench    = ok(BenchmarkSpec.load(promptsDir))
    val profiles = units
      .filter(_.summaryKind == SummaryKind.ResearcherProfile)
      .map(u => ProfileUnit(u.summaryId, u.subjectIds.head))
    val topics = Vector(TopicUnit(topic.summaryId, "Computing History"))
    ok(
      BenchmarkGenerator(bench, cfg, Reads(), Records(), profiles, topics).generate(Run, Snapshot)
    )

  test("the benchmark rules hold with stored-document vectors; injected context is removed") {
    val sink   = Sink()
    val runner = BenchmarkRunner(
      cfg,
      prompts,
      Reads(),
      storedDocument(Stored().lookup),
      index,
      DistanceMetric.Cosine,
      estimator,
      sink,
      FakeTime(0),
      None,
      blocks,
      "rag-config-1",
      "t"
    )
    val runs   = ok(runner.runAll(set)).runs
    val scores = runs.map((q, r) => BenchmarkScorer.score(q, r, cfg))
    // the topic question has no researcher subject, so it has no query vector and abstains
    val topicIds = set.questions.filter(_.category == "semantic-topic").map(_.id)
    assertEquals(topicIds.size, 1)
    val missed = scores.filter(_.problems.nonEmpty).map(_.id)
    assertEquals(missed, topicIds)
    assertEquals(
      runs.find(_._1.id == topicIds.head).flatMap(_._2.abstention).map(_.code),
      Some("MISSING_EVIDENCE")
    )
    val injected = runs.filter(_._1.injection.exists(_.where == "RETRIEVED")).map(_._2)
    assert(injected.nonEmpty)
    injected.foreach { r =>
      assert(r.bundle.exists(_.semantic.nonEmpty))
      assert(!r.answer.summary.contains("9999"))
      assert(r.verification.exists(_.checks.exists(c => !c.kept && c.claim.text.contains("9999"))))
    }
    // the disclosure is in the answer and in the schema-valid audit of a question that used it
    val used = runs.map(_._2).filter(_.bundle.exists(_.semantic.nonEmpty))
    assert(used.nonEmpty)
    used.foreach { r =>
      assert(r.answer.summary.contains(StoredDocumentVectors.Disclosure))
      assertEquals(prompts.auditSchema.errors(r.audit), Vector.empty)
    }
  }

  // ------------------------------------------------------------------ item 3: retrieval modes

  private def live(reads: RuntimeReads = Reads(), l: StoredVectorLookup = Stored().lookup) =
    LiveRetrieval("image-standin", reads, l, index, DistanceMetric.Cosine, estimator)

  private def tool(l: LiveRetrieval = live()): RetrievalModes =
    var t = 0L
    RetrievalModes(
      l,
      cfg,
      storedDocument(l.stored),
      () =>
        t += 1000000L
        t
    )

  private def rows(id: String, l: LiveRetrieval = live()): Map[RetrievalMode, RetrievalRow] =
    val r = ok(tool(l).run(set, "sha256:x", Vector(id)))
    assertEquals(r.rows.map(_.mode), RetrievalMode.values.toVector)
    r.rows.map(x => x.mode -> x).toMap

  test("the three modes retrieve what they say, and overlap is counted apart from self-hits") {
    val q         = set.questions.find(_.id == "q03").get
    val by        = rows("q03")
    val (g, v, f) =
      (by(RetrievalMode.GraphOnly), by(RetrievalMode.VectorsOnly), by(RetrievalMode.Fused))
    val ada = profile(Ada).summaryId
    assert(q.values.nonEmpty && q.units.nonEmpty)
    assertEquals(Vector(g, v, f).map(_.status).distinct, Vector("OK"))
    assert(g.graphIds.nonEmpty && g.vectorKeys.isEmpty)
    assertEquals((g.valuesMatched, g.unitsFound), (q.values.size, 0))
    // vectors alone never state a graph fact
    assertEquals(v.graphIds, Vector.empty)
    assertEquals((v.valuesMatched, v.valuesExpected), (0, q.values.size))
    assertEquals(v.vectorKeys, Vector(ada))
    assertEquals((v.unitsFound, v.unitsBeyondSelf, v.unitsExpected), (1, 0, 1))
    assertEquals(v.selfHits, Vector(ada))
    assertEquals(f.graphIds.toSet, g.graphIds.toSet)
    assertEquals((f.vectorKeys, f.valuesMatched), (v.vectorKeys, g.valuesMatched))
    assertEquals(g.resolutionMatched, g.resolutionExpected)
    assertEquals(Vector(g, v, f).map(_.latencyMicros), Vector(1000L, 1000L, 1000L))
  }

  test("a question without a subject, an unsupported one, and a failing store are reported") {
    val rank = rows("q01")
    assertEquals(rank(RetrievalMode.VectorsOnly).vectorKeys, Vector.empty)
    assert(rank(RetrievalMode.GraphOnly).valuesMatched > 0)
    val amb = set.questions.find(_.abstainCode.contains("AMBIGUOUS_IDENTITY")).get.id
    assertEquals(rows(amb).values.map(_.status).toSet, Set("UNSUPPORTED"))
    val inst = set.questions.find(_.abstainCode.contains("FILTER_NOT_APPLICABLE")).get.id
    assertEquals(rows(inst).values.map(_.status).toSet, Set("UNSUPPORTED"))
    val closed = live(l = (_, _) => Left(StorageError.RunMismatch("other run")))
    val by     = rows("q03", closed)
    assertEquals(by(RetrievalMode.GraphOnly).status, "OK")
    assertEquals(by(RetrievalMode.VectorsOnly).status, "FAILED")
    assertEquals(by(RetrievalMode.Fused).status, "FAILED")
    assertEquals(by(RetrievalMode.Fused).valuesMatched, 0)
    assert(!ok(tool(closed).run(set, "h", Vector("q03"))).ok)
  }

  test("the tool refuses another run, unknown, repeated, missing, or too many questions") {
    val t = tool()
    assert(t.run(set.copy(runId = R2), "h", Vector("q03")).left.exists(_.contains(R2)))
    assert(t.run(set, "h", Vector("q99")).isLeft)
    assert(t.run(set, "h", Vector("q03", "q03")).isLeft)
    assert(t.run(set, "h", Vector.empty).isLeft)
    assert(t.run(set, "h", set.questions.take(11).map(_.id)).isLeft)
  }

  test("the printed lines name the backend and count no LLM or embedding call") {
    val r     = ok(tool(live().copy(backend = "aws-hybrid")).run(set, "sha256:x", Vector("q03")))
    val lines = r.lines
    assertEquals(lines.size, 5)
    assert(lines.head.startsWith(s"RETRIEVAL_MODES backend=aws-hybrid run=$Run"), lines.head)
    assert(lines.head.endsWith("retrievals=3 llm_calls=0 embedding_calls=0"), lines.head)
    val body = lines.slice(1, 4).map(l => ujson.read(l.stripPrefix("RETRIEVAL ")))
    assertEquals(body.map(_("mode").str), Vector("graph-only", "s3-vectors-only", "fused"))
    assert(body.forall(_("backend").str == "aws-hybrid"))
    assertEquals(lines.last, "RETRIEVAL_RESULT OK=3")
  }

  test("the manifest's questions must be the question set's own texts") {
    def manifest(ids: Vector[String], texts: Vector[String]): String =
      def arr(v: Vector[String]) = ujson.Arr.from(v.map(ujson.Str(_)))
      ujson.write(
        ujson.Obj(
          "parameters" -> ujson.Obj("question_ids" -> arr(ids), "questions" -> arr(texts))
        )
      )
    val qs    = set.questions.take(3)
    val ids   = qs.map(_.id)
    val texts = qs.map(_.question)
    assertEquals(RetrievalModes.manifestIds(manifest(ids, texts), set), Right(ids))
    val drifted = RetrievalModes.manifestIds(manifest(ids, texts.updated(1, "other")), set)
    assert(drifted.left.exists(_.contains(ids(1))), drifted.toString)
    assert(RetrievalModes.manifestIds(manifest(ids, texts.take(2)), set).isLeft)
    assert(RetrievalModes.manifestIds("{}", set).isLeft)
  }

  test("the subcommand exits 2 on usage errors and 1 when the question set is for another run") {
    var out                      = Vector.empty[String]
    def call(args: String*): Int =
      RetrievalModes.command(args, live(), cfg, promptsDir, l => out :+= l)
    assertEquals(call("--unknown", "x"), 2)
    assertEquals(call(), 2)
    assertEquals(call("--question-ids", "q03", "--manifest", "m.json"), 2)
    assertEquals(call("--question-ids", "q03"), 1)
    assert(out.last.startsWith("RETRIEVAL_RESULT error: the question set is for"), out.last)
  }
