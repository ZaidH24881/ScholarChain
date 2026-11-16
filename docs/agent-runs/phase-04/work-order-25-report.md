# Phase 4 work order 25: hadoop-engineer report (summary recorded by orchestrator)

STATUS: COMPLETE for narrow tasks (PipelineIntegrationSuite 23/23 before and after formatting; DblpCommentSuite 8/8, OutcomeAccountingSuite 8/8, StreamingBlockHeapSuite 1/1 before formatting; scalafmtCheck and Test/compile success after `sbt hadoop/scalafmt hadoop/Test/scalafmt`). Full check and pipeline left to the orchestrator. No refusals.

## Changes
- `HadoopPipeline.resolve(...)`: always builds the full RunManifest; a valid run-ID label is `Given`, any other label `Derived` = `RunId.derive(manifest)`. `PipelineRun(resolution, snapshots, outputRoot, inputRoot, hadoop)` refuses a resolution that does not match the run. Internal API only.
- Write order: check no job output; check manifest and index entry absent; write `_run-manifest.json`; write index entry; run J01–J07; write `_run-summary.json`. All write-once (`create(overwrite=false)` behind an existence check).
- `HadoopPipelineMain` arguments unchanged; no argument added.

## Files
- Manifest: `<outputRoot>/run_id=<runId>/dataset_snapshot=<tag>/_run-manifest.json`, schema `hadoop-run-manifest-v1`: `runId`, `runIdSource` (derived|given), `runLabel`, `manifestRunId`, `datasetSnapshot`, `runRoot`, `build.git-commit`, `build.git-dirty`, `hadoop.record-policy-version`, `manifest` (core RunManifest: codeVersion, configVersion, sorted inputs, nonce = label, parameters including build identity, four ER versions, record and base policy version, all `hadoop.*` values, reducers, snapshots).
- Summary: `hadoop-run-summary-v2`, adds `runIdSource`, `runManifest`, `build.git-commit`, `build.git-dirty`, `codeVersion`, `hadoop.record-policy-version`.
- Label index (write-once, before job output): `<outputRoot>/_run-index/label=<escaped label>/run_id=<runId>/dataset_snapshot=<tag>.json`, schema `hadoop-run-index-v1`. Label escape: `A-Z a-z 0-9 . _ -` kept; other UTF-8 bytes `~XX`.
- Stdout before the first job: `RUN_ID=`, `RUN_ID_SOURCE=`, `RUN_ROOT=`, `RUN_MANIFEST=`, `RUN_INDEX=` lines.

## Tests (PipelineIntegrationSuite)
Derived vs given resolution; refused rerun leaves manifest and index unchanged; given-path manifest contents and summary; pre-existing manifest refused with no output; mismatched resolution refused; injective label escape; end-to-end `PipelineTool` label run (`it-main-label-001`): stdout lines, index ID equals resolution, manifest derived and re-derivable, summary commit.

## Risks
1. Smoke script stages inputs under the run-ID prefix and uses the run ID for preflight, cluster name, and tags; a derived ID is known only when the job starts, and staging under it would make recorded inputs circular. Staging must move to a label-based prefix and the preflight must check `_run-index/label=<label>/` is empty.
2. Recorded inputs are full URIs, so the derived ID also depends on bucket and staging prefix; file contents are not hashed.
3. Code-version-family `hadoop.policy-version` now throws at PipelineRun construction (review 24 minor 3, carry-over).
4. LocalBoundedPipeline deletes its own index entry on rerun.
