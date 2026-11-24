# Root variables. Environment files: environments/dev.tfvars (the course cleanup-mode
# environment of P12-R3, named dev to match the approved-environment list in docs/agents.md) and
# environments/persistent.tfvars.example (protection on). No secret, credential, profile, or
# account ID belongs in any tfvars file (P12-R3).

# ---------------------------------------------------------------------------------------------
# Foundation
# ---------------------------------------------------------------------------------------------

variable "region" {
  description = "AWS Region. Only the account's home Region us-east-2 is allowed (P12-R2, docs/spec/aws-account-setup.md)."
  type        = string
  default     = "us-east-2"

  validation {
    condition     = var.region == "us-east-2"
    error_message = "Only us-east-2 is allowed: the account's service control policy denies every other Region."
  }
}

variable "allowed_account_ids" {
  description = "Optional guard: the provider refuses to run against any other account. Pass on the command line (plan.sh), never in tfvars."
  type        = list(string)
  default     = []

  validation {
    condition     = alltrue([for a in var.allowed_account_ids : can(regex("^[0-9]{12}$", a))])
    error_message = "Each allowed account ID must be 12 digits."
  }
}

variable "deployment_trusted_role_arns" {
  description = "IAM role ARNs that the reserved deployment role trusts (B08-1). No default: scripts/plan.sh passes the human's role ARN on the command line (resolved read-only through sts get-caller-identity and iam get-role, or --deployment-trust-role-arn). The account root and wildcards are refused."
  type        = list(string)

  validation {
    condition     = length(var.deployment_trusted_role_arns) > 0
    error_message = "deployment_trusted_role_arns needs at least one role ARN (scripts/plan.sh supplies it)."
  }

  validation {
    condition = alltrue([
      for a in var.deployment_trusted_role_arns :
      can(regex("^arn:aws:iam::[0-9]{12}:role/.+$", a)) && !strcontains(a, ":root") && !strcontains(a, "*")
    ])
    error_message = "Each deployment_trusted_role_arns entry must match ^arn:aws:iam::<12 digits>:role/.+$ and must not contain :root or *."
  }
}

variable "source_git_sha" {
  description = "Git commit of the planned configuration, recorded in the saved plan by scripts/plan.sh and checked by deploy.sh and rollback.sh (B08-3). Not used by any resource."
  type        = string
  default     = ""

  validation {
    condition     = var.source_git_sha == "" || can(regex("^[0-9a-f]{40}$", var.source_git_sha))
    error_message = "source_git_sha must be empty or a full 40-character lower-case Git SHA."
  }
}

variable "source_git_clean" {
  description = "true when the tree had no change or untracked file outside docs/agent-runs/ at plan time (scripts/plan.sh). deploy.sh and rollback.sh refuse a plan made otherwise. Not used by any resource."
  type        = bool
  default     = false
}

variable "environment" {
  description = "Environment name: dev (the course cleanup-mode environment, P12-R3; named dev to match docs/agents.md) or persistent."
  type        = string

  validation {
    condition     = contains(["dev", "persistent"], var.environment)
    error_message = "environment must be dev or persistent."
  }
}

variable "cleanup_mode" {
  description = "Cleanup mode (dev): deletion protection off, skip final snapshots, force_destroy on buckets, immediate secret deletion. Must be false for persistent."
  type        = bool

  validation {
    condition     = !(var.cleanup_mode && var.environment == "persistent")
    error_message = "cleanup_mode must be false in the persistent environment."
  }
}

variable "owner" {
  description = "Value of the Owner tag (a team or role name, never a personal e-mail address)."
  type        = string
  default     = "scholarchain-course-team"
}

variable "cost_center" {
  description = "Value of the CostCenter tag."
  type        = string
  default     = "scholarchain"
}

variable "enable_budget" {
  description = "Create an aws_budgets_budget. Default false: the account already has a 24 USD spend limit with 50/75/90% alerts (P12-R4 i)."
  type        = bool
  default     = false
}

variable "budget_limit_usd" {
  description = "Monthly budget limit in USD when enable_budget is true."
  type        = number
  default     = 24

  validation {
    condition     = var.budget_limit_usd > 0 && var.budget_limit_usd <= 24
    error_message = "budget_limit_usd must be in (0, 24]."
  }
}

variable "budget_alert_emails" {
  description = "Budget notification recipients when enable_budget is true. Supplied by the human on the command line, never committed."
  type        = list(string)
  default     = []
}

variable "enable_cost_allocation_tags" {
  description = "Activate the Project/Environment/CostCenter cost-allocation tags. Default false: possibly unavailable without advanced account features (human action)."
  type        = bool
  default     = false
}

# ---------------------------------------------------------------------------------------------
# Network
# ---------------------------------------------------------------------------------------------

variable "vpc_cidr" {
  description = "VPC CIDR block (a /16)."
  type        = string
  default     = "10.20.0.0/16"

  validation {
    condition     = can(cidrhost(var.vpc_cidr, 0)) && endswith(var.vpc_cidr, "/16")
    error_message = "vpc_cidr must be a valid /16 CIDR block."
  }
}

variable "az_suffixes" {
  description = "Availability Zone suffixes in the Region (two AZs)."
  type        = list(string)
  default     = ["a", "b"]

  validation {
    condition     = length(var.az_suffixes) == 2 && alltrue([for s in var.az_suffixes : can(regex("^[a-z]$", s))])
    error_message = "Exactly two single-letter AZ suffixes are required."
  }
}

variable "nat_gateway_count" {
  description = "NAT gateways: 1 for dev (single-AZ egress risk documented), 2 for persistent."
  type        = number
  default     = 1

  validation {
    condition     = contains([1, 2], var.nat_gateway_count)
    error_message = "nat_gateway_count must be 1 or 2."
  }
}

variable "enable_flow_logs" {
  description = "VPC flow logs (REJECT traffic) to the logs bucket."
  type        = bool
  default     = true
}

# ---------------------------------------------------------------------------------------------
# Data lake and retention
# ---------------------------------------------------------------------------------------------

variable "log_retention_days" {
  description = "CloudWatch log retention in days (7 in the dev environment)."
  type        = number
  default     = 7

  validation {
    condition     = contains([1, 3, 5, 7, 14, 30, 60, 90, 120, 150, 180, 365], var.log_retention_days)
    error_message = "log_retention_days must be a CloudWatch-supported value up to 365."
  }
}

variable "log_object_expiry_days" {
  description = "Lifecycle expiry of objects in the logs bucket, in days; null keeps them."
  type        = number
  default     = 14
  nullable    = true
}

variable "report_object_expiry_days" {
  description = "Lifecycle expiry of objects in the reports bucket, in days; null keeps them."
  type        = number
  default     = 30
  nullable    = true
}

variable "noncurrent_version_expiry_days" {
  description = "Days after which noncurrent object versions expire in versioned buckets."
  type        = number
  default     = 7

  validation {
    condition     = var.noncurrent_version_expiry_days >= 1
    error_message = "noncurrent_version_expiry_days must be >= 1."
  }
}

variable "pipeline_work_prefix" {
  description = "Prefix in the artifacts bucket for bounded-pipeline staging and smoke outputs (SC_PIPELINE_PREFIX lives below it)."
  type        = string
  default     = "smoke/"

  validation {
    condition     = can(regex("^[a-z0-9][a-z0-9-]*/$", var.pipeline_work_prefix))
    error_message = "pipeline_work_prefix must be lower-case, end in '/', and not start with '/'."
  }
}

# ---------------------------------------------------------------------------------------------
# DynamoDB
# ---------------------------------------------------------------------------------------------

variable "dynamodb_pitr_enabled" {
  description = "Point-in-time recovery on every table (off in dev, on in persistent)."
  type        = bool
}

variable "dynamodb_index_prefix" {
  description = "Physical GSI name prefix (storage dynamodb.index-prefix). Empty: physical index names equal the logical names."
  type        = string
  default     = ""

  validation {
    condition     = can(regex("^[A-Za-z0-9_.-]*$", var.dynamodb_index_prefix))
    error_message = "dynamodb_index_prefix may hold only A-Z a-z 0-9 _ - . (D1)."
  }
}

variable "dynamodb_max_read_request_units" {
  description = "On-demand throughput ceiling (read request units) per table: a cost bound."
  type        = number
  default     = 200
}

variable "dynamodb_max_write_request_units" {
  description = "On-demand throughput ceiling (write request units) per table: a cost bound."
  type        = number
  default     = 200
}

# ---------------------------------------------------------------------------------------------
# S3 Vectors (names, dimension, and metric must equal core s3-vectors.*)
# ---------------------------------------------------------------------------------------------

variable "vector_indexes" {
  description = "S3 Vectors index names by core key (scholarchain-reference.conf s3-vectors.indexes)."
  type        = map(string)
  default = {
    researchers        = "researcher-profile-v1"
    communities        = "collaboration-community-v1"
    abstracts          = "paper-abstract-v1"
    paths              = "collaboration-path-v1"
    topic-institutions = "topic-institution-summary-v1"
  }

  validation {
    condition     = toset(keys(var.vector_indexes)) == toset(["researchers", "communities", "abstracts", "paths", "topic-institutions"])
    error_message = "vector_indexes must hold exactly the five core index keys."
  }
}

variable "vector_dimension" {
  description = "Vector dimension (core s3-vectors.dimension)."
  type        = number
  default     = 1024

  validation {
    condition     = var.vector_dimension == 1024
    error_message = "The contract dimension is 1024 (P12-R5)."
  }
}

variable "vector_distance_metric" {
  description = "Distance metric (core s3-vectors.distance-metric)."
  type        = string
  default     = "cosine"

  validation {
    condition     = contains(["cosine", "euclidean"], var.vector_distance_metric)
    error_message = "vector_distance_metric must be cosine or euclidean."
  }
}

# ---------------------------------------------------------------------------------------------
# Neptune
# ---------------------------------------------------------------------------------------------

variable "neptune_mode" {
  description = "provisioned (one db instance of neptune_instance_class) or serverless (db.serverless at minimum NCU)."
  type        = string
  default     = "provisioned"

  validation {
    condition     = contains(["provisioned", "serverless"], var.neptune_mode)
    error_message = "neptune_mode must be provisioned or serverless."
  }
}

variable "neptune_instance_class" {
  description = "Provisioned instance class (smallest supported: db.t4g.medium; fallback db.t3.medium)."
  type        = string
  default     = "db.t4g.medium"

  validation {
    condition     = contains(["db.t4g.medium", "db.t3.medium", "db.r6g.large"], var.neptune_instance_class)
    error_message = "neptune_instance_class must be db.t4g.medium, db.t3.medium, or db.r6g.large."
  }
}

variable "neptune_engine_version" {
  description = "Neptune engine version."
  type        = string
  default     = "1.4.8.1"
}

variable "neptune_parameter_group_family" {
  description = "Parameter group family of the engine version."
  type        = string
  default     = "neptune1.4"
}

variable "neptune_serverless_min_ncu" {
  description = "Serverless minimum capacity (NCU) when neptune_mode = serverless."
  type        = number
  default     = 1
}

variable "neptune_serverless_max_ncu" {
  description = "Serverless maximum capacity (NCU) when neptune_mode = serverless (smallest allowed maximum 2.5)."
  type        = number
  default     = 2.5
}

variable "neptune_backup_retention_days" {
  description = "Automated backup retention (1 in dev)."
  type        = number
  default     = 1

  validation {
    condition     = var.neptune_backup_retention_days >= 1 && var.neptune_backup_retention_days <= 35
    error_message = "neptune_backup_retention_days must be in [1, 35]."
  }
}

# ---------------------------------------------------------------------------------------------
# Runtime compute (P12-R4 d)
# ---------------------------------------------------------------------------------------------

variable "image_tag" {
  description = "Image tag of the services image: the full 40-character Git SHA. No default and never 'latest'."
  type        = string

  validation {
    condition     = can(regex("^[0-9a-f]{40}$", var.image_tag))
    error_message = "image_tag must be a full 40-character lower-case Git SHA."
  }
}

variable "query_cpu" {
  description = "Query task CPU units (Fargate)."
  type        = number
  default     = 256

  validation {
    condition     = contains([256, 512, 1024], var.query_cpu)
    error_message = "query_cpu must be 256, 512, or 1024."
  }
}

variable "query_memory" {
  description = "Query task memory (MiB). JVM heap = 75% (MaxRAMPercentage in docker/services/Dockerfile). dev: 3072 (Phase 14, E1 ruling point 3: the approved run is baked into the image)."
  type        = number
  default     = 1024

  validation {
    condition     = var.query_memory >= 1024 && var.query_memory <= 4096
    error_message = "query_memory must be in [1024, 4096] MiB."
  }

  # Fargate task sizes (https://docs.aws.amazon.com/AmazonECS/latest/developerguide/fargate-tasks-services.html,
  # "Task CPU and memory"): 256 CPU takes 512, 1024, or 2048 MiB; 512 CPU takes 1 to 4 GB in 1 GB
  # steps; 1024 CPU takes 2 to 8 GB in 1 GB steps (capped at 4096 above).
  validation {
    condition = contains(
      lookup({
        "256"  = [1024, 2048]
        "512"  = [1024, 2048, 3072, 4096]
        "1024" = [2048, 3072, 4096]
      }, tostring(var.query_cpu), []),
      var.query_memory
    )
    error_message = "query_cpu and query_memory must be a Fargate task size: 256 with 1024 or 2048; 512 with 1024, 2048, 3072, or 4096; 1024 with 2048, 3072, or 4096."
  }
}

variable "query_health_check_grace_period_seconds" {
  description = "ECS health-check grace period of the query service, in seconds. 0 (default; Phase 14 ruling G1, dev) omits the attribute. A grace period applies only to load-balancer, VPC Lattice, and container health checks; the query service has none, so ECS waits only for RUNNING. Set a value only together with such a check."
  type        = number
  default     = 0

  validation {
    condition     = var.query_health_check_grace_period_seconds >= 0 && var.query_health_check_grace_period_seconds <= 600 && floor(var.query_health_check_grace_period_seconds) == var.query_health_check_grace_period_seconds
    error_message = "query_health_check_grace_period_seconds must be a whole number in [0, 600]."
  }
}

variable "query_serving_backend" {
  description = "services.runtime.serving-backend of the query container (env SCHOLARCHAIN_SERVING_BACKEND; prep-interfaces.md section 4): image-standin (Phase 14 Track 1, the run baked into the image) or aws (Track 2)."
  type        = string
  default     = "image-standin"

  validation {
    condition     = contains(["image-standin", "aws"], var.query_serving_backend)
    error_message = "query_serving_backend must be image-standin or aws."
  }
}

variable "query_prompts_dir" {
  description = "services.runtime.prompts-dir of the query container (env SCHOLARCHAIN_PROMPTS_DIR; prep-interfaces.md sections 2 and 4): the prompts copy in the image. The local default of the key stays prompts."
  type        = string
  default     = "/opt/scholarchain/prompts"

  validation {
    # Mirrors the core check (ServingConfig.scala): absolute; segments of [A-Za-z0-9._-] that do
    # not start with "."; so no trailing "/", no empty, "." or ".." segment.
    condition     = can(regex("^(/[A-Za-z0-9_-][A-Za-z0-9._-]*)+$", var.query_prompts_dir)) && !can(regex("(^|/)\\.\\.?(/|$)", var.query_prompts_dir))
    error_message = "query_prompts_dir must be an absolute path of segments [A-Za-z0-9._-] that do not start with '.', with no trailing '/', and no empty, '.' or '..' segment."
  }
}

variable "query_desired_count" {
  description = "Query service desired count."
  type        = number
  default     = 1

  validation {
    condition     = var.query_desired_count >= 0 && var.query_desired_count <= 2
    error_message = "query_desired_count must be in [0, 2]."
  }
}

variable "query_max_count" {
  description = "Query service autoscaling maximum (at most 2). dev: 1 (Phase 14 ruling T3; the request-state stores are in memory, D5/D7)."
  type        = number
  default     = 2

  validation {
    condition     = var.query_max_count >= 1 && var.query_max_count <= 2
    error_message = "query_max_count must be in [1, 2]."
  }
}

variable "graph_serving_backend" {
  description = "services.runtime.serving-backend of the graph service: image-standin or aws (hybrid)."
  type        = string
  default     = "image-standin"

  validation {
    condition     = contains(["image-standin", "aws"], var.graph_serving_backend)
    error_message = "graph_serving_backend must be image-standin or aws."
  }
}

variable "evidence_serving_backend" {
  description = "services.runtime.serving-backend of the evidence service: image-standin or aws (hybrid)."
  type        = string
  default     = "image-standin"

  validation {
    condition     = contains(["image-standin", "aws"], var.evidence_serving_backend)
    error_message = "evidence_serving_backend must be image-standin or aws."
  }
}

variable "request_records" {
  description = "services.runtime.request-records of the three services (SCHOLARCHAIN_REQUEST_RECORDS). dynamodb is needed by the separate evidence service."
  type        = string
  default     = "dynamodb"

  validation {
    condition     = contains(["memory", "dynamodb"], var.request_records)
    error_message = "request_records must be memory or dynamodb."
  }
}

variable "semantic_query_vectors" {
  description = "services.runtime.semantic-query-vectors of the three services (SCHOLARCHAIN_SEMANTIC_QUERY_VECTORS)."
  type        = string
  default     = "disabled"

  validation {
    condition     = contains(["disabled", "stored-document"], var.semantic_query_vectors)
    error_message = "semantic_query_vectors must be disabled or stored-document."
  }
}

variable "reader_min_count" {
  description = "Autoscaling minimum and initial desired count of the graph and evidence services."
  type        = number
  default     = 1

  validation {
    condition     = var.reader_min_count >= 1 && var.reader_min_count <= 2
    error_message = "reader_min_count must be in [1, 2]."
  }
}

variable "reader_max_count" {
  description = "Autoscaling maximum of the graph and evidence services (P15-R1: 3)."
  type        = number
  default     = 3

  validation {
    condition     = var.reader_max_count >= var.reader_min_count && var.reader_max_count <= 3
    error_message = "reader_max_count must be in [reader_min_count, 3]."
  }
}

variable "reader_cpu_target_percent" {
  description = "Target-tracking CPU target of the graph and evidence services."
  type        = number
  default     = 50

  validation {
    condition     = var.reader_cpu_target_percent >= 20 && var.reader_cpu_target_percent <= 80
    error_message = "reader_cpu_target_percent must be in [20, 80]."
  }
}

variable "reader_scale_cooldown_seconds" {
  description = "Scale-out and scale-in cooldown of the graph and evidence services."
  type        = number
  default     = 60

  validation {
    condition     = var.reader_scale_cooldown_seconds >= 60 && var.reader_scale_cooldown_seconds <= 600
    error_message = "reader_scale_cooldown_seconds must be in [60, 600]."
  }
}

variable "reader_throttling_burst_limit" {
  description = "Per-route burst limit of the graph, evidence, and explain routes."
  type        = number
  default     = 300

  validation {
    condition     = var.reader_throttling_burst_limit >= 1 && var.reader_throttling_burst_limit <= 300
    error_message = "reader_throttling_burst_limit must be in [1, 300]."
  }
}

variable "reader_throttling_rate_limit" {
  description = "Per-route steady rate limit (requests per second) of the graph, evidence, and explain routes."
  type        = number
  default     = 300

  validation {
    condition     = var.reader_throttling_rate_limit >= 1 && var.reader_throttling_rate_limit <= 300
    error_message = "reader_throttling_rate_limit must be in [1, 300]."
  }
}

variable "graph_latency_threshold_ms" {
  description = "Threshold of the graph p95 latency alarm, in milliseconds."
  type        = number
  default     = 2000

  validation {
    condition     = var.graph_latency_threshold_ms >= 100 && var.graph_latency_threshold_ms <= 29000
    error_message = "graph_latency_threshold_ms must be in [100, 29000]."
  }
}

variable "worker_queue_name" {
  description = "SQS queue name of the worker service. null (default) creates no queue and no worker (the loader-task role exists either way; the worker runs as it): the implemented application has no SQS consumer and no queue name exists in the storage or service contracts (Phase 12 ruling Q1; Phase 14 decides)."
  type        = string
  default     = null
  nullable    = true
}

variable "worker_dlq_name" {
  description = "Dead-letter queue name of the worker queue; required when worker_queue_name is set."
  type        = string
  default     = null
  nullable    = true

  validation {
    condition     = var.worker_queue_name == null || var.worker_dlq_name != null
    error_message = "worker_dlq_name is required when worker_queue_name is set."
  }
}

variable "worker_command" {
  description = "Container command of the worker task; required when worker_queue_name is set (no worker entry point exists in the services module yet)."
  type        = list(string)
  default     = []

  validation {
    condition     = var.worker_queue_name == null || length(var.worker_command) > 0
    error_message = "worker_command is required when worker_queue_name is set."
  }
}

variable "worker_cpu" {
  description = "Worker task CPU units."
  type        = number
  default     = 512
}

variable "worker_memory" {
  description = "Worker task memory (MiB)."
  type        = number
  default     = 2048
}

variable "worker_max_count" {
  description = "Worker autoscaling maximum (at most 2). Minimum is 0."
  type        = number
  default     = 2

  validation {
    condition     = var.worker_max_count >= 1 && var.worker_max_count <= 2
    error_message = "worker_max_count must be in [1, 2]."
  }
}

variable "api_throttling_burst_limit" {
  description = "HTTP API default-route burst limit."
  type        = number
  default     = 20
}

variable "api_throttling_rate_limit" {
  description = "HTTP API default-route steady rate limit (requests per second)."
  type        = number
  default     = 10
}

variable "embedding_provider" {
  description = "models.embedding-provider (rag scholarchain-rag.conf embedding.provider)."
  type        = string
  default     = "voyage"
}

variable "embedding_model_id" {
  description = "models.embedding-model-id (rag scholarchain-rag.conf embedding.voyage.model-id)."
  type        = string
  default     = "voyage-4-lite"
}

variable "embedding_model_version" {
  description = "models.embedding-model-version: the EmbeddingModelSpec version token of the loaded run. Placeholder CHANGE_ME, which the services refuse at startup; each environment's tfvars sets the real token (dev: environments/dev.tfvars). Gate: tests/query-task-env.tftest.hcl."
  type        = string
  default     = "CHANGE_ME"
}

variable "synthesis_model_id" {
  description = "models.synthesis-model-id (rag scholarchain-rag.conf runtime.llm.model-id)."
  type        = string
  default     = "claude-haiku-5-5"
}

variable "verification_model_id" {
  description = "models.verification-model-id (the rag runtime uses one model; same as synthesis)."
  type        = string
  default     = "claude-haiku-5-5"
}

variable "enable_bedrock" {
  description = "Grant bedrock:InvokeModel on bedrock_model_ids to the query task role. Default false: the Anthropic API is the default provider (P12-R6)."
  type        = bool
  default     = false
}

variable "bedrock_model_ids" {
  description = "Bedrock foundation-model IDs allowed when enable_bedrock is true."
  type        = list(string)
  default     = []
}

# ---------------------------------------------------------------------------------------------
# EMR and the pipeline workflow (P12-R4 f)
# ---------------------------------------------------------------------------------------------

variable "emr_release_label" {
  description = "EMR release label. Default emr-spark-8.0.0; documented fallback an emr-7.x.y label (Phase 14 smoke run confirms)."
  type        = string
  default     = "emr-spark-8.0.0"

  validation {
    condition     = can(regex("^(emr-spark-8\\.[0-9]+\\.[0-9]+|emr-7\\.[0-9]+\\.[0-9]+)$", var.emr_release_label))
    error_message = "emr_release_label must be emr-spark-8.x.y or the fallback emr-7.x.y."
  }
}

variable "emr_primary_instance_type" {
  description = "EMR primary instance type (on-demand)."
  type        = string
  default     = "m7g.xlarge"

  validation {
    condition     = contains(["m7g.xlarge", "m6g.xlarge", "m7i.xlarge", "m6i.xlarge", "m5.xlarge"], var.emr_primary_instance_type)
    error_message = "Allowed types: m7g.xlarge m6g.xlarge m7i.xlarge m6i.xlarge m5.xlarge (scripts/config)."
  }
}

variable "emr_core_instance_type" {
  description = "EMR core instance type (on-demand)."
  type        = string
  default     = "m7g.xlarge"

  validation {
    condition     = contains(["m7g.xlarge", "m6g.xlarge", "m7i.xlarge", "m6i.xlarge", "m5.xlarge"], var.emr_core_instance_type)
    error_message = "Allowed types: m7g.xlarge m6g.xlarge m7i.xlarge m6i.xlarge m5.xlarge (scripts/config)."
  }
}

variable "emr_core_instance_count" {
  description = "Initial EMR core instance count (1 to 2, as in scripts/config)."
  type        = number
  default     = 1

  validation {
    condition     = var.emr_core_instance_count >= 1 && var.emr_core_instance_count <= 2
    error_message = "emr_core_instance_count must be in [1, 2]."
  }
}

variable "emr_max_instances" {
  description = "Managed scaling maximum, in instances, primary included (at most 4)."
  type        = number
  default     = 3

  validation {
    condition     = var.emr_max_instances >= 2 && var.emr_max_instances <= 4
    error_message = "emr_max_instances must be in [2, 4] (P12-R4 f)."
  }
}

variable "emr_idle_timeout_seconds" {
  description = "Idle auto-termination of the transient cluster (at most 900)."
  type        = number
  default     = 900

  validation {
    condition     = var.emr_idle_timeout_seconds >= 60 && var.emr_idle_timeout_seconds <= 900
    error_message = "emr_idle_timeout_seconds must be in [60, 900] (P12-R4 f)."
  }
}

variable "emr_step_timeout_seconds" {
  description = "Timeout of one EMR step in the state machine."
  type        = number
  default     = 3600

  validation {
    condition     = var.emr_step_timeout_seconds >= 300 && var.emr_step_timeout_seconds <= 7200
    error_message = "emr_step_timeout_seconds must be in [300, 7200] (scripts/config bounds)."
  }
}

variable "emr_max_steps" {
  description = "Maximum number of steps in one execution input."
  type        = number
  default     = 12

  validation {
    condition     = var.emr_max_steps >= 1 && var.emr_max_steps <= 20
    error_message = "emr_max_steps must be in [1, 20]."
  }
}

variable "pipeline_execution_timeout_seconds" {
  description = "Timeout of one state-machine execution (bounds cluster lifetime with the idle timeout)."
  type        = number
  default     = 5400

  validation {
    condition     = var.pipeline_execution_timeout_seconds >= 900 && var.pipeline_execution_timeout_seconds <= 10800
    error_message = "pipeline_execution_timeout_seconds must be in [900, 10800] (scripts/config bounds)."
  }
}
