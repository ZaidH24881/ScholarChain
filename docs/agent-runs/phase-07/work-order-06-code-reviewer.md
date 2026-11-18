# Phase 7, work order 06: single code-review round for Phase 7

Owner: `code-reviewer`
Issued by: orchestrator, 2026-11-17
Mode: read-only (Read, Grep, Glob). Return the review report to the orchestrator; write nothing.

## Scope

This is the only review round of Phase 7 (standing instructions). After it, only true majors get a repair; everything else becomes a carry-over. So **classify each finding carefully**:
- **major**: data loss or silent corruption, a broken idempotency or provenance guarantee, a security or credential flaw, a contract violation that a later phase would build on, or a test that would pass if the behavior broke in a way that matters;
- **minor**: everything else;
- **nit**: style.

Changed and new files (from `git status`; unchanged tracked files are out of scope except as context):
- Build (WO 01): `build.sbt`, `project/Versions.scala`.
- Core (WO 02):
  - main: `modules/core/src/main/scala/scholarchain/core/LoadableAttributes.scala` (new), `LoadManifest.scala`, `SchemaVersions.scala`;
  - tests: `modules/core/src/test/scala/scholarchain/core/LoadableAttributesSuite.scala` (new), `ExportContractSuite.scala`, `ExportFixtures.scala`, `WireContractSuite.scala`, `modules/core/src/test/resources/wire/load-manifest.json`.
- Spark (WO 03): `modules/spark/src/main/scala/scholarchain/spark/{ContractRows,Export,ExportJob,ExportWriter}.scala`, `modules/spark/src/test/scala/scholarchain/spark/PipelineSuite.scala`.
- Storage (WO 04, 05): everything under `modules/storage/src/main/scala/scholarchain/` and `modules/storage/src/test/` (new).

Work orders and reports (read them for intent and claims to verify): `docs/agent-runs/phase-07/work-order-0{1..5}-*.md` and `work-order-0{1..5}-report.md`, plus `prompt.md`, `standing-instructions.md`, `service-limits.md`, `rulings-01.md`, and `phase-07-status.md`.

## Test evidence (you have no shell, so this is pasted by the orchestrator)

The orchestrator ran `sbt -batch check` at 23:30:28 and it ended at 23:35:01 with exit 0. The excerpt is in `docs/agent-runs/phase-07/check-01-evidence.txt`:
- Per-project totals: core 562, entityResolution 301, storage 96, sparkAnalytics 57, hadoop 118, adversarial 47, contracts 4; 0 failed. That is 1,185 tests.
- `markTestRun: updated .claude/.last-test-run`; `[success] Total time: 266 s`.
- Lines 19-22 of the full output: `Test run scholarchain.storage.AwsLiveSuite finished: 1 failed, 1 ignored, 0 total` (the same for `GraphVectorAwsLiveSuite`), while the sbt totals report Failed 0.

## What to check (in addition to your standard checklist)

1. **The AwsLive suites' "1 failed".** Read `AwsLiveSuite.scala` and `GraphVectorAwsLiveSuite.scala` and the build's tag handling (`build.sbt`, `AwsLiveTests` configuration and `commonSettings`). Explain why MUnit prints "1 failed" with 0 total. Is it a suite-level failure (for example a fixture, `beforeAll`, or a value that throws when the environment is unset) that sbt does not count? Could it hide a real failure in `check`, or make `storageAwsLive` misbehave? Also verify that the AwsLive tests are bounded, guarded by the explicit profile, touch only configured resources, and never create or delete resources.
2. **Carry-over m4 and the logical hash.** No DynamoDB key and no S3 Vectors metadata field is a struct. Every loader decides "changed" by `sameLogicalContent` (logical hash and version) and never by `fileContentHash`. Look for any path that compares file hashes.
3. **Idempotency.**
   - DynamoDB: conditional writes, RunLedger transitions, registry compare-and-set, the BatchWriteItem path without conditions, and resume after a partial failure.
   - S3: write-once `If-None-Match`, and 412 handling.
   - S3 Vectors: duplicate keys, the text-drift rule ("the same vector key never silently refers to different text"), read-back after overwrite.
   - Neptune: `updateSingleCardinalityProperties` on replacing loads, duplicate IDs.
4. **Neptune.** Coauthor-edge endpoint and evidence validation; whether the openCypher templates are truly parameterized (including the depth bound rendered from a validated integer); the no-write-clause guarantee; that runtime composition cannot reach the loader port; and the golden files against Spark `Export.neptune`.
5. **S3 Vectors.** The filterable-metadata size accounting against 2 KB; non-filterable keys (at most 10); batch and request bounds; ValidationException isolation; the filter compiler's constraint count.
6. **Configuration.** No bucket, table, index, endpoint, threshold, batch size, retry bound, or TTL is a literal in main code (documented contract limits from `service-limits.md` as sanity caps are fine; say whether any cap is really a disguised operating value). The storage reports list missing core configuration keys; say whether the `StorageExtraKeys`/`GraphVectorExtraKeys` interim is acceptable or a major.
7. **Spark JSONL.** Strict decodability, `ignoreNullFields=false`, reuse of the Parquet logical hash for the JSONL entries (is equality guaranteed by construction, or only by the test?), and the test-time cost.
8. **Security.** Credentials (default provider chain only, no secrets in code or logs), IAM least privilege in the reported action list, injection, logging of untrusted text.
9. **Ownership.** Every changed file is inside its writer's territory; the module graph is unchanged (core has no AWS dependency; storage has no Spark or Parquet dependency).
10. **Tests that would pass if behavior broke.** Name any.

## Output

Return `APPROVE` or `REQUEST_CHANGES`, with numbered findings. Each finding gives its severity, `file:line`, evidence, the owning agent, and a suggested fix. Also list what you checked and found correct.
