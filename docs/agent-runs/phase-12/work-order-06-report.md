# Phase 12, work order 06 report (infra-engineer), recorded by the orchestrator

STATUS: COMPLETE. No refusals. No script was executed. No AWS calls.

## Changes
- **Item 1 (agent refusal):**
  - Removed the CLAUDECODE refusal from `check.sh` and `package.sh`. package.sh was read in full: it runs sbt, `docker build`, and `docker image inspect` only, with no AWS call, ECR login, or push.
  - `check.sh` runs one foreground `sbt -batch check`, executes no other script, and makes no AWS call. `--skip-sbt` is for agents other than the orchestrator.
  - The refusal is kept in deploy, rollback, run-bounded-pipeline, and cleanup. Their headers now say the human executes them, and agents prepare the commands and verify the output.
- **Item 2 (EMR service-linked role):** `deploy.sh` has a new step `emr-service-linked-role`.
  - It runs `create-service-linked-role` for EMR. "has been taken in this account" counts as success.
  - It then confirms the role read-only with `get-role AWSServiceRoleForEMRCleanup` and a path check.
  - The Step Functions role gets no grant.
  - Documented in `infra-design.md` 3.3 and the README runbook.
- **Item 4 (Neptune CPU alarm):** new alarm `neptune_cpu_sustained` (CPUUtilization above 80, 6 x 300 s).
  - It is gated `count = worker_enabled ? 0 : 1`. A Neptune CPU alarm already existed (80% for 15 minutes), and the worker's two alarms would otherwise make 11.
  - dev: 7 module alarms + 2 target-tracking alarms = 9.
  - The CPU-credit risk is stated in `cost-estimate.md` 3.1.
  - **Human decision requested:** keep the gated second alarm, or change the existing alarm to 30 minutes, which keeps add=172.
- **Item 5 (EMR network leftovers):**
  - `cleanup.sh` has new steps `inventory-emr-network` and `remove-emr-network`. The removal runs after the EMR terminate and before the destroy:
    1. delete the VPC endpoints, then wait;
    2. revoke the group-referencing rules;
    3. delete the EMR-managed security groups, retried on DependencyViolation.
  - Terraform-managed IDs from the destroy plan are excluded.
  - The verify step now counts every VPC endpoint.
  - `smoke-test.sh` has a new read-only step `emr-network-leftovers`, which prints `RESULT emr_network_leftovers=<n>` and does not change the exit status.
  - The cost estimate adds the EMR endpoint: about $0.01 per AZ-hour plus data (estimate, unverified).

## Validation (agent-reported)
- fmt -check: exit 0.
- validate: Success.
- `bash -n` and `shellcheck -x`: clean on all 9 files. cleanup.sh was re-checked after a self-found variable-scoping fix.
- trivy: the same 14 findings, none new.
- Expected plan-02: add=173 change=0 destroy=0.

## Orchestrator correction (B08-8, verified)
Plan-01 (17:57:45 CST) was made after the WO 06 alarm edit (17:56:04 CST), so its add=172 already includes `neptune_cpu_sustained[0]`. The "expected plan-02 add=173" above is wrong. The retune alternative would give 171, not 172.

## Risks
- Every new CLI call and jq filter is untested live.
- The EMR security-group match is mainly by the name `ElasticMapReduce-*`. The EMR tag convention is unconfirmed.
- smoke-test.sh now needs EMR and EC2 describe calls. If one fails, the whole smoke test stops.
- Process deviation: one compound command (`fmt -check; echo`). It was not refused.
