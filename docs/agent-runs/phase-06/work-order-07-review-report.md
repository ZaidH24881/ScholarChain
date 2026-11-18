# Phase 6, work order 07: re-review report (orchestrator record of the `code-reviewer` final report, summarized)

- **Status:** `COMPLETE`
- **Verdict:** **`APPROVE`**
- **Scope:** M1, m6 and m1 only, plus any regressions the repairs introduced (rulings-03 item 1).

## Results

| Finding | Result | Basis |
|---|---|---|
| **M1** | **RESOLVED** | See the details below. |
| **m6** | **RESOLVED** (race narrowed, not closed) | No delete, overwrite or checkpoint clean-up remains. Writes use `SaveMode.ErrorIfExists` and `fs.create(p, false)`. `overwrite=true` is a spec error. The checkpoint directory is a fresh UUID subdirectory. The refusal happens before the first write (`SparkGraphJob.scala:125-127`, writes from line 141). A test covers a complete directory, an incomplete stub, and the flag. |
| **m1** | **RESOLVED** | `converged` is true only when the window has a fixed point. `stopReason`, `iterations` and the new `algorithmParameters` are correct for each window. The labels and the stop rule are unchanged (`CommunityDetection.scala:170-193`, `246-345`). |

**M1 details:**
- **Encoding parity.** The Spark and core encodings match for every field type used: null, Option, boolean, integral, Double (`%a` against `toHexString`), string and enum escaping, Vector, string-keyed Map (binary key order, same as UTF-8), and nested structs (sorted with the same `utf8Compare`). Unsupported types are rejected on both sides.
- **Tests.** The per-table core reference test covers all 24 Parquet and all 9 CSV tables (`PipelineSuite.scala:940-975`).
- **Aggregation.** The aggregate is exact, and exactly one row goes to the driver per table.
- **Partition columns** are excluded consistently on both sides, and no information is lost.
- **Cross-process record.** `runIdA == runIdB`, and all 35 of 35 logical hashes match.
- **Contract.** The `load-manifest-v2` contract is sound. v1 was never committed, and the only frozen example that changed is uncommitted.

## New minor findings (carry-overs)

| # | Finding | Where | Owner |
|---|---|---|---|
| r1 | No record-level test for a `CHANGE_THRESHOLD` or `ROUND_CAP` window. If the loop-level flag were copied to every record again, the tests would still pass, because all fixture windows reach a fixed point. | `PipelineSuite.scala:430-447`, `GraphMeasures.scala:355-362` | spark-engineer |
| r2 | Two concurrent attempts on S3A can both pass `fs.exists` before writing (check-then-act). HDFS `create(p, false)` is atomic, but S3A's is not. Spark's own `_temporary` clean-up is outside this code. | `SparkGraphJob.scala:125-127`, `TableWriter.scala:43,78` | spark-engineer; infra-engineer and the human (per-attempt root or lock) |
| r3 | With ANSI mode off, a DECIMAL(38,0) lane overflow would become null, which is then treated as 0. Unreachable below about 2.3e28 rows, and Spark 4 has ANSI on by default. | `LogicalHash.scala:115-117` | spark-engineer |

## Unverified concerns (reviewer)

- **Inner encodings of always-null fields.** For an exported field that is always null in the fixture, the inner encoding is not exercised.
- **`%a` against `toHexString`.** Their equality rests on the test, not on reading the source.
- **Separate processes.** That the two runs used separate processes comes from the report and the structure of `LocalSliceRun`; the record holds no process IDs.
- **Phase 7 loaders.** They must key idempotency on `logicalContentHash`, never on `fileContentHash`.
