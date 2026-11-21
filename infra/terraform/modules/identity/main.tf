# Identity and secrets (P12-R6).
#
# Secrets Manager: secret containers only (Anthropic API key, Voyage API key, services API auth
# token). No secret version, no value, no generated password: the human puts the values in out of
# band in Phase 14. Encryption: the AWS-managed key aws/secretsmanager (P12-R4 a).
#
# Roles:
#   ecs-execution   ECS agent: pull the image, write task logs, inject the two model API keys.
#   query-task      runtime reader: read-only on data plus the conditional writes of the three
#                   request-state tables, of query-session and evidence-bundle, and the
#                   write-once oversized-item objects under the reports prefix (Phase 12 ruling
#                   Q3); reads the API auth token by ARN. No deletes.
#   loader-task     loader: writes the analytics tables, starts Neptune bulk loads, puts vectors.
#                   Always created (human-rulings-03, B08-2), attached to no service: no
#                   implemented process runs as it yet (docs/infra-design.md section 3.1). The
#                   gated worker uses this role when it is enabled; only then does it also get the
#                   queue-consume policy.
#   deployment      reserved for Phase 14 automation (image push, service update, pipeline start);
#                   unused by the current scripts, which the human runs with their own session.
#                   Trusts exactly the role ARNs in deployment_trusted_role_arns (B08-1).
# The Neptune bulk-load role is in the neptune module; the EMR roles are in the emr module; the
# Step Functions role is in the workflow module. Every Resource "*" is listed in docs/iam-review.md.
terraform {
  required_providers {
    aws = {
      source = "hashicorp/aws"
    }
  }
}

variable "name_prefix" {
  type = string
}

variable "partition" {
  type = string
}

variable "region" {
  type = string
}

variable "account_id" {
  type = string
}

variable "secret_recovery_window_days" {
  type = number
}

variable "log_group_arns" {
  type = map(string)
}

variable "ecr_repository_arn" {
  type = string
}

variable "ecs_cluster_name" {
  type = string
}

variable "ecs_service_arns" {
  type = list(string)
}

variable "table_arns" {
  description = "DynamoDB table ARNs by logical name."
  type        = map(string)
}

variable "index_names" {
  description = "Physical GSI names by logical table name."
  type        = map(list(string))
}

variable "request_state_tables" {
  type = list(string)
}

variable "runtime_write_tables" {
  description = "Logical runtime tables the query task writes with conditional PutItem (ruling Q3): query-session, evidence-bundle."
  type        = list(string)
}

variable "oversized_object_prefix" {
  description = "Prefix in the reports bucket for write-once oversized-item objects (storage-contract.md:134-136; storage.reports-prefix)."
  type        = string
}

variable "loader_tables" {
  description = "Logical tables the worker (loader) writes."
  type        = list(string)
}

variable "neptune_cluster_resource_id" {
  type = string
}

variable "vector_bucket_arn" {
  type = string
}

variable "vector_index_arns" {
  type = map(string)
}

variable "bucket_arns" {
  type = map(string)
}

variable "prefixes" {
  type = map(string)
}

variable "neptune_staging_prefix" {
  type = string
}

variable "job_jar_prefix" {
  type = string
}

variable "emr_bootstrap_prefix" {
  type = string
}

variable "pipeline_work_prefix" {
  type = string
}

variable "worker_enabled" {
  type = bool
}

variable "worker_queue_arn" {
  type     = string
  nullable = true
}

variable "deployment_trusted_role_arns" {
  description = "IAM role ARNs the deployment role trusts (validated in the root module; no :root, no *)."
  type        = list(string)
}

variable "enable_bedrock" {
  type = bool
}

variable "bedrock_model_ids" {
  type = list(string)
}

variable "state_machine_arn" {
  type = string
}

variable "execution_arn_glob" {
  type = string
}

locals {
  table_and_index_arns = {
    for t, arn in var.table_arns : t => concat([arn], [for ix in lookup(var.index_names, t, []) : "${arn}/index/${ix}"])
  }
  all_table_resources    = flatten(values(local.table_and_index_arns))
  request_state_arns     = [for t in var.request_state_tables : var.table_arns[t]]
  runtime_write_arns     = [for t in var.runtime_write_tables : var.table_arns[t]]
  loader_table_resources = flatten([for t in var.loader_tables : local.table_and_index_arns[t]])
  neptune_db_resource    = "arn:${var.partition}:neptune-db:${var.region}:${var.account_id}:${var.neptune_cluster_resource_id}/*"
  vector_index_arns      = values(var.vector_index_arns)
  cluster_arn            = "arn:${var.partition}:ecs:${var.region}:${var.account_id}:cluster/${var.ecs_cluster_name}"
  log_streams            = [for k, arn in var.log_group_arns : "${arn}:log-stream:*" if contains(["query", "worker"], k)]
  bedrock_model_arns     = [for m in var.bedrock_model_ids : "arn:${var.partition}:bedrock:${var.region}::foundation-model/${m}"]
}

# ---------------------------------------------------------------------------------------------
# Secret containers (no versions, no values)
# ---------------------------------------------------------------------------------------------

resource "aws_secretsmanager_secret" "this" {
  for_each = {
    anthropic_api_key = "Anthropic API key of the runtime (env ANTHROPIC_API_KEY, rag runtime.llm.anthropic.api-key-env)"
    voyage_api_key    = "Voyage AI API key (env VOYAGE_API_KEY, rag embedding.voyage.api-key-env)"
    api_auth_token    = "Services API key (services.auth.api-key-secret-arn, header X-Api-Key)"
  }

  name                    = "${var.name_prefix}/${replace(each.key, "_", "-")}"
  description             = each.value
  recovery_window_in_days = var.secret_recovery_window_days
}

# ---------------------------------------------------------------------------------------------
# Shared trust policy of the ECS roles
# ---------------------------------------------------------------------------------------------

data "aws_iam_policy_document" "ecs_tasks_trust" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ecs-tasks.amazonaws.com"]
    }
    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [var.account_id]
    }
    condition {
      test     = "ArnLike"
      variable = "aws:SourceArn"
      values   = ["arn:${var.partition}:ecs:${var.region}:${var.account_id}:*"]
    }
  }
}

# ---------------------------------------------------------------------------------------------
# ECS task execution role
# ---------------------------------------------------------------------------------------------

resource "aws_iam_role" "ecs_execution" {
  name               = "${var.name_prefix}-ecs-execution"
  description        = "ECS agent: image pull, task logs, model API key injection"
  assume_role_policy = data.aws_iam_policy_document.ecs_tasks_trust.json
}

data "aws_iam_policy_document" "ecs_execution" {
  statement {
    sid       = "EcrAuthToken"
    actions   = ["ecr:GetAuthorizationToken"]
    resources = ["*"] # AWS: GetAuthorizationToken has no resource-level permissions
  }

  statement {
    sid       = "PullServicesImage"
    actions   = ["ecr:BatchCheckLayerAvailability", "ecr:BatchGetImage", "ecr:GetDownloadUrlForLayer"]
    resources = [var.ecr_repository_arn]
  }

  statement {
    sid       = "TaskLogs"
    actions   = ["logs:CreateLogStream", "logs:PutLogEvents"]
    resources = local.log_streams
  }

  statement {
    sid     = "InjectModelApiKeys"
    actions = ["secretsmanager:GetSecretValue"]
    resources = [
      aws_secretsmanager_secret.this["anthropic_api_key"].arn,
      aws_secretsmanager_secret.this["voyage_api_key"].arn,
    ]
  }
}

resource "aws_iam_role_policy" "ecs_execution" {
  name   = "execution"
  role   = aws_iam_role.ecs_execution.id
  policy = data.aws_iam_policy_document.ecs_execution.json
}

# ---------------------------------------------------------------------------------------------
# Query task role: the runtime reader
# ---------------------------------------------------------------------------------------------

resource "aws_iam_role" "query_task" {
  name               = "${var.name_prefix}-query-task"
  description        = "Runtime reader: read-only data access plus request-state conditional writes"
  assume_role_policy = data.aws_iam_policy_document.ecs_tasks_trust.json
}

data "aws_iam_policy_document" "query_task" {
  statement {
    sid       = "NeptuneReadViaIamAuth"
    actions   = ["neptune-db:connect", "neptune-db:ReadDataViaQuery", "neptune-db:GetQueryStatus"]
    resources = [local.neptune_db_resource]
  }

  statement {
    sid       = "DynamoDbRead"
    actions   = ["dynamodb:GetItem", "dynamodb:Query", "dynamodb:BatchGetItem"]
    resources = local.all_table_resources
  }

  statement {
    sid       = "RequestStateConditionalWrites"
    actions   = ["dynamodb:PutItem", "dynamodb:UpdateItem"]
    resources = local.request_state_arns
  }

  # Ruling Q3: QuerySessions.recordPlan/recordAnswer and EvidenceBundles.put
  # (storage RuntimeTables.scala:599-703, 763-780). The code writes only through PutItem with a
  # ConditionExpression (TableSupport.putOnce, RuntimeTables.scala:60-73; AwsAdapters.scala:285-294)
  # and never sets ReturnValues. IAM has no condition key that requires a ConditionExpression, so
  # "conditional" is enforced by the code; IAM pins ReturnValues to NONE (no item read-back through
  # a write). dynamodb:LeadingKeys is not used: the keys are request-derived (sessionId, queryId),
  # not caller-identity values. No DeleteItem.
  statement {
    sid       = "RuntimeConditionalWrites"
    actions   = ["dynamodb:PutItem", "dynamodb:UpdateItem"]
    resources = local.runtime_write_arns
    condition {
      test     = "StringEqualsIfExists"
      variable = "dynamodb:ReturnValues"
      values   = ["NONE"]
    }
  }

  # Ruling Q3: write-once oversized-item objects in the reports area (storage-contract.md:134-136).
  # The code's only S3 write sends If-None-Match: * (S3ObjectStore.putIfAbsent,
  # AwsAdapters.scala:180-197), so IAM requires that header: an existing object is never
  # overwritten. No DeleteObject, no other prefix.
  statement {
    sid       = "WriteOnceOversizedItems"
    actions   = ["s3:PutObject"]
    resources = ["${var.bucket_arns["reports"]}/${var.oversized_object_prefix}*"]
    condition {
      test     = "Null"
      variable = "s3:if-none-match"
      values   = ["false"]
    }
  }

  # B08-4 (human-rulings-03): WriteOnceObjects.put reads the existing object back with GetObject
  # when the conditional PUT answers 412 (storage S3Objects.scala:238-251). Same resource as the
  # write above; P12-R6 allows get on named prefixes. No ListBucket, no other prefix.
  statement {
    sid       = "ReadOversizedItems"
    actions   = ["s3:GetObject"]
    resources = ["${var.bucket_arns["reports"]}/${var.oversized_object_prefix}*"]
  }

  statement {
    sid       = "VectorQuery"
    actions   = ["s3vectors:QueryVectors", "s3vectors:GetVectors", "s3vectors:GetIndex"]
    resources = local.vector_index_arns
  }

  statement {
    sid       = "ReadSemanticContext"
    actions   = ["s3:GetObject"]
    resources = ["${var.bucket_arns["rag"]}/${var.prefixes.semantic_context}*"]
  }

  statement {
    sid       = "ReadApiAuthToken"
    actions   = ["secretsmanager:GetSecretValue"]
    resources = [aws_secretsmanager_secret.this["api_auth_token"].arn]
  }

  dynamic "statement" {
    for_each = var.enable_bedrock && length(local.bedrock_model_arns) > 0 ? [1] : []
    content {
      sid       = "BedrockInvoke"
      actions   = ["bedrock:InvokeModel"]
      resources = local.bedrock_model_arns
    }
  }
}

resource "aws_iam_role_policy" "query_task" {
  name   = "runtime-read"
  role   = aws_iam_role.query_task.id
  policy = data.aws_iam_policy_document.query_task.json
}

# ---------------------------------------------------------------------------------------------
# Loader task role (separate from the runtime reader). Always created and attached to no service
# (human-rulings-03, B08-2): the storage loaders are library classes with no entry point yet (no
# `main` in modules/storage), so the identity exists for review before Phase 14 decides where the
# loaders run. ECS-task trust with aws:SourceAccount and aws:SourceArn = this account's ECS ARNs in
# the Region (a narrower task-definition or cluster ARN is not supported for task roles,
# https://docs.aws.amazon.com/AmazonECS/latest/developerguide/task-iam-roles.html). The gated
# worker uses this role; only then does it get the queue-consume policy below. No runtime routes,
# no secret, no ECS, ECR, or IAM action.
# ---------------------------------------------------------------------------------------------

resource "aws_iam_role" "loader" {
  name               = "${var.name_prefix}-loader-task"
  description        = "Loader: DynamoDB loads, Neptune bulk-load requests, vector puts (attached to no service)"
  assume_role_policy = data.aws_iam_policy_document.ecs_tasks_trust.json
}

data "aws_iam_policy_document" "loader" {
  statement {
    sid = "NeptuneBulkLoad"
    actions = [
      "neptune-db:connect",
      "neptune-db:StartLoaderJob",
      "neptune-db:GetLoaderJobStatus",
      "neptune-db:ListLoaderJobs",
      "neptune-db:CancelLoaderJob",
      "neptune-db:ReadDataViaQuery",
      "neptune-db:GetQueryStatus",
    ]
    resources = [local.neptune_db_resource]
  }

  statement {
    sid = "DynamoDbLoad"
    actions = [
      "dynamodb:GetItem",
      "dynamodb:Query",
      "dynamodb:BatchGetItem",
      "dynamodb:PutItem",
      "dynamodb:UpdateItem",
      "dynamodb:BatchWriteItem",
      "dynamodb:DescribeTable",
    ]
    resources = local.loader_table_resources
  }

  statement {
    sid = "VectorLoad"
    actions = [
      "s3vectors:PutVectors",
      "s3vectors:GetVectors",
      "s3vectors:ListVectors",
      "s3vectors:QueryVectors",
      "s3vectors:GetIndex",
    ]
    resources = local.vector_index_arns
  }

  statement {
    sid       = "VectorListIndexes"
    actions   = ["s3vectors:ListIndexes", "s3vectors:GetVectorBucket"]
    resources = [var.vector_bucket_arn]
  }

  statement {
    sid     = "ReadExports"
    actions = ["s3:GetObject"]
    resources = [
      "${var.bucket_arns["graph"]}/${var.prefixes.graph}*",
      "${var.bucket_arns["rag"]}/${var.prefixes.rag}*",
      "${var.bucket_arns["rag"]}/${var.prefixes.semantic_context}*",
    ]
  }

  statement {
    sid     = "WriteStagingAndSidecars"
    actions = ["s3:PutObject"]
    resources = [
      "${var.bucket_arns["graph"]}/${var.neptune_staging_prefix}*",
      "${var.bucket_arns["rag"]}/${var.prefixes.semantic_context}*",
    ]
  }

  statement {
    sid       = "ListGraphExport"
    actions   = ["s3:ListBucket"]
    resources = [var.bucket_arns["graph"]]
    condition {
      test     = "StringLike"
      variable = "s3:prefix"
      values   = ["${var.prefixes.graph}*"]
    }
  }

  statement {
    sid       = "ListRagExport"
    actions   = ["s3:ListBucket"]
    resources = [var.bucket_arns["rag"]]
    condition {
      test     = "StringLike"
      variable = "s3:prefix"
      values   = ["${var.prefixes.rag}*", "${var.prefixes.semantic_context}*"]
    }
  }
}

resource "aws_iam_role_policy" "loader" {
  name   = "loader"
  role   = aws_iam_role.loader.id
  policy = data.aws_iam_policy_document.loader.json
}

# Queue consumption: only with the gated worker, which runs as the loader role.
data "aws_iam_policy_document" "loader_queue" {
  count = var.worker_enabled ? 1 : 0

  statement {
    sid       = "ConsumeWorkerQueue"
    actions   = ["sqs:ReceiveMessage", "sqs:DeleteMessage", "sqs:ChangeMessageVisibility", "sqs:GetQueueAttributes"]
    resources = [var.worker_queue_arn]
  }
}

resource "aws_iam_role_policy" "loader_queue" {
  count = var.worker_enabled ? 1 : 0

  name   = "worker-queue"
  role   = aws_iam_role.loader.id
  policy = data.aws_iam_policy_document.loader_queue[0].json
}

# ---------------------------------------------------------------------------------------------
# Deployment role: reserved for Phase 14 automation and unused by the current scripts (the human
# runs deploy.sh, rollback.sh, and the pipeline with their own session; B08-1). It trusts exactly the
# role ARNs in deployment_trusted_role_arns (plan.sh passes the human's role ARN, resolved
# read-only); never the account root, never a wildcard.
# ---------------------------------------------------------------------------------------------

data "aws_iam_policy_document" "deployment_trust" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "AWS"
      identifiers = var.deployment_trusted_role_arns
    }
  }
}

resource "aws_iam_role" "deployment" {
  name                 = "${var.name_prefix}-deployment"
  description          = "Reserved for Phase 14 automation: image push, service update, pipeline start (no data access)"
  assume_role_policy   = data.aws_iam_policy_document.deployment_trust.json
  max_session_duration = 3600

  lifecycle {
    precondition {
      condition     = alltrue([for a in var.deployment_trusted_role_arns : split(":", a)[4] == var.account_id])
      error_message = "Every deployment_trusted_role_arns entry must be a role in the planned account."
    }
  }
}

data "aws_iam_policy_document" "deployment" {
  statement {
    sid       = "EcrAuthToken"
    actions   = ["ecr:GetAuthorizationToken"]
    resources = ["*"] # AWS: no resource-level permissions
  }

  statement {
    sid = "PushServicesImage"
    actions = [
      "ecr:BatchCheckLayerAvailability",
      "ecr:InitiateLayerUpload",
      "ecr:UploadLayerPart",
      "ecr:CompleteLayerUpload",
      "ecr:PutImage",
      "ecr:BatchGetImage",
      "ecr:DescribeImages",
      "ecr:DescribeImageScanFindings",
    ]
    resources = [var.ecr_repository_arn]
  }

  statement {
    sid       = "TaskDefinitions"
    actions   = ["ecs:RegisterTaskDefinition", "ecs:DescribeTaskDefinition"]
    resources = ["*"] # AWS: these actions have no resource-level permissions
  }

  statement {
    sid       = "UpdateServices"
    actions   = ["ecs:UpdateService", "ecs:DescribeServices"]
    resources = var.ecs_service_arns
  }

  statement {
    sid       = "DescribeCluster"
    actions   = ["ecs:DescribeClusters"]
    resources = [local.cluster_arn]
  }

  statement {
    sid       = "InspectTasks"
    actions   = ["ecs:ListTasks", "ecs:DescribeTasks"]
    resources = ["*"] # scoped by the ecs:cluster condition below
    condition {
      test     = "ArnEquals"
      variable = "ecs:cluster"
      values   = [local.cluster_arn]
    }
  }

  statement {
    sid     = "PassTaskRoles"
    actions = ["iam:PassRole"]
    # The loader role only when the gated worker (the one service that runs as it) exists.
    resources = concat([aws_iam_role.ecs_execution.arn, aws_iam_role.query_task.arn], var.worker_enabled ? [aws_iam_role.loader.arn] : [])
    condition {
      test     = "StringEquals"
      variable = "iam:PassedToService"
      values   = ["ecs-tasks.amazonaws.com"]
    }
  }

  statement {
    sid       = "StartPipeline"
    actions   = ["states:StartExecution"]
    resources = [var.state_machine_arn]
  }

  statement {
    sid       = "WatchPipeline"
    actions   = ["states:DescribeExecution", "states:StopExecution", "states:GetExecutionHistory"]
    resources = [var.execution_arn_glob]
  }

  statement {
    sid     = "StageArtifacts"
    actions = ["s3:GetObject", "s3:PutObject"]
    resources = [
      "${var.bucket_arns["artifacts"]}/${var.job_jar_prefix}*",
      "${var.bucket_arns["artifacts"]}/${var.emr_bootstrap_prefix}*",
      "${var.bucket_arns["artifacts"]}/${var.pipeline_work_prefix}*",
    ]
  }

  statement {
    sid       = "ListArtifacts"
    actions   = ["s3:ListBucket"]
    resources = [var.bucket_arns["artifacts"]]
  }

  statement {
    sid       = "ReadServiceLogs"
    actions   = ["logs:FilterLogEvents", "logs:GetLogEvents", "logs:DescribeLogStreams"]
    resources = [for arn in values(var.log_group_arns) : "${arn}:*"]
  }
}

resource "aws_iam_role_policy" "deployment" {
  name   = "deploy"
  role   = aws_iam_role.deployment.id
  policy = data.aws_iam_policy_document.deployment.json
}

output "secret_arns" {
  value = { for k, s in aws_secretsmanager_secret.this : k => s.arn }
}

output "ecs_execution_role_arn" {
  value = aws_iam_role.ecs_execution.arn
}

output "query_task_role_arn" {
  value = aws_iam_role.query_task.arn
}

output "loader_task_role_arn" {
  value = aws_iam_role.loader.arn
}

output "deployment_role_arn" {
  value = aws_iam_role.deployment.arn
}
