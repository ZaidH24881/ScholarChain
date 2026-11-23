# Work order 27: infra-engineer, make aws_service_discovery_service.query stable (ruling F2)

Authority: docs/agent-runs/phase-14/human-rulings.md, "Ruling F2". Read it; it is binding. Neptune and the NAT are billing, so be quick and keep the diff minimal.

## Inputs
These are text files; never read a .tfplan file or Terraform state.
- docs/agent-runs/phase-14/plan-output-04.txt, plan-summary-04.txt and plan-normalized-04.txt: the void plan 04. Line 647 holds the Cloud Map replacement (`health_check_custom_config {} # forces replacement`). Also look at the in-place updates of aws_apigatewayv2_integration.query and aws_ecs_service.query and the attributes they change.
- infra/terraform/modules/runtime/ (aws_service_discovery_service.query and its consumers) and the aws provider version pinned in infra/terraform.

## Tasks
1. **Diagnose** why `health_check_custom_config {}` forces replacement against the deployed service. Use the plan text and the provider docs through the terraform MCP for the pinned provider version, including `failure_threshold`, which is deprecated or computed.
2. **Fix by one of the two routes** the ruling allows:
   - lifecycle `ignore_changes = [health_check_custom_config]`; or
   - matching what AWS stores.

   Pick the one that keeps ECS custom health reporting working. ECS updates the instance health status through Cloud Map's custom health check, which needs the HealthCheckCustomConfig to exist on the service. Explain the choice: does the deployed service actually have a custom health config, and what would a later fresh create get?
3. **Explain the two in-place updates** in plan 04:
   - aws_apigatewayv2_integration.query: confirm it changes only because the Cloud Map service ARN would change under the replacement, so it disappears once the replacement is gone.
   - aws_ecs_service.query: the expected task-definition update.
4. **Audit** every aws_service_discovery_service, and any similar empty or force-new nested block, across infra/terraform, for the same pattern. List what you checked.
5. **Predict the plan-05 counts.** The ruling expects add=2 change=1 destroy=1: the dashboard, the task-definition replace, the ECS service in place, and no integration change. If you predict anything different, say why.
6. **Checks.** `terraform fmt -check`, `terraform validate`, the offline terraform tests, and `/bin/bash scripts/check.sh --skip-sbt` run in plain form with no redirect into a temporary file. If an offline test can reasonably assert the fix (for example the lifecycle setting, through a mock plan), add it; otherwise say why not.
7. Do not run plan.sh or any AWS command, read state, or commit. A refusal ends that line of work (control rule 12).
8. Report: STATUS, the diagnosis, the choice and its reasoning, files, diff, the audit list, the predicted counts, and commands with output.
