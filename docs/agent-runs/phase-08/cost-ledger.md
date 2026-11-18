# Phase 8 cost ledger (orchestrator; counts toward the $25 project cap)

| Date | Item | Provider / model | Run by | Calls | Tokens (provider-reported) | List price USD | Billed USD | Evidence |
|---|---|---|---|---|---|---|---|---|
| 2026-11-18 04:24 | Embedding run, attempt 1 (nonce `p8-embed-1`): stopped `RETRIES_EXHAUSTED` on HTTP 429 (no payment method: 3 RPM, 10K TPM per Voyage's 429 message) | Voyage / `voyage-4-lite`, 1024-d float | human, own terminal | 5 (all 429) | 0 | 0 | 0 | human message 2026-11-18; `target/rag-store-p8/rag-reports/embedding-execute-1794997468624.json` (outcome `STOPPED_RETRIES_EXHAUSTED`, calls 5, embedded 0) |
| 2026-11-18 04:36 | Embedding run, attempt 2 (same nonce, resumed after a $5 prepaid payment method was added) | Voyage / `voyage-4-lite`, 1024-d float | human, own terminal | 49 (1 × 429, 48 × 200) | 436,918 | **0.00873836** | 0 (within the 200M free tokens) | `human-embedding-run.txt`; `target/rag-store-p8/rag-reports/embedding-execute-1794998179578.json` |
| 2026-11-18 04:36 | Retrieval smoke test, 20 query embeddings (`input_type` query) | Voyage / `voyage-4-lite` | human, own terminal | 20 | not reported in the summary line | < 0.0001 (not itemized; query texts are short) | 0 (free tier) | `human-smoke-test.txt`; `target/rag-store-p8/rag-reports/smoke-1794998205881.json` |

**Phase 8 total at list price: $0.0087** (embedding), plus a negligible smoke-test amount. **Billed: $0**, because usage is within Voyage's 200M free tokens (embedding-provider-facts V8). The $5 prepaid balance is a payment method, not spend.

**Running project total at list price:** Phase 5 $0.0481310 (Anthropic) + Phase 8 $0.0087384 (Voyage) = **$0.0568694**. **Remaining under the $25 cap: about $24.94.** No AWS cost: no AWS account exists yet.

## Notes
- Price: $0.02 per million tokens (V8). 436,918 × $0.02 / 1,000,000 = $0.00873836.
- Estimate vs actual: the dry-run worst case was 1,916,541 tokens ($0.0383). Actual was 436,918, 22.8% of the estimate. `estimateUndercounts` is empty: no batch exceeded its estimate.
- The run counted 54 calls across both attempts for the same embedding run ID (`callsUsedInRun`), under the hard limit of 80.
- Instructor reply 3: track usage cost before credits and actual charges, including Voyage. Both columns are recorded above.
