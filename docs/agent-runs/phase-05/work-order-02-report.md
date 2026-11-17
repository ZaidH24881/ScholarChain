# Phase 5, work order 02: report record (orchestrator)

Agent: `domain-engineer`
Agent status: `BLOCKED-ON`. The agent had not seen `sbt check` pass. A guard refusal on the `==> X` pattern in `rg -F` matched known limitation 1. The agent then stalled with no progress for 600 s and was terminated by the harness.
Orchestrator verdict: **FAILED** (control rule 11; the test fails, and the marker is stale).

## Files changed by the agent

- created `modules/core/src/test/scala/scholarchain/core/config/EntityResolutionConfigSuite.scala`
- modified `modules/core/src/main/scala/scholarchain/core/config/ScholarChainConfig.scala`
- modified `modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala`
- modified `modules/core/src/main/resources/scholarchain-reference.conf`
- modified `modules/core/src/test/resources/scholarchain-no-hadoop.conf`
- modified `modules/core/src/test/scala/scholarchain/core/config/ConfigLoaderSuite.scala`

## Test currency

- `.claude/.last-test-run` is from 2026-11-15 23:31:56. The changed files are from 2026-11-16 00:23 to 00:24. The marker is stale.
- The orchestrator ran `sbt -batch check` in the foreground. It exceeded the 600 s tool limit, was moved to the background (task `byrmwm7iv`), and ended with exit 143 (SIGTERM). The agent's earlier background run (`brasld84z`) may have been running at the same time.
- Output lines 50 to 85 of the orchestrator's run show:
  - entityResolution: `Passed: Total 101, Failed 0`
  - core: `Failed: Total 370, Failed 1, Errors 0, Passed 369`
  - The failing test is `EntityResolutionConfigSuite`, "llm-max-calls: non-integer values are rejected, not truncated", at `EntityResolutionConfigSuite.scala:48`, with "expected configuration errors" (via `bothReject`, line 58, called from line 102). One of the non-integer inputs was accepted by at least one loader path. The agent had flagged a risk that file-level `1.0` might be accepted.

## Structural issue

A full `sbt check` takes longer than the 600 s foreground tool limit, mostly because of the Hadoop suites. So neither an agent nor the orchestrator can see `sbt check` finish in one foreground call. The harness moves the call to the background, which the standing instruction forbids. This needs a human ruling before the repair is re-run.

## Agent-reported design (not yet verified)

- `entity-resolution.llm-max-calls`:
  - default `0`, environment variable `SCHOLARCHAIN_ER_LLM_MAX_CALLS`;
  - whole number in [0, 10000].
- `entity-resolution.adjudication-model-id`:
  - optional, environment variable `SCHOLARCHAIN_ER_ADJUDICATION_MODEL_ID`;
  - required when `llm-max-calls > 0`;
  - `CHANGE_ME`, blank, and values with whitespace are rejected.
- There is no prompt-version key (rulings-01 item 2).
- `ConfigLoader.loadEntityResolution(env)` and `(env, defaultsResource)` read only the `config-version` and `entity-resolution` sections.
- Enforced ordering: `0 <= reject < llm-band-min <= llm-band-max <= accept <= 1`. The `reject < llm-band-min` comparison changed from `<=` to strict `<`.
- `EntityResolutionConfig.scoreBand` uses the rulings-01 boundaries.
