package scholarchain.rag

import java.nio.file.Files
import scholarchain.core.*
import scholarchain.rag.runtime.*
import scholarchain.rag.runtime.dev.{OutputDiagnosis, RecordingSynthesizer}
import RuntimeFixture.*
import RuntimeTestSupport.*

// Phase 14 ruling F7 (work order 46) feature tests. The model parser (ModelJson.parse, used by the
// planner and the synthesis) accepts exactly one surrounding markdown fence and nothing else
// outside it; every other shape still abstains MALFORMED_MODEL_OUTPUT. The captured F6 reply of
// answer-synthesis-v3 (a fenced, otherwise valid object) is the fixture. The packaged synthesis
// prompt is answer-synthesis-v4, which contains no fence sequence.
class ModelJsonFenceSuite extends munit.FunSuite:

  private val F = "```"

  private lazy val fixture: ujson.Value =
    ujson.read(RagTestSupport.resource("fixtures/f6-capture-synthesis-v3.json"))

  private lazy val captured: String = fixture("rawText").str

  private val question = "Who are the direct coauthors of Ada Lovelace?"
  private val plan     = planJson("NEIGHBORS", Vector("Ada Lovelace"))

  private def evOf(user: String, kind: String): String =
    graphFacts(user).find(_("facts")("kind").str == kind).get("evidenceId").str

  // One correct hop claim on the fixture's EDGE fact (as RuntimeWorkflowSuite's anchor claim c1),
  // pretty-printed like the captured reply.
  private def hopObject(user: String): String =
    val w     = Some("2015-2026")
    val joint = Vector(qty("JOINT_PUBLICATION_COUNT", 3, Some(Ada.id), w, other = Some(Alan.id)))
    val text  = "Ada Lovelace coauthored 3 papers with Alan Turing."
    val c1    =
      claim("c1", "PATH_HOP", text, Vector(evOf(user, "EDGE")), joint, Vector(Ada.id, Alan.id))
    ujson.write(ujson.Obj("claims" -> ujson.Arr(c1)), indent = 2)

  // The workflow with the packaged prompts and configuration; the synthesis reply is built from
  // the request user text. Returns the result, the recorded synthesis result, and the stub.
  private def run(synth: String => String, planner: String = plan) =
    val time = FakeTime(1795400000000L)
    val t    = StubMessages(r => reply(if r.stage == "planner" then planner else synth(r.user)))
    val l    = llm(t, time)
    val rec  = RecordingSynthesizer(LlmAnswerSynthesizer(l, prompts, cfg, blocks, 20))
    val wf   = workflow(
      Reads(),
      LlmQueryPlanner(l, prompts, cfg),
      rec,
      Sink(),
      time,
      calls = () => l.records
    )
    val r = wf.answer(question, "session-1", "2026-11-23T06:00:00Z").toOption.get
    (r, rec.last.map(_._2), t)

  // ---------------------------------------------------------------- the captured fixture

  test("F7 fixture: the captured v3 synthesis reply is the fenced text the F6 capture recorded") {
    val shape = fixture("capturedShape")
    val t     = captured.trim
    assertEquals(captured.codePointCount(0, captured.length), shape("codePoints").num.toInt)
    assertEquals(t.take(120), shape("head").str)
    assertEquals(t.takeRight(120), shape("tail").str)
    assert(t.startsWith(F + "json\n") && t.endsWith("\n" + F), t.take(20))
  }

  test("F7 fixture: the captured fenced reply now parses, passes the schema and typed parsing") {
    val js = ModelJson.parse(captured)
    assert(js.isRight, js)
    assertEquals(prompts.synthesisSchema.errors(js.toOption.get), Vector.empty)
    val out = SynthesisParser.parse(js.toOption.get)
    assertEquals(out.map(_.claims.map(_.claimId)), Right(Vector("c1", "c2", "c3", "c4")))
    assertEquals(
      out.map(_.claims.map(_.kind)),
      Right(Vector(ClaimKind.Identity, ClaimKind.PathHop, ClaimKind.PathHop, ClaimKind.PathHop))
    )
    // the same steps the runtime runs (schema, typed parse, claim limit), replayed by the
    // RawCapture diagnosis, which uses ModelJson.parse and so the new parser too
    val steps =
      OutputDiagnosis.synthesisSteps(captured, prompts.synthesisSchema, cfg.evidence.maxClaims)
    assertEquals(steps, Right(()))
    val d = OutputDiagnosis.of(
      captured,
      OutputDiagnosis.synthesisSteps(_, prompts.synthesisSchema, cfg.evidence.maxClaims)
    )
    assertEquals(d("strict")("verdict").str, OutputDiagnosis.Accepted)
    // the unwrapped content is exactly the object between the fence lines
    val inner = captured.trim.stripPrefix(F + "json\n").stripSuffix("\n" + F)
    assertEquals(ModelJson.unfenced(captured), Right(inner.trim))
  }

  test("F7 fixture: the captured reply passes the full synthesis stage in one attempt") {
    val (r, synth, t) = run(_ => captured)
    val s             = synth.get
    assertEquals(s.attempts, Vector.empty)
    assertEquals(s.outcome.map(_.claims.size), Right(4))
    assertEquals(t.requests.map(_.stage), Vector("planner", "synthesis"))
    // its evidence IDs belong to the captured run, not to this fixture graph, so the verifier
    // removes every claim: the abstention is a verification outcome, never MALFORMED_MODEL_OUTPUT
    assertEquals(r.abstention.map(_.code), Some("ALL_CLAIMS_FAILED"))
  }

  test("F7: a fenced reply in the captured format is validated and VERIFIED against its evidence") {
    val (r, synth, _) = run(u => F + "json\n" + hopObject(u) + "\n" + F)
    assertEquals(synth.get.attempts, Vector.empty)
    assertEquals(r.abstention, None)
    val checks = r.verification.get.checks
    assertEquals(
      checks.map(c => c.claim.claimId -> c.status),
      Vector("c1" -> VerificationStatus.Verified)
    )
    assertEquals(r.verification.get.answerStatus, VerificationStatus.Verified)
    assert(r.answer.summary.contains("Ada Lovelace coauthored 3 papers with Alan Turing"))
  }

  test("F7: accepted fence shapes: json tag, bare fence, trailing spaces, CRLF, outer whitespace") {
    val obj = """{"a": 1}"""
    val ok  = Vector(
      s"$F" + "json\n" + obj + "\n" + F,
      s"$F\n$obj\n$F",
      s"$F" + "json  \n" + obj + "\n" + F + " \t",
      s"$F" + "json\r\n" + obj + "\r\n" + F,
      s"\n\n  $F" + "json\n\n" + obj + "\n\n" + F + "\n\n",
      s"$F" + "json\n{\n  \"a\": 1\n}\n  " + F,
      obj,
      s"  $obj\n"
    )
    ok.foreach(t => assertEquals(ModelJson.parse(t), Right(ujson.Obj("a" -> 1)), t))
  }

  // ---------------------------------------------------------------- refused shapes

  private val obj = """{"claims": []}"""

  // name, reply, the parser error
  private val refused: Vector[(String, String, String)] = Vector(
    (
      "prose before the fence",
      s"Here is the answer:\n$F" + s"json\n$obj\n$F",
      ModelJson.NotOneObject
    ),
    (
      "prose after the fence",
      s"$F" + s"json\n$obj\n$F\nI hope this helps.",
      ModelJson.NotOneObject
    ),
    (
      "two fenced blocks",
      s"$F" + s"json\n$obj\n$F\n$F" + s"json\n$obj\n$F",
      ModelJson.NotOneObject
    ),
    ("an unclosed fence", s"$F" + s"json\n$obj", ModelJson.NotOneObject),
    ("an unclosed fence ending in a brace line", s"$F" + s"json\n$obj\n}", ModelJson.NotOneObject),
    ("a nested fence", s"$F" + s"json\n$F" + s"json\n$obj\n$F\n$F", ModelJson.NotOneObject),
    ("a fence with no JSON object", s"$F" + "json\nno object here\n" + F, ModelJson.NotOneObject),
    ("an empty fence", s"$F" + "json\n\n" + F, ModelJson.NotOneObject),
    ("a fence holding an array", s"$F" + "json\n[1, 2]\n" + F, ModelJson.NotOneObject),
    ("a fence holding broken JSON", s"$F" + "json\n{\"claims\": }\n" + F, ModelJson.NotValidJson),
    ("another language tag", s"$F" + s"javascript\n$obj\n$F", ModelJson.NotOneObject),
    ("an upper-case tag", s"$F" + s"JSON\n$obj\n$F", ModelJson.NotOneObject),
    ("a tag and text on the opening line", s"$F" + s"json $obj\n$F", ModelJson.NotOneObject),
    ("a fence on one line", s"$F$obj$F", ModelJson.NotOneObject),
    ("a four-backtick fence", s"$F`" + s"json\n$obj\n$F`", ModelJson.NotOneObject),
    (
      "a fence sequence inside the content",
      s"$F" + "json\n{\"t\": \"" + F + "\"}\n" + F,
      ModelJson.NotOneObject
    ),
    (
      "text after the closing fence on its line",
      s"$F" + s"json\n$obj\n$F done",
      ModelJson.NotOneObject
    ),
    (
      "the captured reply with prose before it",
      "Answer:\n" + "```json\n{}\n```",
      ModelJson.NotOneObject
    )
  )

  test("F7: every refused shape fails the parser with the unfenced-reply error") {
    refused.foreach { (name, text, err) =>
      assertEquals(ModelJson.parse(text).left.toOption, Some(err), name)
    }
    // the captured reply itself, with prose before or after it, is refused
    assertEquals(
      ModelJson.parse("Answer:\n" + captured).left.toOption,
      Some(ModelJson.NotOneObject)
    )
    assertEquals(ModelJson.parse(captured + "\nDone.").left.toOption, Some(ModelJson.NotOneObject))
  }

  // Each required negative case through the whole synthesis stage: every attempt is refused and
  // the query abstains MALFORMED_MODEL_OUTPUT.
  private def abstains(name: String, text: String, err: String): Unit =
    val (r, synth, t) = run(_ => text)
    assertEquals(r.abstention.map(_.code), Some("MALFORMED_MODEL_OUTPUT"), name)
    assertEquals(synth.get.attempts, Vector.fill(cfg.llm.maxOutputAttempts)(err), name)
    assertEquals(t.requests.count(_.stage == "synthesis"), cfg.llm.maxOutputAttempts, name)

  test("F7 negative: prose plus a fence abstains MALFORMED_MODEL_OUTPUT") {
    abstains("prose", "Here is the JSON:\n" + F + "json\n" + obj + "\n" + F, ModelJson.NotOneObject)
  }

  test("F7 negative: a fence plus trailing prose abstains MALFORMED_MODEL_OUTPUT") {
    abstains("trailing", F + "json\n" + obj + "\n" + F + "\nLet me know.", ModelJson.NotOneObject)
  }

  test("F7 negative: two fenced blocks abstain MALFORMED_MODEL_OUTPUT") {
    val one = F + "json\n" + obj + "\n" + F
    abstains("two", one + "\n\n" + one, ModelJson.NotOneObject)
  }

  test("F7 negative: an unclosed fence abstains MALFORMED_MODEL_OUTPUT") {
    abstains("unclosed", F + "json\n" + obj, ModelJson.NotOneObject)
  }

  test("F7 negative: a nested fence abstains MALFORMED_MODEL_OUTPUT") {
    abstains(
      "nested",
      F + "json\n" + F + "json\n" + obj + "\n" + F + "\n" + F,
      ModelJson.NotOneObject
    )
  }

  test("F7 negative: a fence containing no JSON object abstains MALFORMED_MODEL_OUTPUT") {
    abstains("no object", F + "json\nThe answer is below.\n" + F, ModelJson.NotOneObject)
  }

  test("F7 planner: one fenced plan is accepted; prose around a fenced plan abstains") {
    val (r, _, t) =
      run(u => F + "json\n" + hopObject(u) + "\n" + F, planner = F + "json\n" + plan + "\n" + F)
    assertEquals(r.abstention, None)
    assertEquals(t.requests.map(_.stage), Vector("planner", "synthesis"))
    val (bad, synth, t2) = run(_ => obj, planner = "Plan:\n" + F + "json\n" + plan + "\n" + F)
    assertEquals(bad.abstention.map(_.code), Some("MALFORMED_MODEL_OUTPUT"))
    assertEquals(synth, None)
    assertEquals(t2.requests.map(_.stage), Vector.fill(cfg.llm.maxOutputAttempts)("planner"))
  }

  // ---------------------------------------------------------------- the prompt

  test("F7 prompt: the packaged config selects answer-synthesis-v4, which has no fence sequence") {
    assertEquals(cfg.prompts.synthesis, "runtime/answer-synthesis-v4.md")
    assertEquals(cfg.prompts.synthesisSchema, "schemas/answer-synthesis-output-v2.json")
    val s = prompts.synthesis
    assertEquals(s.version, "answer-synthesis-v4")
    assertEquals(s.path, "runtime/answer-synthesis-v4.md")
    assert(!s.text.contains(F), "the v4 prompt must not contain a fence sequence")
    assert(s.text.contains("Output only the raw JSON object"), s.text)
    assert(s.text.contains("Do not wrap the object in a code fence"), s.text)
    // the rendered system prompt (placeholders filled) has no fence either
    val l   = llm(StubMessages(_ => reply(obj)), FakeTime(0))
    val sys = LlmAnswerSynthesizer(l, prompts, cfg, blocks, 20).system
    assert(sys.exists(t => !t.contains(F) && !t.contains("{{")), sys)
    // the v3 semantic rule (Phase 11 work order 18) is kept
    val rule =
      "SEMANTIC_DESCRIPTION text and uncertainty describe research topics and profile content only."
    assert(s.text.contains(rule))
    assertEquals(prompts.synthesisSchema.id, "scholarchain/answer-synthesis-output-v2")
  }

  test("F7 provenance: the v4 version and content hash reach the audit; v3 stays in the tree") {
    val s     = prompts.synthesis
    val bytes = Files.readAllBytes(RagTestSupport.promptsDir.resolve(s.path))
    assertEquals(s.contentHash, StableHash.contentHash(bytes))
    val versions = prompts.versions.toMap
    assertEquals(versions("synthesisPrompt"), "answer-synthesis-v4")
    assertEquals(versions("synthesisPromptHash"), s.contentHash)
    val (r, _, _) = run(u => hopObject(u))
    assertEquals(r.audit("versions")("synthesisPrompt").str, "answer-synthesis-v4")
    assertEquals(r.audit("versions")("synthesisPromptHash").str, s.contentHash)
    // v3 is kept unchanged: its hash is the one the F6 capture recorded
    val v3 = RagTestSupport.ok(
      PromptTemplate.load(RagTestSupport.promptsDir, "runtime/answer-synthesis-v3.md")
    )
    assertEquals(v3.contentHash, fixture("synthesisPromptHash").str)
    assertNotEquals(v3.contentHash, s.contentHash)
  }

  test("F7 prompt: the planner prompt is unchanged (query-planner-v1)") {
    assertEquals(prompts.planner.version, "query-planner-v1")
    assertEquals(cfg.prompts.planner, "runtime/query-planner-v1.md")
  }
