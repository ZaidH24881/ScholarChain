# Phase 5, work order 27: adjudication-provider configuration contract (step b, part 1)

- **Owner:** `domain-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-16
- **Authority:** rulings-11 item 3, rulings-12
- **Territory:** `modules/core/**` only

## Background

The LLM adjudication workflow must actually run. Its client must be configurable between Amazon Bedrock and the Anthropic API. The Anthropic API is the approved fallback while the human's Bedrock quota is pending.

Rules for the API key:

- The key reaches the process only through an environment variable that the human sets in their own shell.
- No agent reads the key.
- The key never appears in the repository, logs, or reports.

Each run needs a hard call limit and a cost estimate. API costs count toward the $25 project cap.

What exists today (work orders 02, 11, and 20):

- `entity-resolution.llm-max-calls`: default 0, range [0, 10000].
- `entity-resolution.adjudication-model-id`: optional. Required when `llm-max-calls > 0`.

## Required changes

Add to `EntityResolutionConfig`. The key names below are suggestions; follow the existing naming and environment-binding conventions. Use strict integer and decimal readers.

1. **`entity-resolution.adjudication-provider`**
   - Values: `none`, `bedrock`, or `anthropic`. Default `none`.
   - Validation: `llm-max-calls > 0` requires a provider other than `none`. `none` requires `llm-max-calls = 0`.
2. **Anthropic API settings, required when the provider is `anthropic`**
   - `entity-resolution.anthropic.api-key-env`: the **name** of the environment variable that holds the key. Default `ANTHROPIC_API_KEY`.
     - The contract stores only the name, never the value.
     - The loader must never read, validate, log, or echo the value.
     - The value is read only at call time, by the adjudication client.
     - Reject names that do not look like an environment-variable name.
   - Optionally `entity-resolution.anthropic.base-url`. If you add it, give it a documented default, and treat it as configuration, not a secret.
3. **Bedrock settings, required when the provider is `bedrock`**
   - `entity-resolution.bedrock.region`: no default. Required for Bedrock. Validate the format loosely.
   - Credentials come from the standard AWS credential chain at call time. No credential keys exist in the configuration.
4. **Model ID**
   - Keep using `adjudication-model-id`. Bedrock and Anthropic model IDs differ (Bedrock uses an `anthropic.` prefix), and the human sets the right one for the chosen provider.
   - Do not hard-code any model ID.
5. **Cost-estimate inputs: all required when `llm-max-calls > 0`, with no packaged defaults.** The human enters prices from the provider's published price list.
   - `entity-resolution.cost.input-usd-per-mtok`: decimal, ≥ 0.
   - `entity-resolution.cost.output-usd-per-mtok`: decimal, ≥ 0.
   - `entity-resolution.cost.max-run-usd`: decimal, > 0, at most 25. This is a hard per-run budget, under the project cap.
   - `entity-resolution.adjudication-max-output-tokens`: whole number, bounded (for example [1, 4096]).
6. **Validation, applied by both loaders**
   - Required keys by provider.
   - Ranges.
   - No `CHANGE_ME` placeholders.
   - A configuration with `llm-max-calls > 0` must carry everything a client needs to compute a worst-case cost estimate before any call.
7. **Tests**
   - Defaults.
   - Overrides from configuration and from the environment.
   - Every rejection.
   - The key value is never read: a test sets the named environment variable to a sentinel and asserts that the loaded configuration, its `toString`, and every error message do not contain the sentinel.
   - `config-version` stays at 1 (additive keys).
8. **Documentation and compatibility**
   - Document the new keys in `scholarchain-reference.conf`. Every provider or cost key with no default is commented out.
   - Keep existing callers source-compatible: `modules/hadoop`, and `modules/entity-resolution` (its `PolicyFixtures` constructs `EntityResolutionConfig`). If a positional-constructor break is unavoidable, list every caller that breaks and its owner under RISKS. The next work order fixes the entity-resolution ones.

## Standing instructions

- **Reading and searching**
  - Use the Read tool, plus single read-only `ls`, `find`, or `rg -F` commands.
  - Patterns must never contain `(`, `)`, `>`, or `==>`.
  - One command per call: no `;`, no `&&`, no pipes, no redirects, no `cd`, no `sed`.
  - Do not read anything under `modules/entity-resolution/gold/`.
- **sbt**
  - Allowed: `sbt -batch core/test`, `sbt -batch hadoop/test`, `sbt -batch entityResolution/test` (only to check compatibility), and `sbt -batch scalafmtCheckAll`. Run them bare, in the foreground, with timeout 600000.
  - Not allowed: `sbt fmt`, and the full `sbt check`.
  - If sbt moves to the background, do not poll it; stop and report `BLOCKED-ON`.
- **Refusals:** on any refusal, stop and report `BLOCKED-ON` with the verbatim refusal. A transient "no verdict" is not a refusal; you may retry once, unchanged.
- **Secrets:** do not read `.env*`, credentials, or any environment variable that holds a secret.
- **Commits:** do not commit.

## Done criteria

- `core/test` and `scalafmtCheckAll` pass, along with `hadoop/test` and `entityResolution/test` if they are affected.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (build-engineer and entity-resolution-engineer work orders, then full sbt check)`.
- List the keys, defaults, environment bindings, and validation rules.
- `COMMANDS RUN` lists every tool call.
