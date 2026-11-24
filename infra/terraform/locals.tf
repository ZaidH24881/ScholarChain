# Names and derived settings. Every name that the application reads from configuration is
# derived here once and passed to the modules and to the outputs, so the task definition
# environment, the IAM policies, and the outputs cannot drift apart. The name-by-name mapping to
# the contracts is in docs/infra-design.md.
locals {
  name_prefix   = "scholarchain-${var.environment}"
  account_id    = module.foundation.account_id
  partition     = module.foundation.partition
  bucket_prefix = "${local.name_prefix}-${local.account_id}"

  required_tags = {
    Project     = "scholarchain"
    Environment = var.environment
    Owner       = var.owner
    ManagedBy   = "terraform"
    CostCenter  = var.cost_center
  }

  # Cleanup mode (P12-R3).
  deletion_protection         = !var.cleanup_mode
  force_destroy               = var.cleanup_mode
  skip_final_snapshot         = var.cleanup_mode
  secret_recovery_window_days = var.cleanup_mode ? 0 : 30

  # Storage prefixes: the packaged defaults of modules/core scholarchain-reference.conf.
  prefixes = {
    raw              = "raw/"
    curated          = "curated/"
    graph            = "graph/"
    rag              = "rag/"
    semantic_context = "semantic-context/"
    reports          = "reports/"
    logs             = "logs/"
  }

  # Infrastructure-only prefixes (no application configuration key reads them).
  neptune_staging_prefix = "${local.prefixes.graph}neptune-staging/" # storage-contract.md section 2
  emr_log_prefix         = "emr-logs/"
  emr_bootstrap_prefix   = "emr-bootstrap/"
  job_jar_prefix         = "jars/"

  # DynamoDB: physical name = dynamodb.table-prefix + logical name (StorageSettings.TableNames).
  table_prefix = "${local.name_prefix}-"

  # Runtime names.
  ecs_cluster_name    = local.name_prefix
  query_service_name  = "${local.name_prefix}-query"
  worker_service_name = "${local.name_prefix}-worker"
  reader_service_names = {
    graph    = "${local.name_prefix}-graph"
    evidence = "${local.name_prefix}-evidence"
  }
  worker_enabled      = var.worker_queue_name != null
  ecr_repository_name = "${local.name_prefix}-services"
  state_machine_name  = "${local.name_prefix}-emr-pipeline"
  container_port      = 8080 # services.http.port
  neptune_port        = 8182 # neptune.port

  log_groups = {
    query      = "/scholarchain/${var.environment}/ecs/query"
    worker     = "/scholarchain/${var.environment}/ecs/worker"
    api_access = "/scholarchain/${var.environment}/apigw/access"
    pipeline   = "/aws/vendedlogs/states/${local.name_prefix}-emr-pipeline"
  }

  # ARNs built from names, so the identity module needs no reference to the resources it governs.
  state_machine_arn  = "arn:${local.partition}:states:${var.region}:${local.account_id}:stateMachine:${local.state_machine_name}"
  execution_arn_glob = "arn:${local.partition}:states:${var.region}:${local.account_id}:execution:${local.state_machine_name}:*"
  ecr_repository_arn = "arn:${local.partition}:ecr:${var.region}:${local.account_id}:repository/${local.ecr_repository_name}"
  ecs_service_arns = concat(
    ["arn:${local.partition}:ecs:${var.region}:${local.account_id}:service/${local.ecs_cluster_name}/${local.query_service_name}"],
    local.worker_enabled ? ["arn:${local.partition}:ecs:${var.region}:${local.account_id}:service/${local.ecs_cluster_name}/${local.worker_service_name}"] : []
  )
  log_group_arns = {
    for k, n in local.log_groups : k => "arn:${local.partition}:logs:${var.region}:${local.account_id}:log-group:${n}"
  }
  worker_queue_arn = local.worker_enabled ? "arn:${local.partition}:sqs:${var.region}:${local.account_id}:${var.worker_queue_name}" : null

  # EMR applications: emr-spark-8 lists no selectable Hadoop application (Spark brings YARN and
  # hadoop-mapred; scripts/run-bounded-pipeline.sh lines 490-499); the emr-7.x fallback lists both.
  emr_applications = startswith(var.emr_release_label, "emr-spark-8") ? ["Spark"] : ["Hadoop", "Spark"]
}
