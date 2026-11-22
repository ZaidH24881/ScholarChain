# Work order 12 report (documentation-engineer, repair round 1), as returned (condensed)

STATUS: COMPLETE. Modified `docs/reproduce.md` (one Write, then 3 Edits). Executed only `ls`; 27 relative links exist.

Changes:
- **B08-11 (stale statements):** Docker 29.4.0; the WO 05 package run; the first collect-evidence run.
- **B08-10:** a two-writer table for `evidence/`.
- **B08-1:** the `_target` remap and the ignore self-check; a bold note that the human deletes `evidence/20261121T095648Z-7fcb210ff858/` before committing.
- **WO 09 follow-ups:**
  - `--require-query` and the `RESULT smoke=` lines;
  - the outputs file `target/deploy/<env>-terraform-outputs.json`;
  - the new exit codes;
  - the image labels and the exact manifest path;
  - the private plan copy;
  - SIGTERM-only apply and destroy;
  - the ECR digest rule;
  - the run-experiment status table;
  - `2>&1 | tee` with `set -o pipefail`.

Remaining disagreements and their routing (orchestrator):
1. `/deploy` (`deploy.md:53`) and `/rollback` (`rollback.md:36`, `:67`) run `scripts/smoke-test.sh --env <env>` without `--terraform-outputs`. That form exits 4 under CLAUDECODE. Sent to factory-engineer as a WO 10 addendum.
2. The P13-R2 dry-run `tee` targets under `docs/agent-runs/` make the tree dirty. run-experiment.sh (dry run included) and run-bounded-pipeline.sh `--execute` require a fully clean tree. In Phase 13 the tree is dirty anyway, and the example is refused at the approval check first. For Phase 14/15 real runs, the page says to tee outside the repository and copy the file in afterwards. Recorded as a human decision for the gate.
3. The `verify-release-tree.sh` header leaves out exit 1 (ERR trap, `sc_fail` default). Goes to infra-engineer, round 2.
4. The `rollback.sh` header's list of outputs-file consumers leaves out run-bounded-pipeline. Goes to infra-engineer, round 2.
5. "Gate item 4" is documented as the human-run `--require-query` smoke test, which must end with `RESULT smoke=full`.
6. None of the WO 09 changes has been observed running yet.
7. "148 files" counts the copied files; the directory also holds index.json and SHA256SUMS.
