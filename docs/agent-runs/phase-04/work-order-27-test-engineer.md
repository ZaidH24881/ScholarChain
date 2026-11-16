# Phase 4 work order 27: test-engineer (adapt adversarial support to the new PipelineRun API; regression from work order 25)

Owner: test-engineer. Territory: `tests/**`. Follow `work-order-17-route.md` for every tool call (Read, Grep, Glob for reading and searching; Write and Edit for files; Bash only for sbt, foreground, timeout 600000, one suite per command, no pipes, redirects, or background; no full `sbt check`; stop on any refusal).

## Failure (orchestrator `sbt -batch check`, 2026-11-15 23:09, exit 1)
`adversarialTests / Test / compileIncremental` fails: 6 type errors at `tests/adversarial/src/test/scala/scholarchain/tests/adversarial/AdversarialSupport.scala:67-72`. The old call `PipelineRun(RunIdV, "adversarial", Snapshots, hpath(tempDir("out")), inputRoot..., h)` no longer matches. Work order 25 (hadoop-engineer, `work-order-25-report.md`) changed the API to `PipelineRun(resolution: RunResolution, snapshots, outputRoot, inputRoot, hadoop)`, with the factory `PipelineRun.resolve(...)` and `HadoopPipeline.resolve(label, recordedInputs, snapshots, hadoop, identity)`.

## Task
1. Adapt `AdversarialSupport.scala` (and any other file under `tests/**` that constructs `PipelineRun`) to the new production API, using the production factory (`PipelineRun.resolve` or `HadoopPipeline.resolve` with the running build's identity, for example `RunIdentity.current()` or whatever accessor `RunIdentity.scala` exposes). Keep the given run ID `RunIdV` path, so existing assertions on the run ID still hold, unless the new API makes that impossible; then say why.
2. Do not change any assertion other than what the API change forces. Do not duplicate production derivation logic.
3. If the new API cannot be used from `tests/**` without a hadoop-module change, stop and report BLOCKED-ON with owner hadoop-engineer and the accessor needed.

## Verification
`sbt -batch adversarialTests/Test/compile`, then each adversarial suite, one per command (there are 8, including TestSourceHygieneSuite), then `sbt -batch adversarialTests/Test/scalafmtCheck`. Read JUnit XML reports with the Read tool when console output is too large. If a command is moved to the background, record that suite as not observed and stop sbt work.

## Report
Your report contract, with exact counts per suite and each line changed.
