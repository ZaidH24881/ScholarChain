# ScholarChain infrastructure design (Phase 12, work orders 01 and 03; Phase 14, work order 11)

Phase 14 module ordering (ruling T1): module `runtime` no longer has `depends_on =
[module.workflow]`; the edge-by-edge check is in `infra/terraform/README.md`, "Ordering: T1".

Owner: `infra-engineer`. Status: authored and validated; not planned by an agent (P12-R1).

## 1. Pins

| Item | Pin | Basis |
|---|---|---|
| Terraform | `= 1.17.2` | the CLI used for fmt and validate in Phase 12 (`terraform version`) |
| `hashicorp/aws` | `= 6.70.0` | registry latest on 2026-11-20 was 6.73.0 (terraform MCP); 6.70.0 is three weekly releases older (at least two weeks old) and ships `aws_s3vectors_vector_bucket`, `aws_s3vectors_index`, `aws_s3vectors_vector_bucket_policy` (registry docs at 6.70.0/6.71.0). Release date not shown by the registry tool; human confirms on the registry page. |
| Lock file | `.terraform.lock.hcl` | written by `init -backend=false` |

## 2. Module layout

| Module | Resources |
|---|---|
| `foundation` | caller identity and partition data sources; `aws_budgets_budget` (off); `aws_ce_cost_allocation_tag` (off) |
| `network` | VPC, IGW, 2 public, 2 app, 2 data subnets, 1 EIP and 1 NAT (dev), route tables, S3 and DynamoDB gateway endpoints, REJECT flow log to S3, default SG locked down, SGs `vpc-link`, `query`, `worker`, `neptune`, and 3 EMR-managed SGs |
| `data-lake` | 7 buckets with ownership controls, public-access block, SSE-S3, versioning (5), lifecycle, access logging (6), TLS-only policy |
| `dynamodb` | 16 tables, 10 GSIs, on-demand with a throughput ceiling, TTL, PITR per environment |
| `s3-vectors` | vector bucket, 5 indexes, bucket policy |
| `neptune` | subnet group, cluster and instance parameter groups, cluster, 1 instance, audit log group, bulk-load role |
| `emr` | EMR service role (+ managed policy v2, PassRole inline), instance role, instance profile, security configuration |
| `identity` | 3 secret containers; roles `ecs-execution`, `query-task`, `loader-task` (always; attached to no service; B08-2), `deployment` (reserved, trusts `deployment_trusted_role_arns`; B08-1) |
| `workflow` | pipeline state machine (failure paths in section 3.2), its role and log group; worker queue and DLQ (only with a queue name) |
| `runtime` | ECR + lifecycle, ECS cluster + capacity providers, Cloud Map namespace + service, query task definition, service, autoscaling target + CPU policy, HTTP API, VPC link, integration, 3 routes, `$default` stage, 2 log groups; worker task definition, service, autoscaling, 2 scaling alarms (only with a queue name) |
| `observability` | 2 log metric filters, 10 alarms in every configuration (Phase 15 adds graph p95 latency and running tasks of 3 services; the one Neptune CPU alarm is above 80% for 30 minutes, human-rulings-03), 1 dashboard. Account total: 10 + 6 target-tracking = 16 in `dev`, 18 with the worker's 2 step-scaling alarms |

Not deployed: OpenSearch (no hot or hybrid tier is implemented; `opensearch.enabled = false`),
Glue (no module reads a Glue catalog), EventBridge rules (nothing is scheduled; Step Functions
manages its own rules for the EMR `.sync` integrations), customer-managed KMS keys (P12-R4 a),
interface VPC endpoints (P12-R4 b), an ALB (the HTTP API reaches the service through Cloud Map).

## 3. Consolidation justification (P12-R4 d)

The work order lists services for query, graph retrieval, vector retrieval, ranking, answer
synthesis, verification, and workers. The code already composes them in one process: one image,
one entry point (`scholarchain.services.Main`), and the rag `collab-workflow-v1` workflow runs
the stages in sequence in process; `services.role = all` serves every route
(`scholarchain-reference.conf` line 284). Splitting the stages into separate Fargate services
would need network calls that do not exist in the code, six times the always-on task cost, and six
times the image pulls through the NAT gateway. So:

- **Query service** (one Fargate service, `services.role = all`): every synchronous stage plus the
  in-process async job executor (`services.query.async-workers`). Scales independently on CPU,
  1 to 2 tasks (dev: exactly 1 since Phase 14 ruling T3, because the request-state stores are in
  memory, D5/D7).
- **Worker service** (SQS-fed, 0 to 2 tasks): gated off on `worker_queue_name = null` (Phase 12
  ruling Q1). The implemented application has no SQS consumer (section 3.1). With the gate closed,
  nothing worker-related is planned or billed: no queue, DLQ, task definition, service,
  autoscaling, alarms, or worker log group. The loader-task role exists either way (section 3.1);
  the worker, when enabled, runs as it.

Independent scaling: the request path (the query service) scales on CPU. A separately scaled batch
path exists only if Phase 14 adds a worker (section 3.1).

### 3.1 How async jobs and pipeline loaders run in the implemented code (ruling Q1)

Statements below are what the code does today, with file and line.

- **Async jobs run inside the query service process.** `POST /v1/query` with `mode: "async"`
  creates a job and runs `collab-workflow-v1` on the bounded in-process workflow executor
  (`services.query.async-workers` threads, queue `async-queue-capacity`):
  `modules/services/src/main/scala/scholarchain/services/QueryService.scala:18-23`; the executor is
  built in `Composition.scala:130` (`pool("workflow-call", s.query.asyncWorkers)`) and handed to
  `QueryService` at `Composition.scala:150-165`. The services `jobs` role does not execute jobs: it
  only serves the read routes `GET /v1/jobs/{jobId}` and `GET /v1/jobs/{jobId}/result`
  (`Routes.scala:59-60`); `services.role = all` serves every route in one process
  (`Routes.scala:69-70`). There is no queue between the route and the executor.
- **The storage loaders have no entry point.** `DynamoDbManifestLoader`
  (`modules/storage/src/main/scala/scholarchain/storage/DynamoDbLoader.scala:133`),
  `NeptuneBulkLoader` (`NeptuneLoad.scala:863`), `VectorIndexLoader` (`VectorLoader.scala:164`),
  and the embedding work runner (`EmbeddingWork.scala:558`; "Manifest-driven embedding work queue
  ... no SQS", `EmbeddingWork.scala:7`) are library classes. No `main` exists in
  `modules/storage`; the only entry points in the repository are `scholarchain.services.Main`
  (`Main.scala:53`), `scholarchain.hadoop.HadoopPipelineMain` (`HadoopPipelineMain.scala:70`), and
  `scholarchain.spark.SparkGraphJob` (`SparkGraphJob.scala:71`).
- **The loaders are not run by Step Functions, ECS, or EMR today.** The bounded pipeline script
  implements only the Hadoop stage and refuses `spark`, `graph`, `load`, `rag`, and `all` with
  exit 3 (`scripts/run-bounded-pipeline.sh:9-11`, `:401-406`). It creates its own transient EMR
  cluster with the AWS CLI and runs `HadoopPipelineMain` as a command-runner step
  (`run-bounded-pipeline.sh:40-47`); it does not start the Terraform state machine. The state
  machine runs whatever EMR steps its execution input lists; no ECS task is launched by it. So
  the ruling's phrase "pipeline loaders run as Step Functions-launched ECS tasks" does not
  describe the implemented design: loading (DynamoDB, Neptune bulk load, S3 Vectors) has no
  runner yet. (Line numbers are as read on 2026-11-20; work order 04 edits `scripts/**` in
  parallel.)
- **The application has no SQS consumer.** No module reads a queue; no queue or DLQ name and no
  worker role exist in the storage or service contracts (`reference.conf:284` lists the roles
  `query, jobs, evidence, graph, explain, all`).

Phase 14 decision rule (ruling Q1):

- If storage and service decide a queue is needed, they define the queue and DLQ configuration
  keys and a worker entry point; infra then sets `worker_queue_name`, `worker_dlq_name`, and
  `worker_command`, which turns on the queue, DLQ, worker service (task role: the existing
  loader-task role), autoscaling, alarms, and the loader role's `worker-queue` policy.
- If not, the work-order SQS/DLQ item is recorded as a justified deviation: "not used by the
  implemented architecture". No unused queue is built.

Either way, Phase 14 must also decide where the loaders run (an EMR step, an ECS task, or a
human-run command); infra does not invent one. Recorded for `phase-close-report.md` under
required human actions and decisions (ruling Q1(c); the orchestrator writes that file).

**Phase 14 decision: no SQS queue (deviation D4 of the readiness plan;
`docs/agent-runs/phase-14/human-rulings.md`, D3 to D5).** The second branch applies: the
work-order SQS/DLQ and worker items are a justified deviation, "not used by the implemented
architecture", for three reasons. (1) No consumer: no module reads a queue, and none was added.
(2) Async jobs stay in the query service process, on the bounded in-process executor described
above. (3) The loaders run as one-off ECS tasks: the human-run loader script (D4, Track 2) starts
`run-task` on the existing query task definition with a command override (the loader subcommand
of `Main`, D3), a task-role override (the loader-task role), and the worker security group
(root output `loader_security_group_id`, ruling T2); no queue sits between the script and the
task. `worker_queue_name` stays `null`, so the gated queue, DLQ, worker service, autoscaling, and
alarms are still not planned (plan delta 0); the gated code is kept for a later ruling.

Loader-task role (B08-2, human-rulings-03 "Decouple, created now"): the loader identity is
created now, always, and attached to no service, so the loader permissions exist for review
whatever Phase 14 decides about the queue. It is decoupled from the worker gate:

- Who assumes it: `ecs-tasks.amazonaws.com` only (`aws:SourceAccount` = this account,
  `aws:SourceArn` like `arn:aws:ecs:us-east-2:<account>:*`; ECS does not support a narrower
  `aws:SourceArn` for task roles). No task definition names it in `dev`; the gated worker's task
  definition uses it when the worker is enabled (no second loader role).
- Actions and resources (iam-review.md section 3): DynamoDB writes on the 8 analytics tables and
  on `artifact-registry`, `run-ledger`, and `entity-link-cache` (and their GSIs; no delete);
  `s3vectors:PutVectors` and the read actions on the 5 named indexes; `neptune-db:StartLoaderJob`
  and the related loader actions on the cluster; `s3:GetObject` and `s3:ListBucket` (prefix
  conditions) on the graph and rag export prefixes; `s3:PutObject` on the Neptune staging prefix
  and the semantic-context sidecars. The SQS consume actions are a separate policy created only
  with the worker.
- Separation: no runtime route is served under it, it reads no secret, and it has no ECS, ECR, or
  IAM action; the query (runtime) role has none of the loader actions.
- Plan effect: two creates (`module.identity.aws_iam_role.loader`,
  `module.identity.aws_iam_role_policy.loader`).

The Neptune bulk-load role stays: it is attached to the cluster, is assumed only by Neptune when
a bulk load is started, and can only read the graph prefix.

### 3.2 Pipeline state machine failure paths (ruling Q1(b))

| State | Type | Retry | On failure | Cluster terminated? |
|---|---|---|---|---|
| `CountSteps`, `CheckInput` | Pass, Choice | n/a | `RejectInput` (Fail `InvalidInput`) unless `runLabel` is a string and there are 1 to `max_steps` steps; a missing or non-array `steps` fails the execution with `States.Runtime` | no cluster exists yet |
| `CheckSteps` (B08-6) | Map (inline, one item at a time): Choice `CheckStep` -> `StepOk` (Succeed) or `BadStep` (Fail `InvalidStep`) | n/a | Catch `States.ALL` -> `RejectInput`: every item needs a string `Name`, a `HadoopJarStep`, and a string `HadoopJarStep.Jar` | no cluster exists yet |
| `CreateCluster` | Task, `elasticmapreduce:createCluster` (request-response) | none: RunJobFlow is not idempotent | Catch -> `CreateClusterFailed` (Fail) | no cluster ID was returned; a cluster from a lost response has no steps and idles out (<= 900 s) |
| `RunWithDeadline` | Parallel: branch 1 `RunSteps` (Map, `addStep.sync` one at a time, `TimeoutSeconds` = step timeout, `ResultPath` null) then `StepsDone` (Fail `StepsComplete`); branch 2 `WaitForDeadline` (execution timeout - 600 s) then `DeadlineExceeded` | none: steps write write-once outputs | Catch `StepsComplete` -> `TerminateCluster`; Catch `States.DataLimitExceeded` (not matched by `States.ALL`) -> `TerminateAfterFailure`; Catch `States.ALL` (step failed, step timed out, cluster failed to start so queued steps were cancelled, deadline, a step rejected by the EMR API) -> `TerminateAfterFailure` | yes |
| `TerminateCluster` | Task, `terminateCluster.sync` | `States.ALL`, 3 retries, 30 s, backoff 2 | Catch -> `TerminateFailed` (Fail) | retried; else idle auto-termination |
| `TerminateAfterFailure` | Task, `terminateCluster.sync` | as above | Next `PipelineFailed` (Fail); Catch -> `TerminateFailed` | retried; else idle auto-termination |

Every Fail state has an explicit `Error` and `Cause`. Execution logging is level `ERROR` to
`/aws/vendedlogs/states/scholarchain-dev-emr-pipeline` (7-day retention), without execution data.
The `StepsComplete` signal is a branch failure, so it appears in the ERROR log of every successful
run; it is not an execution failure. The execution-level `TimeoutSeconds` (5400 s) remains a
backstop that no Catch sees; the deadline branch fires 600 s before it. A human `StopExecution`
is also uncatchable (Step Functions does not terminate an EMR cluster when an execution is
stopped, https://docs.aws.amazon.com/step-functions/latest/dg/connect-emr.html); idle
auto-termination ends the cluster after the running step. Steps are added while the cluster is
`STARTING` (allowed: https://docs.aws.amazon.com/emr/latest/APIReference/API_AddJobFlowSteps.html),
so the first step's timeout also covers cluster start-up. No DLQ is used (ruling Q1(b)).

Step-item validation (B08-6). `AddStep` resolves `$.Step.Name` and `$.Step.HadoopJarStep` as
paths. A missing path is a `States.Runtime` error, and `States.ALL` does not catch
`States.Runtime` (https://docs.aws.amazon.com/step-functions/latest/dg/concepts-error-handling.html,
Error names), so before this change a malformed item would have failed the execution with the
cluster running until idle termination (at most 900 s). `CheckSteps` now rejects such an input
before `CreateCluster`; `And` evaluates its rules in order, so each `IsString` runs only after its
`IsPresent` matched (https://docs.aws.amazon.com/step-functions/latest/dg/state-choice.html,
Choice Rules). Remaining paths that no Catch sees, and their effect:

- `steps` missing or not an array: `CountSteps` fails with `States.Runtime`; no cluster exists.
- A wrong type inside `HadoopJarStep` (for example `Args` not a list of strings, or an unknown
  key): Choice has no array test, so this is not checked; it reaches the EMR API, whose
  validation error is a task failure that `States.ALL` catches -> `TerminateAfterFailure`.
- `States.DataLimitExceeded` in the Parallel is caught explicitly; elsewhere (CountSteps,
  CheckSteps, CreateCluster) it can only happen before a cluster exists or, for CreateCluster,
  on a result that `ResultSelector` trims to the cluster ID. The execution input itself is bounded
  by the Step Functions payload quota.
- A human `StopExecution` and the execution-level `TimeoutSeconds` backstop (as above): idle
  auto-termination ends the cluster.

RunJobFlow permissions (B08-6 check; work order 11, human-rulings-04 item 1): see iam-review.md
section 7. The states role is granted `elasticmapreduce:PutAutoTerminationPolicy` (statement
`SetAutoTerminationPolicy`), because the EMR auto-termination guide asks for it
(https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-auto-termination-policy.html). Scope:
`cluster/*` in this account and region. Phase 12 added the condition
`elasticmapreduce:ResourceTag/Project = scholarchain`; Phase 14 ruling D6 drops it, because no
document says whether EMR evaluates it before the launch tags exist (IAM-review note in
iam-review.md, section 7). `PutManagedScalingPolicy` is not granted: the reference
lists only `RunJobFlow`, `AddTags`, and `iam:PassRole` for the RunJobFlow operation, and the
managed scaling guide
(https://docs.aws.amazon.com/emr/latest/ManagementGuide/managed-scaling-configure.html) names no
extra permission for a policy set at launch. The safe failure mode (AccessDenied before a cluster
exists, state `CreateClusterFailed`) is unchanged.

### 3.3 EMR service-linked role: one-time Phase 14 step (human-rulings-02 item 2)

The Step Functions EMR integration says `createCluster` needs permission to create the
service-linked role `AWSServiceRoleForEMRCleanup` when it does not exist yet
(https://docs.aws.amazon.com/step-functions/latest/dg/connect-emr.html; role:
https://docs.aws.amazon.com/emr/latest/ManagementGuide/using-service-linked-roles-cleanup.html).
Ruling: the Step Functions role is **not** granted `iam:CreateServiceLinkedRole`. Instead the role
is created once, outside Terraform, by `scripts/deploy.sh` (human-run) in its step
`emr-service-linked-role`, before the apply:

1. `aws iam create-service-linked-role --aws-service-name elasticmapreduce.amazonaws.com`;
2. the error InvalidInput "has been taken in this account" means the role already exists and
   counts as success;
3. in both cases a read-only confirmation follows:
   `aws iam get-role --role-name AWSServiceRoleForEMRCleanup` must return the path
   `/aws-service-role/elasticmapreduce.amazonaws.com/`;
4. any other error stops the deploy with the command, its stderr, and its stdout as evidence.

The step is idempotent, so every deploy runs it; in practice it changes the account only on the
first Phase 14 deploy. The role is account-wide and is not removed by `scripts/cleanup.sh`
(deleting a service-linked role is a separate human decision and is not needed for cost: IAM
roles are free).

### 3.4 EMR-created network resources (human-rulings-02 item 5)

On `emr-spark-8.0.0` private-subnet clusters EMR creates its service interface endpoint in the
project VPC (the VPC carries `for-use-with-amazon-emr-managed-policies = true`; network module),
and the same tag lets `AmazonEMRServicePolicy_v2` create default EMR security groups
(`ElasticMapReduce-*`), which the pipeline does not need because it passes its three groups.
None of these is in Terraform, and whether EMR deletes the endpoint when the cluster ends is
unconfirmed. A leftover endpoint costs per hour (`docs/cost-estimate.md`, section 1) and blocks
the destroy of the subnets, the security groups, and the VPC.

- **Identification.** By VPC ID, never by Terraform state address: Terraform manages only the S3
  and DynamoDB **gateway** endpoints in the project VPC (P12-R4 b), so every endpoint of any other
  type there is EMR-created. EMR-managed security groups are those named `ElasticMapReduce-*` or
  carrying an `aws:elasticmapreduce:*` tag key. IDs that Terraform manages (from the saved destroy
  plan, or the `emr_security_group_ids` output) are always excluded.
- **`scripts/cleanup.sh`** lists them in `inventory-emr-network` (before `--list-only` stops);
  after the EMR clusters are terminated, `remove-emr-network` deletes the endpoints and waits
  (at most 10 minutes) until they are gone, revokes every security-group rule that references an
  EMR-managed group or that such a group holds toward another group (EMR groups reference each
  other), and deletes the groups (bounded retry while their network interfaces are released).
  Only then does the Terraform destroy run. The final check counts every VPC endpoint left in a
  project VPC as REMAINING.
- **`scripts/smoke-test.sh`** step `emr-network-leftovers` (read-only) reports, when no project EMR
  cluster is active, every such endpoint and group as `WARN` and `LEFTOVER`, with the summary flag
  `RESULT emr_network_leftovers=<n>`.

**Security-group rules (P15-R19; Phase 15 work order 35).** EMR adds missing inbound rules to the
three groups at cluster creation and no outbound rules to custom groups
(https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-man-sec-groups.html). Terraform adds, as
separate rule resources (the groups keep no inline rules and ignore rule drift, so EMR's rules are
neither removed nor managed):

| Group | Rule | Why |
|---|---|---|
| primary | egress all to core | cluster daemons, dynamic ports |
| primary, core | egress 443 to service-access | cluster manager through the EMR endpoint |
| primary, core | egress all TCP (0-65535) to the S3 prefix list | data, logs, EMR and AL2023 repositories (gateway endpoint) |
| core | egress all to primary and to core | cluster daemons, HDFS replication, shuffle |
| service-access | ingress 443 from primary and from core | the group on the EMR endpoint |

Service-access has no egress (8443 and 9443 are for EMR 7.x and earlier, so the `emr-7.x` fallback
needs more rules). Why all TCP to S3 and not 443 (work order 35b): the section "Editing outbound
rules" of that page, for the core and task group in private subnets, lists all TCP to the S3 prefix
list under "At minimum, this security group requires". The primary group's section lists no S3
prefix-list rule; the same width there is our choice, so that both groups match. The destination is
the S3 prefix list only. The human may narrow either rule to 443. One deviation from that page: it
lists the VPC CIDR as the service-access source (the two groups here). There is no CIDR
egress, so the nodes have no NAT path; a step that needs another AWS API or the internet needs a new
rule. Offline test (a gate in `scripts/check.sh`, step 10d): `tests/emr-security-groups.tftest.hcl`.
Not yet confirmed by a cluster run.

Port 9443: it does not apply to `emr-spark-8.0.0`. The auto-termination guide
(https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-auto-termination-policy.html) says
"EMR 5.30.0 and later" need egress 9443 from primary to service-access, with no upper bound. The
security-group page above is release-specific: 9443 is the minimum for "releases 5.30.0 to 7.x", and
"Amazon EMR Spark 8.0.0 and later" use 443 to the VPC endpoint. We follow the release-specific page;
the two pages differ, and no run has confirmed the choice.

Idle termination is unproven: the same guide requires the cluster's metrics collector to connect to a
public API Gateway endpoint, and these nodes have no internet egress, so the `IdleTimeout=600` of
P15-R10 may not work. The other bounds of `scripts/run-bounded-pipeline.sh` do not depend on it:
`--auto-terminate` after the last step, the step timeout, and the script's own termination of its
cluster at the maximum runtime (which needs the script to stay alive). Adding egress is a human
decision; none is added.

Rollback: `scripts/rollback.sh` accepts a plan that changes only ECS task definitions and services,
so it cannot undo or finish a security-group change. A partly applied change needs another plan,
approval, and deploy cycle; after a full apply, an image rollback leaves these rules in place.

### 3.5 Phase 15: three runtime services (P15-R1 P0-b; work order 03)

This replaces the single `services.role = all` service of section 3. Same image, three ECS services:

| Service | `SCHOLARCHAIN_SERVICE_ROLE` | Routes | Tasks | State |
|---|---|---|---|---|
| `<p>-query` | `query` (was `all`) | `ANY /v1/{proxy+}`, `GET /healthz`, `GET /readyz` | 1 to 1 | jobs and idempotency in memory |
| `<p>-graph` | `graph` | `GET /v1/graph/{proxy+}`, `GET /svc/graph/readyz` | 1 to 3 | none |
| `<p>-evidence` | `evidence` | `GET /v1/evidence/{proxy+}`, `GET /v1/explain/{proxy+}`, `GET /svc/evidence/readyz` | 1 to 3 | none (reads `query-records`) |

- **Image dependency.** The role groups of prep-interfaces section 2 (role `query` also serves the
  jobs routes, `evidence` also explain) must be in the deployed image. An older image under this
  configuration would answer 404 on jobs and explain.
- **Health.** graph and evidence have a container health check (`GET /readyz` through bash
  `/dev/tcp`; interval 15 s, timeout 10 s, 8 retries, start period 300 s) and a Cloud Map custom
  health check, so a loading task should not be discovered (API Gateway uses the healthy resources
  of `DiscoverInstances`,
  https://docs.aws.amazon.com/apigateway/latest/developerguide/http-api-develop-integrations-private.html).
  To be confirmed live. The query task has no health check: the loader tasks run on its family.
- **Scaling.** Target tracking on service CPU 50%, both cooldowns 60 s; the AWS-managed low alarm
  still needs about 15 minutes below target before a scale-in. AZ rebalancing is off.
- **Network and identity.** Both services reuse the `query` security group and the query task role.
  Logs go to the query log group (stream prefixes `graph/`, `evidence/`), so the execution role and
  the log-derived error metrics are unchanged.
- **Throttling.** graph, evidence, and explain routes 300 rps / burst 300, with route-level metrics;
  every other route 10 / 20.
- **Configuration.** `SCHOLARCHAIN_REQUEST_RECORDS`, `SCHOLARCHAIN_SEMANTIC_QUERY_VECTORS`, a serving
  backend per service. `SCHOLARCHAIN_DYNAMODB_INDEX_PREFIX` is set only when the prefix is not
  empty (dev: empty, which is the core default).
- **Task-count evidence.** Container Insights stays off. The dashboard shows CPUUtilization
  `SampleCount` (1 minute) and the free `LiveTaskCount`. The ECS page
  https://docs.aws.amazon.com/AmazonECS/latest/developerguide/service_utilization.html no longer
  states that SampleCount equals the running tasks, so it is compared with the polled counts before
  it is cited. The running-task alarms (threshold 1, missing data breaching) hold either way; they
  detect fewer tasks than the minimum, not than a higher desired count.
- **Neptune bulk load.** New rule: `neptune` egress 443 to the S3 prefix list only. The group had no
  egress rule, and the cluster itself reads the CSVs.

Task size and memory basis (Phase 12; the Phase 14 size follows): the query task is 0.25 vCPU and 1 GB (Fargate's smallest memory that
holds a JVM comfortably), ARM64 (`docker/services/Dockerfile:8` builds `linux/arm64`, and CLAUDE.md
requires the ARM64 runtime platform). The image sets `-XX:MaxRAMPercentage=75.0`
(`Dockerfile:28`), so the heap ceiling is about 768 MB, leaving about 256 MB for metaspace, thread
stacks (16 Undertow workers, `services.http.worker-threads`), and native memory. The in-process
stores are bounded (`services.query.max-records = 100`, ceiling 1000) and LLM concurrency is
bounded (`operations.max-concurrent-llm-calls = 8`). No footprint has been measured: the
`query-memory` alarm (85%) and the Phase 14 smoke test confirm it; the fallback is
`query_cpu = 512` (cost +$0.58 per 72 h). The root filesystem is read-only with a writable
`/tmp` volume for the JVM.

Phase 14 task size (E1 ruling, point 3; `environments/dev.tfvars`): the approved run, the rebuilt
vector stand-in, and the ER decisions are baked into the image and held by the in-process
stand-in, so the dev query task is **512 CPU / 3072 MiB** (heap ceiling about 2.3 GB at
`MaxRAMPercentage=75`). `query_memory` is validated against the Fargate task sizes for the chosen
`query_cpu`. Cost +$0.0152 per hour (`docs/cost-estimate.md`, section 7). Health-check grace
(Phase 14 ruling G1, which revises the 300 s of E1 point 3): `query_health_check_grace_period_seconds
= 0` in dev, and 0 means `health_check_grace_period_seconds` is not sent for the query service.
The ECS API applies a grace period only to load-balancer, VPC Lattice, and container health
checks (https://docs.aws.amazon.com/AmazonECS/latest/APIReference/API_CreateService.html,
`healthCheckGracePeriodSeconds`), and the hashicorp/aws 6.70.0 docs call it "Only valid for
services configured to use load balancers". The query service has no load balancer and its task
definition has no container `healthCheck`, so ECS waits only for the task to reach RUNNING; the
startup verification of the baked data is reported by `/readyz`, not by an ECS health check. A
non-zero value belongs only with a load balancer or a container health check (a separate
ruling). Serving configuration on the
query container (prep-interfaces.md section 4): `SCHOLARCHAIN_SERVING_BACKEND = aws`
(Phase 15 Track 2; `image-standin` in Phase 14, and still on the graph and evidence containers)
and `SCHOLARCHAIN_PROMPTS_DIR = /opt/scholarchain/prompts`; the data and audit roots keep their
image defaults and are not set.

## 4. Network diagram (text)

```text
                        Internet
                           |
          HTTPS (execute-api default endpoint only)          Anthropic / Voyage APIs
                           |                                          ^
                 +---------v----------+                               |
                 | API Gateway HTTP   |  throttled (burst 20, 10 rps) |
                 | API, $default      |                               |
                 +---------+----------+                               |
                           | VPC link (SG vpc-link)                   |
  VPC 10.20.0.0/16, us-east-2a / us-east-2b                           |
  +------------------------|------------------------------------------|----------+
  | public 10.20.0.0/24, 10.20.1.0/24:  [NAT + EIP in AZ a only] -----+          |
  |                        |                     ^                                |
  | app 10.20.16.0/20, 10.20.32.0/20             | 0.0.0.0/0 via NAT              |
  |   Cloud Map query.<prefix>.internal (SRV)    |                                |
  |   +---------------------v--+   +-------------+---+   +---------------------+  |
  |   | query tasks (SG query) |   | worker tasks    |   | transient EMR       |  |
  |   | :8080, ARM64 Fargate   |   | (SG worker,     |   | (EMR-managed SGs)   |  |
  |   +-----------+------------+   |  optional)      |   +----------+----------+  |
  |               | 8182           +--------+--------+              |             |
  | data 10.20.128.0/22, 10.20.132.0/22     | 8182                  |             |
  |   +-----------v-------------------------v--+                    |             |
  |   | Neptune (SG neptune), no default route |                    |             |
  |   +----------------------------------------+                    |             |
  |  gateway endpoints: S3, DynamoDB (app and data route tables) <--+             |
  +-------------------------------------------------------------------------------+
  S3 buckets, DynamoDB, S3 Vectors, Secrets Manager, ECR, CloudWatch: regional services, reached
  through the gateway endpoints (S3, DynamoDB) or the NAT gateway (the rest).
```

Single-AZ egress risk (dev): the only NAT gateway is in AZ a. If AZ a fails, tasks in AZ b
lose egress (LLM, embedding, ECR, Secrets Manager, CloudWatch) until AZ a recovers; S3 and
DynamoDB stay reachable through the gateway endpoints. `nat_gateway_count = 2` removes the risk.

Security-group chain: `vpc-link` egress 8080 -> `query` ingress 8080; `query` and `worker`
egress 8182 -> `neptune` ingress 8182; `query` and `worker` egress 443 to 0.0.0.0/0 (the
external model APIs have no fixed ranges); `neptune` egress 443 to the S3 prefix list (Phase 15).
The graph and evidence tasks use the `query` group. EMR groups: section 3.4. Terraform defines no
ingress from a CIDR range; EMR may add 443 from the VPC CIDR to service-access.

## 5. Terraform state

**dev: local state (human ruling Q3, Phase 13).** The `dev` environment uses LOCAL Terraform state
on the human's machine for the whole course window. Rationale, as the human ruled it: a single
operator and a short-lived environment; the Phase 12 gate requires the remote-state design to be
documented, which it is (below), as the path for persistent environments. The state file
`infra/terraform/terraform.tfstate` stays gitignored and is never read by agents.
`scripts/deploy.sh` and `scripts/rollback.sh` back it up after every apply, and
`scripts/cleanup.sh` before its destroy, to
`~/scholarchain-tfstate-backups/<env>-<utc>-<git-sha12>-<script>.tfstate` (mode 600) and print
the backup path and sha256. `scripts/cleanup.sh` uses the local state and finds leftovers by the
`Project` tag as a fallback. There is no remote-state bootstrap step for `dev`; the first-deploy
order is Q3 (d): the ECR bootstrap plan (extended by `scripts/plan.sh` to the 3 secret
containers), `scripts/deploy.sh --bootstrap-ecr` (which also creates the EMR service-linked role),
the human puts the secret values, then the full plan, the approval record, and the apply.

**Persistent environments: remote state (design).** See `infra/terraform/README.md`, "Remote state
design (persistent environments)": S3 backend with the native lockfile, versioned, SSE-S3,
public-access blocked, TLS-only, one key per environment; the state bucket lives outside this
root and is bootstrapped once, after human sign-off, before the first apply of such an
environment.

## 6. Name mapping (infra name -> contract or configuration key)

`<p>` = `scholarchain-<environment>`; `<b>` = `<p>-<account id>`. References are file:line.

### S3 (core `modules/core/src/main/resources/scholarchain-reference.conf`)

| Infra name | Contract or config key | Source |
|---|---|---|
| bucket `<b>-raw` | `storage.raw-bucket` (env `SCHOLARCHAIN_RAW_BUCKET`) | reference.conf:41; ConfigLoader.scala:49 |
| bucket `<b>-curated` | `storage.curated-bucket` | reference.conf:42; ConfigLoader.scala:50 |
| bucket `<b>-graph` | `storage.graph-bucket` | reference.conf:43; ConfigLoader.scala:51 |
| bucket `<b>-rag` (also holds the semantic-context area) | `storage.rag-bucket` | reference.conf:44, 53; StorageSettings.scala:164 |
| bucket `<b>-reports` | `storage.reports-bucket` | reference.conf:55; ConfigLoader.scala:112 |
| bucket `<b>-logs` | `storage.logs-bucket` | reference.conf:57; ConfigLoader.scala:114 |
| prefixes `raw/`, `curated/`, `graph/`, `rag/` | `storage.raw-prefix` .. `storage.rag-prefix` | reference.conf:45-48 |
| prefix `semantic-context/` | `storage.semantic-context-prefix` | reference.conf:54 |
| prefix `reports/` | `storage.reports-prefix` | reference.conf:56 |
| prefix `logs/` | `storage.logs-prefix` | reference.conf:58 |
| prefix `graph/neptune-staging/` | Neptune loader staging copies | storage-contract.md:109-112 |
| bucket `<b>-artifacts`, prefixes `jars/`, `emr-bootstrap/`, `smoke/` | infra only: job jars, bootstrap, `SC_PIPELINE_BUCKET`/`SC_PIPELINE_PREFIX` | scripts/config/bounded-pipeline.dev.example.conf:27-33 |
| logs prefixes `emr-logs/`, `s3-access/`, `vpc-flow-logs/` | infra only: `SC_EMR_LOG_URI`, access logs, flow logs | bounded-pipeline.dev.example.conf:50 |

### DynamoDB (physical = `dynamodb.table-prefix` + logical; prefix `<p>-`)

| Logical table | Keys (type) | TTL | GSIs (index prefix + logical) | Source |
|---|---|---|---|---|
| `run-ledger` | `runId` S | none | none | RuntimeTables.scala:16-17 |
| `entity-link-cache` | `lookupKey` S, `linkKey` S | `expiresAt` | `entity-link-by-target`: `targetId` S, `lookupKey` S, INCLUDE `decision, policyVersion, expiresAt, recordJson, recordHash` | RuntimeTables.scala:18-22, 548, 554-566 |
| `query-session` | `sessionId` S, `queryId` S | `expiresAt` | none | RuntimeTables.scala:23-27 |
| `evidence-bundle` | `queryId` S, `bundleId` S | none | none | RuntimeTables.scala:28-32 |
| `artifact-registry` | `artifactId` S, `entryKey` S | none | none | RuntimeTables.scala:33-37 |
| `service-jobs` | `jobId` S | `expiresAt` | none | storage-contract.md:138-146 |
| `idempotency-keys` | `idempotencyKey` S | `expiresAt` | none | storage-contract.md:163-171 |
| `query-records` | `jobId` S | `expiresAt` | `by-query`: `queryId` S, `finishedAt` S, ALL | storage-contract.md:193-201 |
| `coauthor-edges` | `edgeId` S | none | none | Export.scala:534 |
| `researcher-metrics` | `researcherId` S, `windowKey` S | none | `rank-publication-count`, `rank-distinct-coauthor-count`, `rank-total-coauthor-occurrences`, `rank-average-coauthors-per-paper`, `rank-maximum-coauthors-on-one-paper`, `rank-weighted-degree`, `rank-coreness`: `windowKey` S + `rank<Attribute>` S, INCLUDE `recordJson, recordHash, loadRunId` | Export.scala:543; Ranking.scala:64-97 |
| `components` | `componentId` S, `windowKey` S | none | none | Export.scala:552 |
| `communities` | `communityId` S, `windowKey` S | none | none | Export.scala:561 |
| `community-membership` | `researcherId` S, `windowKey` S | none | none | Export.scala:570 |
| `researcher-bridges` | `researcherId` S, `windowKey` S | none | `rank-bridge-score`: `windowKey` S + `rankParticipationCoefficient` S, INCLUDE as above | Export.scala:587; Ranking.scala:103-109 |
| `path-results` | `pathResultId` S | none | none | Export.scala:596 |
| `path-hops` | `pathResultId` S, `hopIndex` N | none | none | Export.scala:605; LoadableAttributes.scala:272 (Integer -> N, AnalyticsItems.scala:139-143) |

Key types: every key attribute is `Text` (S) except `hopIndex` (`Integer`, N); `windowKey` is the
derived `Text` attribute (LoadableAttributes.scala:111). Rank attribute names follow
`"rank" + capitalized attribute` (Ranking.scala:73).

Contract drift (recorded in work order 03): `modules/storage/docs/storage-contract.md:217` calls
the entity-link GSI `by-target`; the code's logical name is `entity-link-by-target`
(RuntimeTables.scala:548). Terraform keeps the code name `entity-link-by-target`. The contract
wording is owned by `storage-engineer`; the orchestrator routes the correction.

GSI physical prefix: `dynamodb.index-prefix` is a proposed key (Ranking.scala:13; rag
scholarchain-rag.conf:274 for the local stand-in) with no core environment binding yet. Terraform
uses `var.dynamodb_index_prefix` (default empty, so physical = logical) and outputs it.

### S3 Vectors (core `s3-vectors.*`)

| Infra name | Key | Source |
|---|---|---|
| vector bucket `<b>-vectors` | `s3-vectors.vector-bucket` | reference.conf:123; ConfigLoader.scala:61 |
| index `researcher-profile-v1` | `s3-vectors.indexes.researchers` | reference.conf:125 |
| index `collaboration-community-v1` | `s3-vectors.indexes.communities` | reference.conf:126 |
| index `paper-abstract-v1` | `s3-vectors.indexes.abstracts` | reference.conf:127 |
| index `collaboration-path-v1` | `s3-vectors.indexes.paths` | reference.conf:128 |
| index `topic-institution-summary-v1` | `s3-vectors.indexes.topic-institutions` | reference.conf:129 |
| dimension 1024 | `s3-vectors.dimension` | reference.conf:135; rag conf:49 |
| metric `cosine` | `s3-vectors.distance-metric` | reference.conf:136; rag conf:98 |
| data type `float32` | `VectorIndexSpecs.DataType` | S3Vectors.scala:40 |
| non-filterable keys `metadataVersion, vectorKey, contentHash, textRef, evidenceRef, sidecarHash` | `VectorMetadata.NonFilterableKeys` (checked by `VectorIndexSpecs.verify`) | S3Vectors.scala:284-291, 130-133 |

### Neptune, services, secrets, models

| Infra name | Key | Source |
|---|---|---|
| cluster endpoint | `neptune.endpoint` (env `SCHOLARCHAIN_NEPTUNE_ENDPOINT`) | reference.conf:90 |
| port 8182 | `neptune.port` | reference.conf:91 |
| role `<p>-neptune-bulk-load` | `neptune.loader.iam-role-arn` (worker env) | reference.conf:98; ConfigLoader.scala:117 |
| `SCHOLARCHAIN_DYNAMODB_TABLE_PREFIX = <p>-` | `dynamodb.table-prefix` | reference.conf:110 |
| container port 8080 | `services.http.port`; Dockerfile `EXPOSE 8080` | reference.conf:288; docker/services/Dockerfile:35 |
| `SCHOLARCHAIN_SERVICE_ROLE = query`, `graph`, `evidence` (one per service, section 3.5; the gated worker keeps `all`) | `services.role` | reference.conf:288 |
| routes `ANY /v1/{proxy+}`, `GET /healthz`, `GET /readyz` | service routes (`/metrics` not routed) | Routes.scala:57-64; Dockerfile:33-34 |
| secret `<p>/api-auth-token` -> `SCHOLARCHAIN_API_KEY_SECRET_ARN` | `services.auth.api-key-secret-arn`, header `X-Api-Key` | reference.conf:299, 303 |
| secret `<p>/anthropic-api-key` -> env `ANTHROPIC_API_KEY` | rag `runtime.llm.anthropic.api-key-env` | scholarchain-rag.conf:192 |
| secret `<p>/voyage-api-key` -> env `VOYAGE_API_KEY` | rag `embedding.voyage.api-key-env` | scholarchain-rag.conf:55 |
| `SCHOLARCHAIN_EMBEDDING_PROVIDER = voyage` | `models.embedding-provider` | scholarchain-rag.conf:20 |
| `SCHOLARCHAIN_EMBEDDING_MODEL_ID = voyage-4-lite` | `models.embedding-model-id` | scholarchain-rag.conf:48 |
| `SCHOLARCHAIN_EMBEDDING_MODEL_VERSION = CHANGE_ME` | `models.embedding-model-version` (version token of the run; Phase 14) | reference.conf:159 |
| `SCHOLARCHAIN_SYNTHESIS_MODEL_ID`, `..._VERIFICATION_MODEL_ID = claude-haiku-5-5` | `models.synthesis-model-id`, `models.verification-model-id` | scholarchain-rag.conf:187 |
| `SCHOLARCHAIN_AWS_REGION = us-east-2` | `aws.region` (carry-forward B02-5: region pinned by the Terraform variable validation) | reference.conf:36 |
| EMR release `emr-spark-8.0.0`, applications `Spark` (fallback `emr-7.x`: `Hadoop`, `Spark`) | `SC_EMR_RELEASE_LABEL`, `SC_EMR_APPLICATIONS` | bounded-pipeline.dev.example.conf:38-40; run-bounded-pipeline.sh:490-499 |
| EMR types `m7g.xlarge`, core count 1, idle 900 s, step timeout 3600 s, execution 5400 s | `SC_EMR_*` | bounded-pipeline.dev.example.conf:44-63 |

### Gaps (not invented)

| Gap | Where | Owner |
|---|---|---|
| No SQS queue or DLQ name for the worker; no worker entry point or role in the services module; no runner for the loaders | section 3.1; EmbeddingWork.scala:7; reference.conf:284 | storage-engineer / service-engineer, Phase 14 (ruling Q1) |
| `dynamodb.index-prefix` has no core key or environment binding | Ranking.scala:13 ("proposed"); RuntimeConfig.scala:234 (rag local only) | domain-engineer / storage-engineer |
| The oversized-item objects have no sub-prefix of their own in code or contract: "a write-once object in the reports area" | storage-contract.md:134-136; StorageSettings.scala:165 | storage-engineer, if a narrower prefix is wanted (infra grants `storage.reports-prefix` = `reports/`, see iam-review.md 2) |
| Entity-link GSI name: contract `by-target`, code `entity-link-by-target` | storage-contract.md:217; RuntimeTables.scala:548 | storage-engineer (wording); orchestrator routes |
| Storage contract says request-state tables use "the project KMS key"; P12-R4 a chooses AWS-owned keys | storage-contract.md:124 | storage-engineer (wording) |

Resolved in work order 03 (ruling Q3): the runtime writes to `query-session` and
`evidence-bundle` and the write-once oversized-item objects are granted (iam-review.md, section 2).
