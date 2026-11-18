# Phase 7, work order 04 report (storage-engineer), condensed by the orchestrator

STATUS: BLOCKED-ON (orchestrator: full sbt check pending)

## Files (all new, under `modules/storage/src`)
- main `scholarchain/storage/`: `StorageError.scala`, `Retry.scala`, `Items.scala`, `Ports.scala`, `StorageSettings.scala`, `S3Objects.scala`, `AnalyticsItems.scala`, `ExportFiles.scala`, `RuntimeTables.scala`, `DynamoDbLoader.scala`, `fake/InMemoryStores.scala`, `aws/AwsAdapters.scala`.
- test: `Fixtures`, `RetrySuite`, `S3ObjectsSuite`, `ItemsSuite`, `RuntimeTablesSuite`, `DynamoDbLoaderSuite`, `SettingsAndFilesSuite`, `AwsLiveSuite` (`.scala`), and `test/resources/export/load/dynamodb/components/windowName=2015-2026/part-00000-c000.json` (2 lines).
- `sbt fmt` reformatted all 19 Scala files (not recorded by the stop hook).

## Tests (agent-observed)
- `sbt -batch scalafmtCheckAll storage/test`: Passed 60, Failed 0, total 7 s including compilation; suites under 1 s. Unforked; no network, Docker, or AWS.

## Schemas and keys
- Physical table name = `dynamodb.table-prefix` + logical name. No GSIs or LSIs: DynamoDB serves key lookups and Neptune serves traversals.
- Eight Spark tables, one physical table each: coauthor-edges (`edgeId`), researcher-metrics, components, communities, community-membership, researcher-bridges (`<id>` + `windowKey` S), path-results (`pathResultId`), path-hops (`pathResultId` + `hopIndex` N). Items carry the loadable attributes (absent optionals omitted), the derived window attributes, `recordJson` (compact core JSON), `recordHash`, `recordRunId`, `loadManifestId`, and `itemFormat = dynamodb-item-v1`.
- No separate ResearcherMetricCache: `researcher-metrics` is that lookup.
- Runtime tables:
  - `run-ledger`: PK `runId`; status STARTED, RUNNING, SUCCEEDED, FAILED; `revision`; no TTL.
  - `entity-link-cache`: PK `lookupKey` (namespaced identifier or name key), SK `<policyVersion>#<targetId>`; TTL `expiresAt`; `resolve()` returns the canonical researcher IDs of live ACCEPTED links (rulings-01 item 2).
  - `query-session`: PK `sessionId`, SK `queryId`; TTL `expiresAt`.
  - `evidence-bundle`: PK `queryId`, SK `bundleId`; no TTL.
  - `artifact-registry`: PK `artifactId` = `dynamodb-table/<logicalTable>`, SK `CURRENT` or `LOAD#<loadManifestId>`; no TTL.
- `RuntimeTableSpecs` exports the key schemas for infra-engineer.
- S3:
  - Areas: raw, curated, graph, semantic-context, reports, logs.
  - Key grammar: `<areaPrefix><product>/snapshot=<snapshot>/run_id=<runId>/<fileName>`.
  - Run manifests: `<area>run-manifests/snapshot=<s>/run_id=<runId>/run-manifest.json`; the body hash equals `RunManifestHash`.
  - Hash and source reference as object metadata (`object-metadata-v1`, `sc-*` keys), written in the same conditional PutObject; reads verify the body hash.

## Idempotency and retry
- Retry: one `Retrier` (maxAttempts at most 20, exponential backoff with full jitter, max delay, total deadline). SDK retries are off (`AwsRetryStrategy.doNotRetry()`). Errors are classified per `service-limits.md`.
- S3 write-once: `If-None-Match: *`. A 412 with the same body and source is Unchanged; anything else is a Conflict and the object is never overwritten. This resolves carry-over r2 for writers that use this class.
- RunLedger: put-if-absent start; transitions are compare-and-set on status and revision; forward only; terminal states stay terminal.
- ArtifactRegistry: CURRENT compare-and-set on revision; the history item is put once.
- EntityLinkCache: condition `attribute_not_exists OR expired`. QuerySession and EvidenceBundle: put once.
- Loader:
  - skip by `sameLogicalContent` (never the file hash);
  - pass 1 decodes and validates strictly, collects rejects, and checks line count and LogicalTableHash;
  - pass 2 uses BatchGetItem (`recordHash` projection) and writes only new or changed items with BatchWriteItem;
  - CURRENT is recorded only after full success, so a failed table resumes.
- Batch sizes: configured, at most 25 per write and 100 per get (D1).

## Missing core configuration keys (for domain-engineer)
- `storage.semantic-context-prefix`, `storage.reports-bucket`, `storage.reports-prefix`, `storage.logs-bucket`, `storage.logs-prefix`
- `storage.s3.max-metadata-bytes`, `storage.s3.list-page-size`
- `storage.aws.endpoint-override` (optional), `storage.aws.api-call-timeout-ms`, `storage.aws.api-call-attempt-timeout-ms`, `storage.aws.connection-timeout-ms`, `storage.aws.socket-timeout-ms`
- `storage.retry.max-attempts`, `storage.retry.base-delay-ms`, `storage.retry.max-delay-ms`, `storage.retry.total-deadline-ms`
- `dynamodb.batch-write-size`, `dynamodb.batch-get-size`, `dynamodb.max-item-bytes`, `dynamodb.max-rejects-per-table`, `dynamodb.query-session-ttl-seconds`, `dynamodb.entity-link-cache-ttl-seconds`

Until core has them, they are passed in `StorageExtraKeys`; `StorageSettings.MissingCoreKeys` lists them.

## AwsLive tests (written, not run)
- `AwsLiveSuite` contains three tests:
  - S3 write-once;
  - RunLedger start and transition;
  - a 3-item `components` load followed by a skipped reload.
- Tagging and guard: each test is tagged `AwsLive` and guarded by `assume` on `SCHOLARCHAIN_AWS_LIVE_PROFILE` and `SCHOLARCHAIN_AWS_LIVE_ENV=dev`.
- Resources come from `SCHOLARCHAIN_AWS_REGION`, `SCHOLARCHAIN_REPORTS_BUCKET` and `SCHOLARCHAIN_DYNAMODB_TABLE_PREFIX`.
- Cleanup: each test deletes only the items and objects it wrote, through `ObjectCleanup` and `ItemCleanup`.

## Assumptions and risks
1. Fakes are in main scope (`scholarchain.storage.fake`), so rag, services, and the cross-module tests can share them.
2. Reject records are returned and counted, but not yet written to the S3 logs area.
3. **Refusal (not retried):** `sbt -batch "storage/testOnly scholarchain.storage.AwsLiveSuite -- -v"` was refused with "Permission for this action was denied by the Claude Code auto mode classifier. Reason: [Unauthorized Access]." Policy owners: factory-engineer and the human. The agent had run it to explain a line in `storage/test`: "Test run scholarchain.storage.AwsLiveSuite finished: 1 failed, 1 ignored, 0 total". The sbt summary still says Failed 0 and [success].
4. Each record carries its producing run ID, so a new Spark run rewrites the whole table; per-item skipping helps only on resume and on re-export of the same run.
5. Stale items are never deleted (deletion is human-gated); readers can filter `recordRunId` against CURRENT.
6. Loads of one table must run one at a time; concurrent loads are detected afterwards, not prevented.
7. The S3 user-metadata size limit and the S3 key length limit are not in `service-limits.md`; they are configured.
8. Evidence bundles over the item bound are refused, not moved to S3 (follow-up).

## Commands run
74 tool calls, listed in the agent's report. One was the agent's own compile error (`/*` in a scaladoc), fixed; command 70 was the refusal above.
