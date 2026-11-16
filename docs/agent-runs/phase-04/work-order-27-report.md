# Phase 4 work order 27: test-engineer report (summary recorded by orchestrator)

STATUS: COMPLETE for narrow tasks. No refusals.

## Cause
Orchestrator `sbt -batch check` (2026-11-15 23:09, exit 1): `adversarialTests / Test / compileIncremental` failed with 6 type errors at `AdversarialSupport.scala:67-72` (old `PipelineRun(...)` constructor removed in work order 25).

## Change
`AdversarialSupport.scala`, `Adv.pipelineRun` only: `PipelineRun.resolve(RunIdV, Vector.empty, Snapshots, hpath(tempDir("out")), inputRoot..., h, RunIdentity.current())`. RunIdV is a valid run ID, so the resolution is `Given` and `run.runId == RunIdV`. No assertion changed; no derivation logic duplicated. No other file under tests/** builds PipelineRun.

## Results (JUnit XML, one suite per command)
TestSourceHygiene 5, MissingFields 3, Unicode 12, DuplicateIds 5, DblpXml 8, GiantTeam 5, CommonNameBlocking 4, Determinism 3: 45 passed, 0 failed. `adversarialTests/Test/compile` and `Test/scalafmtCheck` success.

## Notes
The run label is now RunIdV (given path); adversarial manifests list no inputs (derived resolution covered by PipelineIntegrationSuite). Suites depend on the build-identity resource being on the test classpath.
