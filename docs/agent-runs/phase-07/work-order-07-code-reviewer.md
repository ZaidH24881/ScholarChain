# Phase 7, work order 07: narrow re-review of repair 01 (M1, M2)

Owner: `code-reviewer`
Issued by: orchestrator, 2026-11-18
Mode: read-only. Return the report to the orchestrator.

## Scope

Only:
- whether majors **M1** and **M2** from `docs/agent-runs/phase-07/work-order-06-review-report.md` are resolved by repair 01 (`docs/agent-runs/phase-07/repair-01.md`, report `repair-01-report.md`);
- whether the repair introduced a regression in the code it touched.

Minors 3–12 are carry-overs and are out of scope; do not re-raise them unless the repair made one worse.

Files changed by repair 01 (all under `modules/storage/src`):
- main: `main/scala/scholarchain/storage/DynamoDbLoader.scala`, `VectorLoader.scala`, `NeptuneLoad.scala`;
- test: `test/scala/scholarchain/storage/Fixtures.scala`, `DynamoDbLoaderSuite.scala`, `S3VectorsSuite.scala`, `NeptuneSuite.scala`, and `test/resources/neptune/loader-request-coauthored-with.json`.

## Test evidence (pasted by the orchestrator)

`sbt -batch check`, 2026-11-17 23:57:03 to 2026-11-18 00:01:19: exit 0, `Total time: 249 s`, `markTestRun` updated the marker. Totals (`docs/agent-runs/phase-07/check-02-evidence.txt`): core 562, entityResolution 301, storage 101, sparkAnalytics 57, adversarial 47, hadoop 118, contracts 4; 0 failed, 1,190 tests.

## Questions

1. **M1.** Is the line count always checked against `rowCount`, in both loaders? Can any path still record CURRENT, or skip a later load, after a load with rejects? This includes vectors rejected by ValidationException isolation, and the order in which the outcome is decided relative to the write pass. Do the new tests fail on the old behavior?
2. **M2.** Is `updateSingleCardinalityProperties` TRUE on every request? Does the golden file match, and does the new test cover the no-CURRENT case?
3. **Regressions.** Did the change to the fixture's `rowCount` default weaken an existing test? Is treating `succeeded == true` for `Partial` safe for callers?

Return `APPROVE` or `REQUEST_CHANGES` with findings in the usual form.
