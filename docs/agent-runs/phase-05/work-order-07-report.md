# Phase 5, work order 07: report record (orchestrator)

- **Agent:** `test-engineer`
- **Agent status:** `BLOCKED-ON`, owner orchestrator (full sbt check pending)

## Change

- `AdversarialSupport.scala`: added the constant `Adv.CompletionPollIntervalMs = 50`. `localConf` sets `Job.COMPLETION_POLL_INTERVAL_KEY` before applying `extra`, so overrides still win.
- New `AdversarialLocalConfSuite.scala` with 2 tests, both real value checks:
  - the key, the constant, `conf.get`, and that `Job.getCompletionPollInterval` returns 50 rather than 5000;
  - that a `Job.getInstance(localConf(...))` keeps the interval, the framework setting, the filesystem setting, and an `extra` override.
- Routing confirmed: `tests/adversarial` has a single `new Configuration()`, inside `Adv.localConf`. `CommonNameBlockingAdversarialSuite` creates its job through `JobSupport.newJob(localConf(), ...)`, which copies that configuration.
- Unchanged: assertions, fixtures, production code.

## Narrow results (agent-reported)

| Run | Result | Time |
|---|---|---|
| `adversarialTests/test` | 47 of 47 passed | `Total time: 82 s` |
| `scalafmtCheckAll` | success | n/a |

- Baseline for comparison: 405.7 s, measured as suite time rather than sbt wall time.
- Formatting was fixed by hand with Edit. The agent did not run `sbt fmt`, to avoid rewriting files outside its territory.
- No sbt run went to the background, nothing was polled, and nothing was refused.
- DEBUG logging is still present, at about 60 MB of output per run. That is P3, owned by build-engineer.
