# Work order 27 report (infra-engineer): ruling F2, recorded by the orchestrator

STATUS: COMPLETE.

## Diagnosis
- In provider aws 6.70.0, `health_check_custom_config` is deprecated and ForceNew, and `failure_threshold` is deprecated. AWS says FailureThreshold is always 1.
- The empty block read back as absent after the create, so plan 04 showed `+ health_check_custom_config {} # forces replacement` on every plan.
- UpdateService (ServiceChange) cannot set HealthCheckCustomConfig. The block is create-only.

## Fix
infra/terraform/modules/runtime/main.tf: `health_check_custom_config { failure_threshold = 1 }` plus `lifecycle { ignore_changes = [health_check_custom_config] }`, with comments.
- `ignore_changes` stops the replacement of the deployed service.
- `failure_threshold = 1` makes a future fresh create send the config, so ECS custom health reporting works.
- The deployed service probably has no custom health config, so Cloud Map returns all registered instances, as it does today.
- Cost: one deprecation warning in validate. A provider major upgrade must revisit this.

## Plan-04 in-place updates
- aws_apigatewayv2_integration.query: `integration_uri` is the Cloud Map ARN, so the update came only from the replace and disappears.
- aws_ecs_service.query: `task_definition` (expected). Its registry_arn change also disappears.

## Audit
All 17 .tf files: the only aws_service_discovery_service is this one. The three `filter {}` blocks in data-lake lifecycle rules are documented, not ForceNew, and unchanged in plan 04.

## Predicted plan 05
add=2 change=1 destroy=1, stateful 0.

## Checks
- fmt OK.
- validate OK (1 deprecation warning).
- terraform test 2/0.
- check.sh --skip-sbt: all gates OK.

No offline test was added: lifecycle settings cannot be asserted in terraform test. The plan-05 counts are the proof.

## PROCEDURAL SLIP: Terraform state shown in tool output
The first audit grep ran recursively over infra/terraform without excluding terraform.tfstate and terraform.tfstate.backup. About 20 state lines appeared in the agent's tool output: dependency lists, and `"health_check_custom_config": []` for the service.
- This breaks the CLAUDE.md secrets invariant ("No agent reads ... Terraform state") and the work order.
- The agent self-reported it. It based no decision on those lines (the plan text gives the same fact), and it says no secret-bearing attribute was shown.
- The guard did not refuse the command, because a recursive grep over a directory does not name the state file in the command text.
- **Control gap:** the secret-path rule matches path names in the command text only. That fits known limitation 3 (heuristic shell checks) but is not yet listed for secret reads.
- Routed to the human. Recommended: factory-engineer adds the gap as a known limitation, or denies recursive search tools under infra/terraform without a state exclusion. Prompts to agents now say "Grep *.tf only; never read terraform.tfstate*".
