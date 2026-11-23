package scholarchain.rag

import java.net.URI
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scholarchain.core.StableHash
import scholarchain.rag.embedding.{ApiKey, HttpReply, HttpTransport}
import scholarchain.rag.ingest.IngestionMain
import scholarchain.rag.runtime.*
import scholarchain.rag.runtime.dev.*
import scholarchain.storage.{Clock, DistanceMetric, Sleeper}
import RuntimeTestSupport.*

// Phase 14 ruling F6 (work order 42): the dev-only raw-output capture keeps the raw text of every
// model reply, replays the runtime's validation on it, runs the configured fallback synthesis
// prompt once on the same evidence, stays inside the call limit, and never records the key.
class RawCaptureSuite extends munit.FunSuite:

  private val question =
    "Who are the five most frequent direct coauthors of Ada Lovelace, and how many joint " +
      "publications does each share with them?"

  private val plan = planJson("NEIGHBORS", Vector("Ada Lovelace"), limit = Some(5))

  // The packaged configuration with one output attempt, as the reproduction override sets it.
  private val oneAttempt = cfg.copy(llm = cfg.llm.copy(maxOutputAttempts = 1))

  private val v2 = RagTestSupport.ok(
    PromptTemplate.load(RagTestSupport.promptsDir, "runtime/answer-synthesis-v2.md")
  )

  private val fallbackSet = prompts.copy(synthesis = v2)

  private val valid = synthesisJson(Vector.empty)

  private val fenced = "```json\n" + valid + "\n```"

  // Ruling F7 (work order 46): one surrounding fence is now accepted, so the malformed primary
  // reply of these tests has prose before its fence, which is still refused.
  private val prosed = "Here is the JSON object:\n" + fenced

  private def setup(
      c: RuntimeConfig,
      fb: Option[PromptSet],
      time: FakeTime,
      reads: RuntimeReads = RuntimeFixture.Reads()
  ) =
    CaptureSetup(
      c,
      prompts,
      fb,
      reads,
      blocks,
      k => k.wire.toLowerCase.replace('_', '-') + "-v1",
      DistanceMetric.Cosine,
      estimator,
      RuntimeFixture.Sink(),
      time,
      "test",
      "rag-config-1"
    )

  private def capture(t: MessagesTransport, maxCalls: Int, fb: Option[PromptSet]) =
    val time = FakeTime(1795400000000L)
    val ct   = CapturingTransport(t)
    val l    = llm(ct, time, maxCalls = maxCalls)
    val doc  = RawCapture.run(
      setup(oneAttempt, fb, time),
      ct,
      l,
      (maxCalls, BigDecimal(1)),
      question,
      "s1",
      "2026-11-23T06:00:00Z"
    )
    (doc, l)

  // the configured v4 replies with prose and a fence, v2 bare: the capture shows which prompt
  // produced what.
  private def byPrompt(r: LlmRequest): Either[LlmFailure, LlmReply] =
    if r.stage == "planner" then reply(plan)
    else if r.system.startsWith("# answer-synthesis-v4") then reply(prosed)
    else reply(valid)

  test(
    "the raw replies are kept verbatim and prose before a fence is diagnosed as not one object"
  ) {
    val stub     = StubMessages(byPrompt)
    val (doc, l) = capture(stub, 3, Some(fallbackSet))
    val calls    = doc("calls").arr.toVector
    assertEquals(
      calls.map(c => (c("phase").str, c("stage").str)),
      Vector(
        ("primary", "planner"),
        ("primary", "synthesis"),
        ("fallback", "synthesis")
      )
    )
    assertEquals(calls.map(_("rawText").str), Vector(plan, prosed, valid))
    assertEquals(calls(1)("stopReason").str, "end_turn")
    // the request user text is the one the model saw: question block and graph facts
    assert(calls(1)("requestUserText").str.contains("GRAPH_FACTS (authoritative)"))
    assertEquals(calls(1)("systemPromptHash").str, StableHash.contentHash(stub.requests(1).system))
    // the runtime's own verdict on the primary synthesis: one attempt, malformed
    val ab = doc("workflow")("abstention")
    assertEquals(ab("code").str, "MALFORMED_MODEL_OUTPUT")
    assert(ab("explanation").str.contains("the reply is not one JSON object"), ab)
    assertEquals(
      doc("workflow")("synthesisErrors").arr.map(_.str).toVector,
      Vector(
        "the reply is not one JSON object"
      )
    )
    // the replayed checks agree, and show that the object inside the fence is schema-valid
    val d = calls(1)("diagnosis")
    assertEquals(d("strict")("verdict").str, "JSON")
    assertEquals(d("strict")("error").str, "the reply is not one JSON object")
    assertEquals(d("shape")("containsFence").bool, true)
    assertEquals(d("shape")("startsWithBrace").bool, false)
    assertEquals(d("ifExtracted")("verdict").str, OutputDiagnosis.Accepted)
    assertEquals(calls(0)("diagnosis")("strict")("verdict").str, OutputDiagnosis.Accepted)
    // the fallback prompt ran once on the same evidence and its output was accepted
    val fb = doc("fallback")
    assertEquals(fb("synthesisPrompt").str, "answer-synthesis-v2")
    assertEquals(fb("outcome").str, OutputDiagnosis.Accepted)
    assertEquals(stub.requests(2).user, stub.requests(1).user)
    assertEquals(doc("providerCalls").num, 3.0)
    assertEquals(l.callsUsed, 3)
    assertEquals(doc("versions")("synthesisPrompt").str, "answer-synthesis-v4")
  }

  // Ruling F7 (work order 46): the diagnosis replays ModelJson.parse, so it uses the new parser.
  test("a reply in exactly one fence is now accepted by the runtime and by the replayed checks") {
    val stub     = StubMessages(r => reply(if r.stage == "planner" then plan else fenced))
    val (doc, l) = capture(stub, 2, None)
    // an empty claim list is a verification outcome, never a malformed output
    val ab = doc("workflow")("abstention")
    assert(ab.isNull || ab("code").str != "MALFORMED_MODEL_OUTPUT", doc("workflow"))
    assertEquals(doc("workflow")("synthesisErrors").arr.size, 0)
    val d = doc("calls")(1)("diagnosis")
    assertEquals(d("strict")("verdict").str, OutputDiagnosis.Accepted)
    assertEquals(d("shape")("containsFence").bool, true)
    assertEquals(l.callsUsed, 2)
  }

  test(
    "the call limit holds: with --max-calls 2 the fallback is refused and no third call is made"
  ) {
    val stub     = StubMessages(byPrompt)
    val (doc, l) = capture(stub, 2, Some(fallbackSet))
    assertEquals(stub.requests.size, 2)
    assertEquals(l.callsUsed, 2)
    assertEquals(doc("calls").arr.size, 2)
    val fb = doc("fallback")
    assertEquals(fb("outcome").str, "MODEL_UNAVAILABLE")
    assert(fb("abstention")("explanation").str.contains("call limit 2 reached"), fb)
  }

  test("a schema failure lists every schema error, for example a quantity copied from the facts") {
    // the GRAPH_FACTS quantity shape (window object, derived, inputs) instead of the output shape
    val q = ujson.Obj(
      "field"             -> "JOINT_PUBLICATION_COUNT",
      "researcherId"      -> "r:1",
      "otherResearcherId" -> "r:2",
      "window"            -> ujson.Obj("startYear" -> 2015, "endYear" -> 2026),
      "value"             -> 3,
      "derived"           -> false,
      "inputs"            -> ujson.Arr()
    )
    val bad = synthesisJson(Vector(claim("c1", "METRIC_VALUE", "x", Vector("ev:1"), Vector(q))))
    val d   = OutputDiagnosis.of(
      bad,
      OutputDiagnosis.synthesisSteps(_, prompts.synthesisSchema, cfg.evidence.maxClaims)
    )
    val errs = d("strict")("schemaErrors").arr.map(_.str).toVector
    assertEquals(d("strict")("verdict").str, "SCHEMA")
    assert(errs.exists(_.contains("missing 'windowName'")), errs)
    assert(errs.exists(_.contains("missing 'isChange'")), errs)
    assert(errs.exists(_.contains("3 unexpected key(s)")), errs)
    assert(d("ifExtracted").isNull)
  }

  test("a dry run makes no provider call and still records the attempt as a non-billable failure") {
    val time = FakeTime(0)
    val ct   = CapturingTransport(DryRunTransport("claude-haiku-5-5"))
    val l    = llm(ct, time, maxCalls = 3)
    val doc  =
      RawCapture.run(setup(oneAttempt, None, time), ct, l, (3, BigDecimal(1)), question, "s", "t")
    assertEquals(doc("workflow")("abstention")("code").str, "MODEL_UNAVAILABLE")
    assertEquals(doc("calls").arr.size, 1)
    assert(doc("calls")(0)("rawText").isNull)
    assertEquals(doc("spentUsd").str, "0")
  }

  test("the key reaches only the request header and never the capture document") {
    val secret = "sk-ant-test-0123456789-SECRET"
    var seen   = Vector.empty[(String, String)]
    val http   = new HttpTransport:
      def postJson(u: URI, h: Vector[(String, String)], body: String, ms: Long) =
        seen = h
        val req  = ujson.read(body)
        val sys  = req("system").str
        val text = if sys.startsWith("# query-planner") then plan else fenced
        val out  = ujson.Obj(
          "content"     -> ujson.Arr(ujson.Obj("type" -> "text", "text" -> text)),
          "stop_reason" -> "end_turn",
          "usage"       -> ujson.Obj("input_tokens" -> 900, "output_tokens" -> 120)
        )
        Right(HttpReply(200, ujson.write(out)))
    val am =
      AnthropicMessages(
        cfg.llm.anthropic,
        "claude-haiku-5-5",
        ApiKey.forTesting(secret),
        http,
        1000
      )
    val (doc, _) = capture(am, 3, None)
    assert(seen.contains("x-api-key" -> secret))
    val written = ujson.write(doc)
    assert(!written.contains(secret))
    assert(!written.contains("x-api-key"))
    assertEquals(doc("calls").arr.size, 2)
    assertEquals(doc("calls")(1)("rawText").str, fenced)
  }

  test("a fallback configuration override selects answer-synthesis-v2; the default is unchanged") {
    val dir = Files.createTempDirectory("raw-capture-config")
    val f   = dir.resolve("synthesis-v2.conf")
    Files.writeString(
      f,
      "scholarchain-rag.runtime.prompts.synthesis = \"runtime/answer-synthesis-v2.md\"\n"
    )
    val fb  = RagTestSupport.ok(RuntimeConfig.load(Some(f)).left.map(_.mkString("; ")))
    val set = RagTestSupport.ok(RawCapture.fallbackPrompts(prompts, RagTestSupport.promptsDir, fb))
    assertEquals(set.synthesis.version, "answer-synthesis-v2")
    assertEquals(set.synthesisSchema.id, "scholarchain/answer-synthesis-output-v2")
    assertEquals(set.planner.version, prompts.planner.version)
    assertEquals(cfg.prompts.synthesis, "runtime/answer-synthesis-v4.md")
  }

  // Command-line refusals, all before any data directory is opened or any call is made.
  private def deps(env: Map[String, String]): IngestionMain.Deps =
    val time                        = FakeTime(0)
    val none: Long => HttpTransport = _ =>
      new HttpTransport:
        def postJson(u: URI, h: Vector[(String, String)], b: String, ms: Long) =
          throw AssertionError("no provider call may be made")
    IngestionMain.Deps(env.get, _ => None, time: Clock, time: Sleeper, none)

  private def args(capture: Path, audit: Path, q: Path, extra: String*): Vector[String] =
    Vector(
      "--run-root",
      "/nonexistent/run",
      "--store",
      "/nonexistent/store",
      "--er-decisions",
      "/nonexistent/er",
      "--audit",
      audit.toString,
      "--question-file",
      q.toString,
      "--capture",
      capture.toString,
      "--prompts-dir",
      RagTestSupport.promptsDir.toString
    ) ++ extra

  private def fixture: (Path, Path, Path, Path) =
    val dir = Files.createTempDirectory("raw-capture-cli")
    val q   = dir.resolve("question.txt")
    Files.write(q, question.getBytes(StandardCharsets.UTF_8))
    (dir, dir.resolve("capture.json"), dir.resolve("audit"), q)

  test("the command line refuses missing bounds, an existing or in-repository output, and no key") {
    val (dir, out, audit, q) = fixture
    val work                 = Files.createTempDirectory("raw-capture-work")
    val bounds               = Vector("--max-calls", "3", "--budget-usd", "0.05")
    def run(a: Vector[String], env: Map[String, String] = Map.empty, w: Path = work) =
      RawCaptureMain.run(a, deps(env), w)
    val noCalls = run(args(out, audit, q, "--budget-usd", "0.05"))
    assertEquals(noCalls.left.toOption, Some("--max-calls is required"))
    val noBudget = run(args(out, audit, q, "--max-calls", "3"))
    assertEquals(noBudget.left.toOption, Some("--budget-usd is required"))
    val zero = run(args(out, audit, q, "--max-calls", "0", "--budget-usd", "0.05"))
    assertEquals(zero.left.toOption, Some("--max-calls must be at least 1"))
    // inside the working directory (the repository when run from its root)
    val inside = run(args(out, audit, q) ++ bounds, w = dir)
    assert(inside.left.exists(_.contains("--capture must lie outside the working directory")))
    val exists = dir.resolve("exists.json")
    Files.writeString(exists, "{}")
    val again = run(args(exists, audit, q) ++ bounds)
    assert(again.left.exists(_.contains("never overwritten")), again)
    // no key: refused with the variable's name, before the (nonexistent) run root is opened
    val noKey = run(args(out, audit, q) ++ bounds)
    assert(noKey.left.exists(_.contains("ANTHROPIC_API_KEY")), noKey)
    assert(!Files.exists(out))
  }

  // Work order 44, P14-I-1.
  test(
    "an exception in the workflow after one call still writes the capture with that raw reply, " +
      "only the exception class, and no key"
  ) {
    val secret = "sk-ant-test-0123456789-SECRET"
    val http   = new HttpTransport:
      def postJson(u: URI, h: Vector[(String, String)], body: String, ms: Long) =
        val out = ujson.Obj(
          "content"     -> ujson.Arr(ujson.Obj("type" -> "text", "text" -> plan)),
          "stop_reason" -> "end_turn",
          "usage"       -> ujson.Obj("input_tokens" -> 900, "output_tokens" -> 120)
        )
        Right(HttpReply(200, ujson.write(out)))
    val am = AnthropicMessages(
      cfg.llm.anthropic,
      "claude-haiku-5-5",
      ApiKey.forTesting(secret),
      http,
      1000
    )
    val reads = new RuntimeFixture.Reads():
      override def researchersByName(n: String, limit: Int) =
        throw IllegalStateException(s"lookup failed for $n with $secret")
    val time = FakeTime(1795400000000L)
    val ct   = CapturingTransport(am)
    val l    = llm(ct, time, maxCalls = 3)
    val doc  = RawCapture.run(
      setup(oneAttempt, Some(fallbackSet), time, reads),
      ct,
      l,
      (3, BigDecimal("0.05")),
      question,
      "s1",
      "2026-11-23T06:00:00Z"
    )
    // the planner call was made and recorded; the workflow then threw; no fallback call was made
    assertEquals(l.callsUsed, 1)
    assertEquals(doc("exception")("stage").str, "workflow")
    assertEquals(doc("exception")("class").str, "IllegalStateException")
    assertEquals(doc("workflow")("exception").str, "IllegalStateException")
    assert(doc("fallback").isNull)
    val dir  = Files.createTempDirectory("raw-capture-exception")
    val file = dir.resolve("capture.json")
    val path = RagTestSupport.ok(RawCaptureMain.writeCapture(file, doc))
    val text = Files.readString(path)
    val back = ujson.read(text)
    assertEquals(back("calls").arr.size, 1)
    assertEquals(back("calls")(0)("stage").str, "planner")
    assertEquals(back("calls")(0)("rawText").str, plan)
    assert(!text.contains(secret))
    assert(!text.contains("x-api-key"))
    assert(!text.contains("lookup failed"))
    val line = RawCaptureMain.lineOf("raw-capture", l.callsUsed, doc, path)
    assert(line.contains("provider_calls=1"), line)
    assert(line.contains("exception=workflow:IllegalStateException"), line)
    val res = RawCaptureMain.Result(line, doc, path, Some("IllegalStateException"))
    assertEquals(res.exitCode, RawCaptureMain.ExceptionExit)
    assertEquals(RawCaptureMain.Result(line, doc, path, None).exitCode, 0)
  }

  // Work order 44, P14-I-2.
  test("output paths are judged on real paths: a link or a case variant into the repository") {
    val base = Files.createTempDirectory("raw-capture-real")
    val repo = Files.createDirectories(base.resolve("repo"))
    Files.createDirectory(repo.resolve(".git"))
    val work = Files.createDirectories(repo.resolve("sub"))
    val out  = Files.createDirectories(base.resolve("out"))
    val link = Files.createSymbolicLink(base.resolve("link"), work)
    val ok   = out.resolve("capture.json")
    // a link whose target is the working directory
    val viaLink = RawCaptureMain.outside("capture", link.resolve("c.json"), work)
    assert(viaLink.left.exists(_.contains("--capture must lie outside")), viaLink)
    // the repository root (the nearest ancestor with .git), not only the working directory
    val inRepo = RawCaptureMain.outside("audit", repo.resolve("audit"), work)
    assert(inRepo.left.exists(_.contains("--audit must lie outside")), inRepo)
    // a case variant of the repository (APFS is case-insensitive)
    val upper   = base.resolve("REPO").resolve("x.json")
    val variant = RawCaptureMain.outside("capture", upper, work)
    assert(variant.left.exists(_.contains("--capture must lie outside")), variant)
    // a link in a not-yet-existing tail cannot exist; a dangling link is refused
    val dangling = Files.createSymbolicLink(base.resolve("dangling"), repo.resolve("nope"))
    val dl       = RawCaptureMain.outside("audit", dangling.resolve("a"), work)
    assert(dl.isLeft, dl)
    // an ordinary path under a temporary directory is accepted
    assertEquals(RawCaptureMain.outside("capture", ok, work), Right(ok.toAbsolutePath.normalize))
  }

  test("an existing audit directory is refused; new outputs in a temporary directory pass") {
    val (_, out, audit, q) = fixture
    val work               = Files.createTempDirectory("raw-capture-work")
    val bounds             = Vector("--max-calls", "3", "--budget-usd", "0.05", "--dry-run")
    val fresh = RawCaptureMain.prepare(args(out, audit, q) ++ bounds, deps(Map()), work)
    assertEquals(fresh.map(_.capture), Right(out.toAbsolutePath.normalize))
    assertEquals(fresh.map(_.audit), Right(audit.toAbsolutePath.normalize))
    Files.createDirectory(audit)
    val existing = RawCaptureMain.prepare(args(out, audit, q) ++ bounds, deps(Map()), work)
    assert(existing.left.exists(_.contains("give a new audit directory")), existing)
    assert(!Files.exists(out))
  }

  // Work order 44, P14-I-3.
  test("the tool ceiling of 3 calls and $0.05 refuses higher flags and malformed budgets") {
    val (_, out, audit, q)  = fixture
    val work                = Files.createTempDirectory("raw-capture-work")
    def run(extra: String*) = RawCaptureMain.run(args(out, audit, q, extra*), deps(Map()), work)
    assertEquals(
      run("--max-calls", "4", "--budget-usd", "0.05").left.toOption,
      Some("--max-calls 4 exceeds the tool ceiling of 3 calls")
    )
    assertEquals(
      run("--max-calls", "80", "--budget-usd", "0.05").left.toOption,
      Some("--max-calls 80 exceeds the tool ceiling of 3 calls")
    )
    assertEquals(
      run("--max-calls", "3", "--budget-usd", "0.06").left.toOption,
      Some("--budget-usd 0.06 exceeds the tool ceiling of $0.05")
    )
    for b <- Vector("Infinity", "-Infinity", "NaN", "0", "-1", "abc", "1e") do
      assertEquals(
        run("--max-calls", "3", "--budget-usd", b).left.toOption,
        Some("--budget-usd must be a positive finite number of US dollars"),
        b
      )
    assert(!Files.exists(out))
    assert(!Files.exists(audit))
  }

  test("the run limits are min(flag, configured limit, ceiling) on the command-line path") {
    val (dir, out, audit, q)   = fixture
    val work                   = Files.createTempDirectory("raw-capture-work")
    def limits(extra: String*) =
      RawCaptureMain
        .prepare(args(out, audit, q, (extra :+ "--dry-run")*), deps(Map()), work)
        .map(_.limits)
    // the packaged configuration (80 calls, $0.50): the flags are lower and win
    assertEquals(
      limits("--max-calls", "2", "--budget-usd", "0.03"),
      Right((2, BigDecimal("0.03")))
    )
    // a configuration lower than the flags: the configuration wins
    val low = dir.resolve("low.conf")
    Files.writeString(
      low,
      "scholarchain-rag.runtime.llm.max-calls-per-run = 1\n" +
        "scholarchain-rag.runtime.llm.budget-usd-per-run = \"0.02\"\n"
    )
    assertEquals(
      limits("--max-calls", "3", "--budget-usd", "0.05", "--config", low.toString),
      Right((1, BigDecimal("0.02")))
    )
    // the ceiling holds even when a caller passes higher values straight to the computation
    assertEquals(RawCaptureMain.limitsOf(80, BigDecimal(1), cfg), (3, BigDecimal("0.05")))
    // the reproduction override of the human's run: 3 calls, $0.05, one output attempt
    val repro = dir.resolve("repro.conf")
    Files.writeString(
      repro,
      "scholarchain-rag.runtime.llm.max-output-attempts = 1\n" +
        "scholarchain-rag.runtime.llm.max-calls-per-run = 3\n" +
        "scholarchain-rag.runtime.llm.budget-usd-per-run = \"0.05\"\n"
    )
    val p = RawCaptureMain.prepare(
      args(
        out,
        audit,
        q,
        "--max-calls",
        "3",
        "--budget-usd",
        "0.05",
        "--config",
        repro.toString,
        "--dry-run"
      ),
      deps(Map()),
      work
    )
    assertEquals(p.map(_.limits), Right((3, BigDecimal("0.05"))))
    assertEquals(p.map(_.cfg.llm.maxOutputAttempts), Right(1))
    assertEquals(p.map(_.cfg.llm.provider), Right(LlmProviderKind.Anthropic))
  }
