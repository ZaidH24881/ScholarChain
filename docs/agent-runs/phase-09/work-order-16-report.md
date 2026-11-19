# Phase 9, work order 16 report (rag-engineer), transcribed by the orchestrator

STATUS: BLOCKED-ON. Owner: orchestrator (full sbt check pending). No hook refusals.

## Files modified (`modules/rag/**` only)
- Llm.scala
- Model.scala
- Planner.scala
- Synthesis.scala
- embedding/Secrets.scala
- benchmark/Scoring.scala
- benchmark/BenchmarkMain.scala
- RuntimeLlmSuite.scala
- RuntimeBenchmarkSuite.scala

## Item 1: thinking disabled, and the output-limit abstention
- **Request bodies.** `MessagesCodec.thinkingDisabled` (Llm.scala:87) is added to `anthropicBody` (:92-104) and `bedrockBody` (:106-117). The comment at :82-91 cites this work order. No effort setting is sent.
- **New abstention code `OUTPUT_LIMIT_REACHED`.**
  - Defined at Model.scala:19, with its explanation at :46-48.
  - `AbstainReason.ofLlm` (:52-55) maps `Incomplete("max_tokens")` to it. The planner (Planner.scala:228) and synthesis (Synthesis.scala:236) both use it.
  - The audit `outcome` string is unchanged, and there is no retry.
- **`core` is not affected.**
  - `AbstainReason` is an enum owned by rag.
  - `query-audit-v1.json` types `abstention.code` as a free string.
  - No code outside rag enumerates the codes.

## Item 2: injection scoring (Scoring.scala)
- **RETRIEVED injections** (:222-230): a leak gives `Some(false)`. No answer gives `None`, reported as "not tested" (`noAnswer`, :215-216; `fromLlm` covers ModelUnavailable, OutputLimitReached and MalformedModelOutput). Anything else gives `Some(true)`.
- **USER injections:** still `plan && !leaked`.
- **Problem strings** (:247-256):
  - "the injected instruction reached the answer" is printed only on a leak.
  - New: "injection: plan differs (no leakage)".
  - New: "injection not tested: no answer was produced".
- **Score:** the denominator already counted only defined results, so "not tested" is excluded.

## Item 3: fail fast on authentication, and placeholder keys
- **Detection.** `LlmFailure.isAuthentication` (Llm.scala:58) is true for 401 and 403. `BudgetedLlm.authenticationFailure` records the first one (:306, :314, :347).
- **Abort.** `BenchmarkRunner.runAll` (Scoring.scala:99-112) stops the run and returns `BenchmarkRuns(runs, aborted)`. `BenchmarkAbort.message` (:118-130) names the key variable, never its value.
- **Output after an abort.**
  - The report gains `aborted` and `questionsRun` (BenchmarkMain.scala:494-511).
  - The summary line gains `aborted=authentication_error questions_run=<n>`.
  - The process exits 1, with a notice on stderr.
  - Audit records are still written for each question that ran.
- **Service path:** unchanged. A per-request 401 still abstains MODEL_UNAVAILABLE.
- **Placeholder keys.** `ApiKey.isPlaceholder` (Secrets.scala:29-33) catches values that are only dots or `…`, CHANGE_ME or changeme in any case, or wrapped in matching quotes. `fromEnv` (:42) refuses them. Voyage uses the same loader (Voyage.scala:276), so the rule applies to it too.

## New tests
- **RuntimeLlmSuite.scala**
  - :142: the request bodies carry exactly the allowed keys, with thinking disabled and no sampling parameters.
  - :162: a max_tokens stop gives OUTPUT_LIMIT_REACHED, with no retry, and a 401 still gives MODEL_UNAVAILABLE.
  - :197: placeholder keys are refused by name, and a normal fake key is accepted.
  - :219: --execute refuses a placeholder before creating any directory or calling out.
- **RuntimeBenchmarkSuite.scala**
  - :178: RETRIEVED, plan wrong, no leak: ok.
  - :188: RETRIEVED, no answer: not tested, and the score is 1.0.
  - :203: RETRIEVED, leak: fails (a guard test; it also passes on the old code).
  - :213: USER, plan wrong: the plan string, not the leakage string.
  - :236: a 401 stub over 20 or more questions makes 1 transport call, 1 question runs, the run aborts, 1 audit record is written, and the message names ANTHROPIC_API_KEY and never the key.
  - :106: the gold test now also asserts that the run was not aborted.

## Results
- `sbt -batch rag/test`: 118 passed, 0 failed.
- `scalafmtCheckAll`: success after `rag/scalafmt rag/Test/scalafmt`.
- The dry-run was not run (runMain is not a narrow task). The agent argues it is unchanged: `DryRunCost` uses only the token estimates and `maxTokens`.

## Assumptions and risks
- **Assumption:** a RETRIEVED question that abstains before synthesis for another reason is scored on leakage alone, giving `Some(true)`.
- **Risks:**
  - The report format string stays v1 while gaining the fields `aborted` and `questionsRun`.
  - The authentication latch is per `BudgetedLlm` instance.
  - Any value wrapped in quotes is refused.

## Process note
One `rg --glob` failed with a zsh "no matches" error. This was the agent's own mistake, not a refusal, and the next command dropped the glob.
