# Phase 5, work order 03: repair of the llm-max-calls integer validation

Owner: `domain-engineer` (fresh context)
Issued by: orchestrator, 2026-11-16
Territory: `modules/core/**` only.

## Standing instructions (rulings-01 item 4, rulings-02 item 1)

- **Reading and searching:** use the Read tool, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple patterns). No pipes and no redirects. Grep and Glob are unavailable.
  - Do not search for patterns that contain `>` or `==>`. They trigger the known guard false positive (limitation 1). Read the file instead.
- **sbt:** only narrow tasks, run bare in the foreground with timeout 600000. No pipes, no redirects, never in the background.
  - Use `sbt -batch core/test`, or `sbt -batch "core/testOnly scholarchain.core.config.*"` while iterating.
  - Run the formatter with `sbt -batch fmt`. Check formatting with `sbt -batch scalafmtCheckAll` if it is defined; otherwise use `core/scalafmtCheck` and `core/Test/scalafmtCheck`.
  - **Do not run the full `sbt check`.** Only the orchestrator runs it.
- **Refusals:** on any refusal, stop and report `STATUS: BLOCKED-ON` with the verbatim refusal. Do not retry in another form.
- Do not commit. Do not read credentials.

## Context

Work order 02 (`docs/agent-runs/phase-05/work-order-02-domain-engineer.md`) added the entity-resolution configuration contract. Its report record is `docs/agent-runs/phase-05/work-order-02-report.md`. Read both.

A full `sbt check` run by the orchestrator failed exactly one test:

```
==> X scholarchain.core.config.EntityResolutionConfigSuite.llm-max-calls: non-integer values are rejected, not truncated
munit.FailException: modules/core/src/test/scala/scholarchain/core/config/EntityResolutionConfigSuite.scala:48 expected configuration errors
  at EntityResolutionConfigSuite.sectionErrors (EntityResolutionConfigSuite.scala:48)
  at EntityResolutionConfigSuite.bothReject (EntityResolutionConfigSuite.scala:58)
  at EntityResolutionConfigSuite (line 102, inside the foreach at line 99)
core: Failed: Total 370, Failed 1, Errors 0, Passed 369
```

So at least one non-integer input was accepted by the section loader (`loadEntityResolution`).

## Required change

1. Both `ConfigLoader.load` and `ConfigLoader.loadEntityResolution` must reject every non-integer `llm-max-calls`. That includes `1.0`, `1.5`, and `1e3` in a config file and in the environment variable, plus strings, booleans, and lists. No input may be truncated or rounded. Find the root cause first, for example how Typesafe Config exposes a file value of `1.0` (number type and `unwrapped` class) compared with an environment string. State the root cause in your report.
2. Keep the test. Do not weaken, skip, or narrow it. If the test itself is wrong about an input, explain why with evidence and fix the test so it still fails without your change.
3. Add a separate test case for `1.0` in a config file under each loader, if none exists yet.
4. Confirm that the rest of work order 02's behavior is unchanged.

## Done criteria

- `sbt -batch core/test` passes after your last source change, you saw the passing output, and formatting passes.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`, never `COMPLETE` (rulings-02 item 1). Include the narrow test counts, the root cause, and the files changed. `COMMANDS RUN` lists every tool call.
