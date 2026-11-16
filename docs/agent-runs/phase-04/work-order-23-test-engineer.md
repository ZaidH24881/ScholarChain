# Phase 4 work order 23: test-engineer (stale policy-version expectation)

Owner: test-engineer. Territory: `tests/**`. Follow `work-order-17-route.md` for every tool call (Read, Grep, Glob for reading and searching; Write and Edit for files; Bash only for sbt, foreground, timeout 600000, one suite per command, no pipes, redirects, or background; no full `sbt check`; stop on any refusal).

## Human diagnosis and ruling (rulings-11)
`GiantTeamAdversarialSuite.scala:101` expects policyVersion "hadoop-v1" (the config default), but the pipeline now emits the effective composite version "hadoop-v1+rbk-v2+rft-v2+scholarchain-hadoop-pipeline-v2+wbk-v2+wft-v2" (the intended review-12 major 2 fix). The pipeline is correct; the test is stale.

## Tasks
1. Update the expectation so it derives the expected policy version from the same production function the pipeline uses (see `work-order-22-report.md` section 2 and `modules/hadoop/src/main/scala/scholarchain/hadoop/RunIdentity.scala` / `HadoopPipeline.scala`; the composition is `scholarchain.core.PolicyVersion.compose` over the configured base and the entity-resolution and hadoop code versions). Never a hard-coded string. If the production function is not reachable from `tests/**` without duplicating its inputs, stop and report BLOCKED-ON with owner hadoop-engineer and what accessor you need.
2. Check every other adversarial suite (and any file under `tests/**`) for the same stale assumption: a hard-coded "hadoop-v1" policy version, a hard-coded run ID, `pair-observation-v1`, `source-envelope-v1`, old J04 key shapes, or DBLP `venueType` "article"/"inproceedings". Fix them the same way. Leave assertions about the configured base value (`hadoop.policy-version`) alone where that is what is tested.
3. Run each adversarial suite you changed, one per command, plus `GiantTeamAdversarialSuite` and `TestSourceHygieneSuite`, and `sbt -batch adversarialTests/Test/scalafmtCheck`. Read JUnit XML reports with the Read tool if console output is too large.

## Report
Your report contract, with exact counts per suite run and each line changed.
