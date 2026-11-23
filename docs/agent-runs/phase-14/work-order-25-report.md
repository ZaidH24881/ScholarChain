# Work order 25 report (infra-engineer): ruling F1, recorded by the orchestrator

The agent's status was BLOCKED-ON (owner: orchestrator), only for the check.sh run. The orchestrator then ran the check, and all gates passed.

## Fix
- **Root cause.** Widget 2 ("ECS CPU and memory") built `metrics` with `flatten([...])`. That produced 12 flat strings, so AWS reported 12 × 2 = 24 errors at /widgets/2/properties/metrics/0..11. Every other widget already had the right shape.
- **Fix.** The widget now uses `concat` of per-metric arrays: CPUUtilization, MemoryUtilization, and `AWS/ECS LiveTaskCount` (ClusterName, ServiceName; Container Insights is off, so RunningTaskCount is unavailable). A NAT widget was added with three SEARCH expressions: BytesOutToDestination, ActiveConnectionCount and ErrorPortAllocation.
- **Unchanged.** API latency and errors and Neptune CPU were already there. No other Terraform changed: no variables, IAM or other resources.
- **Files:** infra/terraform/modules/observability/main.tf (+20/-5), infra/terraform/tests/dashboard.tftest.hcl (new), scripts/check.sh (gate `dashboard-shape`, +13/-1).

## Offline test
- `terraform test` runs with `mock_provider "aws"` and `command = plan`, in-memory state, and no AWS call.
- Before the fix: 0 passed, 2 failed. After the fix: 2 passed, 0 failed.

## Orchestrator check
`/bin/bash scripts/check.sh --skip-sbt`: every STEP OK, including:
- record-parsing 11/0;
- credential-modes 37/0;
- terraform-fmt, init and validate;
- dashboard-shape ("Success! 2 passed, 0 failed.");
- hooktest 334/0.

The only gates skipped were the sbt ones; no Scala changed.

## Failure analysis (deploy-03.txt against plan-normalized-03)
- 168 planned creates: 167 created, 1 failed (module.observability.aws_cloudwatch_dashboard.this), 0 skipped.
- Created resources include the Neptune cluster and instance, the NAT, the ECS task definition and service (image tag Y), autoscaling, 6 alarms and 2 metric filters.

## Predicted plan-04 counts
Inferred from code; the real plan is authoritative.
- **Expected: add=2, change=1, destroy=1, stateful 0.**
  - add: the dashboard, plus the replacement task definition (the new commit means a new image tag, and task definitions are immutable);
  - change: the ECS service, updated in place;
  - destroy: the old task definition revision. It is not a stateful type.
- This differs from F1's "0 destroy" only because Terraform counts a replace as add + destroy. No stateful resource is touched.

## Risks
- The test checks structural shape only. PutDashboard may still validate more on the server side, for example metric names.
- The NAT SEARCH matches every NAT in the account and Region; today that is only the dev NAT.

Refusals: rows 35-37.
