# Phase 8, work order 02: run-scoped reads (Phase 7 carry-over 3)

Owner: `storage-engineer`
Issued by: orchestrator, 2026-11-18
Territory: `modules/storage/**` only.

Read `docs/agent-runs/phase-08/standing-instructions.md` first. In short: Read plus plain single read-only commands (`rg -F` with simple literal patterns only: no backslashes, parentheses, `$`, `>`, `|`); narrow sbt only (`sbt -batch storage/test`, `sbt -batch "storage/testOnly scholarchain.storage.X"`, `sbt -batch fmt`, `sbt -batch scalafmtCheckAll`), bare, in the foreground, timeout 600000, one at a time, never the full `sbt check`; Write/Edit for edits; no AWS, no network, no Docker in tests; 8 GB RAM, tests small and unforked; a refusal ends that line of work (report it verbatim, no retry); do not commit.

## The carry-over

Phase 7 review minor 3 (`docs/agent-runs/phase-07/phase-07-status.md`, carry-overs; `docs/agent-runs/phase-07/work-order-06-review-report.md`): loaders never delete, so rows, graph elements, and vector keys from earlier runs stay in DynamoDB, Neptune, and S3 Vectors, and a reader cannot tell them from the current run's. The scaladoc claim at `NeptuneLoad.scala` (around lines 752 to 754) that they can is false. The human ruled that this must be fixed before the RAG phase and that you own it (standing instructions, item 2). Deleting stale data stays human-gated and is **not** the fix.

## Required

1. **Active-run pointer.** A single authoritative record, per deployment target (DynamoDB tables, Neptune graph, each S3 Vectors index; decide the granularity and justify it), naming the active `runId` (and the load manifest ID and logical hash it came from). Store it in `ArtifactRegistry` or a dedicated item with conditional compare-and-set: it moves only forward to a run whose load completed with zero rejects and verified counts and hashes (the Phase 7 `CURRENT` rule), a replay is a no-op, and a concurrent conflicting move is reported, never silently overwritten. Moving it back to an earlier run (rollback) is an explicit, separate operation that records who and why; no loader calls it.
2. **Run ID on every loaded element.**
   - DynamoDB: every loaded item carries `recordRunId` already (Phase 7); confirm it is the run that wrote the row, not just the export's, and that it is a top-level attribute usable in a filter or key condition.
   - Neptune: every node and edge carries a run property. If the loader can add it while staging the bulk-load CSV (an extra column, with the golden-header checks updated), do it in storage. If it cannot be done correctly without a Spark export change, stop and report `BLOCKED-ON` with owner `spark-engineer` and the exact column you need; do not edit `modules/spark`.
   - S3 Vectors: `runId` is filterable metadata on every vector (work order 03 adds the other Phase 8 fields; add `runId` here and keep the 2 KB filterable bound, S1 in `docs/agent-runs/phase-07/service-limits.md`).
3. **Run-scoped reads.** Every read API the runtime will use goes through the pointer: DynamoDB lookups (filter or key on the active run; say which and the cost), the six openCypher templates (a `runId` parameter, still parameterized, still read-only, with the injection and no-write tests extended), and vector queries (a `runId` metadata filter merged into the caller's filter, which a caller cannot widen or remove). A read with no active pointer fails closed with a typed error; it never falls back to "all runs". Rows from other runs are never returned.
4. **Reload semantics.** Explain how the per-key "unchanged content, skip" rules from Phase 7 interact with the run ID: a row whose content is unchanged in a new run must still be readable under the new active run. Pick one design and defend it, for example re-stamping the run ID on unchanged items (a cheap metadata-only write) or keying reads by a run-membership set. Keep the Phase 7 guarantee that an unchanged reload makes no embedding call.
5. Correct the false scaladoc and every other claim the change affects.

## Required tests (fakes and golden files only)

- Two runs loaded in sequence: after the pointer moves, every read API returns only run 2's rows, graph elements, and vectors, including a key present in run 1 and absent in run 2 (never returned) and a key unchanged between runs (returned, no re-embedding).
- A run that loads with rejects (`Partial`) or fails does not move the pointer; reads keep returning the previous run.
- Pointer conflict (two writers), replay no-op, and the explicit rollback operation.
- No pointer: each read API fails closed.
- openCypher: the run parameter cannot be injected or omitted.
- Vector query: a caller filter that names another `runId`, or tries `$or` around the run clause, still returns only the active run.

## Done criteria

- `sbt -batch storage/test` and `sbt -batch scalafmtCheckAll` pass after your last source change; report the `storage/test` time (Phase 7 baseline: keep it well under 30 s).
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`, or `BLOCKED-ON OWNER: spark-engineer` with the exact export change if item 2 needs one.
- The report states: the pointer schema and keys; per-store run scoping and its read cost; the reload design (item 4); the changed openCypher signatures; any core configuration key you need (list it; do not edit `modules/core`). `COMMANDS RUN` lists every tool call.
