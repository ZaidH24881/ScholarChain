# Phase 9: human benchmark run (--execute)

Final code: full check 08 passed (`check-08-evidence.txt`), and review work order 15 gave APPROVE.

## Dry-run cost (orchestrator, final code, no key; `dry-run-final-evidence.txt`)
```
BENCHMARK mode=dry-run questions=23 question_set=sha256:54f72d72769278c036836d5c10b5a72117ecacc21e82972d5b429bb3a20fa523 planned_calls=46 worst_case_calls=80 call_limit=80 worst_case_input_tokens=2987622 worst_case_output_tokens=120000 worst_case_usd=0.3587622 budget_usd=0.5 model=claude-haiku-5-5 provider_calls=0 actual_usd=0
```
- Worst case for the LLM: 80 calls and **$0.3588**, under the hard $0.50 budget. The expected run is 46 calls: one planner call and one synthesis call per question.
- Voyage: up to 23 query embeddings with `voyage-4-lite`, roughly $0 within the free allowance.
- Prices come from the Phase 5 ledger: Haiku 5.5 costs $0.10 per million input tokens and $0.50 per million output tokens.

## Commands
Run these in your own terminal from the repository root. Keys stay in your shell. Keep wire logging off.

```
export ANTHROPIC_API_KEY=...   # your key, not echoed anywhere
export VOYAGE_API_KEY=...
sbt -J-Xmx2g -batch "rag/runMain scholarchain.rag.runtime.benchmark.BenchmarkMain --execute --questions prompts/benchmark/collab-benchmark-v2.json --run-root target/spark-graph-p8/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7 --store target/rag-store-p8 --er-decisions target/er-decisions/slice-er-v3-adjv2 --audit target/phase9-bench/audit-exec --max-calls 80 --budget-usd 0.50" 2>&1 | tee docs/agent-runs/phase-09/human-execute-output.txt
```

Use the 8 GB Mac with no other JVM running. Loading the run takes about 30 s and uses about 1.1 GB of heap.

## What to paste back
- The `BENCHMARK mode=execute ...` line, which includes provider_calls, the token counts, and actual_usd.
- The report path that the run prints.

## What to expect
- Deterministic scores and semantic scores are reported separately.
- The verifier is strict, and the v2 prompt does not explain the newer tie rules. Some correct claims may therefore be removed rather than verified. That fails safe: no wrong claim is verified, but the verified-claim rate can come in below the gold-plans 0.977.
