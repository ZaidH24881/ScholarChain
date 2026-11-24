# ScholarChain storage contract

Owner: `storage-engineer`. Phase 11, work order 25 (human rulings 3, 4, and 5).

This document is the storage contract that Terraform (Phase 12, `infra-engineer`) and the services
(`service-engineer`) build on. Physical table names are always `dynamodb.table-prefix` + the logical
name below ([`TableNames`](../src/main/scala/scholarchain/storage/StorageSettings.scala)); physical
index names are `dynamodb.index-prefix` + the logical index name. No name, bucket, endpoint, or
region is hard-coded: every value comes from configuration.

Service limits used below are the DynamoDB limits recorded in
`docs/agent-runs/phase-07/service-limits.md` (D1: item size 400 KB, `BatchWriteItem` 25 items,
`BatchGetItem` 100 keys, `Query` page 1 MB). The TTL behavior noted in section 3 could not be
re-checked against current AWS documentation in this work order (the `aws-docs` MCP server failed
to connect), so the design does not depend on when TTL deletes an item: every read treats an item
whose TTL time has passed as absent.

## 1. Serving only COMPLETE runs (rulings 3 and 4)

### Load gate

Loaders (`DynamoDbManifestLoader`, `NeptuneBulkLoader`, `VectorIndexLoader`) accept only a valid
`load-manifest-v3.1` manifest of their own target, with `runId` and `expectedCounts`
(`LoadGate.check`). A v3 manifest, or any manifest without expected counts, is refused as not
loadable. The Spark job writes v3.1 manifests only for runs with no invariant failure (work order
24). The Neptune loader also requires the DynamoDB evidence manifest to be of the same run with the
same expected counts (`LoadGate.sameRun`). `LoadGate.runSet` checks a complete run set
(`LoadManifest.runSetErrors`).

### Load states (artifact-registry table, no new table)

| Key | Value |
|---|---|
| `artifactId` (PK, S) | `load-state/<target>`: `load-state/neptune`, `load-state/dynamodb`, `load-state/s3-vectors` (the vector manifest), `load-state/s3-vectors/<indexName>` |
| `entryKey` (SK, S) | `STATE` |
| attributes | `target`, `runId`, `loadManifestId`, `status` (`LOADING`, `COMPLETE`, `INCOMPLETE`), `expectedCount` (N), `loadedCount` (N), `revision` (N), `updatedAt` (S, ISO-8601 UTC), `detail` (S, optional), `itemFormat` |

- **Skip rule (work order 36, B35b-1).** An entry is skipped only when its registry `CURRENT`
  records this run with the same logical content (and, for a vector index, the same embedding
  model) **and** the target's load state is `COMPLETE` for this run (the `dynamodb` state for a
  DynamoDB table, the index's state for a vector index, the `neptune` state for a graph entry).
  With any other state (`LOADING` or `INCOMPLETE` of any run, no state, or `COMPLETE` for another
  run) a part-way load of another run may have rewritten or re-stamped the entry's items without
  changing its `CURRENT`, so the entry is not skipped:
  - DynamoDB and S3 Vectors run the compare and re-stamp passes, which write only the items or
    vectors whose content or run stamp differs. An entry whose items all carry this run writes
    nothing and keeps its `CURRENT`.
  - Neptune cannot compare elements, so it reloads every entry, which re-stamps every element.
- A loader writes `LOADING` for its run immediately before its first write to the store. A load
  that writes nothing never writes `LOADING`. If it is not clean (rejects, or a read that failed
  before any write), it leaves the state unchanged. If it is clean, it writes the end state below:
  against a state already `COMPLETE` for this run (every entry skipped) that is a replay and writes
  nothing (work order 34); against any other state it records `COMPLETE` or `INCOMPLETE` from the
  comparison, which proved every stamp.
- At the end it writes `COMPLETE` only when every entry is loaded or skipped and the loaded count
  (registry `CURRENT` items written plus unchanged for the run) equals the manifest's expected count
  for the store (`expectedCounts.neptune`, `.dynamoDb`, `.s3Vectors`; for one vector index, the
  entry's `rowCount`). Otherwise it writes `INCOMPLETE`. Because of the skip rule, a store becomes
  `COMPLETE` only after every item carries this run's stamp.
- **What the Neptune loaded count is (B35b-3).** The bulk-loader port reports a job's end state,
  not row totals, so a completed graph entry is recorded with `itemsWritten =` its manifest
  `rowCount`. The Neptune loaded count is therefore the sum of the manifest `rowCount`s of the
  entries whose jobs reported `LOAD_COMPLETED`; it is not an independent count of elements in
  Neptune. It stands for the rows loaded only when the requests carry `failOnError`
  (`NeptuneSettings.failOnError`, from configuration), so that any failed row fails the job. The DynamoDB and vector
  counts are the loaders' own counts of items written plus unchanged.
- Every write is a compare-and-set on `revision` (`attribute_not_exists(artifactId)` for the
  first). A replay that would write the same state writes nothing. Compare-and-set prevents lost
  updates (a write based on a replaced revision fails and overwrites nothing); it does not
  serialize loaders, because `begin` is allowed from any state, so a later loader can take a
  target over (B35b-4). The control is operational: one loader at a time per target.

### Pointers and reads

- A pointer (`active-run/<target>`, `ACTIVE`) moves (`advance`, `rollback`) only to a run whose load
  state is `COMPLETE` for that run.
- `ActiveRunPointers.served(target)` (and so `scope`) serves the pointer's run only while the
  store's load state is `COMPLETE` for it. Otherwise it fails closed:

| Typed error | `failClosedCode` | Meaning |
|---|---|---|
| `StorageError.NoActiveRun` | `NO_ACTIVE_RUN` | no pointer (or no vector manifest state) |
| `StorageError.RunNotComplete` | `RUN_NOT_COMPLETE` | a load of another run is in flight or failed part-way, or the state is missing |
| `StorageError.RunMismatch` | `RUN_MISMATCH` | stores serve different runs, or a pointer or state moved during a composed read |

  The services map every error with a `failClosedCode` to HTTP 503 with that code. No read returns
  partial, short, or empty data in these cases.
- Single-store reads (`AnalyticsReader.get`, `query`, `queryIndex`; every `GraphReader` template;
  `VectorSearch.search` and `searchInRun`) resolve the served run before the read and again after
  it, and fail closed unless both show the same run at the same pointer and load-state revisions
  (`ActiveRunPointers.readServed`, work order 36, B35b-2). A load that begins between the check
  and the read therefore yields `RunNotComplete` (or `RunMismatch` if it already ended), never a
  short or empty result. This rests on the loaders writing `LOADING` before their first write and
  on one loader at a time per target.
- `CollaborationReads.withAgreedRun` pins every read of a composed call (graph plus DynamoDB) to the
  one run both stores serve, and re-checks after the reads that both still serve it at the same
  revisions. `VectorSearch.searchInRun` searches only when the index serves the given run.
- Readiness (work order 27): `ActiveRunPointers.activeRunIds(vectorIndexes)` returns each store's
  served run or its typed error; `ActiveRunIds.agreed` and `ActiveRunPointers.agreedRun` return the
  one run that the graph, DynamoDB, the vector manifest, and the named indexes all serve, or the
  typed error.

Cost: each served-run check is two strongly consistent `GetItem`s of small items (1 RCU each). A
single-store read checks twice (four `GetItem`s). A composed read resolves the runs twice (before
and after), not once per point read; its pinned readers do not check again.

## 2. Staging cleanup (B03-12)

The Neptune loader stages CSV copies under `<graph prefix>neptune-staging/...`. When the graph's load
state is `COMPLETE`, `NeptuneLoadResult.stagedForCleanup` lists the `s3://` URIs of the copies this
load submitted. The loader never deletes them: they are write-once objects, and deleting S3 data is
human-gated. The list feeds the cleanup inventory of `scripts/cleanup.sh` (`infra-engineer`). Export
files and other write-once outputs are never listed.

## 3. Request-state tables (ruling 5, B03-4)

These tables are specified now so that Phase 12 Terraform can create them. Their adapters are
deferred to Phase 14 (owner `storage-engineer`; service wiring `service-engineer`). Until then the
services use in-memory stores, which are single-instance and non-durable: separate ECS services
cannot share them, and a restart loses jobs, replay protection, and query records.

Common to all three tables:

- Billing on demand; server-side encryption with the DynamoDB default AWS-owned key (no
  customer-managed key, Phase 12 ruling P12-R4a; see section 5); no local secondary index.
- TTL attribute `expiresAt`: a Number, epoch **seconds** (DynamoDB TTL requires epoch seconds).
  DynamoDB deletes expired items in the background, at a time it does not guarantee. So every read
  and every condition treats `expiresAt <= now` as absent. Correctness never depends on the
  deletion.
- Every write is conditional. No write overwrites an item it did not read, and no item is evicted
  for capacity. The in-memory capacity bound (`services.query.max-records`) does not apply to the
  tables.
- `revision` (N) starts at 1 and increases by 1 on every update. Every update is conditioned on the
  revision it read.
- Item size stays under the 400 KB item limit (D1). A response, answer, or explain document that
  would push an item over `dynamodb.max-item-bytes` is stored as a write-once object in the reports
  area, and the item holds its `s3://` URI and SHA-256.

### 3.1 `service-jobs`

| Element | Value |
|---|---|
| Partition key | `jobId` (S) |
| Sort key | none |
| TTL attribute | `expiresAt` (N, epoch seconds), written only when the job reaches a terminal state |
| Secondary index | none (jobs are read by `jobId` only) |
| Attributes | `queryId`, `sessionId`, `mode` (S); `state` (S: `QUEUED`, `RUNNING`, `SUCCEEDED`, `FAILED`); `stage` (S); `createdAt`, `startedAt`, `finishedAt` (S, ISO-8601 UTC); `errorCode`, `errorMessage` (S, optional); `retryAfterSeconds` (N, optional); `revision` (N); `itemFormat` (S) |

Conditional-write rules:

1. **Create:** `PutItem` with `attribute_not_exists(jobId)`. If the condition fails, read the item
   with a consistent read. When `queryId`, `sessionId`, `mode`, and `createdAt` are equal, this is a
   replay and returns the stored job. Otherwise it is a conflict and nothing is overwritten.
2. **Transition:** `PutItem` (or `UpdateItem`) with `revision = :read AND #state = :expected`.
   Allowed moves are `QUEUED -> RUNNING`, `QUEUED -> FAILED`, `RUNNING -> SUCCEEDED`, and
   `RUNNING -> FAILED`. `SUCCEEDED` and `FAILED` are terminal, and nothing leaves them. A lost race
   that finds the requested state already reached is a replay. Any other lost race is a conflict.
3. **No eviction of in-progress jobs:** `QUEUED` and `RUNNING` items carry no `expiresAt`, so TTL
   can never remove them. The terminal transition writes `expiresAt = finishedAt +` the job TTL. A
   job left `QUEUED` or `RUNNING` longer than the workflow bound
   (`operations.synchronous-deadline-ms x (max-workflow-retries + 1)`) is moved to `FAILED` by the
   next transition attempt of its owner (Phase 14). It is never deleted.

### 3.2 `idempotency-keys`

| Element | Value |
|---|---|
| Partition key | `idempotencyKey` (S): `sha256:<64 hex>` of the route and the client's `Idempotency-Key` header, computed by services (the raw client key is never stored) |
| Sort key | none |
| TTL attribute | `expiresAt` (N, epoch seconds) |
| Secondary index | none |
| Attributes | `bodyHash` (S, `sha256:` of the canonical request body); `status` (S: `IN_PROGRESS`, `COMPLETED`, `RELEASED`); `responseStatus` (N), `responseBody` (S), `responseHeadersJson` (S), only when `COMPLETED`; `reservedAt`, `completedAt` (S); `revision` (N); `itemFormat` (S) |

Conditional-write rules:

1. **Reserve (put-if-absent):** `PutItem` of `status = IN_PROGRESS`, `expiresAt = now +` the
   idempotency TTL, with condition
   `attribute_not_exists(idempotencyKey) OR expiresAt <= :nowSeconds OR #status = :released`.
   When the condition fails, read the item with a consistent read:
   - a different `bodyHash` is `Conflict`;
   - the same `bodyHash` and `COMPLETED` is `Replay` (return the stored response);
   - the same `bodyHash` and `IN_PROGRESS` is `InProgress`.
2. **Complete:** `PutItem` of `status = COMPLETED` with the response and a fresh `expiresAt`, with
   condition `#status = :inProgress AND bodyHash = :h AND revision = :read`. Only the reserving
   request can complete a key.
3. **Release:** `PutItem` of `status = RELEASED`, with the same condition as Complete. No
   `DeleteItem` is needed, so the runtime role gets no delete permission. A released key is free
   for the next reservation (rule 1).
4. **No eviction of in-progress entries:** there is no capacity eviction. Configuration must keep
   the idempotency TTL at least the workflow bound, so an `IN_PROGRESS` reservation cannot expire
   while its request may still run. The services check this at startup (Phase 14). A `COMPLETED`
   record is replaced only after it expires.

### 3.3 `query-records`

| Element | Value |
|---|---|
| Partition key | `jobId` (S): one record per finished job; a later job with the same `queryId` never replaces it |
| Sort key | none |
| TTL attribute | `expiresAt` (N, epoch seconds) = `finishedAt +` the query-record TTL |
| Global secondary index | `by-query`: partition key `queryId` (S), sort key `finishedAt` (S, ISO-8601 UTC), projection `ALL`. The explain route reads the latest record with `Query` `ScanIndexForward = false`, `Limit = 1`. This read is eventually consistent, like every GSI read |
| Attributes | `queryId`, `sessionId` (S); `answerJson`, `resultJson`, `explainJson` (S, or `...Uri` and `...Sha256` when stored in S3, see above); `evidenceIds` (L of S); `finishedAt` (S); `recordHash` (S, `sha256:` of the canonical record); `itemFormat` (S) |

Conditional-write rules:

1. **Put once:** `PutItem` with `attribute_not_exists(jobId)`. If the condition fails, read the item
   with a consistent read. The same `recordHash` is a replay (`Unchanged`). Anything else is a
   conflict, and the stored record is kept. Records are never updated or overwritten.
2. **No in-progress state:** a record is written only after its job finished, so TTL never removes
   unfinished work. The job's own item (3.1) carries the in-progress state.
3. **Evidence by ID:** the evidence route reads `evidenceId -> queryId` through the existing
   `evidence-bundle` table (key `queryId`, `bundleId`) after resolving the query. A direct
   `evidenceId` lookup needs one more GSI or a table. That design is open for Phase 14 and is not
   part of this contract.

### 3.4 Request records of finished queries in `query-records` (Phase 15)

`RequestRecordStore` adds two item kinds to the table of 3.3, without a table or index change:

- Keys: `jobId = evidence/<evidenceId>` and `jobId = explain/<queryId>` (the latest explain record).
- Attributes: `recordJson`, `recordHash` (SHA-256), `schemaVersion` (S), `finishedAtMillis` (N),
  `expiresAt` (N, epoch seconds), `itemFormat`. No `queryId` and no `finishedAt` attribute, so the
  items are not in `by-query`.
- Write: `attribute_not_exists(jobId) OR expiresAt <= now OR finishedAtMillis < :new`. These two kinds
  are last-writer-wins by finish time, unlike the put-once records of 3.3.
- Reads are strongly consistent; a passed TTL reads as absent; a hash or schema mismatch is an
  error; items above 350 KB are refused (`ItemTooLarge`).

## 4. Existing tables (unchanged)

`run-ledger`, `entity-link-cache` (GSI `entity-link-by-target`, the logical name
`EntityLinkCache.ByTargetIndex`; physical name `dynamodb.index-prefix` + that name),
`query-session`, `evidence-bundle`, and `artifact-registry` keep the key schemas in
`RuntimeTableSpecs`
([`RuntimeTables.scala`](../src/main/scala/scholarchain/storage/RuntimeTables.scala)). The load
states (section 1) and active-run pointers live in `artifact-registry` and need no new table.

## 5. Encryption at rest (Phase 12 ruling P12-R4a)

No store uses a customer-managed KMS key. Each store uses the AWS-managed or AWS-owned encryption
below, as set in the Terraform modules (`infra-engineer`):

| Store | Encryption at rest | Terraform source |
|---|---|---|
| S3 (data-lake buckets: raw, curated, graph, rag, artifacts, reports, logs) | SSE-S3 (`sse_algorithm = "AES256"`) | `infra/terraform/modules/data-lake/main.tf` (`aws_s3_bucket_server_side_encryption_configuration`) |
| DynamoDB (every table of sections 3 and 4 and the analytics tables) | DynamoDB default encryption with an AWS-owned key (no `server_side_encryption` block is set) | `infra/terraform/modules/dynamodb/main.tf` (`aws_dynamodb_table`) |
| S3 Vectors (vector bucket and every index) | SSE-S3 (`sse_type = "AES256"`) | `infra/terraform/modules/s3-vectors/main.tf` (`aws_s3vectors_vector_bucket`, `aws_s3vectors_index`) |
| Neptune | `storage_encrypted = true` with no `kms_key_arn`, so the AWS-managed key | `infra/terraform/modules/neptune/main.tf` (`aws_neptune_cluster`) |
| Secrets Manager (secret containers read by the services) | AWS-managed key `aws/secretsmanager` (no `kms_key_id` is set) | `infra/terraform/modules/identity/main.tf` (`aws_secretsmanager_secret`) |
