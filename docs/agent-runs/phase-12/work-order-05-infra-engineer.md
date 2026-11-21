# Phase 12, work order 05: Terraform fixes from WO 04 (before the first human plan)

Owner: `infra-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `work-order-04-report.md` risks 2 to 4; `prompt.md`.
Territory: `infra/terraform/**` and `scripts/**`. No other agent is running.

## Read first
- `docs/agent-runs/phase-12/common-rules.md` (binding: no pipes, no `head`/`tail`, plain-word `rg -F` only, never execute a script)
- `docs/agent-runs/phase-12/work-order-04-report.md`
- `infra/terraform/outputs.tf`, `modules/emr/main.tf`, `modules/workflow/main.tf`, `modules/network/main.tf`, `README.md`, and `scripts/run-bounded-pipeline.sh`, `scripts/plan.sh`

## Required
1. **EMR security group outputs.** Add an output with the EMR primary, core, and service-access security group IDs, for example `emr_security_group_ids` (an object with three named keys). Make `run-bounded-pipeline.sh --terraform-outputs` read them, so the three `SC_EMR_*_SG_ID` keys are no longer needed by hand when Terraform outputs are given. A conflicting configured value is still refused.
2. **Managed-policy tag (orchestrator confirmed at `modules/workflow/main.tf:173` and `:254`).**
   - The state machine's RunJobFlow `Tags` must include `for-use-with-amazon-emr-managed-policies = true`, as `AmazonEMRServicePolicy_v2` requires.
   - Check that every resource the EMR service role must act on carries that tag: the app subnets, the EMR security groups, and any other resource named in the AWS documentation for the v2 policy (check through aws-docs).
   - Check that the RunJobFlow request-tag condition in the states role (exception E2) is consistent with the tags the state machine sends.
3. **Init consistency.**
   - Make `infra/terraform/README.md` "How to plan" match what `plan.sh` actually runs.
   - Make sure `.terraform.lock.hcl` has hashes for darwin_arm64 (the human's Mac), so `init -lockfile=readonly` succeeds. Check with `terraform -chdir=infra/terraform providers lock -platform=darwin_arm64 -platform=linux_amd64 -platform=linux_arm64` only if hashes are missing, and report what changed.
4. Re-run and report the exact output:
   - `terraform fmt -check -recursive infra/terraform`
   - `terraform -chdir=infra/terraform validate -no-color`
   - `trivy config --tf-vars infra/terraform/environments/dev.tfvars infra/terraform` (no pipes; update `security-scan.md` if anything changes)
   - `bash -n` and `shellcheck -x` on each script you changed, one Bash call each
   
   Update the expected add/change/destroy counts if they change.

## Report
Use your role's report contract.
