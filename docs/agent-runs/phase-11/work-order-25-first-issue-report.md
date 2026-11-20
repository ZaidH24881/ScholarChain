# Phase 11, WO 25 first-issue report (storage-engineer). Archived and summarized by the orchestrator, 2026-11-20.

STATUS: BLOCKED-ON (refusal). Nothing was created or changed.

Refusal (verbatim): "ScholarChain policy BLOCKED this action. Blocked: Executing 'modules' is denied: it is not an approved script location." The command was `rg -F -n "CollaborationReads(" .../modules .../tests --glob "!**/target/**"`. This is the known banned-character false positive (`(` in the fixed string). It was not retried. The work is re-issued under the banned-character rule.

## Proposed design (read-only; may be adopted by the re-issue)

**Per-store load state.** Stored in the artifact-registry table under `artifactId = load-state/<target>`, `entryKey = STATE`. Fields: target, runId, loadManifestId, status (`LoadRunStatus`), expectedCount, loadedCount, revision, updatedAt, detail. Updates use a compare-and-set on `revision`. This is a separate namespace from `ActiveRunPointers.history`.

**Loaders.**
- Accept only valid v3.1 manifests that carry `expectedCounts`.
- Write LOADING just before the first store write. A load with rejects writes nothing.
- At the end, sum the CURRENT registry `itemsWritten + itemsUnchanged` for the run. The status is COMPLETE when this sum equals `expectedCounts.forTarget`, otherwise INCOMPLETE.
- S3 Vectors also gets a manifest-level `s3-vectors` target.

**Pointers.** `ActiveRunPointers.advance` and `rollback` refuse unless the store's state is COMPLETE for that run.

**Reads.** `scope` fails closed with `StorageError.RunNotComplete(target, activeRunId, stateRunId, status)`.

**No mixed runs.** `CollaborationReads` and `VectorSearch` require the graph and DynamoDB scopes (and the index and manifest scopes) to name the same run. Otherwise they return `RunMismatch`. The run is resolved once per composed call, not once per GetItem (B03-2).

**Readiness API for WO 27.** `ActiveRunPointers.activeRunIds(vectorIndexes)` returns `ActiveRunIds(graph, dynamoDb, vectorManifest, perIndex)`. `agreedRun` returns the single COMPLETE run ID or a typed error.

**Run-set check.** `LoadRunSet.verify(manifests)` wraps `LoadManifest.runSetErrors`.

**Ruling 5.** Key schemas go in a new `modules/storage/docs/storage-contract.md`. No storage contract doc exists yet.

Files read: ActiveRun.scala, StorageError.scala, LoadManifest.scala, DynamoDbLoader.scala, NeptuneLoad.scala (600-1119), VectorLoader.scala, RuntimeReads.scala.
