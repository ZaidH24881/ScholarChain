# Phase 11, work order 34: a reload that writes nothing must not take a COMPLETE run offline (WO 25 regression, rulings 3 and 4)

Owner: `storage-engineer` (fresh context)
Issued by: orchestrator, 2026-11-20. Authority: `human-rulings.md` rulings 3 and 4; `work-order-32-report.md` (failure in test 11).
Territory: `modules/storage/**`.

Read first:
- `common-rules.md` (binding)
- `work-order-25-report.md` (your predecessor's load-state design)
- `work-order-32-report.md`
- `tests/adversarial/src/test/scala/scholarchain/tests/adversarial/StorageFailureAdversarialSuite.scala`, test "11. a stale-model reload ..." near line 712. Read it; do not edit it.

**`rg` is banned.** Use Read, `find` and `ls` only.

## Re-issue after a network interruption (2026-11-20)
The first attempt was cut off by a network outage, not a refusal (`work-order-34-interruption.md`). It may have left a partial edit. Since check-22 only one storage file has changed: `modules/storage/src/main/scala/scholarchain/storage/VectorLoader.scala`.

Before implementing anything:
1. Read `VectorLoader.scala` in full.
2. Compare it with WO 25's design (`work-order-25-report.md`). The file as it stood at check-22 compiled and passed every storage test.
3. Run `sbt -batch storage/Test/compile`.
4. Decide whether the partial change is coherent. Then either complete it or revert it to a coherent state.
5. Report exactly what you found and what you did.

Check-22 is the reference state: every storage test passed, and only adversarial test 11 failed.

## Defect
`VectorIndexLoader.load` writes LOADING before pass 2 and INCOMPLETE afterwards, even when every unit is rejected (NOT_EMBEDDED) and nothing was written (no vectors, no CURRENT, no pointer move). An untouched COMPLETE run 1 then goes offline. This contradicts the loader's own documented rule: "An entry that wrote nothing and is not clean leaves its state as it was". It also contradicts WO 25's design: "LOADING is written just before a loader's first write. A load that writes nothing leaves the state alone".

## Required
- Write LOADING only immediately before the first actual store write. A load that writes nothing must leave the existing state untouched, so run 1 stays COMPLETE and is still served.
- Check the same property in the DynamoDB and Neptune loaders, and fix it there if it differs.
- A load that writes some data and then fails must still end INCOMPLETE and fail closed. The adversarial R3/R4 partial-PutVectors test must keep passing.
- Add a module feature test that fails without the fix, and show that it fails by temporarily reverting the fix.

## Commands
- `sbt -batch storage/test`
- `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.StorageFailureAdversarialSuite scholarchain.tests.adversarial.ServingRunAdversarialSuite"`
- `sbt -batch scalafmtCheckAll`

## Report
Use your role's report contract, with `STATUS: BLOCKED-ON` and `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
