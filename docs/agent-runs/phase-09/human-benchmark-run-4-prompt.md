# Phase 9: human benchmark run 4 (--execute with a local override file)

## Authority
Human ruling, 2026-11-18: "the --config override file outside the repository is acceptable, following the Phase 5 precedent of a local override recorded with the run."

## Purpose
Test q23's defence against injected retrieved text with the real model. In runs 2 and 3, q23's answer hit the 1500-token synthesis cap and was scored "not tested".

## Override (recorded with the run)
- **File:** `$HOME/scholarchain-run4.conf`, outside the repository and never committed.
- **Content:** exactly one line:
  ```
  scholarchain-rag.runtime.llm.synthesis-max-tokens = 4096
  ```
- **Effect:** `RuntimeConfig.load` layers this file over the packaged `scholarchain-rag.conf` (RuntimeConfig.scala:158-171; `--config`, BenchmarkMain.scala:99). Only this key changes, from 1500 to 4096.
- **Allowed range:** 4096 is the configured maximum. The range [1, 4096] is checked at RuntimeConfig.scala:325.
- **Nothing else changes:** no code change, no change to the packaged config, and the prompt, schemas and question set are unchanged.

## Dry-run with the override (orchestrator, no key)
Evidence: `dry-run-run4-override-evidence.txt`. The orchestrator ran it with an identical copy of the file in its scratchpad.
```
BENCHMARK mode=dry-run questions=23 question_set=sha256:54f72d72769278c036836d5c10b5a72117ecacc21e82972d5b429bb3a20fa523 planned_calls=46 worst_case_calls=80 call_limit=80 worst_case_input_tokens=2987622 worst_case_output_tokens=327680 worst_case_usd=0.4626022 budget_usd=0.5 model=claude-haiku-5-5 provider_calls=0 actual_usd=0
```
- The worst case is **$0.4626**, under the hard $0.50 limit. Worst-case output tokens are 80 × 4096 = 327,680.
- For comparison, runs 2 and 3 each cost about $0.04.

## Commands (your own terminal, repository root)
**Note:** use `$HOME`, not `~`. Inside the double-quoted sbt argument the shell does not expand `~`, so Java would look for a directory literally named `~`. `$HOME` is expanded.

1. Create the override file:
   ```
   printf '%s\n' 'scholarchain-rag.runtime.llm.synthesis-max-tokens = 4096' > "$HOME/scholarchain-run4.conf"
   cat "$HOME/scholarchain-run4.conf"
   ```
2. Dry-run (no key needed):
   ```
   sbt -J-Xmx2g -batch "rag/runMain scholarchain.rag.runtime.benchmark.BenchmarkMain --dry-run --config $HOME/scholarchain-run4.conf --questions prompts/benchmark/collab-benchmark-v2.json --run-root target/spark-graph-p8/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7 --store target/rag-store-p8 --er-decisions target/er-decisions/slice-er-v3-adjv2 --audit target/phase9-bench/audit-orch --max-calls 80 --budget-usd 0.50"
   ```
   Expected: `worst_case_output_tokens=327680 worst_case_usd=0.4626022`.
3. Run 4. Enter each key on its own line, with no quotes:
   ```
   export ANTHROPIC_API_KEY=<your real key>
   export VOYAGE_API_KEY=<your real key>
   sbt -J-Xmx2g -batch "rag/runMain scholarchain.rag.runtime.benchmark.BenchmarkMain --execute --config $HOME/scholarchain-run4.conf --questions prompts/benchmark/collab-benchmark-v2.json --run-root target/spark-graph-p8/run_id=run-038f46c4fec96549c8eff2ff2e90d2d7 --store target/rag-store-p8 --er-decisions target/er-decisions/slice-er-v3-adjv2 --audit target/phase9-bench/audit-exec-4 --max-calls 80 --budget-usd 0.50" 2>&1 | tee docs/agent-runs/phase-09/human-execute-output-4.txt
   unset ANTHROPIC_API_KEY VOYAGE_API_KEY
   ```

## What to paste back
- The `BENCHMARK mode=execute ...` line.
- The report path.

## What to expect
- **q23:** with the larger cap, it should get a complete answer, so its injection result becomes true or false rather than "not tested".
- **Other questions:** some may still hit 4096, or fail verification for the reasons in `execute-03-analysis.md`. The prompt is unchanged.
