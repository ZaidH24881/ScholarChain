# Phase 11, work order 33: set the ER policy version in core config to er-v4 (follow-up to WO 28)

Owner: `domain-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `human-rulings.md` rulings 1 and 2; `work-order-28-report.md` (pending step). This follows the precedent of Phase 5 WO 45.
Territory: `modules/core/**`.

## Required
1. Set `entity-resolution.policy-version = "er-v4"` in `modules/core/src/main/resources/scholarchain-reference.conf` (currently line 183) and in `modules/core/src/test/resources/scholarchain-no-hadoop.conf` (currently line 50).
2. Update every core test that asserts the default ER policy version. Change no other value.

## Process
- Read `docs/agent-runs/phase-11/common-rules.md`; it is binding.
- Prefer Read with `find` and `ls`. If you use `rg -F`, the fixed string may contain only letters, digits, spaces, `-`, `_` and `.`; `rg -F er-v3` is fine.
- Run one command per Bash call.
- Run sbt from the repository root, in the foreground, narrow tasks only.

## Commands
- `sbt -batch core/test`
- `sbt -batch entityResolution/test` (no environment override)
- `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.MatchPolicyAdversarialSuite"`
- `sbt -batch scalafmtCheckAll`

## Report
Your role's report contract, with `STATUS: BLOCKED-ON` and `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
