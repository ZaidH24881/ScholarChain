# Phase 16 human sheet: pending human-run commands, in run order

Written 2026-11-24T22:01Z. Run in your own terminal, outside Claude Code. One block is one line. Every block names its output file. Run one heavy job at a time (sbt or docker). Nothing here calls AWS or an LLM. The answer run (group 4) is not on this sheet: it needs its dry run first, and I give it to you after the self-tests.

**Stop rule:** stop at the first printed `exit=` that is not 0 and paste that output. Do not rerun, edit, or use `--force-rebuild`. Expected lines are read from the scripts; no script has run yet. "n/a" expected counts mean the value is not known in advance.

## 0. Log directory

0.1
```
mkdir -p /Users/zaidhaidry/scholarchain-runs/phase-16
```
Expected: no output.

## 1. Freeze, then commit

1.1
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'python3 -I -B experiments/scripts/p16_freeze.py --self-test; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/selftest-freeze.txt
```
Expected: `STEP self-test passed`, `exit=0`. Stop if `STEP self-test FAILED`.

1.2
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'python3 -I -B experiments/scripts/p16_freeze.py; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/freeze.txt
```
Expected: `STEP tree clean=...`, `STEP manifest files=N optional_missing=M single run`, LABELS and FROZEN lines, `exit=0`. New files: `experiments/evaluation/p16-evaluation.json` and `experiments/p16-answers/questions/collab-benchmark-p16-subset.json`. May take some minutes (it hashes large trees). Stop on `exit=4` (a listed input is missing or unreadable; the message names it) or `exit=1`.

1.3
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'python3 -I -B experiments/scripts/p16_freeze.py --check; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/freeze-check.txt
```
Expected: `STEP check files=N problems=0`, `exit=0`. Stop if problems is not 0.

1.4
```
cd /Users/zaidhaidry/ScholarChain && git add experiments/evaluation/p16-evaluation.json experiments/p16-answers/questions/collab-benchmark-p16-subset.json experiments/scripts/p16_freeze.py && git status --short --untracked-files=no
```
Expected: exactly these three paths, marked `A`. Stop if any other file is staged.

1.5
```
cd /Users/zaidhaidry/ScholarChain && git commit -m "Phase 16: freeze manifest and question subset"
```
Expected: one commit, 3 files changed. Record the hash. Step 3 checks this manifest; do not edit it again.

## 2. Self-tests (synthetic data, measure nothing)

2.1
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'python3 -I -B experiments/scripts/p16_er.py --self-test; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/selftest-er.txt
```
Expected: `SELFTEST passed=N of N` (both numbers equal), `exit=0`.

2.2
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'python3 -I -B experiments/scripts/p16_graph.py --self-test; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/selftest-graph.txt
```
Expected: `RESULT self-test failed=0`, `exit=0`.

2.3
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'python3 -I -B experiments/scripts/p16_retrieval.py --self-test; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/selftest-retrieval.txt
```
Expected: `STEP self-test passed`, `exit=0`.

2.4
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'python3 -I -B experiments/scripts/p16_perf.py --self-test; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/selftest-perf.txt
```
Expected: `STEP self-test passed`, `exit=0`.

2.5
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'python3 -I -B experiments/scripts/p16_answers.py --self-test; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/selftest-answers.txt
```
Expected: `SELF-TEST result failures=0`, `exit=0`.

2.6
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'python3 -I -B experiments/scripts/p16_factory.py --self-test; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/selftest-factory.txt
```
Expected: `STEP self-test PASS`, `exit=0`.

**Stop after section 2 if any test failed.** A failed self-test is repaired and reviewed before section 3.

## 3. Measurements, then commit (only after 1.5 and all of section 2)

Labels are fixed text. Each output directory must not exist yet.

3.1 Group 1, ER, join
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'python3 -I -B experiments/scripts/p16_er.py join --label 20261124t223000z; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/er-join.txt
```
Expected: STEP lines, `exit=0`, new directory experiments/p16-er/raw/20261124t223000z. `exit=4`: freeze missing or a hash mismatch. Stop.

3.2 Group 1, ER, derive
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'python3 -I -B experiments/scripts/p16_er.py derive --label 20261124t223000z; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/er-derive.txt
```
Expected: `LABELS` lines, experiments/results/p16-er-*.csv (7 files), `exit=0`. A `PHASE5_DIFFERENCE` line is a finding to report, not an error.

3.3 Group 2, graph
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'python3 -I -B experiments/scripts/p16_graph.py --label 20261124T223000Z; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/graph.txt
```
Expected: STEP lines, experiments/results/p16-graph-*.csv (6 files), `exit=0`. `exit=4`: a required input is unlisted or does not match the upload record. Stop. A mismatch or failed audit edge is a result, not an error.

3.4 Group 3, retrieval
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'python3 -I -B experiments/scripts/p16_retrieval.py --label 20261124T223000Z; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/retrieval.txt
```
Expected: `STEP compare retrieval-summary.csv differences=0 of 15`, `STEP done exit=0`, experiments/results/p16-retrieval.csv. A non-zero difference is a finding: report it.

3.5 Group 5, performance
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'python3 -I -B experiments/scripts/p16_perf.py --label 20261124T223000Z; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/perf.txt
```
Expected: `STEP level` lines, `STEP cost rows=... label=ESTIMATE`, `STEP done exit=0`, experiments/results/p16-perf-{levels,status,scaling,recovery,cost}.csv. DIFF lines are findings: report them. Estimated 1 to 2 minutes.

3.6 Group 6, factory
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'python3 -I -B experiments/scripts/p16_factory.py --ledger-dir experiments/p16-factory/raw/20261124T213200Z --ledger-dir experiments/p16-factory/raw/20261124T220000Z --out-dir experiments/results; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/factory.txt
```
Expected: `STEP ledger OK rows=1565`, superseded count 1, `STEP output sha256` lines, `exit=0`. `STEP manifest NOTE not listed` lines are expected for the ledgers. Stop on `exit=4`.

3.7
```
cd /Users/zaidhaidry/ScholarChain && git add experiments/scripts/p16_er.py experiments/scripts/p16_graph.py experiments/scripts/p16_retrieval.py experiments/scripts/p16_perf.py experiments/scripts/p16_answers.py experiments/scripts/p16_factory.py experiments/p16-er/raw/20261124t223000z experiments/p16-graph experiments/p16-retrieval/raw/20261124T223000Z experiments/p16-performance/raw/20261124T223000Z experiments/p16-factory/raw/20261124T213200Z experiments/p16-factory/raw/20261124T220000Z experiments/results && git status --short --untracked-files=no
```
Expected: only new files, all `A`; nothing named `-void`; no `M` on a Phase 15 file. Stop if a file outside these paths or an `M` appears (a changed Phase 15 result must not be committed).

3.8
```
cd /Users/zaidhaidry/ScholarChain && git commit -m "Phase 16: raw and derived measurements for groups 1, 2, 3, 5 and 6"
```
Expected: one commit. Do not tag `phase-16-raw` yet: group 4 and H2 come first.

## 4. Factory spot-check (read-only; 10% of rows)

4.1 First ledger, 144 rows
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'cat experiments/p16-factory/raw/20261124T213200Z/ledger-*.csv | grep -v "^metric," | LC_ALL=C sort -t, -k4,4 | awk "NR%10==4" | cut -d, -f4- | cat -n' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/factory-sample.txt
```
Expected: 144 numbered rows, each with an item id, values, source path and quote.

4.2 Gap ledger, about 13 rows
```
cd /Users/zaidhaidry/ScholarChain && bash -c 'cat experiments/p16-factory/raw/20261124T220000Z/ledger-g-phase04.csv experiments/p16-factory/raw/20261124T220000Z/ledger-g-refusals-05-10.csv | grep -v "^metric," | LC_ALL=C sort -t, -k4,4 | awk "NR%10==4" | cut -d, -f4- | cat -n' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/factory-sample-gap.txt
```
Expected: about 13 numbered rows. Write the rows you find wrong, and the number you checked, to me; corrections go in a new file, never in the raw.

## 5. H2: clean clone of tag phase-15 (no other sbt or docker meanwhile)

5.1
```
git clone --branch phase-15 /Users/zaidhaidry/ScholarChain /Users/zaidhaidry/scholarchain-p16-clone
```
Expected: a detached-HEAD notice. Stop if the directory already exists.

5.2
```
bash -c 'cd /Users/zaidhaidry/scholarchain-p16-clone && set -o pipefail && date -u && git rev-parse HEAD && scripts/check.sh; echo "exit=$?"; date -u' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/clean-clone-check.txt
```
Expected: HEAD `291b43aa4284c51dea52aa81917ccecdc0b5258a`, STEP lines, test counts, `exit=0`; several minutes. A failure is a result to report; stop and paste the last 40 lines.

5.3
```
bash -c 'cd /Users/zaidhaidry/scholarchain-p16-clone && python3 -B experiments/scripts/derive.py; echo "exit=$?"' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/clean-clone-derive.txt
```
Expected: a run summary and an exit code. EMR and local comparison inputs are outside Git, so the A tables may differ or be missing; that is expected. Stop only on a traceback.

5.4
```
bash -c 'cd /Users/zaidhaidry/scholarchain-p16-clone && git status --short experiments/results; git diff --stat -- experiments/results; shasum -a 256 experiments/results/*' 2>&1 | tee /Users/zaidhaidry/scholarchain-runs/phase-16/clean-clone-hashes.txt
```
Expected: a list of changed files, if any, then one hash per file.

## 6. Delete the stray folder

6.1
```
rm -r /Users/zaidhaidry/ScholarChain/experiments/p16-factory/raw/20260124T000000Z-void
```
Expected: no output. It holds one README, no data. Blocks 3.7 does not stage it, so this may run at any time.

## What to send me

After each section: the `exit=` values, the commit hashes from 1.5 and 3.8, and any STOP. I read the logs in /Users/zaidhaidry/scholarchain-runs/phase-16.
