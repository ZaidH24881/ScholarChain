# Phase 8, work order 06 review report (code-reviewer)

Transcribed by the orchestrator from the reviewer's final report (2026-11-18).

**VERDICT: REQUEST_CHANGES** (1 major, 7 minor).

## Major

**M1. Same run, new embedding model: vectors are skipped, not replaced.** Owner: storage-engineer.
- Where: `VectorLoader.scala:237-240` (skip rule) with `VectorLoader.scala:596-610` (`VectorSearch` checks a hit's runId, not its model) and core `LoadManifest.scala:179-181` (`sameLogicalContent` compares logical hash and version only).
- Input: Spark run R embedded and loaded once (voyage, `ems1-8904872500bf63ee`), then executed again after any model change (provider switched to bedrock-titan at 1024, or any spec field, which changes the version token). The runner re-embeds under the new cache keys; the loader finds CURRENT = R with the same logical content, returns `Skipped` for every index, and the pointer stays `Unchanged`.
- Impact: the indexes keep the old model's vectors while `IngestionMain` reports `ok=true` (`IngestionMain.scala:420-423`); new embeddings are paid for and never loaded; `VectorSearch` serves old-model vectors to a new-model query vector (wrong similarity). `EmbeddingModelIs` compares modelId only, so a version-token change alone is not caught. `SmokeTestMain.scala:130-137` fails closed, but no runtime read path does. Breaks "a model change never mixes vectors in one index" and "skip by content hash and model version". Untested (`EmbeddingWorkSuite.scala:102-124` checks only re-embedding).
- Suggested repair: include the embedding model identity in the loader's skip condition (or the CURRENT record it compares) and/or make `VectorSearch` reject hits whose embedding model differs from the settings; feature test "same run, new model: vectors replaced, not skipped".
- Not triggered by the human's first `--execute` on the fresh store (no CURRENT record yet).

## Minors (carry-overs under the human's scope rule)

| ID | Finding | Where | Owner |
|---|---|---|---|
| m1 | Chunking policy is never applied to what is embedded: a multi-chunk unit is embedded whole (≤ 32,000 tokens), chunk IDs never become keys. No effect today (every unit is one chunk). | `EmbeddingWork.scala:257-261`; `Composition.scala:261-269`; `IngestionMain.scala:192-201`; `chunking-policy-v1.md` rules 1, 6 | rag-engineer; storage-engineer |
| m2 | rag main code imports `storage.fake.InMemoryVectorStore` and `storage.local.LocalStandIn` and composes concrete storage classes ("through ports only"). Local-only run approved; agents flagged it. | `SmokeRunner.scala:5, 50-63`; `IngestionMain.scala:13`; `SmokeTestMain.scala:13`; `Composition.scala:131-185` | rag-engineer (storage read port if needed) |
| m3 | Smoke test sends 20 query embeddings with no `min-call-interval-ms` pacing; on an unpaid tier 429 retries can use up the 30-call cap; cost stays bounded. | `SmokeRunner.scala:76-93`; `Smoke.scala:180-203` | rag-engineer |
| m4 | `callsUsed` saved only after the retrier returns, so a kill mid-retry undercounts up to max-attempts (5) calls on resume; `tokensUsed` counts a batch estimate once, on success. Both bounded. | `EmbeddingWork.scala:740-750, 775` | storage-engineer |
| m5 | No `https://` or host check on `embedding.voyage.endpoint`; a human-written `--config` override could send the bearer key in plain text or to another host. | `RagConfig.scala:214-216, 300-353`; `Voyage.scala:196` | rag-engineer |
| m6 | Evidence-ID bound 64 is a hard-coded literal; a hit over it is dropped and counted. | `SemanticContext.scala:133-134, 188` | rag-engineer |
| m7 | Titan `close()` builds a never-used client through the lazy val. Titan not run. | `BedrockTitan.scala:73, 114`; `IngestionMain.scala:160` | rag-engineer |

## Priority checks with no defect
Secrets (env read only on execute or query smoke; redacted `toString`, errors, call records; no redirects; wire-log guard before any key read, directory, or client, tested), bounds (call limit counts retries and persists; token budget per batch; ≤ 1,000 texts and ≤ 1M tokens per request in config and adapter; `truncation=false`; smoke cap ≤ 30; 429 bounded by 5 attempts and 120 s), cost (byte-level upper bound plus live `estimateUndercounts`), cache key (all six fields), run scoping (all three stores via the pointer, fail closed, top-level `$and`, Partial never advances), provenance and grounding, ownership.

## Reviewer risks
- WO02 risk 1 (in-place re-stamping before the pointer moves) stands.
- `LocalStandIn.open` adopts any existing directory without `STANDIN.txt` as a store; a mistyped `--store` writes `objects/`, `kv/`, `vectors/`, `STANDIN.txt` into it (deletes nothing).
- Unpaid-tier rate limits may stop the embedding run with RETRIES_EXHAUSTED (resumable).
