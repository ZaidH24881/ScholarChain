# Phase 12, work order 11: PutAutoTerminationPolicy on the Step Functions role (rulings-04 item 1)

Owner: `infra-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `docs/agent-runs/phase-12/human-rulings-04.md` item 1 (verbatim, binding).
Territory: `infra/terraform/**` only. factory-engineer runs WO 12 in parallel on `docs/agents.md`, `CLAUDE.md`, and `.claude/**`.

## Read first
- `docs/agent-runs/phase-12/common-rules.md` (binding: no pipes, no compound commands, plain-word `rg -F` only)
- `docs/agent-runs/phase-12/human-rulings-04.md`
- `docs/agent-runs/phase-12/work-order-09-report.md` (risk 1)
- `infra/terraform/modules/workflow/main.tf` (the states role policy), `docs/iam-review.md` section 7

## Required
1. Add `elasticmapreduce:PutAutoTerminationPolicy` to the Step Functions (states) role, scoped as tightly as EMR supports:
   - Resource: clusters in this account and region only (`arn:<partition>:elasticmapreduce:<region>:<account>:cluster/*`).
   - Condition: the project tag condition, if EMR honours it on this action. Check the Service Authorization Reference (aws-docs `search_table` on the EMR actions table) for the resource types and condition keys that `PutAutoTerminationPolicy` supports, for example whether `aws:ResourceTag/...` or `elasticmapreduce:ResourceTag/...` applies. Use the key that is listed; if none is listed, use the resource scope only and say so.
   - Do not add `PutManagedScalingPolicy` unless the same reference or the managed scaling guide says RunJobFlow with a managed scaling policy needs it. If it does, scope it the same way and cite the source. Otherwise state that it is not needed and why.
2. Document in `iam-review.md` section 7 and `infra-design.md` 3.2 which condition applies, with the source URL.
3. Run and report the exact output:
   - `terraform fmt -check -recursive infra/terraform`
   - `terraform -chdir=infra/terraform validate -no-color`
   - `trivy config --tf-vars infra/terraform/environments/dev.tfvars infra/terraform` (update `security-scan.md` if anything changes)
   
   Confirm the expected plan-02 counts (an in-place policy content change; it should stay add=173 change=0 destroy=0).

## Report
Use your role's report contract.
