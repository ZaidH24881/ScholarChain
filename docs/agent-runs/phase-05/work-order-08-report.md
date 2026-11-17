# Phase 5, work order 08, and the measured full check after P1a, P1b, and P3 (orchestrator)

## Work order 08 (`build-engineer`): agent-reported

- **P3 (quiet test logging).**
  - New file `project/test-logging/logback-test.xml`: one console appender, root logger at WARN.
  - `forkedTestSettings` passes `-Dlogback.configurationFile=<(ThisBuild / baseDirectory)/project/test-logging/logback-test.xml>` to forked tests.
  - The SLF4J provider is unchanged.
- **JDK guard.**
  - New file `project/JdkGuard.scala`. Its check is exact: `java.specification.version == "17"`.
  - `Global / onLoad` calls `JdkGuard.enforce()`, so a load on any other JDK fails with an `IllegalStateException` and a message that names the JDK version and home and explains the fix.
  - Forked JVMs inherit the checked `java.home`, because `javaHome` is `None`.
  - The failure path was not exercised on a real non-17 JDK. Only the predicate cases are tested.
- **Changes to the definition of done** (for human attention):
  - The `check` alias is now `;scalafmtCheckAll ;scalafmtSbtCheck ;verifyLedger ;verifyJdkGuard ;Test/compile ;markTestRun`, so `verifyJdkGuard` was added.
  - The `build.sbt` header comment changed from "no sys.props lookup anywhere" to say that the guard reads JVM system properties. The build still reads no environment variables.

## Orchestrator full `sbt -batch check` (foreground, the only sbt process)

- Started 01:32:5x (sbt load) and completed at `[success] Total time: 126 s (0:02:06.0), completed Nov 16, 2026, 1:35:00 AM`.
  - The 126 s figure covers only the final `markTestRun` command.
  - The earlier commands in the alias each took 0 to 1 s. They began at 01:32:52 after about 7 s of sbt load.
  - Measured wall time is about 2 min 15 s, against 11 min 47 s before (human JDK 17 run).
- `verifyJdkGuard` output: "accepts 17; rejects '11', '21', '1.8', '17.0.1', '', ' 17', '17 ', '170', null; running JDK 17 accepted".
- Test results:

  | Project | Passed | Failed |
  |---|---|---|
  | entityResolution | 101 | 0 |
  | core | 373 | 0 |
  | hadoop | 109 | 0 |
  | adversarial | 47 | 0 |
  | contracts | 4 | 0 |

- Logging: the output file is 81.6 KB, about 760 lines. WARN lines are still present. The TRUNCATE stack trace at line 733 is the expected negative case in `CommonNameBlockingAdversarialSuite`, and that suite passed.
- Test currency: `.claude/.last-test-run` is dated 01:34:59. That is newer than every file changed in work orders 06 to 08. The newest of those is `build.sbt`, at 01:30:24.
- Process note: two read-only `rg` and `ls` calls returned a transient error from the auto-mode classifier ("no verdict"), which is not a refusal. The orchestrator retried once as-is, as the message allowed. On the second error it switched to the Read tool and did not retry the search command again.

## Outcome against rulings-03 item 2

- The wall time is under 5 minutes, so P2 and P4 are dropped.
- Work orders 06, 07, and 08 are accepted on the test gate. Code review is pending.
