# Phase 7 status: storage ports, adapters, loaders (closing record, 2026-11-18)

## Gate state

| Gate | Result | Evidence |
|---|---|---|
| Definition of done | The orchestrator's `sbt -batch check`, run 2026-11-17 23:57:03 to 2026-11-18 00:01:19, passed: exit 0, **249 s**, **1,190 tests, 0 failed**. By project: core 562, entityResolution 301, storage 101, sparkAnalytics 57, hadoop 118, adversarial 47, contracts 4. No source or build file is newer than the marker (00:01). This is under the 480 s limit; Phase 6 took 398 s. | `check-02-evidence.txt` |
| Code review | WO 06 returned `REQUEST_CHANGES`, with majors M1 and M2 and 10 minors. Repair 01 fixed M1 and M2. The WO 07 re-review returned **`APPROVE`**, with 2 new minors. | `work-order-06-review-report.md`, `work-order-07-review-report.md` |
| Storage tests in `sbt check` | In-memory fakes and golden files only. No AWS, Docker, or network. 101 tests, about 1-2 s of suite time. | `repair-01-report.md` |
| Bounded AWS integration suite | **Written, not run.** No AWS account exists, so it is deferred to Phase 14/15 by the standing instructions. It consists of `AwsLiveSuite` (3 tests) and `GraphVectorAwsLiveSuite` (3 tests), tagged `AwsLive`, excluded from `check`, and run only through `sbt storageAwsLive` with `SCHOLARCHAIN_AWS_LIVE_PROFILE` and `SCHOLARCHAIN_AWS_LIVE_ENV=dev` set. | `work-order-04-report.md`, `work-order-05-report.md` |
| Service limits | Fetched by the orchestrator with WebFetch on 2026-11-17. The `aws-docs` MCP server was down because `uvx` is not on PATH. | `service-limits.md` |
| Commit | **Not committed** (human). | |

## Work orders, repairs, rulings

| ID | Owner | Subject | Outcome |
|---|---|---|---|
| WO 01 | build-engineer | AWS SDK 2.57.8 (s3, dynamodb, s3vectors, neptunedata, url-connection-client only); `AwsLiveTests` configuration and the `storageAwsLive` alias | Accepted (hook-run full check, 21:58) |
| WO 02 | domain-engineer | m4 contract half: `WindowKey`, `LoadableAttributes`, JSONL required for DYNAMODB and S3_VECTORS, `load-manifest-v3`, `sameLogicalContent` | Accepted (21:58) |
| WO 03 | spark-engineer | m4 Spark half: loader-ready JSONL, `windowKey` sort keys, scalar vector metadata, v3 manifests; slice rerun `target/spark-graph-p7a/` | Accepted (22:32) |
| WO 04 | storage-engineer | Foundation, S3, DynamoDB | Accepted (23:00) |
| WO 05 | storage-engineer | Neptune, S3 Vectors, IAM list, OpenSearch decision | Accepted (23:30; orchestrator check 23:35) |
| WO 06 | code-reviewer | Single review round | `REQUEST_CHANGES`: M1, M2, and 10 minors |
| Repair 01 | storage-engineer | M1 (`Partial` outcome; CURRENT never recorded with rejects; line count always checked) and M2 (`updateSingleCardinalityProperties` always TRUE) | Accepted (00:01) |
| WO 07 | code-reviewer | Re-review of M1 and M2 | `APPROVE` |
| Rulings 01 | human | Spark tests at 140 s accepted; Researcher and Work kept out of DynamoDB | |

## Phase prompt report items

Full detail is in `work-order-04-report.md`, `work-order-05-report.md`, and `repair-01-report.md`. Summary:

### Schemas and keys
- **DynamoDB:**
  - Physical name = `dynamodb.table-prefix` + logical name. No GSIs or LSIs.
  - Analytics tables:
    - coauthor-edges: `edgeId`
    - researcher-metrics, components, communities, community-membership, researcher-bridges: `<id>` + `windowKey`
    - path-results: `pathResultId`
    - path-hops: `pathResultId` + `hopIndex` (N)
  - Runtime tables:
    - run-ledger: `runId`
    - entity-link-cache: `lookupKey` + `<policyVersion>#<targetId>`, TTL
    - query-session: `sessionId` + `queryId`, TTL
    - evidence-bundle: `queryId` + `bundleId`
    - artifact-registry: `artifactId` + `CURRENT` or `LOAD#<manifestId>`
  - There is no separate ResearcherMetricCache: `researcher-metrics` serves that lookup.
  - Items carry the typed loadable attributes, the derived window attributes, and `recordJson`, `recordHash`, `recordRunId`, `loadManifestId`.
- **S3:**
  - Areas: raw, curated, graph, semantic-context, reports, logs.
  - Key grammar: `<areaPrefix><product>/snapshot=<s>/run_id=<r>/<fileName>`.
  - Run manifests are stored as compact core JSON.
  - SHA-256 and the source reference are kept as object metadata.
  - Objects are write-once (`If-None-Match: *`).
- **Neptune:**
  - Nodes: Researcher, Work, Venue, Institution, Topic.
  - Edges: AUTHORED, COAUTHORED_WITH, PUBLISHED_IN, HAS_TOPIC.
  - Coauthor-edge properties `jointPublicationCount`, `firstYear`, `lastYear`, `window`/`startYear`/`endYear`, and `coauthorEdgeId` (the evidence pointer).
  - There are 6 parameterized, read-only openCypher templates.
  - Metrics are read from DynamoDB, not from Neptune nodes.
- **S3 Vectors:**
  - Indexes: `researcher-profile-v1`, `collaboration-community-v1`, `paper-abstract-v1`, `collaboration-path-v1`, `topic-institution-summary-v1`. All are float32, with dimension and metric taken from configuration.
  - The key is `summaryId`.
  - Filterable metadata, at most 2 KB: summaryKind, subjectIds, windowKey, windowStartYear, windowEndYear, templateVersion, researcherIds, communityId, workId, topicId.
  - Non-filterable metadata, 7 keys: metadataVersion, contentHash, textRef, evidenceRef, sidecarHash, embeddingModelId, embeddingModelVersion.
  - Text and evidence are stored in write-once S3 sidecars.
  - Supported filters: researcher, year window, document type, community, work, and topic (TOPIC summaries only).
  - Not supported, because SemanticSummary has no such fields: institution, source dataset, and topic on other kinds (carry-over).
- **OpenSearch:** not implemented. The decision is recorded in `OpenSearchGate`, which fails fast if `opensearch.enabled` is true.

### Batch sizes
- DynamoDB: up to 25 items per BatchWriteItem and 100 per BatchGetItem.
- S3 Vectors: up to 500 vectors and 20 MiB per PutVectors call, and up to 100 per GetVectors call. Pacing is at least batch × 1000 / 2500 ms.
- Neptune: up to 64 queued jobs.
- All values come from configuration and are capped by the documented limits.

### Retry policy
- One `Retrier`: bounded attempts (at most 20), exponential backoff with full jitter, a maximum delay, and a total deadline. The SDK's own retries are turned off.
- Retried: throttling, 5xx, timeouts, and S3 409.
- Not retried: validation errors, access denied, not found, 412, and conditional-check failures.

### Idempotency
- **Registry skip:** tables and indexes are skipped by `sameLogicalContent` (logical hash and version), never by file hash.
- **CURRENT:** recorded only after a load with 0 rejects whose row count and logical hash were verified. A `Partial` load is retried on the next run.
- **DynamoDB:** writes only items whose record hash is new or changed. RunLedger, the registry, and the cache use conditional compare-and-set.
- **S3:** write-once.
- **S3 Vectors:** content-hash skip; text drift is re-embedded and logged; overwrites are read back; duplicate keys are rejected.
- **Neptune:**
  - validation runs before any load;
  - duplicate IDs are refused;
  - every load sends `updateSingleCardinalityProperties: TRUE`.

### IAM
The exact actions per role are in `work-order-05-report.md` (runtime ECS, loader, Neptune bulk-load role, AwsLive profile). The runtime role gets Neptune `ReadDataViaQuery` only, and no write or loader actions.

### Cleanup
- AwsLive tests delete only what they wrote, and never create or delete resources.
- Deleting real data is human-gated: loaders never delete, so stale rows and vectors stay in place (carry-over 3).

## Carry-overs

### From the Phase 6 list, closed this phase
- **m4.** Struct keys and metadata are gone. Every loader uses the logical hash, never the file hash.
- **r2.** Concurrent S3 writes are handled for writers that use the write-once class.

### Review minors (WO 06, WO 07)

| ID | Item | Owner |
|---|---|---|
| 3 | Stale Neptune rows and vector keys from earlier runs are indistinguishable to readers; the scaladoc claim at `NeptuneLoad.scala:752-754` is false. Needs a run property on the export plus filtering, or a human-approved reset. Must be resolved before the rag phase. | storage-engineer; spark-engineer |
| 4 | AwsLive: `storageAwsLive` passes vacuously when the profile is unset (`assume`); suite discovery under `AwsLiveTests` is unproven; cleanup results are ignored; the vector test writes into the production-named index. "1 failed, 0 total" is a JUnit empty-filter artefact. | storage-engineer; build-engineer |
| 5 | No cross-module test feeds real Spark JSONL and CSV through the storage validators. | test-engineer; storage-engineer (doc) |
| 6 | The PutVectors request-size estimate counts 4 bytes per float; the request is JSON. | storage-engineer |
| 7 | `isTimeout` retries every IOException, contrary to the documented N4 behavior. | storage-engineer |
| 8 | `EntityLinkCache.lookup` applies the limit before filtering. | storage-engineer |
| 9 | Registry CURRENT is written before the `LOAD#` history item. | storage-engineer |
| 10 | 41 core configuration keys are missing (listed in the WO 04 and WO 05 reports). Must be added before the services phase. | domain-engineer |
| 11 | Fakes ship in main scope, on the services classpath. | storage-engineer; service-engineer |
| 12 | Rejects are not written to the logs area. | storage-engineer |
| r1 | A `Partial` load writes no registry history item. | storage-engineer |
| r2 | `succeeded == true` for `Partial`; add a `complete` accessor before the pipeline phase. | storage-engineer |

### Other carry-overs
- **Graph model:** AFFILIATED_WITH, RESOLVES_TO, DERIVED_FROM and SUPPORTED_BY are not exported. Owner: spark-engineer, with domain-engineer if new records are needed.
- **`_SUCCESS` markers:** whether Spark should stop writing them under the Neptune prefixes. Owner: spark-engineer.
- **SemanticSummary fields:** institution, source dataset and topic fields are needed for those vector filters. Owner: domain-engineer, then spark-engineer.
- **Embedding:** the real EmbeddingPort and embedding model versioning. Owner: rag-engineer.
- **Infrastructure (infra-engineer):**
  - the IAM list;
  - 5 indexes with `VectorMetadata.NonFilterableKeys`;
  - the Neptune loader role;
  - `kms:GenerateDataKey` under SSE-KMS;
  - TTL attribute `expiresAt` on query-session and entity-link-cache;
  - the key schemas from `RuntimeTableSpecs`.
- **Unconfirmed until AwsLive:** PutVectors overwrite; Neptune `LIMIT $limit` and the map-ID form; an empty `_SUCCESS` object under a loader source prefix.
- **Full-DBLP scale:** Neptune validation holds the Researcher ID set in memory; streaming is needed for full DBLP. Owner: storage-engineer.
- **Services assembly:** the merge of SDK resources into the services assembly was not checked. Owner: build-engineer.
- **Phase 6 carry-overs** not addressed here (m2, m3, m5, m7–m10, r1, r3, and the others) remain open as listed in `docs/agent-runs/phase-06/phase-06-status.md`.

## Process record

**Refusals.** None was retried; each one ended its line of work.
1. Orchestrator, during setup: an `rg`/`grep` pattern containing `(` was refused (known limitation 1). Afterwards the orchestrator read the file with Read.
2. storage-engineer, WO 04: a narrow `storage/testOnly ... AwsLiveSuite` was refused by the auto-mode classifier ("[Unauthorized Access]").
3. storage-engineer, repair 01: an `rg` pattern with `|` and `\(` was refused by guard-dangerous.sh (limitation 1; the pattern also broke the standing pattern rule).

Policy owners for all three: factory-engineer and the human.

**Hook-run checks.** The stop hook (`verify-tests-ran.sh`) started full `sbt check` runs on its own at agent and orchestrator turn ends, five times in all. The orchestrator waited for each lock to clear and never ran two sbt processes at once. The hook-run checks may have overlapped with an agent's narrow sbt run (for example during WO 03); that is not verifiable without process tools and is recorded here as a possible exception to the no-parallel-JVM instruction.

**Formatter rewrites.** Rewrites made through sbt `fmt` and `scalafmtAll` are not recorded by the stop hook (limitation 2). The marker checks covered them.

**Deviations.** No agent edited source through a shell command, used process tools, or piped sbt output. Agents ran read-only `javap`, `unzip -l` and `zipinfo` on SDK jars in the Coursier cache (WO 05).

## Files for the human commit

**Modified tracked files:**
- `build.sbt`
- `project/Versions.scala`
- `modules/core/src/main/scala/scholarchain/core/{LoadManifest,SchemaVersions}.scala`
- `modules/core/src/test/scala/scholarchain/core/{ExportContractSuite,ExportFixtures,WireContractSuite}.scala`
- `modules/core/src/test/resources/wire/load-manifest.json`
- `modules/spark/src/main/scala/scholarchain/spark/{ContractRows,Export,ExportJob,ExportWriter}.scala`
- `modules/spark/src/test/scala/scholarchain/spark/PipelineSuite.scala`

**New files:**
- `modules/core/src/main/scala/scholarchain/core/LoadableAttributes.scala`
- `modules/core/src/test/scala/scholarchain/core/LoadableAttributesSuite.scala`
- `modules/storage/src/main/scala/scholarchain/**`
- `modules/storage/src/test/scala/scholarchain/**`
- `modules/storage/src/test/resources/**`
- `docs/agent-runs/phase-07/**`

**Do not commit:** `target/`, including `target/spark-graph-p7a/`. The `.gitkeep` files in `modules/storage/src/{main,test}/scala/` are untouched.

`human-gate.md` and `commit.txt` are for the human to write.
