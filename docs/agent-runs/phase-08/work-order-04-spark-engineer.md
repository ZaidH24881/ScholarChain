# Phase 8, work order 04: slice rerun with every canonical work as a paper unit

Owner: `spark-engineer`
Issued by: orchestrator, 2026-11-18
Territory: `modules/spark/**` only. Output under the repository-root `target/` (build scratch).

Read `docs/agent-runs/phase-08/standing-instructions.md` first (Read plus plain single read-only commands, `rg -F` with simple literal patterns only; narrow sbt only, bare, foreground, timeout 600000, one at a time, never the full `sbt check`; Write/Edit for edits; no process tools; 8 GB RAM, no parallel JVMs; a refusal ends that line of work; do not commit).

## Why

Human ruling `docs/agent-runs/phase-08/rulings-01.md`: Spark stays the single renderer of vector texts. The Phase 8 corpus is the Phase 6 semantic summaries plus one paper unit per canonical work, rendered by your existing `work-summary-v1` template (title, venue, year, authors, topics; no abstracts, because OpenAlex abstracts were never fetched). The Phase 7 slice run (`target/spark-graph-p7a/run_id=run-31aba07506103c065d031c07c3fd29ed`, see `docs/agent-runs/phase-07/work-order-03-report.md`) rendered only 200 `WORK` summaries because `summaries.workLimit` is 200 in `modules/spark/src/test/resources/local-slice-spec.json`. The slice has 5,421 canonical works.

## Required

1. Rerun the Phase 7 slice from the same inputs with every summary setting unchanged except `workLimit`, which must cover every canonical work (at least the canonical-work count). Do it through configuration only: either a new spec file next to the existing one (for example `local-slice-spec-p8.json`) or another configuration-only route; do not change the existing spec's values that existing tests depend on, and do not change any template or rendering code. If a code change turns out to be required (for example a hard cap or a validation bound on `workLimit`), stop and report it rather than widening the scope.
2. Write the run to a new directory, for example `target/spark-graph-p8/`. Do not touch earlier run directories.
3. Verify and report from the run's own outputs:
   - invariant failure count (must be 0) and that all four load manifests are valid `load-manifest-v3`;
   - `S3_VECTORS` manifest rows per entry (researcher-profile, community, collaboration-path, work, topic) and the total;
   - the number of canonical works without a `WORK` summary and why (for example works without authors or without a year), if any;
   - the longest summary text in code points per kind, against `summaries.maxTextCodePoints`;
   - the run ID, the run root, the manifest IDs, and the wall-clock time.
4. Do not add tests unless the configuration route needs one; if you add one, keep it small (the `sparkAnalytics/test` time was 140 s in Phase 7). You do not need to run `sparkAnalytics/test` if you change no source under `modules/spark/src/main` or `src/test/scala`; say which you changed.

## Done criteria

- The slice run exits 0 with 0 invariant failures.
- If you changed any source or build-recorded file (a JSON under `src/test/resources` counts as `modules/**`), `sbt -batch scalafmtCheckAll` passes after it and you report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- `COMMANDS RUN` lists every tool call.
