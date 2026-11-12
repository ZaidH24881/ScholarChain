# Phase 03 — Work order 05 — test-engineer: AwsLiveExclusionTripwireSuite reporting anomaly

Authority: human ruling 10 in `docs/agent-runs/phase-03/rulings-03.md`.

## Problem

`sbt -batch check` prints:

```
Test run scholarchain.tests.contracts.AwsLiveExclusionTripwireSuite finished: 1 failed, 1 ignored, 0 total
...
[info] Passed: Total 3, Failed 0, Errors 0, Passed 3
```

The same line appears in Phase 2 evidence: `docs/agent-runs/phase-02/work-order-08-sbt-check.txt:22` shows "1 failed", while `review-01-sbt-check.txt:22` shows "0 failed".

## Task

1. Find out why the suite reports "1 failed" while sbt's summary reports `Failed 0`.
   - Read the suite source under `tests/contracts`.
   - Read the JUnit XML at `tests/contracts/target/test-reports/TEST-scholarchain.tests.contracts.AwsLiveExclusionTripwireSuite.xml` after a fresh run.
   - Check the MUnit and sbt test-interface behavior for a tag-excluded test, using `--exclude-tags=AwsLive` in `build.sbt`.
   - Determine whether a real failure is being hidden, for example:
     - an assertion that fails and is then reported as ignored;
     - a failure that sbt does not count;
     - a tripwire that does not actually trip.
2. If the cause is a cosmetic MUnit or sbt reporting quirk with no hidden failure, say so with evidence: the XML contents, and the MUnit source or documentation reference. If a test change would make the output unambiguous without weakening the tripwire, you may make it in `tests/**`.
3. If it hides a real failure, fix the test in `tests/**` so that the failure is visible and counted. The tripwire must still fail if `AwsLive` exclusion breaks; demonstrate that.
   - If the fix needs a change outside `tests/**` (for example the test options in `build.sbt`), do not make it. Report `BLOCKED-ON build-engineer` with the exact change needed.

## Verify and report

- Run `sbt -batch check` without a pipe, then `echo "EXIT=$?"` (the shell is zsh). Paste the real tail.
- If you changed files in `tests/**`, `sbt check` must pass after your last change.
- Use your report contract. Include the root cause, the evidence, and whether a real failure was hidden.
