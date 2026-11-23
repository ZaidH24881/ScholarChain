# Work order 29: deploy-engineer, release-tree check for plan 07 and the dry-run and deploy commands

Authority: the human's Stage C report (2026-11-23): "Run the release-tree check, then give me the dry-run and deploy commands for plan 07." Also P14-R0, rulings C1, F1 and F2.

## Human-recorded values
- Plans 04, 05 and 06 are void; their text files were moved out of the repository.
  - Plan 05 had a transient S3 refresh read error. The bucket exists, and the state is intact.
  - Plan 06 was interrupted.
- Z (source_git_sha) = d2018e63ecc6dcbfd64734ec2e8ea3ecb6de832f.
- Plan 07:
  - PSHA7 = 3ae45c822e89d29bd14d22623a8eb1c5a7b6363a09e9fda3ac909b660f59f880;
  - add=2 change=1 destroy=1 (dashboard create, task definition replace, ECS service in place), stateful 0;
  - credential mode profile.
- The package at Z is releasable: target/package/d2018e63ecc6/package-manifest.json, sha256 24101d37...
- The approval record releases/approvals/dev-3ae45c822e89.md is committed. It is human-owned: read only.
- Text files you may read: docs/agent-runs/phase-14/plan-summary-07.txt, plan-output-07.txt and plan-normalized-07.txt. Never read a .tfplan file or terraform.tfstate*.

## Tasks
1. Run once: `scripts/verify-release-tree.sh --env dev --source-sha d2018e63ecc6dcbfd64734ec2e8ea3ecb6de832f --plan-sha256 3ae45c822e89d29bd14d22623a8eb1c5a7b6363a09e9fda3ac909b660f59f880`. Report the exit code and the full output verbatim, plus `git rev-parse HEAD` and `git status --porcelain`. Stop on a non-zero exit.
2. From plan-summary-07.txt, quote and confirm:
   - the sha256 equals PSHA7;
   - git sha Z, with source_git_clean true;
   - the image tag is Z;
   - account and region;
   - add=2 change=1 destroy=1 and stateful 0;
   - the plan file path.
3. From plan-output-07.txt and plan-normalized-07.txt, confirm the action list is exactly:
   - create module.observability.aws_cloudwatch_dashboard.this;
   - replace module.runtime.aws_ecs_task_definition.query;
   - update in place module.runtime.aws_ecs_service.query.

   There must be no Cloud Map replacement (module.runtime.aws_service_discovery_service.query) and no aws_apigatewayv2_integration change. Quote the action lines.
4. From the package manifest, confirm:
   - releasable true, dirty false, approval_match true;
   - git_sha Z;
   - the sha256 starts 24101d37;
   - the data values equal the load approval record's three pinned values;
   - the image ID (report it).
5. If 1-4 pass, prepare in the work order 23 form, with Z, PSHA7, the plan 07 path and target/package/d2018e63ecc6/package-manifest.json filled in:
   - the profile-mode preamble;
   - the normal-mode dry run (`--dry-run`) and what its log must show;
   - the deploy, identical without `--dry-run`, marked for use only after READY-FOR-HUMAN-APPLY;
   - the record list;
   - the P14-R8 failure rule.

   Expected deploy effect: the ECS service rolls to the new task definition (image Z), the old revision is deregistered, and the dashboard is created. Note the brief overlap or restart of the single query task (D5/D7).
6. Do not run deploy.sh or any human-only script, any AWS command, or read plan binaries or state. Use `Read` and single-pattern `rg -F` only. If a command is refused, do not retry it.
