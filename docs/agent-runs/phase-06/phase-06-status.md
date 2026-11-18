# Phase 6 status: temporal coauthorship graph and Spark analytics (closing record, 2026-11-17)

## Gate state

| Gate | Result | Evidence |
|---|---|---|
| Definition of done | The full `sbt -batch check` passed at 9:23:56 PM: exit 0, 398 s, 1,074 tests, 0 failures. Per project: core 548, entityResolution 301, sparkAnalytics 56, hadoop 118, contracts 4, adversarial 47. No source or build file is newer than the marker. | `repair-04-report.md` |
| Code review | Work order 06 returned `REQUEST_CHANGES` with one major (M1) and ten minors. Work order 07 re-reviewed M1, m6 and m1 and returned **`APPROVE`**: all three resolved, no regressions. | `work-order-06-review-report.md`, `work-order-07-review-report.md` |
| Local Spark integration test | `PipelineSuite` runs the hand-checkable fixture through jobs 1–11 with `local[2]`. The two cross-process slice runs are listed in the run table below. | `repair-04-report.md` |
| Bounded EMR Spark run | **Deferred** by the standing instructions: no AWS account or Terraform yet. It moves to the infrastructure and deploy phase, together with the deferred Hadoop smoke run. The entry point is ready (see EMR readiness). | `standing-instructions.md` |
| Commit | **Not committed** (human). | |

## Work orders, repairs, rulings

| ID | Owner | Subject | Outcome |
|---|---|---|---|
| WO 01 | entity-resolution-engineer | er-v3 decisions for the whole slice (102,900 researcher and 2,505 work candidates), reusing adjudication v2; no model calls | Accepted (full check 4:37 PM) |
| WO 02 + repair 01 | spark-engineer | Foundation; jobs 1–4. Repair 01: PipelineSuite timeout | Accepted (5:30 PM) |
| WO 03 | spark-engineer | Jobs 5–8: paths, communities, bridges, k-core | Accepted (6:30 PM) |
| WO 04 | domain-engineer | Core export contracts (10 records) | Accepted (6:54 PM) |
| WO 05 + repair 02 | spark-engineer | Label-propagation fix; jobs 9–11; two slice runs. Repair 02: hung test, export pool removed | Accepted (8:26 PM) |
| WO 06 | code-reviewer | Single review round | `REQUEST_CHANGES`: M1 plus 10 minors |
| Repair 03 | domain-engineer | M1 contract half: `LogicalTableHash` (`logical-table-v1`), `load-manifest-v2` | Accepted (9:23 PM) |
| Repair 04 | spark-engineer | M1 Spark half; m6 (no recursive delete); m1 (convergence per window) | Accepted (9:23 PM) |
| WO 07 | code-reviewer | Re-review of M1, m6, m1 | `APPROVE` |
| Rulings 01 | human | Label-propagation cap 100 (threshold 0.001); Spark test time up to about 110 s as a carry-over; hung-run output archived | |
| Rulings 02 | human | M1 repaired with a logical hash | |
| Rulings 03 | human | m6 and m1 folded into repair 04; m4 is the first Phase 7 carry-over; other minors carried over | |

## Phase prompt report items (authoritative slice runs: `target/spark-graph-r04a/` and `target/spark-graph-r04b/`, run ID `run-31aba07506103c065d031c07c3fd29ed`)

### Inputs

- Hadoop slice run `run-725dd1e580431baee4b60d47c123bb71`.
- er-v3 decisions `target/er-decisions/slice-er-v3-adjv2/`:
  - researchers: ACCEPTED 13,257, REJECTED 63,057, UNRESOLVED 26,586;
  - works: all 2,505 REJECTED.

### Graph counts

- **Canonical entities:**
  - 15,510 researchers, from 20,410 mentions and 2,473 merged clusters;
  - 5,421 works, none merged;
  - 9 venues, 25 institutions, 12 topics;
  - 20,977 graph nodes.
- **Edges:** COAUTHORED_WITH 82,282 rows (directed A→B, one per window), AUTHORED 20,378, PUBLISHED_IN 5,419, HAS_TOPIC 12.

| Window | Coauthor edges | Components | Largest component (fraction) | Singletons |
|---|---|---|---|---|
| all-years [1900, 2100] | 40,396 | 3,243 | 3,556 (0.229) | 716 |
| 2000-2009 | 6,597 | 741 | 105 (0.035) | 81 |
| 2010-2014 | 4,202 | 423 | 97 (0.050) | 54 |
| 2015-2026 | 24,227 | 762 | 2,602 (0.369) | 27 |
| year-2022 | 1,665 | 99 | 28 | 0 |
| year-2023 | 1,990 | 126 | 33 | 10 |
| year-2024 | 3,205 | 143 | 62 | 0 |

### Unresolved mentions, kept separate as the standing instruction requires

- **4,235** singleton mentions have at least one UNRESOLVED decision.
- **4,240** more mentions have an UNRESOLVED decision but merged through other ACCEPTED links. Whether any UNRESOLVED pair ended up inside one cluster is not measured (carry-over m2).
- Other singletons: 5,609 never compared; 2,679 rejected-only.

### Rejected integrity violations

- `CLUSTER_CONTAINS_REJECTED_PAIR`: 196 pairs. The violating clusters were isolated, which gives **514 isolated mentions**.
- `WORK_DANGLING_VENUE`: 2, reported only.
- All other types: 0, including dangling AUTHORED rows, ID collisions and CONFLICT pairs.
- 312 clusters share an ORCID with another cluster, so ID generation fell back to the next rule.
- Self-pairs dropped: 0. Works without a year: 2.

### Communities: semi-synchronous weighted label propagation

The rule is cap 100, threshold 0.001 and a configured seed. The loop ran 14 rounds.

| Window | Communities | Modularity | stopReason | converged | Rounds to fixed point | Final unstable |
|---|---|---|---|---|---|---|
| all-years | 3,751 | 0.892 | CHANGE_THRESHOLD | false | not reached | 10 (6.45e-4) |
| 2000-2009 | 794 | 0.944 | FIXED_POINT | true | 12 | 0 |
| 2010-2014 | 470 | 0.937 | FIXED_POINT | true | 11 | 0 |
| 2015-2026 | 1,111 | 0.863 | CHANGE_THRESHOLD | false | not reached | 5 (7.08e-4) |
| year-2022 | 109 | 0.948 | FIXED_POINT | true | 8 | 0 |
| year-2023 | 136 | 0.950 | FIXED_POINT | true | 10 | 0 |
| year-2024 | 170 | 0.921 | FIXED_POINT | true | 7 | 0 |

- For comparison, work order 03 used synchronous updates, hit its 30-round cap, and converged in no window. All-years then gave 4,690 communities with modularity 0.861.
- Community sizes: all-years median 3, p90 8, max 78. 5,522 cross-community edges in work order 03; the final run's figure is in the run summary.

### Bridges

These are exact, from community membership: cross-community degree and weight, distinct neighbouring communities, and the participation coefficient P_i = 1 − Σ_c (k_ic / k_i)². The unweighted and weighted forms are kept separate, and P_i is null when k_i = 0. `ResearcherMetrics.bridge` holds the unweighted participation coefficient. Distributions are in the run summary; work order 03 all-years: median 0, p90 0.444, max 0.870.

### K-core

Batch peeling converged. All-years max coreness is 32, with a 66-member core.

### Metric distributions (all-years; min / median / p90 / p99 / max)

| Metric | Distribution |
|---|---|
| P_r | 1 / 1 / 2 / 6 / 31 |
| C_r | 0 / 4 / 10 / 31 / 117 |
| M_r | 0 / 4 / 8 / 20 / 32 |

W_r = T_r, because edge weight = jointPublicationCount; this is checked as an invariant. Per-window distributions are in the run summary.

### Path tests

- 13 benchmark pairs per window, chosen by a seeded rule; 84 exported results; 77 hop rows; 0 PathEvidence errors.
- All-years: 8 sampled pairs FOUND (lengths 3–12; one exactly at the depth bound of 12), 3 DIFFERENT_COMPONENT, 2 same-researcher pairs of length 0.
- 7 same-researcher pairs outside a window have no core status, so they are excluded and counted.
- Sampled path length (K = 32 sources): all-years largest component average 7.03, effective diameter (p90) 10.

### Temporal windows

- Windows: all-years, 2000-2009, 2010-2014, 2015-2026, year-2022, year-2023, year-2024.
- 10 comparisons. Only year-2022 → year-2023 and year-2023 → year-2024 are like-for-like. The rest are flagged DIFFERENT_LENGTH, OVERLAPPING_COVERAGE or NESTED_COVERAGE, each with its inclusion rule recorded: a researcher counts in a window only with a dated work in it, and works without a year are excluded.
- 109,553 researcher-delta rows. Researchers present on only one side get null deltas, never zeros.

### Semantic summaries

- Counts by kind: RESEARCHER_PROFILE 500, COMMUNITY 100, COLLABORATION_PATH 8, WORK 200, TOPIC 12.
- The longest is 1,134 code points; the cap is 4,096.
- A test recomputes every number in every summary from its source tables.

### Load manifests (`load-manifest-v2`, all validated by core)

| Manifest | Entries | Rows | Files |
|---|---|---|---|
| NEPTUNE | 9 | 129,068 | 36 |
| DYNAMODB | 10 | 205,092 | 208 |
| S3_VECTORS | 5 | 820 | 19 |
| S3 | 24 | 343,547 | 311 |

### Reproducibility

The same run manifest was run in two separate sbt processes:
- **35 of 35 tables have matching logical hashes.**
- File-byte hashes match for the 9 CSV tables and differ for the 26 Parquet tables, as expected; they are documented as process-specific.
- Record: `target/spark-graph-r04b/run_id=run-31aba07506103c065d031c07c3fd29ed/_reproducibility.json`.

### Operational evidence

- **Stage DAGs:** `_spark-stage-dags.json` gives, for each logical job, the Spark job IDs and the stages with their names, task counts and parents. Plans are in `_plans/`, for the job 2, 4, 6 and 11 outputs.
- **Run totals (repair 02 run):** 2,207 Spark jobs and 2,209 stages, 0 failed. Shuffle read 1.60 GB, write 1.55 GB.
- **Largest logical jobs:** job 5 (paths) 407 MB shuffle read, 48.8 s; job 8 (k-core) 428 MB; job 6 (communities) 327 MB.
- **Run time:** 172–176 s per slice run (repair 04).
- **Configuration:** `local[*]`, 8 shuffle partitions, 4 output partitions, AQE on.
- **Layout:** windowed tables have 28 files (7 windows × 4); unwindowed tables have 4.
- **Partitioning and shuffle boundaries:** documented in each job object and in the `work-order-02` and `-03` reports.

### Output paths

- Authoritative: `target/spark-graph-r04a/run_id=run-31aba07506103c065d031c07c3fd29ed/` and `target/spark-graph-r04b/…`.
- Superseded and left in place: `target/spark-graph`, `-rerun`, `-r02a`, `-r02b` (partial), `-r02c`.
- All are build output and are not committed.

## EMR readiness

`SparkGraphJob` is one `main` taking a single argument: a spec or run-manifest URI, read through the Hadoop FileSystem. That makes it S3A-ready and refuses existing output.

Still needed:
- the assembly packaging;
- an EMR step definition (infra-engineer);
- S3A output and checkpoint locations;
- the deferred bounded EMR run.

## Carry-overs

### Phase 7, first item (rulings-03)

- **m4.** The DynamoDB sort key and the S3 Vectors metadata use the `window` struct, which cannot be loaded as is. Owners: storage-engineer and spark-engineer (and domain-engineer for the key-mapping rule).
- Phase 7 loaders must key idempotency on `logicalContentHash`, never on `fileContentHash` (work order 07).

### Review minors from work order 06 (rulings-03 item 4)

| ID | Item | Owner |
|---|---|---|
| m2 | UNRESOLVED pairs merged transitively are not measured; a candidate type is `CLUSTER_CONTAINS_UNRESOLVED_PAIR` | spark-engineer; policy by entity-resolution-engineer |
| m3 | Driver-side O(bytes) file hashing and footer reads | spark-engineer |
| m5 | `RunSpec` does not require distinct window bounds or distinct configured pairs | spark-engineer |
| m7 | `constraintPropagation=false` has no regression test and is not in the manifest; tests run with codegen and AQE off | spark-engineer |
| m8 | Unpartitioned top-N `Window` in `SemanticSummaries` | spark-engineer |
| m9 | Checkpoints are never cleaned up | spark-engineer or infra-engineer |
| m10 | Local build identity is `Unknown` (no `buildIdentityResource`) | build-engineer |

### Review minors from work order 07

| ID | Item | Owner |
|---|---|---|
| r1 | No record-level test for a window that did not converge | spark-engineer |
| r2 | Race between concurrent S3A attempts (check-then-act) | spark-engineer; infra-engineer and the human |
| r3 | DECIMAL overflow with ANSI off (unreachable in practice) | spark-engineer |

### Other carry-overs

- **Spark test time.** `sparkAnalytics/test` takes **119 s**, against the about 110 s accepted in rulings-01 item 2. This needs a human ruling, or a later trim. The full `sbt check` grew from 197 s to 398 s this phase.
- **Entity resolution:**
  - 18,637 LLM-band researcher pairs have no v2 decision and stay UNRESOLVED. Covering them would need new, paid adjudication calls, which the human decides.
  - The 196 rejected-pair isolations and the 312 shared-ORCID clusters need review (entity-resolution-engineer).
  - The decision export holds about 165 MB in memory.
- **Contract gaps (domain-engineer):**
  - no core `PathStatus` for a same-researcher pair outside a window;
  - no core contract for temporal deltas, which are therefore in no manifest.
- **Unconfirmed causes:**
  - the work order 05 memory thrash, which has not recurred since the export thread pool was removed;
  - the Spark 4.0.2 optimizer failure behind `constraintPropagation=false`.
- **Phase 5 carry-overs** remain open, for example the Hadoop `recordedPath` fix needed before any S3 or EMR run, and the generic-title work rule.

## Process record

**Hook refusals.** None was retried. Each ended its line of work under control rule 12.
- Phase 6 had these refusals:
  - work order 02 (`source` in a grep);
  - repair 01 (`sed -i`);
  - work order 03 (an `rg` pattern with a backslash and a parenthesis);
  - repair 02 (×2, reads of run-summary paths);
  - repair 03 (×3);
  - the orchestrator (×1, `==> X`).
- Most are known limitation 1 false positives.
- Policy owners: factory-engineer and the human.

**Deviations from the standing instructions:**
- an inline `python3` source edit (work order 02);
- `ps`, `jstack` and `kill` of the agent's own hung JVM (work order 03);
- a `sed -i` attempt (repair 01);
- sbt output piped through `tail` (repair 03).

All are recorded in their reports.

**Orchestrator stop.** The orchestrator stopped a hung background sbt task with TaskStop. Its output is in `wo05-hung-test.output.txt`.

**Interruptions:**
- one API connection error, after which the agent was resumed with its context;
- one environmental `Network is unreachable` failure in a slice run, which was rerun into a fresh root.

**Hooks and formatting.** The PostToolUse format hook did not format agents' edits; the scalafmt CLI is likely not on PATH. Formatter rewrites made through sbt are not recorded by the stop hook (limitation 2). The orchestrator's marker checks covered them every time.

## Files for the human commit

**Modified tracked files:**
- `modules/core/src/main/scala/scholarchain/core/SchemaVersions.scala`
- `modules/core/src/main/scala/scholarchain/core/StableHash.scala`
- `modules/core/src/test/scala/scholarchain/core/WireContractSuite.scala`
- `modules/entity-resolution/src/main/scala/scholarchain/entityresolution/evaluation/AdjudicationReuse.scala`

**New files:**
- core main: `AnalyticsRecords.scala`, `ExportEnums.scala`, `ExportIds.scala`, `LoadManifest.scala`, `LogicalTableHash.scala`
- core tests: `ExportContractSuite.scala`, `ExportFixtures.scala`, `LogicalTableHashSuite.scala`, and 10 `wire/*.json` frozen examples
- `modules/entity-resolution/src/{main,test}/scala/scholarchain/entityresolution/review/decisions/**`
- `modules/spark/src/main/scala/scholarchain/**` and `modules/spark/src/test/**` (scala and resources)
- `docs/agent-runs/phase-06/**`, including the human-placed `rulings-03-prompt.md` and `wo05-hung-test.output.txt`

`human-gate.md` and `commit.txt` are for the human to write.

**Do not commit:** `target/`. That covers the er-decisions, the spark-graph runs, and the checkpoints. Archive the decision JSONL or the run outputs in a later work order if wanted.
