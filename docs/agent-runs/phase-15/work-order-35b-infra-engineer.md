# Work order 35b: infra-engineer, S3 egress width (follow-up to WO 35)

Read common-rules.md and work-order-35-report.md. Same territory and limits (network/main.tf, tests/emr-security-groups.tftest.hcl, docs/infra-design.md). Time-box 25 minutes.

1. AWS documents "all TCP to the S3 prefix list" as the core minimum on custom EMR-managed groups (cite the section again). P15-R19: "the minimum egress EMR requires ... plus 443 to the S3 prefix list/endpoints; justify anything wider". Widen primary-to-s3 and core-to-s3 from 443 to all TCP (tcp 0-65535) to the S3 prefix list ONLY, with the documented justification in the rule description and infra-design.md, and say the human may narrow it. Nothing else changes: still no cidr rule.
2. Update the tftest: exact port range, and it must fail if the range is narrowed or the destination is widened. Show both mutations failing, then restore.
3. Predicted counts stay add=12 change=3 destroy=3; confirm. 9 addresses unchanged.
4. Node-role question, read only: does the Terraform source give the EMR nodes a way to reach EMR's own system buckets (repo, al2023-repos, aws157-*), or does it rely on public or pre-signed access? Cite AWS docs; say unproven if so. No IAM change.
5. Gateway endpoint route: confirm by reading that the app subnet's route table is associated with the S3 gateway endpoint and the policy is the default.

fmt, validate, offline tests, report STATUS: BLOCKED-ON.
