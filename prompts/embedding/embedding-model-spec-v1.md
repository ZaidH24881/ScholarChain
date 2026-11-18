# Embedding model specification `embedding-model-spec-v1`

Owner: `rag-engineer`. Implementation: `scholarchain.rag.embedding.EmbeddingModelSpec`. Facts cited
as V1 to V9 and T1 to T5 are rows of `docs/agent-runs/phase-08/embedding-provider-facts.md`.

## Fields

| Field | Voyage (pinned for Phase 8) | Bedrock Titan V2 (configured alternative, not run) |
|---|---|---|
| `provider` | `voyage` | `bedrock-titan` |
| `modelId` | `voyage-4-lite` | `amazon.titan-embed-text-v2:0` (T1) |
| `outputDimension` | 1024 (V2) | 1024 (T3) |
| `outputDtype` | `float` (V2; S3 Vectors stores `float32`) | `float` |
| `documentInputType` | `document` (V2) | `none` (Titan has no input type) |
| `queryInputType` | `query` (V2) | `none` |
| `truncation` | `false` (V2: over-length input is an error, never silently cut) | `false` (no flag; over-length is an error) |
| `options` | none | `normalize=true` (T5 field, unconfirmed) |

Every value comes from configuration (`embedding.voyage.*` or `embedding.bedrock-titan.*`); main code
has no literal default. `embedding.provider` selects the spec.

## Version token

`versionToken = "ems1-" + first 16 hex digits of SHA-256(StableHash.encode([format, provider,
modelId, outputDimension, outputDtype, documentInputType, queryInputType, truncation, sorted
options as key=value]))`, with `format = embedding-model-spec-v1`.

The token is the storage `EmbeddingModel.modelVersion`, so it is

- part of the embedding cache key (`embedding-cache-key-v1`: content hash, provider, model ID, model
  version, dimension, input type), and
- stored on every vector as `embeddingModelVersion` (with `embeddingProvider`, `embeddingModelId`,
  `embeddingDimension`, `embeddingInputType`; `vector-metadata-v2`).

A change to any field gives a new token: every cache lookup misses, so every text is re-embedded,
and the loader replaces each vector whose stored model differs (recorded as a `VectorReplacement`).
Models are never mixed in one index: the configured `s3-vectors.dimension` must equal the spec's
dimension, the indexes' model is the spec's model (`EmbeddingWorkRunner` refuses an embedder of
another model), and a query embeds with the same spec and can require `EmbeddingModelIs(modelId)`.

## Token estimate

`estimatorId = utf8-nfkc-bytes-plus-<overhead>-v1`; estimate of a text =
`max(UTF-8 bytes of the text, UTF-8 bytes of its NFKC form) + embedding.token-estimator.per-text-overhead-tokens`.

Bound argument: a byte-level BPE or SentencePiece tokenizer with byte fallback emits tokens that each
cover at least one byte of the (normalized) input, so a text of `b` bytes yields at most `b` content
tokens; the overhead covers the special tokens and the retrieval prompt that `input_type` prepends
(V2). Neither provider publishes its tokenizer in the facts file, so the bound is checked live: every
call records the provider's `usage.total_tokens` (V5) next to the estimate, and the run summary
reports any batch whose reported tokens exceed its estimate (`estimateUndercounts`). The estimate
over-counts typical English text roughly fourfold, which makes batches smaller and cost estimates
worst-case, never optimistic.

## Bounds

- Voyage: at most 1,000 texts (V2) and 1,000,000 tokens (V3) per request; at most 32,000 tokens per
  text (V4). The adapter refuses a larger batch before sending it.
- Titan: one text per call (T5); at most 8,192 tokens per text (T2).

## Cost

Worst-case cost = estimated tokens of the texts to embed x `embedding.cost.usd-per-million-tokens` /
1,000,000 (V8: $0.02 per million tokens), shown with and without the free allowance
(`embedding.cost.free-allowance-tokens`, V8: the first 200M tokens per account; whether any of it
was used before is unknown, so "with allowance" assumes it is all left).
