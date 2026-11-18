# Phase 8, work order 02 report (storage-engineer): run-scoped reads

Transcribed by the orchestrator from the agent's final report (2026-11-18). STATUS: BLOCKED-ON (orchestrator, full sbt check pending).

## Result
- Every loaded element carries a run stamp; every runtime read goes through an active-run pointer; no pointer → `StorageError.NoActiveRun` (fail closed). Neptune needed no Spark change: storage adds the run column while staging.
- `sbt -batch storage/test`: 122 passed, 0 failed (103 → 122; 19 new: ActiveRunSuite 5, DynamoDbLoaderSuite 4, NeptuneSuite 6, OpenCypherSuite 2, S3VectorsSuite 4). 9 s sbt / 11.7 s wall. `scalafmtCheckAll` passed after the last change (formatting applied with `sbt -batch storage/scalafmtAll`, a shell-side change the stop hook does not record; limitation 2).

## Files
- Created: `ActiveRun.scala`, `ActiveRunSuite.scala`, `src/test/resources/neptune/staged/Researcher.csv`.
- Modified main: `StorageError`, `AnalyticsItems`, `RuntimeTables`, `DynamoDbLoader` (rewritten), `NeptuneLoad`, `OpenCypher`, `S3Vectors`, `VectorLoader`, `fake/InMemoryGraphVectors`.
- Modified tests: `Fixtures`, `ItemsSuite`, `DynamoDbLoaderSuite`, `NeptuneSuite`, `OpenCypherSuite` (rewritten), `S3VectorsSuite`, `SettingsAndFilesSuite`, `AwsLiveSuite`, `GraphVectorAwsLiveSuite`; all 12 openCypher golden files; `neptune/loader-request-coauthored-with.json` (`source` = `<staged-source>`).

## Pointer
- In artifact-registry: `artifactId = active-run/<target>`; `entryKey = ACTIVE` (target, runId, loadManifestId, logicalHash, revision, move ADVANCE|ROLLBACK, movedAt, actor and reason for rollback, itemFormat); `RUN#<runId>` written once with the completions a rollback re-verifies; `MOVE#<12-digit revision>` write-once audit per move. logicalHash = SHA-256 of sorted `namespace/key TAB version TAB hash` lines of the run's completed loads.
- Granularity: `dynamodb` (one for all analytics tables), `neptune` (whole graph), `s3-vectors/<indexName>` (per index).
- `advance` forward only, verified against registry CURRENT (that run, 0 rejects, same hash and version); replay → `Unchanged`; earlier run → `NotMoved`; concurrent conflict → `StorageError.Conflict`. `rollback(target, runId, actor, reason)` needs actor, reason, an earlier active run whose loads are CURRENT again; no loader calls it.

## Run stamps and reads
- DynamoDB: `recordRunId` is the record's provenance run, so a new top-level `loadRunId` (manifest `provenance.runId`) is the scope. `AnalyticsReader(store, names, pointers, retrier, maxQueryPages)`: filter on `loadRunId`; `query` bills stale items like a FilterExpression, at most `maxQueryPages` pages, fails rather than short-return; +1 strongly consistent GetItem of the pointer per read.
- Neptune: staged files add `runId:String` to every node and edge file, written once under `<graph prefix>neptune-staging/<label>-<12 hex>/snapshot=<s>/run_id=<r>/<part>`; bulk loads use the staged prefix. All six openCypher builders take a `RunScope` first; every matched node and relationship requires `x.runId = $runId`; `RunScope` is constructible only inside storage. `GraphReader` reads the pointer first.
- S3 Vectors: `runId` filterable metadata (~45 bytes; 2 KB bound kept). `VectorSearch` filter `{"$and":[{"runId":{"$eq":run}}, caller]}`; tests cover other runId, `$ne`, `$or`; a hit with another runId fails the search.
- Runtime tables (RunLedger, EntityLinkCache, QuerySession, EvidenceBundle) are not run-scoped.

## Reload design
Re-stamp in place: changed items first, then unchanged items re-put with the new run (DynamoDB identical item with new `loadRunId`; S3 Vectors stored vector data re-put with the new runId, old textRef kept). No re-embedding (asserted). Neptune reloads every entry; `updateSingleCardinalityProperties=TRUE` overwrites runId. A load with scan rejects writes nothing (DynamoDB scans all tables first; clean tables become `TableOutcome.Deferred`).

## API changes
Loaders take `pointers`; `NeptuneBulkLoader` takes `staging`; `NeptuneBulkLoader.request(source, deps)`; `AnalyticsCodec.prepare` gains `loadRunId`; `VectorMetadata` and `.of` gain `runId`; results gain `pointer: PointerOutcome`, `itemsRestamped`, `vectorsRestamped`; `ArtifactRegistry.namespace` public.

## Risks (agent's list)
1. In-place updates: during or after a partial write, the active view can miss rows (never shows other runs' rows). Full isolation would need run-versioned keys.
2. A new run with unchanged content rewrites every item, vector, and graph entry (cheap at slice scale; unmeasured at full scale).
3. Rollback requires reloading the earlier run first.
4. The three pointers move independently; cross-store consistency is not enforced.
5. `InMemoryNeptuneGraph` does not parse openCypher; golden tests pin the text.
6. AwsLive suites now write and clean `dynamodb` pointer items; not run.
7. Pre-change vector metadata lacks runId and would fail strict decoding (none exist).

## Required elsewhere
- domain-engineer: core key `dynamodb.max-query-pages`.
- infra-engineer (Phase 14/15): loader role `s3:PutObject`/`GetObject` on `neptune-staging/`; Neptune load role read there; runtime roles GetItem on `active-run/*`.

## Refusal (not retried)
Step 32, Bash `rg -n` with a regex alternation: "Blocked: Executing 'modules' is denied: it is not an approved script location." The agent's own breach of the standing pattern rule; call sites found through compilation instead.

70 tool calls, listed in the agent's report.
