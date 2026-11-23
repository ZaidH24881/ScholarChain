# Work orders 39 and 40 (rag-engineer F5 fix; code-reviewer APPROVE), recorded by the orchestrator

## Change (work order 39)
- modules/rag/src/main/resources/scholarchain-rag.conf: `synthesis-max-tokens` 1500 -> 4096 (the validation ceiling, RuntimeConfig.scala:395). `planner-max-tokens` stays 600: Phase 9 run 4 planner replies were 125-143 tokens. Comments cite the reasons.
- The route is the packaged default, because no rag env binding exists (RuntimeConfig.load reads only the packaged resource and an optional file). It is also the Phase 9 carry-over (phase-09/human-gate.md:36-37).
- Thinking stays disabled (Llm.scala:89-94).
- New modules/rag/src/test/scala/scholarchain/rag/RuntimeOutputCapSuite.scala, 4 tests:
  - the packaged caps (fails on 1500);
  - the wire max_tokens, with thinking disabled;
  - a reply cut at 4096 still abstains OUTPUT_LIMIT_REACHED, unretried;
  - the worst-case reservation of $0.006048 per synthesis attempt.
- The existing RuntimeLlmSuite.scala:162 still passes.
- `sbt rag/test` 170/170; rag/scalafmtCheckAll passes.

## Budget
- **Timeout fit:** 10000 + 30000 = 40000 ≤ 45000, unchanged.
- **Duration at 4096 tokens:** unmeasured; at most about 23 s, scaled from Stage D's 8522 ms at 1500. Over the 15 s synchronous deadline, so the answer takes the typed 504 DEADLINE_EXCEEDED plus job polling (QueryService.scala:243-278; smoke-test.sh:700-713, 12 × 5 s). API Gateway's timeout is 29000 ms.
- **Spend:** the worst case per query is $0.0441, under $0.50 per run and $2.00 per process. Verification makes no LLM call.

## Review (work order 40)
APPROVE. Minor findings, carried to Phase 15 (rag-engineer):
- P14-H-1: the BenchmarkMain cost estimate now assumes 4096 output tokens (+$0.0013 per question).
- P14-H-2: the 40000 input-token bound in the test is an assumption.

## Risks carried
- A job can outlive the 75 s smoke poll window on repeated transport timeouts (up to about 93 s; existing behaviour, no whole-workflow deadline). Phase 15 item for service-engineer and rag-engineer.
- A slow provider reply near the 30 s request timeout could time out and retry.
- Stage D still needs ANSWERED: an abstention fails the smoke, which is the correct behaviour.

Refusal: row 49.
