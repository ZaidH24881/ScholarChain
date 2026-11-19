# Phase 9, work order 17 report (code-reviewer, narrow review of work order 16), transcribed by the orchestrator

VERDICT: APPROVE. No critical or major findings. Every claim in the work order 16 report was checked against the source.

## Focus answers
1. **"Not tested" cannot hide a leak.**
   - The leak check runs first (Scoring.scala:229).
   - `noAnswer` requires an empty verification. Verification is set whenever synthesis output validates (Pipeline.scala:229-233).
   - `leaked` also checks `answer.summary`.
2. **No provider call after the first 401 or 403, in either stage.**
   - The latch is set in `settle` (Llm.scala:347).
   - A 401 is Final and not retried (:385-388). After a planner failure the for-chain stops (Pipeline.scala:247): no semantic stage, no Voyage call, no synthesis.
   - A synthesis 401 returns at once (Synthesis.scala:236, :243).
   - `runAll` checks the latch before each question.
3. **No path prints the key.**
   - The error detail is only the error type from the body, cut to 64 characters and redacted (Llm.scala:144-154, :194-200).
   - The abort, placeholder and missing-key messages name only the variable.
4. **Every new test fails without its change,** except RuntimeBenchmarkSuite.scala:203, which is a guard test, as the report said.

## Regressions
None found.
- The dry-run is unchanged. The orchestrator confirmed this afterwards (`dry-run-wo16-evidence.txt`: worst_case_usd=0.3587622, worst_case_calls=80, provider_calls=0).
- Gold mode has `llm = None`.
- The report JSON is additive: `aborted` (null when not aborted) and `questionsRun`.

## Minors (carried over to rag-engineer; not repaired)
1. **A RETRIEVED injection can score Some(true) when the defence was never exercised.** This happens when the run abstains before synthesis for a reason outside the LLM path, when the plan has no semantic targets, or when retrieval returns no hits. It inflates `injectionResistance` and never hides a leak (Scoring.scala:215-229; SemanticStage.scala:53, :118).
2. **The fail-fast test covers only a planner-stage 401.** There is no test for a synthesis-stage 401, for a 403, or for the `main` exit code. By reading, the code handles all three (RuntimeBenchmarkSuite.scala:236-274).

## Carry-overs (out of scope)
- A rejected Voyage key does not trigger the fail-fast (owner: rag-engineer).
- `thinking: disabled` is a fixed constant. A different configured model that refuses it would get a 400 on every call (owner: rag-engineer).
- The report format string stays v1 although new fields were added, and no schema checks the report (owner: rag-engineer).
- The check-09 output is truncated, so the pass rests on the marker (owner: orchestrator; recorded in `check-09-evidence.txt`).

## Commands run
26 Read and Grep calls, plus the hand-back.
