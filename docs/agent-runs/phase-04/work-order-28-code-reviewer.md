# Phase 4 work order 28: code-reviewer (narrow re-review of the final repair round)

Reviewer: a fresh code-reviewer (read-only). Scope (rulings-12 item 5): **only** review-24 major 1 (run manifest and run-ID traceability on the smoke path) **and regressions from its repair**. Any finding that is not a regression from this repair is reported as a carry-over, not a finding. Return APPROVE or REQUEST_CHANGES.

## Tool route
Read, Grep, and Glob. If Grep or Glob is unavailable, use Read with explicit paths.

## The major being verified (`work-order-24-report.md`, major 1; ruling `rulings-12.md` item 1)
- hadoop-engineer always writes the full run manifest (commit, dirty flag, versions, config) beside the output, whether the run ID was derived or given, and records the commit in `_run-summary.json`.
- infra-engineer's smoke script passes a label instead of a random run ID and records the derived run ID.
- Tests for both paths (derived and given).

## Changed files
- Work order 25 (hadoop-engineer): `modules/hadoop/src/main/scala/scholarchain/hadoop/HadoopPipeline.scala`, `HadoopPipelineMain.scala`; tests `PipelineIntegrationSuite.scala`, `TestSupport.scala`, `LocalBoundedPipeline.scala`, `DblpCommentSuite.scala`, `OutcomeAccountingSuite.scala`, `StreamingBlockHeapSuite.scala`.
- Work order 26 (infra-engineer): `scripts/run-bounded-pipeline.sh` (changed lines 17-53, 141-142, 185-190, 319, 333, 347-349, 379-386, 567, 626-676, 712-717, 743, 773-777, 787-801, 891-969, 996-1002), `scripts/config/bounded-pipeline.dev.example.conf` (comment lines 20-24).
- Work order 27 (test-engineer): `tests/adversarial/src/test/scala/scholarchain/tests/adversarial/AdversarialSupport.scala` (`Adv.pipelineRun`).

## Check
1. Manifest written on both paths, write-once, before job output; contents complete (commit, dirty, ER versions, code and record policy version, every `hadoop.*` value, snapshots, inputs, label, run-ID source); summary records the commit; label index contract.
2. Script: label format and validation; no random ID; label-based staging (no circular dependency on the run ID); preflight refusals; post-run run-ID discovery from the index (and its fallback); post-run checks under the derived prefix; new success conditions; `--run-id` override handling; never overwrite or delete S3 data; bash 3.2 compatibility of new lines; consistency between the script's index path and label escape and `HadoopPipeline.scala`.
3. Tests for both paths, and that they would fail if the behavior broke.
4. Regressions: determinism, existing-output refusal, outcome identities, provenance, the smoke script's other bounds, ownership.

## Evidence
`work-order-25-report.md`, `work-order-26-report.md`, `work-order-27-report.md`, `rulings-12.md`, the orchestrator's `work-order-28-evidence-check.txt` and `work-order-28-orchestrator-pipeline-run.txt`, sample output under `target/local-pipeline/` (run root and `_run-index/` paths are printed in the pipeline run file), and the human's `bash -n` record if present (`human-bash-n-smoke-script-3.txt`).

## Report
Your report contract: verdict, status of the major (resolved or not, with evidence), regression findings by severity with owners, and carry-overs.
