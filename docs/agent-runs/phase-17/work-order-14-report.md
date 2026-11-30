# Work order 14 report (test-engineer), saved by the orchestrator

STATUS: COMPLETE. Read-only: no files created or modified. **Verdict: C1 PASS.**

All citations are to c1-clean-check.txt (C1) or replay-a1-check.txt (A1).

1. **Header.** Start 2026-11-30T02:28:43Z (C1:1); commit 9ad911a4f8228ec136464116b5da700550c57aa9 (C1:2); porcelain count 0 (C1:3); Temurin OpenJDK 17.0.21 (C1:4-6); sbt 1.13.1 on Java 17.0.21 (C1:7).
2. **Alias steps, in order, each `[success]`:**
   - clean: C1:19
   - scalafmtCheckAll: C1:20-36
   - scalafmtSbtCheck: C1:37-39
   - verifyLedger: C1:40-42 ("54 dependency declarations pinned; ledger mirrors consistent"; scala-library 2.13.16 against the 2.13.16 ceiling)
   - verifyJdkGuard: C1:43-44
   - Test/compile: C1:45-77
   - markTestRun: tests from C1:78; the marker is written at C1:1229; `[success]` at C1:1230
3. **The nine `Passed: Total` lines.** The project for each line is the agent's inference from package names and suite sums; the log does not name projects.

   | Line | Project | Total | Passed | Skipped |
   |---|---|---|---|---|
   | :426 | core | 650 | 650 | |
   | :427 | storage | 256 | 255 | 1 |
   | :428 | services | 139 | 139 | |
   | :432 | rag | 217 | 217 | |
   | :439 | entityResolution | 317 | 317 | |
   | :1225 | sparkAnalytics | 65 | 65 | |
   | :1226 | hadoop | 133 | 133 | |
   | :1227 | tests/adversarial | 210 | 210 | |
   | :1228 | tests/contracts | 4 | 4 | |

   **Sum:** 1991 total, 0 failed, 0 errors, 1990 passed, 1 skipped. No ignored, canceled or pending counts.
4. **Skipped:** `scholarchain.storage.LocalRuntimeProbeSuite` (C1:115-117). The log gives no reason. A probable reason, unverified: it needs local Phase 8 run data. A1 skips the same test (A1:2129).
5. **Errors and warnings.**
   - No sbt `[error]` or `[warn]` lines, and no failed or aborted suites.
   - No AwsLive test ran. `GraphVectorAwsLiveSuite` (C1:152), `LoadedRunAwsLiveSuite` (C1:166) and `AwsLiveSuite` (C1:177) print "1 failed, 1 ignored, 0 total". This is munit's report for a suite whose tests are all excluded; sbt counts 0 failed. The same three lines appear in A1, and the exclusion tripwire suite passes (C1:529-531).
   - `LiveAwsSuite` ran 3 tests (C1:156-158), as in A1; whether it makes a network call is not checked.
   - The other output is benign:
     - SLF4J notices
     - Spark and Hadoop LocalJobRunner WARNs
     - an Undertow "response has already been started" trace (C1:303-317), while every services suite passed
     - an expected adversarial exception (C1:1202-1218), followed by its suite passing 4/4
     - ANSI codes still present in the munit lines
6. **Against A1.** The totals are identical (A1:3199, "total=1991 passed=1990 failed=0 errors=0 skipped=1"). Only these differ:
   - project order (the tests run in parallel)
   - the clone path
   - the time: 385 s, against 405 s in A1
   - the check.sh wrapper steps, which A1 has and C1 does not
7. **Marker and exit.** The clone's own `.claude/.last-test-run` was written (C1:1229); the final `[success]` is at C1:1230 and `c1_exit=0` at C1:1231.
8. **Secrets: none.** The only hits are the suite name `OutcomeAccountingSuite` and a temp-directory suffix. Local paths show the macOS username and a /var/folders path; these are not secrets.

## Unverified (agent)
- The mapping of lines to projects.
- The reason for the skip.
- That `LiveAwsSuite` makes no AWS call.
- The whole A1 log: only the matches and lines 3188-3207 were read.

## Deviation disclosed by the agent (for the gate)
- Commands 11 and 12 departed from the work order's pattern rules: a case-insensitive alternation with `|`, and a `{12}` regex.
- No hook refused them, and both are read-only searches of the C1 log.
- Orchestrator view: this is a deviation from the work order, not a refusal workaround. It is recorded here for the gate.

## Commands run (agent)
- Read the work order.
- Read the C1 log in full.
- `ls docs/agent-runs/phase-17/`.
- `rg` searches on the A1 and C1 logs.
- Read A1 from line 3188. The first attempt hit the size limit (not a policy refusal) and was reread with a limit.
- REFUSALS: none.
