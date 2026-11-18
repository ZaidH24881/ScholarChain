# Phase 6, work order 06: code review report (orchestrator record of the `code-reviewer` final report, summarized)

- **Status:** `COMPLETE`
- **Verdict:** **`REQUEST_CHANGES`**. One major finding, all others minor.

## Major

**M1. Parquet `TableContentHash` is not reproducible across JVM processes.**

- **Where:** `ExportWriter.scala:107-126` and `:161`; core `ExportIds.scala:150-162` (`TableContentHash` over data-file bytes) and `:121-135` (`LoadManifestId` derived from target, runId, runManifestHash and policyVersion, not from content); test `PipelineSuite.scala:473-477`, which runs both runs in one JVM.
- **Failure input:** the same run manifest, run in two JVM processes. All 26 of 26 Parquet hashes differ, while all 9 CSV hashes match (`repair-02-report.md`).
- **Impact:**
  - The same `manifestId` appears with different `contentHash` values. A loader that is idempotent on the ID, or that skips unchanged tables, breaks.
  - "Every run reproducible from a run manifest" cannot be shown for Parquet; work order 05 Part C.2 failed.
  - Row-level equality across processes was never compared.
  - The in-JVM test passes by construction, so it cannot catch this.
  - The code matches the core definition. The defect is that the byte-level definition is unstable for Parquet.
- **Owners:**
  - `domain-engineer`: a format-independent logical hash, for example over the canonical core JSON of each row in key order, or a byte hash scoped explicitly next to a new logical hash.
  - `spark-engineer`: implement it in `ExportWriter`, and add a test or recorded evidence that does not rely on in-JVM identity.
- **Reviewer's cause assessment:** consistent with the code (equal sizes, only footer bytes differ). The parquet-mr `HashSet` cause is plausible but not verified.

## Minor (carry-overs under the standing instructions)

| # | Finding | Where | Owner |
|---|---|---|---|
| m1 | `CommunityRecord.converged=true` and a global `iterations` value are copied to every window, including all-years and 2015-2026, which stopped below the threshold with 10 and 5 vertices still unstable. The fixed-point and stop rounds for each window are only in the summary. | `GraphMeasures.scala:339-340`, `CommunityDetection.scala:221,228` | spark-engineer (domain-engineer if a field is needed) |
| m2 | A mention pair decided UNRESOLVED but merged transitively through ACCEPTED links is not recorded. The count of 4,240 measures mentions, not pairs. Proposed new non-isolating violation type: `CLUSTER_CONTAINS_UNRESOLVED_PAIR`. | `ClusterResolution.scala:88-98`, `SparkGraphJob.scala:269-270` | spark-engineer; policy review by entity-resolution-engineer |
| m3 | The driver hashes all input and export bytes serially: O(total bytes). | `ExportWriter.scala:86-126`, `RunResolution.scala:124-138,182-186` | spark-engineer (domain-engineer if the contract changes) |
| m4 | The DynamoDB sort key, and the S3 Vectors metadata, use the struct `window`, which cannot be loaded as is. | `Export.scala:505-549,798-799` | domain-engineer, then storage-engineer |
| m5 | `RunSpec` does not require distinct window bounds or distinct configured pairs. Duplicates would collide `CoauthorEdgeId` and `PathResultId` across windows (latent; the slice is unaffected). | `RunSpec.scala:386-390,407-412` | spark-engineer |
| m6 | `overwrite: true`, or an incomplete earlier attempt, makes the job run `fs.delete(rootPath, true)` with no data-destruction gate. A concurrent EMR retry could delete another attempt's output. | `SparkGraphJob.scala:107-113` | spark-engineer; infra-engineer and the human for the gate |
| m7 | `constraintPropagation=false` has no regression test and is not recorded in the run manifest. Tests run with codegen and AQE off, but the slice runs AQE on. | `SparkGraphJob.scala:122,859-866`, `SparkTestSession.scala:26,28` | spark-engineer |
| m8 | An unpartitioned `Window.orderBy` for top-N sends all rows to a single partition. | `SemanticSummaries.scala:503,613` | spark-engineer |
| m9 | Reliable checkpoints are never cleaned up, so storage grows on every EMR run. | `SparkGraphJob.scala:123` | spark-engineer or infra-engineer |
| m10 (nit) | Local runs fall back to an `Unknown` build identity, so a code change does not change the run ID. | `RunResolution.scala:45,77` | build-engineer, spark-engineer |

## Checked and found correct (reviewer)

- **Spark API rules:** no GraphX, `spark.implicits`, UDFs, encoders, `.as[...]` or RDD transforms. Every `collect()` is bounded.
- **Algorithms:**
  - connected components with the min-label shortcut;
  - the label-propagation convergence argument, which holds because weights are integer-valued doubles;
  - coreness, by peeling;
  - BFS, with a deterministic shortest path;
  - caps and convergence flags; loop checkpoints.
- **Entity resolution:**
  - Clusters are built from ACCEPTED decisions only, and ISOLATE prevents over-merge.
  - The ORCID and OpenAlex guards hold, and ID collisions are checked.
- **Graph:**
  - pair canonicalization, deduplication, and self-pair drop;
  - window bounds, and works without a year;
  - the definitions of P, C, T, A, M and W.
- **Participation coefficient:** the weighted and unweighted forms stay separate; null when degree is 0.
- **Export and contracts:**
  - contract columns only;
  - status mapping, including the excluded statuses;
  - `PathEvidence` checked on every path;
  - relative manifest paths;
  - core changes are additive.
- **Temporal:** inclusion flags; null deltas, never zeros; the Jaccard computation.
- **Summaries:**
  - Numbers come from columns, and the text uses `Locale.US`.
  - Titles are cleaned and quoted, never used as a format string.
  - The text cap is enforced.
  - Caveat: the tracing test recomputes mostly from the written tables.
- **Entity-resolution export:** `overlay` is unchanged in behaviour; it reads no labels, builds no transport, and sorts its output.
- **Ownership:** every changed path is inside its owner's territory.

## Reviewer's limits

Read only.
- **Files not read:** `TemporalJob`, `ContractRows`, `RunStatistics`, `Plans`, `Persisted`, `Violations`, `RunContext`, `DecisionExportMain`, `DecisionExportSuite`, `ExportContractSuite`, `ExportFixtures`, `ExportEnums`, and most suite bodies.
- **No git diff:** "additive only" was judged from the current file contents.
- **Unverified:** the parquet-mr cause; how `overlay` behaved before the refactor.

## Reviewer's next gate

1. `domain-engineer` repairs the contract.
2. `spark-engineer` repairs the writer and the test.
3. A fresh `code-reviewer` re-reviews M1.
4. The minor findings are carried over.
