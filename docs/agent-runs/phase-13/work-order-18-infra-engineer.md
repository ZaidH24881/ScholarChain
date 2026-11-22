# Work order 18: infra-engineer (round-3 fixes P13-3-1 and P13-3-5)

Owner: infra-engineer. Phase 13. Orchestrator, 2026-11-21. Common rules: `docs/agent-runs/phase-13/common-rules.md`.

Authority: `human-rulings.md` Q5 (fix only #1 and #5; carry #2 to #4 to Phase 14). Read `review-report.md`, round 3, rows P13-3-1 and P13-3-5. Change `scripts/**` only.

1. **P13-3-5.** At `scripts/lib/common.sh:1530`, the WARN printed after a Ctrl-C (INT) during apply or destroy must say "Do not press Ctrl-C again", with the same meaning as the watchdog WARN at `:409`. Search `common.sh` and every script for any other "at most once" Ctrl-C wording and make it consistent. Check `scripts/README.md` too.
2. **P13-3-1.**
   - In `sc_tf_apply`, before each `sc_fail` (failed, timed-out, or interrupted apply or destroy), call `sc_retire_outputs_file "<env>" "terraform apply did not complete"`. Pass the env in from the callers (`deploy.sh`, `rollback.sh`, `cleanup.sh`) if `sc_tf_apply` does not have it yet. In cleanup, retiring the outputs file is correct as well.
   - For the case where only TERM arrives (it is not forwarded) and Terraform still finishes with exit 0: the script must not treat it as a failure that skips the post-apply steps silently. Keep exiting 1, but print `WARN apply completed (exit 0) after an interrupt; the outputs file and deployment record were NOT written; run 'terraform output' review and re-run verification`, or an equivalent exact instruction. Alternatively, let the normal post-apply path run. State which you chose and why in the `sc_tf_apply` doc and in the deploy.sh and rollback.sh headers.
3. Leave P13-3-2, P13-3-3, and P13-3-4 alone (carried to Phase 14).

Checks (human ruling Q5: no full check.sh): run `bash -n` on each changed script, then `shellcheck -x` on each changed script. Do not run `scripts/check.sh`. Report the exact lines changed (`file:line`, before and after text), and every command with its exit code. Report `STATUS: COMPLETE` only if both checks passed.
