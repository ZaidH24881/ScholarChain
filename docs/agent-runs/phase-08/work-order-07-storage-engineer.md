# Phase 8, work order 07: repair review major M1 (model change skipped by the vector loader)

Owner: `storage-engineer`
Issued by: orchestrator, 2026-11-18
Territory: `modules/storage/**` only. Do not edit `modules/core` or `modules/rag`.

Standing instructions as before (`docs/agent-runs/phase-08/standing-instructions.md`): Read plus plain single read-only commands, `rg -F` with simple literal patterns only (no parentheses, pipes, backslashes, `$`, `>`); narrow sbt only, bare, foreground, timeout 600000, one at a time, no pipes or redirects, never the full `sbt check`; Write/Edit for edits; a refusal ends that line of work; do not commit.

## Finding
Read `docs/agent-runs/phase-08/work-order-06-review-report.md`, finding **M1** in full. In short: after the same Spark run is re-executed with a changed embedding model (provider, model ID, version token, or dimension), `VectorIndexLoader` skips every index because registry CURRENT records the same run and logical content (`VectorLoader.scala:237-240`, core `sameLogicalContent`), so the indexes keep the old model's vectors and the run reports success; `VectorSearch` (`VectorLoader.scala:596-610`) checks only the hit's runId.

## Required
1. The loader's skip decision must include the embedding model identity (provider, model ID, version token, dimension), for example by recording it in the CURRENT entry the skip compares (storage-side; `LoadManifestEntry.sameLogicalContent` in core stays unchanged). A model change for the same run must load, replacing every vector of that index with the new model's (the existing read-back after overwrite applies), and must keep the active-run rules from work order 02.
2. `VectorSearch` must refuse (typed error, fail closed) any hit whose embedding provider, model ID, version token, or dimension differs from the configured model it queries with, as a second line of defence.
3. Feature tests that fail without the change: (a) same run, new model: every vector replaced, none skipped, outcome Loaded; (b) a search over an index holding another model's vectors fails closed; (c) the unchanged-model rerun still skips with zero embedding calls.
4. Fix nothing else. The minors are carry-overs under the human's scope rule.

## Done criteria
- `sbt -batch storage/test` and `sbt -batch scalafmtCheckAll` pass after your last source change; report counts and time.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`, the changed files with line ranges, the new CURRENT record fields, and any change in a signature that `modules/rag` calls (if a rag call site must change, say exactly which; do not edit rag). `COMMANDS RUN` lists every tool call.
