# Phase 6, work order 06: independent review of the Phase 6 diff (single review round)

Owner: `code-reviewer`
Issued by: orchestrator, 2026-11-17
Mode: read only (Read, Grep, Glob). Write nothing.

## Scope

This is the whole Phase 6 working-tree change against `HEAD` (`0c1a7ce`). Nothing is committed. The standing instructions allow one review round; after it, only true majors are repaired and everything else becomes a carry-over. Classify each finding's severity carefully, because that classification decides what gets repaired.

**Modified tracked files**

| File | Size of change |
|---|---|
| `modules/core/src/main/scala/scholarchain/core/SchemaVersions.scala` | +23 |
| `modules/core/src/test/scala/scholarchain/core/WireContractSuite.scala` | +23 / −1 |
| `modules/entity-resolution/src/main/scala/scholarchain/entityresolution/evaluation/AdjudicationReuse.scala` | +53 / −9 |

**New, untracked files**

- `modules/core/src/main/scala/scholarchain/core/`: `AnalyticsRecords.scala`, `ExportEnums.scala`, `ExportIds.scala`, `LoadManifest.scala`
- `modules/core/src/test/`: `ExportContractSuite.scala`, `ExportFixtures.scala`, and 10 `resources/wire/*.json` frozen examples
- `modules/entity-resolution/src/{main,test}/scala/scholarchain/entityresolution/review/decisions/**`: the slice-wide decision export
- `modules/spark/src/main/scala/scholarchain/spark/**` and `modules/spark/src/test/**`: the whole Spark pipeline

## Context to read

- `docs/agent-runs/phase-06/prompt.md`, `standing-instructions.md`, `rulings-01.md`
- Work order reports: `work-order-01-report.md`, `-02-`, `-03-`, `-04-`, `-05-`, `repair-01-report.md`, `repair-02-report.md`
- Work orders: `work-order-02-spark-engineer.md` (its Spark rules section is binding), `work-order-05-spark-engineer.md`
- `CLAUDE.md` invariants: module boundaries, provenance, configuration, determinism, bounded runtime, and the Spark runtime rules (no `spark.implicits`, no Scala UDFs, no case-class encoders, DataFrame/Java APIs, S3A)

## Test evidence (you have no shell; this was pasted by the orchestrator)

The orchestrator's full `sbt -batch check` finished at 8:26:52 PM, exit 0, total 370 s. Format checks, `verifyLedger` and `verifyJdkGuard` passed.

| Project | Passed | Failed | Errors |
|---|---|---|---|
| core | 524 | 0 | 0 |
| entityResolution | 301 | 0 | 0 |
| sparkAnalytics | 50 | 0 | 0 |
| hadoop | 118 | 0 | 0 |
| contracts | 4 | 0 | 0 |
| adversarial | 47 | 0 | 0 |

`markTestRun` updated the marker, and no module file is newer than it.

## Review focus (in addition to your standard checklist)

1. **Spark rules.**
   - Any GraphX, `spark.implicits`, Scala UDF, case-class `Encoder`, or new dependency.
   - Any driver-side collection of graph-sized data (edges, nodes, adjacency, full tables). Check every `collect`, `collectAsList`, `toLocalIterator`, `take`, and `head` for whether it is bounded.
   - The driver-side file hashing and footer reads in `ExportWriter`/`ExportJob`: is the driver work bounded by file count only?
2. **Iterative algorithms**: connected components, cluster resolution, BFS, label propagation, coreness.
   - Correctness on edge cases.
   - Checkpointing and `Checkpoints.reliable`.
   - Iteration caps, and reporting of convergence or non-convergence.
   - The semi-synchronous label-propagation convergence argument in `CommunityDetection` (it relies on integer weights; confirm that holds).
3. **Entity integrity.**
   - Cluster formation from ACCEPTED decisions only.
   - The ISOLATE handling of clusters that contain a REJECTED pair.
   - The ORCID uniqueness guard in researcher IDs.
   - Unresolved mentions never merged.
   - Over-merging risk.
4. **Graph correctness.**
   - Pair canonicalization and dedup; self-pair drop.
   - Window inclusion boundaries; works without a year.
   - Each of P_r, C_r, T_r, A_r, M_r and W_r against its documented definition; M_r ties.
   - Participation coefficient (unweighted and weighted, never mixed), and null when k = 0.
   - Coreness peeling equivalence.
5. **Contracts.**
   - Exported tables conform 1:1 to the new `core` contracts.
   - Path status mapping.
   - `PathEvidence` checks.
   - Load manifests: relative paths, no physical locations, `TableContentHash`.
   - Core additions are additive only.
6. **Reproducibility.**
   - Parquet `TableContentHash` differs across JVM processes (`repair-02-report.md`). Assess the agent's cause analysis against the code you can read.
   - Assess the severity: does it break the "every run reproducible from a run manifest" requirement, or the core contract's meaning?
   - Name the owner of the fix: domain-engineer (contract) or spark-engineer (writer).
7. **Semantic summaries.**
   - Every rendered number traces to a computed column.
   - The test would fail on an invented number.
   - Untrusted titles are sanitised and never act as template directives.
   - The 4,096 cap.
8. **Temporal analysis.** Inclusion-rule flags; no like-for-like claims across incompatible windows; FROM_ONLY/TO_ONLY researchers get no zero deltas.
9. **Entity-resolution export.**
   - The `reusable` refactor of `AdjudicationReuse` keeps `overlay` behaviour unchanged.
   - No gold or label reads.
   - Determinism.
   - No transport constructed, so no model call is possible.
10. **Tests that would pass if the behaviour broke.** Weak assertions, and tests that check only within one JVM what they claim for reproducibility.
11. **Configuration and hardcoding.** Thresholds, caps, seeds and windows come from the run spec. `spark.sql.constraintPropagation.enabled=false` (work order 02 risk 1) is set without a regression test: assess it.
12. **Ownership.** Every changed path lies in its owner's territory (spark, core, entity-resolution only).

## Report

Return `VERDICT: APPROVE` or `VERDICT: REQUEST_CHANGES`. Give each finding:
- severity: blocker, major, minor, or nit;
- file and line;
- the failing input or scenario;
- the expected impact;
- the owning agent.

List majors and blockers first. Keep verified findings separate from unverified concerns.
