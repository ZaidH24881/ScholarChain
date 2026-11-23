# Work order 52: deploy-engineer, rerun the plan 10 release-tree check and prepare the commands

Authority: the human's report (2026-11-23): fix A was done. The human replaced the unpushed bad commit. New HEAD 40d85d9 (orchestrator-checked: it touches only docs/agent-runs/ and releases/approvals/dev-d345c92675da.md, with plan_sha256 d345c92675da9f2aaa9a0e02a4ff14895d1f50880783c2ca202c5d571c6fed56 and source_git_sha f159038ac0d18570b83b1dd23da1d3289c827b0a; the tree is clean). Work order 51 already confirmed plan 10 and the package (docs/agent-runs/phase-14/work-order-51-report.md); do not repeat those checks.

## Tasks
1. Run `scripts/verify-release-tree.sh --env dev --source-sha f159038ac0d18570b83b1dd23da1d3289c827b0a --plan-sha256 d345c92675da9f2aaa9a0e02a4ff14895d1f50880783c2ca202c5d571c6fed56` exactly as written, once. Report its full output verbatim. Stop on a non-zero exit.
2. If it exits 0, prepare in the work order 41 form:
   - the full profile-mode preamble from stage-b-commands.md, "Stage C from ruling C1 onward" (aws login, unset stale keys, AWS_PROFILE and region exports, the sts check), plus `Z=f159038ac0d18570b83b1dd23da1d3289c827b0a`, `PSHA10=d345c92675da9f2aaa9a0e02a4ff14895d1f50880783c2ca202c5d571c6fed56`, `PLAN=infra/terraform/plans/dev-10-${Z:0:12}.tfplan`, `PKG=target/package/${Z:0:12}/package-manifest.json`, and the expected HEAD;
   - dry run B, and what its log must show (image sha256:7f6053df9c0c26dddba87220c4fba128592d5cd52d0679ebf0eb513ff28c3732);
   - deploy C, only after READY-FOR-HUMAN-APPLY;
   - record list D;
   - failure rule E.
3. Use Read and single-pattern `rg -F` only. Do not run deploy.sh, any human-only script or any AWS command, and do not read .tfplan or state files. If a command is refused, do not retry it.
