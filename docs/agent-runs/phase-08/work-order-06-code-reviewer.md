# Phase 8, work order 06: code review (one round)

Owner: `code-reviewer`
Issued by: orchestrator, 2026-11-18
Read-only. Return APPROVE or REQUEST_CHANGES with verified findings (file and line), severity (major or minor), and the owning agent.

## Scope
Phase 8, uncommitted, against the Phase 7 commit `178abea`. You cannot run git; the reports below describe what changed, and the files are the current state.

- Build: `build.sbt`, `project/Versions.scala` (work order 01).
- Storage: every file under `modules/storage/**` listed as changed or new in `docs/agent-runs/phase-08/work-order-02-report.md` and `work-order-03-report.md` (new: `ActiveRun.scala`, `Embedding.scala`, `EmbeddingWork.scala`, `VectorUnits.scala`, `local/LocalStandIn.scala`, their suites, `src/test/resources/neptune/staged/`, the 12 openCypher golden files).
- Spark: `modules/spark/src/test/resources/local-slice-spec-p8.json` (work order 04; configuration only).
- RAG: everything under `modules/rag/src/**` and the new files under `prompts/` (`templates/`, `chunking/`, `embedding/`, `smoke/`, `schemas/semantic-context-block-v1.*`) (work order 05).

Context: `docs/agent-runs/phase-08/prompt.md`, `standing-instructions.md`, `rulings-01.md`, `embedding-provider-facts.md`, the five work orders and their reports, `docs/agent-runs/phase-07/service-limits.md`, `CLAUDE.md`.

## Evidence (pasted by the orchestrator)
Full `sbt -batch check`, 2026-11-18 03:58:59, exit 0, 258 s (`docs/agent-runs/phase-08/check-01-evidence.txt`): format, ledger, and JDK-guard steps succeeded; test totals 562, 143 (storage), 301, 42 (rag), 57, 47, 118, 4 = 1,274 passed, 0 failed; `markTestRun` updated the marker. Agent dry run of the ingestion main on the Phase 8 slice: see `work-order-05-report.md` (6,039 units, 48 planned calls, ~1.92M estimated tokens, no provider call).

## Priority checks
The human will next run `IngestionMain --execute` and `SmokeTestMain` in their own terminal with `VOYAGE_API_KEY` set. Review these first, so a defect is caught before the key is used:
1. **Secret handling** (`modules/rag/.../embedding/Secrets.scala`, `Voyage.scala`, `ingest/*`, `smoke/*`): the key is read only from the environment on execute, never logged, never in an exception, call record, summary JSON, report, or `toString`; no redirect-following; the wire-logging refusal is real.
2. **Hard bounds**: the call limit counts every request including retries and holds across resumes; the token budget; at most 1,000 texts and 1M tokens per request (V2, V3); `truncation=false`; the smoke test's 30-call cap; no unbounded loop on 429.
3. **Cost**: the dry-run estimate cannot undercount by construction, or the live run detects it.
4. **Skip and cache correctness**: the cache key includes content hash, provider, model ID, version token, dimension, and input type; unchanged text is never re-embedded; a model change never mixes vectors in one index.
5. **Run scoping (Phase 7 carry-over 3)**: no read path returns another run's rows, graph elements, or vectors; no pointer fails closed; a caller filter cannot widen the run clause; Partial loads never move the pointer.
6. **Provenance and grounding**: vector metadata fields required by the phase prompt are present or documented as absent (institution IDs); retrieved text is marked untrusted; the semantic-context block carries no authoritative graph facts.
7. **Module boundaries**: rag uses storage through ports and factories (agent-flagged: `VectorMetadata.of`, `longestList`, `storage.fake.InMemoryVectorStore` via `LocalStandIn`); no hardcoded thresholds, IDs, or endpoints in main code beyond documented configuration; ownership of every changed path.
8. Tests that would still pass if the behavior broke.

Scope rule from the human: one review round; afterwards only true majors get a repair, everything else becomes a carry-over. Mark majors only for defects that cause wrong results, data loss, a leaked secret, an unbounded cost, or a broken phase requirement.
