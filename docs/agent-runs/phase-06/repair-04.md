# Phase 6, repair 04 (review M1 Spark half, plus m6 and m1): logical hash, no recursive delete, convergence flag for each window

Owner: `spark-engineer`
Issued by: orchestrator, 2026-11-17
Authority: `work-order-06-review-report.md` (M1, m6, m1), `rulings-02.md`, `rulings-03.md`
Territory: `modules/spark/**` only.

## Standing instructions

Everything in `work-order-05-spark-engineer.md` and `repair-02.md` applies:
- Bash only for narrow foreground sbt tasks and plain single read-only commands.
- No process tools.
- Edits only with Write or Edit.
- A refusal ends that line of work.
- Long runs follow the long-runs rule in `repair-02.md`.
- Do not commit. Do not run the full check.

The Spark test budget is about 110 s (`rulings-01.md` item 2).

## 1. Logical content hash (M1)

- Implement the core logical content hash `logical-table-v1` (`modules/core/src/main/scala/scholarchain/core/LogicalTableHash.scala`) for every exported contract table and every Neptune CSV table.
  - The exact algorithm, the canonical row-encoding rules, the Spark expression hints, and the known answers are in `docs/agent-runs/phase-06/repair-03-report.md`, section "Algorithm". Read `LogicalTableHash.scala` itself for the authoritative definition.
  - On the driver, finish with `LogicalTableHash.fromSums(N, sums)`, using the single aggregate row.
- The load manifest is now `load-manifest-v2`:
  - rename `contentHash` to `fileContentHash`;
  - add `logicalContentHash` and `logicalHashVersion = "logical-table-v1"`.
- `sparkAnalytics` currently fails to compile because of this rename. Fix that first.
- Confirm the Neptune row definition: an object mapping each CSV header name to its typed value, computed before the cell text is written. If Spark builds Neptune rows differently, stop and report `BLOCKED-ON` with `BLOCKED-ON OWNER: domain-engineer` and the exact mismatch.
- Add a Spark test that compares `format_string('%a', d)` with core on the same rows. Include non-terminating fractions (for example 0.1 and 1/3), -0.0, a subnormal, and `MaxValue`.
- Use built-in Spark SQL functions only: no UDFs, no encoders, and no rows collected to the driver.
- Fill the new `LoadManifestEntry` field(s) as repair 03 defines them, and keep the byte-level file hash.
- **Test against core.** For every exported contract table in the fixture, decode its rows with core and compute the core reference hash. It must equal the Spark-computed logical hash. Also add one test that shows the hash is unchanged under repartitioning and under a Parquet vs. JSON re-write of the same rows.
- **Replace the in-JVM claim.** The PipelineSuite "byte-identical files" test claims more than it checks (review M1). Either rename it and narrow its claim to "within one JVM", or change it to compare logical hashes.
- **Cross-process evidence.** Run the full slice pipeline twice, in two separate sbt processes, from the same run manifest. Use `LocalSliceRun --compare-to` with fresh output roots, for example `target/spark-graph-r04a` and `target/spark-graph-r04b`.
  - Report a table with, for every exported table, the logical hash in both runs and whether they match.
  - Also report the byte-hash comparison for information.
  - All logical hashes must match. If any do not, report each table with its cause; do not paper over it.

## 2. No recursive delete (m6)

- Remove `fs.delete(rootPath, true)` and every other recursive delete of run output from `SparkGraphJob`.
- The job must refuse to start when its run output directory already exists, complete or incomplete. Remove the `overwrite` spec flag, or make setting it an error.
- The refusal message tells the operator to use a new output root or path, consistent with the Hadoop pipeline and the data-destruction escalation rule in `CLAUDE.md`. A new run needs a new path.
- Checkpoint directories follow the same rule: no deletion of existing data.
- Test: a second run into the same root fails with that message, and the first run's files are untouched, with the same file hashes before and after.

## 3. Convergence flag for each window (m1)

Rulings-03 item (b), as the orchestrator reads it:
- `CommunityRecord.converged` is true only when that window reached a fixed point, with 0 unstable vertices.
- A window that stopped through the change-threshold rule or the round cap gets `converged=false`.
- `iterations` is the number of rounds used for that window, not the global count.
- Add these to `algorithmParameters`: `stopReason` (`FIXED_POINT`, `CHANGE_THRESHOLD`, or `ROUND_CAP`), `fixedPointRound` (when reached), `finalUnstableCount`, and `finalUnstableFraction`.
- Labels and the stop rule are unchanged. Only the reporting changes.
- Tests:
  - two cliques give `FIXED_POINT`, converged;
  - a run stopped by the threshold gives `CHANGE_THRESHOLD`, not converged;
  - a run stopped by the cap gives `ROUND_CAP`, not converged;
  - per-window iterations differ when the windows converge at different rounds.

## Report

- Files changed and test counts.
- Suite times against the 110 s budget.
- The logical-hash tables for both cross-process runs.
- The convergence fields of every slice window.
- The refusal test output.
- Output paths.

Old run directories under `target/` stay in place; delete nothing.

## Done criteria

- `sbt -batch sparkAnalytics/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- Both slice runs complete.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- `COMMANDS RUN` lists every tool call.
