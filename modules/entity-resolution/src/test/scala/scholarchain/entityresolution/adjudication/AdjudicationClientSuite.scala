package scholarchain.entityresolution.adjudication

import java.io.{ByteArrayOutputStream, PrintStream}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}
import scholarchain.core.*
import scholarchain.core.config.{AdjudicationProvider, EntityResolutionConfig}
import scholarchain.entityresolution.policy.*
import scholarchain.entityresolution.policy.PolicyFixtures.*

/**
 * Provider clients, the call limit, and the cost budget.
 *
 * Every transport here is an in-memory fake: no test opens a network connection.
 *
 * No test builds an SDK client or reads the real environment; key lookups use injected maps.
 */
class AdjudicationClientSuite extends munit.FunSuite:

  private val Model    = "test-model-id-v1"
  private val Region   = "test-region-1"
  private val Sentinel = "SENTINEL-not-a-key-7f3a9c"
  private val Env      = Map(TestKeyEnv -> Sentinel)

  private type Reply = ModelCall => Either[TransportFailure, ModelReply]

  private def anthropicCfg(maxCalls: Int, maxRunUsd: BigDecimal = BigDecimal(5)) =
    val provider = AdjudicationProvider.Anthropic(TestKeyEnv)
    adjudicationCfg(provider, Model, maxCalls, Some(budget(maxRunUsd)))

  private def decided(c: MatchCandidate, score: Double): PolicyDecision =
    MatchPolicy
      .decideScored(c, Map.empty, Score(score, 0.0, Vector.empty), Cfg, Ctx)
      .fold(e => fail(e), identity)

  private def bandDecision(i: Int): PolicyDecision =
    decided(
      candidate(MatchEntityType.AuthorMention, mentionId(10 + i), mentionId(100 + i), sameFullName),
      0.80
    )

  private def side(id: String, rid: String): EvidenceSide =
    EvidenceSide(
      id,
      "DBLP",
      rid,
      "Yi Wang",
      "A title",
      Some(2020),
      None,
      Vector("Ada"),
      Vector.empty,
      Vector.empty
    )

  private def requestFor(d: PolicyDecision): Option[AdjudicationRequest] =
    Some(
      AdjudicationRequest(
        d.candidate.candidateId,
        d.entityType,
        side(d.candidate.leftId, "conf/x/L"),
        side(d.candidate.rightId, "conf/x/R"),
        Map("name.surname_exact" -> 1.0),
        d.score.value,
        Cfg.policyVersion
      )
    )

  private def promptOf(d: PolicyDecision): RenderedPrompt =
    AdjudicationPrompt.render(requestFor(d).get).fold(e => fail(e), identity)

  /** The value after each `marker` in the rendered user text, up to the next quote. */
  private def after(text: String, marker: String): Vector[String] =
    val starts = marker.r.findAllMatchIn(text).map(_.end).toVector
    starts.map(i => text.substring(i).takeWhile(_ != '"'))

  /** A valid accept reply for the candidate in the call, citing the two record IDs. */
  private def accept(c: ModelCall, usage: TokenUsage): Either[TransportFailure, ModelReply] =
    val raw = ujson.write(
      ujson.Obj(
        "schemaVersion" -> AdjudicationSchema.Version,
        "candidateId"   -> after(c.user, "\"candidateId\":\"").head,
        "outcome"       -> "accept",
        "citedIds"      -> ujson.Arr.from(after(c.user, "\"id\":\"").distinct.map(ujson.Str(_)))
      )
    )
    Right(ModelReply(Vector(raw), Some("end_turn"), Some(usage)))

  private def defaultReply: Reply = c => accept(c, TokenUsage(1000, 50))

  /** Fake factory: records what it was asked to build and counts transport sends. */
  final class FakeFactory(reply: Reply = defaultReply) extends TransportFactory:
    var anthropicKeys: Vector[String] = Vector.empty
    var regions: Vector[String]       = Vector.empty
    var sends: Int                    = 0

    private val transport = new ModelTransport:
      def send(c: ModelCall): Either[TransportFailure, ModelReply] =
        sends += 1
        reply(c)

    def anthropic(apiKey: String): ModelTransport =
      anthropicKeys :+= apiKey
      transport

    def bedrock(region: String): ModelTransport =
      regions :+= region
      transport

  private def select(
      cfg: EntityResolutionConfig,
      f: FakeFactory,
      env: Map[String, String] = Env
  ): Option[Adjudicator] =
    AdjudicatorSelection.select(cfg, env.get, f).fold(e => fail(e), identity)

  private def run(
      ds: Vector[PolicyDecision],
      cfg: EntityResolutionConfig,
      f: FakeFactory,
      cache: AdjudicationCache = AdjudicationCache.Empty
  ): AdjudicationRun =
    Adjudication.run(ds, requestFor, select(cfg, f), cache, cfg).fold(e => fail(e), identity)

  private def withReason(r: AdjudicationRun, code: String): Vector[PolicyDecision] =
    r.decisions.filter(_.decision.reasonCodes.contains(code))

  private def eligibleOf(ds: Vector[PolicyDecision]): AdjudicationRunner.Eligible =
    val requests = ds.map(d => d.candidate.candidateId -> requestFor(d).get).toMap
    AdjudicationRunner.Eligible(ds, requests)

  test("call limit: N eligible pairs with limit K < N give K calls and N-K limit abstentions") {
    val f = FakeFactory()
    val r = run(Vector(1, 2, 3, 4, 5).map(bandDecision), anthropicCfg(maxCalls = 2), f)
    assertEquals(f.sends, 2)
    assertEquals(r.callsMade, 2)
    assertEquals(r.callLimitReached, 3)
    assertEquals(r.decisions.count(_.outcome == MatchOutcome.Accepted), 2)
    val limited = withReason(r, Adjudication.Reasons.CallLimitReached)
    assertEquals(limited.map(_.outcome), Vector.fill(3)(MatchOutcome.Unresolved))
  }

  test("the call limit is enforced in the client wrapper itself, not only by the run") {
    val d        = bandDecision(1)
    val f        = FakeFactory()
    val adj      = select(anthropicCfg(maxCalls = 2), f).get
    val outcomes = Vector.fill(4)(adj.call(requestFor(d).get, promptOf(d)))
    assertEquals(f.sends, 2)
    assertEquals(outcomes.drop(2), Vector.fill(2)(CallOutcome.CallLimitReached))
  }

  test("a call refused by a nested limit releases the outer slot") {
    val d     = bandDecision(1)
    val inner = Vector.newBuilder[Int]
    val stub  = StubAdjudicator(Model, r => { inner += 1; "x" })
    val outer = LimitedAdjudicator(LimitedAdjudicator(stub, 1, None), 3, None)
    Vector.fill(3)(outer.call(requestFor(d).get, promptOf(d)))
    assertEquals(inner.result().size, 1)
    assertEquals(outer.spend.calls, 1)
  }

  test("a cache hit makes no call and does not count toward the limit") {
    val f1    = FakeFactory()
    val first = run(Vector(bandDecision(1)), anthropicCfg(maxCalls = 1), f1)
    assertEquals(f1.sends, 1)
    val f2     = FakeFactory()
    val both   = Vector(bandDecision(1), bandDecision(2))
    val second = run(both, anthropicCfg(maxCalls = 1), f2, first.cache)
    assertEquals(f2.sends, 1)
    assertEquals(second.cacheHits, 1)
    assertEquals(second.callsMade, 1)
    assertEquals(second.callLimitReached, 0)
    assertEquals(second.decisions.count(_.outcome == MatchOutcome.Accepted), 2)
  }

  test("a decision served from the cache carries LLM_CACHE_HIT; a fresh call does not") {
    val hit    = Adjudication.Reasons.CacheHit
    val first  = run(Vector(bandDecision(1)), anthropicCfg(maxCalls = 1), FakeFactory())
    val both   = Vector(bandDecision(1), bandDecision(2))
    val second = run(both, anthropicCfg(maxCalls = 1), FakeFactory(), first.cache)
    assert(!first.decisions.head.decision.reasonCodes.contains(hit))
    val byId   = second.decisions.map(d => d.candidate.candidateId -> d).toMap
    val cached = byId(bandDecision(1).candidate.candidateId)
    val fresh  = byId(bandDecision(2).candidate.candidateId)
    assert(cached.decision.reasonCodes.contains(hit), cached.decision.reasonCodes.toString)
    assert(!fresh.decision.reasonCodes.contains(hit), fresh.decision.reasonCodes.toString)
    assertEquals(Vector(cached, fresh).map(_.path), Vector.fill(2)(MatchPath.LlmAdjudicated))
    assert(Json.encode(cached.decision).contains(hit))
    assertEquals(second.summary.toJson("cacheHits").num, 1.0)
  }

  test("cost model: input tokens from UTF-8 bytes, and the run estimate, exactly") {
    // 2 + 4 bytes ("cd" and a two-byte e-acute); ceil(6 / 2) = 3, plus 32 overhead.
    assertEquals(CostModel.inputTokens(RenderedPrompt("ab", "cdé")), 35L)
    assertEquals(CostModel.inputTokens(RenderedPrompt("a", "")), 33L)
    // calls = min(3, 2) = 2; per call = (1000 * 3 + 256 * 15) / 1e6 = 0.00684; total 0.01368.
    val est = CostModel.estimate(Vector(800L, 1000L, 900L), 2, budget())
    assertEquals(est, Right((2, 1000L, BigDecimal("0.00684"), BigDecimal("0.01368"))))
    assertEquals(CostModel.estimate(Vector.empty, 5, budget()).map(_._4), Right(BigDecimal(0)))
  }

  test("the run estimate counts uncached eligible pairs up to the limit, at the largest prompt") {
    val ds       = Vector(1, 2, 3).map(bandDecision)
    val accepted = decided(researcher(sameFullName), 0.93)
    val hash     = requestFor(ds(0)).get.inputHash
    val key      = AdjudicationCacheKey(hash, AdjudicationPrompt.Version, Model, Cfg.policyVersion)
    val cache    = AdjudicationCache.Empty.put(key, "{}")
    val est      = Adjudication
      .estimate(ds :+ accepted, requestFor, Model, cache, anthropicCfg(maxCalls = 2))
      .fold(e => fail(e), identity)
    val tokens  = ds.drop(1).map(d => CostModel.inputTokens(promptOf(d)))
    val perCall = (BigDecimal(tokens.max) * 3 + BigDecimal(256) * 15) / BigDecimal(1000000)
    assertEquals((est.eligible, est.cacheHits, est.uncached), (3, 1, 2))
    assertEquals((est.plannedCalls, est.maxInputTokensPerCall), (2, tokens.max))
    assertEquals(est.perCallUsd, perCall)
    assertEquals(est.estimateUsd, perCall * 2)
  }

  test("the run refuses to start when the estimate exceeds cost.max-run-usd, with no call") {
    val f   = FakeFactory()
    val cfg = anthropicCfg(maxCalls = 3, maxRunUsd = BigDecimal("0.0001"))
    val ds  = Vector(1, 2).map(bandDecision)
    val out = Adjudication.run(ds, requestFor, select(cfg, f), AdjudicationCache.Empty, cfg)
    assert(out.left.exists(_.contains("refusing to start")), out.toString)
    assertEquals((f.sends, f.anthropicKeys.size), (0, 0))
  }

  test("the run stops calling mid-run once actual spend reaches the cap") {
    // The estimate is within budget, but the provider reports far more input than estimated:
    // 2,000,000 input and 10 output tokens cost 6.00015 USD, above the 5 USD cap.
    val f = FakeFactory(c => accept(c, TokenUsage(2000000, 10)))
    val r = run(Vector(1, 2, 3).map(bandDecision), anthropicCfg(maxCalls = 10), f)
    assert(r.summary.estimate.exists(_.withinBudget))
    assertEquals(f.sends, 1)
    assertEquals(r.costBudgetReached, 2)
    assertEquals(withReason(r, Adjudication.Reasons.CostBudgetReached).size, 2)
    assertEquals(r.summary.actualUsd, Some(BigDecimal("6.00015")))
    assertEquals((r.summary.inputTokens, r.summary.outputTokens), (2000000L, 10L))
  }

  test("a billable outcome without usage is charged its worst case") {
    val timeout = TransportFailure("transport error: SocketTimeoutException", billable = true)
    val f       = FakeFactory(_ => Left(timeout))
    val r       = run(Vector(bandDecision(1)), anthropicCfg(maxCalls = 1), f)
    assertEquals(r.summary.worstCaseChargedCalls, 1)
    assertEquals(r.summary.actualUsd, r.summary.estimate.map(_.perCallUsd))
  }

  private def truncated(c: ModelCall): Either[TransportFailure, ModelReply] =
    val full = accept(c, TokenUsage(1, 1))
    full.map(r => r.copy(texts = r.texts.map(_.take(30)), stopReason = Some("max_tokens")))

  private def refusal(c: ModelCall): Either[TransportFailure, ModelReply] =
    accept(c, TokenUsage(1, 1)).map(_.copy(stopReason = Some("refusal")))

  private def invalidJson: Reply =
    _ => Right(ModelReply(Vector("{not json"), Some("end_turn"), None))

  private def timeoutThrown: Reply = _ => throw new java.net.SocketTimeoutException("timed out")

  private def errorStatus: Reply =
    _ => Left(TransportFailure("provider error status 529", billable = false))

  /** A complete, schema-valid accept whose text the reply reports with no stop reason. */
  private def noStopReason(c: ModelCall): Either[TransportFailure, ModelReply] =
    accept(c, TokenUsage(1, 1)).map(_.copy(stopReason = None))

  /** A complete, schema-valid accept that stopped at `max_tokens`. */
  private def validButMaxTokens(c: ModelCall): Either[TransportFailure, ModelReply] =
    accept(c, TokenUsage(1, 1)).map(_.copy(stopReason = Some("max_tokens")))

  test("invalid, truncated, refused, and failed replies abstain, never decide, never cache") {
    import Adjudication.Reasons
    val cases = Vector(
      ("invalid json", invalidJson, Reasons.InvalidResponse),
      ("schema failure", inventedCitation, Reasons.InvalidResponse),
      ("truncated", truncated, Reasons.IncompleteReply),
      ("max_tokens, valid text", validButMaxTokens, Reasons.IncompleteReply),
      ("no stop reason", noStopReason, Reasons.IncompleteReply),
      ("refusal", refusal, Reasons.Refused),
      ("timeout", timeoutThrown, Reasons.CallFailed),
      ("error status", errorStatus, Reasons.CallFailed)
    )
    cases.foreach { (name, reply, reason) =>
      val r = run(Vector(bandDecision(1)), anthropicCfg(maxCalls = 1), FakeFactory(reply))
      val d = r.decisions.head
      assertEquals(d.outcome, MatchOutcome.Unresolved, name)
      assert(d.decision.reasonCodes.contains(reason), s"$name: ${d.decision.reasonCodes}")
      assertEquals(r.cache.size, 0, name)
    }
    val ok = run(Vector(bandDecision(1)), anthropicCfg(maxCalls = 1), FakeFactory())
    assertEquals(ok.cache.size, 1)
  }

  test("a truncated reply is counted, charged, and asked again on the next run") {
    val f1    = FakeFactory(truncated)
    val first = run(Vector(bandDecision(1)), anthropicCfg(maxCalls = 1), f1)
    assertEquals((first.incompleteReplies, first.callFailures), (1, 0))
    assertEquals(first.summary.toJson("incompleteReplies").num, 1.0)
    assertEquals(first.summary.actualUsd, Some(BigDecimal("0.000018")))
    val f2     = FakeFactory()
    val second = run(Vector(bandDecision(1)), anthropicCfg(maxCalls = 1), f2, first.cache)
    assertEquals((f2.sends, second.cacheHits), (1, 0))
    assertEquals(second.decisions.head.outcome, MatchOutcome.Accepted)
  }

  test("an invalid reply is not cached, so the next run calls again") {
    val one    = Vector(bandDecision(1))
    val first  = run(one, anthropicCfg(maxCalls = 1), FakeFactory(invalidJson))
    val f2     = FakeFactory()
    val second = run(one, anthropicCfg(maxCalls = 1), f2, first.cache)
    assertEquals((f2.sends, second.cacheHits, second.callsMade), (1, 0, 1))
  }

  test("ModelAdjudicator: only end_turn is a complete reply") {
    val r = ModelReply(Vector("x"), Some("end_turn"), None)
    assertEquals(ModelAdjudicator.outcome(r), CallOutcome.Replied("x", None))
    val stops = Vector(Some("max_tokens"), Some("stop_sequence"), Some("pause_turn"), None)
    stops.foreach { s =>
      val o = ModelAdjudicator.outcome(r.copy(stopReason = s))
      assertEquals(o, CallOutcome.Incomplete(s.getOrElse("none"), None), s.toString)
    }
    val refusedOut = ModelAdjudicator.outcome(r.copy(stopReason = Some("refusal")))
    assertEquals(refusedOut, CallOutcome.Refused(None))
  }

  private def inventedCitation(c: ModelCall): Either[TransportFailure, ModelReply] =
    accept(c, TokenUsage(1, 1)).map { r =>
      val o = ujson.read(r.texts.mkString)
      o("citedIds") = ujson.Arr("orcid:0000-0002-1825-0097")
      r.copy(texts = Vector(ujson.write(o)))
    }

  test("a cited ID outside the allowed IDs abstains") {
    val f = FakeFactory(inventedCitation)
    val r = run(Vector(bandDecision(1)), anthropicCfg(maxCalls = 1), f)
    val d = r.decisions.head
    assertEquals(f.sends, 1)
    assertEquals(d.outcome, MatchOutcome.Unresolved)
    assert(d.decision.reasonCodes.contains(Adjudication.Reasons.InvalidResponse))
    assertEquals(d.decision.sourceId, bandDecision(1).candidate.leftId)
  }

  test("provider selection follows the configuration") {
    val none = FakeFactory()
    assertEquals(select(Cfg, none), None)
    assertEquals(select(anthropicCfg(maxCalls = 0), none), None)

    val d    = bandDecision(1)
    val a    = FakeFactory()
    val adjA = select(anthropicCfg(maxCalls = 1), a).get
    assertEquals(adjA.modelId, Model)
    assertEquals((a.anthropicKeys.size, a.regions.size), (0, 0))
    adjA.call(requestFor(d).get, promptOf(d))
    assertEquals((a.anthropicKeys, a.regions), (Vector(Sentinel), Vector.empty))

    val b    = FakeFactory()
    val adjB = select(adjudicationCfg(AdjudicationProvider.Bedrock(Region), Model, 1), b).get
    assertEquals(b.regions, Vector.empty)
    adjB.call(requestFor(d).get, promptOf(d))
    assertEquals((b.regions, b.anthropicKeys), (Vector(Region), Vector.empty))
  }

  test("a provider adjudicator needs the model ID and the cost keys") {
    val noModel  = anthropicCfg(maxCalls = 1).copy(adjudicationModelId = None)
    val provider = AdjudicationProvider.Anthropic(TestKeyEnv)
    val noBudget = adjudicationCfg(provider, Model, 1, None)
    assert(AdjudicatorSelection.select(noModel, Env.get, FakeFactory()).isLeft)
    assert(AdjudicatorSelection.select(noBudget, Env.get, FakeFactory()).isLeft)
  }

  test("a missing key variable fails the call without building a client; only the name is given") {
    val f   = FakeFactory()
    val adj = select(anthropicCfg(maxCalls = 2), f, env = Map.empty).get
    val d   = bandDecision(1)
    val out = adj.call(requestFor(d).get, promptOf(d))
    val msg = s"environment variable $TestKeyEnv is not set"
    assertEquals(out, CallOutcome.Failed(msg, None, false))
    assertEquals((f.anthropicKeys.size, f.sends), (0, 0))
  }

  private def leakyReply: Reply =
    _ => throw new IllegalStateException(s"bad credential value $Sentinel")

  test("secret hygiene: the key value never reaches logs, errors, toString, summary, or cache") {
    val leaky = FakeFactory(leakyReply)
    val good  = FakeFactory()
    val cfg   = anthropicCfg(maxCalls = 2)
    val buf   = ByteArrayOutputStream()
    val ps    = PrintStream(buf, true, StandardCharsets.UTF_8)
    val adj   = select(cfg, leaky).get
    val d     = bandDecision(9)

    val (direct, r1, r2) = Console.withOut(ps) {
      Console.withErr(ps) {
        val call = adj.call(requestFor(d).get, promptOf(d))
        val bad  = run(Vector(1, 2).map(bandDecision), cfg, leaky)
        val ok   = run(Vector(3, 4).map(bandDecision), cfg, good)
        (call, bad, ok)
      }
    }
    // The value did reach the factory, and only the factory.
    assertEquals(good.anthropicKeys, Vector(Sentinel))
    assert(direct.isInstanceOf[CallOutcome.Failed], direct.toString)
    val surfaces = Vector(
      buf.toString(StandardCharsets.UTF_8),
      direct.toString,
      adj.toString,
      cfg.toString,
      r1.toString,
      r2.toString,
      ujson.write(r1.summary.toJson),
      ujson.write(r2.summary.toJson),
      r1.cache.toJson,
      r2.cache.toJson,
      r1.decisions.map(x => Json.encode(x.decision)).mkString,
      r2.decisions.map(x => Json.encode(x.decision)).mkString
    )
    surfaces.foreach(s => assert(!s.contains(Sentinel), s.take(200)))
    assertEquals(r1.callFailures, 2)
    assertEquals(r2.decisions.count(_.outcome == MatchOutcome.Accepted), 2)
  }

  test("dry run reports the estimate and the eligible count without any call or key lookup") {
    val ds      = Vector(1, 2, 3).map(bandDecision)
    val f       = FakeFactory()
    val cfg     = anthropicCfg(maxCalls = 2)
    val lookups = Vector.newBuilder[String]
    // Selecting a provider adjudicator alone reads nothing.
    AdjudicatorSelection.select(cfg, k => { lookups += k; Env.get(k) }, f)
    val line = AdjudicationRunner
      .dryRun(eligibleOf(ds), AdjudicationCache.Empty, cfg)
      .fold(e => fail(e), identity)
    assert(line.startsWith("ADJUDICATION_DRY_RUN provider=anthropic"), line)
    assert(line.contains("eligible=3 ") && line.contains("planned_calls=2 "), line)
    assert(line.contains("within_budget=true"), line)
    assert(line.contains("scope=run in_scope_eligible=3 "), line)
    assertEquals((lookups.result().size, f.sends, f.anthropicKeys.size), (0, 0, 0))
    assert(!line.contains(Sentinel))
  }

  test("a run restricted to a candidate-ID set sees only those pairs, and reports its scope") {
    val ds   = Vector(1, 2, 3, 4).map(bandDecision)
    val keep = Set(ds(1), ds(3)).map(_.candidate.candidateId)
    val in   = eligibleOf(ds).restrictTo("queue:q", keep)
    assertEquals(in.decisions.map(_.candidate.candidateId).toSet, keep)
    assertEquals(in.requests.keySet, keep)
    assertEquals(in.scopeLine, "scope=queue:q in_scope_eligible=2 run_eligible=4")
    val line = AdjudicationRunner
      .dryRun(in, AdjudicationCache.Empty, anthropicCfg(maxCalls = 10))
      .fold(e => fail(e), identity)
    assert(line.contains("scope=queue:q in_scope_eligible=2 run_eligible=4 "), line)
    assert(line.contains(" eligible=2 ") && line.contains("planned_calls=2 "), line)
    val out = Files.createTempDirectory("er-adj-scope-").resolve("out")
    val f   = FakeFactory()
    val ex  = AdjudicationRunner
      .execute(out, in, AdjudicationCache.Empty, anthropicCfg(maxCalls = 10), Env.get, f)
      .fold(e => fail(e), identity)
    assert(ex.startsWith(s"ADJUDICATION ${in.scopeLine} "), ex)
    assertEquals(f.sends, 2)
    val summary = ujson.read(Files.readString(out.resolve(AdjudicationRunner.SummaryFile)))
    assertEquals(summary("scope").str, "queue:q")
    assertEquals((summary("inScopeEligible").num, summary("runEligible").num), (2.0, 4.0))
  }

  // ---- --execute environment checks (injected maps only; the real environment is never read)

  /** An execute run: its result, whether the output directory exists, and the factory. */
  private def executeWith(env: Map[String, String], cfg: EntityResolutionConfig) =
    val out = Files.createTempDirectory("er-adj-env-").resolve("out")
    val f   = FakeFactory()
    val in  = eligibleOf(Vector(1, 2).map(bandDecision))
    val res = AdjudicationRunner.execute(out, in, AdjudicationCache.Empty, cfg, env.get, f)
    (res, Files.exists(out), f)

  private val LogVar = AdjudicationRunner.SdkLogVariable

  private def bedrockCfg = adjudicationCfg(AdjudicationProvider.Bedrock(Region), Model, 1)

  private def checkEnv(cfg: EntityResolutionConfig, env: Map[String, String]) =
    AdjudicationRunner.checkEnvironment(cfg, env.get)

  test("--execute refuses while ANTHROPIC_LOG is set, before any directory or call") {
    Vector("debug", "info", " ").foreach { v =>
      val (res, made, f) = executeWith(Env + (LogVar -> v), anthropicCfg(maxCalls = 2))
      assert(res.left.exists(_.contains("ANTHROPIC_LOG is set; unset it")), res.toString)
      assert(!res.toString.contains(Sentinel), res.toString)
      assertEquals((made, f.sends, f.anthropicKeys.size), (false, 0, 0))
    }
    // Bedrock uses the same SDK, so the check applies to it too.
    val (res, made, f) = executeWith(Map(LogVar -> "debug"), bedrockCfg)
    assert(res.isLeft, res.toString)
    assertEquals((made, f.sends, f.regions.size), (false, 0, 0))
  }

  test("--execute with provider anthropic refuses a missing or blank key before any output") {
    val envs = Vector(Map.empty[String, String], Map(TestKeyEnv -> ""), Map(TestKeyEnv -> "  "))
    envs.foreach { env =>
      val (res, made, f) = executeWith(env, anthropicCfg(maxCalls = 2))
      val msg            = s"environment variable $TestKeyEnv is unset or blank"
      assert(res.left.exists(_.contains(msg)), res.toString)
      assertEquals((made, f.sends, f.anthropicKeys.size), (false, 0, 0))
    }
    // An empty ANTHROPIC_LOG is not set. Bedrock needs no key variable.
    assertEquals(checkEnv(anthropicCfg(maxCalls = 2), Env + (LogVar -> "")), Right(()))
    assertEquals(checkEnv(bedrockCfg, Map.empty), Right(()))
  }

  test("the environment check looks up only the two variable names") {
    val asked = Vector.newBuilder[String]
    val env   = (k: String) => { asked += k; Env.get(k) }
    assertEquals(AdjudicationRunner.checkEnvironment(anthropicCfg(maxCalls = 2), env), Right(()))
    assertEquals(asked.result(), Vector(AdjudicationRunner.SdkLogVariable, TestKeyEnv))
  }

  test("execute records the estimate, actual tokens, and actual USD, and never overwrites") {
    val out  = Files.createTempDirectory("er-adj-exec-").resolve("out")
    val f    = FakeFactory()
    val cfg  = anthropicCfg(maxCalls = 2)
    val ds   = Vector(1, 2, 3).map(bandDecision)
    val line = AdjudicationRunner
      .execute(out, eligibleOf(ds), AdjudicationCache.Empty, cfg, Env.get, f)
      .fold(e => fail(e), identity)
    assert(line.contains("calls=2 ") && line.contains("call_limit_reached=1 "), line)
    val summary = ujson.read(Files.readString(out.resolve(AdjudicationRunner.SummaryFile)))
    assertEquals(summary("actualInputTokens").num, 2000.0)
    assertEquals(summary("actualOutputTokens").num, 100.0)
    // 2 * (1000 * 3 + 50 * 15) / 1e6 = 0.0075
    assertEquals(BigDecimal(summary("actualUsd").str), BigDecimal("0.0075"))
    assertEquals(summary("estimate")("plannedCalls").num, 2.0)
    val names = Vector(
      AdjudicationRunner.SummaryFile,
      AdjudicationRunner.CacheFile,
      AdjudicationRunner.DecisionsFile
    )
    names.foreach(n => assert(!Files.readString(out.resolve(n)).contains(Sentinel), n))
    val again =
      AdjudicationRunner.execute(out, eligibleOf(ds), AdjudicationCache.Empty, cfg, Env.get, f)
    assert(again.left.exists(_.contains("refusing to overwrite")), again.toString)
    assertEquals(f.sends, 2)
  }

  // ---- B02b-7: paid replies are never lost on a write failure (stub transport, no paid call)

  test("B02b-7: an --out-dir that is an existing file is refused before any call") {
    val out = Files.createTempFile("er-adj-file-", ".txt")
    val f   = FakeFactory()
    val in  = eligibleOf(Vector(1, 2).map(bandDecision))
    val res =
      AdjudicationRunner.execute(out, in, AdjudicationCache.Empty, anthropicCfg(2), Env.get, f)
    assert(res.left.exists(_.contains("not a writable directory")), res.toString)
    assert(res.left.exists(_.contains("no call was made")), res.toString)
    assertEquals((f.sends, f.anthropicKeys.size), (0, 0))
  }

  test("B02b-7: a final write failure after paid calls keeps every reply for a rerun") {
    val base = Files.createTempDirectory("er-adj-lost-")
    val out  = base.resolve("out")
    val ds   = Vector(1, 2).map(bandDecision)
    val cfg  = anthropicCfg(maxCalls = 2)
    // The stub replies normally, but by the time the run ends the cache path is a directory, so
    // the final write fails after both (stub) paid calls.
    val sabotage: Reply = c =>
      Files.createDirectories(out.resolve(AdjudicationRunner.CacheFile).resolve("blocker"))
      accept(c, TokenUsage(1000, 50))
    val f   = FakeFactory(sabotage)
    val res =
      AdjudicationRunner.execute(out, eligibleOf(ds), AdjudicationCache.Empty, cfg, Env.get, f)
    assertEquals(f.sends, 2)
    val partial = out.resolve(AdjudicationRunner.PartialCacheFile)
    assert(res.left.exists(_.contains("writing the outputs failed")), res.toString)
    assert(res.left.exists(_.contains(s"--cache $partial")), res.toString)
    assert(!res.toString.contains(Sentinel), res.toString)
    // Both paid replies are on disk, in the cache format.
    val kept = AdjudicationRunner.readCache(Some(partial)).fold(e => fail(e), identity)
    assertEquals(kept.size, 2)
    // A rerun with that cache in a new directory pays for nothing.
    val again = FakeFactory()
    val out2  = base.resolve("out2")
    val line  = AdjudicationRunner
      .execute(out2, eligibleOf(ds), kept, cfg, Env.get, again)
      .fold(e => fail(e), identity)
    assertEquals(again.sends, 0)
    assert(line.contains("calls=0 ") && line.contains("cache_hits=2 "), line)
    // A finished run leaves no partial file: the final cache holds the same entries.
    assert(!Files.exists(out2.resolve(AdjudicationRunner.PartialCacheFile)))
    val fin = AdjudicationRunner.readCache(Some(out2.resolve(AdjudicationRunner.CacheFile)))
    assertEquals(fin.map(_.entries), Right(kept.entries))
  }

  test("B02b-7: the cache is persisted after every reply, and a failed persist stops the run") {
    val out = Files.createTempDirectory("er-adj-persist-").resolve("out")
    val cfg = anthropicCfg(maxCalls = 3)
    val ds  = Vector(1, 2, 3).map(bandDecision)
    // Before each send, record how many entries the partial cache already holds.
    var seen            = Vector.empty[Int]
    val counting: Reply = c =>
      val p = out.resolve(AdjudicationRunner.PartialCacheFile)
      seen :+= (if Files.isRegularFile(p) then
                  AdjudicationRunner.readCache(Some(p)).fold(_ => -1, _.size)
                else 0)
      accept(c, TokenUsage(1000, 50))
    val ok = AdjudicationRunner.execute(
      out,
      eligibleOf(ds),
      AdjudicationCache.Empty,
      cfg,
      Env.get,
      FakeFactory(counting)
    )
    assert(ok.isRight, ok.toString)
    assertEquals(seen, Vector(0, 1, 2))

    // The partial path turns into a non-empty directory during the first call: the persist after
    // that reply fails, and no second paid call is made.
    val out2         = Files.createTempDirectory("er-adj-persist-fail-").resolve("out")
    val block: Reply = c =>
      Files.createDirectories(out2.resolve(AdjudicationRunner.PartialCacheFile).resolve("x"))
      accept(c, TokenUsage(1000, 50))
    val f   = FakeFactory(block)
    val res =
      AdjudicationRunner.execute(out2, eligibleOf(ds), AdjudicationCache.Empty, cfg, Env.get, f)
    assertEquals(f.sends, 1)
    assert(res.left.exists(_.contains("writing the partial cache failed")), res.toString)
  }

  test("B02b-7: a leftover partial cache in --out-dir is never overwritten") {
    val out = Files.createTempDirectory("er-adj-left-")
    Files.writeString(out.resolve(AdjudicationRunner.PartialCacheFile), "{\"entries\":{}}\n")
    val f   = FakeFactory()
    val res = AdjudicationRunner.execute(
      out,
      eligibleOf(Vector(bandDecision(1))),
      AdjudicationCache.Empty,
      anthropicCfg(2),
      Env.get,
      f
    )
    assert(res.left.exists(_.contains("refusing to overwrite")), res.toString)
    assertEquals(f.sends, 0)
  }

  test("the export-reading entry point refers to no label, gold, or metrics code") {
    val rel   = "src/main/scala/scholarchain/entityresolution/review/AdjudicationMain.scala"
    val paths = Vector(Paths.get("modules/entity-resolution").resolve(rel), Paths.get(rel))
    val file  = paths.find(Files.isRegularFile(_)).getOrElse(fail(s"cannot find $rel"))
    val text  = Files.readString(file)

    val forbidden = Vector(
      "LabelJoin",
      "GoldSet",
      "GoldLabel",
      "LabeledPair",
      "SplitRule",
      "evaluation",
      "Evaluation",
      "gold/",
      "/gold",
      ".tsv",
      "label"
    )
    assertEquals(forbidden.filter(text.contains), Vector.empty)
  }

  test("main arguments: exactly one mode; --execute needs --out-dir") {
    import AdjudicationRunner.{Mode, parseArgs}
    assertEquals(parseArgs(Seq("--run-root", "r", "--dry-run")).map(_.mode), Right(Mode.DryRun))
    assert(parseArgs(Seq("--run-root", "r")).isLeft)
    assert(parseArgs(Seq("--run-root", "r", "--dry-run", "--execute", "--out-dir", "o")).isLeft)
    assert(parseArgs(Seq("--run-root", "r", "--execute")).isLeft)
    val exec = parseArgs(Seq("--run-root", "r", "--execute", "--out-dir", "o"))
    assertEquals(exec.map(_.mode), Right(Mode.Execute))
    assertEquals(exec.map(_.queue), Right(None))
    val q = parseArgs(Seq("--run-root", "r", "--dry-run", "--queue", "q/review-queue-v4.tsv"))
    assertEquals(q.map(_.queue), Right(Some(Paths.get("q/review-queue-v4.tsv"))))
    assert(parseArgs(Seq("--run-root", "r", "--dry-run", "--queue")).isLeft)
  }

  test("the cache round-trips through JSON") {
    val key = AdjudicationCacheKey("sha256:a", "p", "m", "er-v3")
    val c   = AdjudicationCache.Empty.put(key, "{\"x\":1}")
    assertEquals(AdjudicationCache.fromJson(c.toJson), Right(c))
    assert(AdjudicationCache.fromJson("[]").isLeft)
  }
