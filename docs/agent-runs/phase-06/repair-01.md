# Phase 6, repair 01 (work order 02): PipelineSuite timeout under the full sbt check

Owner: `spark-engineer`
Issued by: orchestrator, 2026-11-17
Territory: `modules/spark/src/test/**` only.

## Standing instructions

The same as work order 02 (`docs/agent-runs/phase-06/work-order-02-spark-engineer.md`): Read for reading, narrow sbt only, in the foreground, no full `sbt check`, stop on any refusal, do not commit.

## Evidence

The orchestrator's full `sbt -batch check` after work order 02 failed (5:20:19 PM, total 266 s, against a 197 s baseline):

```
==> X scholarchain.spark.PipelineSuite.job 1: canonical researchers, IDs, display names, and mention status 33.891s java.util.concurrent.TimeoutException: test timed out after 30 seconds
Test run scholarchain.spark.PipelineSuite finished: 1 failed, 0 ignored, 9 total 57.059s
[error] Failed: Total 21, Failed 1, Errors 0, Passed 20
```

The other projects passed: core, entityResolution, hadoop 118, adversarial 47, contracts 4. In isolation PipelineSuite passes. The full check runs other projects' forked test JVMs concurrently, so the first test, which apparently pays for building the shared fixture pipeline, exceeds munit's default 30 s timeout. This is probably the same unexplained failure as your first `sparkAnalytics/test` run.

## Required change

1. Make the expensive fixture pipeline build happen once per suite, outside any single test's timeout. Use a suite-level fixture (`beforeAll`, or a munit suite-local fixture), so no individual test pays for it. Then set an explicit, documented `munitTimeout` for the Spark suites, with headroom for a loaded machine (for example 120 s). Do not just raise the timeout without moving the build.
2. Reduce the suite's runtime where that is cheap, for example by avoiding repeated recomputation of the same fixture outputs. Keep every assertion. Remove, skip, or weaken no test.
3. Test-scope changes only. Do not change production code under `src/main`.

## Done criteria

- `sbt -batch sparkAnalytics/test` passes. Report per-suite times, before and after.
- `sbt -batch scalafmtCheckAll` passes.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`. `COMMANDS RUN` lists every tool call.
