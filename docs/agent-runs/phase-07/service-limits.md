# Phase 7 service limits (orchestrator, retrieved 2026-11-17 with WebFetch)

The `aws-docs` MCP server was unavailable this session (`uvx` not on PATH), so the orchestrator fetched the official pages directly, as the standing instructions require. storage-engineer designs against this file and cites it. Values are quoted from the pages on the retrieval date. Anything marked **unconfirmed** must be verified by an `AwsLive` test in Phase 14/15 before anyone relies on it.

## Amazon S3 Vectors

Sources:
- S1 https://docs.aws.amazon.com/AmazonS3/latest/userguide/s3-vectors-limitations.html
- S2 https://docs.aws.amazon.com/AmazonS3/latest/userguide/s3-vectors-metadata-filtering.html
- S3 https://docs.aws.amazon.com/AmazonS3/latest/API/API_S3VectorBuckets_PutVectors.html
- S4 https://docs.aws.amazon.com/AmazonS3/latest/API/API_S3VectorBuckets_PutInputVector.html
- S5 https://docs.aws.amazon.com/AmazonS3/latest/API/API_S3VectorBuckets_CreateIndex.html
- S6 https://docs.aws.amazon.com/AmazonS3/latest/userguide/s3-vectors-getting-started.html

| Limit | Value | Source |
|---|---|---|
| Vector buckets per Region per account | 10,000 | S1 |
| Vector indexes per vector bucket | 10,000 | S1 |
| Vectors per index | up to 2 billion | S1 |
| Dimension | 1 to 4,096; `dataType` only `float32` | S1, S5 |
| Distance metric | `euclidean` or `cosine`; for cosine, zero vectors are rejected; NaN and Infinity are rejected for both metrics | S5, S4 |
| Total metadata per vector | 100 KB on `ENHANCED` indexes, 40 KB on `CLASSIC` indexes | S1 |
| **Filterable metadata per vector** | **up to 2 KB** | S1 |
| Metadata keys per vector | up to 50 | S1 |
| Non-filterable metadata keys per index | up to 10; each key name 1 to 63 characters; set at index creation and **immutable** | S1, S2, S6 |
| Single non-filterable field | 100 KB `ENHANCED`, 40 KB `CLASSIC` | S1 |
| Metadata value types | string, number, boolean, list | S2 |
| Filter operators | `$eq` (also matches any element of a list value), `$ne`, `$gt`, `$gte`, `$lt`, `$lte` (numbers), `$startsWith` (ENHANCED only), `$in`, `$nin` (non-empty array of primitives), `$exists`, `$and`, `$or` | S2 |
| Filter constraints per query (`ENHANCED`) | up to 100; each evaluated value counts once (an `$in` of 3 values counts 3) | S1, S2 |
| Index mode | buckets created on or after 2026-09-30 create `ENHANCED` indexes (pre-filtering); `CLASSIC` indexes may return fewer than topK under a filter | S2 |
| **Vectors per PutVectors call** | **1 to 500** | S1, S3 |
| Vectors per DeleteVectors call | up to 500 | S1 |
| Vectors per GetVectors call | up to 100 | S1 |
| Request payload | up to 20 MiB | S1 |
| PutVectors + DeleteVectors requests per second per index | up to 1,000 | S1 |
| Vectors inserted + deleted per second per index | up to 2,500 | S1 |
| Write throughput | up to 140 MBps | S1 |
| QueryVectors topK | up to 10,000; results per page up to 100 | S1 |
| ListVectors page | up to 1,000; up to 16 parallel segments | S1 |
| Vector key | 1 to 1,024 characters; unique within an index | S4 |
| Index name | 3 to 63 characters; lower-case letters, digits, `-`, `.`; unique in its bucket; immutable | S5, S6 |
| Vector bucket name | 3 to 63 characters; lower-case letters, digits, `-`; unique per Region and account; immutable | S6 |
| Immutable after index creation | name, dimension, distance metric, non-filterable keys | S6 |
| PutVectors errors | retryable by the docs' wording: `ServiceUnavailableException` 503 ("wait briefly and retry"; also returned when a batch exceeds resource capacity), `TooManyRequestsException` 429, `RequestTimeoutException` 408 ("retry your request"), `InternalServerException` 500. Not retryable: `ValidationException` 400 (with `fieldList`), `AccessDeniedException` 403, `NotFoundException` 404, `ServiceQuotaExceededException` 402, the `Kms*` 400 errors | S3 |
| IAM actions | `s3vectors:PutVectors`, `s3vectors:CreateIndex` (+ `s3vectors:TagResource` to tag); query, get, list, and delete actions follow the same `s3vectors:<Operation>` naming | S3, S5 |
| **PutVectors on an existing key** | **unconfirmed**: none of the API pages states it. The IAM page describes `s3vectors:PutVectors` as "Grants permission to add or update vectors in an index" (S7), which suggests overwrite. Design so that both outcomes are safe (skip unchanged keys by content hash; never reuse a key for different text) and verify in `AwsLive` | S3, S4, S7 |
| IAM actions (full list) | account: `ListVectorBuckets`; bucket: `CreateVectorBucket`, `GetVectorBucket`, `PutVectorBucketDefaultIndexMode`, `DeleteVectorBucket`, `ListIndexes`, `Put/Get/DeleteVectorBucketPolicy`; index: `CreateIndex`, `GetIndex`, `UpdateIndexMode`, `DeleteIndex`, `QueryVectors`, `PutVectors`, `GetVectors`, `ListVectors`, `DeleteVectors` (all `s3vectors:`). **`QueryVectors` with a metadata filter or `returnMetadata=true` also needs `s3vectors:GetVectors`**; `ListVectors` with `returnData` or `returnMetadata` also needs `GetVectors`. ARNs: `arn:aws:s3vectors:<region>:<account>:bucket/<bucket>` and `.../bucket/<bucket>/index/<index>` | S7 |

S7 https://docs.aws.amazon.com/AmazonS3/latest/userguide/s3-vectors-access-management.html (retrieved 2026-11-17).

## Amazon DynamoDB

Sources:
- D1 https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/Constraints.html
- D2 https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/ServiceQuotas.html

| Limit | Value | Source |
|---|---|---|
| Item size | 400 KB, attribute names included (UTF-8 lengths) | D1 |
| Partition key value | 1 to 2,048 bytes | D1 |
| Sort key value | 1 to 1,024 bytes | D1 |
| Key attribute values | key attributes cannot be empty strings or empty binary | D1 |
| Table and index names | 3 to 255 characters: `A-Z a-z 0-9 _ - .` | D1 |
| Attribute names | 1 byte to 64 KB; secondary-index key names and LSI projected names at most 255 bytes UTF-8 | D1 |
| Number | up to 38 digits of precision | D1 |
| Empty sets | not allowed; empty lists and maps allowed | D1 |
| Nested depth | 32 levels | D1 |
| Expression string | 4 KB; each expression attribute name or value 255 bytes; all substitutions 2 MB; at most 300 operators; `IN` at most 100 operands | D1 |
| **BatchWriteItem** | **up to 25 put or delete requests, total 16 MB**. BatchWriteItem has no condition expressions, so conditional writes use PutItem/UpdateItem or transactions | D1 |
| BatchGetItem | up to 100 items, total 16 MB | D1 |
| Transactions | up to 100 unique items and 4 MB; no two actions on the same item; single account and Region | D1 |
| Query and Scan | 1 MB per call; continue with `LastEvaluatedKey` | D1 |
| Capacity units | 1 WCU = 1 write/s up to 1 KB; 1 RCU = 1 strong or 2 eventual reads/s up to 4 KB; transactional = 2 units | D1 |
| Throughput (default) | per table 40,000 read and 40,000 write units (on-demand and provisioned); per account 80,000 RCU and 80,000 WCU (provisioned only); adjustable | D2 |
| Tables per Region | 2,500 initial quota (increase up to 10,000) | D2 |
| Secondary indexes | 5 LSIs (not adjustable); 20 GSIs (adjustable); 100 projected attributes across all indexes; an item collection is limited to 10 GB when the table has an LSI | D1, D2 |
| TTL | `UpdateTableTimeToLive`: one enable or disable per table per hour; can take up to one hour to process | D1 |
| Import from S3 | up to 50 concurrent imports; 50,000 S3 objects per import job | D2 |

## Amazon Neptune (bulk load and openCypher)

Sources:
- N1 https://docs.aws.amazon.com/neptune/latest/userguide/bulk-load-tutorial-format-opencypher.html
- N2 https://docs.aws.amazon.com/neptune/latest/userguide/load-api-reference-load.html
- N3 https://docs.aws.amazon.com/neptune/latest/userguide/iam-dp-actions.html
- N4 https://docs.aws.amazon.com/neptune/latest/userguide/access-graph-opencypher-queries.html
- N5 https://docs.aws.amazon.com/neptune/latest/userguide/opencypher-parameterized-queries.html

| Item | Value | Source |
|---|---|---|
| File format | RFC 4180 CSV, UTF-8; node and relationship files are separate; every file of one load shares an S3 prefix (`source`) | N1 |
| Node system columns | `:ID` (required; optional `:ID(space)`), `:LABEL` (multiple labels separated by `;`) | N1 |
| Relationship system columns | `:ID` (required when `userProvidedEdgeIds` is true, the default and recommended), `:START_ID`, `:END_ID` (required), `:TYPE` (one type) | N1, N2 |
| Property headers | `name:Type`; types `Bool`/`Boolean`, `Byte`, `Short`, `Int`, `Long`, `Float`, `Double`, `String`, `DateTime`; no space, comma, CR, or LF in headers; an empty cell is no value | N1 |
| ID uniqueness | node and relationship IDs should be unique across all files of the current and previous loads | N1 |
| Duplicate IDs in one load | nodes: labels merged, one property value chosen **non-deterministically**; relationships: one row loaded, **non-deterministically** | N2 |
| Reload of an existing ID | by default property values of an existing node or relationship are **not updated**; missing labels and properties are added. `updateSingleCardinalityProperties: "TRUE"` replaces existing values | N2 |
| Loader request | `POST https://<endpoint>:<port>/loader`, `application/json`; `source`, `format: "opencypher"`, `iamRoleArn`, `region`, `mode` (`NEW`, `RESUME`, `AUTO`; default `AUTO`), `failOnError` (default `"TRUE"`), `parallelism` (`LOW`, `MEDIUM`, `HIGH` default, `OVERSUBSCRIBE`; openCypher can return `LOAD_DATA_DEADLOCK`, fixed by lowering it), `updateSingleCardinalityProperties`, `queueRequest`, `dependencies`, `userProvidedEdgeIds`, `edgeOnlyLoad` | N2 |
| Load queue | up to 64 queued jobs when `queueRequest` is `"TRUE"`; FIFO; `dependencies` fail with `LOAD_FAILED_BECAUSE_DEPENDENCY_NOT_SATISFIED` | N2 |
| Region | the S3 bucket must be in the cluster's Region; SSE-S3 and SSE-KMS (with KMS permissions) supported; SSE-C not supported | N2 |
| openCypher endpoint | `HTTPS <endpoint>:<port>/openCypher` (default port 8182), HTTP/1.1 only; with IAM database authentication every request is SigV4-signed (unsigned gets 403) | N4, N5 |
| Parameterized queries | supported: `query` plus a JSON `parameters` map (SDK `executeOpenCypherQuery` with `parameters`) | N5 |
| Errors after a 200 | a streamed response can fail mid-body (for example `TimeLimitExceededException`); `TE: trailers` adds `X-Neptune-Status` and `X-Neptune-Detail` trailers | N4 |
| IAM read-only data actions | `neptune-db:ReadDataViaQuery`, `neptune-db:GetQueryStatus`, `neptune-db:GetEngineStatus`, `neptune-db:GetStatisticsStatus`, `neptune-db:GetGraphSummary`, `neptune-db:GetLoaderJobStatus`, `neptune-db:ListLoaderJobs` (action group read-only); `neptune-db:QueryLanguage` condition key restricts by language | N3 |
| IAM write data actions (never for runtime roles) | `neptune-db:WriteDataViaQuery`, `DeleteDataViaQuery`, `CancelQuery`, `StartLoaderJob`, `CancelLoaderJob`, `ResetDatabase`, `ManageStatistics`, `DeleteStatistics` | N3 |
| IAM propagation | policy changes take up to 10 minutes; data-resource ARNs differ from the cluster ARN | N3 |

## AWS SDK for Java 2.x (dependency choice, for build-engineer)

- Source: https://repo1.maven.org/maven2/software/amazon/awssdk/bom/ (directory listing, retrieved 2026-11-17).
- Newest release: 2.59.3 (2026-11-17). Newest release at least two weeks old: **2.57.8 (2026-10-30 20:37)**.
- `s3vectors` 2.57.8 and `neptunedata` 2.57.8 exist: https://repo1.maven.org/maven2/software/amazon/awssdk/s3vectors/2.57.8/ and https://repo1.maven.org/maven2/software/amazon/awssdk/neptunedata/2.57.8/ (both dated 2026-10-30).

## Amazon S3 (general purpose buckets): conditional writes

Source: G1 https://docs.aws.amazon.com/AmazonS3/latest/userguide/conditional-writes.html (retrieved 2026-11-17).

| Item | Value | Source |
|---|---|---|
| Put-if-absent | `If-None-Match: *` on `PutObject`, `CompleteMultipartUpload`, `CopyObject`; requires SigV4 and `s3:PutObject` | G1 |
| Conflict | existing object (current version) gives `412 Precondition Failed`; of concurrent conditional writes, the first to finish succeeds and the rest get 412 | G1 |
| Concurrent delete | `409 Conflict`; a `PutObject` may be retried after 409; a multipart upload must be restarted | G1 |
| Compare-and-swap | `If-Match: <ETag>` needs `s3:PutObject` and `s3:GetObject`; mismatch gives 412; a concurrently deleted object gives 404 | G1 |
| Versioned buckets | `If-None-Match` checks only the current version; a delete marker counts as absent | G1 |

This is the mechanism for the Phase 6 carry-over r2 (concurrent attempts writing the same S3 key): a write-once object key with `If-None-Match: *`.

## Amazon OpenSearch

Not fetched: OpenSearch is not implemented in Phase 7 (standing instructions). No hybrid retrieval is planned.
