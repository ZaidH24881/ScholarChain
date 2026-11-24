# Work order 41: infra-engineer, review round 6 minors

Read common-rules.md and review-report.md (Round 6). Time-box 45 minutes. Write only infra/terraform/tests/emr-security-groups.tftest.hcl, infra/terraform/modules/network/main.tf (comments only), infra/terraform/docs/infra-design.md, scripts/check.sh. No resource change: predicted counts stay add=12 change=3 destroy=3.

1. P15-6-1: give the two gateway endpoints different mock prefix-list IDs so a swap of s3 and dynamodb fails; compare counts or sorted lists so a duplicate map key fails; narrow the header claim to what the test proves (the two resources), or also check that no other rule resource targets the EMR groups if that is possible in a tftest. Show the swap mutation and the duplicate-key mutation failing, then restore.
2. P15-6-2: make the test a gate in scripts/check.sh next to the existing tftests (10d), same style, no weakening of others. `bash -n` and shellcheck if available. The human runs the full check through the orchestrator.
3. P15-6-5: correct the contradictory header comment.
4. P15-6-3: one short paragraph in infra-design.md: rollback.sh accepts only ECS changes; a partly applied SG change needs another cycle; after a full apply an image rollback leaves the SG rules.
5. AWS documents that EMR auto-termination needs its metrics collector to reach a public API Gateway endpoint (https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-auto-termination-policy.html). Our nodes have no internet egress, so the IdleTimeout=600 of P15-R10 may not work. Add a sentence to infra-design.md (unproven; other bounds: --auto-terminate after the last step, the step timeout, the script's maximum-runtime termination). Do NOT add an egress rule: that is the human's decision.
   Also read that page's 9443 note against emr-man-sec-groups (emr-spark-8 uses 443): state which applies and cite.

Report STATUS: BLOCKED-ON (review, full check).
