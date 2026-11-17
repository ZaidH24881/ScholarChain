# Phase 5, work order 05: review of work orders 02 and 03 (entity-resolution configuration contract)

Owner: `code-reviewer` (read-only; no writes, no Bash)
Issued by: orchestrator, 2026-11-16

## Scope

These are the files changed by `domain-engineer` in work orders 02 and 03. Everything else is unchanged since commit `9c8bd2d`.

- `modules/core/src/main/scala/scholarchain/core/config/ScholarChainConfig.scala`
- `modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala`
- `modules/core/src/main/resources/scholarchain-reference.conf`
- `modules/core/src/test/resources/scholarchain-no-hadoop.conf`
- `modules/core/src/test/scala/scholarchain/core/config/ConfigLoaderSuite.scala`
- `modules/core/src/test/scala/scholarchain/core/config/EntityResolutionConfigSuite.scala` (new)

Read these for context:

- `docs/agent-runs/phase-05/work-order-02-domain-engineer.md`
- `docs/agent-runs/phase-05/work-order-02-report.md`
- `docs/agent-runs/phase-05/work-order-03-domain-engineer.md`
- `docs/agent-runs/phase-05/work-order-03-report.md`
- `docs/agent-runs/phase-05/rulings-01.md` (item 1: the ratified boundary semantics)

There is no git diff tool available. Review the current file contents against the work orders. To see what existed before, compare with the callers in `modules/hadoop` and `modules/entity-resolution`.

## Test evidence (orchestrator-run, pasted per known limitation 9)

The orchestrator ran the full `sbt -batch check` as background task `basdihve0`. It exited with code 0.

```
[info] Passed: Total 101, Failed 0, Errors 0, Passed 101   (entityResolution)
[info] Passed: Total 373, Failed 0, Errors 0, Passed 373   (core)
[info] Passed: Total 106, Failed 0, Errors 0, Passed 106   (hadoop)
[info] Passed: Total 45, Failed 0, Errors 0, Passed 45     (adversarialTests)
[info] Passed: Total 4, Failed 0, Errors 0, Passed 4       (contractTests)
[success] Total time: 694 s (0:11:34.0), completed Nov 16, 2026, 1:13:44 AM
```

`.claude/.last-test-run` is dated 01:13:44. That is newer than every file in scope; the newest, `ConfigLoader.scala`, is dated 01:01:03.

Before the repair, the earlier full run failed exactly one test: "llm-max-calls: non-integer values are rejected, not truncated" (core: 370 total, 1 failed).

## Review focus

1. **Boundary semantics match rulings-01 item 1 exactly.**
   - Accept at `score >= accept`, so 0.93 is accepted.
   - The LLM band is `[llmBandMin, min(llmBandMax, accept))`.
   - `score < reject` rejects, so 0.35 is unresolved.
   - NaN and out-of-range scores are handled.
   - Check that the enforced ordering `0 <= reject < llm-band-min <= llm-band-max <= accept <= 1` is consistent with these semantics. Note that `reject < llm-band-min` became strict.
2. **`llm-max-calls`.**
   - Default 0, range [0, 10000].
   - `Reader.wholeInt` must reject every non-integer in both loaders: file literals `1.0`, `1e3`, `1.5`, and environment strings. Check this.
   - Check how robust the fix is, given that it relies on `Config.getString` returning the original literal text for collapsed numbers.
   - Check for any accepted input that is truncated or rounded.
   - `+7` is now rejected. Confirm that is acceptable.
3. **`adjudication-model-id`.**
   - It is placed in `EntityResolutionConfig`, not `ModelsConfig`.
   - It is required when `llm-max-calls > 0`, and `CHANGE_ME` or blank values are rejected.
   - It is not a secret. Look for any hardcoded model ID.
4. **`loadEntityResolution`.**
   - It truly needs no cloud keys.
   - It applies the same validation as `load`, through the shared `ConfigValidation.entityResolutionErrors`.
   - The behavior and signature of `load` are unchanged for existing callers.
   - Source compatibility for `modules/hadoop` and `modules/entity-resolution`.
5. **Tests.**
   - Each test fails without its change.
   - Boundary values are tested exactly.
   - The widened non-integer test was not weakened.
   - Look for assertions that only check for non-null or `Right`.
6. **Ownership and invariants.**
   - Only `modules/core/**` is touched.
   - No thresholds or model IDs are hardcoded outside configuration.
   - `core` gains no new dependencies (the imports `ConfigRenderOptions` and `ConfigValueType` come from Typesafe Config, which `core` already uses). Flag any unused import left over from the abandoned `render` approach.
   - No secrets.
   - `config-version` stays 1 while the validation got stricter. Assess whether that is acceptable.

Return `APPROVE` or `REQUEST_CHANGES` with verified findings, each with its severity and owning agent, in your role's report contract.
