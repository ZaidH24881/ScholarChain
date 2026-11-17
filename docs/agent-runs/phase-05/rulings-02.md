# Phase 5 rulings 02 (human, after work order 02; recorded by orchestrator)

1. **Option 1, with conditions.**
   - Agents use only narrow sbt tasks (for example `core/test`, `entityResolution/test`). Each must fit within the tool time limit. Agents report the narrow result as `BLOCKED-ON` pending the full check, never as `COMPLETE`.
   - Only the orchestrator runs the full `sbt check`. It lets the run go to the background and waits for the completion notice, without polling. It accepts work only when the output shows `[success]` and `.claude/.last-test-run` is newer than every changed file.
   - Never run two sbt processes at once. That includes narrow tasks while a full check is running.
2. **Hold.** The human is running a timed full `sbt check` in their own terminal (output: `docs/agent-runs/phase-05/human-sbt-check-wo02.txt`). No sbt starts until the human reports it has finished.
3. **After the hold, in order.**
   - (a) A repair work order to `domain-engineer` for the `EntityResolutionConfigSuite` failure. Both loaders must reject a non-integer `llm-max-calls`, including `1.0` in a config file.
   - (b) A work order to `build-engineer` to measure per-suite test times from the existing test reports and propose how to get the full `sbt check` under 5 minutes. No test may be removed or weakened. Candidate levers: parallel forks across projects, test JVM heap, right-sizing oversized fixtures.
   - Report the proposal and stop for a human ruling.
4. Do not commit.
