# Phase 6, repair 04: report and acceptance (orchestrator record of the `spark-engineer` final report, summarized)

- **Status:** `BLOCKED-ON` (orchestrator: full check)
- **Files created:**
  - `modules/spark/src/main/scala/scholarchain/spark/LogicalHash.scala`: `logical-table-v1` built from Spark SQL functions, one aggregation per table.
  - `modules/spark/src/test/scala/scholarchain/spark/LogicalHashSuite.scala`: 3 tests.
- **Files modified:**
  - main: `ExportWriter`, `Export`, `ExportJob`, `SparkGraphJob`, `TableWriter`, `RunSpec`, `CommunityDetection`, `GraphMeasures`;
  - test: `PipelineSuite`, `GraphAlgorithmsSuite`, `LocalSliceRun`.
  - `scalafmtAll` also rewrote 8 files. The stop hook does not record those rewrites; the orchestrator's marker check below covers them.
- **Narrow tests:** `sparkAnalytics/test` 56/56 in **119 s**, which is over the 110 s accepted in rulings-01 item 2. `scalafmtCheckAll` passed.

## M1: logical hash

- **Neptune rows:** the row definition was confirmed. The typed frame is hashed by header name before the CSV is written.
- **Manifests:** they are `load-manifest-v2`, carrying `fileContentHash`, `logicalContentHash`, and `logicalHashVersion=logical-table-v1`. All are valid under core.
- **Tests:**
  - `format_string('%a')` equals `Double.toHexString` for 0.1, 1/3, 2/3, ±0.0, `MaxValue`, `MinValue`, `MinPositiveValue`, subnormals, NaN and ±Infinity.
  - The Spark row text and table hash equal core's for escapes, control characters, nulls, a null map value, duplicates, and non-BMP map keys sorted by UTF-8 bytes.
  - The hash is invariant under repartitioning, reordering, and Parquet and JSON rewrites.
  - For all 24 Parquet contract tables and all 9 Neptune CSV tables, the Spark hash equals the core reference computed on the decoded rows.
- **In-JVM test:** renamed. It now compares logical hashes only, and makes no claim about file bytes.
- **Cross-process runs:** two separate sbt processes, run ID `run-31aba07506103c065d031c07c3fd29ed`. Run A is `target/spark-graph-r04a/` (171.8 s), run B is `target/spark-graph-r04b/` (176.2 s). Invariant failures 0 in both.
  - **Logical hashes: 35 of 35 tables MATCH.**
  - File hashes: 9 match (CSV) and 26 differ (Parquet), as expected.
  - Record: `target/spark-graph-r04b/run_id=run-31aba07506103c065d031c07c3fd29ed/_reproducibility.json`.

## m6: no recursive delete

- `fs.delete` is removed; no delete call remains in `modules/spark`.
- An existing run directory, complete or incomplete, refuses the run before anything is written.
- `overwrite: true` is a spec error. The field is kept so existing specs still decode.
- `TableWriter.writeText` creates files without overwrite. Checkpoints use a fresh UUID subdirectory, and nothing is deleted.
- **Refusal message (verbatim):** "run directory <runRoot> already exists (a completed run); the Spark graph job never deletes, replaces, or writes into existing run output. Use a new output root (spec outputRoot, or --output-root for LocalSliceRun) for a new run; removing existing run output is data destruction and needs explicit human approval through an approved script."
- **Test:**
  - a second run with the same spec is refused;
  - every SHA-256 of the first run's files is unchanged;
  - a stub incomplete directory is refused and left untouched;
  - `overwrite=true` is rejected.

## m1: convergence for each window (rulings-03 item b, read as "converged means fixed point")

- `converged` is true only for `FIXED_POINT`.
- `iterations` is the fixed-point round, or all evaluated rounds when there is no fixed point.
- `algorithmParameters` gains `stopReason`, `fixedPointRound`, `finalUnstableCount`, and `finalUnstableFraction`.
- **Tests:**
  - two cliques: `FIXED_POINT`, 3 rounds;
  - threshold: `CHANGE_THRESHOLD`, not converged;
  - cap: `ROUND_CAP`, not converged;
  - the per-window iterations differ.
- **Slice (identical in runs A and B):**

  | Window | stopReason | converged | iterations | finalUnstable |
  |---|---|---|---|---|
  | 2000-2009 | FIXED_POINT | true | 12 | 0 |
  | 2010-2014 | FIXED_POINT | true | 11 | 0 |
  | 2015-2026 | CHANGE_THRESHOLD | false | 14 | 5 (7.08e-4) |
  | all-years | CHANGE_THRESHOLD | false | 14 | 10 (6.45e-4) |
  | year-2022 | FIXED_POINT | true | 8 | 0 |
  | year-2023 | FIXED_POINT | true | 10 | 0 |
  | year-2024 | FIXED_POINT | true | 7 | 0 |

## Agent-reported risks

1. Test time of 119 s is over the 110 s ruling.
2. `writeText` now refuses to overwrite, so any future caller that rewrites a file will fail.
3. The global summary keys `communities.converged` and `iterations` keep their loop-level meaning. The per-window values are under `perWindow`.
4. Summary keys were renamed, so r02 summaries cannot be compared with `--compare-to`.
5. Formatter rewrites are not recorded by the stop hook.

## Orchestrator full `sbt -batch check` (9:23:56 PM, exit 0, total 398 s)

| Project | Passed | Failed |
|---|---|---|
| core | 548 | 0 |
| entityResolution | 301 | 0 |
| sparkAnalytics | 56 | 0 |
| hadoop | 118 | 0 |
| contracts | 4 | 0 |
| adversarial | 47 | 0 |

- `markTestRun` updated the marker.
- `find modules -newer .claude/.last-test-run` returns nothing, so the formatter rewrites in repairs 03 and 04 are covered.
- **Repairs 03 and 04 are accepted on the test gate.** The work order 07 re-review is next.
