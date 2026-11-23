# Work order 05: domain-engineer (serving configuration keys)

Phase 14, Stage A prep, wave 1. Orchestrator, 2026-11-21.
Read first: `common-rules.md`, `prep-interfaces.md` (sections 4 and 5 bind you), `human-rulings.md` (D11, the E1 ruling and notes I1 to I7).

## Task
1. Add the serving configuration of prep-interfaces.md section 4 to the core configuration contract: keys, defaults, validation (`serving-backend` only `image-standin` or `aws`; paths absolute when set from env), env bindings, and reference.conf entries.
2. D11: bind `SCHOLARCHAIN_SYNTHESIS_MODEL_ID` so that it sets the model id the rag runtime LLM uses (today rag reads `runtime.llm.model-id`, per `work-order-03-report.md` Q4; `modules/rag/.../runtime/RuntimeConfig.scala:139-140`). Default `claude-haiku-5-5`. If the key must stay in rag's configuration (rag-owned `scholarchain-rag.conf`), add only the core env binding and tell the orchestrator the exact key path rag must read; do not edit rag files.
3. Contract tests that fail without the change (defaults, env override, invalid backend refused).

## Limits
Only `modules/core/**`. Narrow sbt only: `sbt -batch core/test` (one JVM). Report `STATUS: BLOCKED-ON`, `BLOCKED-ON OWNER: orchestrator` for the full check. Name every new key and env var in your report exactly.
