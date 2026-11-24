# Phase 15 (P15-R1 P0-b): alarms and dashboard widgets of the three runtime services.

variable "graph_service_name" {
  type = string
}

variable "evidence_service_name" {
  type = string
}

variable "query_min_count" {
  type = number
}

variable "reader_min_count" {
  type = number
}

variable "graph_route_resource" {
  description = "Resource dimension of the graph route (detailed API metrics)."
  type        = string
}

variable "evidence_route_resource" {
  type = string
}

variable "explain_route_resource" {
  type = string
}

variable "graph_latency_threshold_ms" {
  type = number
}

variable "scaling_alarm_arns" {
  description = "ARNs of the AWS-managed target-tracking alarms (runtime module)."
  type        = list(string)
}

locals {
  runtime_services = {
    query    = { name = var.query_service_name, min = var.query_min_count }
    graph    = { name = var.graph_service_name, min = var.reader_min_count }
    evidence = { name = var.evidence_service_name, min = var.reader_min_count }
  }

  reader_route_resources = [var.graph_route_resource, var.evidence_route_resource, var.explain_route_resource]
}

# 7. Graph route p95 latency (route-level metrics are enabled on the stage's reader routes).
resource "aws_cloudwatch_metric_alarm" "graph_latency" {
  alarm_name        = "${var.name_prefix}-graph-latency-p95"
  alarm_description = "Graph route p95 latency above ${var.graph_latency_threshold_ms} ms for 3 minutes"
  namespace         = "AWS/ApiGateway"
  metric_name       = "Latency"
  dimensions = {
    ApiId    = var.api_id
    Stage    = "$default"
    Method   = "GET"
    Resource = var.graph_route_resource
  }
  extended_statistic  = "p95"
  period              = 60
  evaluation_periods  = 3
  comparison_operator = "GreaterThanThreshold"
  threshold           = var.graph_latency_threshold_ms
  treat_missing_data  = "notBreaching"
}

# 8-10. Running tasks below the minimum, per service. AWS/ECS publishes CPUUtilization samples only
# for running tasks, so no sample means no running task: missing data is breaching. The threshold
# is the autoscaling minimum, not the maximum, so changing the maximum does not affect it. It does
# not see a shortfall against a higher desired count (DesiredTaskCount needs Container Insights).
# With a minimum of 1 the result does not depend on how many samples a task publishes per minute;
# a minimum of 2 would (docs/infra-design.md, section 3.5).
resource "aws_cloudwatch_metric_alarm" "running_tasks" {
  for_each = local.runtime_services

  alarm_name          = "${var.name_prefix}-${each.key}-running-tasks"
  alarm_description   = "Running tasks of the ${each.key} service below ${each.value.min} for 3 minutes"
  namespace           = "AWS/ECS"
  metric_name         = "CPUUtilization"
  dimensions          = { ClusterName = var.ecs_cluster_name, ServiceName = each.value.name }
  statistic           = "SampleCount"
  period              = 60
  evaluation_periods  = 3
  datapoints_to_alarm = 3
  comparison_operator = "LessThanThreshold"
  threshold           = each.value.min
  treat_missing_data  = each.value.min > 0 ? "breaching" : "notBreaching"
}

locals {
  ecs_service_names = [for s in ["query", "graph", "evidence"] : local.runtime_services[s].name]

  service_widgets = [
    {
      type = "metric", width = 12, height = 6
      properties = {
        title = "Running tasks per service (CPUUtilization SampleCount, 1 min)", region = var.region, stat = "SampleCount", period = 60
        metrics = [
          for s in local.ecs_service_names : ["AWS/ECS", "CPUUtilization", "ClusterName", var.ecs_cluster_name, "ServiceName", s]
        ]
      }
    },
    {
      type = "metric", width = 12, height = 6
      properties = {
        title = "CPU per service (target 50% on graph and evidence)", region = var.region, stat = "Average", period = 60
        metrics = [
          for s in local.ecs_service_names : ["AWS/ECS", "CPUUtilization", "ClusterName", var.ecs_cluster_name, "ServiceName", s]
        ]
      }
    },
    {
      type = "metric", width = 12, height = 6
      properties = {
        title = "Memory per service", region = var.region, stat = "Average", period = 60
        metrics = [
          for s in local.ecs_service_names : ["AWS/ECS", "MemoryUtilization", "ClusterName", var.ecs_cluster_name, "ServiceName", s]
        ]
      }
    },
    {
      type = "metric", width = 12, height = 6
      properties = {
        title = "Reader routes: latency (p50, p95)", region = var.region, period = 60
        metrics = concat(
          [for r in local.reader_route_resources : ["AWS/ApiGateway", "Latency", "ApiId", var.api_id, "Method", "GET", "Resource", r, "Stage", "$default", { stat = "p50" }]],
          [for r in local.reader_route_resources : ["AWS/ApiGateway", "Latency", "ApiId", var.api_id, "Method", "GET", "Resource", r, "Stage", "$default", { stat = "p95" }]],
        )
      }
    },
    {
      type = "metric", width = 12, height = 6
      properties = {
        title = "Reader routes: 5xx and requests", region = var.region, stat = "Sum", period = 60
        metrics = concat(
          [for r in local.reader_route_resources : ["AWS/ApiGateway", "5xx", "ApiId", var.api_id, "Method", "GET", "Resource", r, "Stage", "$default"]],
          [for r in local.reader_route_resources : ["AWS/ApiGateway", "Count", "ApiId", var.api_id, "Method", "GET", "Resource", r, "Stage", "$default", { yAxis = "right" }]],
        )
      }
    },
    {
      type = "alarm", width = 12, height = 6
      properties = {
        title = "Autoscaling, running-task, and latency alarms"
        alarms = concat(
          [aws_cloudwatch_metric_alarm.graph_latency.arn, aws_cloudwatch_metric_alarm.api_latency.arn],
          [for k in sort(keys(local.runtime_services)) : aws_cloudwatch_metric_alarm.running_tasks[k].arn],
          var.scaling_alarm_arns,
        )
      }
    },
  ]
}
