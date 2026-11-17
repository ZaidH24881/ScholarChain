 The dry run worked: 61 frozen-queue pairs are eligible for adjudication, and 60
  calls would cost at most $0.041 against your $1.00 budget. The pre-run hardening
  and full check both passed first. I've stopped here for your security review.

  Dry-run result (your rulings-17 settings, scoped to the frozen v4 queue; it read
  no key, built no client and made no network call):
                                          
  ┌─────────────────────────────────────┬─────────────────────────────────────┐
  │                                     │                                     │
  ├─────────────────────────────────────┼─────────────────────────────────────┤
  │ Eligible pairs in the frozen queue  │ 61                                  │
  │ (both splits)                       │                                     │
  ├─────────────────────────────────────┼─────────────────────────────────────┤
  │ Eligible pairs in the whole slice   │ 14,585                              │
  │ run                                 │                                     │
  ├─────────────────────────────────────┼─────────────────────────────────────┤
  │ Planned calls                       │ 60 (capped by llm-max-calls)        │
  ├─────────────────────────────────────┼─────────────────────────────────────┤
  │ Worst-case cost per call            │ $0.0006758 (1,638 input + 1,024     │
  │                                     │ output tokens)                      │
  ├─────────────────────────────────────┼─────────────────────────────────────┤
  │ Worst-case total                    │ $0.0405                             │
  ├─────────────────────────────────────┼─────────────────────────────────────┤
  │ Budget                              │ $1.00; within budget                │
  └─────────────────────────────────────┴─────────────────────────────────────┘

  With the limit at 60, one in-scope pair goes unscored and is marked
  LLM_CALL_LIMIT_REACHED. Setting llm-max-calls=61 covers all of them for a worst
  case of about $0.041.

  Hardening that's now in place:
  - Prices: both must be above 0 whenever calls are enabled.
  - Before --execute: the run refuses to start if ANTHROPIC_LOG is set or the key
    variable is missing or blank. This check happens before any directory is
    created or any client is built. It only checks that the key variable exists;
    it never reads the key.
  - Cache: only complete, schema-valid replies are cached. A reply truncated at
    max_tokens is marked LLM_INCOMPLETE_REPLY and still billed. Cache hits are
    marked LLM_CACHE_HIT.
  - --queue: reads only the pair_id and candidate_id columns of the unlabeled full
    queue. It refuses labeled copies, joined files and any file whose label or
    notes cells are filled in. Only candidate IDs reach the adjudication code, so
    your labels can't get into a prompt.
  - Full check: run alone, it passed with core 420, entity-resolution 242, hadoop
    118, adversarial 47 and contracts 4.

  For your security review:
  1. Confirm whether Anthropic Java SDK 3.4.0 masks the x-api-key header when
     request logging is on. The code refuses to run with ANTHROPIC_LOG set either
     way.
  2. Confirm that AnthropicOkHttpClient.builder() (without fromEnv()) reads no
     base-URL or other environment variable.
  3. Prompt injection: the source text in prompts is untrusted. Defenses are the
     prompt's untrusted-data rule, escaping, and a strict schema that only allows
     known IDs. Plan to review the accepts from this first run.
  4. Carry-overs that touch the real run:
     - The token estimate can overrun by up to one call's error (finding 1).
     - Results are written only at the end, so a crash loses replies already paid
       for (finding 7).
     - The $1.00 budget is per run, not cumulative.
     
  Running it after you approve. Set the key in your own shell, make sure
  ANTHROPIC_LOG is unset, then run:

  SCHOLARCHAIN_ER_ADJUDICATION_PROVIDER=anthropic 
  SCHOLARCHAIN_ER_ADJUDICATION_MODEL_ID=claude-haiku-5-5 
  SCHOLARCHAIN_ER_LLM_MAX_CALLS=61 SCHOLARCHAIN_ER_COST_INPUT_USD_PER_MTOK=0.10 
  SCHOLARCHAIN_ER_COST_OUTPUT_USD_PER_MTOK=0.50 
  SCHOLARCHAIN_ER_COST_MAX_OUTPUT_TOKENS=1024 
  SCHOLARCHAIN_ER_COST_MAX_RUN_USD=1.00 sbt -batch "entityResolution/runMain 
  scholarchain.entityresolution.review.AdjudicationMain --run-root <run root> 
  --execute --out-dir <new dir> --queue <abs 
  path>/modules/entity-resolution/gold/review-queue-v4.tsv"

  Use 60 instead of 61 if you want to keep your original limit. The key must not
  pass through any agent, so either you run this yourself, or you set the key in
  the environment Claude Code runs in and tell me to run it.

  Decisions for you:
  1. Is llm-max-calls 61, so all in-scope pairs are covered, or 60?
  2. Who runs --execute: you in your terminal (my recommendation, since the key
     never touches this session), or me after you've set the key in this session's
     environment?
  3. After the run: I join the decisions to your labels and score the
     LLM-adjudicated path on the test split. Then the phase-close factory-engineer
     batch.

  The record is in docs/agent-runs/phase-05/adjudication-dry-run-2026-11-17.md.
  Nothing has been committed.

  STATUS: BLOCKED-ON (owner: human; security review, then the --execute decision)


