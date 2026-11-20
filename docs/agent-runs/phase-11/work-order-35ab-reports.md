# Phase 11, WO 35a and 35b final-review reports (code-reviewer). Archived and summarized by the orchestrator, 2026-11-20. Findings are verbatim in substance.

## WO 35a: core, hadoop, entity-resolution, datasets, scripts, build, control plane. VERDICT: APPROVE (8 minor)
The reviewer verified rulings 1, 2, 3 (core part), 7, 9a and 10 (core part), and the fixes listed for the area.

Findings:
- **B35a-1 (minor).** `.claude/settings.local.json:4` still lists `"aws-api"` in `enabledMcpjsonServers`. Ruling 7 said to remove every configuration entry. The file is human-owned. It has no effect today, but the server would load already enabled if it were re-declared. Owner: **human**.
- **B35a-2 (minor).** `experiment-engineer.md:23` and `incident-responder.md:17` allow read-only AWS CLI use. The ruling 7 text (`docs/agents.md:254`) names only "the human or the deploy/infra agents". `CLAUDE.md` ("Agents may inspect AWS read-only") is broader. Privileges did not widen. Owner: factory-engineer, after a **human decision** (constitutional).
- **B35a-3 (minor).** `docs/agents.md:254` says "No AWS MCP server is used", but `aws-docs` (public documentation only, no credentials) is still declared and required. Owner: factory-engineer, after a **human decision**: does ruling 7 cover aws-docs?
- **B35a-4 (minor).** A work pair whose work record is missing from the export gets no `title.generic` flag and can still be ACCEPTED through the probabilistic path. Example arithmetic: logit 3.2, giving 0.961, which is at or above 0.93. Production paths read every record. Owner: entity-resolution-engineer. CARRIED.
- **B35a-5 (minor).** The infra half of B03-12 (the cleanup inventory) was neither fixed nor carried. Fixed by the orchestrator: a row was added to carry-forward.
- **B35a-6 (minor).** `repair-log.md` was stale. Fixed by the orchestrator: the log was rewritten.
- **B35a-7 (minor).** `POLICY-AMENDMENTS.md:14-16` and `Predictions.scala:133` are stale on er-v3/er-v4. Documentation only. Owner: entity-resolution-engineer. CARRIED.
- **B35a-8 (minor).** `validate-agent-files.sh:223` prints an OK line after the `bad(...)` line. The overall result still fails correctly; only the log is misleading. Owner: factory-engineer. CARRIED.

## WO 35b: spark, storage. VERDICT: REQUEST_CHANGES (1 major, 7 minor)
- **B35b-1 (major).**
  - Problem: when a run is reloaded after a partial failure, every entry is skipped and the run is marked COMPLETE, even though the failed load re-stamped part of the store.
  - Where: the skip rules ignore load state (`DynamoDbLoader.scala:311-313`, `VectorLoader.scala:329-333`, `NeptuneLoad.scala:1018-1029`). A load where every entry is skipped counts as clean, so `finish` writes COMPLETE (DynamoDb 203-209, Vector 222-235 and 256-275, Neptune 1097-1113). The loaded count comes from registry CURRENT records (`LoadState.scala:203-216`). `storage-contract.md:38-39` wrongly says such a load "leaves the state unchanged".
  - Failure: R1 is COMPLETE. An R2 load fails partway through table A after some writes, so A's items carry R2 while CURRENT(A) still records R1, and the store is INCOMPLETE R2. The operator then reloads R1. Every table is Skipped, the recount equals the expected count, and the store is marked COMPLETE R1. Reads silently drop every R2-stamped item. The same sequence applies to vectors and Neptune.
  - Impact: a store marked COMPLETE serves partial data. This is the failure rulings 3 and 4 forbid, reached through the documented recovery path.
  - Suggested repair: skip only when the target's load state is COMPLETE for this run; otherwise run the compare and re-stamp passes. Add a test: partial R2 failure, then R1 reload, then every R1 row readable or the read fails closed.
  - Owner: storage-engineer. Routed to WO 36.
- **B35b-2 (minor).** Single-store reads (`AnalyticsReader.scoped/get/paged`, `GraphReader.run`, `searchIn`) check state before the read but not after. A load starting in the gap can produce a short result. Docs (`DynamoDbLoader.scala:489-494`, `storage-contract.md:60-61`) claim this "never" happens. Routed to WO 36: fix it or correct the docs.
- **B35b-3 (minor).** For Neptune, the "loaded count" equals the manifest rowCount by construction, so the contract doc overstates it as a verified count. Routed to WO 36: disclose or verify.
- **B35b-4 (minor).** The `LoadState` Scaladoc says two concurrent loaders cannot both win, but compare-and-set lets a later `begin` take over. The real control is one loader at a time. Routed to WO 36: correct the doc.
- **B35b-5 (minor).** `rag/runtime/Reads.scala:198` calls `vectorSearch.search`, not `searchInRun`. `searchInRun` has no main caller. A query can mix R2 semantic context with R1 graph facts while readiness says 503, which breaks ruling 3's "serve only the agreed run". The services comment at `Main.scala:289-293` claims the check is in place. Routed to WO 37 (rag). The services comment is CARRIED.
- **B35b-6 (minor).** The B03-12 infra cleanup inventory was neither fixed nor carried (same as B35a-5). Fixed by the orchestrator.
- **B35b-7 (minor).** `repair-log.md` was stale (same as B35a-6). Fixed by the orchestrator.
- **B35b-8 (minor).** The "summary before manifests" check in `PipelineSuite.scala:923-928` compares mtimes with `>=` at millisecond resolution. The RunNotLoadable test covers the rule strongly. Owner: spark-engineer. CARRIED.

Also verified: the spark part of ruling 3, rulings 4 and 5, WO 34, B03-9 and B03-11, and ownership within the area.
