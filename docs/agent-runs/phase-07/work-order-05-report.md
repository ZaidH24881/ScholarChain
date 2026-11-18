# Phase 7, work order 05 report (storage-engineer), condensed by the orchestrator

STATUS: BLOCKED-ON (orchestrator: full sbt check pending). No hook or classifier refusals. No AWS, network, or Docker calls.

## Files
- New main files (`modules/storage/src/main/scala/scholarchain/storage/`): `GraphVectorSettings.scala`, `NeptuneLoad.scala`, `OpenCypher.scala`, `S3Vectors.scala`, `VectorLoader.scala`, `OpenSearch.scala`, `fake/InMemoryGraphVectors.scala`, `aws/GraphVectorAdapters.scala`.
- New tests: `NeptuneSuite` (16), `OpenCypherSuite` (5), `S3VectorsSuite` (15), `GraphVectorAwsLiveSuite` (3, AwsLive, not run).
- New golden files: `test/resources/neptune/headers/*.csv` (9), `neptune/loader-request-coauthored-with.json`, `opencypher/*.{cypher,parameters.json}` (6 templates).
- Modified, additive only:
  - `StorageError.scala`: new services and classifiers.
  - `RuntimeTables.scala`: `ArtifactRegistry` namespace, default `dynamodb-table`; new `neptune-load` and `s3-vectors-index`.
  - `ExportFiles.scala` / `DynamoDbLoader.scala`: shared helpers moved.
  - `Items.scala`: limit constants.
  - `aws/AwsAdapters.scala`: client builders and error mapping.
- `storage/scalafmtAll` reformatted 11 files.

## Tests (agent-observed)
- `sbt -batch scalafmtCheckAll storage/test`: success; 96 passed, 0 failed; 10 s total.
- The AwsLive suites print "finished: 1 failed, 1 ignored, 0 total" (tag exclusion); sbt reports Failed 0.

## Neptune
- Golden headers mirror Spark `Export.neptune`.
- Loader request (golden-tested):
  - `format opencypher`, `mode NEW`, `userProvidedEdgeIds TRUE`;
  - source, role, region, failOnError, parallelism, and queueRequest come from configuration;
  - nodes load before edges (`dependencies`);
  - `updateSingleCardinalityProperties TRUE` only for a replacing load.
- Validation before any load; any reject refuses the whole manifest. It covers:
  - N1 headers and typed values;
  - unique `:ID`;
  - only `part-*.csv` files plus ignored `_` and `.` markers;
  - row count and LogicalTableHash.

  COAUTHORED_WITH rows additionally need endpoints that exist and differ, a count of at least 1, `startYear <= firstYear <= lastYear <= endYear`, a known window, a valid `CoauthorEdgeId`, and a matching DynamoDB coauthor-edge record when that manifest is given.
- Property mapping: firstCollaborationYear → `firstYear`; lastCollaborationYear → `lastYear`; window → `window`, `startYear`, `endYear`; evidence pointer → `coauthorEdgeId`.
- Read-only templates: researcher-by-id, researchers-by-name, coauthors-in-window, coauthor-edge-of-pair, works-of-researcher, bounded-path.
  - Every value is a `$parameter`.
  - The path depth is rendered from a validated integer in [1, `retrieval.max-path-depth`].
  - Limits are in [1, `retrieval.graph-limit`].
  - Injection and no-write-clause tests pass.
- Researcher metrics are looked up in DynamoDB `researcher-metrics`, not on Neptune nodes, because they are per window and Spark exports no node metrics.
- Idempotency:
  - registry `sameLogicalContent`;
  - vanished rows are never deleted (human gate);
  - bounded status polling;
  - only LOAD_COMPLETED is recorded.

## S3 Vectors
- Indexes, one per kind, names from configuration: researcher-profile-v1 (RESEARCHER_PROFILE), collaboration-community-v1 (COMMUNITY), paper-abstract-v1 (WORK), collaboration-path-v1 (COLLABORATION_PATH), topic-institution-summary-v1 (TOPIC). All `float32`, with dimension and metric from configuration.
- Key: `summaryId`.
- Filterable metadata, at most 2 KB as compact JSON: summaryKind, subjectIds, windowKey, windowStartYear, windowEndYear, templateVersion, and the derived researcherIds, communityId, workId, topicId.
- Non-filterable metadata, 7 of 10 keys: metadataVersion, contentHash, textRef, evidenceRef, sidecarHash, embeddingModelId, embeddingModelVersion. Terraform must use exactly `VectorMetadata.NonFilterableKeys`.
- Text and evidence live in a write-once S3 sidecar (`semantic-context-v1`) keyed by its body hash. Text replacements are logged write-once under `<logs>vector-replacements/...`.
- Filters supported: researcher, any researcher, subject, community, work, topic (topic summaries), document types, window (exact, within, overlaps), template version. Unsupported: institution, source dataset, and topic on other kinds, because SemanticSummary has no such fields. `$in` and constraint bounds come from configuration (constraints at most 100).
- Idempotency:
  - an index is skipped by `sameLogicalContent`;
  - each key is checked through GetVectors: an unchanged key is skipped, changed metadata reuses the stored embedding, and new text or a new model is re-embedded and logged as a replacement;
  - a key on several lines rejects every such line;
  - written keys are read back after each overwrite batch, so the design is safe whether or not PutVectors overwrites.
- Batches: put at most 500 and at most 20 MiB; get at most 100. Pacing comes from `min-put-interval-ms` (at least batch × 1000 / 2500). A 400 ValidationException is isolated by halving the batch.
- The embedding port has a deterministic fake. The real adapter is rag-engineer's.

## Retry
- The work order 04 `Retrier` wraps every port call.
- S3 Vectors: 429, 503, 408 and 5xx are retried; 402, 403 and 404 are final.
- Neptune: 429, throttling, 408 and 5xx are retried; TimeLimitExceeded is final; a mid-stream failure is a failure.
- The query timeout is a per-request apiCallTimeout.

## IAM action list (for infra-engineer, Phase 12)
- **Runtime ECS role:**
  - `neptune-db:ReadDataViaQuery` (condition QueryLanguage = OpenCypher), plus `GetEngineStatus` only for a health check; no write, delete or loader action;
  - DynamoDB `GetItem`, `BatchGetItem`, `Query` on the 8 analytics tables; `GetItem` on run-ledger and artifact-registry; `GetItem`, `Query` on entity-link-cache; `PutItem` (conditional), `GetItem`, `Query` on query-session and evidence-bundle;
  - `s3:GetObject` on the semantic-context prefix (plus `kms:Decrypt` with SSE-KMS);
  - `s3vectors:QueryVectors` and `GetVectors` on the 5 indexes.
- **Loader role:**
  - S3 `GetObject` and `ListBucket` on the graph export prefix;
  - S3 `PutObject` (If-None-Match) and `GetObject` on semantic-context and logs;
  - DynamoDB `BatchWriteItem` and `BatchGetItem` on the analytics tables; `PutItem` and `GetItem` on artifact-registry and run-ledger; `PutItem`, `GetItem` and `Query` on entity-link-cache;
  - `s3vectors:PutVectors`, `GetVectors`, `GetIndex`;
  - `neptune-db:StartLoaderJob`, `GetLoaderJobStatus` (optionally `ListLoaderJobs`).
- **Neptune bulk-load role:** `s3:GetObject` and `ListBucket` on the graph prefix, plus `kms:Decrypt`; same Region. infra-engineer confirms the trust principal.
- **AwsLive profile (dev):** S3 Put, Get and Delete on `<reports>/storage-aws-live/*`; DynamoDB Put, Get, Delete, BatchWrite, BatchGet and Query on run-ledger, components and artifact-registry; `s3vectors` GetIndex, Put, Get, Query and DeleteVectors on one test index; `neptune-db:ReadDataViaQuery`.

## OpenSearch
Not implemented. The decision is recorded in the `OpenSearchGate` scaladoc: it would be added only for a measured gain, as a derived index synchronized only from S3 and S3 Vectors, and never as a source of graph facts. `OpenSearchGate.check` fails fast when `opensearch.enabled` is true, and a test covers this.

## Cleanup
- AwsLive: 3 vectors under fresh `aws-live-<uuid>-<n>` keys, deleted in `finally`; the Neptune and GetIndex tests are read-only; no resource is created or deleted.
- Real data: every deletion is human-gated; the loaders never delete.

## Missing core configuration keys (in addition to work order 04's)
- `neptune.loader.{iam-role-arn, fail-on-error, parallelism, queue-request, max-queued-jobs, max-rejects, status-poll-interval-ms, max-status-polls}`
- `s3-vectors.{dimension, distance-metric, put-batch-size, max-request-bytes, get-batch-size, min-put-interval-ms, max-filterable-metadata-bytes, max-in-values, max-filter-constraints, max-rejects}`
- `models.embedding-model-version`

## Risks
1. PutVectors overwrite is unconfirmed; the read-back check fails the load instead of letting content drift.
2. Unconfirmed on Neptune: `LIMIT $limit` as a parameter, the `{`~id`: $x}` map form, the dependency list size, and an empty `_SUCCESS` object under the source prefix.
3. Validation holds the Researcher ID set in memory; full DBLP needs streaming.
4. A retried StartLoaderJob can submit a duplicate job; with stable IDs this is harmless.
5. Rejects are returned and counted, not yet written to the logs area.
6. IAM cannot scope DeleteVectors to a key prefix for the AwsLive test.

## Carry-overs with owners
- spark-engineer: AFFILIATED_WITH, RESOLVES_TO, DERIVED_FROM, SUPPORTED_BY are in core `EdgeType` but not exported (reasons in the agent report); whether to stop writing `_SUCCESS` under Neptune prefixes.
- domain-engineer: the missing core configuration keys (work orders 04 and 05).
- domain-engineer then spark-engineer: institution, source dataset, and topic fields on SemanticSummary.
- rag-engineer: the real EmbeddingPort and embedding model versioning.
- infra-engineer: the IAM list; the 5 indexes with the non-filterable keys; association of the Neptune loader role; the server-side query timeout.
- storage-engineer: write rejects to the logs area; streaming validation at full scale.

## Commands run
114 tool calls, listed in the agent's report. They include read-only `find`, `unzip -l`, `zipinfo` and `javap` on SDK jars in the Coursier cache.
