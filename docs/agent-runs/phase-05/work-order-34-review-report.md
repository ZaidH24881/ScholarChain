# Phase 5, work order 34: review report record (orchestrator)

- **Agent:** `code-reviewer`
- **Status:** `COMPLETE`
- **Verdict:** **APPROVE.** Scope was work orders 26 and 28 to 31, plus the evaluations from work orders 32 and 33. The reviewer verified no critical or major findings. There are 12 minor findings.

## Safety verdict on the adjudication client

### Dry run: safe

- `Mode.DryRun` calls `AdjudicationRunner.dryRun` only.
- In that mode no SDK client is built, no key variable is read, and no network call is made.

### Real run: safe after the human security review, if these conditions hold

| | Condition | Linked finding |
|---|---|---|
| a | `ANTHROPIC_LOG` is unset in the shell that runs the job. The human also confirms whether the SDK hides the `x-api-key` header in its logs. | 6 |
| b | Both prices are non-zero and match the provider's published price list. | 2 |
| c | The first run uses a small `llm-max-calls`, and `max-run-usd` leaves headroom for one call's estimation error and for earlier spend. The budget applies per run, not cumulatively. | 1, 7 |
| d | `--out-dir` points to a new directory, and the key comes only through the variable named by `api-key-env`. | — |
| e | Bedrock only: confirm how `BedrockMantleBackend` resolves credentials, and its model-ID format. | — |

### Checked in the code

- **Key handling.** The key is read lazily on the first send, and is passed only to `AnthropicOkHttpClient.builder().apiKey`. Error messages carry the HTTP status or the exception class, never the exception message.
- **Hygiene tests.** Tests check for a sentinel key value.
- **Network limits.** Requests time out after 60 s, with 0 retries. No network path exists outside the SDK.
- **Disabled modes.** With provider `none`, or calls ≤ 0, no adjudicator is built.
- **Cost controls.**
  - The call limit sits in the wrapper. Cache hits do not count against it.
  - The run refuses to start if the estimate is over budget.
  - Each call is admitted only within the budget (spent + reserved + worst case).
  - A timeout is charged at worst case. An HTTP error status is not billed.
  - `max-run-usd` must be in the range (0, 25].
- **Schema.** It is strict. Any invalid, truncated, or refused response, error, or reached limit results in abstain. IDs come from the candidate.
- **Cache key.** It covers input, prompt, model, and policy.

## Minor findings

| # | Owner | Finding |
|---|---|---|
| 1 | entity-resolution-engineer | The bytes/2+32 input estimate is not a guaranteed upper bound for unusual Unicode. Overrun is limited to one call's error, so the budget is "cap + one call's estimation error". Document this or add headroom. |
| 2 | domain-engineer | Prices of 0 are accepted, which makes the budget non-binding. Require prices > 0 when calls > 0. |
| 3 | entity-resolution-engineer | Invalid or truncated replies are cached, and the cache key omits `max-output-tokens`, so such pairs are never retried. The doc comment is misleading. |
| 4 | entity-resolution-engineer | A cache hit is recorded exactly like a fresh call, and the cache file carries no checksum or provenance. |
| 5 | entity-resolution-engineer | No test covers `SdkTransports` (retries, timeout, billable mapping). |
| 6 | entity-resolution-engineer (guard); human (SDK check) | No guard against `ANTHROPIC_LOG` logging. Refuse `--execute` while it is set. |
| 7 | entity-resolution-engineer | Outputs are written only at the end, so a crash loses paid replies. `max-run-usd` applies per run, not to the project total. |
| 8 | entity-resolution-engineer | With the key unset, the run still uses up the call slots and writes outputs. It should fail fast instead. |
| 9 | build-engineer | Latent Jackson conflict. It must be fixed before any cross-module SparkSession test. |
| 10 | entity-resolution-engineer | The freeze marker name is hard-coded to v4. |
| 11 | orchestrator | The bias note left out the kept calibration row. **Fixed:** an addendum was added to `work-order-33-report.md`. |
| 12 | entity-resolution-engineer | The file name `AdjudicateMain.scala` does not match the object `AdjudicationRunner`. |

## Verified reporting

The figures in work orders 32 and 33 were recomputed and match: recall 0.9982 and 0.2005, F1 0.3341, coverage 0.7464, the unweighted counts, and the coverage totals.

The 175 vs 200 citation is accurate as public channel guidance.

## Reviewer risks

- **Prompt injection.** The prompt injection could push the model to a valid accept. Mitigations: the untrusted-data rule, escaping, and the strict schema. Keep the first run small and review its accepts.
- **Unverified SDK behaviour.** The following were not checked against a live service:
  - that the SDK has no temperature setter;
  - Bedrock credential resolution and model-ID format.
