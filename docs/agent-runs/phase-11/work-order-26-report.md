# Phase 11, work order 26 report (rag-engineer): rulings 6, 9 and 10. Archived and summarized by the orchestrator, 2026-11-20. Results are as the agent reported them.

STATUS: BLOCKED-ON (orchestrator: full sbt check pending). No refusals. Nothing under tests/** changed.
OWNER: rag-engineer

## Ruling 6: process-wide LLM cap
- New `SpendCap.scala` (`ProcessSpendCap`, `SpendReservation`) and key `llm.max-total-usd-per-process = "2.00"`, validated to (0, 25] and required.
- `BudgetedLlm` reserves the worst case against the process cap before each attempt, after the per-run checks, and settles the actual cost afterwards. A `finally` settles at the worst case if an attempt ends abnormally.
- At the cap: `LlmFailure.ProcessBudget`, then `AbstainReason.LlmBudgetExhausted` (`LLM_BUDGET_EXHAUSTED`). No transport call is made, and one log line with fixed keys is written: no secrets, question or prompt.
- Query embeddings are not metered (`QueryVectorSource.Disabled`), so ruling 6's "if metered" clause excludes them.
- API for WO 27: `ProcessSpendCap.processWide(cfg.llm, log)` creates the one shared instance and returns Left if a different cap was already set. `of(...)` gives an unshared instance, and `processDefault` is the shared one. `BudgetedLlm` gets a new last parameter `processCap`, defaulting to `processDefault`.

## Ruling 10 fit condition (I-1)
`llm.request-timeout-ms` drops from 60000 to 30000, bounded to [1, 300000]. It passes `requestPathFitErrors` with every core default. `RuntimeConfig.RequestTimeoutKey` is exposed.

## Ruling 9
- (a) `local-runtime.aws-region` is now `us-east-2`. No `us-east-1` remains in rag or prompts.
- (b) B04b-4: `PlanRules.limitBound` sets a per-operation bound (path, neighbour, rank, coauthor). GraphStages applies `lowered` everywhere, so a bound can be lowered but never raised. An exhaustive configuration check shows no valid configuration exceeds `max-lookups-per-call`.

## Ruling 4 in rag: fail closed
- `CollaborationWorkflow.run` returns `Either[WorkflowFailure, WorkflowResult]`, where `WorkflowFailure` is `NotServed(StorageError)` or `Failed(StorageError)`, with `failClosedCode`.
- A store that does not serve an agreed COMPLETE run gives `NotServed`, never a partial answer. This applies at the start, in any stage read, in the semantic stage, and at re-checks before bundling and before answering.
- `answer` keeps its old signature; its Left text now starts with the code. `RuntimeReads.servingRun` and `ServingRun.agreed` were added.

## Fixtures
`RagTestSupport.RunFixture.exportOf` builds v3.1 manifests (`StoreCounts(0, 0, vectorRows)`). This fixed the 8 check-17 failures. `RuntimeTestSupport.llm` gives each test client its own cap.

## Tests
New `RuntimeSpendCapSuite` (9 tests):
- the key and the timeout fit;
- region;
- exact admission;
- idempotent settle;
- 8 threads × 200 queries admit exactly 25 under a cap of 25.5 × the worst case, with no leftover reservations;
- workflow at the cap makes 0 transport requests, writes one clean log line, and records the abstention in the audit;
- `processWide` is a single instance.

New `RuntimeBoundsServingSuite` (8 tests): B04b-4 planner, stages and configuration, plus fail-closed starts, mid-stage and pointer-move cases, and `ServingRun.agreed`.

The agent argued from the old code that each test fails without its change; it did not run them against reverted code.

## Narrow results
- `rag/test`: 155 of 155 passed, after formatting.
- Adversarial RagModelOutput and RagRetrieval: 33 of 33 passed.
- `services/test`: 80 of 80 passed.
- `scalafmtCheckAll`: success, after `rag/scalafmtAll`.

## Risks
- If services loads a cap override after the default cap has been created, `processWide` returns Left. WO 27 must call `processWide` first.
- The cap bound assumes worst-case estimates are at least the actual cost.
- `run` changes a mid-question fail-closed case from a 200 RETRIEVAL_FAILED to Left. WO 27 must switch to `run`.
- The overlap check in the concurrency test depends on timing.
