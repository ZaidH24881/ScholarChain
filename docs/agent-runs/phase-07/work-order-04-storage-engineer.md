# Phase 7, work order 04: storage foundation, ordinary S3, and DynamoDB

Owner: `storage-engineer`
Issued by: orchestrator, 2026-11-17
Territory: `modules/storage/**` only.

The phase prompt is `docs/agent-runs/phase-07/prompt.md`. This order covers the shared foundation, ordinary S3 (prompt item 1), and DynamoDB (item 3). Work order 05 will cover Neptune (item 2), S3 Vectors (item 4), the OpenSearch note (item 5), and the IAM action list; design the foundation so that order can reuse it.

## Standing instructions (Phase 7)

Read `docs/agent-runs/phase-07/standing-instructions.md` first. In short:
- Reading: Read, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple literal patterns: no backslashes, parentheses, `$`, `>`). No pipes, no redirects. `mcp__aws-docs` is unavailable this session; design against `docs/agent-runs/phase-07/service-limits.md` and cite its rows.
- Bash: only narrow sbt tasks, run bare in the foreground with timeout 600000, for example `sbt -batch storage/test`, `sbt -batch "storage/testOnly scholarchain.storage.SomeSuite"`, `sbt -batch fmt`, `sbt -batch scalafmtCheckAll`. **Never the full `sbt check`.** One sbt at a time. No process tools.
- Edits: Write or Edit only.
- **No AWS account exists.** Never call AWS. Every test that `sbt check` runs uses in-memory fakes or golden files; no Docker, no test containers, no network.
- The Mac has 8 GB of RAM: storage tests stay unforked and small. Budget: `storage/test` well under 30 s.
- A refusal ends that line of work; report it verbatim and do not retry it in another form.
- Do not commit.

## Inputs

- `docs/agent-runs/phase-07/service-limits.md`: limits with sources (DynamoDB D1/D2, S3 conditional writes G1, S3 Vectors, Neptune).
- `docs/agent-runs/phase-07/work-order-01-report.md`: AWS SDK 2.57.8 (`s3`, `dynamodb`, `s3vectors`, `neptunedata`) with **only** `url-connection-client`. Build every client with `UrlConnectionHttpClient`; no async clients. AwsLive tests run only through `sbt storageAwsLive` (configuration `AwsLiveTests`).
- `docs/agent-runs/phase-07/work-order-02-report.md` and `modules/core/src/main/scala/scholarchain/core/LoadableAttributes.scala`, `LoadManifest.scala`: `load-manifest-v3`, `WindowKey`, `LoadableAttributes`, `LoadableType` (Text→S, Integer/Decimal→N, Flag→BOOL), `LoadableAttributes.derivedValues`, `LoadManifestEntry.sameLogicalContent`.
- `docs/agent-runs/phase-07/work-order-03-report.md`: the JSONL layout. Paths under `<runRoot>/export/`: `load/dynamodb/<logicalTable>/` with `windowName=<name>/` partition directories for windowed tables; read only `part-*.json`; one strict core record per line; `None` as explicit `null`; `windowKey`, `windowStartYear`, `windowEndYear` are derived by the loader, never in the line. DynamoDB keys per logical table are listed there. `nodes/researchers` and `nodes/works` are not in the DynamoDB manifest (researcher names stay in Neptune and S3).
- Core records the runtime tables build on: `RunManifest`, `RunId`, `MatchDecision`, `EvidenceBundle`, `EvidenceItem`, `QueryPlan`, `AnswerResponse`, `Provenance`, `StableHash`, and `config/ScholarChainConfig.scala` (`StorageConfig`, `DynamoDbConfig.tablePrefix`).

## Required design and implementation

1. **Ports and configuration.**
   - Ports (traits) for an object store, a key-value table store, and the loaders, so `rag` and `services` depend on ports, never on SDK types (`CLAUDE.md`: rag uses storage only through port interfaces).
   - In-memory fakes of each port, in main or test scope (your choice; say which and why). They honor the real semantics the loaders depend on: S3 put-if-absent (412 on an existing key), DynamoDB condition expressions and their failure, 25-item and 16 MB batch limits with `UnprocessedItems`, 1 MB query pages with `LastEvaluatedKey`, the 400 KB item size limit, injected throttling and transient faults.
   - Real adapters over the SDK v2 sync clients, with no AWS calls in any test that `sbt check` runs.
   - Every bucket, prefix, table name, endpoint, Region, batch size, retry bound, timeout, and TTL duration comes from configuration. The core `StorageConfig` has raw, curated, graph, and rag buckets and prefixes, and `DynamoDbConfig.tablePrefix`, but no semantic-context, reports, or logs prefixes and no retry or batch settings. Define a storage-local settings record that receives these values (no literal defaults in main code), and **list every key the core configuration contract is missing**, so the orchestrator can route a core change to domain-engineer. Do not edit `modules/core`.
2. **Retry policy.** One bounded policy for all adapters: maximum attempts, exponential backoff with full jitter, a maximum delay and a total deadline, all from configuration. Classify errors per service from `service-limits.md` (throttling, 5xx, timeouts, S3 409 on PutObject, and DynamoDB `ProvisionedThroughputExceeded`, `ThrottlingException`, `RequestLimitExceeded`, `InternalServerError` are retryable; validation, access, not-found, and condition failures are not). Tests use an injected clock or sleeper and a seeded random source, so they are deterministic and take no wall-clock time.
3. **Ordinary S3 (prompt item 1).**
   - Prefixes: raw, curated, graph, semantic-context, reports, and logs.
   - Versioned object keys: dataset or product, snapshot, run ID, and a content-derived or run-derived file name. Document the key grammar.
   - Run manifests stored as objects.
   - SHA-256 content hash and source reference (source dataset, snapshot, source record ID, run ID) carried as object metadata or a sidecar; choose one and justify.
   - Write-once objects with `If-None-Match: *` (G1). A 412 on identical content is idempotent success. A 412 on different content is a conflict that is reported and never overwritten. This resolves the Phase 6 carry-over r2 (concurrent attempts on the same key). State the limit you can and cannot guarantee.
4. **DynamoDB (prompt item 3).**
   - Tables: `RunLedger`, `EntityLinkCache`, `QuerySession`, `EvidenceBundle`, `ArtifactRegistry`, plus the physical tables for the 8 Spark logical tables in the `DYNAMODB` manifest. Decide, from the runtime access patterns, whether the Spark logical tables map to one physical table each (through `tablePrefix`) or share fewer physical tables, and whether a `ResearcherMetricCache` is justified (the `researcher-metrics` logical table may already be it). Justify the choice and state each access pattern.
   - For every table: exact partition and sort keys with attribute names and types, item schema, any GSI (justify it, or say none), and which attributes come from which core record.
   - Conditional writes for idempotency: run start is put-if-absent; run status changes are conditioned on the expected prior state (no regression from a terminal state); registry and cache writes are conditioned so that a replay is a no-op and a conflicting value is reported, never silently overwritten.
   - TTL only where the data is genuinely disposable (for example `QuerySession`, perhaps `EntityLinkCache`); never on `RunLedger`, `EvidenceBundle`, or `ArtifactRegistry` (audit evidence). Justify each choice.
   - Items are encoded from core records: loadable attributes and derived attributes (`windowKey` and so on) become top-level DynamoDB attributes with the right types; the full record is kept as well (as a JSON string or map; choose and justify against the 400 KB item limit), so a read returns the exact core record.
5. **Manifest-driven DynamoDB loader.**
   - Input: a `LoadManifest` (`target = DYNAMODB`) plus the export root. Validate the manifest with core before loading.
   - For each entry: read the JSONL lines, decode them strictly with the core `ReadWriter`, validate each record, compute the keys from the entry's `partitionKey` and `sortKey` (own or derived attributes), and write in batches of at most 25, retrying `UnprocessedItems` under the retry policy.
   - **Idempotency:** a table is skipped when `ArtifactRegistry` already records the same logical table with `sameLogicalContent` (logical hash and version), **never** the file hash. Each item carries its record's content hash, so a reload rewrites only changed items, and a partially failed load can resume. Explain how this fits BatchWriteItem having no condition expressions (D1), for example a conditional single-item path for changed items, or another scheme you can defend.
   - Rejects: malformed lines, records that fail validation, missing or blank key attributes, and items over the size limit are recorded as rejects with the reason and source line reference, and never written. Bound the reject count from configuration and fail the table when it is exceeded.
6. **AwsLive tests (written, not run).** Tag them `AwsLive` and make each one also refuse to run (MUnit `assume`) unless an explicit profile is set, for example an environment variable that names the AWS profile and an approved environment `dev`. They are bounded (a handful of items, one small table load), use only resources named by configuration (never create, delete, or resize tables or buckets; Terraform owns them), and clean up only the items they wrote. List them in the report.

## Required tests (small, fakes only)

- Serialization round trips of every DynamoDB item type and every S3 metadata or sidecar format.
- Idempotent reload: loading the same manifest twice writes nothing the second time (skipped by logical hash); a manifest with one changed table reloads only that table, and only its changed items.
- Missing and malformed records or metadata: a malformed JSONL line, an unknown key, a missing field, a blank key attribute, and an oversized item each become rejects, and the reject bound fails the table.
- DynamoDB conditional-write behavior: duplicate run start, illegal status regression, registry conflict, and cache replay.
- Batch behavior: 26 items give two batches; `UnprocessedItems` are retried until done or the bound is reached; throttling followed by success; a non-retryable error stops at once.
- S3 put-if-absent: identical replay succeeds; a different body under the same key is a conflict.
- The retry policy: attempt bound, delay bound, deadline, and classification.
- Use small hand-built fixtures (core records built in code, or a few hand-written JSONL lines under `modules/storage/src/test/resources`). Do not copy slice data from `target/`.

## Done criteria

- `sbt -batch storage/test` and `sbt -batch scalafmtCheckAll` pass after your last source change. Report the `storage/test` time.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- Report, per your role's contract: schemas, keys, and indexes; idempotency and retry policy; batch sizes; service limits with the `service-limits.md` row each design choice relies on; the missing core configuration keys; the AwsLive tests; the cleanup procedure for test items. `COMMANDS RUN` lists every tool call.
