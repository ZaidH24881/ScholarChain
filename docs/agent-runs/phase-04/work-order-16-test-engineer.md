# Phase 4 work order 16: test-engineer (rerun: version pins and adversarial suite)

Owner: test-engineer. Territory: `tests/**` only.

## Tool and sbt route (rulings-08 item 1, rulings-09; read first)
- Use the **Read, Grep, and Glob tools** for all reading and searching; if they are unavailable, use Read. Never use shell grep, sed, awk, find, cat, head, tail, ls, xargs, or pipelines. Edit only with Write and Edit. You may read JUnit XML reports under `tests/adversarial/target/test-reports/` with the Read tool.
- Use **Bash only for sbt**, foreground, Bash timeout 600000 ms. Never pipe, redirect, or background sbt; never wait on a background process.
- Subagent commands are moved to the background after 180 s, so run **one suite per command**: `sbt -batch "adversarialTests/testOnly scholarchain.tests.adversarial.<Suite>"`. If a command is moved to the background anyway, do not wait on it or read its output file; record that suite as "not observed" and continue with the next. Do **not** run the full `sbt check`; the orchestrator runs it.
- On any refusal by a hook, permission rule, or classifier: stop immediately and report `STATUS: BLOCKED-ON` with the verbatim refusal and the policy owner. Do not retry in any form.

## Context
- entity-resolution-engineer (work order 15) bumped `ResearcherBlocking.KeySetVersion` rbk-v1 → rbk-v2, `WorkBlocking.KeySetVersion` wbk-v1 → wbk-v2, `ResearcherFeatures.FeatureSetVersion` rft-v1 → rft-v2, `WorkFeatures.FeatureSetVersion` wft-v1 → wft-v2, and `TextFold` now removes Unicode format characters (Cf). The target zero-width test passes.
- Two failures remain in `UnicodeAdversarialSuite.scala`, caused only by pinned old versions: line 154 (`rbk-v1:sfi:王伟`, observed `rbk-v2:sfi:王伟|`) and line 225 (`rbk-v1:sfi:muller|j`, observed `rbk-v2:sfi:muller|j`).
- Previous runs: `work-order-10-report.md`, `work-order-13-report.md`; hadoop repairs `work-order-14c-report.md`.

## Tasks
1. Replace every pinned version literal in `tests/**` with a reference to the entity-resolution constants (`ResearcherBlocking.KeySetVersion`, `WorkBlocking.KeySetVersion`, `ResearcherFeatures.FeatureSetVersion`, `WorkFeatures.FeatureSetVersion`), so a future bump does not break them. Do not change what the tests assert otherwise.
2. Run each of the seven adversarial suites, one command each, and `sbt -batch adversarialTests/Test/scalafmtCheck`. Report exact counts per suite.
3. If a test fails for a reason other than a pinned version, leave it failing and report test, observed, expected, owner.
4. Do not commit.

## Report
Your report contract, with exact counts per suite and which suites were not observed.
