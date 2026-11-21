Phase 12: create the AWS infrastructure in Terraform.

First, save this entire message verbatim to docs/agent-runs/phase-12/prompt.md, and copy docs/agent-runs/phase-11/standing-instructions.md to docs/agent-runs/phase-12/standing-instructions.md, adding the Phase 12 rulings below. All constitutional files, control rules (including 11 and 12), hooks, the one-sbt-at-a-time rule, the banned-character re-issue rule, and the Phase 11 rulings and carry-forwards remain in force.

Purpose:
Define the complete ScholarChain cloud environment as reviewed, reproducible code.

Why:
Manual cloud assembly creates drift, missing security controls, and a deployment that graders cannot reproduce. Terraform plans make intended changes visible before resources are created.

=== Work order (verbatim) ===

Use the infra-engineer agent to create the ScholarChain AWS infrastructure under infra/terraform and the approved operational scripts under scripts.

Required Terraform modules or equivalent organization:

1. Foundation
- Provider versions pinned.
- Remote state design documented.
- Required tags.
- Budget and cost-allocation tags where course accounts allow.

2. Network
- VPC in at least two Availability Zones.
- Public subnets only for approved ingress components.
- Private application and data subnets.
- Route tables, NAT or controlled egress, and VPC endpoints where justified.
- Security groups chained by service role rather than broad CIDR access.

3. Identity and encryption
- Least-privilege roles for EMR, ECS tasks, Step Functions, deployment execution, loaders, and runtime readers.
- Separate runtime and deployment permissions.
- KMS keys or approved AWS-managed encryption choices.
- Secrets Manager records referenced by ARN, never secret values in Terraform source or plans.

4. Data lake
- Raw, curated, graph, RAG, artifact, log, and report S3 buckets or prefixes.
- Versioning where needed.
- Encryption, public-access blocking, lifecycle rules, and deletion safeguards.
- Glue catalog resources when used.

5. EMR
- Hadoop and Spark applications.
- Managed scaling or instance-fleet policy.
- Log and bootstrap configuration.
- Bounded default capacity.
- Spot task capacity only when failure behavior is handled.

6. DynamoDB
- Required tables and indexes.
- On-demand or autoscaled provisioned capacity with justification.
- Point-in-time recovery where appropriate.

7. Neptune
- Cluster or serverless configuration.
- Subnet and parameter groups.
- Encryption, backups, deletion protection for non-ephemeral environments.
- Loader role and read-only runtime role.

8. S3 Vectors
- Vector bucket resources.
- Index resources for every required index.
- Encryption, tags, and access policies.
- Use current Terraform provider resources supported at implementation time and pin the provider version.

9. Optional OpenSearch
- Deploy only when used by an implemented and evaluated hot or hybrid tier.
- Define access, encryption, logging, and capacity policy.

10. Runtime compute
- ECR repositories with immutable Git SHA tags and scan-on-push.
- ECS cluster and Fargate task definitions.
- Services for query, graph retrieval, vector retrieval, ranking, answer synthesis, verification, and workers, or a justified consolidation that preserves independent scaling where needed.
- Internal service discovery and approved ingress.

11. Workflow and messaging
- Step Functions state machines.
- SQS queues and dead-letter queues.
- EventBridge rules when used.

12. Observability
- CloudWatch log groups.
- Dashboards and alarms.
- Metrics for EMR, ECS, SQS, Neptune, DynamoDB, S3 Vectors clients, API latency, LLM usage, and errors.

13. Cost and safety
- Bounded defaults.
- Environment-specific variable files without secrets.
- Deletion protection for stateful resources in persistent environments.
- Explicit cleanup mode for the course environment.

Required scripts:
- plan.sh
- deploy.sh
- rollback.sh
- smoke-test.sh
- run-bounded-pipeline.sh
- cleanup.sh

Script requirements:
- bash strict mode.
- No interactive prompts inside agent-run scripts.
- Refuse dirty source trees before deployment.
- Tag images by Git SHA.
- Print greppable step markers.
- Verify the deployed revision.
- Fail loudly with evidence.
- Never hide terraform plan output.
- Cleanup requires explicit human invocation and lists affected resources before deletion.

Run terraform fmt -check, terraform validate, a non-destructive plan, shell syntax checks, and security scans selected by the team.
Present the complete plan summary, add/change/destroy counts, estimated high-cost resources, stateful replacements, IAM changes, and required human actions. Do not apply.

=== Gate (verbatim) ===

- Terraform plan contains no unexplained destroy or replacement of stateful resources.
- IAM policies are scoped to actual resources and actions.
- Buckets and databases are not public.
- Default capacity is bounded.
- Secrets do not appear in source or plan output.
- Human reviews and signs the plan before any apply.
- Code reviewer approves the infrastructure diff.

=== Human rulings for Phase 12 ===

P12-R1. Credentials and who runs plan. No agent has or obtains AWS credentials in this phase. No agent runs aws, terraform plan, or terraform apply, or reads ~/.aws. Agents may run terraform fmt, terraform init -backend=false, terraform validate, shellcheck, bash -n, and trivy config. The human runs the non-destructive plan in a separate terminal via scripts/plan.sh, which writes its complete, unfiltered output to docs/agent-runs/phase-12/plan-output-NN.txt and a summary (add/change/destroy counts) to plan-summary-NN.txt. When the code is ready for a plan, stop with STATUS: READY-FOR-HUMAN-PLAN and print the exact command for me to run. After I report the plan, read the files and continue. Any change after a plan requires a fresh human plan before the gate.

P12-R2. Account facts (docs/spec/aws-account-setup.md). Region us-east-2 only; AZs chosen from us-east-2 (two). Profile scholarchain, temporary credentials exported into the environment by the human (aws configure export-credentials). The provider must not hard-code a profile or credentials, and must hard-code no region other than us-east-2 (region comes from a variable, default us-east-2). Advanced features are not activated, so avoid anything requiring AWS Organizations, IAM Identity Center, or management-account billing actions. Mark such items as "human action / not available in this account".

P12-R3. Environments and state. Environment course (cleanup mode: deletion protection off, skip final snapshots, force_destroy on buckets, short log retention) in course.tfvars. A persistent.tfvars.example shows protection on. Phase 12 plans with local state. Document the remote-state design (S3 backend with native lockfile, versioning, encryption, public-access block) in infra/terraform/README.md. The bootstrap apply happens in Phase 14 after my sign-off. No secrets or account-specific credentials in any tfvars.

P12-R4. Cost architecture. The whole project must stay under the $24 AWS spend limit, including Phase 15 pipeline runs. Make these choices unless you escalate with numbers:
 a. Encryption: AWS-managed or AWS-owned keys (SSE-S3, service default encryption). No customer-managed KMS keys unless you justify the cost and a requirement.
 b. Egress: private app and data subnets. One NAT gateway in a single AZ for the course env (document the single-AZ egress risk). It is needed for the Anthropic and Voyage APIs. Gateway endpoints for S3 and DynamoDB (free). No interface endpoints unless justified with their $/hour.
 c. Ingress: HTTPS without a custom domain. Prefer an API Gateway HTTP API with a VPC link to the private service (Cloud Map or an internal ALB, with justification). No plaintext public HTTP endpoint for authenticated requests.
 d. Compute: consolidation approved, if justified in a doc. One query-API Fargate service runs the query workflow stages in-process (graph retrieval, vector retrieval, ranking, synthesis, verification), plus one worker service fed by SQS for async jobs and loaders. Desired count 1, autoscaling max 2. Worker min 0 where feasible. ARM64 if the image supports it. Smallest task sizes that fit the JVM (state the memory basis).
 e. Neptune: a single instance. Compare the smallest provisioned class supported for the chosen engine version in us-east-2 with serverless at minimum capacity; pick the cheaper one per hour and justify it. IAM database authentication on. Backup retention 1 day in course. Encrypted. Not publicly accessible.
 f. EMR: no long-running cluster in Terraform. Terraform provides roles, instance profile, security configuration, security groups, log and bootstrap locations, and the Step Functions definition that creates a transient cluster per run with idle auto-termination of 15 minutes or less and terminates it at the end. Hadoop and Spark applications. Release label is a variable (default emr-spark-8.0.0, documented fallback emr-7.x; the Phase 14 smoke run confirms it). On-demand only: no Spot. Bounded instance count, with managed scaling max no more than 4 instances.
 g. OpenSearch: not deployed (no hot or hybrid tier is implemented). Glue: only if code uses it; otherwise state "not used".
 h. Observability within free-tier limits where possible: log retention 7 days (course), one dashboard, at most 10 alarms. Cover the metrics the work order lists.
 i. Budgets: aws_budgets_budget behind a variable, default false, because the account already has a $24 spend limit with 50/75/90% alerts. Cost-allocation tag activation is a documented human action, possibly unavailable in this account.
 j. Cost table (docs/agent-runs/phase-12/cost-estimate.md): $/hour and $/day for every always-on resource (NAT, Neptune, ingress, Fargate tasks, Secrets Manager, any endpoints), plus the estimated cost of one bounded pipeline run (EMR + loaders). Use published us-east-2 prices, cite source pages, and mark estimates. The projected cost of a 72-hour deployed window must be $12 or less, leaving headroom for pipeline runs. If it cannot be, stop and escalate with options.

P12-R5. Data and contracts. Resource names, table keys and indexes, S3 Vectors index names, dimension 1024 and distance metric, bucket and prefix layout, and queue names must match the existing storage and service contracts and configuration keys exactly. That includes the DynamoDB jobs, idempotency and query-record table schemas written under Phase 11 ruling 5, and the run-manifest/COMPLETE gate (ruling 3). DynamoDB on-demand; PITR off in course (justify), on in persistent. Lifecycle expiry for logs and reports in course. The code-reviewer must check for drift between infra names and application config.

P12-R6. Identity and secrets. Separate deployment and runtime roles. Runtime roles are read-only on data:
 - Neptune: neptune-db read actions via IAM auth;
 - DynamoDB: Get/Query/BatchGet on named tables and indexes, plus the specific conditional writes for the jobs/idempotency/query-record tables only;
 - S3 Vectors: query/get on named indexes;
 - S3: get on named prefixes.
Loader roles are separate from runtime roles. No Resource "*" except where AWS requires it; document each exception. Terraform creates Secrets Manager secret containers only (Anthropic, Voyage, and the API auth token if the service needs one), with no versions or values. I put the values in out-of-band in Phase 14. Bedrock permissions only behind a variable, default off (the Anthropic API is the default provider).

P12-R7. Scripts. Only plan.sh is run in Phase 12, by me. All others are written and checked (bash -n, shellcheck) but not executed.
 - Every script refuses to run if CLAUDECODE is set in its environment (agent-invoked), except plan.sh and smoke-test.sh, which are read-only.
 - deploy.sh refuses a dirty tree, builds and tags images by Git SHA, pushes to immutable ECR, and verifies the deployed revision.
 - run-bounded-pipeline.sh enforces the $8 per-run cap and refuses to start if the estimate exceeds the remaining budget recorded in the cost ledger (Phase 11 gate).
 - cleanup.sh is human-only and requires --env course --confirm-account <12-digit id>. It first prints terraform plan -destroy plus the non-Terraform leftovers (ECR images, S3 objects and versions, vector indexes, any EMR clusters, service-created log groups), then deletes. It ends by verifying that nothing billable remains.
 - All scripts print greppable markers (for example "STEP <name> START/OK/FAIL").

P12-R8. Checks. terraform fmt -check, terraform init -backend=false plus terraform validate, bash -n and shellcheck on every script, and trivy config on infra/terraform. Triage every trivy finding: fix, or accept with a written reason. A plan by me with zero errors. You may use the terraform and aws-docs MCP servers for provider and registry documentation only.

P12-R9. Constitutional alignment (Phase 11 gate carry-forward). Update CLAUDE.md and the agent docs so AWS CLI access reads: AWS access occurs only through phase work orders, via the aws CLI or Terraform under profile scholarchain (temporary credentials, home region us-east-2), run by the human, or by the deploy and infra agents when a work order authorizes it. The experiment and incident-responder roles may run read-only describe/list/get/logs commands only when a work order authorizes it. The credentials are AccountFullAccessRole, so "read-only" is a procedural control, not an IAM restriction. I ratify this diff at the gate.

P12-R10. Review and repair. The code-reviewer reviews the full infrastructure diff and the plan output against the gate and these rulings, read-only, and returns APPROVE or REQUEST_CHANGES with verified findings. The repair loop is as in Phase 11, with at most 3 rounds per finding. Escalate to me for: any ruling conflict, cost over the R4j bound, any service the account denies, any stateful replacement, any need for credentials.

Deliverables in docs/agent-runs/phase-12/: prompt.md, standing-instructions.md, infra-design.md (module layout, consolidation justification, network diagram in text, the remote-state design), cost-estimate.md, iam-review.md (every role: who assumes it, actions, resources, exceptions), security-scan.md, plan-output-NN.txt and plan-summary-NN.txt (from me), review-report.md, repair-log.md, cost-ledger.md (Phase 12 AWS spend: $0.00 expected), phase-close-report.md (the complete plan summary, add/change/destroy counts, high-cost resources, stateful replacements, IAM changes, and required human actions), and phase-12-status.md. Do not commit, tag, push, or apply. I write human-gate.md.
