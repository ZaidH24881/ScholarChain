# Phase 5, work order 29: configurable adjudication client (Bedrock or Anthropic API) with a call limit and a cost estimate (step b, part 3)

- **Owner:** `entity-resolution-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-16
- **Authority:** rulings-11 item 3, rulings-12
- **Territory:** `modules/entity-resolution/src/**` only

## Hard constraints

- **No real API call runs in this work order.** Rules:
  - Tests use a fake transport or stub and never open a network connection.
  - No test reads the API-key environment variable. The key variable is never set in tests.
  - Do not run any `runMain`.
- **Do not touch `modules/entity-resolution/gold/`.** The human is labelling. Do not read it, list it, search it, or write to it.
- **No agent reads the API key**, and the key never appears in source, test fixtures, logs, reports, or exception messages.
  - The client reads the key value only at call time, from the environment variable named by `entity-resolution.anthropic.api-key-env`.
  - The client passes the value straight to the SDK and never stores or prints it.
  - For Bedrock, credentials come from the standard AWS chain inside the SDK.

## Read first

- `docs/agent-runs/phase-05/rulings-11.md` (item 3) and `docs/agent-runs/phase-05/rulings-12.md`
- `docs/agent-runs/phase-05/work-order-27-domain-engineer.md` and its report `work-order-27-report.md`: the config contract
- `docs/agent-runs/phase-05/work-order-28-build-engineer.md` and its report `work-order-28-report.md`: the SDK and its versions
- `adjudication/*` under `src/`, and `AdjudicationSuite`

## Contract as built (work order 30 replaced work order 27)

Read `docs/agent-runs/phase-05/work-order-30-report.md`. Where it differs from the text below, it takes precedence. The relevant parts:

- **Configuration type.** `EntityResolutionConfig.adjudication: AdjudicationConfig`, which holds:
  - `provider: AdjudicationProvider`, one of `Disabled`, `Bedrock(region)`, or `Anthropic(apiKeyEnv)`;
  - `budget: Option[AdjudicationBudget]`.
- **Budget fields.** `AdjudicationBudget` carries `inputUsdPerMtok`, `outputUsdPerMtok`, `maxRunUsd`, and `maxOutputTokens`, plus `callCostUsd`.
- **Key name.** The output-token key is `entity-resolution.cost.max-output-tokens`, not `adjudication-max-output-tokens`.
- **No new keys.** There is no `base-url` key.
- **Cost check.** Use `AdjudicationBudget.callCostUsd` for the worst-case check before each call. Take the output tokens from `maxOutputTokens`.
- **Key value.** Read it only at call time, from the variable named by `Anthropic(apiKeyEnv)`.

Also read `docs/agent-runs/phase-05/rulings-13.md`. The search ban on `(`, `)`, `>`, and `==>` applies.

**Never search `modules/` as a whole.** Scope every search to `modules/entity-resolution/src` or `modules/core/src`. The `gold/` directory is off limits.

## Required changes

1. **Transports.** Add two implementations of the existing `Adjudicator` interface, or of a transport seam beneath it, using the official Anthropic Java SDK:
   - an Anthropic API client: `AnthropicOkHttpClient` built with the key from the configured environment-variable name;
   - a Bedrock client: `BedrockMantleBackend` with the configured region.

   Rules for both:
   - Write the SDK calls from the SDK's documented API. Do not guess names. If a name is unclear, write the code and let the compiler tell you.
   - The model ID and `max_tokens` come from configuration only (`adjudication-model-id`, `adjudication-max-output-tokens`). Hard-code no model ID.
   - Responses pass through the existing strict-schema validation. Any invalid response, refusal stop reason, or transport error becomes **abstain**. A failure never becomes accept or reject.
   - Never change source records, and never invent IDs. The existing rules apply.
2. **Hard call limit.**
   - A per-run counter is enforced before every call.
   - When the count reaches `llm-max-calls`, every remaining eligible pair abstains, with a distinct reason code such as `LLM_CALL_LIMIT_REACHED`.
   - The limit is counted in the client wrapper, not only at the caller.
   - Cache hits do not count toward the limit.
3. **Per-run cost estimate and hard budget.**
   - **Before any call**, compute a worst-case estimate:
     - calls = min(eligible pairs not in cache, `llm-max-calls`);
     - per-call cost = (input tokens × input price + `max-output-tokens` × output price) / 1,000,000;
     - estimate = calls × per-call cost.
     - Input tokens are estimated from the rendered prompt length. Use a documented, conservative ratio of characters to tokens.
   - **Refuse to start** if the estimate exceeds `cost.max-run-usd`.
   - **During the run**, accumulate the actual cost from the response `usage` (input and output tokens) and stop calling (abstain) once actual spend would exceed `max-run-usd`.
   - **Record** the estimate, the actual token counts, and the actual USD in the run's adjudication summary.
   - Provide a dry-run mode that prints the estimate and the eligible-pair count without calling. The human will use it to approve the cost.
4. **Wiring.** Select the provider from `adjudication-provider`:
   - `none` keeps the current deterministic stub or abstain behaviour;
   - `bedrock` or `anthropic` uses the matching client.

   The existing cache keyed by (input hash, prompt version, model version, policy version) stays the first lookup.
5. **Tests.** Use a fake transport or fake SDK seam only. No network.
   - The limit holds: N eligible pairs with limit K < N give K calls, then N−K pairs that abstain with `LLM_CALL_LIMIT_REACHED`.
   - A cache hit makes no call and does not count.
   - Cost:
     - the estimate is computed exactly for a fixture;
     - the run is refused when the estimate exceeds the cap;
     - the stop happens mid-run once actual spend reaches the cap.
   - Invalid JSON, a refusal, a timeout, and an error status all become abstain.
   - A cited ID outside the allowed IDs becomes abstain.
   - Provider selection matches the configuration.
   - Secret hygiene: a test sets the configured key variable name to point at a sentinel value through an injected environment map, not the real environment. It asserts the sentinel never appears in logs, exceptions, `toString`, the summary, or the cache.
   - Dry run makes no transport call.
6. **Update `PolicyFixtures`** and any other entity-resolution caller that work order 27 broke.

## Standing instructions

- **Reading and searching:** use the Read tool, plus single read-only `ls`, `find`, or `rg -F` commands, scoped to `modules/entity-resolution/src`, `modules/core/src`, or `docs/agent-runs/phase-05`.
  - Patterns must never contain `(`, `)`, `>`, or `==>`.
  - One command per call: no `;`, `&&`, pipes, redirects, `cd`, or `sed`.
- **sbt:** only `sbt -batch entityResolution/test`, `sbt -batch "entityResolution/testOnly ..."`, `sbt -batch hadoop/test`, and `sbt -batch scalafmtCheckAll`.
  - Run them bare, in the foreground, with timeout 600000.
  - No `sbt fmt`, no `runMain`, and no full `sbt check`.
  - If sbt moves to the background, stop and report `BLOCKED-ON`.
- **Refusals:** on any refusal, stop and report `BLOCKED-ON` with the verbatim refusal. A transient "no verdict" error is not a refusal; you may retry once, unchanged.
- **Secrets:** no `.env*`, no credentials, no reading of any secret environment variable.
- **Commits:** do not commit.

## Done criteria

- `entityResolution/test`, `hadoop/test`, and `scalafmtCheckAll` pass.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check, code review, and human security review before any real call)`.
- Include:
  - the dry-run command the human will use;
  - the cost formula;
  - the limit and budget behaviour.
- `COMMANDS RUN` lists every tool call.
