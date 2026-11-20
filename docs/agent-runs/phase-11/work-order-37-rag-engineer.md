# Phase 11, work order 37: vector search pinned to the agreed run (B35b-5, ruling 3)

Owner: `rag-engineer`, in a fresh context.
Issued by: orchestrator, 2026-11-20. Authority: `human-rulings.md` ruling 3 ("The service serves only the active COMPLETE run id"); `work-order-35ab-reports.md` (B35b-5).
Territory: `modules/rag/**`. Prefer Read, `find` and `ls`. If you use `rg -F`, the fixed string may contain only letters, digits, spaces, `-`, `_` and `.`, and never the word `aws`.

## Defect
`modules/rag/src/main/scala/scholarchain/rag/runtime/Reads.scala:198` calls `vectorSearch.search`. It should call `VectorSearch.searchInRun(runId, …)` with the agreed run. Today a query can combine R2 semantic context with R1 graph facts while readiness reports RUN_MISMATCH.

## Required
- Semantic reads use the run that the workflow already resolved through `servingRun` / `ServingRun.agreed`, by calling `searchInRun`.
- A vector index that serves a different run gives `RunMismatch`, which the workflow treats as `NotServed`. It never mixes runs.
- Add a module feature test: graph and DynamoDB on R1, the vector index on R2, then `NotServed` with no semantic context from R2. Show that it fails without the fix.
- Change nothing else.

## Commands
- `sbt -batch rag/test`
- `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.RagRetrievalAdversarialSuite scholarchain.tests.adversarial.ServingRunAdversarialSuite"`
- `sbt -batch services/test`
- `sbt -batch scalafmtCheckAll`

## Report
Use your role's contract, with `STATUS: BLOCKED-ON` and `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
