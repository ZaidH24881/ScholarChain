# Work order 41: deploy-engineer, release-tree check for plan 09 and the dry-run and deploy commands

Authority: the human's report (2026-11-23). The procedure is identical to work order 36 (docs/agent-runs/phase-14/work-order-36-deploy-engineer.md); read it and substitute the values below.

## Human-recorded values
- Z = 76ed36e785f94f276a5e0e201f035d1d429b90bc.
- Package: target/package/76ed36e785f9/package-manifest.json, sha256 starting 1684f2fe, releasable.
- Plan 09:
  - PSHA9 = c23dc8164cbd782aa4d3880571537bea278b17a49b773839e697ec256abb5121;
  - add=1 change=1 destroy=1 (task definition replace, ECS service in place), stateful 0.
- The approval record releases/approvals/dev-c23dc8164cbd.md is committed.
- Neptune is running; it was never stopped.
- Text files you may read: plan-summary-09.txt, plan-output-09.txt and plan-normalized-09.txt.

## Tasks
1. Run `scripts/verify-release-tree.sh --env dev --source-sha 76ed36e785f94f276a5e0e201f035d1d429b90bc --plan-sha256 c23dc8164cbd782aa4d3880571537bea278b17a49b773839e697ec256abb5121` once. Run it exactly as written: no `2>&1`, no `; echo` suffix (row 47). Report its full output verbatim.
2. Confirm the plan summary and the action list. Only the task definition (replace) and the ECS service (update) may change; Cloud Map, the integration and the dashboard must be no-op. In the task-definition diff the expected change is the image tag going to Z. The rag config is baked, so no environment change is expected. Quote the lines, and flag any environment change.
3. Confirm the package manifest: releasable, not dirty, approval_match, git_sha Z, the sha256, data values equal to the load record, and the image ID.
4. If 1-3 pass, prepare the work order 36 form with Z, PSHA9, `PLAN=infra/terraform/plans/dev-09-${Z:0:12}.tfplan` and `PKG=target/package/${Z:0:12}/package-manifest.json`:
   - preamble A (expected HEAD from task 1);
   - dry run B, with what its log must show;
   - deploy C, for use only after READY-FOR-HUMAN-APPLY;
   - record list D;
   - failure rule E.
5. Use Read, and single-pattern `rg -F` only. Do not run deploy.sh or any human-only script, any AWS command, or read a .tfplan or state file. If a command is refused, do not retry it.
