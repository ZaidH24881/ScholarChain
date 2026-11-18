# Phase 8 close report: embedding and S3 Vectors ingestion path

Orchestrator, 2026-11-18. Nothing is committed. For human ratification.

## Gates

| Gate | Result | Evidence |
|---|---|---|
| Full `sbt -batch check` (after the last source change) | Passed: 1,276 tests, 0 failed, 252 s (limit 480 s) | `check-02-evidence.txt` (04:19:06); marker newer than every changed file |
| Earlier full check (before the repair) | Passed: 1,274 tests, 0 failed, 258 s | `check-01-evidence.txt` (03:58:59) |
| Code review, one round | REQUEST_CHANGES: 1 major (M1), 7 minors | `work-order-06-review-report.md` |
| M1 repair and narrow re-review | APPROVE | `work-order-07-report.md`, `work-order-08-review-report.md` |
| Real embedding run (human) | Completed: 6,038 texts embedded, 0 rejects, 0 failures, all five indexes loaded | `human-embedding-run.txt` |
| Retrieval smoke test (human) | Passed: every kind 1.0, self-retrieval 1.0, mean AUC 0.912 | `human-smoke-test.txt` |
| Bounded AWS ingestion | **Deferred to Phases 14–15** (no AWS account; standing instructions). Ingestion is written against the S3 Vectors port, tested on the in-memory fake, and run for real on the local file-backed stand-in | standing instructions |

## What was built (work orders 01–08)

| WO | Owner | Result |
|---|---|---|
| 01 | build-engineer | `bedrockruntime` 2.57.8 for `rag` (Titan alternative); only `url-connection-client` |
| 02 | storage-engineer | **Phase 7 carry-over 3 closed:** active-run pointer per target (`dynamodb`, `neptune`, `s3-vectors/<index>`), run stamp on every row (`loadRunId`), graph element (`runId` column added while staging), and vector (`runId` metadata); every runtime read goes through the pointer and fails closed without one; caller filters cannot widen the run clause |
| 03 | storage-engineer | Manifest-driven embedding queue (`embedding-work-manifest-v1`), batch `EmbeddingPort`, cache key over content hash + provider + model + version token + dimension + input type, hard call limit, token budget, pacing, resumable progress in RunLedger, `vector-metadata-v2`, JSON-sized PutVectors batches (Phase 7 minor 6 fixed), local file-backed stand-in |
| 04 | spark-engineer | Slice rerun with every canonical work as a paper unit (`local-slice-spec-p8.json`, configuration only): run `run-038f46c4fec96549c8eff2ff2e90d2d7`, 6,039 vector units, 0 invariant failures |
| 05 | rag-engineer | Template registry (Spark stays the renderer, rulings-01), chunking policy, embedding model spec and version token, Voyage and Titan adapters, dry-run cost estimate, human-run ingestion and smoke-test mains, semantic-context block schema |
| 06–08 | code-reviewer, storage-engineer | Review, M1 repair, re-review (above) |

## Report items required by the phase prompt

### Embedding model version
- Provider Voyage, model **`voyage-4-lite`**, output dimension **1024**, dtype float, `truncation=false`, `input_type` document for the corpus and query for queries (`prompts/embedding/embedding-model-spec-v1.md`).
- Version token **`ems1-8904872500bf63ee`** (SHA-256 over every spec field). It is the storage `modelVersion`: part of the cache key and of `embeddingModelVersion` in every vector's metadata. Any spec change produces a new token and re-embeds everything; after M1, a model change for the same run replaces every vector, and search refuses hits from another model.
- Alternative (configured, not run): Bedrock Titan Text Embeddings V2, `amazon.titan-embed-text-v2:0`, 1024.

### Corpus and index counts
6,039 units from the Phase 8 Spark run; under 10,000, so the instructor guidance applies (`docs/spec/instructor-approvals.md`, Replies 1 and 4: fewer vectors when the bounded real-data subset produces fewer meaningful units; report the actual count).

| Index | Source template | Vectors (all = active run) |
|---|---|---|
| `researcher-profile-v1` | `researcher-profile-v1` | 500 |
| `collaboration-community-v1` | `community-summary-v1` | 100 |
| `collaboration-path-v1` | `collaboration-path-v1` | 8 |
| `paper-abstract-v1` | `work-summary-v1` | 5,419 |
| `topic-institution-summary-v1` | `topic-summary-v1` | 12 |
| **Total** | | **6,039** |

The 500, 100, and 12 limits are the Phase 6 summary settings; 8 is the number of benchmark paths found; 5,419 of 5,421 canonical works have a paper unit (the 2 others have no resolved author).

### Throughput (attempt 2)
- 6,038 texts embedded and 6,039 vectors loaded locally in 57.6 s end to end: **104.9 units per second**, including 1 s pacing between calls, cache writes, and loading.
- 48 batches of up to 128 texts (the last 22); 48 successful provider calls with latencies **277 to 945 ms**; 1 call returned 429 and was retried.
- Planning (dry run, no provider): 6,039 units in 1.9 s.

### Rejected records
- 0 everywhere: plan rejects 0, registry rejects 0, decode failures 0, chunk refusals 0, invalid vectors 0, load rejects 0, failures 0.
- Upstream: 2 of 5,421 canonical works have no paper unit (no resolved author; Spark WO 04).

### Duplicate handling
- 1 duplicate text among 6,039 units: embedded once and reused through the cache (6,038 unique texts). Duplicate vector keys would be rejected line by line (none occurred).
- Unchanged text under the same model is never re-embedded (cache key, tested). The first attempt (429, 0 embedded) and the resume used the same embedding run ID: 54 calls counted across both, under the hard limit of 80; nothing was paid twice.

### Query latency samples
Labelled **local in-memory index (LocalStandIn), not S3 Vectors**: 45 queries (20 provider-embedded queries and 25 document-as-query checks), p50 **12.5 ms**, p95 **243.1 ms**, max **376.4 ms**. S3 Vectors latency is a Phase 14–15 measurement.

### Retrieval smoke test (`retrieval-smoke-v1`, fixed before the run)
- Known-neighbor cases, k = 10, 5 per kind: researcher 5/5, topic 5/5, community 5/5, paper 5/5. Every expected unit ranked **1**. Scores: researcher 0.35–0.46, community 0.46–0.52, topic 0.61–0.72, paper 0.66–0.72.
- Self-retrieval: 25/25 at rank 1 (5 per kind, including paths).
- Same-community AUC over 20 communities: mean **0.912** (threshold 0.55), range 0.52–1.0.
- Cases are derived from the run's own records, not hand-picked IDs; a homonym counts as a match for every unit with that name.

### Metadata schema (`vector-metadata-v2`)
- Filterable (19): `summaryKind` (document type), `subjectIds`, `templateVersion`, `windowKey`, `windowStartYear`, `windowEndYear` (absent for WORK and TOPIC), `researcherIds`, `communityId`, `workId`, `topicId`, `topicIds`, `institutionIds` (always empty: `SemanticSummary` has no institution field), `sourceDataset` (`SCHOLARCHAIN`), `embeddingProvider`, `embeddingModelId`, `embeddingModelVersion`, `embeddingDimension`, `embeddingInputType`, `runId`.
- Non-filterable (6 of 10): `metadataVersion`, `vectorKey`, `contentHash`, `textRef`, `evidenceRef`, `sidecarHash`.
- Bounds: filterable ≤ 2 KB (tested at the worst case), lists ≤ `s3-vectors.max-metadata-list-values` = 10 (longest observed: 5). Authoritative text and evidence stay in write-once ordinary-S3 documents (`textRef`, `evidenceRef`).

### Contract tests (local)
Storage 145 tests (run scoping, pointer rules, work-manifest determinism, skip by cache key, limits and resume, retries and RunLedger, vector checks, metadata sizes, model-change reload, local stand-in); rag 42 tests (registry and Spark drift guard, chunking, model spec, Voyage and Titan codecs on stub transports, key redaction, wire-log refusal, semantic-context schema, smoke checker). No test makes a network call.

## Limitations
- **No abstracts.** `paper-abstract-v1` holds `work-summary-v1` texts (title, venue, year, authors, topics), because OpenAlex abstracts were not fetched. Only 4 works have topics.
- **No AWS yet.** S3 Vectors ingestion, PutVectors overwrite behaviour, empty-list metadata, and real query latency are unverified until Phases 14–15.
- **Institution filter** cannot work: no institution IDs exist in the summaries.
- **Token estimate** overcounts about 4.4× (1,916,541 estimated vs 436,918 reported). That is safe for budgets but makes the worst-case cost high.
- Voyage's unpaid tier allows 3 RPM and 10K TPM (from Voyage's own 429 message; fact V7 had left this unstated). It needs a payment method to run at the configured pace.

## Carry-overs (owners)
- Review minors m1–m7 (`work-order-06-review-report.md`):
  - m1: chunking is not applied to what gets embedded. Owners: rag-engineer and storage-engineer.
  - m2: rag uses the storage fake and the stand-in classes. Owner: rag-engineer.
  - m3: the smoke test does not pace its calls. Owner: rag-engineer.
  - m4: call and token counting gaps on a crash. Owner: storage-engineer.
  - m5: no `https` check on the endpoint. Owner: rag-engineer.
  - m6: a hard-coded evidence bound of 64. Owner: rag-engineer.
  - m7: Titan `close()` builds an unused client. Owner: rag-engineer.
- Core configuration keys, to be added by domain-engineer before the services phase:
  - `dynamodb.max-query-pages`;
  - the `embedding.*` keys, `models.embedding-provider`, and `s3-vectors.max-metadata-list-values`;
  - rag `RagConfig.ProposedCoreKeys`;
  - the 41 Phase 7 keys.
- IAM and index definitions for Phases 14–15. Owner: infra-engineer.
  - Loader access to `neptune-staging/`, `embedding-cache/`, and `embedding-work/`.
  - Runtime GetItem on `active-run/*`.
  - The six non-filterable keys, which are immutable.
- `prompts/` is not on the classpath. Owner: build-engineer.
- Spark's WORK selection uses an unpartitioned global window. Owner: spark-engineer.
- In-place re-stamping before the pointer moves (WO 02 risk 1). The three pointers move independently. `LocalStandIn.open` adopts any existing directory as a store. Owner: storage-engineer.
- Update `embedding-provider-facts.md` V7 with the observed unpaid-tier limits (orchestrator; done in this report).

## Process
- Refusals, none retried:
  - the orchestrator's `rg` with parentheses;
  - the WO 02 agent's `rg` with an alternation;
  - the orchestrator's `jq` filter with parentheses, used for latency percentiles. It was replaced by the min and max already read from the JSON.
- Rule departures:
  - Agents reformatted files with `scalafmtAll` from the shell in WO 02, 03, 05, and 07. The stop hook does not record these changes (limitation 2). Every changed file is older than the last passing check.
  - The WO 03 agent ran one sbt command through a pipe, against the standing rule. It was not refused.
- The stop hook started full checks on its own (02:11, 02:40, 03:09, 03:19, 03:54, 04:14). Before starting any agent sbt or my own, I waited for the lock to clear. The first hook check may have overlapped the WO 02 agent's sbt. I can't verify that without process tools.
- The review was moved before the human run, so the key handling and the limits were checked before the key was used.
- The human's first attempt hit HTTP 429 (no payment method). The rerun resumed on the same nonce without paying twice.

## To commit (human)
- Source:
  - `build.sbt`, `project/Versions.scala`;
  - `modules/storage/**` (main, tests, golden and staged fixtures);
  - `modules/rag/src/**`;
  - `prompts/{templates,chunking,embedding,smoke}/` and `prompts/schemas/semantic-context-block-v1.*`;
  - `modules/spark/src/test/resources/local-slice-spec-p8.json`.
- Phase record: `docs/agent-runs/phase-08/`.
- Leave out `target/`: the Spark run `target/spark-graph-p8/` and the local store `target/rag-store-p8/`, which is 124 MB.
- `human-gate.md` and `commit.txt` are yours to write.
