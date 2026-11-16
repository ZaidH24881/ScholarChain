# Phase 4 work order 24: code-reviewer (scoped re-review of the review-12 repair round)

Reviewer: a fresh code-reviewer (read-only). Return APPROVE or REQUEST_CHANGES with verified findings (file:line, severity, owning agent). Under rulings-10, after this round only true majors get another repair round; mark anything else minor or carry-over.

## Tool route
Read, Grep, and Glob. If Grep or Glob is unavailable, use Read with explicit paths.

## Scope: verify each ruling in `rulings-10.md` (and `rulings-11.md`) against code, tests, and sample output
1. **Major 1, work-topic links.** Core record `WorkTopicLink` (`modules/core/.../Records.scala`, `Ids.scala`, `Validation.scala`, `SchemaVersions.scala`, `WorkTopicLinkSuite.scala`, `wire/work-topic-link.json`); hadoop mapping, collapse rule, counters, and export (`normalize/OpenAlexNormalizer.scala`, `jobs/NormalizeJobs.scala`, `jobs/DownstreamJobs.scala`, `HadoopPipeline.scala`); sample `j07-export/work-topic-links/source=OPENALEX/part-r-*`. Profile names are a recorded carry-over, not a finding.
2. **Major 2, run identity and policy version.** Build identity in `build.sbt` (manifest attributes, `scholarchain-build.properties`); `RunIdentity.scala`, `HadoopPipeline.scala` (run manifest fields), `PolicyVersion` in core `Ids.scala`; the test that each field changes the run ID; composite policy version on sample records; the jar manifest evidence in `work-order-19-report.md`.
3. **Major 3, streaming.** J04 secondary sort (partitioner, sort and grouping comparators, combiner, streaming reducer), J05 compact `pair-observation-v2`, `SplitPlan`/`StreamingSplit` equivalence with `OversizeBlocks.partition`, and `StreamingBlockHeapSuite` (does it really bound memory, and would it fail on the old code?). Unchanged SPLIT semantics, counters, outcome identities, determinism.
4. **Major 4, smoke config path.** `scripts/run-bounded-pipeline.sh` (default path, in-repository and symlink refusal), `scripts/config/bounded-pipeline.dev.example.conf`, `.gitignore` `*.dev.conf`. The human ran `bash -n` on the previous version only; note if the new lines look unsafe for bash 3.2.
5. **Minors fixed now.** Invisible bidi characters escaped in `UnicodeAdversarialSuite.scala` and the new `TestSourceHygieneSuite.scala`; DBLP venue type (`normalize/DblpNormalizer.scala`); old version strings in all suites and docs.
6. **Accepted changes with new tests.** The format-character homonym test (`NameNormalizerSuite`, `ResearcherBlockingSuite`); the `GiantTeamAdversarialSuite` policy-version expectation derived from `PipelineVersions.recordPolicyVersion`.

Also check for regressions these repairs could cause (ownership, module boundaries, determinism, provenance, tests that would pass if behavior broke) in the files they touched.

## Evidence
Reports in `docs/agent-runs/phase-04/`: `work-order-12-report.md` (the review being repaired), `rulings-10.md`, `rulings-11.md`, `work-order-17-report.md`, `work-order-18-report.md`, `work-order-19-report.md`, `work-order-20-report.md`, `work-order-21-report.md`, `work-order-22-report.md`, `work-order-23-report.md`, the orchestrator's `work-order-24-evidence-check.txt` and `work-order-24-orchestrator-pipeline-run.txt`. Sample output under `target/local-pipeline/` from the orchestrator's run (path printed in the pipeline run file).

## Report
Your report contract: verdict, a per-ruling status (resolved / not resolved, with evidence), findings by severity with owners, and risks.
