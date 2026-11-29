# Work order 12 (experiment-engineer): diagnose the A5 derive replay (read-only)

Rules: docs/agent-runs/phase-17/common-rules.md. Estimate 20 min. **Read-only: edit no file.** Do not run derive.py or any other script (no tool call may run experiments/scripts/*; the human runs it). No sbt, docker, AWS or network. No link checks. Read files with Read. If you search with rg, use plain `rg -F -n <word> <path>` with no parentheses, pipes, backslashes or `$` in the pattern (known limitation 1). Refusals end that line of work (control rule 12).

## What the human observed (local-replay-sheet.md A5, 2026-11-29)
`python3 -B experiments/scripts/derive.py` returned derive_exit=0, but 7 committed result files changed (47 insertions, 590 deletions). The full diff is in docs/agent-runs/phase-17/replay-a5-diff.txt (736 lines). The changed outputs are uncommitted in the working tree.
- runs.csv gains 8 "NO RUN RECORD" rows for experiments/p16-answers/raw/run-a and run-b, p16-er, p16-factory (2 runs), p16-graph, p16-performance and p16-retrieval.
- Removed lines:
  - emr-counters.csv: 195
  - emr-counter-comparison.csv: 195
  - emr-hash-comparison.csv: 74
  - emr-jobs.csv: 24
- missing.csv gains 14 lines, among them "emr hadoop,None,directory not found", "emr spark,None,directory not found", "no hadoop-run-summary file found", "no spark-run-summary file found", "no load manifests; Spark logical hashes not compared" and "no j07-export data; Hadoop content not compared". tables.md also changed.
- The committed versions are at HEAD (78ed82c). `git diff -- experiments/results` shows the same.

## Questions
1. **EMR inputs.** Where does derive.py look for the EMR Hadoop and Spark directories, the run summaries, the j07-export data and the load manifests? Give the code lines, and say whether it uses a fixed path, an argument, an environment variable or a default of None. Does that location exist now? Is it tracked by Git (`git ls-files <path>`), ignored, or outside the repository? How did the committed results of the Phase 15 comparison get those inputs? Cite the Phase 15 or Phase 16 records that show the command or directory used.
2. **p16 directories.** Why does derive.py now pick up experiments/p16-*/raw/**? Is it a glob over experiments/*/raw? Were these directories added after the last committed derive run? Do they have a different layout (no run-record.json) by design? Should derive.py exclude them, or record them in some other way? Cite the Phase 16 records.
3. **Reproducibility verdict.** Can the committed experiments/results files be reproduced from a fresh clone with the committed command `python3 -B experiments/scripts/derive.py`? If not, what extra inputs or arguments does it need? Is there a documented command (README, reproduce.md, experiments docs) that supplies them?
4. **Recommendation.**
   - (a) Should the human restore the committed results now with `git checkout -- experiments/results`? Is any information lost if they do, given that replay-a5-diff.txt keeps the diff?
   - (b) Is there a documented rerun that should give IDENTICAL? Give the exact command for the human, if one exists in committed docs or records. If none exists, say so; do not invent one.
   - (c) What should A5 be recorded as at the gate?
   - (d) Any code change needed (a carry-forward only; Phase 17 makes no code changes).

Report: answers 1 to 4 with file:line citations, then COMMANDS RUN, under 120 lines.
