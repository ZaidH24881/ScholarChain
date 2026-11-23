package scholarchain.rag

import java.nio.file.Files
import scholarchain.core.*
import scholarchain.rag.runtime.*
import RuntimeFixture.*
import RuntimeTestSupport.*

// Phase 11 work order 18 feature test (B16a-1, prompt part): the configured synthesis prompt is
// answer-synthesis-v3, which tells the model to keep relations, counts, ranks, superlatives, and
// graph roles out of SEMANTIC_DESCRIPTION text and uncertainty. v2 stays as a historical file.
// Phase 14 ruling F7 (work order 46): the configured prompt is now answer-synthesis-v4 (v3 plus
// the raw-JSON-only rule, ModelJsonFenceSuite); v3 stays as a historical file, and v4 keeps the
// semantic rule, which the tests below check on both.
class SynthesisPromptV3Suite extends munit.FunSuite:

  private val Rule =
    "SEMANTIC_DESCRIPTION text and uncertainty describe research topics and profile content only."
  private val RuleTail = "State\n   such facts only with a graph-fact kind that cites GRAPH_FACTS."

  private val v3 = RagTestSupport.ok(
    PromptTemplate.load(RagTestSupport.promptsDir, "runtime/answer-synthesis-v3.md")
  )

  test("WO18: answer-synthesis-v3 carries the semantic rule, and so does the configured v4") {
    assertEquals(v3.version, "answer-synthesis-v3")
    assertEquals(v3.path, "runtime/answer-synthesis-v3.md")
    Vector(v3, prompts.synthesis).foreach { s =>
      assert(s.text.contains(Rule), s.text)
      assert(s.text.contains(RuleTail), s.text)
      assert(s.text.contains("graph roles (connections, paths, communities, components, k-core"))
      val bytes = Files.readAllBytes(RagTestSupport.promptsDir.resolve(s.path))
      assertEquals(s.contentHash, StableHash.contentHash(bytes))
    }
    assertEquals(prompts.synthesis.version, "answer-synthesis-v4")
    assertEquals(prompts.synthesisSchema.id, "scholarchain/answer-synthesis-output-v2")
    val audit = prompts.versions.toMap
    assertEquals(audit("synthesisPrompt"), "answer-synthesis-v4")
    assertEquals(audit("synthesisPromptHash"), prompts.synthesis.contentHash)
  }

  test("WO18: v2 is kept unchanged as a historical file without the new rule") {
    val v2 = PromptTemplate.load(RagTestSupport.promptsDir, "runtime/answer-synthesis-v2.md")
    val p  = v2.toOption.get
    assertEquals(p.version, "answer-synthesis-v2")
    assert(!p.text.contains(Rule))
    assertNotEquals(p.contentHash, prompts.synthesis.contentHash)
  }

  test("WO18: the system prompt sent to the synthesis model carries the v3 rule") {
    val plan  = planJson("SEMANTIC_CONTEXT", Vector("Grace Hopper"), window = "all-years")
    val empty = synthesisJson(Vector.empty)
    val time  = FakeTime(1794998205881L)
    val t     = StubMessages(r => reply(if r.stage == "planner" then plan else empty))
    val l     = llm(t, time)
    val wf    = workflow(
      Reads(),
      LlmQueryPlanner(l, prompts, cfg),
      LlmAnswerSynthesizer(l, prompts, cfg, blocks, 20),
      Sink(),
      time,
      calls = () => l.records
    )
    wf.answer("What does Grace Hopper work on?", "session-1", "2026-11-20T06:00:00Z")
    val synth = t.requests.filter(_.stage != "planner")
    assert(synth.nonEmpty, t.requests.map(_.stage))
    synth.foreach { r =>
      assert(r.system.contains(Rule), r.system)
      assert(!r.system.contains("{{"), r.system)
    }
  }
