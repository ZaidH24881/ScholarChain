# Outputs consumed by the operational scripts (work order 03) and by the Phase 14 configuration.
# No output holds a secret value: secrets are referenced by ARN only.

output "environment" {
  value = var.environment
}

output "region" {
  value = var.region
}

output "account_id" {
  value = local.account_id
}

# Runtime
output "ecr_repository_url" {
  value = module.runtime.ecr_repository_url
}

output "ecr_repository_name" {
  value = module.runtime.ecr_repository_name
}

output "ecs_cluster_name" {
  value = module.runtime.ecs_cluster_name
}

output "query_service_name" {
  value = module.runtime.query_service_name
}

output "query_task_definition_family" {
  value = module.runtime.query_task_definition_family
}

output "graph_service_name" {
  value = module.runtime.graph_service_name
}

output "evidence_service_name" {
  value = module.runtime.evidence_service_name
}

output "graph_task_definition_family" {
  value = module.runtime.graph_task_definition_family
}

output "evidence_task_definition_family" {
  value = module.runtime.evidence_task_definition_family
}

output "api_id" {
  description = "HTTP API ID (ApiId dimension of the API metrics)."
  value       = module.runtime.api_id
}

output "worker_service_name" {
  value = module.runtime.worker_service_name
}

output "image_tag" {
  value = var.image_tag
}

output "source_git_sha" {
  description = "Git commit of the configuration that was planned and applied (scripts/plan.sh)."
  value       = var.source_git_sha
}

output "deployment_trusted_role_arns" {
  description = "Role ARNs the reserved deployment role trusts; scripts/cleanup.sh passes them to its destroy plan."
  value       = var.deployment_trusted_role_arns
}

output "api_endpoint" {
  description = "HTTPS base URL of the HTTP API (default execute-api endpoint)."
  value       = module.runtime.api_endpoint
}

output "service_discovery_namespace" {
  value = module.runtime.service_discovery_namespace
}

# Workflow
output "pipeline_state_machine_arn" {
  value = module.workflow.state_machine_arn
}

output "worker_queue_url" {
  value = module.workflow.worker_queue_url
}

# Data
output "bucket_names" {
  description = "Data-lake bucket names by area (raw, curated, graph, rag, reports, logs, artifacts)."
  value       = module.data_lake.bucket_names
}

output "storage_prefixes" {
  value = local.prefixes
}

output "neptune_staging_prefix" {
  description = "Cleanup inventory input (storage-contract.md section 2): <graph prefix>neptune-staging/ in the graph bucket."
  value       = local.neptune_staging_prefix
}

output "emr_log_uri" {
  value = "s3://${module.data_lake.bucket_names["logs"]}/${local.emr_log_prefix}"
}

output "emr_bootstrap_uri" {
  value = "s3://${module.data_lake.bucket_names["artifacts"]}/${local.emr_bootstrap_prefix}"
}

output "job_jar_uri" {
  value = "s3://${module.data_lake.bucket_names["artifacts"]}/${local.job_jar_prefix}"
}

output "pipeline_work_uri" {
  description = "SC_PIPELINE_BUCKET and the root of SC_PIPELINE_PREFIX for scripts/run-bounded-pipeline.sh."
  value       = "s3://${module.data_lake.bucket_names["artifacts"]}/${var.pipeline_work_prefix}"
}

output "dynamodb_table_prefix" {
  value = local.table_prefix
}

output "dynamodb_index_prefix" {
  value = var.dynamodb_index_prefix
}

output "dynamodb_table_names" {
  value = module.dynamodb.table_names
}

output "vector_bucket_name" {
  value = module.s3_vectors.vector_bucket_name
}

output "vector_index_names" {
  value = module.s3_vectors.index_names
}

output "neptune_endpoint" {
  value = module.neptune.endpoint
}

output "neptune_reader_endpoint" {
  value = module.neptune.reader_endpoint
}

output "neptune_port" {
  value = module.neptune.port
}

output "neptune_cluster_identifier" {
  value = module.neptune.cluster_identifier
}

output "neptune_loader_role_arn" {
  value = module.neptune.loader_role_arn
}

# Identity
output "secret_arns" {
  description = "Secret container ARNs (values are put in out of band in Phase 14)."
  value       = module.identity.secret_arns
}

output "role_arns" {
  value = {
    ecs_execution      = module.identity.ecs_execution_role_arn
    query_task         = module.identity.query_task_role_arn
    loader_task        = module.identity.loader_task_role_arn
    deployment         = module.identity.deployment_role_arn
    neptune_bulk_load  = module.neptune.loader_role_arn
    emr_service        = module.emr.service_role_arn
    emr_instance       = module.emr.instance_role_arn
    pipeline_execution = module.workflow.states_role_arn
  }
}

output "emr_instance_profile_name" {
  value = module.emr.instance_profile_name
}

output "emr_service_role_name" {
  value = module.emr.service_role_name
}

output "emr_security_configuration_name" {
  value = module.emr.security_configuration_name
}

# Network
output "vpc_id" {
  value = module.network.vpc_id
}

output "app_subnet_ids" {
  value = module.network.app_subnet_ids
}

output "emr_security_group_ids" {
  description = "EMR-managed security groups (tagged for AmazonEMRServicePolicy_v2), read by scripts/run-bounded-pipeline.sh --terraform-outputs."
  value = {
    primary        = module.network.security_group_ids["emr_primary"]
    core           = module.network.security_group_ids["emr_core"]
    service_access = module.network.security_group_ids["emr_service_access"]
  }
}

output "loader_security_group_id" {
  description = "Security group for one-off loader tasks (run-task): the worker group (no ingress; egress HTTPS 443 and the Neptune port; admitted by the Neptune group). Phase 14 ruling T2."
  value       = module.network.security_group_ids["worker"]
}

output "nat_public_ips" {
  value = module.network.nat_public_ips
}

# Observability
output "log_group_names" {
  value = merge(module.runtime.log_group_names, {
    pipeline      = local.log_groups["pipeline"]
    neptune_audit = module.neptune.audit_log_group_name
  })
}

output "dashboard_name" {
  value = module.observability.dashboard_name
}

output "alarm_names" {
  value = module.observability.alarm_names
}
