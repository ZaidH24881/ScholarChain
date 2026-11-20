# Phase 11, work order 37 report (rag-engineer): B35b-5, vector search pinned to the agreed run. Archived and summarized by the orchestrator, 2026-11-20. Results are as reported by the agent.

STATUS: BLOCKED-ON (orchestrator: full sbt check pending). No refusals. tests/** was not touched.
OWNER: rag-engineer

## Change
- **`Reads.scala`.** New trait method `RuntimeReads.searchVectorsInRun(runId, kind, vector, topK, filter)`. By default it delegates to `searchVectors`, so the single-store fakes in tests/** and the services test support still compile. `LocalRuntimeReads`, the production port, overrides it to call `rt.vectorSearch.searchInRun(...)`.
- **`SemanticStage.scala`.** `run(question, d, ids, runId)` now searches each index through `searchVectorsInRun(runId, ...)`. The unpinned call was removed. Fail-closed handling is unchanged.
- **`Pipeline.scala`.** Passes the run resolved by `servingRun` to the stage.
- **`RuntimeStagesSuite.scala`.** The call site is updated for the new parameter.

## Behaviour
If an index serves another run, `searchInRun` returns `RunMismatch` before any query is made. The stage then records `failClosed`, and the workflow returns `WorkflowFailure.NotServed`, which surfaces as 503 RUN_MISMATCH. Context from R2 never reaches a bundle or a model.

## Tests
New `RuntimeVectorRunSuite.scala` (2 tests). Graph and DynamoDB are on R1. The vectors live in a real storage `VectorSearch` over `InMemoryVectorStore`, with the pointers and states COMPLETE on R2.
- **Stage test.** An unpinned search returns R2 hits. A search pinned to R1 returns no items and `RUN_MISMATCH`. A search pinned to R2 returns the R2 items.
- **Workflow test.** `NotServed RUN_MISMATCH`. Only the planner LLM call is made, with no synthesis. No bundle is stored. The recorded answer has run R1 and no claims.
- **Revert proof.** With the unpinned call restored, both tests failed: the R1 question received R2 items, and `Right(WorkflowResult)` came back after synthesis.

## Results
| Run | Result |
|---|---|
| `rag/test` | 157/157 |
| Adversarial RagRetrieval + ServingRun | 26/26 |
| `services/test` | 94/94 (the known UT000002 stderr trace was logged) |
| `scalafmtCheckAll` | success, after `rag/Test/scalafmt` |

## Risks
- `LocalRuntimeReads` itself is not driven by a test. Its constructor needs a Spark run on disk. The one-line override is covered by compilation and review only.
- A future `RuntimeReads` implementation that does not override `searchVectorsInRun` silently falls back to the unpinned search. Making the method abstract would need edits in tests/** and the services test support. This is CARRIED (`carry-forward.md`, WO37-R1).
