# Phase 7, work order 05: Neptune, S3 Vectors, IAM action list, and the OpenSearch decision

Owner: `storage-engineer`
Issued by: orchestrator, 2026-11-17
Territory: `modules/storage/**` only.

This order covers phase prompt items 2 (Neptune), 4 (S3 Vectors), and 5 (OpenSearch), plus the IAM action list the standing instructions ask for. It builds on the foundation from work order 04 (`docs/agent-runs/phase-07/work-order-04-report.md`): reuse its ports, settings record, retry policy, fakes, `ArtifactRegistry`, and reject recording. Do not redesign them; if you must change one, say why.

## Standing instructions (Phase 7)

Same as work order 04 (`docs/agent-runs/phase-07/standing-instructions.md`): Read and plain single read-only commands; narrow sbt tasks only, in the foreground, one at a time, never the full `sbt check`; Write or Edit only; no process tools; **never call AWS**; no Docker or network in tests; storage tests stay unforked and small (`storage/test` in total well under 45 s after this order); a refusal ends that line of work; do not commit. `mcp__aws-docs` is unavailable: design against `docs/agent-runs/phase-07/service-limits.md` and cite its rows.

## Inputs

- `rulings-01.md`: Researcher and Work are not DynamoDB tables; Neptune and S3 hold them, and runtime name resolution uses Neptune or `EntityLinkCache`. So the Neptune researcher-by-ID template is a primary runtime read.
- `service-limits.md`: Neptune N1–N5, S3 Vectors S1–S7, S3 G1.
- `work-order-03-report.md`: the Spark exports. The `NEPTUNE` manifest has 9 `CSV_NEPTUNE_OPENCYPHER` entries: nodes `Researcher`, `Work`, `Venue`, `Institution`, `Topic`; edges `AUTHORED`, `COAUTHORED_WITH`, `PUBLISHED_IN`, `HAS_TOPIC`. Headers are produced in `modules/spark/src/main/scala/scholarchain/spark/Export.scala` (`def neptune`, around line 669; read only). `COAUTHORED_WITH` carries `window`, `startYear`, `endYear`, `jointPublicationCount:Long`, `weight:Double`, `firstYear`, `lastYear`, and `coauthorEdgeId` (the evidence pointer to the `CoauthorEdge` record). The `S3_VECTORS` manifest has 5 JSONL entries (`load/s3-vectors/<kind>/`), key `summaryId`, text `text`, hash `contentHash`, metadata `summaryKind`, `subjectIds`, `windowKey`, `windowStartYear`, `windowEndYear`, `templateVersion`.
- Core: `SemanticSummary`, `SemanticSummaryId`, `SummaryKind`, `CoauthorEdge`, `CoauthorEdgeId`, `GraphEdge`, `LoadableAttributes`, `config/ScholarChainConfig.scala` (`NeptuneConfig(endpoint, port, queryTimeoutMs)`, `S3VectorsConfig(vectorBucket, indexes: VectorIndexes(researchers, communities, abstracts, paths, topicInstitutions))`, `OpenSearchConfig`).

## Required design and implementation

### Neptune (prompt item 2)

1. **Bulk-load manifests and requests.** From a validated `NEPTUNE` `LoadManifest`, build the loader requests (N2): `format: "opencypher"`, `userProvidedEdgeIds: TRUE`, `source` = the configured S3 prefix of the export, `iamRoleArn` and `region` from configuration, `failOnError`, `parallelism`, `queueRequest` and `dependencies` (nodes before edges), all from configuration. A port submits a request and polls status (fake in tests; the real adapter uses the `neptunedata` client, which the loader role uses, never the runtime role).
2. **Header and file validation before any load (golden-file tests).** Check each entry's CSV header against the N1 rules and against a golden expected header per label checked into `src/test/resources`. Node files: `:ID`, `:LABEL`, typed properties. Edge files: `:ID`, `:START_ID`, `:END_ID`, `:TYPE`. Only N1 types. No space, comma, CR, or LF in names.
3. **Coauthor-edge endpoint and evidence validation.** For a `COAUTHORED_WITH` file and the `Researcher` node file of the same run:
   - every `:START_ID` and `:END_ID` is a Researcher `:ID`;
   - start differs from end;
   - `jointPublicationCount` is at least 1, and `firstYear <= lastYear` within `[startYear, endYear]`;
   - `coauthorEdgeId` is non-blank, is a valid `CoauthorEdgeId`, and, when the `DYNAMODB` manifest of the same run is given, names an existing `coauthor-edges` record whose endpoints and window agree;
   - edge `:ID`s are unique.
   Failures are rejects with file and line, bounded by configuration. Small fixtures only.
4. **Relationship coverage.** The prompt lists `AFFILIATED_WITH`, `RESOLVES_TO`, `DERIVED_FROM`, and `SUPPORTED_BY` "as required by the implemented graph model". The Spark graph does not export them. Do not invent graph data. State for each why it is absent and which owner would add it (spark-engineer or domain-engineer); that becomes a carry-over.
5. **Coauthor-edge properties.** The prompt names `jointPublicationCount`, `firstCollaborationYear`, `lastCollaborationYear`, the selected time window, and an evidence pointer. Map them to the exported names (`firstYear`, `lastYear`, `window`/`startYear`/`endYear`, `coauthorEdgeId`) in the query layer, and document the mapping. Do not edit Spark.
6. **Researcher metrics in Neptune.** Decide whether runtime metric lookups go to Neptune node properties or to the DynamoDB `researcher-metrics` table from work order 04, from the bounded runtime access patterns. Justify it. Do not add graph data that Spark does not export.
7. **Idempotent reload.**
   - IDs are stable Spark IDs.
   - Unchanged entries are skipped by `ArtifactRegistry` with `sameLogicalContent`, never by file hash.
   - Bulk load does **not** update properties of existing IDs by default (N2), so a changed entry is loaded with `updateSingleCardinalityProperties: "TRUE"`. Document that choice.
   - Rows that disappear from a new export are **not** deleted by a bulk load. Deleting graph data is a data-destruction human gate (`docs/agents.md`), so report it as a limitation and never delete.
   - Duplicate IDs in one load are resolved non-deterministically by Neptune (N2), so validation rejects them before loading.
8. **Parameterized openCypher (golden-file tests).**
   - Provide an allowlist of read-only query templates for the runtime:
     - researcher by ID;
     - coauthors of a researcher in a window, ordered and bounded by a limit;
     - the coauthor edge of a pair in a window, with its evidence pointer;
     - a bounded shortest path between two researchers in a window, with a depth bound;
     - and any others the RAG stages will need, kept small.
   - Every value is a `$parameter`: no string interpolation of user input, and limits and depths come from configuration and are bounded.
   - Golden files hold the exact query text and the JSON `parameters` for sample inputs.
   - A test proves that a malicious input such as `x' OR 1=1 //` ends up only inside `parameters`, never in the query text.
   - Templates contain no write clauses (`CREATE`, `MERGE`, `SET`, `DELETE`, `REMOVE`, `LOAD CSV`, `CALL`), and a test checks that.
   - The query port's real adapter uses `neptunedata` `executeOpenCypherQuery` with `parameters` (N5). Apply the configured timeout, and treat a mid-stream error (N4) as a failure.
9. **Read-only runtime credentials.** The runtime query port exposes only the allowlisted read templates; the loader port is a separate interface that runtime composition does not get. The IAM split is in the list below.

### S3 Vectors (prompt item 4)

1. **Index specifications.** One abstraction per vector index:
   - name, from `VectorIndexes` configuration;
   - `dataType: float32`, with the dimension and distance metric from configuration;
   - the non-filterable metadata keys (immutable after creation, S6);
   - the summary kind it holds.

   The required indexes are `researcher-profile-v1` (`RESEARCHER_PROFILE`), `collaboration-community-v1` (`COMMUNITY`), `paper-abstract-v1` (`WORK`), `collaboration-path-v1` (`COLLABORATION_PATH`), and `topic-institution-summary-v1` (`TOPIC`); the names come from configuration, and the default values in documentation and tests are these names. Validate the S5 and S6 name rules.
   - Real adapter: **no create or delete calls**, because Terraform owns resources. Provide a read-only verification that a live index matches its spec (`GetIndex`), for the AwsLive tests and for deploy checks. The fake may create indexes for tests.
2. **Embedding is a port.** The loader takes an embedding port: text in, `float32` vector of the configured dimension out, with a model ID and version from configuration. Tests use a deterministic fake embedder. Do not call Bedrock or any model: the real embedder is a rag-engineer concern (embedding model versioning) and a later work order. Reject vectors with NaN or Infinity, wrong dimensions, or (for cosine) all zeros (S4).
3. **Long text in ordinary S3.** Store each summary's text, and its evidence IDs, in ordinary S3 under the semantic-context prefix, using the work order 04 S3 adapter (write-once, content hash). Vector metadata keeps only compact fields and references.
   - **Filterable** metadata, within 2 KB (S1): `summaryKind` (also the document type), `subjectIds`, `windowKey`, `windowStartYear`, `windowEndYear`, `templateVersion`, plus derived compact fields that the prompt's filters need and the data supports, for example a researcher ID for profiles or a community ID for community summaries. Compute the encoded size, and reject a vector whose filterable metadata exceeds the configured bound (at most 2 KB).
   - **Non-filterable**: the S3 reference to the text, `contentHash`, the evidence reference, and the embedding model version, within 10 keys (S1).
   - Supported filters: researcher, year window (`windowStartYear`/`windowEndYear` with `$gte`/`$lte`), document type, and community, where supported. Topic, institution, and source dataset cannot be filtered today, because `SemanticSummary` does not carry them; say so per filter, and name the owner who could add them. Respect the 100-constraint limit (S1/S2), and bound `$in` sizes from configuration.
4. **Stable keys and no silent text drift.**
   - The vector key is stable (normally `summaryId`, at most 1,024 characters, S4).
   - Because `SemanticSummaryId` does not hash the text, the same key can meet new text in a later run. Detect this through `ArtifactRegistry` or a per-key content-hash record, re-embed, and record the replacement explicitly. The S3 text object is addressed by content hash, so a stored pointer always resolves to the exact text it was embedded from.
   - Skip re-embedding when the content hash is unchanged.
   - Whether `PutVectors` overwrites an existing key is unconfirmed (S7 suggests it does), so the design must be correct either way.
   - Duplicate keys inside one table or batch are rejects, never last-writer-wins.
5. **Batch writes, retries, rejects.**
   - Batches hold at most 500 vectors and at most 20 MiB (S1), with the batch size from configuration.
   - Retry 429, 503, 408, and 500 under the work order 04 policy, and respect the per-index rate limits (S1) with a configured pacing bound.
   - A 400 `ValidationException` for one batch is split or isolated so that only the bad vectors are rejected.
   - Rejected vectors are recorded with key, reason, and source line.
   - Table-level idempotency uses `sameLogicalContent`.
6. **Query.**
   - A query port takes a vector, topK (bounded by configuration, at most S1's limit), and a typed filter that compiles to the S2 filter JSON.
   - It returns keys, distances, and metadata.
   - With `returnMetadata` or a filter, the runtime role needs `s3vectors:GetVectors` too (S7).
   - Results carry the S3 text references. A text fetch is a separate bounded call.

### OpenSearch (prompt item 5)

Not implemented. No hybrid lexical retrieval and no measured hot tier are planned, so OpenSearch would be an undocumented second source of truth. Record that decision in one place in the module (for example the scaladoc of the storage package object or a short `README` under `modules/storage`), with the conditions under which it would be added and the rule that it would be synchronized only from durable S3 and S3 Vectors data. `OpenSearchConfig.enabled` stays false; if it is true, fail fast.

### IAM action list (for infra-engineer, Phase 12; write no infrastructure)

In your report, list per role the exact IAM actions and resource scopes, citing N3, S7, and G1:
- **runtime services (ECS):**
  - Neptune: read-only actions (`neptune-db:ReadDataViaQuery`, plus status reads if needed); never write, delete, or loader actions;
  - DynamoDB: reads on the analytics tables; conditional writes only on `QuerySession` and `EvidenceBundle` if runtime writes them (say which);
  - S3: `GetObject` on semantic-context;
  - S3 Vectors: `QueryVectors` and `GetVectors`;
- **loaders (pipeline):** the S3, DynamoDB, S3 Vectors, and `neptune-db:StartLoaderJob`/`GetLoaderJobStatus` actions they use;
- **Neptune bulk-load role** (assumed by Neptune): S3 read on the export prefix, plus `kms:Decrypt` if SSE-KMS;
- **AwsLive test profile.**

## Required tests (small, fakes and golden files only)

- Neptune:
  - golden headers per label;
  - a bad header (space or bad type) rejected;
  - edge endpoints missing from the node file rejected;
  - a self-loop rejected;
  - `firstYear > lastYear` rejected;
  - a missing or malformed `coauthorEdgeId` rejected;
  - an evidence pointer that disagrees with the DynamoDB record rejected;
  - a duplicate edge ID rejected;
  - the loader request JSON golden file;
  - nodes before edges (dependencies);
  - an unchanged entry skipped on reload;
  - a changed entry loaded with `updateSingleCardinalityProperties`.
- openCypher: golden query text and parameters per template; the injection test; the no-write-clause test; limits and depth bounds enforced.
- S3 Vectors:
  - serialization round trips of metadata and the S3 text sidecar;
  - missing and malformed metadata rejected;
  - filterable metadata over the bound rejected;
  - **duplicate vector keys** rejected;
  - an idempotent reload writes and embeds nothing;
  - a changed text under the same key is re-embedded and recorded;
  - batching at 500, and `ValidationException` isolation;
  - 429 then success;
  - NaN, wrong-dimension, and zero vectors rejected;
  - the filter compiler: operators, `$in` bound, constraint count;
  - the index-spec name rules.
- AwsLive tests: written, tagged `AwsLive`, guarded by the explicit profile like work order 04, bounded (a handful of vectors in an existing configured index, one parameterized read query, `GetIndex` verification), cleaning up only what they wrote. Never create or delete indexes, buckets, or clusters. Not run.

## Done criteria

- `sbt -batch storage/test` and `sbt -batch scalafmtCheckAll` pass after your last source change. Report the `storage/test` time.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- Your report covers, per the role contract and the phase prompt:
  - schemas, keys, indexes, and metadata fields (filterable and non-filterable);
  - batch sizes;
  - retry policy;
  - idempotency strategy;
  - service limits, with the `service-limits.md` row behind each choice;
  - the IAM action list;
  - the OpenSearch decision;
  - cleanup procedures (AwsLive test items; and, for real data, which deletions are human-gated);
  - the carry-overs with owners.

  `COMMANDS RUN` lists every tool call.
