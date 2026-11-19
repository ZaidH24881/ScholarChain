# Phase 10, work order 05: bounded graph neighbourhood read (review major M2)

Owner: `storage-engineer`
Issued by: orchestrator, 2026-11-18
Territory: `modules/storage/**` only.

Read first: `docs/agent-runs/phase-10/standing-instructions.md`, `rulings-02.md`, `work-order-04-report.md` (M2), and `modules/services/src/main/scala/scholarchain/services/GraphService.scala` lines 140-240 (the current `expand`, whose semantics you move; read it, do not edit it).

Process rules (carried from Phases 6–9):
- Reading: Read, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple literal patterns: no backslashes, parentheses, `$`, `>`, `|`, `*`). No pipes or redirects.
- Bash: only narrow sbt (`sbt -batch storage/test`, `sbt -batch "storage/testOnly scholarchain.storage.X"`, `sbt -batch fmt`, `sbt -batch scalafmtCheckAll`), bare and in the foreground, timeout 600000, one at a time. Never the full `sbt check`.
- Edits: Write or Edit only. No process tools. 8 GB RAM. No network.
- A refusal ends that line of work: report it verbatim and do not retry.
- Do not commit.

## Required
1. Add a bounded neighbourhood read to storage's runtime read port (`RuntimeReads` or the closest existing port; choose and justify): input node ID, depth, edge-type set, a result cap, and a lookup budget; output the nodes and edges reached (with the fields services shows today), a deterministic order, de-duplication, and a `truncated` flag set when any bound cuts the result. Preserve the semantics of `GraphService.expand` (ordering, dedup, budget and truncation accounting) unless you find a defect, which you report.
2. Implement it for the local stand-in (`LocalNeptuneGraph` / `LocalRuntime`) and every in-memory fake that implements the port, and add a parameterized, bounded openCypher template for Neptune next to `bounded-path` (no user text interpolated; depth, limit and edge types as parameters or validated allowlist values).
3. Bounds come from the caller's arguments, which services take from configuration; storage validates them and rejects out-of-range values with a typed `StorageError`.
4. Feature tests on small known graphs: depth 1 and 2, edge-type filter, dedup across paths, deterministic order, result cap and lookup budget each setting `truncated`, unknown node, invalid bounds.
5. Change nothing else; do not touch `modules/services`.

## Done criteria
- `sbt -batch storage/test` and `sbt -batch scalafmtCheckAll` pass after your last source change.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- The report gives the exact method signature and result type for service-engineer, the template name, test counts, every changed file, and `COMMANDS RUN`, listing every tool call.
