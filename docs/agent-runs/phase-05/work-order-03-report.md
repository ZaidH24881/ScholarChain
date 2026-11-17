# Phase 5, work order 03: report record (orchestrator)

Agent: `domain-engineer`
Agent status: `BLOCKED-ON` (owner: orchestrator; the full sbt check is pending), as rulings-02 item 1 requires.

## Root cause (agent-reported)

- Typesafe Config collapses whole-valued decimal literals in a file, such as `1.0` and `1e3`, into `ConfigInt` or `ConfigLong`. Only the original text is kept.
- `unwrapped` therefore returned `Integer(1)` for `1.0`, and `Reader.wholeInt` accepted it in both loaders.
- `render` prints the unwrapped value, so it does not help. `Config.getString` returns the original text, so it does.

## Fix

- `Reader.wholeInt` reads `c.getString(path)` for the NUMBER and STRING types only, and rejects every other type.
- The text must match `^-?[0-9]+$` and fit in an Int.
- Side effect: `+7` is now rejected.

## Files modified

- `modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala`
- `modules/core/src/test/scala/scholarchain/core/config/EntityResolutionConfigSuite.scala`
  - The failing test was kept and widened.
  - New tests: `1.0` in a file is rejected by the section loader, `1.0` in a file is rejected by the full loader, and whole-number literals still load.

## Narrow results (agent-reported)

- Before the fix, `core/testOnly EntityResolutionConfigSuite`: 3 failures, as expected.
- After the fix, `core/test`: 373 passed, 0 failed.
- `scalafmtCheckAll`: success.

## Process note

- The agent ran `pgrep -fl sbt` to check that no sbt process was running.
- That command is outside the allowed read-only set (`ls`, `find`, `rg -F`).
- It is read-only and the intent was compliant, but it is recorded here as a deviation.

## Orchestrator gate

The full `sbt check` ran as background task `basdihve0`, with exit code 0.

Test results:

| Project | Passed | Failed |
|---|---|---|
| entityResolution | 101 | 0 |
| core | 373 | 0 |
| hadoop | 106 | 0 |
| adversarial | 45 | 0 |
| contracts | 4 | 0 |

The run ended with `[success] Total time: 694 s (0:11:34.0), completed Nov 16, 2026, 1:13:44 AM`.

Test currency: `.claude/.last-test-run` was written at 2026-11-16 01:13:44. That is newer than every file changed by work orders 02 and 03. The newest of those is `ConfigLoader.scala`, at 01:01:03.

Verdict: work orders 02 and 03 are accepted on the test gate. Code review is still pending.
