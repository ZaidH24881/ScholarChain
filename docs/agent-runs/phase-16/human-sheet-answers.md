# Phase 16 human sheet: answer run (group 4)

Run only after the clean-clone check has ended. One sbt at a time. Own terminal (zsh), outside Claude Code. Local runtime with local data (image-standin), not aws-hybrid. Never rerun a run because of a threshold message: thresholds are results, and 30 full queries is the limit (P16-R7).

## A. Dry run (no key, no provider call)

A.1
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'set -o pipefail; sbt -J-Xmx3g -batch "rag/runMain scholarchain.rag.runtime.benchmark.BenchmarkMain --dry-run --questions experiments/p16-answers/questions/collab-benchmark-p16-subset.json --run-root target/package-data/run-038f46c4fec96549c8eff2ff2e90d2d7/run --store target/package-data/run-038f46c4fec96549c8eff2ff2e90d2d7/store --er-decisions target/package-data/run-038f46c4fec96549c8eff2ff2e90d2d7/er --audit target/phase16-bench/audit-dry"; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/answers-dry-run.txt
```
Expected: one line `BENCHMARK mode=dry-run questions=15 question_set=sha256:... planned_calls=30 ... worst_case_usd=... provider_calls=0 actual_usd=0`, `exit=0`.
**STOP if:** questions is not 15, provider_calls is not 0, worst_case_usd is above 0.50, the model is not claude-haiku-5-5, or a path error appears. Paste the BENCHMARK line and I check it against the frozen subset hash before you go on.

The dry run prints the packaged worst case; `--max-calls` and `--budget-usd` only lower it in the execute runs (0.45 USD each, so at most 0.90 USD for LLM calls in total; Voyage query embeddings are not metered by the runner and are expected to be very small).

## B. Keys (each `read` on its own line; type the value, no quotes, nothing is shown)

B.1
```
read -s "ANTHROPIC_API_KEY?Anthropic key: "
```
B.2
```
export ANTHROPIC_API_KEY
```
B.3
```
read -s "VOYAGE_API_KEY?Voyage key: "
```
B.4
```
export VOYAGE_API_KEY
```
B.5 (checks presence only, prints no value)
```
[ -n "$ANTHROPIC_API_KEY" ] && [ -n "$VOYAGE_API_KEY" ] && echo both-set
```
Expected: `both-set`. The keys exist only in this terminal; they are not written to a file, a log or the command history (read does not record the value). Do not paste them anywhere. Do not run `set -x` or `env`.

## C. Run A, run B

C.1
```
cd /Users/zaidhaidry/ScholarChain && mkdir -p experiments/p16-answers/raw && bash -c 'set -o pipefail; date -u; sbt -J-Xmx3g -batch "rag/runMain scholarchain.rag.runtime.benchmark.BenchmarkMain --execute --questions experiments/p16-answers/questions/collab-benchmark-p16-subset.json --run-root target/package-data/run-038f46c4fec96549c8eff2ff2e90d2d7/run --store target/package-data/run-038f46c4fec96549c8eff2ff2e90d2d7/store --er-decisions target/package-data/run-038f46c4fec96549c8eff2ff2e90d2d7/er --audit experiments/p16-answers/raw/run-a --max-calls 80 --budget-usd 0.45"; echo "exit=$?"; date -u' 2>&1 | tee experiments/p16-answers/raw/run-a-console.txt
```
Expected: one BENCHMARK line with mode=execute and actual_usd (estimate about 0.03). `exit=1` can mean thresholds were missed: that is a result, keep it. **STOP if:** refusal text about wire logging or a missing key, actual_usd above 0.45, or fewer than 15 questions attempted; do not rerun.

C.2
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'set -o pipefail; date -u; sbt -J-Xmx3g -batch "rag/runMain scholarchain.rag.runtime.benchmark.BenchmarkMain --execute --questions experiments/p16-answers/questions/collab-benchmark-p16-subset.json --run-root target/package-data/run-038f46c4fec96549c8eff2ff2e90d2d7/run --store target/package-data/run-038f46c4fec96549c8eff2ff2e90d2d7/store --er-decisions target/package-data/run-038f46c4fec96549c8eff2ff2e90d2d7/er --audit experiments/p16-answers/raw/run-b --max-calls 80 --budget-usd 0.45"; echo "exit=$?"; date -u' 2>&1 | tee experiments/p16-answers/raw/run-b-console.txt
```
Expected as C.1. Run B starts whatever run A's threshold result was; if run A was aborted (not only exit=1), stop and paste it.

## D. Unset the keys, immediately after run B (or after any stop)

D.1
```
unset ANTHROPIC_API_KEY VOYAGE_API_KEY
```
D.2
```
[ -z "$ANTHROPIC_API_KEY" ] && [ -z "$VOYAGE_API_KEY" ] && echo cleared
```
Expected: `cleared`. Closing the terminal afterwards is fine.

## E. Check for key leaks, then scoring (no key needed)

E.1 (prints file names only; expected: no output and `exit=1`)
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'grep -rlE "sk-ant-|pa-[A-Za-z0-9_-]{20,}" experiments/p16-answers/raw; echo "exit=$?"'
```
**STOP if it prints a file name.** Do not commit; tell me the file name only.

E.2 Rating sheet first (blind), before any score output
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'python3 -I -B experiments/scripts/p16_answers.py --rating-sheet; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/answers-rating-sheet.txt
```
Expected: experiments/p16-answers/rating/rating-sheet.csv (up to 10 answers; fewer if fewer were answered) and experiments/p16-answers/rating-key/rating-key.csv, `exit=0`. Fill the two 1 to 5 columns (usefulness, clarity) in the sheet. **Do not open rating-key.csv, the run JSON or any score output until the sheet is filled.**

E.3 Only after the rating sheet is filled and saved
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'python3 -I -B experiments/scripts/p16_answers.py --score; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/answers-score.txt
```
E.4
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'python3 -I -B experiments/scripts/p16_answers.py --deployed; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/answers-deployed.txt
```
E.5
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'python3 -I -B experiments/scripts/p16_answers.py --q04; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/answers-q04.txt
```
Expected: `exit=0` each and experiments/results/p16-answers-*.csv. `exit=4`: a freeze mismatch; stop. Commit of the raw runs, rating and results comes after I have read the outputs; do not tag yet.
