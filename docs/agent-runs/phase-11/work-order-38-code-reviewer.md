# Phase 11, work order 38: re-review of the final-review repairs (WO 36 and WO 37)

Owner: `code-reviewer`, in a fresh context that did not take part in any earlier Phase 11 review or repair.
Issued by: orchestrator, 2026-11-20. This is the repair-loop re-read after WO 35b's REQUEST_CHANGES.
Read-only. Use Read, Grep and Glob.

Read first:
- `docs/agent-runs/phase-11/human-rulings.md`, rulings 3 and 4
- `work-order-35ab-reports.md` (B35b-1 to B35b-5)
- `work-order-36-report.md`
- `work-order-37-report.md`
- `work-order-02-code-reviewer-template.md` (severity)
- `carry-forward.md`

## Test evidence (verified by the orchestrator)
check-25 passed: 1,809 tests, 1,808 passed, 0 failed, 1 skipped, 391 s. The marker is fresh (`check-25-evidence.txt`).

## Scope
Storage main:
- `modules/storage/src/main/scala/scholarchain/storage/DynamoDbLoader.scala`
- `VectorLoader.scala`
- `NeptuneLoad.scala`
- `ActiveRun.scala` (`readServed`)
- `OpenCypher.scala` (`GraphReader.run`)
- `LoadState.scala` (doc)

Storage tests and doc:
- `modules/storage/src/test/.../DynamoDbLoaderSuite.scala`
- `S3VectorsSuite.scala`
- `NeptuneSuite.scala` (the new B35b tests)
- `modules/storage/docs/storage-contract.md`

Rag:
- `modules/rag/src/main/scala/scholarchain/rag/runtime/Reads.scala`
- `SemanticStage.scala`
- `Pipeline.scala`
- `modules/rag/src/test/.../RuntimeVectorRunSuite.scala`
- `RuntimeStagesSuite.scala`

## Questions
1. Is B35b-1 closed for all three loaders? Can a store still be marked COMPLETE while any item carries another run's stamp? Check the skip rule against the state, re-stamp completeness, and the Neptune reload. Confirm the WO 34 property is preserved.
2. Is B35b-2 closed? Does `readServed` fail closed when a load starts or finishes during a read, and is it applied to every unpinned single-store read? Do pinned composed reads still work?
3. Are B35b-3 and B35b-4 now accurate in the docs?
4. Is B35b-5 closed? Does semantic search use the agreed run, and does a mismatch give NotServed with no model synthesis?
5. Does any change introduce a regression elsewhere, such as WO 25 or WO 34 behaviour, readiness, or rag fail-closed paths?
6. Do the new tests meet item 10?

## Output
Use your role's report contract, with ids `B38-<n>`. `APPROVE` means no critical or major finding remains in this scope. WO37-R1 and B35c-1 are already carried; do not re-report them.
