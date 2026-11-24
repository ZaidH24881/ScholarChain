# ScholarChain root module: one root for every environment (environments/*.tfvars), composed of
# the child modules under modules/. See README.md and docs/infra-design.md.

module "foundation" {
  source = "./modules/foundation"

  name_prefix                 = local.name_prefix
  enable_budget               = var.enable_budget
  budget_limit_usd            = var.budget_limit_usd
  budget_alert_emails         = var.budget_alert_emails
  enable_cost_allocation_tags = var.enable_cost_allocation_tags
}

module "data_lake" {
  source = "./modules/data-lake"

  bucket_prefix                  = local.bucket_prefix
  account_id                     = local.account_id
  partition                      = local.partition
  force_destroy                  = local.force_destroy
  log_object_expiry_days         = var.log_object_expiry_days
  report_object_expiry_days      = var.report_object_expiry_days
  noncurrent_version_expiry_days = var.noncurrent_version_expiry_days
}

module "network" {
  source = "./modules/network"

  name_prefix              = local.name_prefix
  region                   = var.region
  vpc_cidr                 = var.vpc_cidr
  az_suffixes              = var.az_suffixes
  nat_gateway_count        = var.nat_gateway_count
  enable_flow_logs         = var.enable_flow_logs
  flow_log_destination_arn = module.data_lake.flow_log_destination_arn
  container_port           = local.container_port
  neptune_port             = local.neptune_port
}

module "dynamodb" {
  source = "./modules/dynamodb"

  table_prefix            = local.table_prefix
  index_prefix            = var.dynamodb_index_prefix
  pitr_enabled            = var.dynamodb_pitr_enabled
  deletion_protection     = local.deletion_protection
  max_read_request_units  = var.dynamodb_max_read_request_units
  max_write_request_units = var.dynamodb_max_write_request_units
}

module "s3_vectors" {
  source = "./modules/s3-vectors"

  vector_bucket_name = "${local.bucket_prefix}-vectors"
  indexes            = var.vector_indexes
  dimension          = var.vector_dimension
  distance_metric    = var.vector_distance_metric
  account_id         = local.account_id
  force_destroy      = local.force_destroy
}

module "neptune" {
  source = "./modules/neptune"

  name_prefix            = local.name_prefix
  account_id             = local.account_id
  subnet_ids             = module.network.data_subnet_ids
  security_group_id      = module.network.security_group_ids["neptune"]
  port                   = local.neptune_port
  mode                   = var.neptune_mode
  instance_class         = var.neptune_instance_class
  engine_version         = var.neptune_engine_version
  parameter_group_family = var.neptune_parameter_group_family
  serverless_min_ncu     = var.neptune_serverless_min_ncu
  serverless_max_ncu     = var.neptune_serverless_max_ncu
  backup_retention_days  = var.neptune_backup_retention_days
  deletion_protection    = local.deletion_protection
  skip_final_snapshot    = local.skip_final_snapshot
  log_retention_days     = var.log_retention_days
  graph_bucket_arn       = module.data_lake.bucket_arns["graph"]
  graph_prefix           = local.prefixes.graph
}

module "emr" {
  source = "./modules/emr"

  name_prefix          = local.name_prefix
  partition            = local.partition
  region               = var.region
  account_id           = local.account_id
  bucket_arns          = module.data_lake.bucket_arns
  prefixes             = local.prefixes
  emr_log_prefix       = local.emr_log_prefix
  emr_bootstrap_prefix = local.emr_bootstrap_prefix
  job_jar_prefix       = local.job_jar_prefix
  pipeline_work_prefix = var.pipeline_work_prefix
}

module "identity" {
  source = "./modules/identity"

  name_prefix                  = local.name_prefix
  partition                    = local.partition
  region                       = var.region
  account_id                   = local.account_id
  secret_recovery_window_days  = local.secret_recovery_window_days
  log_group_arns               = local.log_group_arns
  ecr_repository_arn           = local.ecr_repository_arn
  ecs_cluster_name             = local.ecs_cluster_name
  ecs_service_arns             = local.ecs_service_arns
  table_arns                   = module.dynamodb.table_arns
  index_names                  = module.dynamodb.index_names
  request_state_tables         = module.dynamodb.request_state_tables
  runtime_write_tables         = ["query-session", "evidence-bundle"]
  oversized_object_prefix      = local.prefixes.reports
  loader_tables                = concat(module.dynamodb.analytics_tables, ["artifact-registry", "run-ledger", "entity-link-cache"])
  neptune_cluster_resource_id  = module.neptune.cluster_resource_id
  vector_bucket_arn            = module.s3_vectors.vector_bucket_arn
  vector_index_arns            = module.s3_vectors.index_arns
  bucket_arns                  = module.data_lake.bucket_arns
  prefixes                     = local.prefixes
  neptune_staging_prefix       = local.neptune_staging_prefix
  job_jar_prefix               = local.job_jar_prefix
  emr_bootstrap_prefix         = local.emr_bootstrap_prefix
  pipeline_work_prefix         = var.pipeline_work_prefix
  worker_enabled               = local.worker_enabled
  worker_queue_arn             = local.worker_queue_arn
  deployment_trusted_role_arns = var.deployment_trusted_role_arns
  enable_bedrock               = var.enable_bedrock
  bedrock_model_ids            = var.bedrock_model_ids
  state_machine_arn            = local.state_machine_arn
  execution_arn_glob           = local.execution_arn_glob
}

module "workflow" {
  source = "./modules/workflow"

  name_prefix                 = local.name_prefix
  partition                   = local.partition
  region                      = var.region
  account_id                  = local.account_id
  state_machine_name          = local.state_machine_name
  log_group_name              = local.log_groups["pipeline"]
  log_retention_days          = var.log_retention_days
  release_label               = var.emr_release_label
  applications                = local.emr_applications
  primary_instance_type       = var.emr_primary_instance_type
  core_instance_type          = var.emr_core_instance_type
  core_instance_count         = var.emr_core_instance_count
  max_instances               = var.emr_max_instances
  idle_timeout_seconds        = var.emr_idle_timeout_seconds
  step_timeout_seconds        = var.emr_step_timeout_seconds
  max_steps                   = var.emr_max_steps
  execution_timeout_seconds   = var.pipeline_execution_timeout_seconds
  subnet_id                   = module.network.app_subnet_ids[0]
  emr_primary_sg_id           = module.network.security_group_ids["emr_primary"]
  emr_core_sg_id              = module.network.security_group_ids["emr_core"]
  emr_service_access_sg_id    = module.network.security_group_ids["emr_service_access"]
  emr_service_role_arn        = module.emr.service_role_arn
  emr_service_role_name       = module.emr.service_role_name
  emr_instance_role_arn       = module.emr.instance_role_arn
  emr_instance_profile_name   = module.emr.instance_profile_name
  security_configuration_name = module.emr.security_configuration_name
  log_uri                     = "s3://${module.data_lake.bucket_names["logs"]}/${local.emr_log_prefix}"
  tags                        = local.required_tags
  worker_queue_name           = var.worker_queue_name
  worker_dlq_name             = var.worker_dlq_name
}

module "runtime" {
  source = "./modules/runtime"

  name_prefix                = local.name_prefix
  region                     = var.region
  force_destroy              = local.force_destroy
  log_retention_days         = var.log_retention_days
  log_groups                 = local.log_groups
  ecr_repository_name        = local.ecr_repository_name
  image_tag                  = var.image_tag
  ecs_cluster_name           = local.ecs_cluster_name
  query_service_name         = local.query_service_name
  worker_service_name        = local.worker_service_name
  container_port             = local.container_port
  vpc_id                     = module.network.vpc_id
  app_subnet_ids             = module.network.app_subnet_ids
  query_sg_id                = module.network.security_group_ids["query"]
  worker_sg_id               = module.network.security_group_ids["worker"]
  vpc_link_sg_id             = module.network.security_group_ids["vpc_link"]
  execution_role_arn         = module.identity.ecs_execution_role_arn
  query_task_role_arn        = module.identity.query_task_role_arn
  loader_task_role_arn       = module.identity.loader_task_role_arn
  query_cpu                  = var.query_cpu
  query_memory               = var.query_memory
  query_desired_count        = var.query_desired_count
  query_max_count            = var.query_max_count
  worker_enabled             = local.worker_enabled
  worker_queue_name          = var.worker_queue_name
  worker_command             = var.worker_command
  worker_cpu                 = var.worker_cpu
  worker_memory              = var.worker_memory
  worker_max_count           = var.worker_max_count
  api_throttling_burst_limit = var.api_throttling_burst_limit
  api_throttling_rate_limit  = var.api_throttling_rate_limit

  # Phase 14 (E1 ruling point 3; prep-interfaces.md sections 4 and 8).
  query_health_check_grace_period_seconds = var.query_health_check_grace_period_seconds
  query_serving_backend                   = var.query_serving_backend
  query_prompts_dir                       = var.query_prompts_dir

  # Phase 15 (P15-R1 P0-b): the graph and evidence services.
  reader_service_names = local.reader_service_names
  reader_serving_backends = {
    graph    = var.graph_serving_backend
    evidence = var.evidence_serving_backend
  }
  reader_min_count              = var.reader_min_count
  reader_max_count              = var.reader_max_count
  reader_cpu_target_percent     = var.reader_cpu_target_percent
  reader_scale_cooldown_seconds = var.reader_scale_cooldown_seconds
  reader_throttling_burst_limit = var.reader_throttling_burst_limit
  reader_throttling_rate_limit  = var.reader_throttling_rate_limit

  # An empty index prefix is the core default, so the variable is set only when it is not empty
  # (no blank value in a container environment, tests/query-task-env.tftest.hcl).
  services_extra_environment = merge(
    {
      SCHOLARCHAIN_REQUEST_RECORDS        = var.request_records
      SCHOLARCHAIN_SEMANTIC_QUERY_VECTORS = var.semantic_query_vectors
    },
    var.dynamodb_index_prefix == "" ? {} : { SCHOLARCHAIN_DYNAMODB_INDEX_PREFIX = var.dynamodb_index_prefix }
  )

  # Configuration keys of modules/core ConfigLoader.EnvBindings (names only; no secret values).
  environment_variables = {
    SCHOLARCHAIN_ENVIRONMENT                     = var.environment
    SCHOLARCHAIN_AWS_REGION                      = var.region
    SCHOLARCHAIN_AWS_ACCOUNT_ID                  = local.account_id
    SCHOLARCHAIN_RAW_BUCKET                      = module.data_lake.bucket_names["raw"]
    SCHOLARCHAIN_CURATED_BUCKET                  = module.data_lake.bucket_names["curated"]
    SCHOLARCHAIN_GRAPH_BUCKET                    = module.data_lake.bucket_names["graph"]
    SCHOLARCHAIN_RAG_BUCKET                      = module.data_lake.bucket_names["rag"]
    SCHOLARCHAIN_REPORTS_BUCKET                  = module.data_lake.bucket_names["reports"]
    SCHOLARCHAIN_LOGS_BUCKET                     = module.data_lake.bucket_names["logs"]
    SCHOLARCHAIN_RAW_PREFIX                      = local.prefixes.raw
    SCHOLARCHAIN_CURATED_PREFIX                  = local.prefixes.curated
    SCHOLARCHAIN_GRAPH_PREFIX                    = local.prefixes.graph
    SCHOLARCHAIN_RAG_PREFIX                      = local.prefixes.rag
    SCHOLARCHAIN_SEMANTIC_CONTEXT_PREFIX         = local.prefixes.semantic_context
    SCHOLARCHAIN_REPORTS_PREFIX                  = local.prefixes.reports
    SCHOLARCHAIN_LOGS_PREFIX                     = local.prefixes.logs
    SCHOLARCHAIN_NEPTUNE_ENDPOINT                = module.neptune.endpoint
    SCHOLARCHAIN_NEPTUNE_PORT                    = tostring(local.neptune_port)
    SCHOLARCHAIN_DYNAMODB_TABLE_PREFIX           = local.table_prefix
    SCHOLARCHAIN_VECTOR_BUCKET                   = module.s3_vectors.vector_bucket_name
    SCHOLARCHAIN_VECTOR_INDEX_RESEARCHERS        = var.vector_indexes["researchers"]
    SCHOLARCHAIN_VECTOR_INDEX_COMMUNITIES        = var.vector_indexes["communities"]
    SCHOLARCHAIN_VECTOR_INDEX_ABSTRACTS          = var.vector_indexes["abstracts"]
    SCHOLARCHAIN_VECTOR_INDEX_PATHS              = var.vector_indexes["paths"]
    SCHOLARCHAIN_VECTOR_INDEX_TOPIC_INSTITUTIONS = var.vector_indexes["topic-institutions"]
    SCHOLARCHAIN_VECTOR_DIMENSION                = tostring(var.vector_dimension)
    SCHOLARCHAIN_OPENSEARCH_ENABLED              = "false"
    SCHOLARCHAIN_EMBEDDING_PROVIDER              = var.embedding_provider
    SCHOLARCHAIN_EMBEDDING_MODEL_ID              = var.embedding_model_id
    SCHOLARCHAIN_EMBEDDING_MODEL_VERSION         = var.embedding_model_version
    SCHOLARCHAIN_SYNTHESIS_MODEL_ID              = var.synthesis_model_id
    SCHOLARCHAIN_VERIFICATION_MODEL_ID           = var.verification_model_id
    SCHOLARCHAIN_SERVICE_ROLE                    = "all"
    SCHOLARCHAIN_HTTP_PORT                       = tostring(local.container_port)
    SCHOLARCHAIN_API_KEY_SECRET_ARN              = module.identity.secret_arns["api_auth_token"]
    SCHOLARCHAIN_METRICS_ENABLED                 = "true"
  }

  worker_extra_environment = {
    SCHOLARCHAIN_NEPTUNE_LOADER_ROLE_ARN = module.neptune.loader_role_arn
  }

  # Injected by ARN by the ECS agent (execution role); the names are the rag api-key-env values.
  model_secret_arns = {
    ANTHROPIC_API_KEY = module.identity.secret_arns["anthropic_api_key"]
    VOYAGE_API_KEY    = module.identity.secret_arns["voyage_api_key"]
  }

  # No module-level depends_on (Phase 14 ruling T1): every input above is a reference, so
  # Terraform already orders runtime after network, identity, data_lake, neptune, and s3_vectors.
  # Nothing in runtime reads module.workflow (the gated worker uses the queue by name only), and a
  # module depends_on would pull module.workflow into the ECR bootstrap plan (-target), which
  # deploy.sh refuses above 5 resources (README.md, "Ordering: T1").
}

module "observability" {
  source = "./modules/observability"

  name_prefix                = local.name_prefix
  region                     = var.region
  query_log_group_name       = module.runtime.log_group_names["query"]
  api_id                     = module.runtime.api_id
  ecs_cluster_name           = module.runtime.ecs_cluster_name
  query_service_name         = module.runtime.query_service_name
  worker_service_name        = module.runtime.worker_service_name
  neptune_cluster_identifier = module.neptune.cluster_identifier
  table_names                = module.dynamodb.table_names
  state_machine_arn          = module.workflow.state_machine_arn
  worker_queue_name          = var.worker_queue_name
  worker_dlq_name            = var.worker_dlq_name

  # Phase 15 (P15-R1 P0-b).
  graph_service_name         = module.runtime.graph_service_name
  evidence_service_name      = module.runtime.evidence_service_name
  query_min_count            = var.query_desired_count
  reader_min_count           = var.reader_min_count
  graph_route_resource       = module.runtime.graph_route_resource
  evidence_route_resource    = module.runtime.evidence_route_resource
  explain_route_resource     = module.runtime.explain_route_resource
  graph_latency_threshold_ms = var.graph_latency_threshold_ms
  scaling_alarm_arns         = module.runtime.scaling_alarm_arns

  depends_on = [module.workflow]
}
