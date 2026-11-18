# Phase 8 Human Gate

## Review
Embedding and S3 Vectors ingestion path (storage-engineer and rag-engineer work orders). Code review round 1:
REQUEST_CHANGES (M1: re-embedding the same run with a different model kept old vectors and reported success);
fixed; narrow re-review APPROVE. Last full sbt check: 1,276 passed, 0 failed, 252 s.

## What was built
- Phase 7 carry-over fixed: every DynamoDB row, Neptune element and vector carries its loading run ID; reads go
  through an active-run pointer and fail closed without one.
- Manifest-driven embedding queue (not SQS): skips unchanged text by content hash and model version; hard call
  limit, token budget, dry run, resumable progress in RunLedger.
- Voyage voyage-4-lite (1,024 dimensions, version ems1-8904872500bf63ee) stored in every vector's metadata and the
  cache key; Bedrock Titan configured as the alternative.
- Spark remains the single renderer of vector texts; rag-engineer owns the template specification under prompts/,
  with a conformance test.

## Human runs (my terminal; key only in my shell)
- First attempt: HTTP 429 from the Voyage free tier (3 requests and 10,000 tokens per minute without a payment
  method); nothing embedded; log overwritten by the rerun (recorded in embedding-done-prompt.md).
- After adding a $5 prepaid payment method: 6,038 units embedded in 58 s, 0 rejects, 0 failures, 436,918 tokens.
- Smoke test passed: researcher, topic, community and paper retrieval all rank 1; self-retrieval 25/25; mean AUC
  0.912; local latency p50 12.5 ms, p95 243 ms (in-memory index, not S3 Vectors).

## Rulings
- Corpus of 6,039 units (500 researcher profiles, 100 communities, 8 paths, 5,419 papers, 12 topics) is under
  10,000, per the instructor's guidance in docs/spec/instructor-approvals.md.
- Paper units contain title, venue, year and authors only; no abstracts (OpenAlex not fetched).
- The bounded AWS ingestion into S3 Vectors is deferred to Phases 14–15 (no AWS account yet).

## Cost
Voyage $0.0087 at list price, billed $0 (free tier). Project total at list price: $0.057.

## Carry-over
AWS ingestion and live S3 Vectors latency (Phases 14–15); empty institution IDs in vector metadata; abstracts via
OpenAlex; the seven review minors (owners in phase-08-status.md).

## Ratification
I ratify Phase 8.
Ratified by Zaid Haidry, 2026-11-18.
