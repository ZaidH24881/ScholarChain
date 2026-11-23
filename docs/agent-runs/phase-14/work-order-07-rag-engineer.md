# Work order 07: rag-engineer (vector stand-in rebuild for the image; D11 rag side)

Phase 14, Stage A prep, wave 1 (Scala: after work orders 05 and 08 finish their sbt). Orchestrator, 2026-11-21.
Read first: `common-rules.md`, `prep-interfaces.md` (sections 1, 2, 4), `human-rulings.md` (E1 ruling point 4, D11), `work-order-04-report-storage.md` (stale stand-in: no `load-state` items).

## Task
1. The rebuild command (E1 point 4). Prepare the exact human-run commands, in order, to build `target/rag-store-p14/` from the D2 run `target/spark-graph-p14/run_id=<run-id>/`:
   - seed the new store's embedding cache by copying the cache from `target/rag-store-p8` (never modify p8);
   - run `IngestionMain --execute` with `VOYAGE_API_KEY=invalid-cache-only` (never the real key), so every embedding must come from the cache; a cache miss fails with an auth error and spends nothing;
   - the output must contain the `load-state` items and active-run pointers that `LocalRuntime.open` and `/readyz` need for a COMPLETE run;
   - print, and tell the human to record, the cache hit and miss counts. On any miss: stop and report.
2. If `IngestionMain` does not today write the `load-state` items, or would call Voyage on a cache hit, or rejects the placeholder key before it reaches the cache, fix it in `modules/rag` with feature tests that fail without the fix (no paid call in tests; fake embedding client).
3. D11, rag side: the runtime LLM model id must come from configuration bound to `SCHOLARCHAIN_SYNTHESIS_MODEL_ID` (work order 05 adds the core binding; read its report in `work-order-05-report.md` when the orchestrator pastes it, or ask in your report). Default `claude-haiku-5-5`. Test it.
4. Prompts: confirm that `PromptSet.load` works from `/opt/scholarchain/prompts` (an absolute directory). Change nothing if it does.
5. If the D2 run id differs from run-038f..., say exactly which gold-plan fields in `prompts/benchmark/collab-benchmark-v2.json` must be re-pinned; do not edit them yet.

## Limits
Only `modules/rag/**` and `prompts/**`. Narrow sbt only: `sbt -batch rag/test`. Report `STATUS: BLOCKED-ON`, `BLOCKED-ON OWNER: orchestrator` for the full check if you changed source.
