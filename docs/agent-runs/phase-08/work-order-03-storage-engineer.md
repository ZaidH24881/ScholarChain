# Phase 8, work order 03: manifest-driven embedding queue and S3 Vectors ingestion

Owner: `storage-engineer`
Issued by: orchestrator, 2026-11-18
Territory: `modules/storage/**` only.
Depends on: work order 02 (run-scoped reads), which you completed in an earlier context; read its report first.

Standing instructions: as in work order 02 (`docs/agent-runs/phase-08/standing-instructions.md`). No AWS, no network, no Voyage call anywhere in your work: you never read or reference the value of `VOYAGE_API_KEY`.

## Inputs

- Phase prompt: `docs/agent-runs/phase-08/prompt.md` (storage-engineer items).
- `docs/agent-runs/phase-08/embedding-provider-facts.md` (V1 to V9, T1 to T5). Pinned: `voyage-4-lite`, dimension 1024, float32.
- `docs/agent-runs/phase-08/rulings-01.md`: Spark renders every text; vector units are core `SemanticSummary` records from the Spark S3 Vectors load manifest (five kinds, five indexes).
- `docs/agent-runs/phase-07/service-limits.md` (S3 Vectors S1 to S7) and your Phase 7 code: `VectorIndexLoader`, `EmbeddingPort`, `S3Vectors.scala` metadata, `RuntimeTables.scala` RunLedger, `fake/InMemoryGraphVectors.scala`.
- The work order 02 report (`docs/agent-runs/phase-08/work-order-02-report.md`).

## Division of work with rag-engineer (work order 05)

You own the queue, batching, skipping, persistence, metadata, ledger, and the port. rag-engineer owns the provider adapters (Voyage over `java.net.http`, Bedrock Titan), embedding model versioning, provider cost and token estimates, and the human-run command-line entry point, which composes your ports. So everything you build must be usable from `modules/rag` **through port interfaces and factories only** (`CLAUDE.md`: rag depends on storage through ports). Design the port so a provider adapter can be written without knowing anything about queues or S3.

## Required design and implementation

1. **Batch embedding port.** Evolve `EmbeddingPort` to embed a batch: an ordered batch of texts in, the same number of vectors out (or a typed failure for the whole batch, or per-item failures if you can justify them), with `modelId`, `outputDimension`, a provider name, and `inputType` (document or query). Validate every returned vector: count, dimension, finite values, not all zero. Keep a single-text query path for retrieval. Update `fake.DeterministicEmbedder`.
2. **Embedding work manifest (the queue).** Manifest-driven, not SQS. From an `S3_VECTORS` load manifest plus the export files, plan an immutable, versioned embedding work manifest: one work item per vector unit (index, key, content hash, text reference, token estimate supplied by a port the provider implements), grouped into batches bounded by configured maximum texts per batch (at most 1,000, V2), maximum estimated tokens per batch (at most 1M, V3), and maximum tokens per text (V4; a text over it is a reject, never truncated, matching `truncation=false`). The plan is deterministic: the same inputs give byte-identical work manifests with a stable ID.
   - **Skip unchanged.** The cache key is (content hash, provider, model ID, output dimension, input type). An item whose key already has a stored vector is skipped with no embedding call, in this run or across runs; this subsumes the Phase 7 per-key compare. A changed text or a changed model or dimension is re-embedded.
   - **Duplicates.** Within a run, two units with the same cache key are embedded once and reused; report the count. Duplicate vector keys keep the Phase 7 rule (every such line rejected).
   - **Bounded execution.** A hard call limit (maximum provider calls for the run), a token budget, a pacing interval, and the Phase 7 `Retrier` for retryable provider failures (429 and 5xx, V6; the adapter maps provider errors into your error types), all from configuration with no literal defaults in main code. Hitting a limit stops cleanly: completed batches stay done, the rest stay pending, and the outcome names the limit.
   - **Resume.** Progress is checkpointed per batch so a stopped or crashed run resumes without re-embedding finished batches.
   - **Dry run.** A planning mode that reads the export, applies the skip rules, and returns counts (units, skipped, duplicates, to embed, rejects), batches, calls, and estimated tokens, with **no** embedder call. rag-engineer turns the tokens into cost.
3. **Vector writes.** Embedded batches go to S3 Vectors through the Phase 7 writer (PutVectors at most 500, 20 MiB, pacing, read-back after overwrite, ValidationException isolation), one index per summary kind: `researcher-profile-v1`, `collaboration-community-v1`, `paper-abstract-v1`, `collaboration-path-v1`, `topic-institution-summary-v1`. Fix the Phase 7 review minor 6 on the way: the request-size estimate must reflect the JSON request, not 4 bytes per float.
4. **Ordinary S3.** The authoritative source text and the generated profile document (the semantic-context document) are stored write-once in the semantic-context area before the vector that points at them (Phase 7 rule). Keep that; add whatever the work manifest and checkpoints need under a run-scoped prefix.
5. **Compact metadata.** Each vector carries: vector key; researcher or community ID (whichever applies); time window (key and start and end years); topic and institution IDs; document type (summary kind); source dataset; embedding provider, model ID, model version, and output dimension; text content hash; run ID; template version. Decide filterable versus non-filterable per field against S1 (filterable at most 2 KB, total at most 40 KB, at most 10 non-filterable keys; check the exact limits in `service-limits.md`) and the queries the runtime will filter on. Derive topic IDs from evidence IDs when the kind carries them; institution IDs do not exist in `SemanticSummary` (Phase 7 carry-over): carry an empty, documented field rather than inventing values. Record the exact metadata schema with a version token and a byte-size test at the worst case.
6. **RunLedger.** Record the embedding run in `RunLedger`: start (put-if-absent), per-batch outcome counts, failures with reason and retry counts per batch, limits reached, and the terminal status, under the conditional rules from Phase 7. A rerun of the same run ID resumes and does not double-count.
7. **Local persistence for the human run.** No AWS account exists, and the human runs the real embedding generation in their own terminal (rag-engineer's entry point). Provide a file-backed local implementation of the vector store, the write-once object store, and the run ledger (or a snapshot and restore of the in-memory fakes to a local directory), so the human's run leaves durable output under a directory they name, a second run skips everything unchanged, and rag-engineer's smoke tests can load the real vectors into the in-memory index. It must be behind the same ports, write only inside the given directory, and be clearly named as a local stand-in, not an AWS adapter. Fakes still in main scope stay a carry-over (Phase 7 minor 11).

## Required tests (fakes only, small)

- Work-manifest determinism: same inputs give the same bytes and ID; batch bounds by count and by tokens; an over-long text is a reject.
- Skip by cache key: identical rerun makes zero embedder calls; a model or dimension change re-embeds everything; a text change re-embeds one.
- In-run duplicates embedded once.
- Hard call limit and token budget stop cleanly; resume completes without re-embedding finished batches.
- Retry: 429 then success; a non-retryable failure is recorded in RunLedger with its retry count.
- Vector validation: wrong count, wrong dimension, NaN, all-zero.
- Dry run makes no embedder call and reports the counts.
- Metadata: every field present for each of the five kinds; worst-case filterable size under the bound.
- The local file-backed store: survives a restart (new instance over the same directory), refuses paths outside its directory.

## Done criteria

- `sbt -batch storage/test` and `sbt -batch scalafmtCheckAll` pass after your last source change; report the time.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- The report states: the port signatures rag-engineer will implement and call (exact Scala signatures); the work-manifest schema and version; batching and limit settings with the fact or limit row each relies on; the metadata schema with filterable flags and sizes; the RunLedger fields; the local persistence layout; the configuration keys (list any missing from core; do not edit `modules/core`). `COMMANDS RUN` lists every tool call.
