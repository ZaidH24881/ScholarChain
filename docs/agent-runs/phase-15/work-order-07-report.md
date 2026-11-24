# Work order 07 report: storage-engineer (saved by the orchestrator; condensed)

STATUS: BLOCKED-ON (parts A to D written; NOTHING compiled, formatted or tested: the only sbt command was refused). Not accepted.

Created under modules/storage: src/main/resources/scholarchain-store-load.conf; main storage/{StoreCommands,StoreLoadSettings,ReadOnlyStores,RequestRecords}.scala; aws/{AwsReads,StoreCommandRunner}.scala; tests {StoreCommandsSuite,RequestRecordsSuite,LoadedRunAwsLiveSuite}.scala; test resources opencypher/count-{nodes,edges}.*. Modified: ActiveRun, OpenCypher, local/LocalGraph, local/LocalRuntime, OpenCypherSuite, docs/storage-contract.md (3.4).

## Public signatures (rag, services)
Package scholarchain.storage:
- `StoreCommand.isCommand(args: Seq[String]): Boolean`, `.parse`, `.Usage`; `StoreExit.{Ok=0,Failure=1,Usage=2,Refused=4}`
- `StoredVectors.vectorOf(kind: SummaryKind, key: String): Either[StorageError, Option[Vector[Float]]]` (key = `SemanticSummaryId.derive(...)`; profiles use the `all-years` window); `LocalRuntime.storedVectors`
- `RequestRecordStore.putEvidence(evidenceId, schemaVersion, recordJson, finishedAtMillis)` / `putExplain(queryId, ...)`: `Either[StorageError, RequestRecordOutcome]` (Written | Unchanged | Superseded)
- `.evidence(id, schemaVersion)` / `.explain(id, schemaVersion)`: `Either[StorageError, Option[RequestRecord(key, schemaVersion, recordJson, recordHash, finishedAtMillis, expiresAtSeconds)]]`
Package scholarchain.storage.aws:
- `StoreCommandRunner.run(args: Seq[String], env: Map[String,String], out: String => Unit): Int`
- `AwsReadSettings.from(c: ScholarChainRuntimeConfig): Either[Vector[String], AwsReadSettings]`
- `AwsReads.open(settings, bakedRunId, clock = Clock.system, sleeper = Sleeper.thread): Either[StorageError, AwsReads]`; members runId, graph, vectorSearch, storedVectors, semanticContext, pointers, collaboration(analytics), ready(), close()
- `AwsRequestRecords.open(c, ttlSeconds, clock, sleeper): Either[StorageError, AwsRequestRecords]` (.store, .close())
`AwsReads.pointers` serves neptune and vector targets only: `ServingRun` takes dynamodb from the baked pointers in the hybrid.

## Loader facts
- WO 02 assumptions 1 to 3 hold. 4: the bulk loader passes staging copies under graph/neptune-staging/; by reading the Terraform text, the bulk-load role and the loader role cover both prefixes.
- Pacing 170 read / 170 write units per s per table; DynamoDB load estimated 45 to 60 min (Neptune wait bound 1500 s, other stores 4500 s each, script wait 7200 s). A bound hit ends FAILED; a rerun resumes.
- Embedding version must equal the cache (`ems1-8904872500bf63ee`), else every unit is a miss and the load is refused.

## Live test (human, read-only)
`sbt "storage/AwsLiveTests/testOnly scholarchain.storage.LoadedRunAwsLiveSuite"` (not all of storageAwsLive: older suites write and delete probe items). Env: SCHOLARCHAIN_AWS_LIVE_ENV=dev, SCHOLARCHAIN_LIVE_RUN_ID, SCHOLARCHAIN_LIVE_RESEARCHER_ID, SCHOLARCHAIN_DYNAMODB_TABLE_PREFIX, SCHOLARCHAIN_VECTOR_BUCKET, SCHOLARCHAIN_VECTOR_DIMENSION, SCHOLARCHAIN_EMBEDDING_PROVIDER, _MODEL_ID, _MODEL_VERSION.

## Risks
Uncompiled. aws backend: each graph read costs at least 4 registry GetItems, about 40 to 50 graph reads/s at the 200 RRU ceiling, so Experiment D must run on image-standin. Count queries are full scans (60 s bound).

## Round 2 (fresh context, 2026-11-24; saved by the orchestrator, condensed)
STATUS: BLOCKED-ON (full `sbt check` only). The round 1 main code compiled unchanged (scalafmt only); signatures stand.
- All storage suites, last run: 252 total, 251 passed, 0 failed, 1 skipped (LocalRuntimeProbeSuite; skip condition not checked). StoreCommands 16, RequestRecords 6. storage/scalafmtCheckAll passed.
- MUnit printed "1 failed, 1 ignored, 0 total" for each of the three AwsLive suites while sbt counted Failed 0; the agent believes this is tag exclusion, unconfirmed.
- New tests were mapped to behaviors by reading, not mutation. Not covered: real AWS client paths, StoreCommandRunner.execute, AwsReads.collaboration. No live check has ever run.
- Loader heap in the 3072 MiB task is unmeasured (inputs 273 MB and 124 MB held in memory). The total Neptune wait is bounded at 1500 s, so 5000 ms x 360 polls is cut at 1500 s; the packaged poll defaults refuse a Neptune load (exit 4).
- Disclosed: chained sbt tasks and one wildcard testOnly. No refusals.

## Disclosures
Refusals 21 to 23. One more batch issued after the crash; two files read with `Read` after refused searches (designated tool).
