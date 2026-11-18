# Phase 6, repair 02 (work order 05): finish verification and the two slice runs

Owner: `spark-engineer`
Issued by: orchestrator, 2026-11-17
Territory: `modules/spark/**` only.

## State on handover

- Work order 05 (`work-order-05-spark-engineer.md`) is implemented but not verified. Read the orchestrator's summary of the agent's report in `work-order-05-report.md`.
- Last passing `sparkAnalytics/test`: 49/49 at 19:33, 112 s.
- Changed after that passing run, not yet tested:
  - a bounded thread pool for job 11 writes and validation (`ExportJob`, `RunSpec.exportParallelism`, `GraphFixture`, `local-slice-spec.json`);
  - `GraphFixture.checkpointInterval`, changed 2 → 5 and then back to 2.
- The next `sparkAnalytics/test` run thrashed in PipelineSuite. The log repeated `TaskMemoryManager - Failed to allocate a page` and `GCLocker` retries without making progress. The orchestrator stopped that background task through the harness (task-stop). No sbt or test JVM is running now.

## Standing instructions

All the rules of work order 05 apply:
- **Bash** only for narrow sbt tasks and plain single read-only commands.
- **Process tools:** none.
- **Edits:** Write or Edit only.
- **Refusals:** a refusal ends that line of work.
- Do not commit, and do not run the full check.

**Long runs.** The harness may move a long foreground command to the background after about 180 s. That alone is not a hang: wait for its completion notification. Report `BLOCKED-ON` only if its output shows no progress for 10 minutes, or shows the memory-thrash warnings above repeating for 3 minutes or more. In either case, report the output path and stop. Do not try to diagnose or end the process yourself.

## Required work

1. **Verify the current tree.** Run `sbt -batch sparkAnalytics/test`.
2. **If the thrash recurs, or the test fails because of the thread pool:**
   - remove the job 11 thread pool and write sequentially, as in the 19:33 passing state;
   - keep `exportParallelism` out of the spec, or leave it unused and documented, whichever is cleaner.

   Concurrent Spark actions together with checkpoints and persisted tables are not worth the risk in this phase. If the tests pass with the pool, you may keep it, but only when you can show it reduces time.
3. **Test-time budget.** It was about 90 s; the passing state took 112 s.
   - Try only cheap, assertion-preserving savings.
   - If the time cannot get below about 110 s without weakening tests, report the time and stop optimising. The orchestrator will record it as a carry-over.
4. **Format.** `sbt -batch scalafmtCheckAll` must pass.
5. **Part C of work order 05.**
   - Run the full slice pipeline twice from the same run manifest, using `LocalSliceRun --compare-to`.
   - Report everything listed in the work order 05 "Report" section, including label propagation before and after (work order 03 numbers against the new ones) and the reproducibility comparison table.
   - If a slice run thrashes, follow the long-runs rule above.

## Done criteria

- `sbt -batch sparkAnalytics/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- Both slice runs have completed.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`. `COMMANDS RUN` lists every tool call.
