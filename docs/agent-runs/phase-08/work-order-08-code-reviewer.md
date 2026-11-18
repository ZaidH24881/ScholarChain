# Phase 8, work order 08: narrow re-review of the M1 repair

Owner: `code-reviewer`
Issued by: orchestrator, 2026-11-18
Read-only. Return APPROVE or REQUEST_CHANGES.

## Scope (narrow)
Only whether review major **M1** (`docs/agent-runs/phase-08/work-order-06-review-report.md`) is fixed correctly, and whether the fix introduced a new major. The minors stay carry-overs.

- Repair report: `docs/agent-runs/phase-08/work-order-07-report.md`; work order `work-order-07-storage-engineer.md`.
- Changed files: `modules/storage/src/main/scala/scholarchain/storage/RuntimeTables.scala` (TableLoadRecord, ArtifactRegistry toItem/fromItem/recordLoad, ~714-870), `VectorLoader.scala` (skip rule ~239-247, CURRENT record ~390-402, VectorSearch ~570-643), `StorageError.scala` (~59-64, 87-88), `src/test/scala/scholarchain/storage/S3VectorsSuite.scala` (~177-199, ~398-488).

## Evidence (pasted by the orchestrator)
Full `sbt -batch check` after the repair, 2026-11-18 04:19:06, exit 0, 252 s (`docs/agent-runs/phase-08/check-02-evidence.txt`): 562, 145 (storage), 301, 42 (rag), 57, 118, 4, 47 = 1,276 passed, 0 failed; `markTestRun` updated the marker.

## Check
1. A model change (provider, model ID, version token, or dimension) for the same run reloads and replaces every vector; an unchanged model still skips with zero embedding calls.
2. `VectorSearch` fails closed on any hit from another model, and the IngestionMain / SmokeTestMain paths in `modules/rag` still behave (no call-site change was claimed).
3. The new history key and the CURRENT compare-and-set do not break DynamoDB or Neptune records, replays, or the work order 02 active-run rules.
4. The two new tests would fail without the fix.

Mark a major only for a defect that causes wrong results, data loss, a leaked secret, an unbounded cost, or a broken phase requirement.
