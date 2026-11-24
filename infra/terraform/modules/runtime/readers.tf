# Phase 15 (P15-R1 P0-b): the two stateless reader services beside `query`, from the same image.
#   graph     graph retrieval and the graph API routes (SCHOLARCHAIN_SERVICE_ROLE=graph)
#   evidence  evidence and explain routes (SCHOLARCHAIN_SERVICE_ROLE=evidence); the records are read
#             from the DynamoDB table query-records, so any task can serve any request
# Each has its own task definition, ECS service, Cloud Map service, integrations, routes, and CPU
# target tracking. They reuse the query security group (ingress only from the VPC link; egress
# HTTPS and Neptune) and the query task role (read-only data access). Their logs go to the query
# log group under the stream prefixes graph/ and evidence/, so the execution role and the
# log-derived error metrics need no change.

variable "reader_service_names" {
  description = "ECS service names of the reader services (keys graph, evidence)."
  type        = map(string)

  validation {
    condition     = toset(keys(var.reader_service_names)) == toset(["graph", "evidence"])
    error_message = "reader_service_names must hold exactly graph and evidence."
  }
}

variable "reader_serving_backends" {
  description = "services.runtime.serving-backend per reader service (keys graph, evidence)."
  type        = map(string)
}

variable "reader_min_count" {
  type = number
}

variable "reader_max_count" {
  type = number
}

variable "reader_cpu_target_percent" {
  type = number
}

variable "reader_scale_cooldown_seconds" {
  type = number
}

variable "reader_throttling_burst_limit" {
  type = number
}

variable "reader_throttling_rate_limit" {
  type = number
}

variable "services_extra_environment" {
  description = "Container environment of the query, graph, and evidence tasks beyond the shared map (not the worker)."
  type        = map(string)
}

locals {
  # Container health check: HTTP GET /readyz must answer 200. The base image is not guaranteed to
  # ship curl or wget (docker/services/Dockerfile), so bash opens /dev/tcp (bash is in the Ubuntu
  # base of eclipse-temurin *-jre-noble). Failures in the 300 s start period (the ECS maximum) do
  # not count; after it, 8 consecutive failures (about 120 s) make the task UNHEALTHY, so a short
  # overload does not kill a task. The check follows the ECS limits: interval 5-300, timeout 2-60,
  # retries 1-10, startPeriod 0-300.
  reader_health_check = {
    command = [
      "CMD", "bash", "-c",
      "exec 3<>/dev/tcp/127.0.0.1/${var.container_port} && printf 'GET /readyz HTTP/1.1\\r\\nHost: localhost\\r\\nConnection: close\\r\\n\\r\\n' >&3 && read -r -t 8 proto code rest <&3 && [ \"$code\" = 200 ]",
    ]
    interval    = 15
    timeout     = 10
    retries     = 8
    startPeriod = 300
  }

  reader_env = {
    for s in keys(var.reader_service_names) : s => merge(var.environment_variables, var.services_extra_environment, {
      SCHOLARCHAIN_SERVICE_ROLE    = s
      SCHOLARCHAIN_SERVING_BACKEND = var.reader_serving_backends[s]
      SCHOLARCHAIN_PROMPTS_DIR     = var.query_prompts_dir
    })
  }

  # Same container as query (image, port, read-only root, /tmp volume) except the name, the role
  # environment, the log stream prefix, the health check, and the secrets: no secret is injected
  # (P15-1-12). Only the query and jobs roles open the LLM transport (services Main.scala), so the
  # readers need no model key. The API auth token is read by ARN at startup through the task role.
  reader_base_container = { for k, v in local.query_container : k => v if k != "secrets" }
  reader_containers = {
    for s in keys(var.reader_service_names) : s => merge(local.reader_base_container, {
      name        = s
      environment = [for k in sort(keys(local.reader_env[s])) : { name = k, value = local.reader_env[s][k] }]
      healthCheck = local.reader_health_check
      logConfiguration = {
        logDriver = "awslogs"
        options = {
          awslogs-group         = aws_cloudwatch_log_group.this["query"].name
          awslogs-region        = var.region
          awslogs-stream-prefix = s
        }
      }
    })
  }

  # Route key -> integration key. A more specific HTTP API route wins over ANY /v1/{proxy+}.
  reader_routes = {
    "GET /v1/graph/{proxy+}"    = "graph"
    "GET /v1/evidence/{proxy+}" = "evidence"
    "GET /v1/explain/{proxy+}"  = "evidence"
  }
  reader_readyz_routes = {
    "GET /svc/graph/readyz"    = "graph"
    "GET /svc/evidence/readyz" = "evidence"
  }
}

resource "aws_service_discovery_service" "reader" {
  for_each = var.reader_service_names

  name = each.key

  dns_config {
    namespace_id   = aws_service_discovery_private_dns_namespace.this.id
    routing_policy = "MULTIVALUE"

    dns_records {
      ttl  = 10
      type = "SRV"
    }
  }

  # A real custom health check: ECS copies the container health status of each task to Cloud Map,
  # and API Gateway sends requests to the healthy instances. The non-empty block and the
  # ignore_changes follow ruling F2 (see the query service).
  health_check_custom_config {
    failure_threshold = 1
  }

  force_destroy = var.force_destroy

  lifecycle {
    ignore_changes = [health_check_custom_config]
  }
}

resource "aws_ecs_task_definition" "reader" {
  for_each = var.reader_service_names

  family                   = each.value
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = tostring(var.query_cpu)
  memory                   = tostring(var.query_memory)
  execution_role_arn       = var.execution_role_arn
  task_role_arn            = var.query_task_role_arn
  container_definitions    = jsonencode([local.reader_containers[each.key]])

  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = "ARM64"
  }

  volume {
    name = "tmp"
  }
}

resource "aws_ecs_service" "reader" {
  for_each = var.reader_service_names

  name                               = each.value
  cluster                            = aws_ecs_cluster.this.id
  task_definition                    = aws_ecs_task_definition.reader[each.key].arn
  desired_count                      = var.reader_min_count
  launch_type                        = "FARGATE"
  platform_version                   = "LATEST"
  deployment_minimum_healthy_percent = 100
  deployment_maximum_percent         = 200
  enable_ecs_managed_tags            = true
  propagate_tags                     = "SERVICE"
  enable_execute_command             = false
  wait_for_steady_state              = false

  # No AZ rebalancing: ECS would otherwise start and stop tasks on its own after a scale-out or a
  # scale-in, which costs task time and would look like a scaling event in the experiments.
  availability_zone_rebalancing = "DISABLED"

  network_configuration {
    subnets          = var.app_subnet_ids
    security_groups  = [var.query_sg_id]
    assign_public_ip = false
  }

  service_registries {
    registry_arn   = aws_service_discovery_service.reader[each.key].arn
    container_name = each.key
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

resource "aws_appautoscaling_target" "reader" {
  for_each = var.reader_service_names

  service_namespace  = "ecs"
  resource_id        = "service/${aws_ecs_cluster.this.name}/${aws_ecs_service.reader[each.key].name}"
  scalable_dimension = "ecs:service:DesiredCount"
  min_capacity       = var.reader_min_count
  max_capacity       = var.reader_max_count
}

resource "aws_appautoscaling_policy" "reader_cpu" {
  for_each = var.reader_service_names

  name               = "${each.value}-cpu"
  service_namespace  = aws_appautoscaling_target.reader[each.key].service_namespace
  resource_id        = aws_appautoscaling_target.reader[each.key].resource_id
  scalable_dimension = aws_appautoscaling_target.reader[each.key].scalable_dimension
  policy_type        = "TargetTrackingScaling"

  target_tracking_scaling_policy_configuration {
    target_value       = var.reader_cpu_target_percent
    scale_in_cooldown  = var.reader_scale_cooldown_seconds
    scale_out_cooldown = var.reader_scale_cooldown_seconds

    predefined_metric_specification {
      predefined_metric_type = "ECSServiceAverageCPUUtilization"
    }
  }
}

resource "aws_apigatewayv2_integration" "reader" {
  for_each = var.reader_service_names

  api_id                 = aws_apigatewayv2_api.this.id
  integration_type       = "HTTP_PROXY"
  integration_method     = "ANY"
  connection_type        = "VPC_LINK"
  connection_id          = aws_apigatewayv2_vpc_link.this.id
  integration_uri        = aws_service_discovery_service.reader[each.key].arn
  payload_format_version = "1.0"
  timeout_milliseconds   = 29000
}

# GET /svc/<service>/readyz reaches the service as /readyz.
resource "aws_apigatewayv2_integration" "reader_readyz" {
  for_each = var.reader_service_names

  api_id                 = aws_apigatewayv2_api.this.id
  integration_type       = "HTTP_PROXY"
  integration_method     = "GET"
  connection_type        = "VPC_LINK"
  connection_id          = aws_apigatewayv2_vpc_link.this.id
  integration_uri        = aws_service_discovery_service.reader[each.key].arn
  payload_format_version = "1.0"
  timeout_milliseconds   = 29000

  request_parameters = {
    "overwrite:path" = "/readyz"
  }
}

resource "aws_apigatewayv2_route" "reader" {
  for_each = local.reader_routes

  api_id    = aws_apigatewayv2_api.this.id
  route_key = each.key
  target    = "integrations/${aws_apigatewayv2_integration.reader[each.value].id}"
}

resource "aws_apigatewayv2_route" "reader_readyz" {
  for_each = local.reader_readyz_routes

  api_id    = aws_apigatewayv2_api.this.id
  route_key = each.key
  target    = "integrations/${aws_apigatewayv2_integration.reader_readyz[each.value].id}"
}

output "graph_service_name" {
  value = aws_ecs_service.reader["graph"].name
}

output "evidence_service_name" {
  value = aws_ecs_service.reader["evidence"].name
}

output "graph_task_definition_family" {
  value = aws_ecs_task_definition.reader["graph"].family
}

output "evidence_task_definition_family" {
  value = aws_ecs_task_definition.reader["evidence"].family
}

output "graph_route_resource" {
  description = "Resource dimension of the graph route in the API Gateway detailed metrics."
  value       = trimprefix(aws_apigatewayv2_route.reader["GET /v1/graph/{proxy+}"].route_key, "GET ")
}

output "evidence_route_resource" {
  value = trimprefix(aws_apigatewayv2_route.reader["GET /v1/evidence/{proxy+}"].route_key, "GET ")
}

output "explain_route_resource" {
  value = trimprefix(aws_apigatewayv2_route.reader["GET /v1/explain/{proxy+}"].route_key, "GET ")
}

# AWS-managed target-tracking alarms (two per policy), shown on the dashboard.
output "scaling_alarm_arns" {
  value = sort(concat(
    aws_appautoscaling_policy.query_cpu.alarm_arns,
    flatten([for p in values(aws_appautoscaling_policy.reader_cpu) : p.alarm_arns])
  ))
}

# Rendered reader containers (no secret values), read by tests/query-task-env.tftest.hcl.
output "reader_containers" {
  value = {
    for s, td in aws_ecs_task_definition.reader : s => {
      name         = jsondecode(td.container_definitions)[0].name
      environment  = { for e in jsondecode(td.container_definitions)[0].environment : e.name => e.value }
      health_check = jsondecode(td.container_definitions)[0].healthCheck
      cpu          = td.cpu
      memory       = td.memory
    }
  }
}

# Names of the injected secrets per service (names only, no ARN or value), read by
# tests/query-task-env.tftest.hcl.
output "container_secret_names" {
  value = merge(
    { query = sort([for x in try(jsondecode(aws_ecs_task_definition.query.container_definitions)[0].secrets, []) : x.name]) },
    { for s, td in aws_ecs_task_definition.reader : s => sort([for x in try(jsondecode(td.container_definitions)[0].secrets, []) : x.name]) }
  )
}

output "reader_scaling" {
  value = { for s, t in aws_appautoscaling_target.reader : s => { min = t.min_capacity, max = t.max_capacity } }
}
