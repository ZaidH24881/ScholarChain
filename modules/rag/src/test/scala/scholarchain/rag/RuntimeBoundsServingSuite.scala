package scholarchain.rag

import scholarchain.core.*
import scholarchain.rag.ingest.LocalSettings
import scholarchain.rag.runtime.*
import scholarchain.storage.*
import scholarchain.storage.fake.InMemoryKeyValueStore
import scholarchain.storage.local.LocalStandIn
import RagTestSupport.ok
import RuntimeFixture.*
import RuntimeTestSupport.*

// Phase 11, work order 26: plan limits only lower bounds (ruling 9b, B04b-4), and the workflow
// fails closed on a run that is not served COMPLETE and agreed (rulings 3 and 4, WO 25 errors).
class RuntimeBoundsServingSuite extends munit.FunSuite:
  import QueryOperation.*

  private val r = cfg.retrieval

  private def planner(plan: String) =
    LlmQueryPlanner(llm(StubMessages(_ => reply(plan)), FakeTime(0)), prompts, cfg)

  private def drafted(plan: String): PlanDraft =
    planner(plan).plan("q").outcome.fold(a => fail(s"abstained: $a"), identity)

  // ---------------------------------------------------------------- B04b-4: planner

  test("B04b-4: a named community or bridge limit is bound by neighbour-limit, never raised") {
    val ada = Vector("Ada Lovelace")
    assert(r.neighbourLimit < r.rankLimit && r.neighbourLimit < r.coauthorLimit)
    val community = drafted(planJson("COMMUNITY_ANALYSIS", ada, limit = Some(10)))
    assertEquals(community.limit, Some(r.neighbourLimit))
    val bridge = drafted(planJson("BRIDGE_ANALYSIS", ada, limit = Some(10)))
    assertEquals(bridge.limit, Some(r.neighbourLimit))
    // a lower limit is kept: the model may lower a bound
    assertEquals(drafted(planJson("COMMUNITY_ANALYSIS", ada, limit = Some(2))).limit, Some(2))
    // with no name, bridge analysis ranks: its bound is rank-limit
    val ranked = drafted(planJson("BRIDGE_ANALYSIS", limit = Some(50)))
    assertEquals(ranked.limit, Some(r.rankLimit))
    assertEquals(PlanRules.limitBound(CommunityAnalysis, 1, r), r.neighbourLimit)
    assertEquals(PlanRules.limitBound(Neighbors, 1, r), r.coauthorLimit)
    assertEquals(PlanRules.limitBound(ShortestPath, 2, r), r.pathLimit)
  }

  // ---------------------------------------------------------------- B04b-4: stages

  // Records the limit and depth every bounded read receives.
  private final class Recording extends Reads():
    var limits: Vector[(String, Int)] = Vector.empty

    override def neighbourCommunities(
        id: String,
        w: YearWindow,
        limit: Int
    ): Read[(CrossCommunityView, Vector[NeighbourCommunity])] =
      limits :+= ("neighbours" -> limit)
      super.neighbourCommunities(id, w, limit)

    override def directCoauthors(
        id: String,
        w: YearWindow,
        limit: Int
    ): Read[Vector[EvidencedLink]] =
      limits :+= ("coauthors" -> limit)
      super.directCoauthors(id, w, limit)

    override def shortestPaths(
        a: String,
        b: String,
        w: YearWindow,
        depth: Int,
        limit: Int
    ): Read[Vector[EvidencedPath]] =
      limits :+= ("depth" -> depth)
      limits :+= ("paths" -> limit)
      super.shortestPaths(a, b, w, depth, limit)

    override def rankBridges(w: YearWindow, limit: Int): Read[Ranking[ResearcherBridge]] =
      limits :+= ("rank" -> limit)
      super.rankBridges(w, limit)

  private def candidate(p: P): Candidate =
    ResearcherResolver(Reads(), cfg.resolver).resolve(p.name, Recent) match
      case Right(Resolution.Resolved(_, c, _)) => c
      case other                               => fail(s"not resolved: $other")

  private def draft(op: QueryOperation, limit: Option[Int], depth: Option[Int] = None) =
    val none = Vector.empty[String]
    val w    = cfg.windows.find(_.window == Recent).get
    PlanDraft(op, none, w, None, none, none, none, None, limit, depth)

  private def limitsOf(d: PlanDraft, who: Vector[Candidate]): Vector[(String, Int)] =
    val reads = Recording()
    val out   = GraphStages(reads, cfg, FactBuilder(Snapshot, Run, cfg.workflowVersion)).run(d, who)
    assert(out.isRight, out)
    reads.limits

  test("B04b-4: the stages never pass a draft limit above its configured bound") {
    val ada   = candidate(Ada)
    val grace = candidate(Grace)
    // a draft not built by the planner (gold plans, tests) is bound the same way
    assertEquals(
      limitsOf(draft(CommunityAnalysis, Some(50)), Vector(ada)),
      Vector("neighbours" -> r.neighbourLimit)
    )
    assertEquals(
      limitsOf(draft(BridgeAnalysis, Some(50)), Vector(ada)),
      Vector("neighbours" -> r.neighbourLimit)
    )
    assertEquals(
      limitsOf(draft(Neighbors, Some(500)), Vector(ada)),
      Vector("coauthors" -> r.coauthorLimit)
    )
    assertEquals(
      limitsOf(draft(ShortestPath, Some(99), Some(99)), Vector(ada, grace)),
      Vector("depth" -> r.pathDepth, "paths" -> r.pathLimit)
    )
    assertEquals(
      limitsOf(draft(BridgeAnalysis, Some(99)), Vector.empty),
      Vector("rank" -> r.rankLimit)
    )
    // lowering stays possible, and the configured value applies when the plan names none
    assertEquals(
      limitsOf(draft(CommunityAnalysis, Some(2)), Vector(ada)),
      Vector("neighbours" -> 2)
    )
    assertEquals(
      limitsOf(draft(CommunityAnalysis, None), Vector(ada)),
      Vector("neighbours" -> r.neighbourLimit)
    )
  }

  // ---------------------------------------------------------------- B04b-4: configuration

  private def withRetrieval(f: RetrievalSettings => RetrievalSettings) =
    cfg.copy(retrieval = f(cfg.retrieval))

  test("B04b-4: no valid configuration asks storage for more than max-lookups-per-call reads") {
    val m = cfg.local.reads.maxLookupsPerCall
    // coauthor reads make one evidence read per link
    val coauthors = withRetrieval(_.copy(coauthorLimit = m + 1))
    assert(RuntimeConfig.errors(coauthors).exists(_.contains("coauthor-limit")))
    val context = cfg.copy(resolver = cfg.resolver.copy(coauthorContext = m + 1))
    assert(RuntimeConfig.errors(context).exists(_.contains("coauthor-context")))
    // neighbour communities make 2n + 1 reads and are also bound by the graph limit
    val small = cfg.copy(local =
      cfg.local.copy(neptune = cfg.local.neptune.copy(graphLimit = r.neighbourLimit - 1))
    )
    assert(RuntimeConfig.errors(small).exists(_.contains("neighbour-limit")))
    // exhaustively over the two limits: every configuration that validates fits the lookups
    for
      n <- 1 to m
      c <- 1 to m + 5
    do
      val x = withRetrieval(_.copy(neighbourLimit = n, coauthorLimit = c))
      if RuntimeConfig.errors(x).isEmpty then
        assert(2 * n + 1 <= m && 3 * n <= m, s"neighbour-limit $n")
        assert(c <= m && c <= cfg.local.neptune.graphLimit, s"coauthor-limit $c")
    assertEquals(RuntimeConfig.errors(cfg), Vector.empty)
  }

  // ---------------------------------------------------------------- fail closed: the workflow

  private val Other = "run-" + "b" * 32

  private val profilePlan = planJson("RESEARCHER_PROFILE", Vector("Ada Lovelace"))

  private def notComplete(t: String) =
    StorageError.RunNotComplete(t, Some(Run), Some(Other), Some("LOADING"))

  private def workflowOver(reads: RuntimeReads): (CollaborationWorkflow, StubMessages) =
    val t    = StubMessages(q => if q.stage == "planner" then reply(profilePlan) else reply("{}"))
    val time = FakeTime(1794998205881L)
    val l    = llm(t, time)
    val wf   = workflow(
      reads,
      LlmQueryPlanner(l, prompts, cfg),
      LlmAnswerSynthesizer(l, prompts, cfg, blocks, 20),
      Sink(),
      time,
      calls = () => l.records
    )
    (wf, t)

  private val Question = "What is the profile of Ada Lovelace?"
  private val At       = "2026-11-20T06:00:00Z"

  // Runs a profile question over `reads`; returns the outcome and the stages the LLM was called for.
  private def ask(reads: RuntimeReads): (Either[WorkflowFailure, WorkflowResult], Vector[String]) =
    val (wf, t) = workflowOver(reads)
    (wf.run(Question, "s-1", At), t.requests.map(_.stage))

  private def notServed(out: Either[WorkflowFailure, WorkflowResult], code: String) =
    out match
      case Left(f @ WorkflowFailure.NotServed(_)) => assertEquals(f.failClosedCode, Some(code))
      case other                                  => fail(s"expected a $code failure, was $other")

  test("a run that is not COMPLETE fails closed before any model call (RUN_NOT_COMPLETE)") {
    val reads = new Reads():
      override def servingRun: Read[String] = Left(notComplete("dynamodb"))
    val (out, stages) = ask(reads)
    notServed(out, StorageError.RunNotCompleteCode)
    assertEquals(stages, Vector.empty)
    // the text form starts with the code (the Phase 10 `answer` signature)
    val text = workflowOver(reads)._1.answer(Question, "s-2", At)
    assert(text.left.exists(_.startsWith("RUN_NOT_COMPLETE: ")), text)
    // a store error that is not a serving state stays an ordinary failure, with no code
    val down = new Reads():
      override def servingRun: Read[String] = Left(StorageError.Timeout(Service.DynamoDb, "slow"))
    ask(down)._1 match
      case Left(f @ WorkflowFailure.Failed(_)) => assertEquals(f.failClosedCode, None)
      case other                               => fail(s"expected an ordinary failure, was $other")
  }

  test("a stage read that hits RunMismatch fails the question closed; nothing is synthesized") {
    val reads = new Reads():
      override def metrics(id: String, w: YearWindow): Read[Option[ResearcherMetrics]] =
        Left(StorageError.RunMismatch("neptune serves run a, dynamodb serves run b"))
    val (out, stages) = ask(reads)
    notServed(out, StorageError.RunMismatchCode)
    assertEquals(stages, Vector("planner"))
    // an ordinary read error is still a typed RETRIEVAL_FAILED abstention, not a 503
    val flaky = new Reads():
      override def metrics(id: String, w: YearWindow): Read[Option[ResearcherMetrics]] =
        Left(StorageError.Invalid("bad row"))
    assertEquals(ask(flaky)._1.map(_.abstention.map(_.code)), Right(Some("RETRIEVAL_FAILED")))
  }

  // Serves the question's run at the first check, then another run (a pointer moved).
  private final class Moving extends Reads():
    var checks: Int = 0

    override def servingRun: Read[String] = synchronized {
      checks += 1
      Right(if checks == 1 then Run else Other)
    }

  test("a pointer that moves while the question runs fails it closed (RUN_MISMATCH)") {
    val reads         = Moving()
    val (out, stages) = ask(reads)
    notServed(out, StorageError.RunMismatchCode)
    out.left.foreach(f => assert(f.message.contains(Other), f.message))
    assertEquals(stages, Vector("planner"))
    assertEquals(reads.checks, 2)
  }

  test("a vector index that is not COMPLETE fails the question closed, not as missing context") {
    val reads = new Reads():
      override def searchVectors(
          kind: SummaryKind,
          v: Vector[Float],
          topK: Int,
          f: Option[VectorFilter]
      ): Read[Vector[VectorHit]] = Left(notComplete("s3-vectors/researcher-profile-v1"))
    val (out, stages) = ask(reads)
    notServed(out, StorageError.RunNotCompleteCode)
    assertEquals(stages, Vector("planner"))
  }

  // ---------------------------------------------------------------- fail closed: the agreed run

  test(
    "ServingRun.agreed: both stores COMPLETE on one run, else NoActiveRun, RunNotComplete, RunMismatch"
  ) {
    val rag     = RagTestSupport.ragConfig
    val time    = FakeTime(0)
    val names   = TableNames(rag.store.tablePrefix)
    val kv      = InMemoryKeyValueStore(ok(LocalStandIn.runtimeSchemas(names).left.map(_.message)))
    val retrier = ok(LocalSettings.retrier(rag.store, time, time).left.map(_.mkString))
    val p       = ActiveRunPointers(kv, names, retrier, time)
    val table   = ok(names.physical("artifact-registry"))
    def put(i: Item): Unit = kv.put(table, i, None).fold(e => fail(e.message), _ => ())
    def pointer(t: RunTarget, run: String): Unit =
      val a = ActiveRun(
        t,
        run,
        s"lm:${t.id}",
        "sha256:" + "0" * 64,
        1L,
        PointerMove.Advance,
        "2026-11-20T00:00:00Z",
        None,
        None
      )
      put(p.toItem(a, p.Active))
    def state(t: RunTarget, run: String, s: LoadRunStatus): Unit =
      put(
        p.states.toItem(
          LoadState(t, run, s"lm:${t.id}", s, 0L, 0L, 1L, "2026-11-20T00:00:00Z", None)
        )
      )

    assert(ServingRun.agreed(p).left.exists(_.isInstanceOf[StorageError.NoActiveRun]))
    pointer(RunTarget.Neptune, Run)
    state(RunTarget.Neptune, Run, LoadRunStatus.Complete)
    pointer(RunTarget.DynamoDb, Run)
    state(RunTarget.DynamoDb, Other, LoadRunStatus.Loading)
    val loading = ServingRun.agreed(p)
    assert(loading.left.exists(_.failClosedCode.contains(StorageError.RunNotCompleteCode)), loading)
    state(RunTarget.DynamoDb, Run, LoadRunStatus.Complete)
    assertEquals(ServingRun.agreed(p), Right(Run))
    pointer(RunTarget.DynamoDb, Other)
    state(RunTarget.DynamoDb, Other, LoadRunStatus.Complete)
    val split = ServingRun.agreed(p)
    assert(split.left.exists(_.failClosedCode.contains(StorageError.RunMismatchCode)), split)
  }
