# Phase 5, work order 08: P3 (quiet test logging) and the JDK 17 guard

Owner: `build-engineer`
Issued by: orchestrator, 2026-11-16
Territory: `build.sbt` and `project/**`.

## Standing instructions (rulings-01 item 4, rulings-02 item 1)

- **Reading and searching:** use the Read tool, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple patterns). No pipes, no redirects. Do not search for patterns that contain `>` or `==>`.
- **sbt:** run only narrow tasks, bare, in the foreground, with timeout 600000. Never pipe, redirect, or background sbt. **Do not run the full `sbt check`.**
  - Examples: `sbt -batch adversarialTests/test`, `sbt -batch contractTests/test`, `sbt -batch fmt`, `sbt -batch scalafmtCheckAll`, `sbt -batch "show adversarialTests/Test/javaOptions"`.
- **Refusals:** on any refusal, stop and report `STATUS: BLOCKED-ON` with the verbatim refusal. Do not retry.
- Do not commit. Do not read credentials.

## Background

Proposal P3 comes from `docs/agent-runs/phase-05/work-order-04-report.md` and was approved in rulings-03 items 2 and 3.

- logback-classic reaches the cross-module test runtime classpath (through `services % Test`, where logback is a Runtime dependency).
- No `logback-test.xml` exists, so logback's default configuration applies: the root logger at DEBUG.
- As a result, the human's full-check log was 57 MB, mostly Hadoop DEBUG lines and stack traces.

## Required change 1: P3, quiet forked-test logging

1. Add a build-owned logback test configuration under `project/` (for example `project/test-logging/logback-test.xml`): a console appender with the root logger at `WARN`.
2. Pass it to forked test JVMs through `forkedTestSettings`' `Test / javaOptions` as `-Dlogback.configurationFile=<path>`. Build the path from `(ThisBuild / baseDirectory)`, not from an environment variable.
3. Do not exclude logback or change which SLF4J provider is selected. Do not change any test, assertion, or module source.
4. Verify:
   - `show adversarialTests/Test/javaOptions` includes the flag.
   - A narrow forked test run no longer prints Hadoop DEBUG lines. Use `sbt -batch adversarialTests/test`, or a single suite with `testOnly` if it fits the time limit.
   - Report the run's `Total time` and whether DEBUG lines appear.

## Required change 2: JDK 17 guard

1. **Fail fast on the wrong JDK.** When sbt runs on any JDK other than 17, the build fails at load time with a clear message. The message names the detected `java.version` and `java.home`, says that JDK 17 is required (the `emr-spark-8.0.0` runtime: Corretto 17), and says how to fix it, for example by selecting a JDK 17 `JAVA_HOME`.
   - Use `sys.props("java.specification.version")` or an equivalent, not an environment variable.
   - The major version must be exactly 17.
2. **Coverage.** The guard covers every task, including `check`, `fmt`, and `packageJobs`. It must also cover forked test JVMs, unless they use `javaHome` from the same JDK (in that case state why). It must not break sbt meta-build loading.
3. **Feature test.** Put the version-check predicate in a small pure function under `project/` that accepts `"17"` and rejects `"11"`, `"21"`, `"1.8"`, and `"17.0.1"`, or document the exact format accepted.
   - If the existing build has a place for build-definition tests, cover the predicate there.
   - Otherwise, report how the predicate is verified. At minimum, show that sbt loads and runs normally on the current JDK 17, using the `sbt -batch` output.
   - Do not switch JDKs to test the failure path unless one is already installed and can be selected without reading credentials. If you cannot test the failure path, say so.
4. Record the guard in the build's documentation comments.

## Orchestrator addendum (after work orders 06 and 07)

- P1a and P1b have landed. `hadoop/test` now takes about 56 s and `adversarialTests/test` about 82 s, so narrow runs fit the time limit.
- Do not run a "before" baseline. The recorded baseline for P3 is about 60 MB of DEBUG output per `adversarialTests/test` run (work order 07).
- If the harness moves any sbt run to the background, do not poll its output. Stop at once and report `STATUS: BLOCKED-ON` with the task ID. When an agent ends its turn while sbt is still running, the SubagentStop hook starts a second sbt (`docs/agent-runs/phase-05/work-order-06-report.md`, process incidents).
- Run `sbt fmt` only if it touches no file outside your territory. Otherwise fix formatting by hand.

## Done criteria

- The narrow tasks you ran pass after your last change: at least `adversarialTests/test` (or the suites you ran), `contractTests/test`, and `scalafmtCheckAll`.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`, not `COMPLETE`.
- Include the files changed, the `javaOptions` evidence, whether DEBUG lines are gone, the `Total time` values, and the guard message text.
- `COMMANDS RUN` lists every tool call.
