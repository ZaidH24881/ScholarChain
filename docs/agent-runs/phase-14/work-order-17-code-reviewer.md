# Work order 17: code-reviewer, quick review of the work order 16 diff only

Scope: only this diff, as the human directed ("a quick code-reviewer pass on just this diff"). Read these files:
- docs/agent-runs/phase-14/work-order-16-diff.txt: the tracked changes to scripts/lib/common.sh (`_sc_record_value`) and scripts/check.sh (gate 7b, `--records-selftest`).
- scripts/lib/test-records.sh: new and untracked, 185 lines.
- docs/agent-runs/phase-14/work-order-16-report.md: the owner's root cause, test results and limits.
- For context: the callers of `_sc_record_value` in scripts/lib/common.sh (`sc_verify_release_tree`, `sc_record_source_sha`, `sc_check_load_approval`), scripts/run-bounded-pipeline.sh (`check_pipeline_approval`) and `sc_validate_experiment_manifest`.

Recorded test output (the orchestrator has the full output from the owner):
- Before the fix: `RESULT record-parsing cases passed=3 failed=8 bash=3.2.57(1)-release`, including `common.sh: line 1025: v: unbound variable`.
- After the fix: `RESULT record-parsing cases passed=11 failed=0 bash=3.2.57(1)-release`.
- `bash -n` exit 0 on all three files.
- `shellcheck -x` exit 0.
- `/bin/bash scripts/check.sh --skip-sbt` exit 0.

Questions:
1. Does the rename fully remove the collision for every caller? Is any caller's out-parameter name equal to one of the new `__sc_rv_` locals?
2. Are the parsing semantics unchanged: the exactly-one-line rule, CR and trailing-space trimming, and the return codes?
3. Would the test fail if the defect came back? Check that it really sources the production common.sh, sets an outer `v`, and that byte-identity is checked.
4. Does the test write nothing to the repository, make no network or AWS call, and clean up its temporary directory? Does gate 7b change any existing check.sh gate?
5. Does anything in the diff conflict with the script-authority rules? For example, does a sourced library under scripts/lib/ need an entry?

Return APPROVE or REQUEST_CHANGES with findings (file:line, severity, owner). Do not review outside this diff, apart from noting in one line any caller that the rename does not cover.
