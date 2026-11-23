# Work order 18: deploy-engineer, Stage B step 8 (release-tree check for the bootstrap plan)

Authority: the human's Stage B report (2026-11-23), which says "Run step 8 ... now and report the result verbatim". Execution model P14-R0.

## Human-recorded values
- X (source_git_sha) = 9db297c21f67016ca607793905fc491c5515d699, source_git_clean true. Plan NN = 01.
- PSHA (plan sha256) = 15ebb395dee9de6f70906719d032ef29d9766e5943c9698574a673fefe0ae45a.
- Bootstrap plan: add=5 change=0 destroy=0. The resources are 1 aws_ecr_repository, 1 aws_ecr_lifecycle_policy and 3 aws_secretsmanager_secret.
- The approval record releases/approvals/dev-15ebb395dee9.md is committed (human-owned: read only, never write).
- Local container check passed: startupMs 175782, peak 2081497088 bytes, readyz 200. The evidence is in docs/agent-runs/phase-14/human-local-container-check.txt.

## Tasks
1. Run exactly this command, once:
   `scripts/verify-release-tree.sh --env dev --source-sha 9db297c21f67016ca607793905fc491c5515d699 --plan-sha256 15ebb395dee9de6f70906719d032ef29d9766e5943c9698574a673fefe0ae45a`
   Record the exit code and the complete output verbatim.
2. As supporting evidence only, run `git rev-parse HEAD` and `git status --porcelain`.
3. Do not read any plan file. Do not run any human-only script or any AWS command, and do not prepare the deploy command yet; the human runs the step 9 dry runs first. If the exit code is not 0, stop and report the code and output verbatim (control rule 12; no retry in another form).
4. Report: STATUS, the command, the exit code, the verbatim output, and the supporting evidence.
