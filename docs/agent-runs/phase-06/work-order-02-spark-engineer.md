# Phase 6, work order 02: Spark foundation, canonical tables, coauthorship graph, breadth metrics, components (jobs 1–4)

Owner: `spark-engineer`
Issued by: orchestrator, 2026-11-17
Territory: `modules/spark/**` only.

This is the first of three Spark work orders. Work order 03 covers jobs 5–8 (paths, communities, bridges, k-core); work order 04 covers jobs 9–11 (temporal analysis, semantic summaries, export and load manifests) and the full local run. Build the foundation here so 03 and 04 extend it rather than rework it. The full phase prompt is `docs/agent-runs/phase-06/prompt.md`.

## Standing instructions (Phase 6, `docs/agent-runs/phase-06/standing-instructions.md`)

- **Reading and searching:** Read, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple patterns). No pipes, no redirects. If a search pattern would need a banned character, re-issue it with a simpler literal pattern; do not try variants after a refusal.
- **sbt:** narrow tasks only, bare, in the foreground, timeout 600000. Never pipe, redirect, or background sbt. Examples: `sbt -batch sparkAnalytics/test`, `sbt -batch "sparkAnalytics/testOnly <suite>"`, `sbt -batch fmt`, `sbt -batch scalafmtCheckAll`, `sbt -batch "sparkAnalytics/Test/runMain <main> <args>"`. **Do not run the full `sbt check`.** One sbt at a time.
- **Refusals:** stop and report `STATUS: BLOCKED-ON` with the verbatim refusal and the policy owner. Do not retry in another form.
- Do not commit. Do not read credentials.

## Spark rules (binding)

- Scala 3, DataFrame and Java APIs only. **No GraphX, no `spark.implicits`, no Scala UDFs, no case-class encoders, no new graph libraries, no new dependencies.** Spark 4.0.2 for Scala 2.13 via `for3Use2_13`, `Provided` (already in `build.sbt`).
- Never collect the graph (edges, nodes, adjacency) to the driver. Driver-side `collect` is allowed only for bounded scalars and small fixed-size summaries; justify each one in a comment.
- Iterative algorithms use checkpointing (reliable checkpoint to a configured directory, or local checkpoint with written justification), with a configured iteration cap and a recorded convergence flag.
- Configuration (paths, windows, iteration caps, partition counts, thresholds) comes from configuration, never hardcoded literals. Use the existing `core` configuration contract where it fits; if `core` needs a new config or record field, stop and report `BLOCKED-ON` with `BLOCKED-ON OWNER: domain-engineer` and the exact change.
- Outputs follow `core` contracts (`CanonicalResearcher`, `AuthorshipRecord`, `PublicationTeam`, `CoauthorEdge`, `ResearcherMetrics`, `GraphNode`, `GraphEdge`, `Venue`, `Institution`, `Topic`, ID functions in `Ids.scala`, `Provenance`). Columns must map 1:1 to those fields where a contract exists.

## Inputs

- Hadoop slice run root: `target/local-pipeline/run_id=run-725dd1e580431baee4b60d47c123bb71/dataset_snapshot=crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13/` (`j07-export/*`, including `author-papers`, `mention-pair-candidates`, `mention-teams`, `works`, `author-mentions`, `venues`, `institutions`, `topics`, `work-topic-links`, `identifier-links`, plus `_run-manifest.json`).
- er-v3 decisions with adjudication v2 from work order 01 (accepted by the orchestrator after a passing full `sbt check`, 890 tests): output root `target/er-decisions/slice-er-v3-adjv2/`, with `researcher-decisions/part-00000.jsonl` (102,900; sha256 `877de2ee…6bcc`), `work-decisions/part-00000.jsonl` (2,505; sha256 `5a38880b…1ed6`), `_decision-manifest.json`, and `_decision-summary.json`. These are `core` `MatchDecision` JSON lines (`sourceId`/`targetId` are mention IDs for researchers, work IDs for works). Researcher outcomes: ACCEPTED 13,257, REJECTED 63,057, UNRESOLVED 26,586, CONFLICT 0. Work outcomes: REJECTED 2,505, so there are no work merges, and the canonical work set is the J07 works as-is. The match path is the first reason code (`MATCH_PATH_…`). Read `docs/agent-runs/phase-06/work-order-01-report.md` for details. Record the decision manifest's hash in your run manifest. Your fixtures must still cover work merges and CONFLICT, even though the slice has none.

## Required work

0. **Foundation.** A Spark job entry point (`main`) usable later as an EMR step and locally, driven by a **run manifest** (input paths and hashes, decision manifest hash, config, window definitions, partition counts, checkpoint dir, code/build identity, run ID derived deterministically from the inputs and config). The job writes the manifest it ran with plus a run summary (counts and invariant failures) next to its outputs. A local runner (test scope) that runs on the slice inputs with `local[*]` from a run manifest.
1. **Canonical researcher and authorship builder (job 1).**
   - Researcher clusters = connected components over `ACCEPTED` researcher decisions only, computed as an iterative DataFrame algorithm (no driver collection). Mentions with no accepted link stay their own canonical researcher. `UNRESOLVED`, `REJECTED`, and `CONFLICT` never merge.
   - Integrity: a cluster that contains a pair with a `REJECTED` or `CONFLICT` decision is an integrity violation. Record each one (cluster, pair, decision) in a rejects/violations table and count it; state in the report how you handle the cluster (do not silently split or keep it without saying so).
   - Count and report unresolved mentions (mentions involved in at least one `UNRESOLVED` decision and not merged), separate from never-compared singletons.
   - Same for works with `ACCEPTED` work decisions → canonical works.
   - Build canonical Researcher, Work, AUTHORED (`AuthorshipRecord`), Venue, Institution, Topic tables. Stable IDs via `core` ID functions; deterministic representative choice for display name.
   - Validate every AUTHORED edge points to an existing researcher and work; count and output violations; a non-zero count is reported, not hidden.
2. **Temporal weighted coauthorship graph (job 2).** Map mention-pair candidates onto canonical researcher IDs; drop self-pairs (count them); canonicalize `researcherA < researcherB`; aggregate per pair and window; store `jointPublicationCount`, first and last collaboration year (`collaborationSpan`), weight (document the formula; default `jointPublicationCount` unless you justify otherwise), and supporting work IDs (bounded `representativeWorkIds` plus a stable pointer to the full list, for example a pair→work table). Configurable year windows (at least: all years, and a list of configured `[from, to]` windows). Handle works with no year explicitly and report the count.
   - Note: a canonical work may now have duplicate mention-level pairs collapsing to one researcher pair; count each logical (pair, work) once.
3. **Breadth and team-size metrics (job 3).** Per researcher and window: P_r, C_r, T_r, A_r, M_r, W_r, and the work IDs responsible for M_r (all ties, deterministically ordered, bounded with a documented cap). Write the definition of each in a doc comment, including how solo papers and team size after resolution are counted. Keep each measure its own column; no combined score.
4. **Connected components (job 4).** Iterative DataFrame min-label propagation (or large-star/small-star) with checkpointing; component ID (stable, for example the minimum researcher ID), component size; summary: number of components, largest component size and fraction of researchers, singleton count (researchers with no coauthor edge in the window).

Write intermediate outputs as Parquet under the run output root; final export layout and load manifests come in work order 04, so keep table writing behind one small writer you can extend.

## Tests (module-owned, `modules/spark/src/test`)

- Tiny hand-checkable fixtures, `local[2]`, **one shared SparkSession per suite** (a shared trait is fine), shuffle partitions small (for example 2). Keep total `sparkAnalytics/test` time small; report it.
- Cover: transitive accepted merge; unresolved/rejected/conflict never merging; a violation cluster; dangling authorship detection; self-pair drop after merge; pair canonicalization and dedup (same pair from two mentions on one work counted once); windows (inclusion boundaries, missing year); every metric on a hand-computed graph including M_r ties; components on a graph with a singleton, a path, and two components; deterministic output on re-run.
- If Spark on Java 17 in the forked test JVM needs JVM flags or settings beyond the existing `forkedTestSettings` (`java17Opens`), **do not edit the build**: stop and report `BLOCKED-ON` with `BLOCKED-ON OWNER: build-engineer` and the exact flags and the failing output.

## Local slice run

After tests pass, run the job once on the slice inputs via the local runner (one narrow `sparkAnalytics/Test/runMain`). Report verbatim: canonical counts (researchers, works, AUTHORED edges, venues, institutions, topics), merged clusters and size distribution, unresolved mention count, integrity violations by type, self-pairs dropped, edge counts per window, missing-year works, component summary, P_r/C_r/M_r distribution (min, median, p90, p99, max), partition counts of the main tables, and the output path. Also explain the partitioning and shuffle boundaries of each job (where joins and aggregations shuffle, what you repartition by, and why).

## Done criteria

- `sbt -batch sparkAnalytics/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- The local slice run completes and writes its run manifest and summary.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`, not `COMPLETE`.
- Files changed, test counts and time, slice results above, output paths. `COMMANDS RUN` lists every tool call.
