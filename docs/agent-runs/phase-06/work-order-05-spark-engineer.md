# Phase 6, work order 05: label-propagation convergence, temporal analysis, semantic summaries, export and load manifests, full local run (jobs 6 fix, 9–11)

Owner: `spark-engineer`
Issued by: orchestrator, 2026-11-17
Territory: `modules/spark/**` only.

This is the last Spark work order of the phase. Read these first:
- `docs/agent-runs/phase-06/prompt.md` (the full prompt: jobs 9–11, the operational requirements, and the report list);
- `work-order-02-report.md`, `repair-01-report.md`, `work-order-03-report.md`;
- `work-order-04-report.md`: the new `core` contracts. Their sources are under `modules/core/src/main/scala/scholarchain/core/` (`AnalyticsRecords.scala`, `LoadManifest.scala`, `ExportIds.scala`, `ExportEnums.scala`).

## Standing instructions and Spark rules

The "Standing instructions" and "Spark rules" in `work-order-02-spark-engineer.md` apply unchanged, and so do the lessons in `work-order-03-spark-engineer.md`. In addition:
- **Bash** is only for narrow sbt tasks in the foreground (timeout 600000) and plain single read-only commands. No `kill`, `jstack`, `ps`, or background runs. If a run hangs or exceeds the timeout, stop and report `BLOCKED-ON` with what you saw. Do not diagnose it with process tools.
- **Edits** are made only with Write and Edit.
- **A refusal** ends that line of work (control rule 12). Report it verbatim.
- Do not commit. Do not run the full `sbt check`.

## Part A: label-propagation convergence (job 6 repair)

Work order 03's synchronous label propagation hit its 30-round cap without converging in every window of the slice. The last-round change fractions were 0.036–0.166, caused by tied vertices swapping labels. Job 9 compares community membership across windows, so it needs stable communities.

1. Replace the synchronous update with a deterministic **semi-synchronous** update that removes two-cycles. It must stay label propagation, as the standing instructions require. Acceptable options:
   - in each round, update only the vertices whose `sha2(seed:round:vertexId)` selects them (for example, half the vertices), with the seed taken from config;
   - or a deterministic colouring-based schedule (Cordasco–Gargano style).

   Document the choice, its convergence argument and its limitations. Keep the tie-break deterministic.
2. Keep the cap, the threshold, the convergence flag and the change-fraction reporting.
3. Tests:
   - the work order 03 bipartite oscillation case must now converge;
   - two cliques joined by one edge must still give two communities;
   - results must be deterministic across partition counts.
4. On the slice, report per window: iterations, convergence, final change fraction, community count, modularity, and the size distribution. Show these next to the work order 03 numbers. If some window still does not converge, report it honestly. Do not loosen the threshold just to declare convergence.

## Part B: jobs 9–11

9. **Temporal analysis (job 9).**
   - Recompute the selected metrics per configured window, using the existing windows plus configurable yearly snapshots for a configured year range.
   - For consecutive windows, and for each window against all-years, measure per researcher:
     - change in distinct coauthors (C_r) and in team sizes (A_r, M_r);
     - component membership change: same largest component or not, and the change in component size;
     - community membership change, using the overlap or Jaccard of the researcher's community members between windows, since community IDs are not stable across windows. Document the choice;
     - change in bridge behaviour (participation coefficient, distinct neighbouring communities).
   - Aggregate distributions per window pair.
   - **Inclusion rules.** State them explicitly in the output and the report: a researcher exists in a window only if they have a dated work in it; works without a year are excluded; windows differ in length. Flag every comparison between windows of different lengths or overlapping coverage with a recorded limitation, and do not present those comparisons as like-for-like.
10. **Semantic summaries (job 10).**
    - Produce `core` `SemanticSummary` records: `RESEARCHER_PROFILE`, `COMMUNITY`, `COLLABORATION_PATH` (for benchmark paths that were FOUND), `WORK`, and `TOPIC`, for a bounded, configured selection, for example researchers in the largest component plus the top communities.
    - Render the text with Spark SQL string functions from versioned templates (`templateVersion`). Every number in the text must come from a computed column, and every summary lists its evidence IDs.
    - Write a test that recomputes each rendered number from the source tables. It must fail if the text contains any number that does not trace back to its evidence.
    - Treat source titles as untrusted text: bounded length, control characters stripped. They never act as template directives.
    - Respect `SemanticSummary.MaxTextCodePoints` and any configured cap.
11. **Export (job 11).**
    - Write partitioned Parquet tables conforming 1:1 to the `core` contracts. The work order 04 report lists the required renames, `pathResultId`, the status mapping (`NO_PATH`/`EXHAUSTED` → core statuses, with nothing exported that has no core status), the algorithm fields on communities, and a per-component `ComponentRecord` table. Drop the extension columns from the contract tables, or keep them only in clearly separate Spark-internal tables.
    - Tables: nodes (Researcher, Work, Venue, Institution, Topic as `GraphNode`, plus the typed tables), edges (AUTHORED, COAUTHOR, and the work → venue/topic edges that exist, as `GraphEdge`), coauthor edges, metrics, communities and membership, cross-community edges, components, bridges, path results and hops, semantic summaries, and temporal deltas.
    - Partition by window where the table is windowed.
    - Neptune: also write openCypher bulk-load CSV for nodes and edges (`CSV_NEPTUNE_OPENCYPHER`), with headers per the Neptune openCypher load format.
    - Load manifests: one `core` `LoadManifest` per target (`NEPTUNE`, `DYNAMODB`, `S3_VECTORS`, `S3`), with row counts, file counts, `TableContentHash`, relative paths only, and the run-manifest hash. Validate each one with the core validator before writing it; a validation error fails the run.
    - Validate every exported contract row with the core validators, sampled with a configured cap, plus full-table invariant checks done with aggregations. The cross-check `PathEvidence.errors` must pass on every exported path.

## Part C: full local run and operational evidence

1. The job runs only from a run manifest, as now. The main `SparkGraphJob` must take the spec location as an argument and stay usable as an EMR step later: `s3a://` URIs must work through Hadoop FileSystem APIs. No AWS call is made in this phase.
2. Run the full pipeline (jobs 1–11) on the slice **twice** from the same run manifest. Compare the `TableContentHash` of every exported table between the two runs and report whether they are identical. If any differ, name each one and give the cause.
3. Capture operational evidence programmatically into the run summary or a sibling file. Do not scrape logs.
   - **"Stage DAGs":** for each logical job (1–11), the Spark job IDs, the stage count, stage names, and parent-stage IDs from the listener.
   - Also save `explain("formatted")` text of the main physical plans for the jobs 2, 4, 6 and 11 outputs to files in the run directory.
   - Partition counts per table.
   - Shuffle read and write totals per logical job.

## Tests and budget

- Hand-checkable fixtures; extend the single `beforeAll` pipeline, adding no extra full runs. Unit tests run on small in-memory tables.
- Keep `sparkAnalytics/test` at or below about 90 s in isolation; it is 75 s now. The full check has grown from 197 s to 334 s this phase. Report the before and after times.
- Cover:
  - Part A convergence;
  - temporal deltas on a two-window fixture with hand-computed values, including a researcher absent from one window;
  - the inclusion-rule flags;
  - summary number tracing and the untrusted-title sanitisation;
  - exported rows decoded and validated by core, for every contract table;
  - manifest validation and hashes;
  - Neptune CSV headers and row counts;
  - status mapping;
  - determinism of the exported content hashes.

## Report

Include everything that `prompt.md` lists under "Report":
- stage DAGs;
- partition counts;
- shuffle metrics;
- graph counts;
- component counts;
- community counts (before and after Part A);
- metric distributions;
- path-test results;
- temporal windows and delta distributions, with limitations;
- rejected integrity violations;
- semantic-summary counts by kind;
- load-manifest summaries;
- output paths;
- the reproducibility comparison.

Also report the EMR-readiness of `SparkGraphJob`: its arguments, what is still needed for an EMR step, and what is deferred.

## Done criteria

- `sbt -batch sparkAnalytics/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- Both slice runs complete.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`. `COMMANDS RUN` lists every tool call.
