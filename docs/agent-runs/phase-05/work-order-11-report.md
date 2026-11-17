# Phase 5, work order 11: report record (orchestrator)

Agent: `domain-engineer`
Agent status: `BLOCKED-ON`. The permission classifier refused `sbt -batch fmt`.

## Refusal (verbatim, classifier)

Command: `cd /Users/zaidhaidry/ScholarChain && sbt -batch fmt`

> Permission for this action was denied by the Claude Code auto mode classifier. Reason: [Destructive or Unwanted Actions]. ...

After the refusal, the agent stopped. It did not format the files by hand, which would have been a retry, and it did not run `core/test`.

The orchestrator also will not run `fmt`. Under control rule 12 and the harness rule against permission laundering, the human decides what happens next.

## State

`scalafmtCheckAll` fails on 3 core files only:

- `modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala`
- `modules/core/src/test/scala/scholarchain/core/config/StrictIntegerConfigSuite.scala` (new)
- `modules/core/src/test/scala/scholarchain/core/config/EntityResolutionConfigSuite.scala`

Also modified: `modules/core/src/test/scala/scholarchain/core/config/ConfigLoaderSuite.scala`.

Narrow test result: `core/testOnly scholarchain.core.config.*` passed 73 tests, 0 failed:

| Suite | Tests |
|---|---|
| ConfigLoaderSuite | 32 |
| EntityResolutionConfigSuite | 27 |
| StrictIntegerConfigSuite | 14 |

`core/test` has not been run.

The full `sbt check` was not run. It would fail at `scalafmtCheckAll`.

## Changes (agent-reported)

1. **Dead code.** The local `unit` helper was removed. A single private `ConfigValidation.unitInterval` now holds the rule.
2. **Messages.**
   - (a) A whole number that does not fit its type now produces "out of range: must be in [min, max], was n".
   - (b) A blank or `CHANGE_ME` value for a present `optStr` key is always rejected as an invalid placeholder, never treated as absent. The message never says "Missing required". This choice is documented.
3. **Model-ID guard.** `activeModelIdKeys` parses the conf with Typesafe Config and walks `entrySet`. A negative test shows that it catches keys nested in blocks that the old prefix check missed.
4. **Strict integers.**
   - `Reader.int` and `Reader.long` were removed. Every inventory key now uses the strict `wholeInt`, or the new `wholeLong` for `graph.bridge.random-seed`.
   - `intMap` is strict for `hadoop.reducers.*`.
   - `config-version` values `1.5`, `1.0`, and `1e0` are rejected by all three loaders.
   - Public types are unchanged.
   - The agent reports no gaps in the inventory.

## Risk

Deployed config files that write integers as `1.0` or `1e3` will now fail to load. Nothing has been deployed yet.

## Orchestrator gate (after the human's `sbt -batch fmt`, recorded in `human-sbt-fmt.txt`)

1. **Narrow check.** `sbt -batch scalafmtCheckAll core/test` reported `[success]`. Core: `Passed: Total 391, Failed 0`.
2. **Full check.** `sbt -batch check` ran in the foreground, as the only sbt process. It ended with `[success] Total time: 125 s (0:02:05.0), completed Nov 16, 2026, 1:53:51 AM`.

   | Project | Passed | Failed |
   |---|---|---|
   | entityResolution | 101 | 0 |
   | core | 391 | 0 |
   | hadoop | 109 | 0 |
   | adversarial | 47 | 0 |
   | contracts | 4 | 0 |

3. **Test marker.** `.claude/.last-test-run` is dated 01:53:51. That is newer than every changed file; the newest is `ConfigLoader.scala` at 01:50:58.

**Verdict:** accepted on the test gate. Code review of work order 11 is still pending.

## Observation

The PostToolUse hook `format-scala.sh` should format edited `.scala` files. It exits 0 without action when scalafmt is unavailable. That suggests no scalafmt CLI is on PATH, so formatting falls back to `sbt fmt`. This is noted for the factory-engineer phase-close batch.
