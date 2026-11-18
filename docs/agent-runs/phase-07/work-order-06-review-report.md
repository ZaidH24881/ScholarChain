# Phase 7, work order 06 review report (code-reviewer), condensed by the orchestrator

VERDICT: **REQUEST_CHANGES**. 2 majors (storage-engineer), 10 minors.

## Majors

**M1. Accepted rejects make a partial load permanent.**
- Where: `modules/storage/src/main/scala/scholarchain/storage/DynamoDbLoader.scala:155-161` (row-count and logical-hash check only `if rejects.isEmpty`), `:119-120` (skip), `:194-206` (CURRENT recorded after a load with rejects); the same pattern in `VectorLoader.scala:317-323, :207-209, :422-433`.
- Failure: an entry with 10,000 rows whose part file is missing or truncated, plus one malformed line within `max-rejects`. The checks are skipped and the table is `Loaded`. CURRENT records the manifest's logical hash, unverified, and every later load is `Skipped` by `sameLogicalContent`, so the missing rows stay missing and can never be resumed.
- Tests that codify it: `DynamoDbLoaderSuite.scala:61-97`; `S3VectorsSuite.scala:304-316` (a vector that hit a ValidationException is never retried on reload).
- Suggested fix: always check `linesRead == rowCount`; never let a load with rejects make later loads skip (refuse CURRENT when `rejectCount > 0`, or require `rejectCount == 0` for the skip); update the tests.

**M2. `updateSingleCardinalityProperties` depends on registry state.**
- Where: `NeptuneLoad.scala:874`. The flag is TRUE only when the registry already has CURRENT (see also `:931-932` and `:936-955`).
- Failure: a job that outlives `maxStatusPolls`, or a registry write that fails after completion, leaves data in Neptune with no CURRENT. The next manifest is then sent with FALSE, so changed property values are silently not applied (N2), yet CURRENT records the new hash. Neptune serves stale deterministic graph facts.
- Suggested fix: always send TRUE; update `loader-request-coauthored-with.json` and the NeptuneSuite expectations.

## Minors (carry-overs, rulings to follow)

| # | Item | Owner |
|---|---|---|
| 3 | Stale Neptune edges and nodes from earlier runs cannot be told apart by window filters; the scaladoc claim at `NeptuneLoad.scala:752-754` is false; vanished vector keys remain | storage-engineer; spark-engineer for a run property |
| 4 | AwsLive "1 failed, 1 ignored, 0 total" is JUnit's empty-after-filter suite result. It cannot hide a failure in a suite with tests. Residual: an all-AwsLive suite whose constructor throws would look the same; noise under `storageAwsLive`; `storageAwsLive` passes vacuously when the profile is unset (`assume`), so `guard()` should fail instead; suite discovery under `AwsLiveTests` is unproven; cleanup results are ignored; the vector test writes into the production-named `researcher-profile-v1` index | storage-engineer; build-engineer (discovery evidence in Phase 14) |
| 5 | No cross-module test runs real Spark JSONL and CSV through the storage validators; the "a test keeps the three in step" claim is false; risk of Spark CSV whitespace trimming against the hash | test-engineer; storage-engineer (doc) |
| 6 | The PutVectors request-size estimate counts 4 bytes per float, but the wire is JSON | storage-engineer |
| 7 | `isTimeout` retries every IOException, including the N4 mid-stream failure documented as final | storage-engineer |
| 8 | `EntityLinkCache.lookup` applies `limit` before filtering expired and other-policy items | storage-engineer |
| 9 | Registry CURRENT is put before the `LOAD#` history item; a failure in between loses the audit item | storage-engineer |
| 10 | 41 missing core configuration keys; the interim is acceptable until the services phase | domain-engineer |
| 11 | Fakes are in main scope, on the services classpath | storage-engineer, later service-engineer |
| 12 | Rejects are not written to the logs area | storage-engineer |

Security note: the loader may need `kms:GenerateDataKey` for writes under SSE-KMS (infra-engineer to confirm).

## Checked and found correct (reviewer)
- m4 resolved: no struct key or metadata field reaches a store; every loader decides "changed" by `sameLogicalContent`; `fileContentHash` appears only in storage test fixtures.
- S3 write-once and 412 handling; DynamoDB conditions are placeholder-rendered; RunLedger, registry, and cache conditions behave as stated; BatchWriteItem idempotency rests on the record hash; TTL is used only on the two disposable tables.
- S3 Vectors: duplicate keys, text-drift handling, read-back, metadata bounds, ValidationException isolation, the filter constraint count.
- Neptune: edge validation; parameterized templates with a validated depth; no write clauses; a separate loader port; golden headers match Spark.
- Spark JSONL: options and strict decode; reuse of the logical hash holds by construction.
- Security: default credential chain only; no secrets; no logging of untrusted text; the IAM split.
- Ownership and module graph: every file is in its owner's territory; the module graph is unchanged and acyclic.

## Commands run
56 read-only tool calls (Read, Grep, Glob), listed in the agent's report.
