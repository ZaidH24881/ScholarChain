# Phase 11, work order 10: intermittent 400 after an early 413 (repair loop, round 1)

Owner: `service-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `prompt.md` repair loop; `check-02-evidence.txt`.
Territory: `modules/services/**`.

Read first: `docs/agent-runs/phase-11/common-rules.md` (binding: one command per Bash call, no pipes, redirects, chains or background runs, `rg -F` with fixed strings only, narrow sbt only), `check-02-evidence.txt`, `work-order-09-report.md` and `dependency-review.md` (the Undertow 2.3.18 → 2.3.27.Final override, with jboss-threads 3.7.0 and jboss-logging 3.6.1), `Server.scala`, `LifecycleSuite.scala`.

## Observation
The full check after the Undertow override failed once in `LifecycleSuite` at line 85: `GET /v2/query` returned 400 where 404 was expected. The request just before it is the oversized-body POST, which gets 413 through the transport bound, on the same `java.net.http.HttpClient` connection. `sbt -batch services/test` run alone passes 59/59, so the failure is intermittent and shows up under load. It never failed before the override.

## Required
1. Find the cause. The orchestrator's hypothesis is that after a 413 refusal that leaves the body unread, the server keeps the connection open, and the leftover body bytes are parsed as the next request (request desync). Confirm or refute it. A deterministic reproduction is worth more than an explanation: for example a raw-socket test that sends an oversized body and then a second request on the same connection, and asserts that the server either closes the connection or drains the body. Never a 400 caused by leftover bytes.
2. If this is a production defect, fix it in `modules/services/src/main/**` (for example, close the connection after any early rejection whose body was not fully read) and add a feature test that fails without the fix. Do not change `LifecycleSuite`'s expectations to make it pass. If you conclude the test itself is wrong (a test-isolation issue, not a server defect), stop and report the evidence instead of editing it.
3. If the fix needs a build change (for example reverting the Undertow override), stop and report `BLOCKED-ON` with `build-engineer` as owner.

## Commands
`sbt -batch services/test` (repeat it if you need to show the failure is gone, not just absent once), `sbt -batch scalafmtCheckAll`.

## Report
Use your role's report contract. Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
