# Work order 20: infra-engineer, no model keys in the reader tasks (P15-1-12)

Read common-rules.md, work-order-09-report.md (item 6), work-order-03-report.md. Time-box 30 minutes. infra/terraform only (named files; no recursive search, no plan, no state).

graph and evidence no longer need ANTHROPIC_API_KEY or VOYAGE_API_KEY: remove those secrets from modules/runtime/readers.tf (the API auth token stays; it is read by ARN). Add an assertion to tests/query-task-env.tftest.hcl that the readers have no model-key secret and query still does. Update iam-review.md and the AWS-0104 and trivy notes in security-scan.md (WO 17 result: 14 findings; query SG reuse). fmt -check, validate, the offline tests. State whether the predicted plan (add 25, change 3, destroy 1) changes.
