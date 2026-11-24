# IAM review (Phase 12, work orders 01 and 03; P12-R6, ruling Q3)

Eight roles in every configuration, one instance profile, three secret containers. Runtime and
deployment are separate roles; the loaders (loader task, Neptune bulk load, EMR instance) are
separate from the runtime reader. Every trust policy names one service principal (or, for the
reserved deployment role, the named role ARNs of `deployment_trusted_role_arns`) and, where the
service supports it, `aws:SourceAccount` and `aws:SourceArn` conditions. No policy grants `iam:*`,
`s3:*`, `dynamodb:*`, or any delete of data, except the S3A committer temporary-object delete on
the EMR output prefixes (E6). Names: `<p>` = `scholarchain-<environment>` (`scholarchain-dev`).

Work order 03 changes: section 2 gains the ruling-Q3 writes; section 7 drops the `RunJobFlow`
managed rule (createCluster is no longer `.sync`).

Work order 09 changes (review WO 08, `human-rulings-03.md`): section 2 gains `s3:GetObject` on
`<b>-reports/reports/*` (B08-4); section 3 is the always-created loader-task role, attached to no
service (B08-2; it replaces the gated worker-task role); section 7 records the RunJobFlow
permission check (B08-6); section 8's trust is the validated `deployment_trusted_role_arns`
variable, and the role is reserved for Phase 14 automation and unused by the current scripts
(B08-1).

Work order 11 changes (`human-rulings-04.md` item 1): section 7 gains
`elasticmapreduce:PutAutoTerminationPolicy` on this account and region's `cluster/*`, with the
`elasticmapreduce:ResourceTag/Project` condition; `PutManagedScalingPolicy` stays ungranted.

Phase 14, work order 11 changes (human ruling D6, `docs/agent-runs/phase-14/human-rulings.md`):
section 7's statement `SetAutoTerminationPolicy` drops its tag condition (see the D6 note in
section 7). No other role, action, or resource changes in this work order; the new root output
`loader_security_group_id` (T2) and the query task's size and environment are not IAM changes.

Phase 15, work order 03: **no IAM role, policy, action, or resource changes.** The graph and evidence
tasks use the query-task role (section 2) and the execution role (section 1; their logs go to the
query log group). Policy-level check against the needs of the phase:

- Request records: `PutItem` and `GetItem` on `query-records` are granted (section 2).
- aws-hybrid backend: `neptune-db` read, S3 Vectors query, `artifact-registry` reads, and
  `s3:GetObject` on `semantic-context/*` are granted (section 2).
- Loader task (query family, role override; section 3): Neptune loader start and status, the load
  tables, S3 read of `graph/*` (covers `graph/load/<run-id>/`), vector put and query, and read of the
  embedding cache below `semantic-context/*` are granted. The Neptune bulk-load role reads
  `graph/*` (section 4). The human's session passes the loader role to the task.
- Wider than needed, accepted for dev: the graph service does not write request state and the
  evidence service does not read Neptune or S3 Vectors; both share the query-task role. A split
  role is a later change.
- Model keys (work order 20, P15-1-12): the graph and evidence task definitions inject **no
  secret**; only query (and the gated worker) gets `ANTHROPIC_API_KEY` and `VOYAGE_API_KEY`. The
  API auth token is still read by ARN through the query-task role (section 2), which has no access
  to the model secrets. The shared execution role (section 1) keeps `GetSecretValue` on the two
  model secrets, because query needs it; it is used by the ECS agent, not by the container.
  `tests/query-task-env.tftest.hcl` (assertion 8) checks the injected names offline.
- Not changed: the reserved deployment role does not name the graph and evidence services.

Network (security review): one new rule, `neptune` egress TCP 443 to the S3 prefix list, so the
cluster can read bulk-load files. It opens no ingress.

## 1. `<p>-ecs-execution` (module identity)

- Assumed by: `ecs-tasks.amazonaws.com` (the ECS agent), conditions `aws:SourceAccount`, `aws:SourceArn` = this account's ECS ARNs.
- Actions and resources:
  - `ecr:GetAuthorizationToken` on `*` (exception E1).
  - `ecr:BatchCheckLayerAvailability`, `ecr:BatchGetImage`, `ecr:GetDownloadUrlForLayer` on the services repository ARN.
  - `logs:CreateLogStream`, `logs:PutLogEvents` on the query and worker log groups' log streams.
  - `secretsmanager:GetSecretValue` on the Anthropic and Voyage secret ARNs only (injected as `ANTHROPIC_API_KEY`, `VOYAGE_API_KEY`).

## 2. `<p>-query-task` (module identity): the runtime reader

- Assumed by: `ecs-tasks.amazonaws.com` (the query task), same conditions.
- Actions and resources:
  - `neptune-db:connect`, `neptune-db:ReadDataViaQuery`, `neptune-db:GetQueryStatus` on `arn:aws:neptune-db:us-east-2:<account>:<cluster-resource-id>/*` (IAM database authentication; read only).
  - `dynamodb:GetItem`, `dynamodb:Query`, `dynamodb:BatchGetItem` on the 16 named tables and their 10 named GSIs (`<table-arn>/index/<name>`).
  - `dynamodb:PutItem`, `dynamodb:UpdateItem` on `service-jobs`, `idempotency-keys`, `query-records` only (the contract's conditional writes; IAM cannot require a condition expression, so "conditional" is enforced by the code, storage-contract.md section 3). No `DeleteItem` (storage-contract.md:185-187).
  - `s3vectors:QueryVectors`, `s3vectors:GetVectors`, `s3vectors:GetIndex` on the 5 named index ARNs.
  - `s3:GetObject` on `<b>-rag/semantic-context/*` only (the `textRef` sidecars).
  - `secretsmanager:GetSecretValue` on the API auth token secret ARN (`services.auth.api-key-secret-arn`).
  - `bedrock:InvokeModel` on named foundation-model ARNs, only when `enable_bedrock = true` (default false).
  - Ruling Q3, statement `RuntimeConditionalWrites`: `dynamodb:PutItem`, `dynamodb:UpdateItem` on exactly two table ARNs, `<p>-query-session` and `<p>-evidence-bundle` (physical name = `dynamodb.table-prefix` + logical name `query-session`, `evidence-bundle`, `RuntimeTableSpecs`, RuntimeTables.scala:23-32). No index ARN, no other table, no `DeleteItem`, `BatchWriteItem`, or `TransactWriteItems`. Condition `StringEqualsIfExists dynamodb:ReturnValues = NONE`.
  - Ruling Q3, statement `WriteOnceOversizedItems`: `s3:PutObject` on `<b>-reports/reports/*` only, with condition `Null s3:if-none-match = false` (the request must carry `If-None-Match`, so an existing object is never overwritten). No `DeleteObject`, no other prefix or bucket.
  - B08-4 (human-rulings-03), statement `ReadOversizedItems`: `s3:GetObject` on the same `<b>-reports/reports/*` resource only. `WriteOnceObjects.put` reads the existing object back when the conditional PUT answers 412 (storage S3Objects.scala:238-251). Within P12-R6 ("get on named prefixes"). No `ListBucket`.
- How "conditional" is expressed (ruling Q3):
  - The code writes both tables only through `PutItem` with a `ConditionExpression` (`TableSupport.putOnce`, RuntimeTables.scala:60-73, used by `QuerySessions.recordPlan`/`recordAnswer` at :599-703 and `EvidenceBundles.put` at :763-780; adapter `DynamoDbKeyValueStore.put`, AwsAdapters.scala:285-294). IAM has no condition key that requires a `ConditionExpression`, so the condition itself is enforced by the code.
  - `dynamodb:ReturnValues = NONE`: chosen because it matches the code (the adapter never sets `ReturnValues`, whose default is `NONE`) and stops a write from reading an item back.
  - `dynamodb:LeadingKeys`: not used. The partition keys (`sessionId`, `queryId`) are derived from the request, not from the caller's identity, so no fixed value or policy variable matches the code's key use.
  - `dynamodb:Attributes`: not used. `PutItem` replaces whole items, so an attribute allow-list adds no protection there (DynamoDB fine-grained access control guide), and it would break on any added attribute.
  - `s3:if-none-match`: chosen because the code's only S3 write (`S3ObjectStore.putIfAbsent`, AwsAdapters.scala:180-197) always sends `If-None-Match: *` as a single `PutObject` (no multipart). Source: https://docs.aws.amazon.com/AmazonS3/latest/userguide/conditional-writes-enforce.html.
  - `dynamodb:UpdateItem` is granted because ruling Q3 names it; the implemented code for these two tables uses `PutItem` only (risk: unused grant, removable when Phase 14 confirms).
- Prefix choice: neither the code nor the contract names a sub-prefix for oversized items ("a write-once object in the reports area", storage-contract.md:134-136). The one named reports prefix is `storage.reports-prefix` = `reports/` (`local.prefixes.reports`; StorageSettings.scala:165). A narrower prefix needs a storage contract change first (storage-engineer).

## 3. `<p>-loader-task` (module identity): the loader

- Always created (B08-2, human-rulings-03 "Decouple, created now"), attached to no service. No implemented process runs as this role yet (the storage loaders have no entry point; infra-design.md section 3.1); Phase 14 decides where the loaders run. When the gated worker is enabled, the worker task definition uses this role (no second loader role) and the role also gets the inline policy `worker-queue`.
- Assumed by: `ecs-tasks.amazonaws.com` only, conditions `aws:SourceAccount` = this account and `aws:SourceArn` like `arn:aws:ecs:us-east-2:<account>:*`. A narrower task-definition or cluster ARN is not supported for task-role trust (https://docs.aws.amazon.com/AmazonECS/latest/developerguide/task-iam-roles.html: "Using the aws:SourceArn condition key to specify a specific cluster is not currently supported").
- Who can attach it: nobody today. The reserved deployment role may pass it (`iam:PassRole`) only when the worker exists. Applying Terraform with the worker enabled is the only path that attaches it.
- Separation: no runtime route, no secret (`secretsmanager:*` absent), no ECS, ECR, or IAM action. The query (runtime) role has none of the loader actions below.
- Actions and resources (inline policy `loader`):
  - `neptune-db:connect`, `StartLoaderJob`, `GetLoaderJobStatus`, `ListLoaderJobs`, `CancelLoaderJob`, `ReadDataViaQuery`, `GetQueryStatus` on the cluster's `neptune-db` resource.
  - `dynamodb:GetItem`, `Query`, `BatchGetItem`, `PutItem`, `UpdateItem`, `BatchWriteItem`, `DescribeTable` on the 8 analytics tables, `artifact-registry` (load states, pointers), `run-ledger`, `entity-link-cache`, and their GSIs. No `DeleteItem`.
  - `s3vectors:PutVectors`, `GetVectors`, `ListVectors`, `QueryVectors`, `GetIndex` on the 5 index ARNs; `s3vectors:ListIndexes`, `GetVectorBucket` on the vector bucket ARN.
  - `s3:GetObject` on `<b>-graph/graph/*`, `<b>-rag/rag/*`, `<b>-rag/semantic-context/*`; `s3:PutObject` on `<b>-graph/graph/neptune-staging/*` and `<b>-rag/semantic-context/*`; `s3:ListBucket` on the graph and rag buckets with `s3:prefix` conditions.
- Inline policy `worker-queue` (only with the gated worker, `count = worker_enabled`): `sqs:ReceiveMessage`, `DeleteMessage`, `ChangeMessageVisibility`, `GetQueueAttributes` on the worker queue ARN.

## 4. `<p>-neptune-bulk-load` (module neptune)

- Assumed by: `rds.amazonaws.com` (Neptune bulk loader), condition `aws:SourceAccount`. Attached to the cluster (`iam_roles`).
- Actions: `s3:GetObject` on `<b>-graph/graph/*`; `s3:ListBucket` on the graph bucket with `s3:prefix = graph/*`.

## 5. `<p>-emr-service` (module emr)

- Assumed by: `elasticmapreduce.amazonaws.com`, conditions `aws:SourceAccount`, `aws:SourceArn` = this account's EMR ARNs.
- Managed policy `AmazonEMRServicePolicy_v2` (AWS-maintained; acts on EC2 resources tagged `for-use-with-amazon-emr-managed-policies = true`). Exception E5. Work order 05 tag check against the v6 policy document (https://docs.aws.amazon.com/aws-managed-policy/latest/reference/AmazonEMRServicePolicy_v2.html) and the tagging guide (https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-managed-iam-policies.html):
  - Tagged by Terraform: the two app subnets and the three EMR security groups (required: "you must manually tag EC2 subnets and EC2 security groups"), and the VPC.
  - Why the VPC: on EMR 8.x and emr-spark-8 private-subnet clusters, EMR creates the EMR service interface endpoint (`aws.api.<region>.emr-service-cell01`) in the VPC (https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-clusters-in-a-vpc.html, Private subnets). The policy statement `CreateAndModifyEmrServiceVPCEndpoint` allows `ec2:CreateVpcEndpoint` and `ec2:ModifyVpcEndpoint` on vpc, subnet, and security-group only with the tag. Side effect: statement `CreateDefaultSecurityGroupInVPCWithEMRTags` also lets EMR create default EMR security groups in this VPC; the pipeline always passes its three groups, so this is not used.
  - Passed at RunJobFlow: the state machine's `Tags` (and `scripts/run-bounded-pipeline.sh --tags`) include `for-use-with-amazon-emr-managed-policies=true`; EMR propagates it to the instances, EBS volumes, service-access ENIs, and launch templates it creates (statements `CreateEMRTaggedInstancesAndVolumes`, `CreateNetworkInterfaceNeededForPrivateSubnet`, `CreateEMRTaggedLaunchTemplate` need it as a request tag).
  - Not needed: placement groups (`EMR_*` names, no tag condition), AMIs, key pairs.
- Inline: `iam:PassRole` on `<p>-emr-instance` with `iam:PassedToService = ec2.amazonaws.com`.

## 6. `<p>-emr-instance` and instance profile `<p>-emr-instance` (module emr)

- Assumed by: `ec2.amazonaws.com` (the cluster nodes).
- Actions:
  - `s3:GetObject` on `<b>-raw/raw/*`, `<b>-artifacts/jars/*`, `<b>-artifacts/emr-bootstrap/*`.
  - `s3:GetObject`, `PutObject`, `DeleteObject`, `AbortMultipartUpload`, `ListMultipartUploadParts` on `<b>-curated/curated/*`, `<b>-graph/graph/*`, `<b>-rag/rag/*`, `<b>-rag/semantic-context/*`, `<b>-artifacts/smoke/*` (exception E6).
  - `s3:PutObject` on `<b>-logs/emr-logs/*`.
  - `s3:ListBucket`, `ListBucketMultipartUploads` per bucket with `s3:prefix` conditions; `s3:GetBucketLocation` on those buckets.
- The raw bucket is read-only to the cluster.

## 7. `<p>-emr-pipeline-states` (module workflow)

- Assumed by: `states.amazonaws.com`, condition `aws:SourceAccount`.
- Actions:
  - `elasticmapreduce:RunJobFlow` on `*` with `aws:RequestTag/Project = scholarchain` and `aws:RequestTag/for-use-with-amazon-emr-managed-policies = true` (exception E2). Both match the `Tags` the state machine's `CreateCluster` sends (`local.cluster_tags` = the required tags plus the managed-policy tag; work order 05).
  - `elasticmapreduce:AddTags` on `cluster/*` with the same request-tag condition.
  - `DescribeCluster`, `TerminateJobFlows`, `SetTerminationProtection`, `AddJobFlowSteps`, `DescribeStep`, `CancelSteps`, `ListSteps` on `arn:aws:elasticmapreduce:us-east-2:<account>:cluster/*` with `elasticmapreduce:ResourceTag/Project = scholarchain`.
  - Statement `SetAutoTerminationPolicy` (Phase 12 work order 11, human-rulings-04 item 1; condition dropped by Phase 14 ruling D6): `elasticmapreduce:PutAutoTerminationPolicy` on `arn:aws:elasticmapreduce:us-east-2:<account>:cluster/*` (this account and region only), **no condition**.
  - `iam:PassRole` on `<p>-emr-service` and `<p>-emr-instance` with `iam:PassedToService` in (`elasticmapreduce.amazonaws.com`, `ec2.amazonaws.com`).
  - `events:PutTargets`, `PutRule`, `DescribeRule` on the two Step Functions managed rules for the EMR `.sync` integrations in use (`StepFunctionsGetEventForEMRAddJobFlowStepsRule`, `...TerminateJobFlowsRule`). `createCluster` is request-response since work order 03, so the `RunJobFlowRule` grant was removed.
  - `logs:CreateLogDelivery`, `GetLogDelivery`, `UpdateLogDelivery`, `DeleteLogDelivery`, `ListLogDeliveries`, `PutResourcePolicy`, `DescribeResourcePolicies`, `DescribeLogGroups` on `*` (exception E3).
- RunJobFlow with an auto-termination policy and managed scaling (B08-6 check; work order 11, human-rulings-04 item 1):
  - The Service Authorization Reference lists exactly `elasticmapreduce:RunJobFlow`, `elasticmapreduce:AddTags`, and `iam:PassRole` for the RunJobFlow operation (https://docs.aws.amazon.com/service-authorization/latest/reference/list_emr.html, "API operations defined by Amazon Elastic MapReduce"; the older URL `list_amazonelasticmapreduce.html` now redirects there).
  - The EMR auto-termination guide (https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-auto-termination-policy.html, "Permissions to use auto-termination") asks for `PutAutoTerminationPolicy` (with `Get` and `Remove`) "before you can apply and manage auto-termination policies", on `arn:aws:elasticmapreduce:<region>:<account>:cluster/*`. Ruling 1 resolves the open point: `PutAutoTerminationPolicy` is granted. `GetAutoTerminationPolicy` and `RemoveAutoTerminationPolicy` are not: the state machine never reads or removes the policy.
  - Condition (Phase 12): the reference's "Actions defined by Amazon Elastic MapReduce" table lists, for `PutAutoTerminationPolicy`, resource type `cluster*` (required) and condition keys `aws:ResourceTag/${TagKey}` and `elasticmapreduce:ResourceTag/${TagKey}` (same URL). Phase 12 used `elasticmapreduce:ResourceTag/Project = scholarchain`.
  - **IAM-review note, Phase 14 ruling D6 (tag condition dropped).** What changed: the `elasticmapreduce:ResourceTag/Project` condition is removed from `SetAutoTerminationPolicy`; the action (only `PutAutoTerminationPolicy`) and the resource (`arn:aws:elasticmapreduce:us-east-2:<account>:cluster/*`, this account and Region only) are unchanged. Why: the auto-termination policy is applied during `RunJobFlow`, and no AWS document says whether EMR evaluates a resource-tag condition on this action after the launch tags are attached; if it is evaluated before, the condition denies the launch (`CreateClusterFailed`), the residual risk recorded below. Effect on least privilege: the states role can now set (not read or remove) an auto-termination policy on any EMR cluster in this account and Region, including clusters not tagged `Project = scholarchain`. Bounds: setting an auto-termination policy can only shorten an idle cluster's life (it cannot start, resize, read, or reach data); the role is assumed only by `states.amazonaws.com` with `aws:SourceAccount` = this account, and only the pipeline state machine uses it; every other EMR action of the role keeps its tag condition (`DriveOwnClusters`, `TagNewCluster`) or request-tag condition (`CreateTaggedCluster`). Reviewer check: the plan shows an in-place update of `module.workflow.aws_iam_role_policy.states` only (no new role, no new action). Revisit: if the Phase 15 pipeline run shows the action is evaluated after tagging, the condition may be restored by a reviewed change.
  - `PutManagedScalingPolicy` is **not** granted. The reference lists it as a separate operation (resource `cluster*`, the same two resource-tag keys) and does not list it under RunJobFlow; the managed scaling guide (https://docs.aws.amazon.com/emr/latest/ManagementGuide/managed-scaling-configure.html) shows managed scaling enabled at launch through `create-cluster --managed-scaling-policy` and names no extra permission for it.
  - Residual risk (Phase 12 text; the tag-condition part is resolved by D6 above): no document says whether EMR evaluates the resource-tag condition after the RunJobFlow tags are attached. With the condition dropped, the remaining risk is `PutManagedScalingPolicy`: if a pipeline run shows an AccessDenied naming it, RunJobFlow fails before any cluster exists (state `CreateClusterFailed`), and the next step is a reviewed change granting it the same way.

## 8. `<p>-deployment` (module identity): reserved, unused by the current scripts

- Status (B08-1, human-rulings-03): reserved for Phase 14 automation. **No current script assumes it.** `scripts/deploy.sh`, `rollback.sh`, `run-bounded-pipeline.sh`, and `cleanup.sh` are run by the human with their own exported session credentials; Terraform is applied by that session on the approved path.
- Assumed by: exactly the role ARNs in the root variable `deployment_trusted_role_arns` (no default). Validation: at least one entry; each matches `^arn:aws:iam::[0-9]{12}:role/.+$` and contains neither `:root` nor `*`; a lifecycle precondition requires each to be in the planned account. `scripts/plan.sh` passes the human's AccountFullAccessRole ARN, resolved read-only (`sts get-caller-identity` for the role name, then `iam get-role --query Role.Arn` for the ARN with its path), or the `--deployment-trust-role-arn` override; it prints the value and records it in the plan summary. `deploy.sh` and `rollback.sh` check that the approved plan carries a valid value; they never plan again. The caller also needs `sts:AssumeRole` in its own policy. Session at most 1 hour.
- Actions:
  - `ecr:GetAuthorizationToken` on `*` (E1); image push and describe actions on the services repository ARN.
  - `ecs:RegisterTaskDefinition`, `ecs:DescribeTaskDefinition` on `*` (exception E4).
  - `ecs:UpdateService`, `ecs:DescribeServices` on the query (and worker) service ARNs; `ecs:DescribeClusters` on the cluster ARN; `ecs:ListTasks`, `ecs:DescribeTasks` on `*` with `ecs:cluster` = the cluster ARN (exception E4).
  - `iam:PassRole` on the execution and query-task roles (and the loader-task role only when the gated worker exists) with `iam:PassedToService = ecs-tasks.amazonaws.com`.
  - `states:StartExecution` on the pipeline state machine; `DescribeExecution`, `StopExecution`, `GetExecutionHistory` on its executions.
  - `s3:GetObject`, `PutObject` on `<b>-artifacts/jars/*`, `emr-bootstrap/*`, `smoke/*`; `s3:ListBucket` on the artifacts bucket.
  - `logs:FilterLogEvents`, `GetLogEvents`, `DescribeLogStreams` on the project log groups.
- No data-plane access (no DynamoDB, Neptune, S3 Vectors, or data-bucket access).

## 9. `Resource "*"` exceptions

| Id | Role | Actions | AWS reason |
|---|---|---|---|
| E1 | ecs-execution, deployment | `ecr:GetAuthorizationToken` | The action has no resource-level permissions (it returns a registry-wide token). |
| E2 | emr-pipeline-states | `elasticmapreduce:RunJobFlow` | The cluster ARN does not exist before the call; scoped by the `aws:RequestTag/Project` and `aws:RequestTag/for-use-with-amazon-emr-managed-policies` conditions, and every later action is scoped to tagged `cluster/*`. |
| E3 | emr-pipeline-states | CloudWatch Logs log-delivery actions | Vended-log delivery actions for Step Functions logging have no resource-level permissions (Step Functions logging documentation). |
| E4 | deployment | `ecs:RegisterTaskDefinition`, `ecs:DescribeTaskDefinition`; `ecs:ListTasks`, `ecs:DescribeTasks` | The task-definition actions have no resource-level permissions; the task actions are scoped by the `ecs:cluster` condition. |
| E5 | emr-service | `AmazonEMRServicePolicy_v2` (AWS managed) | EMR needs EC2 create and describe actions on resources unknown in advance; the v2 policy scopes mutations by the `for-use-with-amazon-emr-managed-policies` tag. |
| E6 | emr-instance | `s3:DeleteObject` on output prefixes | Not a `*` resource; listed because it is the only data delete: the S3A committers delete their own `_temporary` and pending objects. Raw inputs are never deletable. |

Resource policies: every bucket denies non-TLS access; the logs bucket admits only the S3 logging
service (own account, own buckets) and VPC flow-log delivery (own account); the vector bucket
denies every principal outside the account; the worker queues (when created) deny non-TLS access.

Resolved IAM point (human-rulings-02 item 2): the Step Functions EMR integration guide says
`createCluster` needs permission to create the service-linked role `AWSServiceRoleForEMRCleanup`
if it does not exist yet (https://docs.aws.amazon.com/step-functions/latest/dg/connect-emr.html).
The states role is deliberately **not** granted `iam:CreateServiceLinkedRole`. The role is created
once, idempotently, by the human-run `scripts/deploy.sh` (step `emr-service-linked-role`) before the
apply; see `docs/infra-design.md`, section 3.3. No Terraform IAM change.
