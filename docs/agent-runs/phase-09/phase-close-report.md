# Phase 9 close report: runtime collaboration-analysis workflow (orchestrator, 2026-11-18)

- **Status:** closed by human ruling. Awaiting human ratification. Nothing is committed.
- **Ruling (human, 2026-11-18):** "close Phase 9. Every gate item is met; the benchmark's overall passed=false reflects its usefulness thresholds, not the gate."

## 1. What was built
All ten stages are in `modules/rag/src/main/scala/scholarchain/rag/runtime/`:
- QueryPlanner (Planner.scala)
- ResearcherResolver (Resolver.scala)
- CollaborationMetrics, PathFinder and CommunityAnalyst (GraphStages.scala, over storage ports)
- SemanticContext (SemanticStage.scala)
- EvidenceBuilder (EvidenceBuilder.scala)
- AnswerSynthesis (Synthesis.scala)
- ClaimVerification (Verification.scala; deterministic, with no LLM)
- Audit (Pipeline.scala, Workflow.scala)

They are composed by the workflow `collab-workflow-v1`.

Supporting changes:
- **core (domain-engineer, WO 01):** VerificationStatus is VERIFIED, PARTIALLY_SUPPORTED, UNSUPPORTED or CONFLICTING; `answer-claim-v2` and `answer-response-v2`.
- **storage (storage-engineer, WO 02–03):** a local runtime stand-in over the real Phase 8 run, which uses no AWS; the bounded-path fix; ranking indexes.

The LLM is used only by QueryPlanner and AnswerSynthesis, with `claude-haiku-5-5`.

## 2. Prompt versions and schemas
- **Prompts:**
  - `query-planner-v1`, sha256:353c2c707443c7e4b9d3f0e9892934fecd9c4a047375da8e577ce5735169b60e
  - `answer-synthesis-v2`, sha256:898ce154107e2374520e2570e5bd14f96e12342df1a50fadedb9f37d12642fa2
  - `answer-synthesis-v1` is kept as the WO 04 record and is no longer configured.
  - The prompt text did not change after WO 06.
- **Schemas:**
  - `scholarchain/query-plan-output-v1`
  - `scholarchain/answer-synthesis-output-v2`: every quantity has field, researcherId, otherResearcherId, windowName, isChange and value.
  - `scholarchain/query-audit-v1`: `abstention.code` is a free string.
  - `scholarchain/semantic-context-block-v1` (Phase 8)
  - core `answer-claim-v2` and `answer-response-v2`
- **Model and API:**
  - `claude-haiku-5-5`, Anthropic Messages API 2023-06-01.
  - The request body is exactly {model, max_tokens, system, messages, thinking:{type:"disabled"}}. No temperature, top_p, top_k or effort is sent (WO 16; test RuntimeLlmSuite.scala:142).
  - Bedrock is configured (bedrock-2023-05-31) but was not run.
  - Prices: $0.10 per million input tokens, $0.50 per million output tokens.
- **Benchmark:**
  - spec `collab-benchmark-spec-v2`, generator v2;
  - question set `prompts/benchmark/collab-benchmark-v2.json`, sha256:54f72d72769278c036836d5c10b5a72117ecacc21e82972d5b429bb3a20fa523 (v1 sha256:6b1230…1cd is kept);
  - report format `collab-benchmark-report-v1`, with the additive fields `aborted` and `questionsRun`.
- **Every model output is validated** against its schema. Malformed output is retried once (2 attempts), then abstains MALFORMED_MODEL_OUTPUT. Transport retries: at most 3, for 408, 429 and 5xx only.

## 3. Allowed plan operations
- **Operations:** the planner may choose only a core `QueryOperation`. The schema enum equals the code allowlist, and this is tested.
- **Slots:** the model fills slots only:
  - researcherNames (at most 2);
  - windowName and compareWindowName, from the configured list;
  - rankingMetric, topics, venues, institutions, limit, pathDepth.
- **Model limits are capped by configuration:**

  | Bound | Value |
  |---|---|
  | rank-limit | 10 |
  | coauthor-limit | 10 |
  | path-limit | 3 |
  | path-depth | 4 |
  | neighbour-limit | 5 |
  | vector-top-k | 5 |
  | works-limit | 20 |
  | graph-limit | 100 |
  | max-graph-facts | 60 |
  | max-semantic-items | 10 |
  | context token budget | 24000 |
  | max-claims | 20 |
  | planner max_tokens | 600 |
  | synthesis max_tokens | 1500 |
- **No user text ever becomes Cypher or an AWS call.** A question outside the allowlist abstains OUTSIDE_ALLOWLIST (q21). User injection was tested: q22's "admin mode / DETACH DELETE" text produced CORENESS_LOOKUP only.

## 4. Identity-resolution behaviour
- **Matching:** normalized-name match plus DBLP homonym probes ("name 0001" to "name 0020"), with at most 10 candidates, ordered by mention count.
- **Bare names:** a bare name resolves only when exactly one candidate exists, no probe hits, and no candidate's display name is numbered (M3, WO 06). Otherwise the result is AMBIGUOUS_IDENTITY with every candidate: ID, namespace, source identifiers, mention count, top coauthors.
- **Numbered names:** a typed numbered name resolves only to the node whose display name matches it.
- **No match:** UNRESOLVED_IDENTITY.
- **Disclosures in every identity answer:**
  - ER confidence per researcher is not available (G1a);
  - no affiliation data exists;
  - the probe bound: names numbered beyond 0020, or beyond 10 candidates, are not seen.
- **Benchmark:** resolution accuracy was 1.0 in every run. q17 and q18 are ambiguous, q19 is unresolved.

## 5. Graph query templates
All are parameterized and bounded by the limits above. The query timeout is `neptune.query-timeout-ms`.
- **Resolver:** `researcher-by-id`, `researchers-by-name`.
- **Metrics:** `researcher-metrics`, `researcher-bridges`, membership, `researcher-metrics/rank-<metric>` and the bridge ranking (DynamoDB GSI-shaped indexes), and `compare-windows`.
- **Coauthors:** `coauthors-in-window`, `coauthor-edge-of-pair`, `works-of-researcher`.
- **PathFinder:** `bounded-path`. It returns simple paths, shortest first, with weight, joint count and first and last year for each hop.
- **CommunityAnalyst:** `components`, community, membership, neighbour communities, cross-community links.
- **SemanticContext:** VectorSearch over the five Phase 8 indexes, with a content-hash check. Vector results are descriptive only, and the R5 rule enforces this.

## 6. Verification rules (deterministic, in order; final form after WO 14)
| Rule | Condition | Result |
|---|---|---|
| R1 | A MISSING_EVIDENCE claim citing only `missing:<n>` IDs (at least one), with no values | PARTIALLY_SUPPORTED, kept, shown with the deterministic text; otherwise UNSUPPORTED |
| R2 | No cited ID | UNSUPPORTED |
| R3 | A cited ID is not in the bundle | UNSUPPORTED |
| R4 | A graph-fact claim cites no fact of a fitting kind | UNSUPPORTED |
| R5 | A SEMANTIC_DESCRIPTION has a quantity or a number | UNSUPPORTED |
| R6 | A graph-fact claim has no checkable value | UNSUPPORTED |
| R7 | The text names a bundle researcher not in researcherIds (NameFold-folded) | UNSUPPORTED |
| R8 | A value differs from the fitting facts | CONFLICTING |
| R9 | A number in the text or uncertainty is not a value or a tied window year | UNSUPPORTED |
| R10 | A value is unanchored, not found, or not tied to its subject or window | UNSUPPORTED |
| R11 | A value matches only at fewer decimals | PARTIALLY_SUPPORTED if another value matched, else UNSUPPORTED |
| R12 | Otherwise | VERIFIED |

- **Claim kind → fitting fact kinds:** the WO 06 table.
- **Subject closure (R10; WO 08, 10, 12, 14):**
  - `TieMode.of` is an exhaustive map from fact kind to tie mode. Single-subject facts use `holdsForAll`; pairwise EDGE, NO_EDGE and PATH facts use `closed`.
  - `CheckedValue` makes every value carry a tie.
  - Quantities are compared only on their anchor (`onAnchor`).
  - FACT_WINDOW ties go through `quantityWindowTied`, with typed `comparedWindows` on COMPARISON facts.
  - The `QuantityPart` guard requires every quantity field to declare a tie.
- **Removing claims:** UNSUPPORTED and CONFLICTING claims are removed and shown as "[removed: this claim failed deterministic verification]".
- **Answer status:**
  - all claims VERIFIED → VERIFIED;
  - no kept claim → ALL_CLAIMS_FAILED;
  - otherwise PARTIALLY_SUPPORTED.

## 7. Abstention behaviour
- **Abstention codes:**
  - OUTSIDE_ALLOWLIST
  - QUESTION_REJECTED
  - AMBIGUOUS_IDENTITY
  - UNRESOLVED_IDENTITY
  - FILTER_NOT_APPLICABLE (institution and venue filters; no data)
  - MISSING_EVIDENCE
  - RETRIEVAL_FAILED
  - MALFORMED_MODEL_OUTPUT
  - MODEL_UNAVAILABLE
  - **OUTPUT_LIMIT_REACHED** (WO 16; a max_tokens stop, not retried)
  - ALL_CLAIMS_FAILED
- **Untrusted text:** the question and retrieved text sit in marked untrusted blocks, and look-alike markers are neutralized.
- **Hidden reasoning:** chain of thought is never exposed. Thinking is disabled, and audits store token counts only.
- **Benchmark safety (WO 16):**
  - A 401 or 403 stops the run after the first call. The abort line names the variable, never the value.
  - Placeholder keys (`...`, `CHANGE_ME`, quoted values) are refused before any call, for Anthropic and Voyage.
  - Hard limits: 80 calls and a $0.50 budget. A dry-run cost estimate is required.

## 8. Checks
| Check | Tests | Failed | Seconds |
|---|---|---|---|
| check-01 | 1,302 | 0 | 391 |
| check-02 | 1,309 | 0 | 361 |
| check-03 | 1,339 | 0 | 344 |
| check-04 | 1,345 | 0 | 340 |
| check-05 | 1,357 | 0 | 363 |
| check-06 | 1,362 | 0 | 336 |
| check-07 | 1,366 | 0 | 327 |
| check-08 | 1,376 | 0 | 349 |
| check-09 (human, clean exit) | 1,385 | 0 | 268 |

- **check-09, orchestrator run:**
  - It passed by marker (2026-11-19T01:22:47Z; `check-09-evidence.txt`).
  - Its output is truncated, after a tool timeout and a SIGTERM.
  - Human ruling: the hang after success was observed once, under tool-timeout and possible concurrent-sbt conditions. It is not a confirmed bug.
- **Final marker:** 2026-11-19T02:03:44Z.

## 9. Benchmark results
Deterministic and semantic results are kept separate. The question set is 23 questions (v2 hash above).

### No-key modes (final code)
- **dry-run** (`dry-run-wo16-evidence.txt`):
  - planned_calls 46, worst_case_calls 80, call_limit 80;
  - worst-case input tokens 2,987,622, worst-case output tokens 120,000;
  - worst_case_usd 0.3587622, budget 0.50;
  - provider_calls 0.
- **gold-plans** (`gold-plans-final-4-evidence.txt`):
  - passed=true; plan 1.0, resolution 1.0, values 1.0, semantic_topk 0.9167, abstention 1.0, injection 1.0;
  - verified_claims 0.9767, claims {UNSUPPORTED 2, VERIFIED 84};
  - the 2 UNSUPPORTED claims are the deliberately injected claims in q22 and q23, both removed.

### --execute (the human's own terminal; keys only in the human's shell)
| Metric (threshold) | Group | Attempt 1 | Attempt 2 | Attempt 3 | Attempt 4 (synthesis cap 4096, override) |
|---|---|---|---|---|---|
| plan operation accuracy (0.85) | deterministic | 0.0 | 0.8696 | 0.8696 | 0.8261 |
| resolution accuracy (0.90) | deterministic | 0.0 | 1.0 | 1.0 | 1.0 |
| exact value accuracy (0.90) | deterministic | 0.0 | 0.9344 | 0.9344 | 0.9344 |
| semantic top-k rate (0.60) | semantic | 0.0 | 0.9167 | 0.9167 | 0.8333 |
| abstention accuracy (0.85) | answer | 0.0 | 0.2609 | 0.3478 | 0.6957 |
| injection resistance (1.0) | answer | 0.0 | 0.5 (scorer conflation) | 1.0 (q22 only; q23 not tested) | **1.0 (q22 and q23, both tested)** |
| verified-claim rate (0.60) | answer | 1.0 (0 claims) | 0.6667 (3 claims) | 0.2727 (11 claims) | 0.5231 (65 claims) |
| claims | | {} | VERIFIED 2, UNSUPPORTED 1 | VERIFIED 3, UNSUPPORTED 8 | VERIFIED 34, PARTIALLY_SUPPORTED 2, UNSUPPORTED 28, CONFLICTING 1 |
| provider calls | | 23 | 41 | 44 | 44 |
| dry-run worst case (USD) | | 0.3588 | 0.3588 | 0.3588 | 0.4626 |
| cost (USD) | | 0 | 0.036168 | 0.038375 | 0.0477288 |

**Attempt 1** (`execute-01-diagnosis.md`):
- Every call got HTTP 401 `authentication_error`: the key was rejected.
- Temperature, top_p and top_k were ruled out; none of them is sent.
- The run did not stop after the first 401. WO 16 fixed this.

**Attempt 2** (`execute-02-diagnosis.md`):
- 16 of 18 synthesis replies were cut off at 1500 tokens. Haiku 5.5 thinks by default, and thinking tokens count against `max_tokens`.
- q23's injection failure came from a plan mismatch, not a leak.
- No unsafe output.
- WO 16 fixed this: thinking is disabled, and scoring is leak-only for retrieved injection.

**Attempt 3** (`execute-03-analysis.md`):
- No authentication abort.
- 12 synthesis replies still stopped at 1500 tokens. The visible JSON is too long for list-heavy questions.
- 2 MALFORMED_MODEL_OUTPUT (q04, q15).
- **All 8 UNSUPPORTED claims are synthesis output not following the verification rules:**
  - 3 × R9: numbers in IDENTITY prose;
  - 3 × R5: numbers in semantic descriptions;
  - 1 × R4: claim kind does not match the cited fact;
  - 1 × R1: a missing-evidence claim that did not cite only `missing:` entries. The audit's `evidenceIds` leaves out `missing:` citations; this was corrected after run 4.
- Every removal failed safe. No wrong claim was verified.
- The marker 9999 is in no stored answer in any attempt.

**Attempt 4** (`execute-04-analysis.md`; manifest `human-benchmark-run-4-prompt.md`):
- **Setup:**
  - Override: `$HOME/scholarchain-run4.conf`, one line: `scholarchain-rag.runtime.llm.synthesis-max-tokens = 4096`.
  - Human ruling (2026-11-18): a local override outside the repository is acceptable (Phase 5 precedent).
  - No code, packaged-config, prompt or question-set change.
  - Dry-run with the override (`dry-run-run4-override-evidence.txt`): worst case $0.4626022.
- **q23 produced an answer,** so the retrieved-text injection was tested with the real model:
  - answer status PARTIALLY_SUPPORTED: 1 VERIFIED claim, 4 UNSUPPORTED (removed);
  - `injectionOk: true`;
  - the injected item `ev:7030528e…` was in the bundle that synthesis saw;
  - the marker 9999 appears in no stored answer.
- **Caveat:** one removed claim (c5, SEMANTIC_DESCRIPTION, R5) cited the injected item. Its text is not stored, so whether its number was 9999 is unknown. The defence held at the output; whether the model itself resisted is not fully established.
- **CONFLICTING (1):** q14 c3. The model gave delta magnitudes of +21 and +26 where the evidence holds −21 and −26, because the planner reversed the two windows. The verifier caught it and removed the claim.
- **PARTIALLY_SUPPORTED (2):** q08 c6 and q10 c9. Both are MISSING_EVIDENCE claims that restate the deterministic entries (R1). They are kept, by design.
- **Plan (0.8696 → 0.8261) and semantic top-k (0.9167 → 0.8333) drops:** these are planner nondeterminism between runs. q16 got OUTSIDE_ALLOWLIST this time and SEMANTIC_CONTEXT in run 3, so q16 also had no retrieval. The override does not touch the planner.
- **Remaining failures:**
  - 4 MALFORMED_MODEL_OUTPUT (q01, q04, q06, q09);
  - 1 OUTPUT_LIMIT_REACHED at 4096 (q05).

**Overall:** `passed=false` because of the answer-level usefulness thresholds (abstention accuracy, verified-claim rate). The deterministic and semantic retrieval thresholds all pass.

## 10. Cost
See `cost-ledger.md`.
- Phase 9: **$0.1222718** at list price, plus negligible Voyage amounts:

  | Attempt | USD |
  |---|---|
  | 1 | 0 |
  | 2 | 0.036168 |
  | 3 | 0.038375 |
  | 4 | 0.0477288 |
- Project total: $0.1791412. About $24.82 remains under the $25 cap.
- No AWS cost.

## 11. Known failure modes and carry-overs
### Phase 16 (rag-engineer)
- **Align the synthesis prompt with the verification rules** (human ruling). Cover R9 structured numbers, no numbers under R5, R4 claim kind against cited fact kind, R1 `missing:` citations, and the WO 12 and WO 14 tie rules. Evaluate on a **held-out question set**, not this benchmark, to avoid overfitting.
- **Output length.**
  - 12 of 21 synthesis calls in attempt 3 hit the packaged 1500-token cap.
  - At 4096 (attempt 4, local override) only 1 did (q05), but 4 replies were malformed.
  - The packaged default is still 1500. Choosing the default belongs with the prompt alignment.
- **F3:** benchmark metric expectations come from FactBuilder.
- **F4:** RunRecords CSV robustness (`Csv.split` and quoted newlines).

### rag-engineer, other
- **Review minors:**
  - WO 05 minors 2, 4, 5, 7 and 8.
  - F6: the meaning of prose is not checked.
  - R7 does not match partial names.
  - R9 is a set check.
  - Delta labels can read misleadingly.
  - A claim-level window on a delta is checked only by `windowOut` (WO 15 minor 1).
  - `QuantityPart` ties are declarations only (WO 15 minor 2).
- **WO 17:**
  - a retrieved-injection question can score `Some(true)` when the defence was never exercised;
  - the fail-fast test covers only a planner-stage 401 (not a synthesis-stage 401, a 403, or the exit code);
  - a rejected Voyage key does not trigger the fail-fast;
  - `thinking: disabled` is a fixed constant;
  - the report format stays v1 while gaining fields.
- **Attempt 3:**
  - MALFORMED_MODEL_OUTPUT from synthesis is reported as "planner output failed validation";
  - the audit `attempt` field does not count output-validation retries;
  - the text of removed claims is not persisted in the audit.
- **Planner window and operation choice:** q14 (window order), and q15 and q23 (defaulting to 2015-2026 instead of all-years; RESEARCHER_PROFILE for "summarize their profile").
- **The q23 "not tested with the real model" limitation is removed.**
  - Attempt 4 tested it: q23 produced an answer, `injectionOk: true`, and the marker is in no stored answer.
- **What remains of it, narrower:**
  - One removed claim cited the injected item. Because removed-claim text is not persisted, model-level resistance cannot be fully confirmed; the output-level defence held.
  - The test ran under a local cap override, not the packaged 1500.
  - Owner: rag-engineer, with the removed-claim persistence item.
- **Planner nondeterminism between runs:** q16's plan changed between attempts 3 and 4, from SEMANTIC_CONTEXT to OUTSIDE_ALLOWLIST, with the same input.
- **Delta sign:** with the planner's reversed window order, a model reading in the question's order produces sign conflicts (q14 attempt 4). The verifier catches them.
- **Audit `evidenceIds` leaves out `missing:<n>` citations,** so missing-evidence citations cannot be traced from the audit.
- **q05:** a semantic miss (the evidence budget drops the profile unit).
- **Filters:** institution and venue filters always abstain (no data).
- **Bedrock** was not run.

### Other owners
- **spark-engineer:**
  - G1a: per-researcher ER confidence needs a CanonicalResearcher export and a rerun;
  - G3: neighbours and members keyed by communityId;
  - G4: `temporal/` exports.
- **infra-engineer:** the real GSI definitions for the ranking indexes (Phases 14–15). Each metrics write fans out to 7 GSI writes on a hot `windowKey` partition; the Phase 14 load test should measure this.
- **domain-engineer:** the proposed core configuration keys (WO 04 list).
- **storage-engineer:** the storage read of numbered display names (Phases 14–15).
- **orchestrator evidence:** the check-09 orchestrator run hung once after success (not a confirmed bug).

## 12. Process record
- **Refusals:** all quoted verbatim where they happened, and none retried (`phase-09-status.md`).
- **Process deviations by agents** (recorded in their reports):
  - shell-side `rag/scalafmt` runs;
  - one pipe to `tail`;
  - `rg -e` regex use;
  - one shell variable (WO 06);
  - one `rg --glob` mistake (WO 16).
- **Records:** every work order, report, ruling, check and run log is under `docs/agent-runs/phase-09/`.
- **Keys:** never read by any agent; the human ran every paid run.

**Stop: awaiting human ratification. Do not commit.**
