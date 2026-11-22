# Work order 17: code-reviewer (Phase 13 review, round 3, P13-R14)

Owner: code-reviewer (read-only), in a fresh context. Phase 13. Orchestrator, 2026-11-21.

Read first: `docs/agent-runs/phase-13/prompt.md`, `human-rulings.md`, `common-rules.md`, `review-report.md` (rounds 1 and 2), and `repair-log.md`. Then read the round-2 repair reports: `work-order-14-report.md` (infra-engineer), `work-order-15-report.md` (factory-engineer), and `work-order-16-report.md` (documentation-engineer). Also read `check-evidence.txt` (check-04: exit 0, 1809 tests, 0 failed) and `collect-evidence-pointer.md` (run 3: no FAIL lines; output in `collect-evidence-03-output.txt`).

## Tasks
1. **Verify P13-2-1 to P13-2-8 against the current files:** CLOSED, PARTIAL, or OPEN, with `file:line` evidence. Read the code: `scripts/lib/common.sh` in full, `collect-evidence.sh`, `run-bounded-pipeline.sh` (the step-12 and manifest sites), `run-experiment.sh`, `archive-evidence.sh`, `deploy.sh`, `rollback.sh`, `verify-release-tree.sh`, `.claude/hooks/lib-policy.sh` (around 348), `validate-agent-files.sh` (around 271), the six control-plane files from WO 15, and `docs/reproduce.md`.
2. **Regression review of the round-2 repairs.** Focus on:
   - the new apply signal handling and the watchdog registry in `sc_tf_apply` and `sc_timeout`: correctness under bash 3.2, exit codes, the state backup on every path, and whether any dry-run path can reach it;
   - `sc_retire_outputs_file`;
   - the rev-list failure handling;
   - every `trap - ERR` and temporary-file site;
   - that no change weakens an approval gate, the release-tree check, the dry-run purity, or the secret handling.
3. **The three header mismatches that documentation-engineer reported in WO 16.** Confirm them and grade them:
   - script headers say "unexpected error exits 1", but `sc_on_err` does not exit;
   - the `deploy.sh` and `rollback.sh` state paragraphs leave out the backup after an interrupted apply;
   - the `verify-release-tree.sh` header leaves out the exit-2 and exit-4 cases.
4. **Overall verdict** on the Phase 13 change set against the work order, the gate, and P13-R1 to R14. Which gate items are met, and which depend only on the human (dry runs, plan-03, the clean-checkout run, ratification)?

Return `APPROVE` or `REQUEST_CHANGES`. Give new findings ids with the prefix `P13-3-`, each with severity, owner, evidence, and a fix. Say explicitly whether any remaining item is a major. Under the 3-round limit, a finding that is still open after this round is escalated to the human, not repaired again.
