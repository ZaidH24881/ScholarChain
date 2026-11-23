# Work order 06: spark-engineer (prepare the D2 v3.1 regeneration command; read-only)

Phase 14, Stage A prep, wave 1. Orchestrator, 2026-11-21.
Read first: `common-rules.md`, `prep-interfaces.md` (section 1), `human-rulings.md` (D2), `work-order-02-report.md` (Q2 and Q6), and the Phase 8 and 9 run evidence that produced `target/spark-graph-p8/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7` (`docs/agent-runs/phase-08/`, `docs/agent-runs/phase-09/`).

**Read-only: change no file, no sbt, no Spark run.** The human runs the command.

## Deliver in your report
1. The exact command (or commands, in order) the human runs from `/Users/zaidhaidry/ScholarChain` to regenerate the DBLP-slice run with the current Spark job so it writes load-manifest v3.1 with `runId` and `expectedCounts`, using the SAME inputs, configuration, and nonce as run-038f..., into the NEW directory `target/spark-graph-p14/` (never modify `target/spark-graph-p8`). Include JVM memory flags for an 8 GB Mac, the expected duration, and that no other JVM may run at the same time.
2. Where every input comes from (paths, snapshot), so the human can check them before running.
3. The expected run id: will it equal `run-038f46c4fec96549c8eff2ff2e90d2d7`? Explain from the run-id derivation (`core/Ids.scala`, `RunResolution.scala`) and what would change it (code version, schema version, config version, manifest version). Say plainly if it will differ.
4. The expected counts (Neptune vertices 20,977, edges 108,091; DynamoDB 184,161; S3 Vectors 6,039) and the read-only commands the human or an agent runs afterwards to confirm: manifests are v3.1, `expectedCounts` present, counts equal.
5. Whether any step calls a paid API (Voyage, Anthropic) or the network. It must not.
6. Consequences if the run id differs: the gold plans in `prompts/benchmark/collab-benchmark-v2.json` name the run (owner rag-engineer).
