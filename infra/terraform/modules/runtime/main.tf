# Runtime compute (P12-R4 d): ECR, the ECS cluster, the query service (one Fargate service that
# runs every query-workflow stage in-process: graph retrieval, vector retrieval, ranking, answer
# synthesis, verification), the optional SQS-fed worker service, Cloud Map service discovery, and
# the API Gateway HTTP API with a VPC link (HTTPS on the default execute-api endpoint only).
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

variable "region" {
  type = string
}

variable "force_destroy" {
  type = bool
}

variable "log_retention_days" {
  type = number
}

variable "log_groups" {
  type = map(string)
}

variable "ecr_repository_name" {
  type = string
}

variable "image_tag" {
  type = string
}

variable "ecs_cluster_name" {
  type = string
}

variable "query_service_name" {
  type = string
}

variable "worker_service_name" {
  type = string
}

variable "container_port" {
  type = number
}

variable "vpc_id" {
  type = string
}

variable "app_subnet_ids" {
  type = list(string)
}

variable "query_sg_id" {
  type = string
}

variable "worker_sg_id" {
  type = string
}

variable "vpc_link_sg_id" {
  type = string
}

variable "execution_role_arn" {
  type = string
}

variable "query_task_role_arn" {
  type = string
}

variable "loader_task_role_arn" {
  description = "Task role of the gated worker: the loader-task role (identity module), created whether or not the worker is."
  type        = string
}

variable "query_cpu" {
  type = number
}

variable "query_memory" {
  type = number
}

variable "query_desired_count" {
  type = number
}

variable "query_max_count" {
  type = number
}

variable "query_health_check_grace_period_seconds" {
  description = "ECS service health-check grace period of the query service (seconds); 0 omits the attribute."
  type        = number
}

variable "query_serving_backend" {
  description = "services.runtime.serving-backend of the query container (SCHOLARCHAIN_SERVING_BACKEND)."
  type        = string
}

variable "query_prompts_dir" {
  description = "services.runtime.prompts-dir of the query container (SCHOLARCHAIN_PROMPTS_DIR)."
  type        = string
}

variable "worker_enabled" {
  type = bool
}

variable "worker_queue_name" {
  type     = string
  nullable = true
}

variable "worker_command" {
  type = list(string)
}

variable "worker_cpu" {
  type = number
}

variable "worker_memory" {
  type = number
}

variable "worker_max_count" {
  type = number
}

variable "environment_variables" {
  description = "Container environment shared by the query and worker tasks (configuration keys only, never secret values)."
  type        = map(string)
}

variable "worker_extra_environment" {
  type = map(string)
}

variable "model_secret_arns" {
  description = "Secrets injected by ARN as environment variables: env name -> secret ARN."
  type        = map(string)
}

variable "api_throttling_burst_limit" {
  type = number
}

variable "api_throttling_rate_limit" {
  type = number
}

locals {
  image = "${aws_ecr_repository.services.repository_url}:${var.image_tag}"

  secrets = [for name, arn in var.model_secret_arns : { name = name, valueFrom = arn }]

  # Phase 14 (prep-interfaces.md section 4): the serving backend and the prompts directory are set
  # on the query container only; the gated worker keeps the shared environment. The data and audit
  # roots keep their image defaults (SCHOLARCHAIN_DATA_ROOT, SCHOLARCHAIN_AUDIT_ROOT are not set).
  # Phase 15: the role is `query` (query and jobs routes; graph, evidence, and explain routes are
  # served by the reader services, readers.tf). No container health check here: the one-off loader
  # tasks run on this family with a command override and serve no HTTP.
  query_env = merge(var.environment_variables, var.services_extra_environment, {
    SCHOLARCHAIN_SERVICE_ROLE    = "query"
    SCHOLARCHAIN_SERVING_BACKEND = var.query_serving_backend
    SCHOLARCHAIN_PROMPTS_DIR     = var.query_prompts_dir
  })
  query_container = {
    name                   = "query"
    image                  = local.image
    essential              = true
    readonlyRootFilesystem = true
    portMappings           = [{ name = "http", containerPort = var.container_port, protocol = "tcp" }]
    environment            = [for k in sort(keys(local.query_env)) : { name = k, value = local.query_env[k] }]
    secrets                = local.secrets
    mountPoints            = [{ sourceVolume = "tmp", containerPath = "/tmp", readOnly = false }]
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        awslogs-group         = aws_cloudwatch_log_group.this["query"].name
        awslogs-region        = var.region
        awslogs-stream-prefix = "query"
      }
    }
  }

  worker_env = merge(var.environment_variables, var.worker_extra_environment)
  worker_container = {
    name                   = "worker"
    image                  = local.image
    essential              = true
    readonlyRootFilesystem = true
    command                = var.worker_command
    environment            = [for k in sort(keys(local.worker_env)) : { name = k, value = local.worker_env[k] }]
    secrets                = local.secrets
    mountPoints            = [{ sourceVolume = "tmp", containerPath = "/tmp", readOnly = false }]
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        awslogs-group         = var.log_groups["worker"]
        awslogs-region        = var.region
        awslogs-stream-prefix = "worker"
      }
    }
  }

  log_group_keys = var.worker_enabled ? ["query", "worker", "api_access"] : ["query", "api_access"]
}

resource "aws_cloudwatch_log_group" "this" {
  for_each = toset(local.log_group_keys)

  name              = var.log_groups[each.key]
  retention_in_days = var.log_retention_days
}

# ---------------------------------------------------------------------------------------------
# ECR: immutable tags (Git SHA), scan on push, lifecycle bound on stored images.
# ---------------------------------------------------------------------------------------------

resource "aws_ecr_repository" "services" {
  name                 = var.ecr_repository_name
  image_tag_mutability = "IMMUTABLE"
  force_delete         = var.force_destroy

  image_scanning_configuration {
    scan_on_push = true
  }

  encryption_configuration {
    encryption_type = "AES256"
  }
}

resource "aws_ecr_lifecycle_policy" "services" {
  repository = aws_ecr_repository.services.name

  policy = jsonencode({
    rules = [
      {
        rulePriority = 1
        description  = "Expire untagged images after 1 day"
        selection    = { tagStatus = "untagged", countType = "sinceImagePushed", countUnit = "days", countNumber = 1 }
        action       = { type = "expire" }
      },
      {
        rulePriority = 2
        description  = "Keep the 10 most recent tagged images"
        selection    = { tagStatus = "any", countType = "imageCountMoreThan", countNumber = 10 }
        action       = { type = "expire" }
      },
    ]
  })
}

# ---------------------------------------------------------------------------------------------
# ECS cluster and Cloud Map
# ---------------------------------------------------------------------------------------------

resource "aws_ecs_cluster" "this" {
  name = var.ecs_cluster_name

  # Container Insights is off: its custom metrics are billed. The dashboard and alarms use the
  # free AWS/ECS service metrics.
  setting {
    name  = "containerInsights"
    value = "disabled"
  }
}

resource "aws_ecs_cluster_capacity_providers" "this" {
  cluster_name       = aws_ecs_cluster.this.name
  capacity_providers = ["FARGATE"]

  default_capacity_provider_strategy {
    capacity_provider = "FARGATE"
    weight            = 1
  }
}

resource "aws_service_discovery_private_dns_namespace" "this" {
  name        = "${var.name_prefix}.internal"
  description = "Private service discovery for the ScholarChain services"
  vpc         = var.vpc_id
}

resource "aws_service_discovery_service" "query" {
  name = "query"

  dns_config {
    namespace_id   = aws_service_discovery_private_dns_namespace.this.id
    routing_policy = "MULTIVALUE"

    dns_records {
      ttl  = 10
      type = "SRV"
    }
  }

  # ECS reports task health through Cloud Map custom health checks (UpdateInstanceCustomHealthStatus),
  # which need HealthCheckCustomConfig on the service. The empty block read back as absent after the
  # create, so it forced a replacement on every plan (Phase 14 ruling F2, plan 04). failure_threshold
  # (deprecated, always 1 in AWS) makes the block non-empty so a fresh create sends it.
  health_check_custom_config {
    failure_threshold = 1
  }

  # Cleanup mode (B08-7): deregister any instance left behind so the destroy succeeds.
  force_destroy = var.force_destroy

  # HealthCheckCustomConfig is create-only (UpdateService cannot change it) and ForceNew here, so a
  # state/config difference would replace a service with registered tasks (ruling F2).
  lifecycle {
    ignore_changes = [health_check_custom_config]
  }
}

# ---------------------------------------------------------------------------------------------
# Query service
# ---------------------------------------------------------------------------------------------

resource "aws_ecs_task_definition" "query" {
  family                   = var.query_service_name
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = tostring(var.query_cpu)
  memory                   = tostring(var.query_memory)
  execution_role_arn       = var.execution_role_arn
  task_role_arn            = var.query_task_role_arn
  container_definitions    = jsonencode([local.query_container])

  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = "ARM64"
  }

  volume {
    name = "tmp"
  }
}

resource "aws_ecs_service" "query" {
  name                               = var.query_service_name
  cluster                            = aws_ecs_cluster.this.id
  task_definition                    = aws_ecs_task_definition.query.arn
  desired_count                      = var.query_desired_count
  launch_type                        = "FARGATE"
  platform_version                   = "LATEST"
  deployment_minimum_healthy_percent = 100
  deployment_maximum_percent         = 200
  enable_ecs_managed_tags            = true
  propagate_tags                     = "SERVICE"
  enable_execute_command             = false
  wait_for_steady_state              = false

  # Phase 14 ruling G1: 0 means the attribute is not sent (null). The ECS API applies a grace
  # period only to load-balancer, VPC Lattice, and container health checks; this service has none,
  # so ECS waits only for the task to reach RUNNING (docs/infra-design.md, section 3).
  health_check_grace_period_seconds = var.query_health_check_grace_period_seconds == 0 ? null : var.query_health_check_grace_period_seconds

  network_configuration {
    subnets          = var.app_subnet_ids
    security_groups  = [var.query_sg_id]
    assign_public_ip = false
  }

  service_registries {
    registry_arn   = aws_service_discovery_service.query.arn
    container_name = "query"
    container_port = var.container_port
  }

  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }

  lifecycle {
    ignore_changes = [desired_count]
  }

  depends_on = [aws_ecs_cluster_capacity_providers.this]
}

resource "aws_appautoscaling_target" "query" {
  service_namespace  = "ecs"
  resource_id        = "service/${aws_ecs_cluster.this.name}/${aws_ecs_service.query.name}"
  scalable_dimension = "ecs:service:DesiredCount"
  min_capacity       = var.query_desired_count
  max_capacity       = var.query_max_count
}

resource "aws_appautoscaling_policy" "query_cpu" {
  name               = "${var.query_service_name}-cpu"
  service_namespace  = aws_appautoscaling_target.query.service_namespace
  resource_id        = aws_appautoscaling_target.query.resource_id
  scalable_dimension = aws_appautoscaling_target.query.scalable_dimension
  policy_type        = "TargetTrackingScaling"

  target_tracking_scaling_policy_configuration {
    target_value       = 70
    scale_in_cooldown  = 300
    scale_out_cooldown = 120

    predefined_metric_specification {
      predefined_metric_type = "ECSServiceAverageCPUUtilization"
    }
  }
}

# ---------------------------------------------------------------------------------------------
# Worker service (only when the worker queue exists): desired 0, scales 0..max on queue depth.
# ---------------------------------------------------------------------------------------------

resource "aws_ecs_task_definition" "worker" {
  count = var.worker_enabled ? 1 : 0

  family                   = var.worker_service_name
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = tostring(var.worker_cpu)
  memory                   = tostring(var.worker_memory)
  execution_role_arn       = var.execution_role_arn
  task_role_arn            = var.loader_task_role_arn
  container_definitions    = jsonencode([local.worker_container])

  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = "ARM64"
  }

  volume {
    name = "tmp"
  }

  depends_on = [aws_cloudwatch_log_group.this]
}

resource "aws_ecs_service" "worker" {
  count = var.worker_enabled ? 1 : 0

  name                    = var.worker_service_name
  cluster                 = aws_ecs_cluster.this.id
  task_definition         = aws_ecs_task_definition.worker[0].arn
  desired_count           = 0
  launch_type             = "FARGATE"
  platform_version        = "LATEST"
  enable_ecs_managed_tags = true
  propagate_tags          = "SERVICE"
  enable_execute_command  = false
  wait_for_steady_state   = false

  network_configuration {
    subnets          = var.app_subnet_ids
    security_groups  = [var.worker_sg_id]
    assign_public_ip = false
  }

  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }

  lifecycle {
    ignore_changes = [desired_count]
  }

  depends_on = [aws_ecs_cluster_capacity_providers.this]
}

resource "aws_appautoscaling_target" "worker" {
  count = var.worker_enabled ? 1 : 0

  service_namespace  = "ecs"
  resource_id        = "service/${aws_ecs_cluster.this.name}/${aws_ecs_service.worker[0].name}"
  scalable_dimension = "ecs:service:DesiredCount"
  min_capacity       = 0
  max_capacity       = var.worker_max_count
}

resource "aws_appautoscaling_policy" "worker_out" {
  count = var.worker_enabled ? 1 : 0

  name               = "${var.worker_service_name}-scale-out"
  service_namespace  = "ecs"
  resource_id        = aws_appautoscaling_target.worker[0].resource_id
  scalable_dimension = aws_appautoscaling_target.worker[0].scalable_dimension
  policy_type        = "StepScaling"

  step_scaling_policy_configuration {
    adjustment_type         = "ExactCapacity"
    cooldown                = 120
    metric_aggregation_type = "Maximum"

    step_adjustment {
      metric_interval_lower_bound = 0
      metric_interval_upper_bound = 10
      scaling_adjustment          = 1
    }

    step_adjustment {
      metric_interval_lower_bound = 10
      scaling_adjustment          = var.worker_max_count
    }
  }
}

resource "aws_appautoscaling_policy" "worker_in" {
  count = var.worker_enabled ? 1 : 0

  name               = "${var.worker_service_name}-scale-in"
  service_namespace  = "ecs"
  resource_id        = aws_appautoscaling_target.worker[0].resource_id
  scalable_dimension = aws_appautoscaling_target.worker[0].scalable_dimension
  policy_type        = "StepScaling"

  step_scaling_policy_configuration {
    adjustment_type         = "ExactCapacity"
    cooldown                = 300
    metric_aggregation_type = "Maximum"

    step_adjustment {
      metric_interval_upper_bound = 0
      scaling_adjustment          = 0
    }
  }
}

resource "aws_cloudwatch_metric_alarm" "worker_backlog" {
  count = var.worker_enabled ? 1 : 0

  alarm_name          = "${var.worker_service_name}-backlog"
  alarm_description   = "Worker queue has visible messages: scale the worker out"
  namespace           = "AWS/SQS"
  metric_name         = "ApproximateNumberOfMessagesVisible"
  dimensions          = { QueueName = var.worker_queue_name }
  statistic           = "Maximum"
  period              = 60
  evaluation_periods  = 1
  comparison_operator = "GreaterThanThreshold"
  threshold           = 0
  treat_missing_data  = "notBreaching"
  alarm_actions       = [aws_appautoscaling_policy.worker_out[0].arn]
}

resource "aws_cloudwatch_metric_alarm" "worker_idle" {
  count = var.worker_enabled ? 1 : 0

  alarm_name          = "${var.worker_service_name}-idle"
  alarm_description   = "Worker queue empty for 15 minutes: scale the worker to 0"
  namespace           = "AWS/SQS"
  metric_name         = "ApproximateNumberOfMessagesVisible"
  dimensions          = { QueueName = var.worker_queue_name }
  statistic           = "Maximum"
  period              = 300
  evaluation_periods  = 3
  comparison_operator = "LessThanOrEqualToThreshold"
  threshold           = 0
  treat_missing_data  = "breaching"
  alarm_actions       = [aws_appautoscaling_policy.worker_in[0].arn]
}

# ---------------------------------------------------------------------------------------------
# Ingress: API Gateway HTTP API -> VPC link -> Cloud Map (query service). No ALB (no hourly
# load-balancer charge); HTTPS only on the default execute-api endpoint; bounded throttling.
# Routes: /v1/* (authenticated by the service, header X-Api-Key), /healthz, /readyz. /metrics
# is not routed. The graph and evidence routes are in readers.tf.
# ---------------------------------------------------------------------------------------------

resource "aws_apigatewayv2_vpc_link" "this" {
  name               = "${var.name_prefix}-query"
  subnet_ids         = var.app_subnet_ids
  security_group_ids = [var.vpc_link_sg_id]
}

resource "aws_apigatewayv2_api" "this" {
  name                         = "${var.name_prefix}-api"
  protocol_type                = "HTTP"
  description                  = "ScholarChain collaboration API"
  disable_execute_api_endpoint = false
}

resource "aws_apigatewayv2_integration" "query" {
  api_id                 = aws_apigatewayv2_api.this.id
  integration_type       = "HTTP_PROXY"
  integration_method     = "ANY"
  connection_type        = "VPC_LINK"
  connection_id          = aws_apigatewayv2_vpc_link.this.id
  integration_uri        = aws_service_discovery_service.query.arn
  payload_format_version = "1.0"
  timeout_milliseconds   = 29000
}

resource "aws_apigatewayv2_route" "this" {
  for_each = toset(["ANY /v1/{proxy+}", "GET /healthz", "GET /readyz"])

  api_id    = aws_apigatewayv2_api.this.id
  route_key = each.value
  target    = "integrations/${aws_apigatewayv2_integration.query.id}"
}

resource "aws_apigatewayv2_stage" "default" {
  api_id      = aws_apigatewayv2_api.this.id
  name        = "$default"
  auto_deploy = true

  default_route_settings {
    throttling_burst_limit   = var.api_throttling_burst_limit
    throttling_rate_limit    = var.api_throttling_rate_limit
    detailed_metrics_enabled = false
  }

  # Phase 15: the non-LLM reader routes get their own throttle and route-level metrics (billed as
  # custom metrics; 6 per route, 3 routes). Every other route, the LLM query route and the readyz
  # routes included, keeps the default throttle above.
  dynamic "route_settings" {
    for_each = aws_apigatewayv2_route.reader
    content {
      route_key                = route_settings.value.route_key
      throttling_burst_limit   = var.reader_throttling_burst_limit
      throttling_rate_limit    = var.reader_throttling_rate_limit
      detailed_metrics_enabled = true
    }
  }

  access_log_settings {
    destination_arn = aws_cloudwatch_log_group.this["api_access"].arn
    format = jsonencode({
      requestId          = "$context.requestId"
      requestTime        = "$context.requestTime"
      httpMethod         = "$context.httpMethod"
      routeKey           = "$context.routeKey"
      status             = "$context.status"
      responseLatency    = "$context.responseLatency"
      integrationLatency = "$context.integrationLatency"
      integrationStatus  = "$context.integrationStatus"
      protocol           = "$context.protocol"
      responseLength     = "$context.responseLength"
    })
  }
}

output "ecr_repository_url" {
  value = aws_ecr_repository.services.repository_url
}

output "ecr_repository_name" {
  value = aws_ecr_repository.services.name
}

output "ecs_cluster_name" {
  value = aws_ecs_cluster.this.name
}

output "query_service_name" {
  value = aws_ecs_service.query.name
}

output "query_task_definition_family" {
  value = aws_ecs_task_definition.query.family
}

# The rendered query container environment (names and values; configuration keys only, never a
# secret value: secrets are in the separate `secrets` list as ARNs). Read by the offline gate
# tests/query-task-env.tftest.hcl (ruling F3); not exported by the root module.
output "query_container_environment" {
  value = { for e in jsondecode(aws_ecs_task_definition.query.container_definitions)[0].environment : e.name => e.value }
}

output "worker_service_name" {
  value = var.worker_enabled ? aws_ecs_service.worker[0].name : null
}

output "api_id" {
  value = aws_apigatewayv2_api.this.id
}

output "api_endpoint" {
  value = aws_apigatewayv2_api.this.api_endpoint
}

output "service_discovery_namespace" {
  value = aws_service_discovery_private_dns_namespace.this.name
}

output "log_group_names" {
  value = { for k, g in aws_cloudwatch_log_group.this : k => g.name }
}
