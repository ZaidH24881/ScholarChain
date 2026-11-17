# Phase 5, work order 02: entity-resolution configuration contract

Owner: `domain-engineer`
Issued by: orchestrator, 2026-11-16
Territory: `modules/core/**` only. Anything else is returned as `BLOCKED-ON` with the owner.

## Standing instructions (human, Phase 5, rulings-01 item 4)

- **Reading and searching:** use the Read tool, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple patterns). No pipes and no redirects. Grep and Glob are unavailable in this session.
- **sbt:** run it bare, in the foreground, with the maximum timeout (600000 ms). No pipes, no redirects, never in the background.
- **Refusals:** on any refusal by a hook, a permission rule, or the classifier, stop and report `STATUS: BLOCKED-ON` with the verbatim refusal (control rule 12). Do not retry in another form.
- **No secrets, no commits:** do not read `.env*`, credentials, or secret stores. Do not commit.

## Background

`docs/agent-runs/phase-05/work-order-01-report.md`, section "Dependencies found": entity resolution needs configuration that `core` does not yet provide. The current contract is in `modules/core/src/main/scala/scholarchain/core/config/ScholarChainConfig.scala`, `ConfigLoader.scala`, and `modules/core/src/main/resources/scholarchain-reference.conf`. Its current values are `policy-version = "er-v1"`, accept 0.93, reject 0.35, and LLM band [0.65, 0.93].

## Required changes

1. **LLM call limit.** Add a bounded maximum number of LLM adjudication calls per run to the entity-resolution configuration, for example `entity-resolution.llm-max-calls`. It must be a non-negative integer with a documented safe default and an environment binding that follows the existing convention. Validation rejects negative or non-integer values.
2. **Adjudication model ID.** Add the model ID for adjudication, for example `entity-resolution.adjudication-model-id` or a new entry beside the existing model IDs in `ModelsConfig`. Choose the place that fits the existing contract and justify it. It must come from configuration, with an environment binding, and it must not be a secret. Add a matching adjudication prompt-version key only if it fits the contract. If you add it, document it.
3. **Load the entity-resolution settings without cloud keys.** Add a loader entry point that returns the entity-resolution section alone. It must not require bucket, endpoint, or cloud model keys, so local queue generation and evaluation can run. It applies the same validation as the full loader for the keys it does read. The full `ConfigLoader.load` behavior stays unchanged for existing callers.
4. **Validate the ratified boundary semantics** (rulings-01 item 1) in the contract:
   - `0 <= reject < llmBandMin <= llmBandMax <= accept <= 1`, or document the exact ordering the contract enforces;
   - a score of exactly `accept` is accepted;
   - the effective LLM band is `[llmBandMin, min(llmBandMax, accept))`;
   - a score of exactly `reject` is unresolved.

   If the contract exposes a classification helper, it must implement these semantics. Otherwise document them in the contract's scaladoc, and add a helper only if one fits the contract. Matching logic itself belongs to `entity-resolution-engineer`; do not implement scoring.
5. **Keep it compatible.** Keep source compatibility for `modules/hadoop` and `modules/entity-resolution` callers of the current config types. If a break is unavoidable, stop and report it as a risk. Do not edit those modules.
6. **Contract tests.** Every new key needs a default test, an override test (config and environment), and a rejection test for invalid values. The section loader needs a test that it succeeds with no cloud keys present, and that the full loader still fails without them. Test each boundary semantic from item 4 at its exact boundary values. Each test must fail without the change.

## Done criteria

- `sbt check` passes after your last source change, and you saw the passing output. Then stop.
- Report in your role's report contract. Include the new keys, their defaults and environment bindings, the loader entry point signature, and the enforced threshold ordering. `COMMANDS RUN` lists every tool call.
