# Phase 8: commands for the human's embedding run and smoke test

Prepared by the orchestrator, 2026-11-18, from `work-order-05-report.md` (rag-engineer). Run them from the repository root in your own terminal. No agent runs these commands or reads the key.

## Before you start
- Use plain `sbt` (not a running sbt server or `sbtn`): the run happens in-process and reads the sbt JVM's environment.
- Set `VOYAGE_API_KEY` in that shell only.
- `JAVA_TOOL_OPTIONS` and `SBT_OPTS` must carry no HTTP or TLS debug properties; the run refuses to start otherwise.
- Store: `target/rag-store-p8` (the agent's dry run already created it, with no loads). Spark run: `target/spark-graph-p8/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7`.
- Expected: 6,039 units, 6,038 unique texts, 48 calls, ~1.92M estimated tokens, worst case $0.0383 ($0 within the 200M free tokens).

## 1. Optional dry run (no key, no provider call)
```
sbt "rag/runMain scholarchain.rag.ingest.IngestionMain --run-root target/spark-graph-p8/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7 --store target/rag-store-p8 --dry-run"
```

## 2. Embedding run (Voyage voyage-4-lite, 1024 dimensions)
```
sbt "rag/runMain scholarchain.rag.ingest.IngestionMain --run-root target/spark-graph-p8/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7 --store target/rag-store-p8 --execute --nonce p8-embed-1 --max-calls 80 --token-budget 4000000"
```
- 48 calls without retries; the hard limit is 80 calls including retries, and the token budget is 4M estimated tokens.
- On success it loads all five local indexes and moves their active-run pointers.
- **If it stops at the call limit or the token budget:** the limits count across resumes for the same nonce. Rerun the same command with the same `--nonce` and a higher `--max-calls` or `--token-budget`.
- **If it stops after exhausted 429 retries:** rerun with the same nonce; optionally pass `--config <file>` with a larger `scholarchain-rag.embedding.min-call-interval-ms` (does not change the run ID).
- **If it fails with a non-retryable error:** use a new `--nonce`; the cache means nothing already embedded is paid for twice.
- Do not re-execute with a changed provider or model before reading the result; the M1 repair now handles it, but each model change re-embeds everything.

## 3. Retrieval smoke test (at most 30 query calls)
```
sbt "rag/runMain scholarchain.rag.smoke.SmokeTestMain --run-root target/spark-graph-p8/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7 --store target/rag-store-p8 --max-calls 30"
```
- Add `--documents-only` for the no-key checks only (self-retrieval and same-community AUC).
- Spec `retrieval-smoke-v1` (fixed before any run): k = 10; 5 cases per kind (researcher, topic, community, paper; 20 queries); a kind passes at 60%; self-retrieval 100%; same-community mean AUC ≥ 0.55.
- Known carry-over (review minor m3): the smoke test does not pace query calls; on an unpaid tier, 429 retries can use up the 30-call cap and later cases then fail with "call limit reached". Cost stays bounded.
- Latency is measured over the local in-memory index (LocalStandIn), not S3 Vectors.

## What to send back
Paste or save the terminal output of steps 2 and 3 (for example as `docs/agent-runs/phase-08/human-embedding-run.txt` and `human-smoke-run.txt`), and the paths of the JSON summaries they print (`target/rag-store-p8/rag-reports/...`). I then record actual tokens and cost in a cost ledger and write the phase report: throughput, rejects, duplicates, latency samples, index counts, metadata schema, and model version.
