package scholarchain.rag

import java.net.URI
import java.nio.file.Files
import scholarchain.rag.embedding.{ApiKey, HttpReply, HttpTransport, TransportFailure}
import scholarchain.rag.ingest.IngestionMain
import scholarchain.rag.runtime.*
import scholarchain.rag.runtime.benchmark.BenchmarkMain
import RuntimeTestSupport.*

class RuntimeLlmSuite extends munit.FunSuite:

  private val Secret = "sk-ant-test-SECRET-123456"

  private type Headers = Vector[(String, String)]

  private type Reply = Either[TransportFailure, HttpReply]

  private final class Http(f: String => Reply) extends HttpTransport:
    var seen: Vector[(String, Headers, String)] = Vector.empty

    def postJson(uri: URI, headers: Headers, body: String, timeoutMillis: Long): Reply =
      seen :+= ((uri.toString, headers, body))
      f(body)

  private def anthropic(h: Http) =
    AnthropicMessages(cfg.llm.anthropic, cfg.llm.modelId, ApiKey.forTesting(Secret), h, 1000)

  private val okBody = ujson.write(
    ujson.Obj(
      "content"     -> ujson.Arr(ujson.Obj("type" -> "text", "text" -> """{"a":1}""")),
      "stop_reason" -> "end_turn",
      "usage"       -> ujson.Obj("input_tokens" -> 120, "output_tokens" -> 30)
    )
  )

  private def req(stage: String, maxTokens: Int) = LlmRequest(stage, "s", "u", maxTokens)

  test("the packaged runtime configuration loads; model, prices, and limits come from it") {
    assertEquals(cfg.llm.modelId, "claude-haiku-5-5")
    assertEquals(cfg.llm.inputUsdPerMtok, BigDecimal("0.10"))
    assertEquals(cfg.llm.outputUsdPerMtok, BigDecimal("0.50"))
    assert(cfg.window(cfg.defaultWindow).isDefined)
    val bad = cfg.copy(retrieval = cfg.retrieval.copy(pathDepth = 99))
    assert(RuntimeConfig.errors(bad).exists(_.contains("path-depth")))
  }

  test("the Anthropic request carries the key only in x-api-key, with model and version") {
    val h   = Http(_ => Right(HttpReply(200, okBody)))
    val out = anthropic(h).send(LlmRequest("planner", "sys", "user", 50))
    assertEquals(out.map(_.usage), Right(Some(LlmUsage(120, 30))))
    val (uri, headers, body) = h.seen.head
    assertEquals(uri, cfg.llm.anthropic.endpoint)
    assertEquals(headers.toMap.get("x-api-key"), Some(Secret))
    assertEquals(headers.toMap.get("anthropic-version"), Some(cfg.llm.anthropic.apiVersion))
    assert(!body.contains(Secret))
    assertEquals(ujson.read(body)("model").str, "claude-haiku-5-5")
    assertEquals(ujson.read(body)("max_tokens").num, 50.0)
  }

  private def statusOf(status: Int, body: String) =
    anthropic(Http(_ => Right(HttpReply(status, body)))).send(req("planner", 5))

  private def retryable(r: Either[LlmFailure, LlmReply]): Boolean =
    r.left.exists(_.isInstanceOf[LlmFailure.Retryable])

  test("errors are typed (429 and 5xx retryable, other 4xx final) and never contain the key") {
    val error = ujson.Obj("type" -> "authentication_error", "message" -> s"bad key $Secret")
    val echo  = ujson.write(ujson.Obj("type" -> "error", "error" -> error))
    assertEquals(statusOf(401, echo), Left(LlmFailure.Final(401, "authentication_error")))
    assert(retryable(statusOf(429, echo)))
    assert(retryable(statusOf(529, "x")))
    val failing = Http(_ => Left(TransportFailure.Io(s"boom $Secret")))
    val io      = anthropic(failing).send(req("planner", 5))
    assert(io.left.exists(f => !f.message.contains(Secret)), io)
    assert(!ApiKey.forTesting(Secret).toString.contains(Secret))
  }

  test("retries are bounded, back off, and count against the call limit cumulatively") {
    val time = FakeTime(0)
    var n    = 0
    val t    = StubMessages { _ =>
      n += 1
      if n < 3 then Left(LlmFailure.Retryable(529, "overloaded")) else reply("{}")
    }
    val l = llm(t, time, maxCalls = 4)
    assert(l.complete(req("planner", 10)).isRight)
    assertEquals(l.callsUsed, 3)
    assertEquals(time.sleeps.toVector, Vector(1000L, 2000L))
    // one call left: a second logical call that fails retryably stops at the limit
    n = 0
    val out = l.complete(req("planner", 10))
    assertEquals(out, Left(LlmFailure.CallLimit(4)))
    assertEquals(l.callsUsed, 4)
    assertEquals(l.records.map(_.stage).distinct, Vector("planner"))
    assert(l.records.forall(r => !r.outcome.contains(Secret)))
  }

  test("a final 4xx is not retried, and the budget refuses a call before it is sent") {
    val time = FakeTime(0)
    val t    = StubMessages(_ => Left(LlmFailure.Final(400, "invalid_request_error")))
    val l    = llm(t, time)
    assert(l.complete(req("synthesis", 10)).isLeft)
    assertEquals(t.requests.size, 1)
    val poor = llm(StubMessages(_ => reply("{}")), time, budget = BigDecimal("0.0000001"))
    val big  = poor.complete(LlmRequest("synthesis", "s" * 10000, "u", 4000))
    assert(big.left.exists(_.isInstanceOf[LlmFailure.Budget]))
    assertEquals(poor.callsUsed, 0)
  }

  test("token counts and actual cost are recorded per call; refusals and max_tokens are typed") {
    val time = FakeTime(0)
    val l    = llm(StubMessages(_ => reply("{}")), time)
    l.complete(req("planner", 10))
    val r = l.records.head
    assertEquals((r.inputTokens, r.outputTokens), (Some(1000L), Some(200L)))
    assertEquals(r.costUsd, BigDecimal("0.0002"))
    val refusing = llm(StubMessages(_ => Right(LlmReply("", Some("refusal"), None))), time)
    assertEquals(refusing.complete(req("planner", 10)), Left(LlmFailure.Refused))
    val cutReply = LlmReply("{", Some("max_tokens"), Some(LlmUsage(5, 10)))
    val cut      = llm(StubMessages(_ => Right(cutReply)), time)
    assertEquals(cut.complete(req("planner", 10)), Left(LlmFailure.Incomplete("max_tokens")))
  }

  test("the dry-run estimate is a worst case: attempts, call limit, and budget bound it") {
    val reqs     = Vector.fill(3)(LlmRequest("planner", "s" * 1000, "u" * 1000, 600))
    val c        = DryRunCost.of(reqs, cfg.llm, estimator)
    val attempts = 3 * cfg.llm.maxOutputAttempts * cfg.llm.maxTransportAttempts
    assertEquals(c.plannedCalls, 3)
    assertEquals(c.worstCaseCalls, math.min(cfg.llm.maxCallsPerRun, attempts))
    assert(c.worstCaseUsd > 0 && c.worstCaseUsd <= cfg.llm.budgetUsdPerRun)
    val capped = DryRunCost.of(reqs, cfg.llm.copy(maxCallsPerRun = 2), estimator)
    assertEquals(capped.worstCaseCalls, 2)
  }

  private def noTransport(millis: Long): HttpTransport = throw AssertionError("no transport")

  private def deps(env: Map[String, String], props: Map[String, String]) =
    IngestionMain.Deps(env.get, props.get, FakeTime(0), FakeTime(0), noTransport)

  // Work order 16, item 1(c): the request bodies are pinned to an exact key set.
  test("request bodies carry exactly the allowed keys, thinking disabled, no sampling params") {
    val r        = LlmRequest("synthesis", "sys", "user", 1500)
    val a        = ujson.read(MessagesCodec.anthropicBody("claude-haiku-5-5", r)).obj
    val b        = ujson.read(MessagesCodec.bedrockBody("bedrock-2023-05-31", r)).obj
    val common   = Set("max_tokens", "system", "messages", "thinking")
    val sampling = Set("temperature", "top_p", "top_k")
    assertEquals(a.keySet.toSet, common + "model")
    assertEquals(b.keySet.toSet, common + "anthropic_version")
    for o <- Vector(a, b) do
      assertEquals(o("thinking").obj.keySet.toSet, Set("type"))
      assertEquals(o("thinking")("type").str, "disabled")
      assert(sampling.forall(k => !o.contains(k)), o)
      assertEquals(o("max_tokens").num, 1500.0)
    // the wire request of both stages carries the same body
    val h = Http(_ => Right(HttpReply(200, okBody)))
    anthropic(h).send(req("planner", 600))
    assertEquals(ujson.read(h.seen.head._3)("thinking")("type").str, "disabled")
  }

  // Work order 16, item 1(c): a `max_tokens` stop abstains with the output-limit reason.
  test("a max_tokens stop abstains with OUTPUT_LIMIT_REACHED, not MODEL_UNAVAILABLE, unretried") {
    import RuntimeFixture.*
    val cut  = Right(LlmReply("{\"claims\": [", Some("max_tokens"), Some(LlmUsage(900, 1500))))
    val plan = planJson("RESEARCHER_PROFILE", Vector("Ada Lovelace"))
    val t    = StubMessages(r => if r.stage == "planner" then reply(plan) else cut)
    val time = FakeTime(1794998205881L)
    val l    = llm(t, time)
    val sink = Sink()
    val wf   = workflow(
      Reads(),
      LlmQueryPlanner(l, prompts, cfg),
      LlmAnswerSynthesizer(l, prompts, cfg, blocks, 20),
      sink,
      time,
      calls = () => l.records
    )
    val q = "What is the collaboration profile of Ada Lovelace in 2015-2026?"
    val r = wf.answer(q, "session-1", "2026-11-18T06:00:00Z").toOption.get
    assertEquals(r.abstention.map(_.code), Some("OUTPUT_LIMIT_REACHED"))
    val summary = r.answer.summary
    assert(summary.contains("output limit was reached"), summary)
    assert(!summary.contains("MODEL_UNAVAILABLE") && !summary.contains("unavailable"), summary)
    // no retry on max_tokens: one planner call and one synthesis call
    assertEquals(t.requests.map(_.stage), Vector("planner", "synthesis"))
    // the audit outcome string is kept as it was
    assertEquals(l.records.last.outcome, "incomplete reply (stop reason max_tokens)")
    // the planner stage maps it the same way; other failures stay MODEL_UNAVAILABLE
    val cutPlanner = LlmQueryPlanner(llm(StubMessages(_ => cut), time), prompts, cfg)
    val planned    = cutPlanner.plan(q).outcome.left.map(_.code)
    assertEquals(planned, Left("OUTPUT_LIMIT_REACHED"))
    val denied = AbstainReason.ofLlm(LlmFailure.Final(401, "authentication_error"))
    assertEquals(denied.code, "MODEL_UNAVAILABLE")
  }

  // Work order 16, item 3(c): placeholder values are refused before any call.
  test("placeholder keys are refused by name, never by value; a normal fake key is accepted") {
    val name         = "SC_TEST_KEY"
    val placeholders = Vector(
      "...",
      "…",
      " .... ",
      "CHANGE_ME",
      "change_me",
      "changeme",
      "ChangeMe",
      "\"sk-test-not-a-real-key-0123456789\"",
      "'sk-test-not-a-real-key-0123456789'"
    )
    for p <- placeholders do
      val got = ApiKey.fromEnv(name, Map(name -> p).get)
      assert(got.left.exists(_.contains(name)), p)
      assert(got.left.exists(e => !e.contains(p.trim)), got)
    val fake = "sk-test-not-a-real-key-0123456789"
    assert(ApiKey.fromEnv(name, Map(name -> fake).get).isRight)
    assert(ApiKey.fromEnv(name, Map(name -> "\"sk-mismatched'").get).isRight)
  }

  test("--execute refuses a placeholder key before opening any directory or calling out") {
    val audit  = Files.createTempDirectory("rag-bench-").resolve("audit")
    val prompt = RagTestSupport.promptsDir.toString
    val args   = Vector("--execute", "--audit", audit.toString, "--questions", "q.json")
    val keyEnv = cfg.llm.anthropic.apiKeyEnv
    val env    = deps(Map(keyEnv -> "..."), Map.empty)
    val out    = BenchmarkMain.run(args ++ Vector("--prompts-dir", prompt), env)
    assert(out.left.exists(e => e.contains(keyEnv) && e.contains("placeholder")), out)
    assert(!Files.exists(audit))
  }

  test("--execute refuses a missing key or wire logging before opening any directory") {
    val audit  = Files.createTempDirectory("rag-bench-").resolve("audit")
    val prompt = RagTestSupport.promptsDir.toString
    val args   = Vector(
      "--execute",
      "--audit",
      audit.toString,
      "--questions",
      "q.json",
      "--prompts-dir",
      prompt
    )
    val keyEnv = cfg.llm.anthropic.apiKeyEnv
    val noKey  = BenchmarkMain.run(args, deps(Map.empty, Map.empty))
    assert(noKey.left.exists(_.contains(keyEnv)), noKey)
    val wire = BenchmarkMain.run(args, deps(Map(keyEnv -> Secret), Map("javax.net.debug" -> "all")))
    assert(wire.left.exists(_.contains("wire logging")), wire)
    assert(wire.left.forall(!_.contains(Secret)))
    assert(!Files.exists(audit))
  }
