# Work order 26: code-reviewer, quick review of the ruling F1 dashboard diff only

Scope: only these changes, as the human directed:
- infra/terraform/modules/observability/main.tf: the dashboard locals and widgets, +20/-5;
- infra/terraform/tests/dashboard.tftest.hcl: new;
- scripts/check.sh: gate 10b `dashboard-shape` and its header text.

Context: docs/agent-runs/phase-14/human-rulings.md, "Ruling F1"; docs/agent-runs/phase-14/deploy-03.txt (the AWS error); docs/agent-runs/phase-14/work-order-25-infra-engineer.md.

Owner's account:
- **Root cause.** Widget 2 used `flatten([...])`, which merged the per-metric arrays into 12 flat strings (12 × 2 = 24 errors). The fix uses `concat` of per-metric arrays.
- **Additions.** An `AWS/ECS` `LiveTaskCount` metric, because Container Insights is off, and a NAT widget with three SEARCH expressions.
- **Offline test.** `terraform test` with `mock_provider "aws"` and `command = plan`. It failed on the old body (0 passed, 2 failed) and passes on the new one (2 passed).

Orchestrator-run evidence: `/bin/bash scripts/check.sh --skip-sbt`:
- `STEP dashboard-shape OK` ("Success! 2 passed, 0 failed.");
- terraform fmt and validate OK;
- shell-lint OK;
- every gate passed apart from the skipped sbt gates.

Questions:
1. Does every widget's `metrics` now conform to the CloudWatch dashboard body structure? Entries are `[ns, metric, dim, val, ..., {options}]` or `[{expression, id, label}]`. Do expression entries carry the required `id`, and is SEARCH syntax valid? Are `region`, `period`, `stat` and `yAxis` valid?
2. Are the dimensions right? LiveTaskCount takes ClusterName and ServiceName in AWS/ECS. Is the NAT SEARCH schema `{AWS/NATGateway,NatGatewayId}` correct for those metric names?
3. Would the test fail if a flat list came back in any widget? Is it offline only, with no provider credentials, no state read and no AWS call? Does `mock_provider` need anything that check.sh's `init -backend=false -lockfile=readonly` does not provide?
4. Is the change confined to the dashboard, with no other resource, variable or IAM change?
5. Are the predicted plan-04 counts plausible from the code: add=2 (the dashboard plus the replaced task definition), change=1 (the service), destroy=1 (the old task definition revision), stateful 0? Is any created stateful resource touched?

Return APPROVE or REQUEST_CHANGES with findings (file:line, severity, owner). Do not review outside this diff. Be quick: AWS resources are billing.
