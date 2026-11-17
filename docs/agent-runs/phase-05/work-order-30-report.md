# Phase 5, work order 30: report record (orchestrator)

- **Agent:** `domain-engineer` (re-issue of work order 27)
- **Agent status:** `BLOCKED-ON` (owner: orchestrator).
- **Refusals:** none.

## Narrow checks (agent-reported, after the last edit)

| Check | Result |
|---|---|
| `core/test` | 416 passed, 0 failed |
| `hadoop/test` | 118 passed, 0 failed |
| `entityResolution/test` | 202 passed, 0 failed |
| `scalafmtCheckAll` | success |

## Change

### New types

- `EntityResolutionConfig.adjudication: AdjudicationConfig = AdjudicationConfig.Disabled`. This is the documented exception from rulings-13 item 3.
- `AdjudicationProvider`, with three cases: `Disabled`, `Bedrock(region)`, and `Anthropic(apiKeyEnv)`.
- `AdjudicationBudget(inputUsdPerMtok, outputUsdPerMtok, maxRunUsd, maxOutputTokens)`, with a pure `callCostUsd`.

### New keys

| Key | Default | Environment binding | Rule |
|---|---|---|---|
| `entity-resolution.adjudication-provider` | `none` | `SCHOLARCHAIN_ER_ADJUDICATION_PROVIDER` | `none`, `bedrock`, or `anthropic`. `llm-max-calls > 0` with `none` is rejected. |
| `entity-resolution.anthropic.api-key-env` | `ANTHROPIC_API_KEY` | `SCHOLARCHAIN_ER_ANTHROPIC_API_KEY_ENV` | Must match `[A-Z_][A-Z0-9_]*`. Holds the variable's name only. The value is never read. |
| `entity-resolution.bedrock.region` | none | `SCHOLARCHAIN_ER_BEDROCK_REGION` | Required for Bedrock. |
| `entity-resolution.cost.input-usd-per-mtok` | none | `SCHOLARCHAIN_ER_COST_INPUT_USD_PER_MTOK` | Strict decimal, between 0 and 1000. |
| `entity-resolution.cost.output-usd-per-mtok` | none | `SCHOLARCHAIN_ER_COST_OUTPUT_USD_PER_MTOK` | Strict decimal, between 0 and 1000. |
| `entity-resolution.cost.max-run-usd` | none | `SCHOLARCHAIN_ER_COST_MAX_RUN_USD` | Greater than 0 and at most 25. |
| `entity-resolution.cost.max-output-tokens` | none | `SCHOLARCHAIN_ER_COST_MAX_OUTPUT_TOKENS` | Whole number, from 1 to 4096. |

- **Cost keys:** all four are required when `llm-max-calls > 0`. They must be set together; a partial set is rejected.
- **Max output tokens:** the key name differs from the suggestion in the work order (`cost.max-output-tokens` rather than `adjudication-max-output-tokens`).
- **Base URL:** no `base-url` key was added.

### Tests

- New `AdjudicationConfigSuite` with 25 tests. A sentinel test checks that a planted key value never appears in the config, `toString`, or errors.
- `EntityResolutionConfigSuite` fixtures now supply the provider and cost keys. Their assertions are unchanged.

## Deviation: possible read of `gold/` (recorded for the human)

- **Command:** `rg -F -n "LLM_MAX_CALLS" modules` (call 14).
- **Problem:** the search covered all of `modules/`, including `modules/entity-resolution/gold/`. That conflicts with rulings-12 item 2: no agent reads anything under `gold/` while the human labels.
- **Extent:**
  - The search was read-only and wrote nothing. It looked for a constant name that does not appear in TSV evidence.
  - The agent's next search (call 15) excluded `gold/` with a glob.
  - The search was not refused. The orchestrator found this in the COMMANDS RUN list.
- **Effect on the frozen files:** none. The files are unchanged, and `LabelJoin` will verify their checksums at join time.

## Other minor deviation

- `find ... -name *.scala` failed because zsh rejected the unmatched glob. That call did not run.
