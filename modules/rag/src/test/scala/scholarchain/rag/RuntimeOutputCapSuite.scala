package scholarchain.rag

import scholarchain.rag.runtime.*
import RuntimeTestSupport.*

// Phase 14 ruling F5 (work order 39): the dev synthesis output cap is 4096, from the packaged
// configuration; a reply that still stops at max_tokens abstains with OUTPUT_LIMIT_REACHED; and the
// larger cap stays inside the per-run budget and the process spend cap.
class RuntimeOutputCapSuite extends munit.FunSuite:

  test("the packaged configuration sets synthesis-max-tokens 4096 and planner-max-tokens 600") {
    assertEquals(cfg.llm.synthesisMaxTokens, 4096)
    assertEquals(cfg.llm.plannerMaxTokens, 600)
    assertEquals(RuntimeConfig.errors(cfg), Vector.empty)
    // 4096 is the validation ceiling: one more is refused with the key name
    val over = cfg.copy(llm = cfg.llm.copy(synthesisMaxTokens = 4097))
    assert(RuntimeConfig.errors(over).exists(_.contains("runtime.llm.synthesis-max-tokens")))
  }

  test("the workflow sends max_tokens 4096 to synthesis and 600 to the planner, thinking off") {
    import RuntimeFixture.*
    val plan = planJson("RESEARCHER_PROFILE", Vector("Ada Lovelace"))
    val t    = StubMessages(r => if r.stage == "planner" then reply(plan) else reply("{}"))
    val time = FakeTime(1794998205881L)
    val l    = llm(t, time)
    val wf   = workflow(
      Reads(),
      LlmQueryPlanner(l, prompts, cfg),
      LlmAnswerSynthesizer(l, prompts, cfg, blocks, 20),
      Sink(),
      time,
      calls = () => l.records
    )
    val q = "What is the collaboration profile of Ada Lovelace in 2015-2026?"
    assert(wf.answer(q, "session-1", "2026-11-23T06:00:00Z").isRight)
    val byStage = t.requests.groupBy(_.stage).view.mapValues(_.map(_.maxTokens).distinct).toMap
    assertEquals(byStage.get("planner"), Some(Vector(600)))
    assertEquals(byStage.get("synthesis"), Some(Vector(4096)))
    val synth = t.requests.find(_.stage == "synthesis").get
    val body  = ujson.read(MessagesCodec.anthropicBody(cfg.llm.modelId, synth))
    assertEquals(body("max_tokens").num, 4096.0)
    assertEquals(body("thinking")("type").str, "disabled")
  }

  test("a synthesis reply cut at 4096 tokens still abstains with OUTPUT_LIMIT_REACHED, unretried") {
    import RuntimeFixture.*
    val cut  = Right(LlmReply("{\"claims\": [", Some("max_tokens"), Some(LlmUsage(9000, 4096))))
    val plan = planJson("RESEARCHER_PROFILE", Vector("Ada Lovelace"))
    val t    = StubMessages(r => if r.stage == "planner" then reply(plan) else cut)
    val time = FakeTime(1794998205881L)
    val l    = llm(t, time)
    val wf   = workflow(
      Reads(),
      LlmQueryPlanner(l, prompts, cfg),
      LlmAnswerSynthesizer(l, prompts, cfg, blocks, 20),
      Sink(),
      time,
      calls = () => l.records
    )
    val q = "What is the collaboration profile of Ada Lovelace in 2015-2026?"
    val r = wf.answer(q, "session-1", "2026-11-23T06:00:00Z").toOption.get
    assertEquals(r.abstention.map(_.code), Some("OUTPUT_LIMIT_REACHED"))
    assert(r.answer.summary.contains("output limit was reached"), r.answer.summary)
    assertEquals(t.requests.map(_.stage), Vector("planner", "synthesis"))
    assertEquals(t.requests.last.maxTokens, 4096)
    assertEquals(l.records.last.outcome, "incomplete reply (stop reason max_tokens)")
    assertEquals(l.records.last.outputTokens, Some(4096L))
  }

  test(
    "a 4096-token synthesis attempt reserves its worst case and fits the per-run and process caps"
  ) {
    val l = llm(StubMessages(_ => reply("{}")), FakeTime(0))
    // 40000 estimated input tokens: above the evidence token budget (24000) plus prompt and question
    val input  = 40000
    val req    = LlmRequest("synthesis", "s" * (input - 1), "u", cfg.llm.synthesisMaxTokens)
    val worst  = l.worstCaseUsd(req)
    val mtok   = BigDecimal(1000000)
    val expect = BigDecimal(input) * cfg.llm.inputUsdPerMtok / mtok +
      BigDecimal(4096) * cfg.llm.outputUsdPerMtok / mtok
    assertEquals(worst, expect)
    assertEquals(worst, BigDecimal("0.006048"))
    // every synthesis attempt of one query: output attempts x transport attempts
    val attempts = cfg.llm.maxOutputAttempts * cfg.llm.maxTransportAttempts
    val planner  = l.worstCaseUsd(LlmRequest("planner", "p" * 9999, "q", cfg.llm.plannerMaxTokens))
    val perQuery = (worst + planner) * attempts
    assert(perQuery <= cfg.llm.budgetUsdPerRun, perQuery)
    assert(perQuery < cfg.llm.maxTotalUsdPerProcess, perQuery)
  }
