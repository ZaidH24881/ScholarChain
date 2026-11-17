# Phase 5, work order 29: report record (orchestrator)

- **Agent:** `entity-resolution-engineer`
- **Agent status:** `BLOCKED-ON` (owner: orchestrator). There were no refusals.

## Narrow checks

All run after the agent's last edit:

| Check | Result |
|---|---|
| `entityResolution/test` | 222/222 passed |
| `hadoop/test` | 118/118 passed |
| `scalafmtCheckAll` | success |

## What was verified during the work

- **No network.** No test built an SDK client; all tests use fake transports.
- **No secrets.** No key value was read or printed. Environment access is through injected maps.
- **`gold/` untouched.**
- **No real call** and no `runMain` was run.

## Change

### Transport and client wrappers

- **Transport seam:** `ModelTransport`.
- **Model adjudicator:** `ModelAdjudicator`.
- **Call limit:** `LimitedAdjudicator`. It counts calls itself, a fresh one is created for each run, and cache hits are not counted.

### SDK transports (`SdkTransports`)

- The Anthropic transport uses `AnthropicOkHttpClient`, with the API key read at call time from the variable that `apiKeyEnv` names.
- The Bedrock transport uses `BedrockMantleBackend` with the configured region and the AWS default credential chain.
- Each request has a 60 s timeout and 0 retries. Both values are fixed in code.

### Cost model (`CostModel`, `er-adj-cost-v1`)

- Input tokens per call are estimated as ceil(UTF-8 bytes / 2) + 32.
- Cost per call is computed with `callCostUsd(maxInput, max-output-tokens)`.
- The run estimate is calls × per-call cost, where calls = min(uncached eligible pairs, `llm-max-calls`).

### Budget enforcement

- **Before the run:** if the estimate exceeds `max-run-usd`, the run refuses to start.
- **Before each call:** the call is admitted only if actual spend + reserved spend + this call's worst case ≤ `max-run-usd`. Otherwise the pair is marked `LLM_COST_BUDGET_REACHED`.
- **Actual cost** comes from the response `usage`. A timeout or exception is charged at worst case.

### Failure handling

All failures leave the pair UNRESOLVED; none becomes accept or reject. New reason codes:

- `LLM_CALL_LIMIT_REACHED`, which replaces `LLM_BUDGET_EXHAUSTED`
- `LLM_COST_BUDGET_REACHED`
- `LLM_REFUSED`
- `LLM_NO_REQUEST`

### Removed code

- The hard-coded `MaxOutputTokens = 256`.
- The old pure Bedrock InvokeModel code.

### Entry point

`review/AdjudicationMain.scala`. It sits in `review/` because the leakage guard bans adjudication code from referencing `review`.

- Dry run: `--run-root <root> --dry-run [--cache <json>]`. It prints `ADJUDICATION_DRY_RUN ... estimate_usd=... max_run_usd=... within_budget=...`. It builds no client and reads no key.
- Execute: `--execute --out-dir <dir>`. It writes `adjudication-summary.json` and refuses to overwrite existing output.

## Risks

1. **No temperature control.** SDK 3.4.0 has no `temperature` setter, so the provider's default applies. The cache makes reruns deterministic.
2. **SDK logging not checked.** The SDK's own logging (OkHttp, slf4j) was not exercised for secret hygiene. This belongs in the human security review.
3. **Execute mode never run.** Execute mode has not been run on real data.
4. **File name mismatch.** `adjudication/AdjudicateMain.scala` contains `object AdjudicationRunner`. A rename is recommended.
5. **Unverified assumptions:**
   - Bedrock credentials come from the default chain. Not verified live.
   - The token estimate of 2 bytes per token is conservative but not measured.
6. **Open from work order 28:** the latent Jackson split on the cross-module test classpaths.

## Human gate

Before any `--execute` run, the human must do a security review of the outbound network and key paths (rulings-12), then run the dry run and approve its cost.
