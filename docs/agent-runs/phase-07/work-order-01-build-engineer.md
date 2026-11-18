# Phase 7, work order 01: AWS SDK for the storage module, and an explicit AwsLive run path

Owner: `build-engineer`
Issued by: orchestrator, 2026-11-17
Territory: `build.sbt`, `project/**` (including ledger structure in `project/Versions.scala`). Nothing under `modules/**`.

## Standing instructions (Phase 7)

Read `docs/agent-runs/phase-07/standing-instructions.md` first. In short:
- Reading: Read, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple literal patterns: no backslashes, parentheses, `$`, `>`). No pipes, no redirects.
- Bash: only narrow sbt tasks, run bare in the foreground with timeout 600000. **Never the full `sbt check`.** One sbt at a time. No process tools.
- Edits: Write or Edit only.
- The Mac has 8 GB of RAM: no parallel JVMs; keep heaps modest.
- A refusal ends that line of work; report it verbatim and do not retry it in another form.
- Do not commit.

## Background

Phase 7 implements the storage layer in `modules/storage` (S3, DynamoDB, S3 Vectors, Neptune). The `storage` project today depends only on `core` and `slf4j`. Its adapters need the AWS SDK for Java 2.x. No AWS account exists yet: every storage test in `sbt check` runs against in-memory fakes; live tests carry the MUnit tag `AwsLive`, are excluded from every build-driven test run (already true via `commonSettings`), and run only in Phase 14/15 through an explicit path.

Dependency facts (retrieved by the orchestrator, `docs/agent-runs/phase-07/service-limits.md`, last section):
- Newest AWS SDK 2.x release at least two weeks old: **2.57.8** (Maven Central, 2026-10-30). The newest overall is 2.59.3 (2026-11-17), too new.
- `software.amazon.awssdk:s3vectors:2.57.8` and `software.amazon.awssdk:neptunedata:2.57.8` exist.

## Required change

1. **Ledger.** Add one entry for the AWS SDK version, `2.57.8`, to `project/Versions.scala`, following its existing comment style (what it is, why this version, the two-week rule).
2. **Storage dependencies (compile scope, `storage` project only).** `software.amazon.awssdk` artifacts `s3`, `dynamodb`, `s3vectors`, `neptunedata`, all at the ledger version (a BOM import or explicit versions, whichever fits the ledger checks). Use one synchronous HTTP client: prefer `url-connection-client` and exclude the Netty async client (`netty-nio-client`) and, if you choose, `apache-client`, so the classpath stays lean. Report the choice and why. No other new libraries. JSON stays on uPickle; tests stay on MUnit.
3. **Keep the invariants.** `verifyLedger` passes (pinned versions, no `scala-library` above the ceiling on any classpath); the module graph is unchanged; `core` gets no AWS dependency; `services` gets the SDK only transitively through `storage`. Report any eviction or conflict warnings that `storage/update` prints, and anything new in the `services` assembly classpath that matters.
4. **Explicit AwsLive run path.** Add a way to run only the `storage` tests tagged `AwsLive`, for Phase 14/15, that is never part of `check` or `markTestRun` (for example a command alias that runs `storage/testOnly` with `--include-tags=AwsLive` and without the exclusion). Make sure the existing `--exclude-tags=AwsLive` argument cannot cancel the include in that path, and that `markTestRun` and `check` keep excluding `AwsLive`. The tests themselves will also refuse to run unless an explicit environment profile is set (storage-engineer writes that guard); the build still reads no environment variables. Document the command in `build.sbt` comments and in your report.
5. **Test JVM.** `storage` tests are not forked today. Keep them unforked, or fork them with a modest heap (no more than `-Xmx512m`) if you judge that safer on an 8 GB machine; report the choice. Do not enable parallel forks.

## Done criteria

- `sbt -batch storage/update`, `sbt -batch storage/Test/compile`, `sbt -batch verifyLedger`, `sbt -batch scalafmtSbtCheck` pass after your last change (run them one at a time).
- Show that the AwsLive path selects AwsLive tests and that `check` does not: with no AwsLive tests in the repository yet, it is enough to show the effective `Test / testOptions` of `storage` in both paths (for example `sbt -batch "show storage/Test/testOptions"`), and to explain the alias.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`. `COMMANDS RUN` lists every tool call.
