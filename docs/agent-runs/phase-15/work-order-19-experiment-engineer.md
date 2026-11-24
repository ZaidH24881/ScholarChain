# Work order 19: experiment-engineer, repairs from review round 1

Read common-rules.md, review-report.md, human-rulings.md (N7), work-order-04-report.md. Time-box 60 minutes. experiments/** and load-tests/** only. Never execute files there; after any refusal, that line of work ends (see refusals.md row 16: do not split a refused command).

1. P15-1-2: correct every listed text in the manifests. A: er-v4 with the N7 reason; caps and hours consistent with the script bound (about 1.92 per run, two runs), stated as a bound and separate from the estimate. D: add graph-route p95 (drop the least useful metrics to stay at 30 and say which), correct the metrics note, the abort status, and P15-1-9 (200 read units per second ceiling). E: runner v2.
2. P15-1-4: derive.py reads releases/pipeline-runs/*.json (evidence object: durations, framework counters, jhist, failed attempts and aborted records, schema /3) as well as the summaries; adds an ER policy column and labels an er-v3 vs er-v4 difference as a policy difference, not a mismatch. Missing data stays missing.
3. P15-1-10 (schema side). derive.py also accepts gzipped raw files.
4. Add `--self-test` to derive.py (synthetic data, no network, writes only to a temporary directory) for the human to run.
5. Recheck JSON by reading. Report what remains unexecuted. Do not write summary.md (refusals.md row 17 stands).
