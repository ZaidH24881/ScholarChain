# Phase 12, work order 05 report (infra-engineer), recorded by the orchestrator

STATUS: COMPLETE. No refusals. No script was executed. No AWS calls.

## Changes
- **New output:** `outputs.tf` adds `emr_security_group_ids` = { primary, core, service_access }. `run-bounded-pipeline.sh --terraform-outputs` fills the three `SC_EMR_*_SG_ID` keys from it, and still refuses a configured value that conflicts. The example config uses `FROM_TERRAFORM` for these keys.
- **Managed-policy tag in the state machine:** the RunJobFlow tags now carry `for-use-with-amazon-emr-managed-policies=true`. The states-role statement `CreateTaggedCluster` (exception E2) gains a matching `aws:RequestTag` condition, built from the same tag map.
- **Managed-policy tag on the VPC:**
  - The VPC now carries the managed-policy tag. On emr-spark-8 private-subnet clusters, EMR creates its service interface endpoint in the VPC, and `AmazonEMRServicePolicy_v2` allows `ec2:CreateVpcEndpoint` only on a tagged VPC.
  - Side effect: the tag also allows EMR to create default EMR security groups in the VPC. That is unused, because all three groups are always passed.
- **Docs:**
  - The README "How to plan" section now matches `plan.sh`.
  - `iam-review.md` documents the v2 tag check resource by resource.
  - `security-scan.md` corrects the severity split: CRITICAL 2, HIGH 4, MEDIUM 1, LOW 7, still 14 findings and none new.
- **Lock file:** unchanged. It has the darwin_arm64 `h1:` hash plus 16 `zh:` hashes, and `init -lockfile=readonly` succeeded.

## Orchestrator re-verification (2026-11-20, after WO 05)
- `terraform fmt -check -recursive infra/terraform`: exit 0.
- `terraform -chdir=infra/terraform validate -no-color`: "Success! The configuration is valid."
- `bash -n` passes on all 9 shell files under `scripts/`.
- `shellcheck -x scripts/*.sh scripts/lib/common.sh`: clean.

## Risks
1. EMR creates its own service interface endpoint, outside Terraform. Whether EMR deletes it when the cluster ends is unconfirmed.
   - If it stays, it costs about $0.01/h plus data (unverified).
   - If it stays, it also blocks the destroy of the subnet, the security group, and the VPC.
   - For the review: check that `cleanup.sh` inventories and removes VPC endpoints in the project VPC, and that the cost estimate mentions this endpoint.
2. The alternative, an EMR endpoint managed by Terraform, was not chosen: P12-R4 b rules out interface endpoints unless justified.
