# Work order 12 report (experiment-engineer), saved by the orchestrator

STATUS: COMPLETE. Read-only. Files created and modified: none. No run, no refusals. Cost 0.

## 1. EMR inputs
- **Arguments.** derive.py:1419-1422: `--local-hadoop` and `--local-spark` default to fixed constants (:71-72, `target/local-pipeline/run_id=run-725dd1e5...`, `target/spark-graph-p14/run_id=run-038f46c4...`). `--emr-hadoop` and `--emr-spark` have no default (None). No environment variable is read.
- **Where the messages come from.** "directory not found" comes from find_docs on a None root (:843-845, called from emr_tables :1161-1166). The other messages: "no hadoop/spark-run-summary" (:931, :963), "no load manifests" (:1216-1217), "no j07-export data" (:1218-1220).
- **Where the inputs are.** They exist on this machine only: ~/scholarchain-exp-a/run_id=run-0a8c9d7d27edc29d44b2ac28e6a78691 (outside the repository), target/pipeline-runs/dev-exp-a-spark-001, target/local-pipeline and target/spark-graph-p14. These are ignored by .gitignore:23 (`target/`); `git ls-files target` prints nothing.
- **What the committed results used.** emr-hash-comparison.csv cites those sources: 46 rows from export-manifests, 28 from j07-export.
- **The recorded command.** docs/agent-runs/phase-15/morning-sheet.md:288 and experiments/results/summary.md:450 give `--emr-hadoop "$HOME/scholarchain-exp-a/run_id=run-0a8c9d7d27edc29d44b2ac28e6a78691" --emr-spark target/pipeline-runs/dev-exp-a-spark-001`. summary.md:450 says the inputs are not in Git.

## 2. The p16 directories
- **Why they are read.** derive.py:1429-1436 treats every experiments/*/raw as a runner run. Only e-retrieval-modes is exempt (:1440-1442). The others become "NO RUN RECORD" (:1444, :1465).
- **When they appeared.** runs.csv and tables.md were last derived in 582e162 (Phase 15). The p16 directories came later, in 4e9aeb1, 26e6c28, 04c0341 and 35c3598 (2026-11-24).
- **Layout.** It differs by design: for example, p16_er.py:12-13 and :69 write run.json, SHA256SUMS and CSVs.
- **Why this was never seen.** The Phase 16 clean-clone derive ran on tag phase-15, which has no p16 directories (phase-16/plan.md:37).
- **Verdict.** These are tool outputs, not failed runs.

## 3. Reproducibility
- From a fresh clone, the bare command cannot reproduce the committed results, for two reasons:
  - the Experiment A inputs are not in Git;
  - at HEAD, the p16 rows change runs.csv, missing.csv and tables.md whatever arguments are given.
- docs/reproduce.md:2775 has placeholders (`--emr-hadoop <dir> --emr-spark <dir>`).
- The A5 expectation of IDENTICAL (local-replay-sheet.md:39-41) was wrong on both counts.

## 4. Recommendation
- (a) Restore with `git checkout -- experiments/results` (human). Nothing measured is lost: the diff and the log are in replay-a5-diff.txt and replay-a5-derive.txt.
- (b) No documented command gives IDENTICAL at HEAD. A partial check uses summary.md:450 with the EMR arguments. It should restore the EMR-side files, while runs.csv, missing.csv and tables.md still differ by the p16 rows. It rewrites the results, so restore again afterwards.
- (c) Record A5 as PARTIAL (NOT IDENTICAL), with the two causes explained. It is not a failure to reproduce the measured data.
- (d) Carry-forwards, for a later phase:
  - experiment-engineer: derive.py skips or labels p16-* tool directories (as for E, with a self-test); optionally one documented place for the EMR-input arguments.
  - documentation-engineer: fill the reproduce.md:2775 placeholders from summary.md:450.
  - orchestrator: correct the A5 expectation.

**Risk:** the A inputs exist only on this machine (~/scholarchain-exp-a, target/). If they are lost, the Experiment A tables can never be regenerated.

Commands: Read, plus Bash reads (sed -n, rg, git show, git log, git ls-files, git check-ignore, test -d, ls). No script was run.
