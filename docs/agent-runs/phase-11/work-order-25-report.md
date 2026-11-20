# Phase 11, work order 25 report (storage-engineer, re-issue): rulings 3, 4, 5 and 9. Archived and summarized by the orchestrator, 2026-11-20. Results are as the agent reported them.

STATUS: BLOCKED-ON (orchestrator: full sbt check pending). No refusals. Files were read with Read and listed with find/ls; rg was never used.
OWNER: storage-engineer

## Design
The agent adopted the first-issue design, with two changes:
- The pointer's load-state check compares runs only.
- A composed read checks its served runs before and after reading, using pinned readers.

### Load states
- Stored in the artifact registry under `load-state/<target>` / `STATE`. Targets are `neptune`, `dynamodb`, `s3-vectors` and `s3-vectors/<index>`.
- Status is LOADING, COMPLETE or INCOMPLETE. Updates are compare-and-set on revision.
- LOADING is written just before a loader's first write.
- COMPLETE requires every entry to be loaded or skipped, and the CURRENT registry counts for the run to equal the manifest's `expectedCounts`.

### Pointers
`advance` and `rollback` require COMPLETE. `scope` fails closed on LOADING, on INCOMPLETE, or when no state exists.

## Storage API for WO 27
- **Readiness:**
  - `ActiveRunPointers.activeRunIds(vectorIndexes)` returns `ActiveRunIds(graph, dynamoDb, vectorManifest, vectorIndexes)`, with `.all` and `.agreed`.
  - `ActiveRunPointers.agreedRun(vectorIndexes)`: ready means `Right(run)`.
  - An outer `Left` is a real store failure.
- **503 mapping:** `StorageError.failClosedCode` gives:
  - `NoActiveRun` → `NO_ACTIVE_RUN`
  - new `RunNotComplete(target, activeRunId, loadRunId, status)` → `RUN_NOT_COMPLETE`
  - new `RunMismatch(detail)` → `RUN_MISMATCH`
- **Composed reads:**
  - `CollaborationReads.withAgreedRun` pins graph and DynamoDB to one COMPLETE run.
  - `VectorSearch.searchInRun(runId, …)` checks the run before searching.
  - `ActiveRunPointers.served(target)`.
  - New `RunTarget.VectorManifest`.
- **Load results** (default fields, so source-compatible): `loadState` on all load results; `NeptuneLoadResult.stagedForCleanup`; `VectorLoadResult.loadStateError`.
- **Helpers:** `LoadGate` (check, runSet, sameRun), `LoadStates` (get, begin, finish), `LoadCounts.recorded`.

## Ruling 5
Section 3 of `modules/storage/docs/storage-contract.md` (new) defines three tables. All use `expiresAt` TTL in epoch seconds, on-demand billing, and no adapters.

| Table | Key | Write rules |
|---|---|---|
| `service-jobs` | PK `jobId` | Create is put-if-absent. Transitions are conditioned on revision and state. TTL is set only on terminal states. |
| `idempotency-keys` | PK `idempotencyKey` (sha256 of route + key) | Reserve is put-if-absent, or on expired/RELEASED. Complete and release are conditioned on IN_PROGRESS, bodyHash and revision. Release is a marker, not a delete. TTL ≥ workflow bound. |
| `query-records` | PK `jobId`, GSI `by-query` (`queryId`, `finishedAt`) | Put-once; a replay with the same hash is Unchanged. |

## Ruling 9
- **Regions:** no `us-east-1` remains in storage tests or in `neptune/loader-request-coauthored-with.json`.
- **B05-7:** new `LiveAws.scala` and `LiveAwsSuite.scala`. The AwsLive suites use the SDK default chain with profile `scholarchain` and region `us-east-2`; any other value skips. They were not run (R1).
- **B03-12:** the Neptune loader lists its staged copies in `stagedForCleanup` and never deletes them, because S3 deletion is human-gated.

## Tests
New feature tests:
- DynamoDbLoaderSuite: a partial R2 load makes reads fail closed (typed `RunNotComplete`, never short); only v3.1 manifests load.
- NeptuneSuite: a failed load fails reads closed; COMPLETE only at the expected count; staged copies are listed.
- ActiveRunSuite: state-gated pointers, compare-and-set, readiness.
- RuntimeReadsSuite: graph and DynamoDB on different runs raise `RunMismatch`; a mid-read pointer move fails the call; an in-flight graph load fails reads.
- S3VectorsSuite: partial loads, index and manifest states, `searchInRun`.
- LiveAwsSuite.

The agent argued from the code that each test fails without its fix; it did not revert the fixes to check.

## Narrow results
| Run | Result |
|---|---|
| `storage/test` | Total 203, Failed 0, Skipped 1 |
| `scalafmtCheckAll` | success, after `storage/scalafmtAll` |
| `services/Test/compile` | success |
| StorageFailureAdversarialSuite | 20 tests, 12 failed. Expected: pointers are written directly without load states, and v3 manifests are used. Fix belongs to WO 32. |
| `rag/test` | 138 tests, 8 failed. Expected: rag fixtures still build v3 manifests. Fix belongs to WO 26. |

## Risks
- Every pointer without a load state now fails closed, including any earlier local stand-in vector directory. Reloading the same run repairs it.
- rag and services fixtures that write pointers directly need load states.
- Each single-store read now costs two GetItems.
- Two statements about TTL behaviour are from memory, because aws-docs was unavailable. The design treats an expired `expiresAt` as absent, so it does not depend on TTL timing.
