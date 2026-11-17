code-reviewer approved work order 34, covering work orders 26 and 28–31 and both
  evaluations. It found no critical or major issues and 12 minor ones. The dry
  run is safe now. A real run is safe only after your security review and the
  conditions below.

  What the reviewer checked:
  - Dry run: builds no SDK client, reads no key and makes no network call.
  - Key handling: the key is read only on the first call and passed only to the
    SDK. Error messages give the HTTP status or exception class, never the
    exception text.
  - Network: a 60 s timeout and 0 retries, and no network path outside the SDK.
  - When the client never runs: with provider none or llm-max-calls = 0, no client
    exists at all.
  - Cost controls:
    - the call limit sits inside the client wrapper, and cache hits don't count;
    - the run refuses to start if the estimate is over budget;
    - each call is admitted only if it fits within the budget;
    - timeouts are charged at their worst-case cost;
    - max-run-usd must be above 0 and at most 25.
  - Responses and cache: the response schema is strict, every failure becomes
    abstain, and the cache key covers input, prompt, model and policy.
  - Evaluation: the reviewer recomputed the evaluation figures and they match.
    Your 175 vs 200 citation is accurate.
  - Bias note: the reviewer pointed out that it didn't mention the calibration row
    you kept. I've added that to work-order-33-report.md.

  Conditions for a real run. These are for your security review:
  1. ANTHROPIC_LOG must be unset in the shell that runs sbt. Please also confirm
     whether the SDK masks the x-api-key header when logging is on. Nothing in the
     code guards against this. 
  2. Both prices must be non-zero and match the provider's published price list. A
     price of 0 is currently accepted, which would make the budget meaningless.
  3. Keep the first run small. Leave headroom in max-run-usd: the estimate (about
     2 bytes per token plus 32) can overrun by up to one call's error. The budget
     also applies per run, not across all runs toward the $25 total.
  4. Use a new --out-dir, and pass the key only through the variable named by
     api-key-env.
  5. If you use Bedrock, check how BedrockMantleBackend finds credentials and
     which model-ID format it expects.

  Other minor findings:
  - Truncated or invalid replies are cached and never retried.
  - A cache hit is recorded exactly like a fresh call.
  - SdkTransports has no tests.
  - Results are written only at the end, so a crash loses replies already paid
    for.
  - A missing key doesn't stop the run early.
  - The freeze marker's name is hard-coded to v4.
  - The latent Jackson conflict.
  - AdjudicateMain.scala doesn't match the name of the object it contains.
  
  There's also a prompt-injection risk: hostile source text could push the model
  toward accepting a pair. Reviewing the accepts from a small first run covers
  this.

  Decisions for you:
  
  1. Pre-run hardening (my recommendation): one small work order before any real
     run.
     - It would require prices above 0 whenever calls are enabled.
     - It would refuse --execute when ANTHROPIC_LOG is set or the key variable is
       missing.
     - It would stop caching invalid or truncated replies, and mark cache hits in
       the decision.
     The other minors would carry over. Fix these now, or proceed with the
     conditions as written? 
  2. Dry-run settings: I need these from you before I can prepare the estimate:
     - Provider: anthropic (the fallback while your Bedrock quota is pending) or
       bedrock with a region.
     - Model ID: for example claude-sonnet-5-5, or a cheaper model. It's your
       choice.
     - llm-max-calls: about 13,700 researcher pairs fall in the LLM band, so a
       first test needs a low limit, such as 20–50. 
     - Prices: cost.input-usd-per-mtok and cost.output-usd-per-mtok, from the
       provider's price list.
     - cost.max-output-tokens: for example 512.
     - cost.max-run-usd: for example $2, which leaves headroom under the $25 cap.
     
     With these set through SCHOLARCHAIN_ER_*, the dry run prints eligible pairs,
     planned calls, the per-call cost and the total estimate. It reads no key.

  The record is in docs/agent-runs/phase-05/work-order-34-review-report.md. No
  agents or sbt are running, and nothing has been committed.

  STATUS: BLOCKED-ON (owner: human; the pre-run hardening decision and the dry-run
  settings)
