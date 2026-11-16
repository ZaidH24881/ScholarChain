# Phase 4 rulings 11 (human, on the GiantTeamAdversarialSuite failure; recorded by orchestrator)

1. **Diagnosis (human, from the JUnit report).** `GiantTeamAdversarialSuite.scala:101` expects policyVersion "hadoop-v1" (the config default), but the pipeline now emits the effective composite version "hadoop-v1+rbk-v2+rft-v2+scholarchain-hadoop-pipeline-v2+wbk-v2+wft-v2", which is the intended major 2 fix. The pipeline is correct; the test is stale.
2. **Repair.** test-engineer updates the expectation: derive the expected policy version from the same production function the pipeline uses, never a hard-coded string, and checks every other adversarial suite for the same stale assumption. Read, Grep, and Glob for reading and searching; Bash only for sbt, in the foreground with the maximum timeout; stop on any refusal.
3. **Orchestrator reading rule.** The orchestrator reads files and reports with the Read tool, never shell grep.
4. Then the orchestrator runs `sbt check` and the local bounded pipeline, then the scoped code-reviewer re-review. Do not commit.

Source: the human's message in session, 2026-11-15.
