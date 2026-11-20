# Phase 11, work order 32: adversarial reruns and new cases after the ruling repairs (repair-loop step 4)

Owner: `test-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `human-rulings.md` (rulings 3, 4, 6, 9a, 10) and `rulings-round-2-plan.md`.
Territory: `tests/**` only (R6).

Read first: `common-rules.md` (binding), `human-rulings.md`, and the reports for work orders 23 to 28, `work-order-16b-report.md` (B16b-2), and your earlier reports `work-order-01`, `-07` and `-08-report.md`.

## Fixture updates required first (WO 23 and WO 25 outcomes)
`StorageFailureAdversarialSuite` currently fails 12 tests, because its fixtures write pointers with no load state and build v3 manifests. Write a COMPLETE load state next to each hand-written pointer (`LoadStates`; see the storage test `Fixtures.completeState` pattern) and build v3.1 manifests with `runId` and `expectedCounts`. This is fixture maintenance for a contract change the human ruled on. Keep every assertion's expectation unchanged (R6), and report each fixture change.
Use Read and `find`/`ls` only. `rg` is banned for this work order.

## WO 27 outcome (read `work-order-27-report.md`)
- Services adversarial fixtures that build `RagWorkflow` use the JVM-wide default LLM cap ($2), which can run out across one test JVM. Give each fixture its own cap, either `ProcessSpendCap.of(...)` or the `RagWorkflow` `processCap` parameter.
- Update the comment that still names `InMemoryLimits.MaxRecords`; it is now `services.query.max-records`.
- New status codes your cases should assert:
  - NO_ACTIVE_RUN, RUN_NOT_COMPLETE, RUN_MISMATCH: 503
  - LLM_BUDGET_EXHAUSTED: 503 with no Retry-After
  - REQUEST_TIMEOUT: 408
  - readiness check `run`

## WO 28 and WO 33 outcomes (read `work-order-28-report.md` and `work-order-33-report.md`)
- The ER policy is now `er-v4`.
- `MatchPolicyAdversarialSuite` test 9 (line 491) expects `rulesFired == Vector("SAME_WORK_DISTINCT_POSITIONS")`. Under er-v4 it is `Vector("SAME_WORK_DISTINCT_POSITIONS", "COAUTHOR_COLLISION_UNCORROBORATED")`. WO 28 added the ruling-2 gate to `rulesFired` on purpose, and the outcome and path are unchanged.
- Update the expectation to the new exact vector, keeping exact equality and the outcome and path assertions. This is an update to the ruled policy, not a weakening (R6). Explain it in your report.
- Also add ruling 1 cases: two distinct Editorials do not merge, and the same Editorial matched by DOI does, through the production policy entry point with work records supplied.

## Required
1. **Ruling 9a, B16b-2.** `ConfigOmissionAdversarialSuite.scala:122-132` uses `us-east-1` as a test value. Ruling 9a says every us-east-1 test value becomes us-east-2. Keep the test's documented meaning: non-home regions are currently accepted, and B02-5 is carried forward to Phase 12. Use us-east-2 as the home value, and use a non-home region other than us-east-1 for the "accepted" case. Do not weaken the test. If WO 23 changed the region behaviour, follow it.
2. **New adversarial cases, through public APIs and fakes:**
   - Ruling 3: a run whose per-store loaded counts do not match the manifest is never COMPLETE and is never served.
   - Ruling 3: a run-ID mismatch across graph, DynamoDB and vectors makes `/readyz` return 503.
   - Ruling 4: a partially loaded run gives a typed 503 through the route, never partial data.
   - Ruling 6: concurrent queries against the process-wide LLM cap overshoot by at most one call's maximum cost. At the cap, no LLM call is made, the abstention is typed, and nothing secret is logged.
   - Ruling 10c: an unauthenticated, unterminated chunked upload is cut off within the read/idle timeout.
   - Ruling 1: two distinct Editorials do not merge, and the same Editorial by DOI does.
   - Ruling 10b: `services.query.max-records` outside 1..1000 fails fast.
3. Rerun the whole `adversarialTests` project. B02b-10 must now pass. Report every failure with its owner. Keep the added runtime under 15 s; the full check is near 365 s against a 480 s limit.

## Commands
- `sbt -batch adversarialTests/test`
- `sbt -batch scalafmtCheckAll`

## Report
Use your role's report contract, with exact counts, `STATUS: BLOCKED-ON`, and `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
