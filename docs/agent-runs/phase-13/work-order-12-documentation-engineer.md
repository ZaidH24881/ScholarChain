# Work order 12: documentation-engineer (docs/reproduce.md, repair round 1)

Owner: documentation-engineer. Phase 13. Orchestrator, 2026-11-21. Common rules: `docs/agent-runs/phase-13/common-rules.md`.

Read first: `docs/agent-runs/phase-13/review-report.md` (findings P13-1-B08-1, -10, and -11), `work-order-09-report.md` (the script changes in this round), `work-order-05-report.md`, and `collect-evidence-pointer.md`. Then re-read the changed scripts and `scripts/README.md`, and update `docs/reproduce.md` to match them exactly. The scripts are the source of truth.

1. **P13-1-B08-11.** Remove the stale statements: Docker is 29.4.0 (WO 05); the package run is done; the first collect-evidence run is done (directory, file count, checksum); the evidence directory exists.
2. **P13-1-B08-10.** `evidence/` has two writers: `collect-evidence.sh` (`evidence/<utc>-<sha12>/`) and the human-run `archive-evidence.sh` (`evidence/<name>-cloudwatch/`). No tool call writes either.
3. **P13-1-B08-1.** Document the `_target` remapping in the evidence layout, and the ignore self-check. Add a note that the human deletes the stale pre-fix directory `evidence/20261121T095648Z-7fcb210ff858/` before committing (orchestrator decision; that directory is generated and no tool may remove it).
4. **WO 09 follow-ups:**
   - `smoke-test.sh --require-query` (gate item 4) and the `RESULT smoke=full|partial|dry-run` lines;
   - `target/deploy/<env>-terraform-outputs.json`, written by `deploy.sh` and `rollback.sh`, as the `--terraform-outputs` source for agents and for the human. Agents must pass it, or smoke-test exits 4 under CLAUDECODE;
   - the new exit codes in each per-script table;
   - the image labels and the exact-path package manifest rule in the deploy section;
   - the private plan copy;
   - SIGTERM-only apply and destroy;
   - the ECR digest rule;
   - run-experiment status rules (completed, partial, failed) and the failed-run record;
   - every prepared `tee` command uses `2>&1 | tee`.
5. Keep the "Commands verified by" line.

Write only `docs/reproduce.md`. Execute nothing except `ls` and `find` for link checks. Report every remaining script-versus-doc disagreement.
