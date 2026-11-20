package scholarchain.rag

import scholarchain.core.*
import scholarchain.rag.embedding.EmbeddingModelSpec
import scholarchain.rag.ingest.LocalSettings
import scholarchain.rag.runtime.*
import scholarchain.storage.*
import scholarchain.storage.fake.{InMemoryKeyValueStore, InMemoryVectorStore}
import scholarchain.storage.local.LocalStandIn
import RagTestSupport.ok
import RuntimeFixture.*
import RuntimeTestSupport.*

// Phase 11, work order 37 (B35b-5, ruling 3): semantic reads are pinned to the run the question
// resolved through `servingRun`. The graph and DynamoDB serve run R1 (the fixture run `Run`); the
// vector indexes are a real storage `VectorSearch` whose pointers and load states serve run R2
// COMPLETE. The question must fail closed (RUN_MISMATCH, `WorkflowFailure.NotServed`) with no
// R2 context in any bundle, never answer on R1 facts plus R2 context.
class RuntimeVectorRunSuite extends munit.FunSuite:
  import QueryOperation.*

  private val R2   = "run-" + "c" * 32
  private val rag  = RagTestSupport.ragConfig
  private val spec = EmbeddingModelSpec.voyage(rag.voyage)
  private val vset = ok(LocalSettings.vectors(rag.vectors, spec).left.map(_.mkString("; ")))

  // The fixture's semantic-context URI (what `Reads.readContext` serves).
  private def uri(s: SemanticSummary): String =
    s"s3://local-rag/semantic-context/${s.summaryId.drop(3)}.json"

  // Every vector index, loaded with the fixture units stamped `run`, its pointer and load state
  // on `run` COMPLETE: the storage search port the runtime uses.
  private final class ServedIndex(run: String):
    val time     = FakeTime(0)
    val names    = TableNames(rag.store.tablePrefix)
    val kv       = InMemoryKeyValueStore(ok(LocalStandIn.runtimeSchemas(names).left.map(_.message)))
    val retrier  = ok(LocalSettings.retrier(rag.store, time, time).left.map(_.mkString))
    val pointers = ActiveRunPointers(kv, names, retrier, time)
    val store    = InMemoryVectorStore()
    val search   = VectorSearch(store, vset, pointers, retrier)

    private val table = ok(names.physical("artifact-registry"))

    private def put(i: Item): Unit = kv.put(table, i, None).fold(e => fail(e.message), _ => ())

    private def serve(t: RunTarget): Unit =
      val at = "2026-11-20T00:00:00Z"
      val m  = s"lm:${t.id}"
      val a  = ActiveRun(t, run, m, "sha256:" + "0" * 64, 1L, PointerMove.Advance, at, None, None)
      put(pointers.toItem(a, pointers.Active))
      val s = LoadState(t, run, m, LoadRunStatus.Complete, 0L, 0L, 1L, at, None)
      put(pointers.states.toItem(s))

    private def vectorOf(s: SemanticSummary): PutVector =
      val sidecar = SidecarRef(uri(s), StableHash.contentHash("doc"))
      val meta    =
        VectorMetadata.of(s, sidecar, vset.embeddingModel, EmbeddingInputType.Document, run)
      val data = BagOfWords.vector(s.text, vset.embeddingModel.outputDimension)
      PutVector(s.summaryId, data, VectorMetadata.toMap(meta))

    VectorIndexSpecs.all(vset).foreach { ix =>
      store.createIndex(vset.vectorBucket, ix)
      serve(RunTarget.vectorIndex(ix.indexName))
    }
    units.groupBy(_.summaryKind).toVector.sortBy(_._1.wire).foreach { (k, ss) =>
      val ix = VectorIndexSpecs.forKind(vset, k).indexName
      store.putVectors(vset.vectorBucket, ix, ss.map(vectorOf)).fold(e => fail(e.message), identity)
    }

  // The fixture graph and DynamoDB on R1 (`servingRun` is `Run`), with the semantic reads going to
  // the storage search over `ix`: unpinned `search`, and `searchInRun` for the pinned read.
  private final class Split(ix: ServedIndex) extends Reads():
    override def searchVectors(
        kind: SummaryKind,
        v: Vector[Float],
        topK: Int,
        f: Option[VectorFilter]
    ): Read[Vector[VectorHit]] = ix.search.search(kind, v, topK, f)

    override def searchVectorsInRun(
        runId: String,
        kind: SummaryKind,
        v: Vector[Float],
        topK: Int,
        f: Option[VectorFilter]
    ): Read[Vector[VectorHit]] = ix.search.searchInRun(runId, kind, v, topK, f)

  private val Question = "What is the profile of Ada Lovelace?"

  private def profileDraft: PlanDraft =
    val none = Vector.empty[String]
    val w    = cfg.windows.find(_.window == Recent).get
    PlanDraft(ResearcherProfile, none, w, None, none, none, none, None, None, None)

  private def stage(reads: RuntimeReads): SemanticStage =
    val index = (k: SummaryKind) => VectorIndexSpecs.forKind(vset, k).indexName
    SemanticStage(reads, vectors, index, DistanceMetric.Cosine, 5, identity)

  test(
    "work order 37: the semantic stage searches only the question's run; R2 context is refused"
  ) {
    assertNotEquals(R2, Run)
    val reads = Split(ServedIndex(R2))
    assertEquals(reads.servingRun, Right(Run))
    // the index does serve R2 context: an unpinned search returns it (the B35b-5 defect's input)
    val q        = BagOfWords.vector(Question, vset.embeddingModel.outputDimension)
    val filter   = Some(VectorFilter.Researcher(Ada.id))
    val unpinned = reads.searchVectors(SummaryKind.ResearcherProfile, q, 5, filter)
    assert(unpinned.exists(hs => hs.nonEmpty && hs.forall(_.metadata.runId == R2)), unpinned)
    // pinned to the question's run R1: RUN_MISMATCH, no hit, no item
    val out = stage(reads).run(Question, profileDraft, Vector(Ada.id), Run)
    assertEquals(out.items, Vector.empty)
    assert(out.failClosed.exists(_.isInstanceOf[StorageError.RunMismatch]), out.toString)
    assertEquals(out.failClosed.flatMap(_.failClosedCode), Some(StorageError.RunMismatchCode))
    // pinned to R2, the run the index serves, the same stage returns its context
    val same = stage(reads).run(Question, profileDraft, Vector(Ada.id), R2)
    assertEquals(same.failClosed, None)
    assert(same.items.nonEmpty && same.items.forall(_.candidate.metadata.runId == R2), same)
  }

  test("work order 37: graph and DynamoDB on R1, vectors on R2: NotServed, nothing synthesized") {
    val profilePlan = planJson("RESEARCHER_PROFILE", Vector("Ada Lovelace"))
    val t    = StubMessages(m => if m.stage == "planner" then reply(profilePlan) else reply("{}"))
    val time = FakeTime(1794998205881L)
    val l    = llm(t, time)
    val sink = Sink()
    val wf   = workflow(
      Split(ServedIndex(R2)),
      LlmQueryPlanner(l, prompts, cfg),
      LlmAnswerSynthesizer(l, prompts, cfg, blocks, 20),
      sink,
      time,
      calls = () => l.records
    )
    val out = wf.run(Question, "s-1", "2026-11-20T06:00:00Z")
    out match
      case Left(f @ WorkflowFailure.NotServed(e)) =>
        assertEquals(f.failClosedCode, Some(StorageError.RunMismatchCode))
        assert(e.message.contains(R2), e.message)
      case other => fail(s"expected a RUN_MISMATCH NotServed failure, was $other")
    // the model saw no evidence and no bundle with R2 context was stored
    assertEquals(t.requests.map(_.stage), Vector("planner"))
    assertEquals(sink.bundles, Vector.empty)
    assertEquals(sink.answers.map(_.provenance.runId).distinct, Vector(Run))
    assert(sink.answers.forall(_.claims.isEmpty), sink.answers.toString)
  }
