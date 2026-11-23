# ScholarChain infrastructure (Terraform)

Owner: `infra-engineer`. Phase 12, work orders 01, 03, and 09; Phase 14, work order 11. Terraform is planned here and
applied only on the human-approved path: **the human applies it by running `scripts/deploy.sh`
(or `rollback.sh`, `cleanup.sh`) in a terminal outside Claude Code**; those scripts refuse to run
under `CLAUDECODE`. Agents prepare the exact command lines and read and verify the output
(`deploy-engineer` for deploy and rollback; human-rulings-02 item 1). No agent runs plan or apply
in Phase 12 (ruling P12-R1); the human runs the plan through `scripts/plan.sh`.

## Layout

```text
infra/terraform/
  versions.tf             Terraform = 1.17.2, hashicorp/aws = 6.70.0 (exact pins)
  providers.tf            region from var.region (us-east-2 only); default_tags; no profile, no credentials
  variables.tf            every input, with validations and bounded defaults
  locals.tf               every derived name (buckets, tables, services, log groups, ARNs)
  main.tf                 module composition
  outputs.tf              everything the scripts and the Phase 14 configuration need
  backend.tf.example      remote-state design for persistent environments (inactive; dev uses local state, Q3)
  .terraform.lock.hcl     dependency lock file (committed)
  environments/
    dev.tfvars                    the course cleanup-mode environment (planned in Phase 12)
    persistent.tfvars.example     protection on (example only)
  modules/
    foundation    account facts, optional budget, optional cost-allocation tags
    network       VPC, subnets, NAT, gateway endpoints, flow logs, role-chained security groups
    data-lake     raw, curated, graph, rag, reports, logs, artifacts buckets
    dynamodb      the 16 contract tables and their 10 GSIs
    s3-vectors    vector bucket, the 5 contract indexes, bucket policy
    neptune       one-instance cluster, subnet and parameter groups, audit logs, bulk-load role
    emr           EMR service role, instance role and profile, security configuration
    identity      secret containers, ECS execution role, query (runtime) task role, loader task role (always, attached to no service), reserved deployment role
    workflow      the EMR pipeline state machine and its role; the worker SQS queue and DLQ (gated off)
    runtime       ECR, ECS cluster, query service, worker service (gated off), Cloud Map, HTTP API with VPC link
    observability log metric filters, 6 alarms (8 in the account with the 2 target-tracking alarms; 10 with the worker), 1 dashboard
  docs/
    infra-design.md   module layout, consolidation, network diagram, remote state, name mapping
    cost-estimate.md  always-on $/hour and $/day, the 72-hour window, one bounded pipeline run
    iam-review.md     every role: principal, actions, resources, and each "*" exception
    security-scan.md  trivy config result and the triage of every finding
```

A single root module serves every environment; the environment is chosen by the tfvars file.
The module directory for Secrets Manager wiring lives in `identity` because the secret-path guard
treats directories named `secrets/` as secret material.

## How to plan (human only in Phase 12)

The human exports temporary credentials (`docs/spec/aws-account-setup.md`) and runs
`scripts/plan.sh --env dev --phase <NN>` (or `--out-dir <dir>`; one of the two is required, there
is no default output directory). After its Region, credential, and account guards
(`aws sts get-caller-identity`, read-only), plan.sh resolves the deployment trust ARN read-only
(below) and runs from the repository root:

```text
terraform -chdir=infra/terraform init -input=false -lockfile=readonly -no-color
terraform -chdir=infra/terraform plan -input=false -no-color \
  -var-file=environments/dev.tfvars \
  -var image_tag=<40-character Git SHA; default git rev-parse HEAD, or --image-tag> \
  -var 'allowed_account_ids=["<caller account ID>"]' \
  -var 'deployment_trusted_role_arns=["<the human role ARN>"]' \
  -var source_git_sha=<git rev-parse HEAD> \
  -var source_git_clean=<true when nothing outside docs/agent-runs/ is modified or untracked> \
  -out=<repo>/infra/terraform/plans/dev-<NN>-<sha12>.tfplan
terraform -chdir=infra/terraform version -json
terraform -chdir=infra/terraform show -json <the plan file>
```

- `init` uses local state (no backend block; the `dev` decision of human ruling Q3, section
  "Terraform state for dev" below) and `-lockfile=readonly`: it fails
  instead of changing `.terraform.lock.hcl`. The committed lock holds the `h1:` hash of the
  `darwin_arm64` package (installed on the human's Mac) and the 16 `zh:` package hashes from the
  provider's signed `SHA256SUMS` for `hashicorp/aws` 6.70.0 (every platform the release
  publishes), so a fresh registry download on darwin_arm64 or Linux verifies against the lock.
- `--target ecr-bootstrap` adds `-target=module.runtime.aws_ecr_repository.services
  -target=module.runtime.aws_ecr_lifecycle_policy.services
  -target=module.identity.aws_secretsmanager_secret.this` (first deploy, human ruling Q3 (d)):
  the ECR repository, its lifecycle policy, and the 3 secret containers, with no secret version
  or value. The secret containers reference only module variables, so the target adds nothing
  else; `scripts/deploy.sh --bootstrap-ecr` refuses a bootstrap plan with any other change. The
  ECR repository likewise depends on root locals only, now that module `runtime` has no
  module-level `depends_on` (Phase 14 ruling T1; section "Ordering: T1" below).
- The full init and plan output goes to the terminal and to
  `docs/agent-runs/phase-<NN>/plan-output-NN.txt` (or `<out-dir>/...`); `plan-summary-NN.txt`
  holds the counts, deletes and replacements, IAM changes, `plan_file_sha256=`,
  `plan_normalized_digest=`, the Git SHA, the dirty flags, the deployment trust ARN, account, and
  Region; `plan-normalized-NN.txt` holds the per-resource `address<TAB>actions<TAB>value-hash`
  lines whose sha256 is the normalized digest (P13-R4: equal for two plans of the same commit,
  env, account, and state). `--plan-number NN` refuses a taken number. `-no-color` drops only
  ANSI colour codes.
- Deployment trust (B08-1): `deployment_trusted_role_arns` has no default and refuses `:root`,
  `*`, and anything that is not `arn:aws:iam::<12 digits>:role/...`. plan.sh takes the role name
  from `aws sts get-caller-identity` (`assumed-role/<name>/<session>`), reads the ARN with its path
  through `aws iam get-role --role-name <name> --query Role.Arn` (read-only), prints it, and passes
  it. `--deployment-trust-role-arn <arn>` overrides the lookup. The deployment role is **reserved
  for Phase 14 automation and unused by the current scripts**; the human runs them with their own
  session. `terraform validate` needs no value; every plan does (plan.sh supplies it, and
  cleanup.sh takes it from the applied output).

`image_tag` has no default and must be a full Git SHA; `latest` is refused. `allowed_account_ids`
and `deployment_trusted_role_arns` are set by `plan.sh` on the command line and are never
committed. No tfvars file holds a secret, credential, profile, or account ID.

## Plan, commit, apply runbook (B08-3)

1. The human commits the change to be deployed, so `git status` shows nothing outside
   `docs/agent-runs/`.
2. The human runs `scripts/plan.sh --env dev --phase <NN> --expect-account <id>`. The plan records
   `source_git_sha` = HEAD and `source_git_clean` = true; the summary shows both. A plan made with
   other changes in the tree records `source_git_clean = false` and is refused by deploy.sh and
   rollback.sh (it is still useful for review, as in Phase 12).
3. At the same commit, `scripts/package.sh --env dev` writes a releasable package manifest
   (`target/package/<sha12>/package-manifest.json`) and the local image `<sha>`.
4. The human reviews `plan-summary-NN.txt` and `plan-output-NN.txt`, and writes and commits the
   approval record `releases/approvals/dev-<plan-sha12>.md` (P13-R3; lines `plan_sha256`, `env`,
   `account`, `region`, `source_git_sha`, `approved_by`, `approved_utc`; see
   `scripts/README.md`), optionally with the evidence under `docs/agent-runs/phase-<NN>/`. HEAD now
   differs from the planned commit only under `docs/agent-runs/` and in that record.
5. `deploy-engineer` runs `scripts/verify-release-tree.sh --env dev --source-sha <sha>
   --plan-sha256 <sha256>` (the same function deploy.sh uses) and prepares the exact command; the
   human runs `scripts/deploy.sh --env dev --plan-file <plan> --approved-plan-sha256 <sha256>
   --package-manifest <manifest> --expect-account <id>` outside Claude Code. deploy.sh accepts HEAD
   equal to `source_git_sha`, or a descendant in which every commit and the net diff touch only
   `docs/agent-runs/` and exactly that approval record, with modified or untracked files only under
   `docs/agent-runs/`. Anything else is refused (exit 4). It requires `image_tag` =
   `source_git_sha` and a releasable package manifest of that commit, pushes the packaged image
   (re-tagged with the ECR URI and the SHA; no rebuild), applies exactly the approved plan file
   (it never plans again), backs up the local state, verifies the revision, and writes
   `releases/deployments/<env>-<utc>-<sha12>.json`, which the human commits before the next plan.
6. `rollback.sh` applies the same approval mechanism and Git rule to the rollback plan's
   `source_git_sha` (the configuration commit) and requires `image_tag` = `--to-sha`; it builds
   nothing.

Checks an agent may run (P12-R8): `terraform fmt -check -recursive infra/terraform`,
`terraform -chdir=infra/terraform init -backend=false`, `terraform -chdir=infra/terraform validate`,
and `trivy config --skip-dirs infra/terraform/plans --tf-vars infra/terraform/environments/dev.tfvars infra/terraform`
(the skip keeps trivy from parsing the saved plan files).

## Environments and cleanup mode

`dev` is the course (cleanup-mode) environment required by P12-R3. It is named `dev` to match the
approved-environment list in `docs/agents.md` (Phase 12 human ruling Q4); its settings are the
cleanup-mode settings that P12-R3 sets for the course environment, unchanged. `persistent` is an
example with protection on and is not planned in Phase 12.

| Setting | `dev` (course, cleanup mode) | `persistent` (example) |
|---|---|---|
| `cleanup_mode` | `true` | `false` (validation refuses `true`) |
| Neptune and DynamoDB deletion protection | off | on |
| Neptune final snapshot | skipped | kept (`<cluster>-final`) |
| S3 and vector bucket `force_destroy`, ECR `force_delete` | on | off |
| Secrets Manager recovery window | 0 days (immediate) | 30 days |
| DynamoDB PITR | off | on |
| CloudWatch log retention | 7 days | 30 days |
| Logs / reports object expiry | 14 / 30 days | 90 / 365 days |
| NAT gateways | 1 (single-AZ egress risk) | 2 |
| Neptune backup retention | 1 day | 7 days |

Cleanup of the `dev` environment is `scripts/cleanup.sh` (human-run only, `none` executors in
`docs/agents.md`). Cleanup mode makes a destroy succeed without manual steps; it does not delete
anything by itself.

## Stop Neptune when idle (human runbook step)

The Neptune instance is the largest always-on cost line (`docs/cost-estimate.md`). The human stops
the cluster when no one is testing, outside Claude Code. No agent and no script performs this
step; it is a manual operational action on a running environment, not an implementation path.

1. Check that no bounded pipeline run or Neptune bulk load is in progress (Step Functions
   console: no running execution of `scholarchain-dev-emr-pipeline`).
2. Stop the cluster: Neptune console, Databases, `scholarchain-dev-graph`, Actions, Stop; or, in
   the human's own terminal, `aws neptune stop-db-cluster --db-cluster-identifier
   scholarchain-dev-graph --region us-east-2 --profile scholarchain`. While it is stopped, the
   query service reports not ready (`/readyz`), which is expected.
3. Start it again before use (console Actions, Start, or `aws neptune start-db-cluster` with the
   same arguments), and wait for status `available`.
4. Start the cluster before any `scripts/plan.sh` or apply, so Terraform reads the running
   cluster.

While stopped, Neptune bills only storage and backups, not instance hours. Neptune starts a
stopped cluster again by itself after seven days. Source:
https://docs.aws.amazon.com/neptune/latest/userguide/manage-console-stop-start.html.

## Terraform state for dev (human ruling Q3, Phase 13)

Decision: the `dev` environment uses LOCAL Terraform state on the human's machine for the whole
course window. Rationale (the human's ruling): a single operator and a short-lived environment;
the Phase 12 gate requires the remote-state design to be documented, and it is (below), as the
path for persistent environments. Requirements:

- `infra/terraform/terraform.tfstate` stays gitignored (`*.tfstate*`) and is never read by agents.
- `scripts/deploy.sh` and `scripts/rollback.sh` copy the state after every apply (successful or
  failed), and `scripts/cleanup.sh` before it deletes anything, to
  `~/scholarchain-tfstate-backups/<env>-<utc>-<git-sha12>-<script>.tfstate` (directory 700, file
  600), and print the backup path and its sha256 (never the content).
- `scripts/cleanup.sh` uses this local state and, as a fallback, finds leftovers by the `Project`
  tag (Resource Groups Tagging API, read-only).
- First deploy (Q3 (d)): the ECR bootstrap plan, extended to create the 3 secret containers
  (script change only; no Terraform change); then `scripts/deploy.sh --bootstrap-ecr` (which also
  creates the EMR service-linked role); then the human puts the secret values; then the full plan,
  the approval record, and the apply. There is no remote-state bootstrap for `dev`.

## Remote state design (persistent environments)

`dev` uses local state (above). The remote design, for persistent environments, in
`backend.tf.example`:

- Backend `s3` with the native lockfile (`use_lockfile = true`); no DynamoDB lock table.
- State bucket `scholarchain-tfstate-<account id>` in us-east-2: versioning on, SSE-S3 default
  encryption, all four public-access blocks on, bucket-owner-enforced ownership, a TLS-only bucket
  policy, and noncurrent-version expiry (for example 30 days). `encrypt = true` on the backend.
- One state key per environment (`dev/scholarchain.tfstate`, `persistent/...`).
- Access: only the human operator's session reads or writes state; no agent reads state.

Bootstrap of a persistent environment (not done for `dev`; after human sign-off): a small one-time
configuration (or a reviewed script) creates the state bucket with the settings above; then
`backend.tf.example` is copied to `backend.tf` with the bucket name filled in and the local state
is migrated (`init -migrate-state`) on the approved path. The bootstrap bucket is outside this
root so that a cleanup of an environment never deletes the state that records it.

## Phase 14 runbook additions (human-rulings-02)

- **EMR service-linked role (one time).** `scripts/deploy.sh` (human-run) runs
  `aws iam create-service-linked-role --aws-service-name elasticmapreduce.amazonaws.com` in its
  step `emr-service-linked-role` before the apply. "has been taken in this account" (InvalidInput)
  counts as success after `aws iam get-role --role-name AWSServiceRoleForEMRCleanup` confirms the
  role; any other error stops the deploy. The Step Functions role has no
  `iam:CreateServiceLinkedRole`. Details: `docs/infra-design.md`, section 3.3.
- **EMR-created endpoint and security groups.** After every pipeline run, run
  `scripts/smoke-test.sh --env dev` and read `RESULT emr_network_leftovers=<n>`; a non-zero value
  means EMR left its service endpoint (billed per hour) or groups in the VPC. `scripts/cleanup.sh`
  removes them before the network teardown. Details: `docs/infra-design.md`, section 3.4.
- **Neptune CPU alarm.** `scholarchain-dev-neptune-cpu` (CPU above 80% for 30 minutes, the one
  Neptune CPU alarm since human-rulings-03) warns of surplus CPU-credit charges on the
  unlimited-mode instance; it has no action, so check its state on the dashboard or in the console
  during loads (`docs/cost-estimate.md`, 3.1).

## Phase 14 changes (work order 11; `docs/agent-runs/phase-14/human-rulings.md`)

| Ruling | Change | Plan effect against plan-04 |
|---|---|---|
| T1 | `depends_on = [module.workflow]` removed from module `runtime` (`main.tf`) | no resource added or removed; bootstrap plan back to 5 creates |
| T2 | new root output `loader_security_group_id` = the worker security group | output only |
| T3 | `query_max_count = 1` in `environments/dev.tfvars` | value change on `module.runtime.aws_appautoscaling_target.query` |
| E1 point 3, G1 | query task 512 CPU / 3072 MiB, the size pair validated against the Fargate task sizes; new variable `query_health_check_grace_period_seconds` (default and dev 0, which omits `health_check_grace_period_seconds` from the query service; ruling G1 revises the 300 s of E1 point 3): no load balancer and no container health check exist, so ECS waits only for the task to reach RUNNING | value change on the query task definition; the query service's grace period stays absent, as in plan-04 |
| D6 | `SetAutoTerminationPolicy` loses its tag condition (scope: this account and Region's `cluster/*`) | value change on `module.workflow.aws_iam_role_policy.states` |
| prep-interfaces 4 | query container env `SCHOLARCHAIN_SERVING_BACKEND = image-standin` (variable `query_serving_backend`) and `SCHOLARCHAIN_PROMPTS_DIR = /opt/scholarchain/prompts` (variable `query_prompts_dir`); `SCHOLARCHAIN_SYNTHESIS_MODEL_ID` unchanged (D11) | value change on the query task definition |

No resource is added: the plan count stays 173 (bootstrap 5, full 168).

### Ordering: T1

Before Phase 14, module `runtime` carried `depends_on = [module.workflow]`. A module-level
`depends_on` makes every resource of the module depend on every resource of the named module, so
`scripts/plan.sh --target ecr-bootstrap` (`-target=module.runtime.aws_ecr_repository.services`)
pulled all of `module.workflow` (state machine, its role and policy, log group) and their own
dependencies (EMR roles, network security groups, the logs bucket) into the bootstrap plan, which
`scripts/deploy.sh --bootstrap-ecr` refuses above 5 resources. The edges that the ordering really
needs are all carried by references, checked one by one:

- `module.network` (VPC, app subnets, query, worker, and VPC-link security groups): referenced by
  `vpc_id`, `app_subnet_ids`, `query_sg_id`, `worker_sg_id`, `vpc_link_sg_id`.
- `module.identity` (execution, query-task, and loader-task roles; the 3 secret ARNs):
  referenced by `execution_role_arn`, `query_task_role_arn`, `loader_task_role_arn`,
  `SCHOLARCHAIN_API_KEY_SECRET_ARN`, and `model_secret_arns`. The role outputs come from
  `aws_iam_role` only, so the inline role policies are not ordered before the query service; this
  was true before T1 as well (`module.workflow` never depended on `module.identity`), so T1 does
  not change it. On the first full apply a task launched before the execution-role policy exists
  fails its image pull and ECS launches another (open point in the work order 11 report).
- `module.data_lake`, `module.neptune`, `module.s3_vectors`: referenced by the bucket names, the
  Neptune endpoint and bulk-load role ARN, and the vector bucket name in the container
  environment.
- `module.foundation`: through `local.account_id` (`SCHOLARCHAIN_AWS_ACCOUNT_ID`).
- `module.workflow`: **no reference and no real need.** Runtime reads nothing from it. The only
  link is the gated worker (off in dev), which uses the queue by name (`var.worker_queue_name`):
  the ECS service and the two CloudWatch alarms accept a queue name that does not exist yet, the
  worker service starts at desired count 0, and the loader role's `worker-queue` policy is built
  from a name-derived ARN (`local.worker_queue_arn`). The pipeline log group, state machine, and
  states role are not used by any runtime resource.
- `module.observability` keeps its own `depends_on = [module.workflow]` and references the
  runtime outputs, so it is still created after both.
- Destroy: without the edge, Terraform may destroy runtime and workflow in parallel; neither holds
  a reference to the other, so no destroy depends on the order.

### No SQS queue or worker (deviation, readiness plan D4)

The work order's SQS queue, DLQ, and worker service are not built in `dev` (`worker_queue_name`
stays `null`; the gated code is kept, and none of it is planned): the implemented application
has no SQS consumer (`docs/infra-design.md`, section 3.1); async jobs run in the query service
process on the bounded in-process executor; and the loaders run as one-off ECS tasks
(`run-task` on the query task definition with a task-role and command override, in the worker
security group, `loader_security_group_id`) started by the human-run loader script, not by a
queue. Deviation recorded as "not used by the implemented architecture" (Phase 12 ruling Q1).

## Human actions

- Verify the Neptune and NAT prices (and the other prices) in `docs/cost-estimate.md` on the AWS
  pricing page before sign-off (ruling Q2; the aws-docs MCP server reads docs.aws.amazon.com
  only, so pricing pages could not be fetched). Check whether the 750-hour Neptune free trial
  applies to this account (unverified).
- Stop Neptune when idle (section above).
- Phase 14 decision on the worker queue (ruling Q1, `docs/infra-design.md` section 3): decided,
  no queue (section "No SQS queue or worker" above).
- Cost-allocation tag activation (`enable_cost_allocation_tags`): possibly unavailable in this
  account (advanced features not activated). Human action / not available in this account.
- Put the secret values (Anthropic, Voyage, API auth token) in out of band in Phase 14, after
  `scripts/deploy.sh --bootstrap-ecr` has created the 3 secret containers (Q3 (d)).
- Set `embedding_model_version` (placeholder `CHANGE_ME`) to the version token of the loaded run
  in Phase 14.
