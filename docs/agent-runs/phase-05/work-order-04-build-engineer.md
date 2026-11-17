# Phase 5, work order 04: proposal to bring the full sbt check under 5 minutes (measure and propose only)

Owner: `build-engineer`
Issued by: orchestrator, 2026-11-16
Mode: **read-only.** Make no file changes and run no sbt.

## Standing instructions

- **Reading and searching:** use the Read tool, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple patterns). No pipes and no redirects. Grep and Glob are unavailable.
  - Do not search for patterns that contain `>` or `==>` (known guard false positive). Read files instead.
- **No sbt in this work order.** The orchestrator serializes sbt runs (rulings-02 item 1), and this task needs none.
- **Refusals:** on any refusal, stop and report `STATUS: BLOCKED-ON` with the verbatim refusal. Do not retry in another form.
- Do not commit. Do not edit any file.

## Task

1. **Measure per-suite test times from the existing test reports.** Possible sources:
   - JUnit XML under `*/target/test-reports/` (for example `modules/*/target/test-reports/*.xml`, `tests/*/target/test-reports/*.xml`) and the root `target/`;
   - the human's timed run `docs/agent-runs/phase-05/human-sbt-check-wo02.txt`;
   - the orchestrator's run `/private/tmp/claude-501/-Users-zaidhaidry-ScholarChain/5bd76fc0-e734-4767-b5b7-1e69c71242b1/tasks/byrmwm7iv.output`. Read it in ranges; it is large and contains DEBUG logging.

   Produce a table: project, suite, test count, time, and the source of the figure. Also give per-project totals, and the wall time of the full check if the human's file shows it. Note which reports may be stale (by file timestamps).
2. **Identify where the time goes:**
   - Hadoop LocalJobRunner and mini-cluster jobs;
   - DEBUG-level logging volume (the orchestrator's output shows Hadoop DEBUG lines and stack traces from `UserGroupInformation`);
   - serial versus parallel execution across projects and suites;
   - forking (`Test / fork`) and JVM startup;
   - heap and GC;
   - oversized fixtures.
3. **Propose concrete changes to `build.sbt`, `project/**`, and test logging configuration, with an estimated saving for each.** The target is a full `sbt check` under 5 minutes. Rules:
   - **No test may be removed, skipped, tagged out of `check`, or weakened**, and no assertion may change.
   - Changes to test fixtures or logging config inside `modules/*/src/test` belong to the module owners, not to you. Mark each such item with its owner (for example `hadoop-engineer`).
   - Candidate levers: parallel forks across projects (`Test / fork`, `concurrentRestrictions`, `Tags`), test JVM heap and GC flags, quieting Hadoop DEBUG logging in tests (configuration only, no assertion changes), and right-sizing oversized fixtures (owner-routed).
   - For each proposal, state the risks: determinism, flakiness, shared temp directories or ports under parallel runs, memory on the human's machine, and any effect on `markTestRun` and the definition of done.
   - Note anything that would touch the constitutional definition of done; that goes to `factory-engineer` and the human.
4. **Human addendum (2026-11-16).**
   - The human's timed full check is `docs/agent-runs/phase-05/human-sbt-check-wo02-jdk17.txt`, run on Java 17: 11 min 47 s wall time at only 35% CPU. Use this file in place of `human-sbt-check-wo02.txt`.
   - Low CPU suggests the time is spent waiting, not computing. Check these specifically:
     - Hadoop client polling in local test jobs. `mapreduce.client.completion.pollinterval` defaults to 5000 ms and `mapreduce.client.progressmonitor.pollinterval` to 1000 ms. Count the local jobs per suite and estimate the polling wait.
     - DEBUG-level logging from Hadoop in tests: which logging backend is in effect and why the level is DEBUG.
   - Route each proposed change to its owner:
     - `hadoop-engineer` for Hadoop test configuration;
     - `test-engineer` for `tests/adversarial`;
     - `build-engineer` for build or logging configuration.
   - No test may be removed or weakened.
5. **Report and stop for the human ruling.**

## Report

Use your role's report contract, with `STATUS: COMPLETE` (read-only work, no source changes), `FILES CREATED: none`, and `FILES MODIFIED: none`. Include the timing table, the bottleneck analysis, and the ranked proposal with estimates, owners, and risks. `COMMANDS RUN` lists every tool call.
