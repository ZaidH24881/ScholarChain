# Phase 12, work order 01: ScholarChain Terraform (infra/terraform)

Owner: `infra-engineer`
Issued by: orchestrator, 2026-11-20. Authority: `prompt.md` (work order items 1 to 13) and rulings P12-R1 to P12-R8.
Territory: `infra/terraform/**` only. Scripts are work order 03 (next); do not write `scripts/**` in this work order.

## Read first (binding)
1. `docs/agent-runs/phase-12/common-rules.md`
2. `docs/agent-runs/phase-12/prompt.md` (the whole work order and rulings P12-R1 to P12-R10)
3. `docs/spec/aws-account-setup.md`
4. Contracts that names must match exactly (P12-R5):
   - `modules/storage/docs/storage-contract.md` (S3 layout, run manifests and the COMPLETE gate, DynamoDB tables and key schemas including the jobs, idempotency and query-record tables from Phase 11 ruling 5, Neptune loader, S3 Vectors bucket and index names, dimension 1024, distance metric)
   - `modules/core/src/main/resources/scholarchain-reference.conf`
   - `modules/rag/src/main/resources/scholarchain-rag.conf`
   - `modules/services/src/main/resources/` and the services runtime configuration under `modules/services/src/main/scala` (ports, health paths `/healthz` and `/readyz`, auth header and secret name, service entry points), read only as needed
   - `docker/services/Dockerfile` (base image architecture, JVM memory flags)
   - `scripts/run-bounded-pipeline.sh` and `scripts/config/*.conf` (EMR settings, cost cap, S3 prefixes) for consistency
5. `docs/agent-runs/phase-11/carry-forward.md` rows B02-5 and B03-12 (infra part).

## Required
Implement the 13 items of the work order, with these binding choices from P12-R3 to P12-R6:
- Layout: a root module per environment or one root with `environments/course.tfvars` and `environments/persistent.tfvars.example`, and child modules under `infra/terraform/modules/` (foundation, network, identity, data-lake, emr, dynamodb, neptune, s3-vectors, runtime/ECS, workflow, observability). Pin Terraform and the `hashicorp/aws` provider exactly (look up the current release that supports `aws_s3vectors_*` resources through the terraform MCP; pick a release at least two weeks old). Commit the dependency lock file `.terraform.lock.hcl`.
- Provider: region from a variable defaulting to `us-east-2`, with a validation that only `us-east-2` is allowed. No profile, no credentials. `default_tags` with the required tags (project, environment, owner, managed-by, cost-center or equivalent).
- State: local state in Phase 12. Put a commented-out or separate `backend.tf.example` for the S3 backend (native lockfile `use_lockfile = true`, versioning, SSE, public-access block) and document the bootstrap in `infra/terraform/README.md` (bootstrap apply is Phase 14).
- Course environment cleanup mode: deletion protection off, skip final snapshots, `force_destroy` on buckets, 7-day log retention, PITR off; persistent example: protection on, PITR on.
- Encryption: SSE-S3 / AWS-managed or AWS-owned keys. No customer-managed KMS keys.
- Network: two AZs in us-east-2, public subnets only for NAT (and ingress if needed), private app and data subnets, one NAT gateway in one AZ (course), free S3 and DynamoDB gateway endpoints, no interface endpoints unless justified with $/hour. Security groups chained by role (ingress link -> query service -> Neptune; worker -> Neptune; EMR groups), no broad CIDR ingress.
- Ingress: API Gateway HTTP API with a VPC link to the private query service through Cloud Map (preferred, no ALB cost) or an internal ALB, with the justification. HTTPS only via the default execute-api endpoint. Throttling bounded.
- Compute: consolidation per P12-R4 d. ECR repository (immutable tags, scan on push, lifecycle). ECS cluster; Fargate task definitions on `ARM64` (check the Dockerfile supports arm64); query service desired 1, autoscaling max 2; worker service fed by SQS, min 0 where feasible, max 2; smallest task sizes that fit the JVM (state the memory basis). The image tag is a variable (Git SHA), with no `latest` default. Secrets injected by ARN from Secrets Manager.
- Secrets Manager: secret containers only (Anthropic, Voyage, and the API auth token if the service needs one). No `aws_secretsmanager_secret_version`, no values, no random passwords.
- Data lake: buckets or prefixes for raw, curated, graph, RAG, artifact, log, and report data, matching the storage contract layout exactly. Versioning where needed, public-access block, bucket-owner-enforced ownership, TLS-only bucket policies, lifecycle expiry for logs and reports in course. Glue: not used unless the code uses it (state it).
- DynamoDB: every table and index in the storage contract, on-demand, TTL attributes as in the contract, PITR per environment.
- Neptune: single instance. Compare the smallest provisioned class supported for the chosen engine version in us-east-2 with serverless at minimum NCU (look up prices and supported classes via aws-docs); choose the cheaper per hour and justify it. IAM DB auth on, encrypted, not public, backup retention 1 day in course, subnet and parameter groups, loader role for bulk load from S3.
- S3 Vectors: vector bucket and every required index with the contract names, dimension 1024, the contract distance metric, encryption, tags, and access policy.
- EMR: no cluster resource. Service role, instance profile, security configuration, managed security groups, log and bootstrap locations. A Step Functions state machine that creates a transient cluster per run (Hadoop and Spark, release label variable default `emr-spark-8.0.0`, documented fallback `emr-7.x`), on-demand only, bounded instance count, managed scaling max at most 4, auto-termination idle timeout at most 900 seconds, runs the steps, and terminates the cluster at the end and on failure.
- Workflow and messaging: the state machine(s), SQS queues and DLQs with the contract or config queue names, EventBridge only if used.
- IAM (P12-R6): separate deployment and runtime roles; runtime read-only on data (Neptune `neptune-db` read actions with IAM auth; DynamoDB Get/Query/BatchGet on named tables and indexes plus the specific conditional writes on the jobs, idempotency and query-record tables only; S3 Vectors query/get on named indexes; S3 get on named prefixes). Loader roles separate from runtime roles. No `Resource "*"` except where AWS requires it, each documented. Bedrock permissions only behind a variable, default false.
- Observability: log groups (7-day retention in course), one dashboard, at most 10 alarms, covering EMR, ECS, SQS (including DLQ depth), Neptune, DynamoDB, S3 Vectors client metrics, API latency, LLM usage, and errors (custom metrics where the app emits them; name the metric namespace and names to match the app, or state that the app does not emit them yet).
- Budgets: `aws_budgets_budget` behind a variable, default false. Cost-allocation tag activation is a documented human action.
- Outputs: everything the scripts need (ECR URL, cluster and service names, state machine ARN, bucket names, API endpoint, Neptune endpoint, table names, secret ARNs, log group names).
- Write `infra/terraform/README.md` (layout, how to plan, remote-state design and bootstrap, environments, cleanup mode) and these design notes under `infra/terraform/docs/` (the orchestrator copies them into the phase record):
  - `infra-design.md`: module layout, the consolidation justification, a text network diagram, the remote-state design, and a name-by-name mapping table from every infra name to the contract or config key it matches (file and line).
  - `cost-estimate.md`: $/hour and $/day for every always-on resource (NAT, Neptune, ingress, Fargate tasks, Secrets Manager, any endpoints, CloudWatch), the 72-hour deployed-window total (must be <= $12), and one bounded pipeline run (EMR + loaders). Published us-east-2 prices with source URLs, marked as estimates.
  - `iam-review.md`: every role: who assumes it, actions, resources, and each `*` exception with the AWS reason.
  - `security-scan.md`: the trivy config result and the triage of every finding (fixed, or accepted with a written reason).

## Checks to run and report (exact output)
- `terraform fmt -check -recursive infra/terraform`
- `terraform -chdir=<root> init -backend=false` then `terraform -chdir=<root> validate`
- `trivy config infra/terraform` (triage every finding)

## Stop conditions (escalate via BLOCKED-ON, owner orchestrator)
- The 72-hour cost exceeds $12: stop with the numbers and options.
- A contract name, table key, index, or queue name is missing or ambiguous in the contracts: do not invent it; report the gap with file and line (the owner is storage-engineer or the config owner).
- The current provider lacks a needed resource.
- Any refusal (control rule 12).

## Report
Use your role's report contract. `PLAN SUMMARY` is "not run (P12-R1: human runs plan)". List every resource type and count you expect in the plan, every IAM role, and the expected high-cost resources.
