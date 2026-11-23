# Phase 14 check evidence (orchestrator, rule 11)

## check-01 (2026-11-22, start about 06:36Z, end 06:44:50Z)
Command: `scripts/check.sh --env dev`, full output in `check-01-output.txt`. Run after every wave-1 source and build change (WO 05, 07, 08 rounds 1-2, 09, 10) and the Terraform, script, documentation and constitutional changes (WO 11 rounds 1-2, 12, 13, 14 rounds 1-2). No other sbt ran during it.
Result: exit 0, `RESULT all gates passed`, `RESULT duration_seconds=497`.
Tests: `RESULT tests total=1860 passed=1859 failed=0 errors=0 skipped=1 (reports: 150)`; sbt check `Total time: 338 s`. The marker `.claude/.last-test-run` was updated at 2026-11-22 00:44:47 local, newer than every changed source file.
## check-02 (2026-11-22, end 07:18:18Z), after review repair round 1
Command: `scripts/check.sh --env dev`, output in `check-02-output.txt`. Run after every round 1 repair (domain P14-1-7; services P14-1-1, 1-2, 1-7; infra P14-1-2 to 1-6 and the smoke `--readyz-wait` follow-on; factory P14-1-4; documentation round 3).
Result: exit 0, `RESULT all gates passed`, `RESULT duration_seconds=484`; `RESULT tests total=1869 passed=1868 failed=0 errors=0 skipped=1 (reports: 150)`; sbt `Total time: 338 s`; marker updated 2026-11-22 01:18:15 local, newer than every changed file.

## check-03 (2026-11-22, end 07:36:40Z), after review repair round 2
Command: `scripts/check.sh --env dev`, output in `check-03-output.txt`. Run after service-engineer's P14-2-1 and P14-2-2 (last source edits 01:25:01 and 01:25:11 local) and documentation's P14-2-3 and follow-up (text only).
Result: exit 0, `RESULT all gates passed`, `RESULT duration_seconds=634`; `RESULT tests total=1874 passed=1873 failed=0 errors=0 skipped=1 (reports: 150)`; sbt `Total time: 400 s`; marker 2026-11-22 01:36:37 local, newer than every changed file.
Note: a stop-hook `sbt check` (PID 90095, lock holder) ran at the same time, so two sbt JVMs overlapped on the 8 GB Mac (known limitation 16); this explains the longer duration. The run passed regardless, so no rerun was needed.

Phase 13 baseline for comparison: check-04 1,809 tests (51 new tests in Phase 14 prep).
