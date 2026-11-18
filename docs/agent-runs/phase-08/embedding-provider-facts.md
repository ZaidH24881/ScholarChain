# Embedding provider facts (orchestrator, fetched 2026-11-18 with WebFetch)

Design against these rows and cite them by ID. Agents cannot fetch web pages; anything not listed here is unconfirmed and must be configurable, not assumed.

## Voyage AI, `voyage-4-lite`

| ID | Fact | Source |
|---|---|---|
| V1 | Endpoint `POST https://api.voyageai.com/v1/embeddings` | https://docs.voyageai.com/reference/embeddings-api |
| V2 | Request fields: `input` (string or array, at most **1,000** items), `model`, `input_type` (`null`, `"query"`, `"document"`; query/document prepend a retrieval prompt), `truncation` (bool, default `true`; `false` raises an error for over-length input), `output_dimension` (2048, **1024 default**, 512, 256), `output_dtype` (`"float"` default, int8, uint8, binary, ubinary), `encoding_format` (`null` or `"base64"`) | same |
| V3 | Total tokens per request for `voyage-4-lite`: **1M** | same |
| V4 | Context length: **32,000** tokens | https://docs.voyageai.com/docs/embeddings |
| V5 | Response: `{"object":"list","data":[{"object":"embedding","embedding":[...],"index":0}],"model":"...","usage":{"total_tokens":N}}`; `index` is the position in the input list | https://docs.voyageai.com/reference/embeddings-api |
| V6 | Errors: 4XX client errors with a JSON body `{"detail": "..."}`; 5XX server errors; **429** on rate limit | embeddings-api; https://docs.voyageai.com/docs/rate-limits |
| V7 | Tier 1 (payment method added): **16M TPM, 2000 RPM**. Limits without a payment method are not stated; treat as lower and keep pacing configurable | https://docs.voyageai.com/docs/rate-limits |
| V7a | Observed 2026-11-18 (human run): without a payment method Voyage returns 429 with "reduced rate limits of 3 RPM and 10K TPM"; after adding one, the standard limits applied within minutes and the free tokens still apply | `target/rag-store-p8/rag-reports/embedding-execute-1794997468624.json` (429 outcome text) |
| V8 | Price **$0.02 per million tokens**; the first **200M tokens are free** per account | https://docs.voyageai.com/docs/pricing |
| V9 | Authentication: bearer API key (from the human's shell only, `VOYAGE_API_KEY`; no agent reads it) | standing instructions |

Pinned for Phase 8: model `voyage-4-lite`, `output_dimension` **1024**, `output_dtype` `float`, `truncation` **false** (fail loudly rather than silently truncate), `input_type` `document` for corpus texts and `query` for queries.

## Amazon Bedrock, Titan Text Embeddings V2 (configured alternative, not run in Phase 8)

| ID | Fact | Source |
|---|---|---|
| T1 | Model ID `amazon.titan-embed-text-v2:0` | https://docs.aws.amazon.com/bedrock/latest/userguide/titan-embedding-models.html |
| T2 | Max input 8,192 tokens or 50,000 characters; English ~4.7 characters per token | same |
| T3 | Output 1,024 (default), 512, or 256 dimensions | same |
| T4 | Bedrock embedding models are throttled by requests per minute (RPM), not TPM | same |
| T5 | One text per InvokeModel call (the page describes a single input text); request field names (`inputText`, `dimensions`, `normalize`) are from prior knowledge, **unconfirmed by this fetch** | same; unconfirmed |

Titan V2 at 1,024 dimensions matches the pinned Voyage dimension, but vectors from different models are never mixed in one index: model ID and dimension are part of the cache key and the vector metadata.
