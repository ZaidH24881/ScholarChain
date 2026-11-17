# Phase 5, work order 06: report record (orchestrator)

- **Agent:** `hadoop-engineer`
- **Agent status:** `BLOCKED-ON` (owner: orchestrator, full sbt check pending)

## Change

- `LocalRepo.scala` (test sources only):
  - New constant `CompletionPollIntervalMs = 50`.
  - `localConf` now sets `Job.COMPLETION_POLL_INTERVAL_KEY` to that constant.
- New `LocalRepoConfSuite.scala` with 3 tests. They check:
  - the key and its value of 50;
  - that `Job.getCompletionPollInterval` returns 50;
  - that the value differs from the default of 5000;
  - that the framework and filesystem settings are kept.
- Production code, EMR configuration, assertions, and fixtures are unchanged.
- Configuration routing audit: every job in the test sources gets its configuration from `LocalRepo.localConf`.

## Narrow results (agent-reported)

| Run | Tests | Total time |
|---|---|---|
| `hadoop/test` before | 106 of 106 passed | 273 s |
| `hadoop/test` after | 109 of 109 passed | 56 s |

Formatting check (`scalafmtCheckAll`): success.

| Suite | Before (s) | After (s) |
|---|---|---|
| PipelineIntegrationSuite | 166.7 | 28.0 |
| OutcomeAccountingSuite | 46.9 | 4.0 |
| DblpCommentSuite | 41.7 | 3.9 |
| StreamingBlockHeapSuite | 15.2 | 15.0 (bound by the fixture and heap) |

## Process incidents (for human and factory-engineer)

1. **Baseline run backgrounded and polled.**
   - The agent's baseline `hadoop/test` went past the 180 s foreground limit, and the harness moved it to the background.
   - The agent then searched the output file repeatedly (calls 18 to 26). That breaks the "no background, no polling" standing instruction.
   - The outcome was harmless, but the instruction was broken.
2. **Stop hook started extra sbt runs.**
   - Each time the agent ended a turn while the baseline was still running, the SubagentStop hook (`verify-tests-ran.sh`) started `sbt check` by itself, because the agent's edits were stale.
   - So two sbt processes ran at once, which breaks rulings-02 item 1. The agent says each hook run failed within 1 to 2 s at `hadoop/Test/scalafmtCheck`, before compiling.
   - Root cause: the hook's automatic `sbt check` does not know about the one-sbt-at-a-time rule.
   - This is a control-plane carry-over for factory-engineer.
3. **Mitigation for later work orders.** Work orders no longer ask for a "before" narrow run when a recorded baseline exists. Only narrow runs expected to finish well within the limit are used.
