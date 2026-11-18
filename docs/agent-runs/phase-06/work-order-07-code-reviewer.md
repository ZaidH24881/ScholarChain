# Phase 6, work order 07: re-review of M1, m6 and m1 only

Owner: `code-reviewer` (a fresh instance)
Issued by: orchestrator, 2026-11-17
Mode: read only (Read, Grep, Glob). Write nothing.

## Scope (rulings-03 item 1)

Re-review **only** these three findings from `docs/agent-runs/phase-06/work-order-06-review-report.md`:

- **M1:** Parquet content hash not reproducible across processes. Repaired by:
  - repair 03 (core): `LogicalTableHash`, `load-manifest-v2`;
  - repair 04 (spark): `LogicalHash.scala`, `ExportWriter`, `Export`, `ExportJob`, and the tests.
- **m6:** recursive delete of run output. Repaired in repair 04: `SparkGraphJob`, `TableWriter`, `RunSpec`.
- **m1:** `converged` and `iterations` on each window's `CommunityRecord`. Repaired in repair 04: `CommunityDetection`, `GraphMeasures`. The required behaviour is `rulings-03.md` item (b), with the orchestrator's stated reading in the same file.

Do not raise new findings outside these three, unless a repair introduced a blocker or major regression in the code it touched. If it did, report it as a regression of the repair.

## Read

- **Rulings:** `docs/agent-runs/phase-06/rulings-02.md` and `rulings-03.md`.
- **Repair orders and reports:** `repair-03.md`, `repair-03-report.md`, `repair-04.md`, `repair-04-report.md`.
- **Core:** `modules/core/src/main/scala/scholarchain/core/LogicalTableHash.scala`, `LoadManifest.scala`, `ExportIds.scala`, `SchemaVersions.scala`; `modules/core/src/test/scala/scholarchain/core/LogicalTableHashSuite.scala`, `ExportContractSuite.scala`; `modules/core/src/test/resources/wire/load-manifest.json`.
- **Spark main:** `modules/spark/src/main/scala/scholarchain/spark/LogicalHash.scala`, `ExportWriter.scala`, `Export.scala`, `ExportJob.scala`, `SparkGraphJob.scala`, `TableWriter.scala`, `RunSpec.scala`, `CommunityDetection.scala`, `GraphMeasures.scala`.
- **Spark tests:** `modules/spark/src/test/scala/scholarchain/spark/LogicalHashSuite.scala`, `PipelineSuite.scala`, `GraphAlgorithmsSuite.scala`, `LocalSliceRun.scala`.
- **Cross-process record:** `target/spark-graph-r04b/run_id=run-31aba07506103c065d031c07c3fd29ed/_reproducibility.json`.

## Questions to answer

**M1**
- Does the Spark expression encoding match the core canonical encoding for every field type that exported contract tables actually use: nested records, Option, Vector, Map, enums, Long against Int, and Double?
- Do any types escape the tests?
- Is the aggregate exact, with no overflow in DECIMAL(38,0)?
- Is only one row collected to the driver?
- Are partition columns excluded consistently on both sides?
- Does the cross-process record support "every run reproducible from a run manifest" at the logical level?
- Is the core contract change sound? Consider the v2 bump, the validator rules, and whether frozen committed examples stay unchanged.

**m6**
- Is any delete or overwrite of existing run output left anywhere in the job, the writers, or checkpointing?
- Is the refusal made before anything is written?
- Is the race between two concurrent attempts closed, or only narrowed? Say which.

**m1**
- Does `converged` equal FIXED_POINT for each window?
- Are `iterations` and the new `algorithmParameters` correct for each window?
- Are labels unchanged?
- Do the tests fail when the flag is wrong?

## Test evidence (pasted by the orchestrator; you have no shell)

The orchestrator's full `sbt -batch check` finished at 9:23:56 PM, exit 0, in 398 s. Format, ledger and JDK-guard checks passed. `markTestRun` updated the marker, and no module file is newer than it.

| Project | Passed | Failed |
|---|---|---|
| core | 548 | 0 |
| entityResolution | 301 | 0 |
| sparkAnalytics | 56 | 0 |
| hadoop | 118 | 0 |
| contracts | 4 | 0 |
| adversarial | 47 | 0 |

## Report

- Give a `VERDICT` of `APPROVE` or `REQUEST_CHANGES`.
- For each of M1, m6 and m1, say `RESOLVED`, `PARTIALLY RESOLVED` or `NOT RESOLVED`, with evidence (file and line).
- List any regressions with severity, file and line, failure input, impact, and owner.
- Keep verified findings and unverified concerns separate.
