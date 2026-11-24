# Security scan (Phase 12, work orders 01, 03, 05, and 09)

Tool: `trivy config` 0.76.2 (default checks).

- Work order 01: `trivy config infra/terraform` (variable defaults): **13 findings** in 8 files, 0
  in the root files. CRITICAL 2, HIGH 5, MEDIUM 0, LOW 6. With the then-named `course.tfvars`:
  **14 findings** (the 13 plus AWS-0024).
- Work order 03 re-run (2026-11-20, after the `dev` rename, the ruling-Q3 IAM writes, the gated
  worker-task role, and the state-machine failure paths):
  `trivy config --tf-vars infra/terraform/environments/dev.tfvars infra/terraform` (the planned
  environment): **14 findings** in 8 files, 0 in the root files. CRITICAL 2, HIGH 5, MEDIUM 1,
  LOW 6. The same 14 checks on the same resources as before: **no new or changed finding**. The
  new IAM statements (conditional DynamoDB writes on two tables, the conditional reports-prefix
  `PutObject`) and the Parallel/Retry/Catch definition raised nothing. trivy warned that
  `image_tag` has no value (it is passed on the command line by plan.sh); that is not a finding.
- Work order 05 re-run (2026-11-20, after the `emr_security_group_ids` output, the managed-policy
  tag on the state machine's cluster `Tags` and in the `RunJobFlow` request-tag condition, and the
  managed-policy tag on the VPC): same command, **14 findings** in 8 files, 0 in the root files,
  the same 14 checks on the same resources as the table below: **no new or changed finding**
  (only line numbers moved). Severity split, recounted from this run's output: CRITICAL 2
  (#8, #9), HIGH 4 (#1, #3, #4, #7), MEDIUM 1 (#14), LOW 7 (#2, #5, #6, #10, #11, #12, #13). The
  earlier "HIGH 5, LOW 6" split in the two entries above was a miscount of the same 14 findings.
- Work order 09 re-run (2026-11-20, after the always-created loader-task role and its policy, the
  validated `deployment_trusted_role_arns` trust of the deployment role, `s3:GetObject` on the
  reports prefix for the query task, the retuned single Neptune CPU alarm, the `CheckSteps` Map and
  the `States.DataLimitExceeded` catch in the state machine, the `source_git_*` variables and
  outputs, and `force_destroy` on the Cloud Map service): same command, **14 findings** in 8
  files, 0 in the root files, the same 14 checks on the same resources as the table below: **no
  new or changed finding** (only line numbers moved). Severity split: CRITICAL 2, HIGH 4, MEDIUM
  1, LOW 7. trivy warned that `deployment_trusted_role_arns` and `image_tag` have no value (plan.sh
  passes both on the command line); that is not a finding.
- Phase 14, work order 11 re-run (2026-11-21, after T1 (no module `depends_on` on `runtime`), T2
  (output `loader_security_group_id`), T3 and the 512/3072 task size, the health-check grace variable
  (0, omitted, ruling G1), the serving and prompts env on the query container, and D6 (no tag condition on
  `SetAutoTerminationPolicy`)): `trivy config --skip-dirs infra/terraform/plans --tf-vars
  infra/terraform/environments/dev.tfvars infra/terraform`. **14 findings** in 8 files, 0 in the
  root files, the same 14 checks on the same resources as the table below: **no new or changed
  finding**. Severity split: CRITICAL 2, HIGH 4, MEDIUM 1, LOW 7. The D6 change raised nothing
  (trivy has no check for a missing condition on a resource-scoped action; it is reviewed in
  iam-review.md, section 7). `--skip-dirs infra/terraform/plans` is now part of the command:
  without it trivy also parses the saved `*.tfplan` files under `plans/` as plan snapshots, and
  plan files are not to be read by agents (Phase 14 common rules). A first run in this work order
  omitted the flag and so parsed them (only the last 40 lines were shown: an AWS-0017 finding on
  the pipeline log group from a plan snapshot, beside the same finding from the source); disclosed
  in the work order 11 report.
- Phase 15, work order 17 re-run (2026-11-23, after the graph and evidence services): **14
  findings**, the same checks and resources as the table below, per the work order 17 report
  (`docs/agent-runs/phase-15/work-order-17-report.md`). The run used `--skip-files
  "**/*.tfstate*"`; whether that flag keeps trivy from opening state files is unverified (disclosed
  there). Not a new finding, but a wider use of an accepted one: the graph and evidence tasks reuse
  the query security group, so findings #8, 9 (AWS-0104) now also cover them; that acceptance needs
  fresh human review at plan sign-off.
- Phase 15, work order 20 (the readers' model-key secrets removed): **trivy was not re-run**.

None is fixed by a code change: each is required by the work order's rulings or by the
application's external dependencies. Each is accepted below with a written reason; the human
confirms the acceptance at plan sign-off.

| # | Check | Severity | Resource | Triage | Reason |
|---|---|---|---|---|---|
| 1 | AWS-0132 S3 bucket not encrypted with a customer-managed key | HIGH | `module.data_lake.aws_s3_bucket_server_side_encryption_configuration.this` (7 buckets) | Accepted | P12-R4 a: SSE-S3 (AWS-managed keys), no customer-managed KMS keys. The logs bucket is a server-access-log destination, for which SSE-KMS is not supported anyway. Data is public scholarly metadata. |
| 2 | AWS-0025 DynamoDB table without a customer-managed key | LOW | `module.dynamodb.aws_dynamodb_table.this` (16 tables) | Accepted | P12-R4 a: AWS-owned keys (DynamoDB default encryption at rest). |
| 3 | AWS-0137 EMR at-rest encryption not enabled | HIGH | `module.emr.aws_emr_security_configuration.this` | Accepted | S3 data is encrypted by the bucket default (SSE-S3). The security configuration's at-rest settings are EMRFS settings, and emr-spark-8.0.0 has no EMRFS (CLAUDE.md, S3A only). Local-disk encryption needs a KMS key ARN (customer-managed key, P12-R4 a). Clusters are transient (idle termination at most 900 s), in private subnets, and process public data. |
| 4 | AWS-0138 EMR in-transit encryption not enabled | HIGH | `module.emr.aws_emr_security_configuration.this` | Accepted | In-transit encryption needs a PEM certificate bundle in S3 and its private key, i.e. a secret outside Secrets Manager management. Traffic is node-to-node inside one private subnet of a transient single-tenant cluster; S3 traffic uses TLS (S3A and the bucket TLS-only policies). Revisit for a persistent environment. |
| 5 | AWS-0098 Secret uses the default key | LOW | `module.identity.aws_secretsmanager_secret.this` (3) | Accepted | P12-R4 a: the AWS-managed key `aws/secretsmanager`. Values are put in out of band in Phase 14. |
| 6 | AWS-0017 Log group not encrypted with a CMK | LOW | `module.neptune.aws_cloudwatch_log_group.audit` | Accepted | CloudWatch Logs encrypts at rest by default; a CMK would be a customer-managed key (P12-R4 a). 7-day retention. |
| 7 | AWS-0128 Neptune cluster without a customer-managed key | HIGH | `module.neptune.aws_neptune_cluster.this` | Accepted | `storage_encrypted = true` with the AWS-managed key (P12-R4 a). |
| 8, 9 | AWS-0104 Security group egress to any IP address | CRITICAL | `module.network.aws_vpc_security_group_egress_rule.https_out["query"]`, `["worker"]` | Accepted | Port 443 only. The tasks call the Anthropic and Voyage APIs (no published fixed address ranges) and regional AWS APIs (ECR, Secrets Manager, CloudWatch Logs, S3 Vectors, Neptune control plane through the NAT; S3 and DynamoDB through gateway endpoints). Narrowing needs an egress proxy or interface endpoints (P12-R4 b: not justified at $0.01 per hour per endpoint per AZ for five services). No ingress rule uses a CIDR range. Phase 15 (fresh review pending): the `query` group is also attached to the graph and evidence tasks. They call no model API and hold no model key (work order 20), but they need HTTPS to the same regional AWS APIs, so they inherit egress to any address on 443. A separate reader group would need the same rule while AWS APIs are reached through the NAT. |
| 10 | AWS-0017 Log group not encrypted with a CMK | LOW | `module.runtime.aws_cloudwatch_log_group.this` (query, API access; worker when enabled) | Accepted | As #6. |
| 11 | AWS-0033 ECR repository not encrypted with KMS | LOW | `module.runtime.aws_ecr_repository.services` | Accepted | AES256 (AWS-managed), P12-R4 a. Tags are immutable and scanned on push. |
| 12 | AWS-0034 ECS Container Insights disabled | LOW | `module.runtime.aws_ecs_cluster.this` | Accepted | Container Insights publishes billed custom metrics; P12-R4 h keeps observability within free-tier limits. The dashboard and alarms use the free `AWS/ECS` service metrics. |
| 13 | AWS-0017 Log group not encrypted with a CMK | LOW | `module.workflow.aws_cloudwatch_log_group.pipeline` | Accepted | As #6. Execution data is not logged (`include_execution_data = false`). |
| 14 | AWS-0024 DynamoDB point-in-time recovery not enabled (dev tfvars only) | MEDIUM | `module.dynamodb.aws_dynamodb_table.this` (16) | Accepted for `dev` (the course cleanup-mode environment) | P12-R5: PITR off in the course environment, now named `dev`. The analytics tables are reloadable from the versioned S3 exports through the load gate; the registry and ledger are reloaded with them; the request-state tables hold TTL-bounded, disposable request state; the course window ends with cleanup. `persistent.tfvars.example` sets PITR on. |

Controls in place by configuration, against which trivy reported no finding: public-access blocks
on every bucket, bucket-owner-enforced ownership, versioning on the raw, curated, graph, rag, and
artifacts buckets, server access logging on every bucket but the logs bucket, TLS-only bucket and
queue policies, VPC flow logs, the default security group without rules, no public IP on launch,
ECR immutable tags and scan on push, Neptune storage encryption, IAM database authentication and
audit log export, API Gateway access logging, and no IAM policy with `*` actions.

Re-run after any change: `trivy config --skip-dirs infra/terraform/plans --tf-vars infra/terraform/environments/dev.tfvars infra/terraform`.
