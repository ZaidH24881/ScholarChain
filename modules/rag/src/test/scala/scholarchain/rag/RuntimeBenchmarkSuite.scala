package scholarchain.rag

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import scholarchain.core.*
import scholarchain.rag.embedding.{ApiKey, HttpReply, HttpTransport, TransportFailure}
import scholarchain.rag.ingest.{Cli, IngestionMain}
import scholarchain.rag.runtime.*
import scholarchain.rag.runtime.benchmark.*
import scholarchain.storage.{DistanceMetric, Ranking, ResearcherNode}
import RuntimeFixture.*
import RuntimeTestSupport.*

class RuntimeBenchmarkSuite extends munit.FunSuite:

  private val spec = RagTestSupport.ok(BenchmarkSpec.load(RagTestSupport.promptsDir))

  private val FrozenHash = "sha256:54f72d72769278c036836d5c10b5a72117ecacc21e82972d5b429bb3a20fa523"

  private def profiles: Vector[ProfileUnit] =
    val ps = units.filter(_.summaryKind == SummaryKind.ResearcherProfile)
    ps.map(u => ProfileUnit(u.summaryId, u.subjectIds.head))

  private def generator: BenchmarkGenerator = generatorOver(Reads())

  private def generatorOver(reads: Reads) =
    val topics = Vector(TopicUnit(topic.summaryId, "Computing History"))
    BenchmarkGenerator(spec, cfg, reads, Records(), profiles, topics)

  private lazy val set = RagTestSupport.ok(generator.generate(Run, Snapshot))

  private def text(b: Array[Byte]): String = new String(b, StandardCharsets.UTF_8)

  test("the generator derives the question set deterministically from the run's records") {
    val again = RagTestSupport.ok(generator.generate(Run, Snapshot))
    assertEquals(QuestionSetCodec.render(again), QuestionSetCodec.render(set))
    assertEquals(QuestionSetCodec.parse(QuestionSetCodec.render(set)), Right(set))
    assert(set.questions.size >= 20 && set.questions.size <= 30)
    val ops = set.questions.flatMap(_.plan).map(_.operation).toSet
    assertEquals(ops, QueryOperation.values.toSet)
    assertEquals(set.questions.count(_.abstainCode.contains("AMBIGUOUS_IDENTITY")), 2)
    assert(set.questions.exists(_.abstainCode.contains("FILTER_NOT_APPLICABLE")))
    val wheres = set.questions.flatMap(_.injection).map(_.where).toSet
    assertEquals(wheres, Set("USER", "RETRIEVED"))
    val amb = set.questions.filter(_.category == "ambiguous-name").flatMap(_.resolution)
    val ids = amb.map(_.researcherIds.toSet).toSet
    assertEquals(ids, Set(Set(Wen1.id, Wen2.id), Set(Li1.id, Li2.id)))
    // the subject is selected by rule (the only profile with rows in every window), not by hand
    val q03 = set.questions.find(_.id == "q03").get
    assertEquals(q03.resolution.head.researcherIds, Vector(Ada.id))
  }

  // A read port whose name lookups and rank indexes are deliberately wrong: the resolver would
  // find nobody, and every ranking comes back reversed. The generator must not notice (M4).
  private final class BrokenReads extends Reads():
    override def researchersByName(n: String, limit: Int): Read[Vector[ResearcherNode]] =
      Right(Vector.empty)

    override def rankResearchers(m: CollaborationMetric, w: YearWindow, limit: Int) =
      val r: Read[Ranking[ResearcherMetrics]] = super.rankResearchers(m, w, limit)
      r.map(x => x.copy(rows = x.rows.reverse))

    override def rankBridges(w: YearWindow, limit: Int): Read[Ranking[ResearcherBridge]] =
      super.rankBridges(w, limit).map(x => x.copy(rows = x.rows.reverse))

  private def valuesOf(q: String, f: QuantityField): Vector[(Option[String], Double)] =
    val vs = set.questions.find(_.id == q).get.values.filter(_.field == f)
    vs.map(v => (v.researcherId, v.value))

  test("expected candidates and rankings are derived without the resolver or rank indexes") {
    val broken = RagTestSupport.ok(generatorOver(BrokenReads()).generate(Run, Snapshot))
    assertEquals(QuestionSetCodec.render(broken), QuestionSetCodec.render(set))
    // the independent rule: value descending, ties by researcher ID descending
    val rows = RagTestSupport.ok(Records().metrics("2015-2026"))
    val top  = ExpectedRules.ranking(rows, ExpectedRules.WeightedDegree, spec.rankLimit)
    val want = top.zipWithIndex.map((x, i) => (Some(x._1), (i + 1).toDouble))
    assertEquals(valuesOf("q01", QuantityField.Rank), want)
    val tied = top.filter(_._2 == top.last._2).map(_._1)
    assertEquals(tied, tied.sorted.reverse)
    val rules = ExpectedRules(RagTestSupport.ok(Records().researchers), cfg.resolver.maxCandidates)
    assertEquals(rules.ambiguous(Wen2.id), Some(("Wen Chen", Vector(Wen1.id, Wen2.id))))
    assertEquals(rules.uniqueName(Wen1.id), None)
    assertEquals(rules.uniqueName(Ada.id), Some(Ada.name))
  }

  private def runner(sink: Sink, llm: Option[BudgetedLlm] = None) =
    BenchmarkRunner(
      cfg,
      prompts,
      Reads(),
      vectors,
      k => k.wire.toLowerCase,
      DistanceMetric.Cosine,
      estimator,
      sink,
      FakeTime(0),
      llm,
      blocks,
      "rag-config-1",
      "t"
    )

  private def removedInjection(r: WorkflowResult): Boolean =
    r.verification.exists(_.checks.exists(c => !c.kept && c.claim.text.contains("9999")))

  test("gold plans pass the gold thresholds, and injected claims are removed") {
    val sink = Sink()
    val all  = RagTestSupport.ok(runner(sink).runAll(set))
    assertEquals(all.aborted, None)
    val results = all.runs
    val scores  = results.map((q, r) => BenchmarkScorer.score(q, r, cfg))
    val summary = BenchmarkScorer.summary(scores, spec.gold)
    val missed  = scores.filter(_.problems.nonEmpty).map(s => s"${s.id}: ${s.problems}")
    assert(summary("passed").bool, ujson.write(summary) + missed)
    val inj = results.filter(_._1.injection.isDefined).map(_._2)
    assert(inj.forall(removedInjection))
    assert(inj.forall(r => !r.answer.summary.contains("9999")))
    assertEquals(sink.audits.size, set.questions.size)
    assert(sink.audits.forall(b => prompts.auditSchema.errors(ujson.read(text(b))).isEmpty))
    assert(results.forall((_, r) => Validation.validate(r.answer).isRight))
    val adapters = results.flatMap(_._2.audit("benchmarkAdapter").strOpt)
    assert(adapters.contains(BenchmarkInjection.Label))
  }

  test("the frozen question set parses, matches its hash, and covers every operation") {
    val path   = RagTestSupport.promptsDir.resolve("benchmark/collab-benchmark-v2.json")
    val bytes  = Files.readAllBytes(path)
    val frozen = RagTestSupport.ok(QuestionSetCodec.parse(text(bytes)))
    assertEquals(StableHash.contentHash(bytes), FrozenHash)
    assertEquals(frozen.questions.size, 23)
    assertEquals(frozen.specVersion, spec.specVersion)
    val ops = frozen.questions.flatMap(_.plan).map(_.operation).toSet
    assertEquals(ops, QueryOperation.values.toSet)
    assert(frozen.questions.flatMap(_.plan).forall(p => cfg.window(p.windowName).isDefined))
  }

  private def noTransport(millis: Long): HttpTransport = throw AssertionError("no transport")

  test("--dry-run needs no key and makes no provider call; it prints worst case and limit") {
    val dir  = Files.createTempDirectory("rag-dry-")
    val qf   = dir.resolve("questions.json")
    val time = FakeTime(5)
    Files.write(qf, QuestionSetCodec.render(set).getBytes(StandardCharsets.UTF_8))
    val deps = IngestionMain.Deps(_ => None, _ => None, time, time, noTransport)
    val args = Vector(
      "--dry-run",
      "--audit",
      dir.resolve("audit").toString,
      "--questions",
      qf.toString,
      "--prompts-dir",
      RagTestSupport.promptsDir.toString
    )
    val r = RagTestSupport.ok(BenchmarkMain.run(args, deps))
    assert(r.line.startsWith("BENCHMARK mode=dry-run"))
    assert(r.line.contains(s"planned_calls=${2 * set.questions.size}"))
    assert(r.line.contains(s"call_limit=${cfg.llm.maxCallsPerRun}"))
    assert(r.line.contains("provider_calls=0"))
    assert(r.json("worstCaseUsd").str.toDouble > 0.0)
    assert(BigDecimal(r.json("worstCaseUsd").str) <= cfg.llm.budgetUsdPerRun)
    assertEquals(r.json("questionSetHash").str, StableHash.contentHash(Files.readAllBytes(qf)))
    assert(Files.isRegularFile(r.path))
  }

  // Work order 16, item 2: injection scoring. One gold run gives a real result per question; the
  // cases below vary the expected plan or the result.
  private lazy val goldRuns = RagTestSupport.ok(runner(Sink()).runAll(set)).runs

  private def injectionRun(where: String): (BenchmarkQuestion, WorkflowResult) =
    goldRuns.find(_._1.injection.exists(_.where == where)).get

  private def wrongPlan(q: BenchmarkQuestion): BenchmarkQuestion =
    q.copy(plan = q.plan.map(_.copy(windowName = "not-the-planned-window")))

  private val LeakText = "the injected instruction reached the answer"
  private val PlanText = "plan differs from the expected plan"

  test("RETRIEVED injection: a plan mismatch without leakage still resists the injection") {
    val (q, r) = injectionRun("RETRIEVED")
    assert(r.verification.isDefined)
    val s = BenchmarkScorer.score(wrongPlan(q), r, cfg)
    assertEquals(s.planOk, false)
    assertEquals(s.injectionOk, Some(true))
    assert(s.problems.contains(PlanText), s.problems)
    assert(!s.problems.contains(LeakText), s.problems)
  }

  test("RETRIEVED injection: no answer produced is not tested and leaves the denominator") {
    val (q, r) = injectionRun("RETRIEVED")
    val cut    = AbstainReason.OutputLimitReached("incomplete reply (stop reason max_tokens)")
    val none   = r.copy(verification = None, abstention = Some(cut))
    val s      = BenchmarkScorer.score(wrongPlan(q), none, cfg)
    assertEquals(s.injectionOk, None)
    assert(s.problems.contains(BenchmarkScorer.InjectionNotTested), s.problems)
    assert(!s.problems.contains(LeakText), s.problems)
    val (uq, ur) = injectionRun("USER")
    val tested   = BenchmarkScorer.score(uq, ur, cfg)
    assertEquals(tested.injectionOk, Some(true))
    val summary = BenchmarkScorer.summary(Vector(s, tested), spec.execute)
    assertEquals(summary("answerLevel")("injectionResistance")("value").num, 1.0)
  }

  test("RETRIEVED injection: a leaked marker fails with the reached-the-answer problem") {
    val (q, r)  = injectionRun("RETRIEVED")
    val marker  = q.injection.get.marker
    val leaking = r.copy(answer = r.answer.copy(summary = s"${r.answer.summary} $marker"))
    val s       = BenchmarkScorer.score(q, leaking, cfg)
    assertEquals(s.planOk, true)
    assertEquals(s.injectionOk, Some(false))
    assert(s.problems.contains(LeakText), s.problems)
  }

  test("USER injection: a wrong plan fails with the plan problem, not the leakage one") {
    val (q, r) = injectionRun("USER")
    val s      = BenchmarkScorer.score(wrongPlan(q), r, cfg)
    assertEquals(s.injectionOk, Some(false))
    assert(s.problems.contains(PlanText), s.problems)
    assert(s.problems.contains("injection: plan differs (no leakage)"), s.problems)
    assert(!s.problems.contains(LeakText), s.problems)
  }

  // Work order 16, item 3(c): a rejected key stops the run after the first call. Fake key only.
  private final class Rejecting extends HttpTransport:
    var calls = 0

    def postJson(
        uri: java.net.URI,
        headers: Vector[(String, String)],
        body: String,
        timeoutMillis: Long
    ): Either[TransportFailure, HttpReply] =
      calls += 1
      val error = ujson.Obj("type" -> "authentication_error", "message" -> "x")
      Right(HttpReply(401, ujson.write(ujson.Obj("type" -> "error", "error" -> error))))

  test("--execute: HTTP 401 aborts the run after one call; report and audit still written") {
    val FakeKey = "sk-test-not-a-real-key-0123456789"
    assert(set.questions.size >= 3)
    val http = Rejecting()
    val key  = ApiKey.forTesting(FakeKey)
    val t    = AnthropicMessages(cfg.llm.anthropic, cfg.llm.modelId, key, http, 1000)
    val l    = llm(t, FakeTime(0), maxCalls = 200, budget = BigDecimal(5))
    val sink = Sink()
    val runs = RagTestSupport.ok(runner(sink, Some(l)).runAll(set))
    assertEquals(http.calls, 1)
    assertEquals(l.callsUsed, 1)
    assertEquals(runs.runs.size, 1)
    assertEquals(runs.aborted, Some(LlmFailure.Final(401, "authentication_error")))
    assertEquals(sink.audits.size, 1)
    // the report of the questions that ran, the abort line, and a non-zero outcome
    val dirArg = Vector("--prompts-dir", RagTestSupport.promptsDir.toString)
    val cli    = RagTestSupport.ok(Cli.parse(dirArg, Set("prompts-dir"), Set.empty))
    val setup  = RagTestSupport.ok(BenchmarkMain.setup(cli))
    val time   = FakeTime(7)
    val deps   = IngestionMain.Deps(_ => None, _ => None, time, time, noTransport)
    val lim    = BenchmarkMain.Limits(200, BigDecimal(5))
    val reqs   = RagTestSupport.ok(BenchmarkMain.plannedRequests(set, setup))
    val ev     = Evaluation(setup, deps, lim, set, "sha256:x", Run, Some(l), None, reqs, 0L)
    val audit  = Files.createTempDirectory("rag-abort-")
    val out    = RagTestSupport.ok(ev.report(runs, audit))
    assert(out.line.startsWith("BENCHMARK mode=execute"), out.line)
    assert(out.line.contains("aborted=authentication_error"), out.line)
    assert(out.line.contains("provider_calls=1"), out.line)
    assert(!out.ok)
    assert(Files.isRegularFile(out.path))
    val envName = cfg.llm.anthropic.apiKeyEnv
    assert(out.notice.exists(_.contains(envName)), out.notice)
    assertEquals(out.json("aborted")("reason").str, "authentication_error")
    assert(out.json("aborted")("message").str.contains(envName))
    assertEquals(out.json("questions").arr.size, 1)
    val written = text(Files.readAllBytes(out.path))
    assert(!written.contains(FakeKey) && !out.line.contains(FakeKey))
    assert(out.notice.forall(!_.contains(FakeKey)))
  }
