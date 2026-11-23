# Work order 28 report (code-reviewer): ruling F2 diff, recorded by the orchestrator

VERDICT: APPROVE, with no findings.

- **The replacement is stopped for the deployed service.** `ignore_changes` keeps the state value, and the plan-04 cause was the one config/state difference (plan-output-04.txt:647).
- **`failure_threshold = 1` is valid** for the API (range 1-10, stored as 1). It is ignored on the deployed service.
- **ECS registration and API routing are unaffected.** The service ARN is unchanged, so registry_arn (main.tf:380) and integration_uri (main.tf:601) are stable.
- **The plan-04 explanation is consistent.** Plan 04 was add=3 change=2 destroy=2; minus the Cloud Map replace and the integration update gives add=2 change=1 destroy=1.
- **The audit is complete.** Only the three data-lake `filter {}` blocks remain, and they are stable.

## Orchestrator verification
`/bin/bash scripts/check.sh --skip-sbt` after the diff: every STEP OK. terraform-validate passed with the expected deprecation warning, and dashboard-shape passed 2/0.

## Carried notes
- **For the deployment report:** the deployed Cloud Map service will not get HealthCheckCustomConfig unless it is recreated, so ECS custom health reporting does not apply to it. The comment at main.tf:312-315 reads as if it does.
- **Phase 15 (infra-engineer):** the plan-04 task-definition diff also shows hostPort, systemControls, volumesFrom and volume normalization drift (plan-output-04.txt:604-632). That may force a task-definition replace even without an image-tag change. It is a perpetual-diff candidate.
