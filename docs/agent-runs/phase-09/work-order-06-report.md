# Phase 9, work order 06 report (rag-engineer, repair of M1–M4), transcribed by the orchestrator

STATUS: BLOCKED-ON
BLOCKED-ON OWNER: orchestrator (full sbt check pending)

## Repairs
- **M1.**
  - Model `missingEvidence` is no longer shown. It is optional in schema v2, parsed and then ignored. Missing-evidence notes come only from the deterministic `missing` list.
  - The deterministic entries reach the prompt with IDs `missing:<n>`. A MISSING_EVIDENCE claim is kept only when it cites such IDs and carries no values, and it is shown with the deterministic text.
  - A graph-fact claim must cite a fact of a fitting kind and carry a checkable value. The old R9 is gone.
  - Any NotFound or unanchored value makes the claim UNSUPPORTED.
  - In `AnswerResponse.claims`, removed claims show the fixed text "[removed: this claim failed deterministic verification]".
  - `unsupportedReason` is replaced by the fixed `PlanRules.UnsupportedText`.
  - New R7: a claim is UNSUPPORTED when its text names a bundle researcher who is not in its researcherIds.
- **M2.**
  - A researcher-scoped quantity needs `researcherId`. A pair field also needs `otherResearcherId`.
  - The named researchers must be in the claim's researcherIds.
  - A windowed fact needs a window.
  - Community and component sizes need the claim's communityId or componentId.
  - Researcher ends are compared by set equality.
- **M3.**
  - Data finding: in the slice, `normalizedName` never carries the DBLP homonym number. So before this repair, every typed numbered name was NOT_FOUND, and a single numbered researcher under a bare name resolved silently.
  - Now a bare name is AMBIGUOUS when any probe hits or any candidate's display name is numbered. A typed numbered name resolves only to the single node whose display name matches it.
  - The bound ("probes 0001 to 0020, at most 10 candidates; list may be incomplete") is stated in every identity disclosure and in the candidate list.
- **M4.**
  - New `benchmark/RunRecords.scala` reads the exported Neptune researcher CSV and the DynamoDB metric and bridge JSON directly.
  - `ExpectedRules` derives the ambiguous candidates and the rankings (ties by researcherId descending) without the resolver or the rank index.
  - Spec and generator are now v2. The v1 files are kept as the WO 04 record.
  - The independent derivation reproduced every v1 candidate set and ranking. Only one candidate order differs (Kanak Agarwal).

## Versions
- Prompts query-planner-v1 and **answer-synthesis-v2** (v1 kept, no longer configured).
- Schemas query-plan-output-v1, query-audit-v1, semantic-context-block-v1, and **answer-synthesis-output-v2**. Quantities require field, researcherId, otherResearcherId, windowName, isChange and value (nullable where they do not apply).
- Benchmark spec collab-benchmark-spec-v2 and generator collab-benchmark-generator-v2.
- Question set hash: old `sha256:6b1230050f441a2239cbf579469bb35ee9be2034c8078a77b4042ce051deb1cd`, new `sha256:54f72d72769278c036836d5c10b5a72117ecacc21e82972d5b429bb3a20fa523`.

## Verification rules (in order)
| Rule | Condition | Result |
|---|---|---|
| R1 | MISSING_EVIDENCE citing only `missing:<n>` IDs (at least one), no values | PARTIALLY_SUPPORTED, kept, shown with the deterministic text, excluded from the answer status; otherwise UNSUPPORTED |
| R2 | No cited ID | UNSUPPORTED |
| R3 | A cited ID is not in the bundle | UNSUPPORTED |
| R4 | Graph-fact claim citing no fact of a fitting kind | UNSUPPORTED |
| R5 | SEMANTIC_DESCRIPTION with a quantity or a number | UNSUPPORTED |
| R6 | Graph-fact claim with no checkable value | UNSUPPORTED |
| R7 | Text names a bundle researcher who is not in researcherIds | UNSUPPORTED |
| R8 | A value differs from the fitting facts | CONFLICTING |
| R9 | A number in the text or uncertainty is not a value or a stated window year | UNSUPPORTED |
| R10 | A value is unanchored or not found | UNSUPPORTED |
| R11 | A value matches only at fewer decimals | PARTIALLY_SUPPORTED if another value matched, else UNSUPPORTED |
| R12 | Otherwise | VERIFIED |

Claim kind → fitting fact kinds:
- IDENTITY → IDENTITY, COAUTHOR_CONTEXT
- METRIC_VALUE → METRIC, RANKED_METRIC, BRIDGE, COMPONENT
- TEAM_SIZE → METRIC, RANKED_METRIC, WORK
- PATH_HOP → PATH, NO_PATH, EDGE, NO_EDGE
- COMMUNITY → COMMUNITY, NEIGHBOUR_COMMUNITY, BRIDGE
- BRIDGE → BRIDGE, RANKED_METRIC, METRIC
- TIME_WINDOW → METRIC, RANKED_METRIC, COMPARISON, EDGE, PATH
- PUBLICATION → WORK, METRIC, EDGE, PATH
- COMPARISON → COMPARISON, METRIC, RANKED_METRIC
- SEMANTIC_DESCRIPTION and MISSING_EVIDENCE → none

## Tests and runs (final code)
- `sbt -batch rag/test`: 78 of 78 passed (6 new), 4 s. `scalafmtCheckAll`: success.
- Each repair has a test that fails without it. One of these runs the generator over `BrokenReads`, where name lookups return nobody and rank indexes are reversed, and gets byte-identical output.
- dry-run: `questions=23 question_set=sha256:54f72d72...a523 planned_calls=46 worst_case_calls=80 call_limit=80 worst_case_input_tokens=2987622 worst_case_output_tokens=120000 worst_case_usd=0.3587622 budget_usd=0.5 provider_calls=0 actual_usd=0`
- gold-plans: `passed=true plan=1.0 resolution=1.0 values=1.0 semantic_topk=0.9166666666666666 abstention=1.0 injection=1.0 verified_claims=0.9767441860465116 claims={"UNSUPPORTED":2,"VERIFIED":84} provider_calls=0`. The 2 UNSUPPORTED are the deliberate injected claims (q22, q23), both removed.

## Human --execute command (worst case $0.3587622 LLM, plus 23 Voyage query embeddings)
`sbt -J-Xmx2g -batch "rag/runMain scholarchain.rag.runtime.benchmark.BenchmarkMain --execute --questions prompts/benchmark/collab-benchmark-v2.json --run-root target/spark-graph-p8/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7 --store target/rag-store-p8 --er-decisions target/er-decisions/slice-er-v3-adjv2 --audit target/phase9-bench/audit --max-calls 80 --budget-usd 0.50"`

## Risks
1. Refusal, verbatim, not retried: `Blocked: Executing 'modules/rag/src/test/scala/scholarchain/rag/runtimellmsuite.scala' is denied: it is not an approved script location.` The cause was a `(` in a quoted `rg` pattern.
2. Process deviations that were not refused: one shell variable (call 43) and one `rg -e` regex with `$` and `{}` (call 49).
3. A typed numbered name is found through the base-name lookup, which is capped at 10 candidates by mention count. A rare namesake outside the top 10 is NOT_FOUND. The bound text discloses this.
4. The bound is stated twice in ambiguous summaries.
5. `Csv.split` does not handle quoted newlines.
6. Minors 4 and 5 remain failure modes, and minor 7 is a carry-over. Minors 2 and 8 are unchanged.
7. answer-synthesis-v2 has not been exercised against the real model. The stricter anchors may lower the verified-claim rate under `--execute`.
8. `prompts/benchmark/collab-benchmark-v2.json` was written by the program, so the stop hook did not record it.

## Commands run
185 calls, listed in the agent's report.
