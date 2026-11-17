# Phase 5: work orders 35 and 36, full check, and adjudication dry run (orchestrator record, 2026-11-17)

## Work order 35 (`domain-engineer`)

- **Change:** when `llm-max-calls > 0`, both prices must be greater than 0. A value such as `0` or `0.00` is rejected by both loaders. The error names the key and the environment variable, and never echoes a value.
- **Unchanged:** at `llm-max-calls = 0`, a complete set of cost keys with a 0 price is still accepted. A partial set is still rejected.
- **Narrow checks:** `core/test` 420/420, `entityResolution/test` 227/227, `scalafmtCheckAll` passed.

## Work order 36 (`entity-resolution-engineer`)

1. **Environment check before `--execute`.** `--execute` refuses to start when either of these holds:
   - `ANTHROPIC_LOG` is set to a non-empty value. This applies to every provider.
   - The provider is `anthropic` and the variable named by `api-key-env` is unset or blank.

   The check only tests whether a variable is present and non-blank. It runs before any directory is created or any client is built. A dry run skips the check.
2. **Reply handling.**
   - Only replies with `end_turn` and a schema-valid body are cached.
   - A `max_tokens` stop, or any other non-normal stop reason, becomes `Incomplete` with reason `LLM_INCOMPLETE_REPLY`. It is billable and is never cached.
3. **Cache hits.** Each cache hit carries `LLM_CACHE_HIT`, and the summary counts them.
4. **`--queue` scope (`review/QueueScope`).**
   - It reads only the `pair_id` and `candidate_id` cells.
   - It refuses any of the following:
     - a file name containing "label" or "join";
     - a header that is not exactly the full-queue header;
     - ragged lines;
     - a non-empty label or notes cell;
     - duplicate or malformed IDs.
   - Only a set of candidate IDs passes into the adjudication code.
5. **Rename not done.** Renaming the file to `AdjudicationRunner.scala` was not done, because the agent cannot delete the old file. It stays a carry-over.
6. **Narrow checks:** `entityResolution/test` 242/242, `hadoop/test` 118/118, `scalafmtCheckAll` passed.

## Orchestrator full `sbt -batch check`

- Run alone. Both agents had already reported, and work order 36 had returned `BLOCKED-ON`.
- Results: core 420/0, entityResolution 242/0, hadoop 118/0, adversarial 47/0, contracts 4/0.
- `markTestRun` updated the marker.
- Work orders 35 and 36 are accepted on the test gate.

## Dry run (settings from rulings-17)

Command:

```
SCHOLARCHAIN_ER_ADJUDICATION_PROVIDER=anthropic SCHOLARCHAIN_ER_ADJUDICATION_MODEL_ID=claude-haiku-5-5 SCHOLARCHAIN_ER_LLM_MAX_CALLS=60 SCHOLARCHAIN_ER_COST_INPUT_USD_PER_MTOK=0.10 SCHOLARCHAIN_ER_COST_OUTPUT_USD_PER_MTOK=0.50 SCHOLARCHAIN_ER_COST_MAX_OUTPUT_TOKENS=1024 SCHOLARCHAIN_ER_COST_MAX_RUN_USD=1.00 sbt -batch "entityResolution/runMain scholarchain.entityresolution.review.AdjudicationMain --run-root /Users/zaidhaidry/ScholarChain/target/local-pipeline/run_id=run-725dd1e580431baee4b60d47c123bb71/dataset_snapshot=crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13 --dry-run --queue /Users/zaidhaidry/ScholarChain/modules/entity-resolution/gold/review-queue-v4.tsv"
```

Output (verbatim):

```
ADJUDICATION_DRY_RUN provider=anthropic model=claude-haiku-5-5 llm_max_calls=60 scope=queue:review-queue-v4.tsv in_scope_eligible=61 run_eligible=14585 eligible=61 cache_hits=0 no_request=0 uncached=61 planned_calls=60 max_input_tokens_per_call=1638 max_output_tokens_per_call=1024 per_call_usd=0.0006758 estimate_usd=0.0405480 max_run_usd=1.00 within_budget=true
[success] Total time: 5 s, completed Nov 17, 2026, 1:27:51 AM
```

| Measure | Value |
|---|---|
| Eligible pairs in the frozen v4 queue (both splits) | 61 |
| Eligible pairs in the whole run | 14,585 |
| Planned calls (capped by `llm-max-calls`) | 60 |
| Worst-case cost per call | $0.0006758 (1,638 input tokens, 1,024 output tokens) |
| Worst-case estimate | $0.0405 |
| Budget (`max-run-usd`) | $1.00 |
| Within budget | yes |

- **One eligible pair is left out.** There are 61 in-scope eligible pairs and the limit is 60, so one pair would get `LLM_CALL_LIMIT_REACHED`. Setting `llm-max-calls=61` would cover every pair in scope. The worst case would be about $0.0412.
- **No key or client.** No key was read and no client was built. The run made no network call.

## Next step

Human security review (rulings-17 item 4). The orchestrator stops here.
