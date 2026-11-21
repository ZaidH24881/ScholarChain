# Phase 12, work order 06: rulings-02 changes to scripts and Terraform

Owner: `infra-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `docs/agent-runs/phase-12/human-rulings-02.md` items 1, 2, 4, and 5 (verbatim, binding).
Territory: `scripts/**` and `infra/terraform/**`. factory-engineer is editing `docs/agents.md` and `.claude/**` in parallel (work order 07); do not touch those files.

Note: the human is running plan-01 now. Item 3 below changes Terraform, so the human will run plan-02 afterwards. Do not run any plan.

## Read first
- `docs/agent-runs/phase-12/common-rules.md` (binding: no pipes, no `head`/`tail`, plain-word `rg -F` only, never execute a script)
- `docs/agent-runs/phase-12/human-rulings-02.md`
- `docs/agent-runs/phase-12/work-order-04-report.md` and `work-order-05-report.md`

## Target script-authority mapping (work order 07 writes it into `docs/agents.md`; match it in `scripts/README.md`)
| Script | Executors | CLAUDECODE refusal |
|---|---|---|
| check.sh | `*` (agents and orchestrator) | none |
| plan.sh | infra-engineer (the human runs it in Phase 12) | none |
| package.sh | infra-engineer, deploy-engineer (local build only, no push) | none |
| smoke-test.sh | infra-engineer, deploy-engineer, incident-responder | none |
| deploy.sh, rollback.sh, run-bounded-pipeline.sh, cleanup.sh | human only (outside Claude Code); agents prepare commands, read outputs, verify | yes |

## Required
1. **Item 1.** Remove the CLAUDECODE refusal from `check.sh` and `package.sh`.
   - Confirm by reading that `package.sh` never pushes to ECR or calls AWS. If any push or AWS call exists, remove it, because pushing belongs in `deploy.sh`.
   - Keep the refusal in `deploy.sh`, `rollback.sh`, `run-bounded-pipeline.sh`, and `cleanup.sh`.
   - Make sure `check.sh` works when an agent or the orchestrator runs it:
     - it calls `sbt check` the same way as the standing practice (foreground, `-batch`, from the repository root);
     - it starts no second JVM;
     - it does not trip the hooks: for example it must not run any `scripts/` file other than through its own process, and must not need network AWS access;
     - it reports a clear STEP marker for each sub-check.
   - Update every script header and `scripts/README.md` to the table above. The header must say that the human executes the AWS-mutating scripts and that agents prepare the commands and read and verify the outputs.
2. **Item 2.**
   - Do NOT add `iam:CreateServiceLinkedRole` to the Step Functions role.
   - In `deploy.sh` (human-run), add an idempotent step: `aws iam create-service-linked-role --aws-service-name elasticmapreduce.amazonaws.com`. When the role already exists (InvalidInput "has been taken in this account"), that counts as success, after a read-only confirmation with `aws iam get-role --role-name AWSServiceRoleForEMRCleanup`. Every other error fails with evidence.
   - Document this in `infra/terraform/docs/infra-design.md` (and the README runbook) as the Phase 14 one-time step.
3. **Item 4.** Add one CloudWatch alarm in the observability module: Neptune `CPUUtilization` above 80 percent for 30 minutes, for example period 300 with 6 of 6 evaluation periods, or a single 1800-second period. Use the same alarm action pattern as the existing alarms.
   - Confirm the total stays at or below 10 alarms, counting the 2 AWS-managed target-tracking alarms.
   - State the unlimited CPU-credit risk and this alarm in `cost-estimate.md`.
4. **Item 5.**
   - `cleanup.sh` must, before the network teardown (before the Terraform destroy apply, or before the VPC delete), find and remove:
     - every VPC endpoint in the project VPC that Terraform does not manage (the EMR-created service endpoint; identify it by VPC ID and not by the Terraform state addresses, and list it in the inventory first);
     - every EMR-managed security group (`ElasticMapReduce-*` names or EMR tags) in the project VPC. Revoke the cross-group rules first, because EMR groups reference each other.
     
     After those deletions, wait until the endpoints are gone. Then the existing billable-leftover check must include VPC endpoints.
   - `smoke-test.sh` must report (read-only, as WARN plus a non-zero summary flag or a clearly marked check) any interface endpoint or EMR-managed security group left in the project VPC while no project EMR cluster is active.
   - Mention the endpoint's hourly cost in `cost-estimate.md`, marked as an estimate.
5. Run and report the exact output:
   - `terraform fmt -check -recursive infra/terraform`
   - `terraform -chdir=infra/terraform validate -no-color`
   - `trivy config --tf-vars infra/terraform/environments/dev.tfvars infra/terraform` (update `security-scan.md` if anything changes)
   - `bash -n` and `shellcheck -x` on every script, one Bash call each
   
   Give the new expected add count (it should be plus 1 for the alarm).

## Report
Use your role's report contract.
