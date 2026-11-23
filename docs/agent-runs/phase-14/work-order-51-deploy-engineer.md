# Work order 51: deploy-engineer, release-tree check for plan 10 and the dry-run and deploy commands

Authority: the human's report (2026-11-23). The procedure is identical to work order 41 (docs/agent-runs/phase-14/work-order-41-deploy-engineer.md); read it and substitute these values.

## Human-recorded values
- Z = f159038ac0d18570b83b1dd23da1d3289c827b0a.
- Package: target/package/f159038ac0d1/package-manifest.json, sha256 starting 66a4b0c5, releasable.
- Plan 10: PSHA10 = d345c92675da9f2aaa9a0e02a4ff14895d1f50880783c2ca202c5d571c6fed56. add=1 change=1 destroy=1 (task definition replace, ECS service in place). Stateful 0.
- The approval record releases/approvals/dev-d345c92675da.md is committed.
- Neptune is starting; it is not needed until H4.
- Text files you may read: plan-summary-10.txt, plan-output-10.txt, plan-normalized-10.txt.

## Tasks
1. Run `scripts/verify-release-tree.sh --env dev --source-sha f159038ac0d18570b83b1dd23da1d3289c827b0a --plan-sha256 d345c92675da9f2aaa9a0e02a4ff14895d1f50880783c2ca202c5d571c6fed56` exactly as written, once, with no redirect or suffix. Report its full output verbatim.
2. Confirm the plan summary and the action list. Only the task definition (replace) and the ECS service (update) may change. Cloud Map, the integration and the dashboard must be no-op. In the task-definition diff, only the image tag should change. Quote the lines.
3. Confirm the package manifest: releasable, not dirty, approval_match, git_sha Z, the sha256, data values equal to the load record, and the image ID.
4. If tasks 1-3 pass, prepare in the work order 41 form, with the full profile-mode preamble from stage-b-commands.md ("Stage C from ruling C1 onward": aws login, unset stale keys, AWS_PROFILE and region exports, sts check). Then the dry run B with what its log must show, the deploy C (only after READY-FOR-HUMAN-APPLY), the record list D and the failure rule E.
5. In work order 38, smoke-test.sh's query step was found to pass only on `status == ANSWERED` (line 716). The confirmation run reported answerStatus PARTIALLY_SUPPORTED. Read scripts/smoke-test.sh (read only) and state exactly which response field and value the query step requires. Say whether a PARTIALLY_SUPPORTED verification status with status ANSWERED passes, and what H4 will print in that case.
6. Use Read and single-pattern `rg -F` only. Do not run deploy.sh, any human-only script or any AWS command, and do not read a .tfplan or state file. If a command is refused, do not retry it.
