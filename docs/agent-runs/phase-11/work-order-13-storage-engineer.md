# Phase 11, work order 13: storage findings with failing adversarial tests (repair loop, round 1)

Owner: `storage-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `prompt.md` repair loop; `work-order-07-report.md` failures 6 to 9; `work-order-03-report.md` (B03-9, B03-11).
Territory: `modules/storage/**`. The adversarial tests under `tests/**` belong to test-engineer. Read them; never edit them.

Read `docs/agent-runs/phase-11/common-rules.md` first; it is binding. In short: one command per Bash call, with no pipes, redirects, chains, or background runs. Use only `rg -F` fixed strings, with no `(`, `)`, backslash, `$`, `>`, or `|`. Run sbt from the repository root, and only narrow tasks.

## Findings (only these)
1. **B03-9 (minor).** `AwsErrors.neptune` classifies a client-side `ApiCallTimeoutException`, and any `IOException`, including a connection reset after the status line, as a retryable `Timeout`. The documented bound is one query timeout, so these must be final, as the `AwsErrors.neptune` comment says.
   Failing tests: `StorageFailureAdversarialSuite` "15. B03-9: ..." and "15. B03-9 (related): ...".
   If you believe retrying a connect-phase failure is correct, keep that case retryable, but only where the request provably never reached Neptune. Explain the distinction; do not change the tests.
2. **B03-11 (minor).** Two defects:
   - `RuntimeTables.scala:384-388`: an ambiguous timeout after a successful progress write is reported as a Conflict. It must be recognized as the caller's own write.
   - `RuntimeTables.scala:652`: a QuerySession item without `planHash` throws `NoSuchElementException`. It must return a Left.
   Failing tests: `StorageFailureAdversarialSuite` "16. B03-11: ..." (both).

Each fix needs a module feature test under `modules/storage/src/test/**` that fails without the fix. If you think a failing adversarial test encodes the wrong expectation, stop and report your reasoning. Do not code to fit it. The orchestrator escalates disagreements (R9).

## Commands
- `sbt -batch storage/test`
- `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.StorageFailureAdversarialSuite"`
- `sbt -batch scalafmtCheckAll`

## Report
Use your role's report contract, with `STATUS: BLOCKED-ON` and `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
