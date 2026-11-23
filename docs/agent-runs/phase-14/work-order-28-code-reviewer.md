# Work order 28: code-reviewer, quick review of the ruling F2 diff only

Scope: infra/terraform/modules/runtime/main.tf, the `aws_service_discovery_service.query` block only. The owner's diff:
- `health_check_custom_config {}` becomes `health_check_custom_config { failure_threshold = 1 }`;
- `lifecycle { ignore_changes = [health_check_custom_config] }` is added;
- comments are added.

Context: docs/agent-runs/phase-14/human-rulings.md, "Ruling F2"; docs/agent-runs/phase-14/plan-output-04.txt, around lines 570-720 (the void plan 04: the Cloud Map replace, plus the integration and ECS service updates).

Owner's account:
- In provider aws 6.70.0, `health_check_custom_config` is deprecated and ForceNew, and `failure_threshold` is deprecated ("always set to 1" per API_HealthCheckCustomConfig).
- The empty block read back as absent after the create, which gives a perpetual replace. UpdateService (API_ServiceChange) cannot change HealthCheckCustomConfig.
- `ignore_changes` stops the replacement. `failure_threshold = 1` makes a fresh create send the config, so ECS custom health reporting works on future creates.
- The integration update (integration_uri equal to the Cloud Map ARN) and the service's registry_arn change both come only from the replacement, so they disappear.
- Predicted plan 05: add=2 change=1 destroy=1.
- Audit: this is the only aws_service_discovery_service. The three `filter {}` blocks in data-lake lifecycle rules are a different, documented pattern.
- `terraform validate` passes with one deprecation warning. The offline tests pass 2/2, and check.sh --skip-sbt passes all gates.

Questions:
1. Does the diff stop the replacement for the deployed service in every case?
2. Is `failure_threshold = 1` valid for this provider version and API (range 1-10)? Could it itself cause a create or apply error, or a diff?
3. Is ECS service registration and API Gateway routing unaffected for the deployed service, which probably has no custom health config?
4. Is the explanation of the two in-place updates consistent with the plan-04 text? Is the predicted plan-05 count of add=2 change=1 destroy=1 plausible?
5. Does any other resource in infra/terraform have a ForceNew empty-block pattern the audit missed? Use Grep on *.tf files only, and never read terraform.tfstate*.

Return APPROVE or REQUEST_CHANGES with findings (file:line, severity, owner). Be quick: AWS resources are billing.
