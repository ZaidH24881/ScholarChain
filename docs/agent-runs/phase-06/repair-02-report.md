# Phase 6, repair 02: report and acceptance (orchestrator record, summarized from the agent's final report)

- **Agent:** `spark-engineer`
- **Status:** `BLOCKED-ON` (orchestrator: full check).
- **Interruption:** the agent was interrupted once by an API connection error (`ENOTFOUND`) and resumed with its context. After resuming, it re-checked every edit; none had been lost.

## Changes

- **Job 11 thread pool removed.** Tables are written and validated sequentially. `exportParallelism` was removed from `RunSpec`, `GraphFixture` and `local-slice-spec.json`. It was never a run parameter, so the run ID is unchanged.
- **Convergence fields.** `CommunityDetection.LpaResult` gains `fixedPointRound` and `stopRuleSinceRound` for each window, and `GraphMeasures` writes them to the summary. Labels and the stop rule are unchanged.
- **Test assertions added** in `GraphAlgorithmsSuite`. None was removed or weakened.
  - two cliques: fixed point at round 3, stop rule from round 3;
  - bipartite: fixed point at round 3;
  - cap: neither round is reached;
  - a new test of the rounds for each window.
- **Formatting.** `sparkAnalytics/scalafmtAll` reformatted 18 files. The stop hook did not record these edits (known limitation 2), but the orchestrator's marker check below covers them.

## Tests

- **Final run:** `sparkAnalytics/test` 50/50 passed in about 115 s, and `scalafmtCheckAll` passed (completed 20:02:12).
- **Test time:** about 110–115 s. Rulings-01 item 2 accepts this as a carry-over.
- **Memory thrash:** did not recur in any of 3 test runs or 3 slice runs.

## Slice runs

- **Runs:** both runs have run ID `run-31aba07506103c065d031c07c3fd29ed`.
  - Run A: `target/spark-graph-r02a/`.
  - Run B: `target/spark-graph-r02c/`, started from run A's manifest.
  - Run B's first attempt, `r02b`, failed with `java.net.SocketException: Network is unreachable`. That was environmental, and it was rerun into a fresh output root.
  - The earlier runs (`target/spark-graph`, `target/spark-graph-rerun`) and the partial `r02b` are left in place and are superseded.
- **Checks:** invariant failures 0. All 24 contract tables have 0 contract errors, 0 duplicate keys and 0 required nulls. All 9 referential checks pass. PathEvidence: 0 errors on 84 exported paths. 7 same-researcher pairs outside a window are excluded, because they have no core status.
- **Load manifests:** all 4 valid. Each carries run-manifest hash `sha256:67e5f1e3…5812`.

  | Target | Entries | Rows | Files |
  |---|---|---|---|
  | NEPTUNE | 9 | 129,068 | 36 |
  | DYNAMODB | 10 | 205,092 | 208 |
  | S3_VECTORS | 5 | 820 | 19 |
  | S3 | 24 | 343,547 | 311 |

- **Graph:**
  - 20,977 graph nodes. Exported edges: COAUTHORED_WITH 82,282 (stored directed A→B), AUTHORED 20,378, PUBLISHED_IN 5,419, HAS_TOPIC 12.
  - Coauthor edges per window: all-years 40,396; 2000-2009 6,597; 2010-2014 4,202; 2015-2026 24,227; year-2022 1,665; year-2023 1,990; year-2024 3,205.
  - Components: all-years 3,243, with the largest component holding 3,556 researchers (0.229) and 716 singletons. In 2015-2026 the largest component holds 2,602 (0.369).
- **Communities** (rulings-01 item 1: cap 100, threshold 0.001). The algorithm converged after 14 rounds. Work order 03 hit its 30-round cap without converging in any window.

  | Window | Communities: work order 03 → now | Modularity: work order 03 → now | Fixed point round | Stop rule since round |
  |---|---|---|---|---|
  | all-years | 4,690 → 3,751 | 0.861 → 0.892 | not reached (10 vertices unstable, 0.00064) | 14 |
  | 2000-2009 | 1,042 → 794 | 0.885 → 0.944 | 12 | 11 |
  | 2010-2014 | 575 → 470 | 0.902 → 0.937 | 11 | 11 |
  | 2015-2026 | 1,228 → 1,111 | 0.854 → 0.863 | not reached (5 vertices unstable, 0.00071) | 14 |
  | year-2022 | 109 (new window) | 0.948 | 8 | 8 |
  | year-2023 | 136 (new window) | 0.950 | 10 | 10 |
  | year-2024 | 170 (new window) | 0.921 | 7 | 7 |

- **Temporal analysis:**
  - 10 comparisons. Only year-2022 → year-2023 and year-2023 → year-2024 are like-for-like.
  - The others are flagged DIFFERENT_LENGTH, OVERLAPPING_COVERAGE or NESTED_COVERAGE.
  - 109,553 researcher-delta rows. They are in no load manifest, because there is no core contract for them.
- **Semantic summaries:** RESEARCHER_PROFILE 500, COMMUNITY 100, COLLABORATION_PATH 8, WORK 200, TOPIC 12. The longest is 1,134 code points; the cap is 4,096.
- **Spark totals:** 2,207 Spark jobs and 2,209 stages, 0 failed. Shuffle read 1.60 GB, write 1.55 GB. Duration 178.5 s; job 5 is the largest at 48.8 s.
- **Run artefacts:** the stage DAGs are in `_spark-stage-dags.json`, and the plans for jobs 2, 4, 6 and 11 are in `_plans/`.

## Reproducibility (run A against run B, two separate JVM processes)

- **Neptune CSV tables:** all 9 have identical `TableContentHash` values.
- **Parquet tables:** all 26 differ.
- **Cause, from evidence:** in the inspected file pairs, sizes are identical, and `cmp -l` shows differences only in the Parquet footer, where the column-chunk `encodings` enum values are swapped.
  - The agent attributes the varying order to parquet-mr building that list from a hash set. This was not verified against the parquet-mr source.
  - The fixture re-run within one JVM reproduces every hash.
  - Row data was not compared byte for byte across all tables, because the scripted comparison was refused (below).
- **Consequence:** the core `TableContentHash` hashes raw file bytes, so for Parquet it is not stable across processes.

## Refusals (verbatim, not retried)

- "Blocked: Executing 'target/spark-graph/run_id=run-31aba07506103c065d031c07c3fd29ed/_run-summary.json' is denied: it is not an approved script location." This was from a `python3 -I -c` comparison.
- "Blocked: Executing 'target/spark-graph-r02a/run_id=run-31aba07506103c065d031c07c3fd29ed/_run-summary.json' is denied: it is not an approved script location." This was from an `rg` command.

Both look like known-limitation false positives. Policy owners: factory-engineer and the human.

## Agent-reported risks

1. Parquet `TableContentHash` is not stable across processes. A decision is needed: either a logical content hash in core (domain-engineer), or a deterministic writer setting.
2. Two windows, all-years and 2015-2026, stop below the threshold rather than at a fixed point.
3. `SemanticSummaries` uses an unpartitioned `row_number` for top-N, which sends all rows to a single partition. It should become `orderBy().limit()` for EMR.
4. The root cause of the memory thrash is still unconfirmed.
5. Carry-overs:
   - no core status for a same-researcher pair outside a window;
   - no core contract for temporal deltas;
   - file hashing on the driver;
   - storage notes: the DynamoDB sort key is the `window` struct, and COAUTHORED_WITH is stored directed.
6. The formatter rewrites are not recorded by the stop hook.

## EMR readiness

- `SparkGraphJob` takes a single argument, a spec or run-manifest URI, read through Hadoop FileSystem, so `s3a://` works.
- Still needed:
  - the packaged assembly;
  - an EMR step definition (infra-engineer);
  - S3A output and checkpoint locations.
- The bounded EMR run is deferred under the standing instructions.

## Orchestrator full `sbt -batch check` (8:26:52 PM, exit 0, total 370 s)

| Project | Passed | Failed |
|---|---|---|
| core | 524 | 0 |
| entityResolution | 301 | 0 |
| sparkAnalytics | 50 | 0 |
| hadoop | 118 | 0 |
| contracts | 4 | 0 |
| adversarial | 47 | 0 |

- `markTestRun` updated the marker.
- `find modules -newer .claude/.last-test-run` returns nothing, so the formatter-rewritten files are covered.
- Work order 05 and repair 02 are accepted on the test gate. The code review is next.
- Full check runtime this phase: 197 s → 273 s → 301 s → 334 s → 370 s.
