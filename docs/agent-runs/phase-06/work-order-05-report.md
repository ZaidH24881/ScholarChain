# Phase 6, work order 05: report (orchestrator record of the agent's final report, summarized)

- **Agent:** `spark-engineer`
- **Status:** `BLOCKED-ON` (orchestrator). A test run hung, and the agent stopped as the work order instructs. It used no process tools.

## Hung run

- `sbt -batch sparkAnalytics/test` started in the foreground at 19:34:50. The harness moved it to the background after 180 s, as task `baey7rfap`.
- Seven suites passed, 31 tests.
- About 10 s into PipelineSuite, the log began repeating `WARN TaskMemoryManager - Failed to allocate a page (33554416 bytes), try again` and `Retried waiting for GCLocker too often`. It was still repeating at 19:39:17.
- The stop hook then refused the agent's stop, because sbt PID 15292 was still running.
- The output is archived at `docs/agent-runs/phase-06/wo05-hung-test.output.txt` (copied by the human; see `rulings-01.md`).
- **Orchestrator action:** stopped task `baey7rfap` with the harness TaskStop tool (`Successfully stopped task: baey7rfap (sbt -batch sparkAnalytics/test)`). Afterwards `pgrep` found no sbt or test JVM.
- **Suspected causes (agent, unproven):**
  - the fixture `checkpointInterval` was changed 2 → 5; it is now reverted to 2, but the revert is untested;
  - a new, untested thread pool for job 11 (`exportParallelism`).

## Last verified state

- 19:33:24: `sparkAnalytics/test` passed 49/49 in 112 s. The budget was about 90 s; before this work order it was 75 s.
- On the fixture:
  - invariant failures 0;
  - export validation errors 0, PathEvidence errors 0, referential errors 0;
  - all 4 load manifests valid;
  - all 35 export content hashes (26 Parquet, 9 CSV) reproduced on re-run.

## Implemented (agent)

### Part A: label propagation

- **Update rule.** Round 1 is synchronous. From round 2, only a seeded independent set of unstable vertices updates: a vertex updates when its key `(sha2(seed:round:id), id)` is below every unstable neighbour's key.
- **Convergence argument.** The weight of same-label edges grows by at least 1 in each applied round, so the algorithm converges within 1 + m rounds.
- **Configuration.** New `communities.seed`. The slice iteration cap was raised from 30 to 100; the 0.001 threshold is unchanged.
- **Tests.** The bipartite case now converges. Two cliques still give two communities. Results are invariant to the partition count.

### Job 9: temporal analysis

- Yearly snapshot windows.
- Comparisons between consecutive configured windows, consecutive yearly snapshots, and the baseline against every window.
- Each comparison carries the flags `differentLength`, `overlappingCoverage`, `nestedCoverage` and `likeForLike`, limitation codes, and the inclusion-rule text.
- A researcher present in only one of the two windows gets no deltas.
- Community change is measured as the Jaccard index of co-members.

### Job 10: semantic summaries

- Five templates, from `researcher-profile-v1` to `topic-summary-v1`.
- Every number in a summary comes from a computed column. A test recomputes every rendered number, and a tampered number fails it.
- Untrusted text is sanitised.

### Job 11: export

- 24 core contract Parquet tables, plus 9 Neptune openCypher CSV tables.
- 4 load manifests, validated by core.
- Status mapping: `NO_PATH`, and a same-researcher pair that falls outside a window, are counted and not exported.
- Sampled and full validation, referential checks, and `PathEvidence` checks.

### Part C: run evidence (code only)

- Written but not exercised on the slice: `_spark-stage-dags.json`, shuffle totals per logical job, `_plans/*.txt`, and partition counts per table.
- `SparkGraphJob` takes a single argument (a spec or run manifest), read through Hadoop FileSystem, so `s3a://` paths work.

## New files

**Main sources:** `TemporalAnalysis`, `TemporalJob`, `SemanticSummaries`, `Export`, `ExportJob`, `ExportWriter`, `Plans`.

**Tests:** `TemporalAnalysisSuite`, `SummaryTextSuite`.

**Modified:**
- main: `CommunityDetection`, `RunStatistics`, `GraphMeasures`, `SparkGraphJob`, `RunSpec` (now spec `spark-run-spec-v2`), `ContractRows`, `SparkIds`, `TableWriter`, `Inputs`, `RunResolution` (now `scholarchain-spark-graph-v3`);
- tests: `GraphFixture`, `GraphAlgorithmsSuite`, `PipelineSuite`, `RunSpecSuite`, `SparkIdsSuite`, `LocalSliceRun` (new `--output-root` and `--compare-to` flags, writes `_reproducibility.json`), and the `local-slice-spec.json` resource.

## Agent-reported risks

1. The cause of the memory thrash is unconfirmed.
2. The test time is over budget: 112 s against about 90 s.
3. A same-researcher pair outside a window has no core `PathStatus` (owner: domain-engineer).
4. Temporal deltas have no core contract, so they appear in no load manifest (owner: domain-engineer).
5. The label-propagation cap was raised from 30 to 100; this needs review.
6. Driver-side file hashing and footer reads need a scalable alternative for EMR.
7. Data shape notes for storage-engineer:
   - The DynamoDB sort key is the `window` struct, so it must be mapped to a string.
   - `COAUTHORED_WITH` is stored directed A→B.

## Next

Repair 02 (`repair-02.md`) goes to a fresh `spark-engineer` to verify the tree, finish the format check, and do both slice runs.
