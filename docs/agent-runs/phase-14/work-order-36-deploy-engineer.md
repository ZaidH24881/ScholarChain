# Work order 36: deploy-engineer, release-tree check for plan 08 and the dry-run and deploy commands

Authority: the human's Stage C report (2026-11-23). The procedure is identical to work order 29, applied to plan 08. Read docs/agent-runs/phase-14/work-order-29-deploy-engineer.md for the task list and constraints, and substitute these values.

## Human-recorded values
- Z = 633efd9d4b1ebd0bec7223a785a6082e40d07392.
- Package: target/package/633efd9d4b1e/package-manifest.json, sha256 starting 1f3473a0, releasable.
- F4 local check passed: docs/agent-runs/phase-14/human-local-container-check-f4.txt. It showed a /tmp volume, the audit dir owned by 10001, uid 10001, a read-only root, ready=true, startupMs 200615, readyz 200, peak 2359660544. Read it and confirm these lines.
- Plan 08:
  - PSHA8 = cdf8704e5615fc60a0322df790904ffa451408531fe7ec2a3cb4c00591e12988;
  - add=1 change=1 destroy=1 (task definition replace, ECS service in place), stateful 0;
  - profile mode.
- The approval record releases/approvals/dev-cdf8704e5615.md is committed.
- Secrets were verified by the human: anthropic 106 chars, voyage 46, api-auth-token 64, all AWSCURRENT. Record lengths only.
- Text files you may read: plan-summary-08.txt, plan-output-08.txt and plan-normalized-08.txt.

## Tasks
1. Run `scripts/verify-release-tree.sh --env dev --source-sha 633efd9d4b1ebd0bec7223a785a6082e40d07392 --plan-sha256 cdf8704e5615fc60a0322df790904ffa451408531fe7ec2a3cb4c00591e12988` once, and report its full output verbatim.
2. Confirm the plan summary values and the action list:
   - replace module.runtime.aws_ecs_task_definition.query;
   - update in place module.runtime.aws_ecs_service.query.

   Nothing else may change. In particular, Cloud Map, the integration and the dashboard must be no-op. In the task-definition diff, check that SCHOLARCHAIN_EMBEDDING_MODEL_VERSION goes from CHANGE_ME to ems1-8904872500bf63ee and the image tag goes to Z. Quote those lines.
3. Confirm the package manifest: releasable, not dirty, approval_match, git_sha Z, the sha256, data values equal to the load record, and the image ID.
4. If 1-3 pass, prepare the work order 29 form with Z, PSHA8, `PLAN=infra/terraform/plans/dev-08-${Z:0:12}.tfplan` and the manifest path:
   - preamble A;
   - dry run B, with what its log must show;
   - deploy C, for use only after READY-FOR-HUMAN-APPLY;
   - record list D;
   - failure rule E.

   For the verify step: the task now starts and verifies its data before ready, which took about 200 s locally at 0.5 vCPU. State whether deploy.sh's verify waits long enough (ECS wait 1200 s; healthz versus readyz), from deploy.sh's own text.
5. Use Read, and single-pattern `rg -F` only. Do not run deploy.sh or any human-only script, any AWS command, or read a .tfplan or state file. If a command is refused, do not retry it.
