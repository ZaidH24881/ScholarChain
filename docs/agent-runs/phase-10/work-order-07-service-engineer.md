# Phase 10, work order 07: neighbour fanout under default configuration

Owner: `service-engineer`
Issued by: orchestrator, 2026-11-18
Territory: `modules/services/**` only.

Read first: `docs/agent-runs/phase-10/rulings-03.md` and `work-order-06-report.md` (Risk 1).

Process rules: as in WO 03 and WO 06.

## Required
1. In the neighbour request, pass `fanout = min(retrieval.graph-limit, retrieval.max-lookups-per-call)` (core runtime config), with a comment citing storage's `maxFanout` formula. resultLimit and lookupLimit are unchanged.
2. Change the test fixture `Fx.limitsOf` so `maxFanout` uses the same production formula.
3. Add a test that fails on the WO 06 code: with default configuration values, a depth-1 neighbour request against limits built by the production formula returns 200 with items. Check it against the old fanout value in your reasoning and say how it would fail.
4. Change nothing else.

## Done criteria
- `sbt -batch services/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`, the changed lines, test counts, and `COMMANDS RUN`, listing every tool call.
