# Work order 13: code-reviewer (Phase 13 review, round 2, P13-R14)

Owner: code-reviewer (read-only), in a fresh context. Phase 13. Orchestrator, 2026-11-21.

Read first: `docs/agent-runs/phase-13/prompt.md`, `human-rulings.md` (including "Rulings on the WO 10 open items"), `standing-instructions.md`, `common-rules.md`, `review-report.md` (round 1), and `repair-log.md`.

Then read the repair reports: `work-order-09-report.md` (infra-engineer), `work-order-10-report.md` and `work-order-10-diff.txt` (factory-engineer), `work-order-11-report.md` (experiment-engineer), and `work-order-12-report.md` (documentation-engineer). Also read `check-evidence.txt` (check-03: exit 0, 1809 tests, 0 failed) and `collect-evidence-pointer.md` (the second run).

## Tasks
1. **Verify every round-1 finding**, P13-1-B08-1 to -14, against the current files. For each: CLOSED, PARTIAL, or OPEN, with `file:line` evidence. Read the changed code itself, not only the reports: `scripts/lib/common.sh`, every changed script, `docs/reproduce.md`, `docs/agents.md`, `.claude/commands/{deploy,rollback,incident}.md`, `.claude/agents/{deploy-engineer,incident-responder}.md`, and the experiment schema and example.
2. **Review the round-1 repairs for regressions**, with the same 16 checks as `work-order-08-code-reviewer.md`. Pay particular attention to these:
   - stdout versus stderr after B08-2 (does any caller now lose data it needs?);
   - the B08-3 label check and the exact manifest path, including in dry runs;
   - the B08-6 digest rules (a, b, c): can a mismatching image pass?
   - B08-7 SIGTERM-only: what if Terraform ignores it?
   - the B08-12 meta-check code;
   - B08-14 status and exit codes;
   - the outputs file (`sc_save_outputs`): sensitive filtering, and written only after a successful apply;
   - dry-run purity of every new helper.
3. **Known round-2 items. Confirm them and add anything related.**
   - **P13-2-ORCH-1 (orchestrator observation):** `collect-evidence.sh` prints a false `STEP destinations FAIL unexpected error (exit 1)` and `STEP ignore-check FAIL ...`, each followed by `... OK`. The EVIDENCE line points at line 93 (`tr '\000' '\n'`, the `git check-ignore` pipeline). See `collect-evidence-02-output.txt`. Find the root cause in the ERR trap handling (`sc_on_err` or equivalent in `common.sh`). Check whether any other script or helper can print a false FAIL the same way: any pipeline or command substitution with an expected non-zero exit inside a function that runs under the ERR trap.
   - The `lib-policy.sh:348` refusal text names only collect-evidence (human ruling: fix in round 2).
   - The "after every successful apply" wording (human ruling: this is correct; all text must say it).
   - The `verify-release-tree.sh` header leaves out exit 1; the `rollback.sh` header's list of outputs-file consumers leaves out run-bounded-pipeline (WO 12 items 3 and 4).
4. **Consistency.** `docs/reproduce.md` against the scripts, and the control-plane text against the scripts, especially the smoke-test commands and the record-commit steps.

Return `APPROVE` or `REQUEST_CHANGES`. Give new findings ids with the prefix `P13-2-`, each with severity, owner, `file:line` evidence, and a concrete fix. Mark findings that fail safe as such.
