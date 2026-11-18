# Phase 8, work order 05 report (rag-engineer)

Transcribed by the orchestrator from the agent's final report (2026-11-18). STATUS: BLOCKED-ON (orchestrator, full sbt check pending).

## Result
- `sbt -batch rag/test`: 42 passed, 0 failed (EmbeddingModelSpecSuite 6, TemplateRegistrySuite 5, SemanticContextSuite 6, VoyageEmbedderSuite 8 incl. Titan, ChunkerSuite 4, SmokeSuite 6, IngestionMainSuite 7); sbt 8 s, tests ~2.6 s. No network (stub transport, stub invoker, fakes, temporary LocalStandIn). `scalafmtCheckAll` success after the last change (formatting via `sbt -batch rag/scalafmtAll`, shell-side; limitation 2).
- No `--execute`, no provider call, key never read. No refusals. 138 tool calls listed in the agent's report.

## Files
- `prompts/templates/semantic-templates-v1.{json,md}`, `prompts/chunking/chunking-policy-v1.md`, `prompts/embedding/embedding-model-spec-v1.md`, `prompts/smoke/retrieval-smoke-spec-v1.{json,md}`, `prompts/schemas/semantic-context-block-v1.{json,md}`.
- `modules/rag/src/main/resources/scholarchain-rag.conf`.
- Main `modules/rag/src/main/scala/scholarchain/rag/`: `config/RagConfig`, `embedding/{EmbeddingModelSpec,Secrets,Voyage,BedrockTitan}`, `templates/TemplateRegistry`, `chunking/Chunker`, `schema/JsonSchema`, `context/SemanticContext`, `ingest/{Composition,Cli,IngestionMain}`, `smoke/{Smoke,SmokeRunner,SmokeTestMain}`.
- Tests: `RagTestSupport` and the seven suites; fixture `src/test/resources/fixtures/phase8-units.jsonl` (5 real Phase 8 lines).
- Dry-run output (scratch): `target/rag-store-p8/`.

## Dry run on the Phase 8 slice (agent-run, no key)
```
EMBEDDING mode=dry-run provider=voyage model=voyage-4-lite version=ems1-8904872500bf63ee units=6039 skipped=0 duplicates=1 to_embed=6038 embedded=0 rejects=0 batches=48 planned_calls=48 calls=0 est_tokens=1916541 est_usd=0.03833082 est_usd_after_free=0 actual_tokens=0 actual_usd=0 limit_reached=none failures=0 elapsed_ms=1885 units_per_s=3203.7 longest_list=5/10 registry_rejects=0 summary=target/rag-store-p8/rag-reports/embedding-dry-run-1794995284932.json
```
Work manifest `ewm-446331f850de9f16af03d9e2b0b1d942`. Units per index: researcher-profile-v1 500, collaboration-community-v1 100, collaboration-path-v1 8, paper-abstract-v1 5,419, topic-institution-summary-v1 12. 1 duplicate text. Max 1 chunk per unit; longest 1,134 code points; largest estimate 1,198 tokens. Longest metadata list 5 vs configured `s3-vectors.max-metadata-list-values` 10 (storage risk 3 satisfied).

## Versions and formats
- Template registry `semantic-templates-v1`: researcher-profile-v1 → researcher-profile-v1; community-summary-v1 → collaboration-community-v1; collaboration-path-v1 → collaboration-path-v1; work-summary-v1 → paper-abstract-v1; topic-summary-v1 → topic-institution-summary-v1. Drift guard `TemplateRegistry.driftAgainst` reads the Spark source file as text.
- Chunking `chunking-v1`: ≤ 8,000 estimated tokens per chunk, 400 overlap, ≤ 16 chunks (configuration); paragraph → sentence → white space → code point; chunk ID = key (one chunk) or `<key>#c0001`; too many chunks → refused; license gate in `Chunker.chunk` (NotPermitted refused).
- Model spec `embedding-model-spec-v1`: voyage / voyage-4-lite / 1024 / float / document and query / truncation false; version token `ems1-8904872500bf63ee` (16 hex of SHA-256 over every field) = storage `modelVersion` (cache key and `embeddingModelVersion`). Titan V2 (`amazon.titan-embed-text-v2:0`, 1024, normalize true) configured, Region required, not run.
- Token estimator `utf8-nfkc-bytes-plus-64-v1`: max(UTF-8 bytes, NFKC UTF-8 bytes) + 64; live runs report `estimateUndercounts`.
- Semantic context `semantic-context-block-v1` (schema under `prompts/schemas/`): per hit rank, vectorKey, indexName, summaryKind, subjectIds, window, score, distance, runId, model ID and version, contentHash, evidenceIds (from the stored document, hash-checked), `textRole = UNTRUSTED_DATA`, text, truncation flag, code-point counts; block `authority = NON_AUTHORITATIVE`, notice, counts; order score desc, index, key; schema-validated.
- Smoke spec `retrieval-smoke-v1` (fixed 2026-11-18 before any run): k = 10; ≤ 30 calls; 5 cases per kind (20 queries); kind passes at 60%; self-retrieval 100%; same-community mean AUC ≥ 0.55; latency labelled local in-memory (LocalStandIn), not S3 Vectors.

## Safety behavior
- `--execute` refuses before any directory or client when a wire-logging property is set (or a JVM-options variable mentions one), the key is missing or blank, or `--nonce` is missing. Key read only from the configured variable, only on execute; redacted from errors, call records, and `toString` (tested).
- Voyage: index mapping; wrong count, repeated index, wrong dimension, or other model fail the batch; 429/5xx/timeouts retryable, 4xx final; no redirects; ≤ 1,000 texts and 1M tokens per call.
- Ingestion refuses with no provider call on any registry, decode, or chunk failure. Smoke test fails closed without an active run, on a non-stand-in directory, or on a foreign model version.

## Human commands (from the agent's report)
See `phase-08-status.md` for the exact commands handed to the human.

## Assumptions
1. `scholarchain-rag.conf` stands in for core keys (`RagConfig.ProposedCoreKeys`: models.embedding-provider, models.embedding.*, embedding.*, retrieval.chunking.*, s3-vectors.max-metadata-list-values, retrieval.semantic-context.*).
2. `models.embedding-model-version` should be derived (version token), not configured.
3. Token estimate is an argued upper bound, unconfirmed against Voyage's tokenizer.
4. Free-allowance cost assumes the 200M allowance is unused.
5. Batch defaults 128 texts, 120,000 estimated tokens, 1 s pacing (unpaid-tier limits unstated, V7).

## Risks
1. Lower unpaid-tier rate limits → RETRIES_EXHAUSTED (resumable).
2. `prompts/` not on the classpath; mains read `--prompts-dir` (default `prompts`); packaging needs build-engineer later.
3. rag uses public storage helpers beyond the factories (`VectorMetadata.of`, `longestList`, `storage.fake.InMemoryVectorStore` via `LocalStandIn.vectors.inMemory`); reviewer to confirm.
4. Same-community AUC ≥ 0.55 may fail (profiles carry metrics, not membership); reported as measured.
5. Titan request fields unconfirmed (T5).
6. Local store ~80–90 MB under `target/`.
7. Mains call `sys.exit(1)` inside sbt on failure.
8. Semantic-context builder not yet wired to a retrieval or synthesis stage.
