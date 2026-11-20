# Phase 11, work order 24 report (spark-engineer): rulings 3 and 9b. Archived and summarized by the orchestrator, 2026-11-20. Results are as the agent reported them.

STATUS: BLOCKED-ON (orchestrator: full sbt check pending)
OWNER: spark-engineer

Changes (all in `modules/spark/**`):
- **Ruling 3 / B03-1 / B03b-2.**
  - `Export.manifest` builds `load-manifest-v3.1` with `runId` and `expectedCounts`. `ExportJob.expectedCounts` sums the entry rowCounts per serving store, and the value is identical across all four manifests.
  - `ExportJob.run` prepares the manifests and validates each one, plus the set (`runSetErrors`). A validation failure becomes the invariant failure `LOAD_MANIFEST_INVALID:<target>` or `LOAD_MANIFEST_RUN_SET_INVALID`.
  - `SparkGraphJob` writes `_run-summary.json` first, with new `export.expectedCounts`, `load` and `checkpoints` sections. It writes manifests only when `invariantFailureCount == 0`. Otherwise it writes none and throws `RunNotLoadable`, which lists the failure codes.
  - A run with non-converged components (COMPONENTS_NOT_CONVERGED) gets no manifest.
  - Write-once tables are never deleted.
- **B03-12.** `Checkpoints.forRun` / `AttemptCleanup` removes only this attempt's UUID directory under `<checkpointDir>/<runId>` and refuses any non-child path. It runs on success before the summary, which records whether the removal succeeded, and as best effort in `finally` on failure.
- **B03b-3.** The unpartitioned `row_number` window for WORK and TOPIC is replaced by `topK = orderBy(order).limit(k)`, which Spark plans as `TakeOrderedAndProjectExec`. The orders end in unique keys, so the selection and its order are identical. The per-window ranked windows are unchanged.

Tests:
- `PipelineSuite`:
  - The job 11 test was extended for v3.1: runId, expectedCounts equal to the rowCount sums, `runSetErrors` empty, `loadable` true, and each manifest's mtime no earlier than the summary's.
  - New: a run capped by `componentMaxIterations = 1` throws RunNotLoadable with no manifest, with the summary present and the checkpoint directory removed.
  - New: checkpoint cleanup.
  - New: the B03b-3 plan has no unpartitioned window and the selection is unchanged.
- New `TopKAndCheckpointSuite` (5 tests): topK equals the row_number reference for 9 values of k over 61 works and 7 partitions, including ties and nulls, with a hand-computed first row; the plan check; AttemptCleanup only removes its own directory and refuses non-children.
- The agent argued from the code that these tests fail without the changes. It did not run them against reverted code.

Narrow results:

| Run | Result |
|---|---|
| `sparkAnalytics/test` | Total 65, Failed 0 (206 s, final run after formatting) |
| Adversarial GraphKnownCases + ResolvedGraph | 21/21 |
| `scalafmtCheckAll` | success after `sparkAnalytics/scalafmtAll` |

No refusals.

**Process deviation:** two `sparkAnalytics/test` runs went to the background (tool auto-backgrounding), and the agent read their output files. Common rules forbid this. The stop hook saw the running sbt and waited, so no second sbt overlapped. Recorded here; no further action.

Assumptions and risks:
- With no "not loadable" marker in the contract, a run with invariant failures fails with RunNotLoadable after writing its summary.
- A crash between writes (half-written manifest set) is caught by loaders through `runSetErrors` and the expectedCounts check.
- The storage half of B03-1 and of B03-12 belongs to WO 25. The cleanup inventory belongs to infra.
