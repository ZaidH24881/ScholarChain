# Phase 9: diagnosis of the first --execute run (orchestrator, 2026-11-18)

Human report: `BENCHMARK mode=execute ... provider_calls=23 ... actual_usd=0`. All 23 questions abstained. Log: `human-execute-output.txt`.

## Evidence
- **Report.** `target/phase9-bench/audit-exec/benchmark-reports/benchmark-execute-1795044960752.json` (read with Read).
  - Every question has `"abstention": "MODEL_UNAVAILABLE"`. The string appears 46 times, which is 23 questions × 2.
  - `embeddingCalls: 0`, `actualUsd: "0"`, `elapsedMs: 34119`.
- **q01 audit record.** `.../query-audit/.../sha256-6590f0a4...json.obj`, read with `python3 -m json.tool`, base64 body decoded by inspection.
  - `"llmCalls": [{"stage": "planner", "attempt": 1, "outcome": "provider error 401: authentication_error", "inputTokens": null, ..., "costUsd": "0", "latencyMs": 378}]`
  - Abstention: "The language model is unavailable (provider error 401: authentication_error)."
- **Records not read.** The tally of the other 22 audit records was refused, verbatim: `Blocked: Executing '$f' is denied: it cannot be resolved to a literal repository path.` It was not retried (control rule 12). One planner call per question (23 calls, 0 retries, as 401 is classified Final) and the uniform MODEL_UNAVAILABLE in the report are consistent with the same 401 on every question.
- **Request body.** `modules/rag/src/main/scala/scholarchain/rag/runtime/Llm.scala:80-88` (`MessagesCodec.anthropicBody`) sends only `model`, `max_tokens`, `system`, `messages`. The Bedrock body (:91-99) sends only `anthropic_version`, `max_tokens`, `system`, `messages`. A search of `modules/rag/src` and `prompts` finds no `temperature`, `top_p`, or `top_k`. The only hit is the comment at :79.
- **Headers** (:155-160): `x-api-key`, `anthropic-version: 2023-06-01`, `content-type`, `accept`. Endpoint `https://api.anthropic.com/v1/messages` (conf :187).

## Diagnosis
- **Cause.** The API rejected the credentials. HTTP 401 `authentication_error` means the `x-api-key` value was not accepted. The request body was never judged: a sampling-parameter rejection would be HTTP 400 `invalid_request_error`.
- **The temperature/top_p/top_k hypothesis is ruled out.** The code does not send them, and the error class is wrong for it.
- **Likely causes (orchestrator did not inspect the key; keys are human-only):**
  1. The literal placeholder from `human-benchmark-run-prompt.md` (`export ANTHROPIC_API_KEY=...`) was run unchanged. The value "..." passes the non-blank check and is sent.
  2. The key is revoked, expired, or from a different workspace.
  3. The value includes stray characters, for example surrounding quotes copied in. Whitespace is trimmed (`Secrets.scala:29`); quotes are not.
- **Cost.** No cost was incurred (`costUsd` 0, no usage). Voyage was never called, because the planner fails first.

## Code defect found
None in the request. The run did make 22 avoidable calls: a Final 401 or 403 abstains one question, and the benchmark carries on with the next. It should stop the run on the first authentication failure.

## Proposed minimal fix (for rag-engineer; not yet routed)
1. **Fail fast on authentication.** In the benchmark loop, or in `BudgetedLlm`, treat `LlmFailure.Final(401 | 403, _)` as run-fatal. Stop with `BENCHMARK ... aborted=authentication_error provider_calls=1` and a message telling the human to check `ANTHROPIC_API_KEY`, naming the variable and never its value.
2. **Optional hardening.** Refuse an obviously placeholder key (`...`, `CHANGE_ME`) in `ApiKey.fromEnv` before any call.

## Proposed no-key tests (RuntimeLlmSuite)
- **(a) Request-body allowlist.** Assert that `ujson.read(MessagesCodec.anthropicBody(id, req)).obj.keySet == Set("model", "max_tokens", "system", "messages")`, and the same for `bedrockBody` with `anthropic_version`. Assert that `temperature`, `top_p`, and `top_k` are absent. This pins the Haiku 5.5 constraint. It would fail the moment anyone adds a sampling parameter, so a 400 from that cause cannot reach a paid run.
- **(b) Auth fail-fast.** Run the benchmark execute path over a stub transport that answers HTTP 401 `{"type":"error","error":{"type":"authentication_error"}}`. Assert exactly 1 transport call, an aborted run, and that the abort text names `ANTHROPIC_API_KEY`. The current code makes 23 calls, so this test would have failed against it.

Existing coverage: RuntimeLlmSuite.scala:70 already checks that 401 maps to `Final(401, "authentication_error")`. Nothing pins the body keys, and nothing stops the run after a 401.
