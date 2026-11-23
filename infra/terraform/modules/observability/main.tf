# Observability within free-tier bounds (P12-R4 h): one dashboard, at most 10 alarms in total,
# and two log metric filters on the query service log group.
#
# Alarm budget (10): this module creates 6 alarms in every configuration. The query autoscaling
# target-tracking policy creates 2 managed alarms, and the optional worker adds 2 step-scaling
# alarms (runtime module), so the total is 6 + 2 = 8 without the worker (the dev configuration)
# and 6 + 2 + 2 = 10 with it. The Neptune CPU alarm (4) is the single 30-minute alarm of
# human-rulings-03 (it replaced the 15-minute alarm and the count-gated 30-minute alarm 4b).
#
# Alarm actions: no alarm in this module has an action (no SNS topic; P12-R4 h). The state is
# read on the dashboard, in the console, and by scripts/smoke-test.sh.
#
# The application emits no CloudWatch metrics of its own (modules/services Observability.scala
# keeps in-process counters served on /metrics; its logs are one JSON object per line). The two
# log-derived metrics below are namespace ScholarChain/Services: ServiceErrorLines and
# LlmBudgetExhausted. S3 Vectors client metrics and LLM token usage are not emitted yet; the
# dashboard says so.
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

variable "query_log_group_name" {
  type = string
}

variable "api_id" {
  type = string
}

variable "ecs_cluster_name" {
  type = string
}

variable "query_service_name" {
  type = string
}

variable "worker_service_name" {
  type     = string
  nullable = true
}

variable "neptune_cluster_identifier" {
  type = string
}

variable "table_names" {
  type = map(string)
}

variable "state_machine_arn" {
  type = string
}

variable "worker_dlq_name" {
  type     = string
  nullable = true
}

variable "worker_queue_name" {
  type     = string
  nullable = true
}

locals {
  namespace       = "ScholarChain/Services"
  worker_enabled  = var.worker_queue_name != null
  error_tables    = ["artifact-registry", "service-jobs", "idempotency-keys", "query-records"]
  ddb_table_names = [for t in local.error_tables : var.table_names[t]]
}

# ---------------------------------------------------------------------------------------------
# Log metric filters
# ---------------------------------------------------------------------------------------------

resource "aws_cloudwatch_log_metric_filter" "service_errors" {
  name           = "${var.name_prefix}-service-errors"
  log_group_name = var.query_log_group_name
  pattern        = "?Exception ?\"refused to start\" ?\"runtime.unavailable\""

  metric_transformation {
    name          = "ServiceErrorLines"
    namespace     = local.namespace
    value         = "1"
    default_value = "0"
  }
}

resource "aws_cloudwatch_log_metric_filter" "llm_budget" {
  name           = "${var.name_prefix}-llm-budget-exhausted"
  log_group_name = var.query_log_group_name
  pattern        = "\"LLM_BUDGET_EXHAUSTED\""

  metric_transformation {
    name          = "LlmBudgetExhausted"
    namespace     = local.namespace
    value         = "1"
    default_value = "0"
  }
}

# ---------------------------------------------------------------------------------------------
# Alarms (6 in every configuration)
# ---------------------------------------------------------------------------------------------

# 1. Errors: API 5xx + service error log lines + DynamoDB system errors of the serving tables.
resource "aws_cloudwatch_metric_alarm" "errors" {
  alarm_name          = "${var.name_prefix}-errors"
  alarm_description   = "API 5xx, service error log lines, or DynamoDB system errors in 5 minutes"
  comparison_operator = "GreaterThanThreshold"
  threshold           = 5
  evaluation_periods  = 1
  treat_missing_data  = "notBreaching"

  metric_query {
    id          = "total"
    expression  = "FILL(api5xx, 0) + FILL(svc, 0) + SUM(FILL(METRICS(\"ddb\"), 0))"
    label       = "errors"
    return_data = true
  }

  metric_query {
    id = "api5xx"
    metric {
      namespace   = "AWS/ApiGateway"
      metric_name = "5xx"
      dimensions  = { ApiId = var.api_id, Stage = "$default" }
      period      = 300
      stat        = "Sum"
    }
  }

  metric_query {
    id = "svc"
    metric {
      namespace   = local.namespace
      metric_name = "ServiceErrorLines"
      period      = 300
      stat        = "Sum"
    }
  }

  dynamic "metric_query" {
    for_each = { for i, n in local.ddb_table_names : "ddb${i}" => n }
    content {
      id = metric_query.key
      metric {
        namespace   = "AWS/DynamoDB"
        metric_name = "SystemErrors"
        dimensions  = { TableName = metric_query.value }
        period      = 300
        stat        = "Sum"
      }
    }
  }
}

# 2. API latency (p95 over 5 minutes above 10 s; the synchronous deadline is 15 s).
resource "aws_cloudwatch_metric_alarm" "api_latency" {
  alarm_name          = "${var.name_prefix}-api-latency-p95"
  alarm_description   = "HTTP API p95 latency above 10 s"
  namespace           = "AWS/ApiGateway"
  metric_name         = "Latency"
  dimensions          = { ApiId = var.api_id, Stage = "$default" }
  extended_statistic  = "p95"
  period              = 300
  evaluation_periods  = 1
  comparison_operator = "GreaterThanThreshold"
  threshold           = 10000
  treat_missing_data  = "notBreaching"
}

# 3. Query task memory (the CPU target-tracking policy already watches CPU).
resource "aws_cloudwatch_metric_alarm" "query_memory" {
  alarm_name          = "${var.name_prefix}-query-memory"
  alarm_description   = "Query service memory utilization above 85% for 10 minutes"
  namespace           = "AWS/ECS"
  metric_name         = "MemoryUtilization"
  dimensions          = { ClusterName = var.ecs_cluster_name, ServiceName = var.query_service_name }
  statistic           = "Average"
  period              = 300
  evaluation_periods  = 2
  comparison_operator = "GreaterThanThreshold"
  threshold           = 85
  treat_missing_data  = "notBreaching"
}

# 4. Neptune CPU (human-rulings-03: one always-present alarm, retuned to 30 minutes). The
# provisioned db.t4g.medium runs with unlimited CPU credits (human-rulings-02 item 4), so CPU above
# the baseline for a long time is billed as surplus credits. Average above 80% in each of 6
# consecutive 5-minute periods (30 minutes).
resource "aws_cloudwatch_metric_alarm" "neptune_cpu" {
  alarm_name          = "${var.name_prefix}-neptune-cpu"
  alarm_description   = "Neptune CPU above 80% for 30 minutes (unlimited CPU credits: surplus credits are billed)"
  namespace           = "AWS/Neptune"
  metric_name         = "CPUUtilization"
  dimensions          = { DBClusterIdentifier = var.neptune_cluster_identifier }
  statistic           = "Average"
  period              = 300
  evaluation_periods  = 6
  datapoints_to_alarm = 6
  comparison_operator = "GreaterThanThreshold"
  threshold           = 80
  treat_missing_data  = "notBreaching"
}

# 5. Asynchronous failures: pipeline executions failed or timed out, plus the worker DLQ depth.
resource "aws_cloudwatch_metric_alarm" "async_failures" {
  alarm_name          = "${var.name_prefix}-async-failures"
  alarm_description   = "EMR pipeline execution failed or timed out, or messages in the worker DLQ"
  comparison_operator = "GreaterThanThreshold"
  threshold           = 0
  evaluation_periods  = 1
  treat_missing_data  = "notBreaching"

  metric_query {
    id          = "total"
    expression  = local.worker_enabled ? "FILL(failed, 0) + FILL(timedout, 0) + FILL(dlq, 0)" : "FILL(failed, 0) + FILL(timedout, 0)"
    label       = "async failures"
    return_data = true
  }

  metric_query {
    id = "failed"
    metric {
      namespace   = "AWS/States"
      metric_name = "ExecutionsFailed"
      dimensions  = { StateMachineArn = var.state_machine_arn }
      period      = 300
      stat        = "Sum"
    }
  }

  metric_query {
    id = "timedout"
    metric {
      namespace   = "AWS/States"
      metric_name = "ExecutionsTimedOut"
      dimensions  = { StateMachineArn = var.state_machine_arn }
      period      = 300
      stat        = "Sum"
    }
  }

  dynamic "metric_query" {
    for_each = local.worker_enabled ? [var.worker_dlq_name] : []
    content {
      id = "dlq"
      metric {
        namespace   = "AWS/SQS"
        metric_name = "ApproximateNumberOfMessagesVisible"
        dimensions  = { QueueName = metric_query.value }
        period      = 300
        stat        = "Maximum"
      }
    }
  }
}

# 6. LLM usage: the process-wide LLM spend cap refused a call (rag runtime.llm.max-total-usd-per-process).
resource "aws_cloudwatch_metric_alarm" "llm_budget" {
  alarm_name          = "${var.name_prefix}-llm-budget-exhausted"
  alarm_description   = "A query abstained with LLM_BUDGET_EXHAUSTED"
  namespace           = local.namespace
  metric_name         = "LlmBudgetExhausted"
  statistic           = "Sum"
  period              = 300
  evaluation_periods  = 1
  comparison_operator = "GreaterThanThreshold"
  threshold           = 0
  treat_missing_data  = "notBreaching"
}

# ---------------------------------------------------------------------------------------------
# Dashboard (1)
# ---------------------------------------------------------------------------------------------

locals {
  ecs_services = compact([var.query_service_name, local.worker_enabled ? var.worker_service_name : ""])

  widgets = concat(
    [
      {
        type = "metric", width = 12, height = 6
        properties = {
          title = "API requests, errors", region = var.region, stat = "Sum", period = 300
          metrics = [
            ["AWS/ApiGateway", "Count", "ApiId", var.api_id, "Stage", "$default"],
            ["AWS/ApiGateway", "4xx", "ApiId", var.api_id, "Stage", "$default"],
            ["AWS/ApiGateway", "5xx", "ApiId", var.api_id, "Stage", "$default"],
          ]
        }
      },
      {
        type = "metric", width = 12, height = 6
        properties = {
          title = "API latency (p50, p95)", region = var.region, period = 300
          metrics = [
            ["AWS/ApiGateway", "Latency", "ApiId", var.api_id, "Stage", "$default", { stat = "p50" }],
            ["AWS/ApiGateway", "Latency", "ApiId", var.api_id, "Stage", "$default", { stat = "p95" }],
            ["AWS/ApiGateway", "IntegrationLatency", "ApiId", var.api_id, "Stage", "$default", { stat = "p95" }],
          ]
        }
      },
      {
        type = "metric", width = 12, height = 6
        properties = {
          title = "ECS CPU, memory, and live task count", region = var.region, stat = "Average", period = 300
          # One array per metric (ruling F1): flatten() here merged them into one list of strings,
          # which PutDashboard rejected. LiveTaskCount is a free AWS/ECS service metric (Container
          # Insights stays off).
          metrics = concat(
            [for s in local.ecs_services : ["AWS/ECS", "CPUUtilization", "ClusterName", var.ecs_cluster_name, "ServiceName", s]],
            [for s in local.ecs_services : ["AWS/ECS", "MemoryUtilization", "ClusterName", var.ecs_cluster_name, "ServiceName", s]],
            [for s in local.ecs_services : ["AWS/ECS", "LiveTaskCount", "ClusterName", var.ecs_cluster_name, "ServiceName", s, { stat = "Maximum", yAxis = "right" }]],
          )
        }
      },
      {
        type = "metric", width = 12, height = 6
        properties = {
          title = "NAT gateway", region = var.region, period = 300
          metrics = [
            [{ expression = "SEARCH('{AWS/NATGateway,NatGatewayId} MetricName=\"BytesOutToDestination\"', 'Sum', 300)", id = "natout", label = "Bytes out to destination" }],
            [{ expression = "SEARCH('{AWS/NATGateway,NatGatewayId} MetricName=\"ActiveConnectionCount\"', 'Maximum', 300)", id = "natconn", label = "Active connections" }],
            [{ expression = "SEARCH('{AWS/NATGateway,NatGatewayId} MetricName=\"ErrorPortAllocation\"', 'Sum', 300)", id = "naterr", label = "Port allocation errors" }],
          ]
        }
      },
      {
        type = "metric", width = 12, height = 6
        properties = {
          title = "Neptune", region = var.region, stat = "Average", period = 300
          metrics = [
            ["AWS/Neptune", "CPUUtilization", "DBClusterIdentifier", var.neptune_cluster_identifier],
            ["AWS/Neptune", "FreeableMemory", "DBClusterIdentifier", var.neptune_cluster_identifier, { yAxis = "right" }],
            ["AWS/Neptune", "MainRequestQueuePendingRequests", "DBClusterIdentifier", var.neptune_cluster_identifier],
            ["AWS/Neptune", "OpenCypherRequestsPerSec", "DBClusterIdentifier", var.neptune_cluster_identifier],
          ]
        }
      },
      {
        type = "metric", width = 12, height = 6
        properties = {
          title = "DynamoDB consumed capacity and throttles", region = var.region, period = 300
          metrics = [
            [{ expression = "SEARCH('{AWS/DynamoDB,TableName} MetricName=\"ConsumedReadCapacityUnits\" TableName=\"${var.name_prefix}-\"', 'Sum', 300)", id = "rcu", label = "RCU" }],
            [{ expression = "SEARCH('{AWS/DynamoDB,TableName} MetricName=\"ConsumedWriteCapacityUnits\" TableName=\"${var.name_prefix}-\"', 'Sum', 300)", id = "wcu", label = "WCU" }],
            [{ expression = "SEARCH('{AWS/DynamoDB,TableName} MetricName=\"ThrottledRequests\" TableName=\"${var.name_prefix}-\"', 'Sum', 300)", id = "thr", label = "Throttled" }],
          ]
        }
      },
      {
        type = "metric", width = 12, height = 6
        properties = {
          title = "EMR pipeline (Step Functions and transient clusters)", region = var.region, period = 300
          metrics = [
            ["AWS/States", "ExecutionsStarted", "StateMachineArn", var.state_machine_arn, { stat = "Sum" }],
            ["AWS/States", "ExecutionsFailed", "StateMachineArn", var.state_machine_arn, { stat = "Sum" }],
            ["AWS/States", "ExecutionsTimedOut", "StateMachineArn", var.state_machine_arn, { stat = "Sum" }],
            [{ expression = "SEARCH('{AWS/ElasticMapReduce,JobFlowId} MetricName=\"AppsRunning\"', 'Maximum', 300)", id = "emrapps", label = "EMR apps running" }],
          ]
        }
      },
      {
        type = "metric", width = 12, height = 6
        properties = {
          title = "Service errors and LLM budget (log-derived)", region = var.region, stat = "Sum", period = 300
          metrics = [
            [local.namespace, "ServiceErrorLines"],
            [local.namespace, "LlmBudgetExhausted"],
          ]
        }
      },
      {
        type = "text", width = 12, height = 6
        properties = {
          markdown = "**Not emitted yet.** The services emit no CloudWatch metrics of their own: S3 Vectors client metrics (query latency, errors) and LLM token usage per call are counted in process (/metrics) and in the rag audit records only. Phase 14 wiring adds them; until then this dashboard shows the AWS service metrics and the two log-derived metrics in ${local.namespace}."
        }
      },
    ],
    [for w in [
      {
        type = "metric", width = 12, height = 6
        properties = {
          title = "Worker queue and DLQ", region = var.region, stat = "Maximum", period = 300
          metrics = [
            ["AWS/SQS", "ApproximateNumberOfMessagesVisible", "QueueName", coalesce(var.worker_queue_name, "none")],
            ["AWS/SQS", "ApproximateAgeOfOldestMessage", "QueueName", coalesce(var.worker_queue_name, "none"), { yAxis = "right" }],
            ["AWS/SQS", "ApproximateNumberOfMessagesVisible", "QueueName", coalesce(var.worker_dlq_name, "none")],
          ]
        }
      },
    ] : w if local.worker_enabled]
  )
}

resource "aws_cloudwatch_dashboard" "this" {
  dashboard_name = var.name_prefix
  dashboard_body = jsonencode({ widgets = local.widgets })
}

output "dashboard_name" {
  value = aws_cloudwatch_dashboard.this.dashboard_name
}

output "alarm_names" {
  value = concat(
    [
      aws_cloudwatch_metric_alarm.errors.alarm_name,
      aws_cloudwatch_metric_alarm.api_latency.alarm_name,
      aws_cloudwatch_metric_alarm.query_memory.alarm_name,
      aws_cloudwatch_metric_alarm.neptune_cpu.alarm_name,
      aws_cloudwatch_metric_alarm.async_failures.alarm_name,
      aws_cloudwatch_metric_alarm.llm_budget.alarm_name,
    ],
  )
}

output "metric_namespace" {
  value = local.namespace
}
