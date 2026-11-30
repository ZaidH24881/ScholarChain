# Work order 14: test-engineer, interpret the C1 clean-clone check log

Owner: test-engineer. Read-only: write no file, run no sbt, docker, AWS, scripts, link checks or loops. Use Read, and plain `rg -F -n` on literal paths only. Patterns must not contain backticks, `$`, `(`, `<`, `>` or `|`, and no pipes.

## Input
- `docs/agent-runs/phase-17/c1-clean-check.txt` (1231 lines). The human made a fresh clone from origin at 9ad911a4f8228ec136464116b5da700550c57aa9 and ran `sbt clean check` with color off. Started 2026-11-30T02:28:43Z; porcelain count 0; c1_exit=0.
- For comparison, the local A1 replay: `docs/agent-runs/phase-17/replay-a1-check.txt`, if it exists (otherwise the A1 file under docs/agent-runs/phase-17/ named replay-a1*). Human report for A1: 1991 total, 1990 passed, 0 failed, 1 skipped.

## Questions (answer each with file:line citations)
1. Header: the commit, the porcelain count and the JDK. Is it 17?
2. Do all steps of the `sbt check` alias appear and succeed, in order: scalafmtCheckAll, scalafmtSbtCheck, verifyLedger, verifyJdkGuard, Test/compile, markTestRun? Cite the lines.
3. Sum every `Passed: Total` line: total, failed, errors, passed, skipped (and ignored, canceled, pending if any). Map each line to its sbt project where the log allows it; otherwise say it cannot be mapped.
4. Which test is skipped, and why, if the log says so?
5. Are there any `[error]` or `[warn]` lines, failed or aborted suites, or AwsLive tests that ran? Quote the notable ones and judge whether they matter.
6. Compare with A1: are the totals the same? List any difference.
7. Did markTestRun write the marker, and is there a final `[success]` line and `c1_exit=0`?
8. Does the log contain anything that looks like a secret, an account ID or a credential? Answer yes or no, with the line if yes.

## Report
STATUS (COMPLETE, BLOCKED-ON or FAILED), the answers, a one-line verdict ("C1 PASS" or not), unverified items, and COMMANDS RUN. Any refusal: stop that line of work and report it verbatim; do not retry in another form.
