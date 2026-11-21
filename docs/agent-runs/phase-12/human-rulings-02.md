Rulings on the open Phase 12 decisions:

1. P12-R7 clarified: the CLAUDECODE refusal applies ONLY to scripts that change AWS state or spend money: deploy.sh, rollback.sh, run-bounded-pipeline.sh, cleanup.sh, and package.sh only if it pushes to ECR. Local build and test scripts (check.sh, and package.sh if it only builds locally) must run under agents. Remove the refusal from them, and confirm the sbt full-check path still works for agents. In the script-authority table, the executor of AWS-mutating scripts is the human. Agents prepare the commands, read the outputs, and verify. Update docs/agents.md and the table accordingly (constitutional; I ratify at the gate).

2. EMR service-linked role: do NOT grant iam:CreateServiceLinkedRole to the Step Functions role. Instead, deploy.sh (human-run) or the Phase 14 runbook creates it once, idempotently: aws iam create-service-linked-role --aws-service-name elasticmapreduce.amazonaws.com, treating "already exists" as success. Document it in infra-design.md.

3. infra-engineer AWS access: keep the role file's narrower read-only setting. Narrower wins; CLAUDE.md's "may, when a work order authorizes" wording is consistent with it. No change.

4. Neptune unlimited CPU credits: accept. Add one CloudWatch alarm on Neptune CPUUtilization above 80% for 30 minutes (within the 10-alarm budget), and state the risk in cost-estimate.md. I am verifying the Neptune and NAT prices and the free-trial eligibility myself before sign-off.

5. EMR-created VPC endpoint: yes. The reviewer verifies that cleanup.sh finds and removes EMR-created VPC endpoints (and any EMR-managed security groups) before the network teardown, and that smoke-test.sh reports any left after a cluster terminates.

Script-only changes do not alter the plan. I am running plan-01 now. If any Terraform file changes because of these rulings, I will run plan-02 before the gate.
