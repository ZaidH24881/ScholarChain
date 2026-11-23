# Work order 02 report: storage-engineer (final report, saved by the orchestrator; command list summarized, findings verbatim in substance)

STATUS: BLOCKED-ON
OWNER: storage-engineer
WORK ORDER: docs/agent-runs/phase-14/work-order-02-storage-engineer.md (Phase 14 Stage A, read-only readiness investigation)
FILES CREATED: none. FILES MODIFIED: none.

COMMANDS RUN: 99 read-only steps (Read, find, ls, du, rg; aws-docs MCP reads of API_ContainerOverride and Neptune bulk-load prerequisites). Call 94 (`rg -n` with `\.`, `\(` and `|` over `modules`) REFUSED by guard-dangerous.sh: "Blocked: Executing 'modules' is denied: it is not an approved script location." Not retried. It was a confirmation only; call 17 (`rg -n -l`) had already answered it. See refusals.md row 3.
TEST / VALIDATION RESULTS: none run.

## Headline findings (block the Stage D runbook)
1. No storage entry point: no `main` in `modules/storage` (call 8; identity/main.tf:369-370).
2. The deployed service cannot read AWS stores: `Main` always uses `Stores.inMemory` (services Main.scala:114) and builds the Graph-RAG ports only through `LocalRuntime.open` over local files (Main.scala:252-253; comment "AWS-backed reads arrive with Phase 14", Main.scala:189-192). AWS adapters exist (aws/AwsAdapters.scala:32-102; aws/GraphVectorAdapters.scala:51,194,229) but nothing composes them. Overlaps WO 03 G1.
3. The validated Phase 8/9 run is not loadable: manifests are `load-manifest-v3` with no `runId` and no `expectedCounts` (export/manifests/neptune.json:2,237-239; dynamodb.json:2,243). `LoadGate.check` refuses them (LoadState.scala:245-255); since Phase 11 this also breaks `LocalRuntime.open` (LocalRuntime.scala:324-365).
4. `ENTRYPOINT ["java","-jar","/opt/scholarchain/app.jar"]` (Dockerfile:38); RunTask `containerOverrides` has no entryPoint (AWS doc). Loader needs a dispatch option in `services.Main` (service-engineer), a different ENTRYPOINT (build-engineer), or a separate task definition (infra-engineer).

## Q1 Loader entry points
- Library classes only: `DynamoDbManifestLoader.load(manifest, files)` (DynamoDbLoader.scala:133,144), `NeptuneBulkLoader.load(manifest, files, exportRoot, dynamo)` with bounded status poll (NeptuneLoad.scala:863-938), `VectorIndexLoader.load(manifest, files)` (VectorLoader.scala:164,186); gate `LoadGate.check`, `sameRun`, `runSet`, load states and pointers in `artifact-registry` (LoadState.scala:230-288; storage-contract.md:18-71).
- Callers local only: `LocalRuntime.open`, rag `IngestionMain` (rag/ingest/Composition.scala:170-183; IngestionMain.scala:15-33).
- Inputs: manifest plus `ExportFiles` (S3 `ObjectStoreExportFiles` exists, ExportFiles.scala:90); Neptune also `exportRoot` under `storage.graph-bucket`/`graph-prefix` and the DYNAMODB manifest. Keys: `neptune.endpoint/port/query-timeout-ms`, `aws.region`, `neptune.loader.{iam-role-arn, fail-on-error, parallelism, queue-request, max-queued-jobs<=64, max-rejects, status-poll-interval-ms, max-status-polls}`, `s3-vectors.*`, `models.embedding-*`, `dynamodb.table-prefix`, `dynamodb.{batch-write-size<=25, batch-get-size, max-item-bytes, max-rejects-per-table}`, `storage.*`, `storage.retry.*` (GraphVectorSettings.scala:165-187,248-274; StorageSettings.scala:120-140,187-234).
- Loader classes and AWS SDK clients are already in `scholarchain-services-assembly.jar` (build.sbt:456-486) but unreachable through the ENTRYPOINT.
- Must be in S3 first: `export/manifests/*.json`, `export/neptune/**` (36 part CSVs), `export/load/dynamodb/**`, `export/load/s3-vectors/**` under the graph area; the embedding cache under `<rag bucket>/semantic-context/` (no Voyage call on cache hits). No uploader exists. Neptune staging copies are written by the loader to `graph/neptune-staging/` (storage-contract.md:107-113; locals.tf:37; Embedding.scala:203-217).
- Runtime IAM: neptune-db connect, StartLoaderJob, GetLoaderJobStatus; DynamoDB Get, Query, BatchGet, Put, BatchWrite (conditional Put for registry and pointers); S3 Get/List on graph, rag, semantic-context and PutObject on graph/neptune-staging/ and semantic-context; S3 Vectors Put/Get/List/Query vectors, GetIndex, ListIndexes, GetVectorBucket. The Terraform loader role grants all of these (identity/main.tf:384-470).
- Network: Neptune 8182 from the worker SG (network/main.tf:270-278,322-348); S3 gateway endpoint present (network/main.tf:216-222); others over 443.
- `iamRoleArn` = `neptune.loader.iam-role-arn` = Terraform output `neptune_bulk_load` (outputs.tf:157), attached to the cluster (neptune/main.tf:150-198) (NeptuneLoad.scala:702-731,877-888).
- Effort: storage loader entry with AWS composition, pointer and COMPLETE reporting, fakes and contract tests 12-16 h; dispatch 1-2 h (service or build) or a task definition (infra, fresh plan). Risk high (adapters never run live; loader status strings unconfirmed, NeptuneLoad.scala:740-746).

## Q2 Which data to load
- Run root `/Users/zaidhaidry/ScholarChain/target/spark-graph-p8/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7` (`_run-manifest.json`, `_run-summary.json`, `export/`); vectors `/Users/zaidhaidry/ScholarChain/target/rag-store-p8`; ER decisions `/Users/zaidhaidry/ScholarChain/target/er-decisions/slice-er-v3-adjv2` (phase-09/human-benchmark-run-4-prompt.md:44; human-embedding-run.txt:9).
- Snapshot `crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13` (neptune.json:233-235).
- Size: run 273 MB (export 226 MB: neptune 21, load 149, parquet 56 not needed); rag-store-p8 124 MB; er-decisions 315 MB. Upload set about 170 MB plus the embedding cache.
- Counts: researchers 15,510; works 5,421; venues 9; institutions 25; topics 12; AUTHORED 20,378; COAUTHORED_WITH 82,282; PUBLISHED_IN 5,419; HAS_TOPIC 12; DynamoDB coauthor-edges 82,282, researcher-metrics 29,880, components 5,537, communities 6,541, community-membership 29,880, researcher-bridges 29,880, path-results 84, path-hops 77; semantic units 6,039.
- v3.1 and COMPLETE gate: NOT satisfied (no `runId`, no `expectedCounts`).
- Fix: regenerate the export with the current Spark job (writes v3.1, phase-11/work-order-24-report.md:8), same inputs, config and nonce; run id derivation (core/Ids.scala:362-374; code version still `scholarchain-spark-graph-v3`, RunResolution.scala:18) should reproduce the same run id and hashes, keeping the benchmark gold valid. Do not hand-edit manifests. Owner spark-engineer plus a human-run local run. Effort 1-2 h. Risk medium (a changed run id invalidates gold plans, collab-benchmark-v2.json:5).
- Embeddings: Voyage `voyage-4-lite`, 1024-d, version `ems1-8904872500bf63ee`; 6,038 embedded + 1 duplicate, 0 rejects, 436,918 tokens, $0.0087 list, $0 billed. Cache keyed by content hash, provider, model, version, dimension, input type (no run id) at `<semantic-context prefix>embedding-cache/v1/<hex>.json`; uploading `rag-store-p8/objects/local-rag/semantic-context/embedding-cache/` to `s3://<rag bucket>/semantic-context/embedding-cache/` should give 100% hits (Embedding.scala:150-167,216-217). Recompute worst case about $0.038.
- Fixture alternative not recommended (decouples Phases 15-16 from the gold set).

## Q3 Smoke researcher (gold plans `prompts/benchmark/collab-benchmark-v2.json`)
- Recommended: Mengying Zhao `sc:r:v1:1a733c6e97358d250d990eb2bbf6d71c`, coauthor Zhenge Jia `orcid:0000-0002-0554-3608`, 2 joint publications in 2015-2026 (gold q04, collab-benchmark-v2.json:248-295; edges coauthored-with part-00001:13107, part-00002:16752).
- Also Mengying Zhao to Ahmed Abbasi `orcid:0000-0001-7698-7794` (shortest-path gold q06, :360-394; not a direct edge).
- Bei Yu 0001 `orcid:0000-0001-6406-4810` with Yuzhe Ma `orcid:0000-0002-3612-4182`, 6 joint (q01); DBLP suffix "0001" makes name resolution riskier.
- ER gold (`modules/entity-resolution/gold/review-queue-v4*.tsv`) holds identity pairs, not coauthor pairs; the benchmark gold plans are the coauthor gold.

## Q4 DynamoDB request-state stores
- No adapters in storage; contract only (storage-contract.md:115-214); ports and in-memory implementations in services (Ports.scala:25-31,69-123,192; Main.scala:114).
- Feasible over `KeyValueStore.put(table, item, condition)` (storage/Ports.scala:81-82; Items.scala:156-164).
- Core keys missing: TTLs for service-jobs, idempotency, query-records, startup TTL check (domain-engineer). Evidence-by-id needs another GSI or table (Terraform, fresh plan).
- Effort storage 6-8 h, services 3-4 h, core 1-2 h plus the evidence design: about 1.5-2 days. Recommended default: in-memory plus `query_max_count = 1`.

## Q5 Carry-forward wording
- `by-target`: fixed (storage-contract.md:218-219); scaladoc residue RuntimeTables.scala:503.
- "project KMS key": fixed (storage-contract.md:124-125,225-236).
- `dynamodb.index-prefix`: still no core key or env binding (ConfigLoader.scala:60 binds only `SCHOLARCHAIN_DYNAMODB_TABLE_PREFIX`; rag local config `index-prefix = "local-"`, scholarchain-rag.conf:274). Matters for the AWS runtime: Terraform GSIs are `${var.dynamodb_index_prefix}<logical>` with default `""` (dynamodb/main.tf:41-49...; variables.tf:231-239; outputs.tf:109-110); reusing `local-` would name missing indexes. Fix: core key `dynamodb.index-prefix` default `""`, env `SCHOLARCHAIN_DYNAMODB_INDEX_PREFIX` (domain-engineer; infra adds task env, plan). 1-2 h.

## Q6 Expected counts (after v3.1 regeneration)
- Neptune vertices 20,977; edges 108,091; `expectedCounts.neptune` 129,068 (sum of entry rowCounts).
- DynamoDB analytics items 184,161 (control items excluded).
- S3 Vectors 6,039: researcher-profile 500; community 100; collaboration-path 8; work 5,419; topic 12.
- No loader prints counts (no main). Results come back as `ManifestLoadResult`, `NeptuneLoadResult`, `VectorLoadResult`; durable record `artifact-registry` `load-state/<target>` `STATE` with `expectedCount` and `loadedCount`. New entry point should print one greppable line per store. An independent Neptune count needs a read-only openCypher count template (not in the allowlist).

## Idempotency and limits
Registry skip rule and CAS load states; Neptune `mode NEW`, stable edge ids; embedding cache first-writer-wins; SDK retries off, `Retrier` bounds. Terraform caps on-demand throughput at 200 WRU/RRU per table (variables.tf:242-252): coauthor-edges alone needs at least about 7 min; expect throttling absorbed by `Retrier`.

## Assumptions
v3.1 regeneration reproduces the run id (not executed). `IngestionMain --execute` may require `VOYAGE_API_KEY` even on cache hits (IngestionMain.scala:28-31); the AWS vector load probably needs a no-embed mode. Loader-specific `neptune.loader.*` and `s3-vectors.*` keys not checked against core.

## Risks
1. No AWS runtime composition (storage 8-12 h plus services 4-6 h). 2. Adapters and loaders untested live. 3. ER decisions (`entity-link-cache`) have only a local loader (`LocalErDecisions`); an AWS identity load is missing. 4. DynamoDB throughput cap and load duration. 5. Neptune status strings beyond `LOAD_COMPLETED` unconfirmed.

## Rulings needed
(a) Regenerate run-038f... as v3.1 (recommended) or fixture. (b) Loader dispatch: services option, ENTRYPOINT, or task definition. (c) AWS runtime composition as Phase 14 prep. (d) In-memory request-state plus `query_max_count = 1` (recommended). (e) `dynamodb.index-prefix` core key. (f) A human-run upload step for the export and the embedding cache (infra-engineer).

BLOCKED-ON OWNER: orchestrator (banned-character re-issue) and factory-engineer/human for hook policy. No source changed; no sbt check pending.
