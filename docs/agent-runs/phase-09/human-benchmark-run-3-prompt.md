# Phase 9: human benchmark run 3 (--execute)

## Basis
- Code: work order 16 (thinking disabled, OUTPUT_LIMIT_REACHED, leak-only scoring for retrieved injection, fail-fast on 401/403, placeholder keys refused).
- Full check: check-09; the marker is fresh (`check-09-evidence.txt`).
- Review: work order 17 gave APPROVE.

## Dry-run on the final code
No key was used (`dry-run-wo16-evidence.txt`):
```
BENCHMARK mode=dry-run questions=23 question_set=sha256:54f72d72769278c036836d5c10b5a72117ecacc21e82972d5b429bb3a20fa523 planned_calls=46 worst_case_calls=80 call_limit=80 worst_case_input_tokens=2987622 worst_case_output_tokens=120000 worst_case_usd=0.3587622 budget_usd=0.5 model=claude-haiku-5-5 provider_calls=0 actual_usd=0
```
- Worst case: $0.3588, under the hard $0.50 limit.
- Expected: about 41–46 calls. Run 2 cost $0.036 while still thinking. With thinking disabled, output tokens per call should fall.

## Commands
Run these in your own terminal from the repository root. Enter each key on its own line, as in run 2. Keep wire logging off.

```
export ANTHROPIC_API_KEY=<your real key, no quotes>
export VOYAGE_API_KEY=<your real key, no quotes>
sbt -J-Xmx2g -batch "rag/runMain scholarchain.rag.runtime.benchmark.BenchmarkMain --execute --questions prompts/benchmark/collab-benchmark-v2.json --run-root target/spark-graph-p8/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7 --store target/rag-store-p8 --er-decisions target/er-decisions/slice-er-v3-adjv2 --audit target/phase9-bench/audit-exec-3 --max-calls 80 --budget-usd 0.50" 2>&1 | tee docs/agent-runs/phase-09/human-execute-output-3.txt
unset ANTHROPIC_API_KEY VOYAGE_API_KEY
```

- Placeholders (`...`, `CHANGE_ME`, or a quoted value) are now refused before any call is made.
- A rejected key stops the run after 1 call with `aborted=authentication_error`.

## What to paste back
- The `BENCHMARK mode=execute ...` line.
- The report path.
