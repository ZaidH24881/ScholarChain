# Chunking policy `chunking-v1`

Owner: `rag-engineer`. Implementation: `scholarchain.rag.chunking.Chunker`. Numeric bounds come
from configuration (`chunking.max-tokens-per-chunk`, `chunking.overlap-tokens`,
`chunking.max-chunks-per-unit`, in the rag configuration file); the policy version is
`chunking.policy-version`.

## Input

One unit: its key (the vector key, a `SemanticSummary.summaryId` today), its text, and a license
decision for that text (`TextLicense.Permitted(dataset, licenseId)` or `TextLicense.NotPermitted`).

## Rules

1. **License gate (first).** A text is chunked only when its license decision is `Permitted`. A
   `NotPermitted` text, of any length (for example an abstract or full text whose license does not
   allow embedding), is refused (`ChunkRefusal.LicenseNotPermitted`) and never reaches an embedding
   provider. The gate sits in `Chunker.chunk`, which every caller passes before embedding; the license
   decision for third-party long text comes from the dataset manifest's license records (owner
   `dataset-engineer`). Spark-rendered summaries are ScholarChain's own derived texts and are passed
   as `Permitted(SCHOLARCHAIN, scholarchain-derived-summary)` by the ingestion scan (`Corpus.scan`).
2. **Token bound.** Every chunk's estimated tokens (the configured upper-bound estimator, see
   `prompts/embedding/embedding-model-spec-v1.md`) are at most `max-tokens-per-chunk`, which must not
   exceed the provider's per-text context (V4: 32,000 for `voyage-4-lite`; T2: 8,192 for Titan V2).
3. **Structure-aware splitting.** Text is split at paragraph breaks (a blank line), then at sentence
   ends (`.`, `!`, or `?` followed by white space), then at white space, and only as a last resort at a
   code-point boundary. Segments are packed greedily, in order, into chunks.
4. **Overlap.** Each chunk after the first begins with the trailing whole segments of the previous
   chunk whose estimated tokens sum to at most `overlap-tokens`, and always adds at least one new
   segment, so chunking always progresses. `overlap-tokens` must be below `max-tokens-per-chunk`.
5. **Exact text.** A chunk's text is the exact substring of the input between its start and end
   offsets (no rewriting), so its content hash is reproducible.
6. **IDs and hashes.** When a unit yields one chunk, the chunk ID is the unit key (so today's vector
   keys are unchanged). Otherwise chunk `i` (1-based) of `n` has ID `<unit key>#c<i, 4 digits>`. Each
   chunk carries `StableHash.contentHash(chunk text)`.
7. **Count bound.** A unit that would need more than `max-chunks-per-unit` chunks is refused
   (`ChunkRefusal.TooManyChunks`); it is never truncated.
8. **Determinism.** The output is a pure function of (key, text, license decision, policy version,
   bounds, estimator).

## Today

Every Phase 8 unit is a Spark summary of at most 4,096 code points (the longest observed is 1,134,
`docs/agent-runs/phase-08/work-order-04-report.md`), whose estimate is far below 32,000 tokens (V4).
With the configured bound, each unit yields exactly one chunk whose ID is the summary ID. The ingestion
dry run checks this on every real unit and reports the maximum chunk count. The multi-chunk path is
tested on synthetic long text (`ChunkerSuite`).
