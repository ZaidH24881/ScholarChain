# Phase 5, work order 06: P1a, Hadoop client completion poll interval in hadoop test configuration

Owner: `hadoop-engineer`
Issued by: orchestrator, 2026-11-16
Territory: `modules/hadoop/**` only. The change is limited to test sources.

## Standing instructions (rulings-01 item 4, rulings-02 item 1)

- **Reading and searching:** use the Read tool, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple patterns). No pipes, no redirects. Do not search for patterns that contain `>` or `==>`.
- **sbt:** only narrow tasks, run bare in the foreground with timeout 600000. Never pipe sbt output, redirect it, or run it in the background. Examples: `sbt -batch hadoop/test`, `sbt -batch "hadoop/testOnly scholarchain.hadoop.PipelineIntegrationSuite"`, `sbt -batch fmt`, `sbt -batch scalafmtCheckAll`. **Do not run the full `sbt check`.**
- **Refusals:** on any refusal, stop and report `STATUS: BLOCKED-ON` with the verbatim refusal. Do not retry.
- Do not commit. Do not read credentials.

## Background

`docs/agent-runs/phase-05/work-order-04-report.md`, proposal P1a. Approved in rulings-03 item 2.

The hadoop test suites spend most of their time waiting on `Job.waitForCompletion(false)`. That call sleeps for `mapreduce.client.completion.pollinterval` between checks, and the default is 5000 ms. In the hadoop test sources, `LocalRepo.localConf` (`modules/hadoop/src/test/scala/scholarchain/hadoop/LocalRepo.scala`) does not set this value. Measured: hadoop suites take 269.8 s, and per-test times are multiples of about 5.17 s.

## Required change

1. In the test-only local configuration (`LocalRepo.localConf`), set `mapreduce.client.completion.pollinterval` to a small positive value in the range 50 to 100 ms. Hadoop ignores values below 1. Put the value in a named constant with a comment that explains why.
2. Confirm that every hadoop test job, and the `BlockHeapProbe` child JVM, gets its configuration from `LocalRepo.localConf`. If any test builds its own Hadoop `Configuration`, route it through the same setting, still in test sources only.
3. **Do not change** production code under `modules/hadoop/src/main`, the EMR configuration, any assertion, or any test fixture. Remove, skip, and weaken nothing.
4. Feature test: add a small test that `LocalRepo.localConf` sets the poll interval to the constant, so the setting cannot regress silently. Its assertion must be a real value check.

## Done criteria

- `sbt -batch hadoop/test` passes after your last source change. Report its wall time from the sbt `Total time` line, against the 269.8 s baseline.
- Formatting passes.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`, not `COMPLETE`.
- Include files changed, test counts, and the before and after times. `COMMANDS RUN` lists every tool call.
