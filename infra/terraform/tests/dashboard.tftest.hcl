# Offline shape test of the CloudWatch dashboard body (human ruling F1, Phase 14 work order 25;
# extended in Phase 15 work order 03, carry-forward P14-F-1 to F-3).
#
# Run by scripts/check.sh (gate 10b dashboard-shape) as
#   terraform -chdir=infra/terraform test -filter=tests/dashboard.tftest.hcl
# The AWS provider is mocked, every run is a plan against the module alone, and terraform test
# keeps its own in-memory state, so there is no AWS call, no credential, and no read or write of
# the working state. The rendered body is checked against the dashboard body structure
# (https://docs.aws.amazon.com/AmazonCloudWatch/latest/monitoring/CloudWatch-Dashboard-Body-Structure.html):
#   - every metric widget has a region and a metrics array of arrays;
#   - each metrics entry is either [ {expression, id, ...} ] (both strings) or
#     [ Namespace, MetricName, DimName, DimValue, ..., optional trailing options object ]
#     (strings only, an even number of dimension strings, at most one object and only last);
#   - period, where set, is a multiple of 60; view and stat, where set, are valid values;
#   - every alarm widget has a title and 1 to 100 alarm ARNs.
# Both runs (without and with the worker) check the same shape and the same required content.

mock_provider "aws" {
  # The alarm widget lists alarm ARNs, which are computed; known here so the body is known.
  mock_resource "aws_cloudwatch_metric_alarm" {
    override_during = plan
    defaults = {
      arn = "arn:aws:cloudwatch:us-east-2:000000000000:alarm:placeholder"
    }
  }
}

variables {
  name_prefix                = "scholarchain-test"
  region                     = "us-east-2"
  query_log_group_name       = "/scholarchain/test/ecs/query"
  api_id                     = "testapi"
  ecs_cluster_name           = "scholarchain-test"
  query_service_name         = "scholarchain-test-query"
  graph_service_name         = "scholarchain-test-graph"
  evidence_service_name      = "scholarchain-test-evidence"
  query_min_count            = 1
  reader_min_count           = 1
  graph_route_resource       = "/v1/graph/{proxy+}"
  evidence_route_resource    = "/v1/evidence/{proxy+}"
  explain_route_resource     = "/v1/explain/{proxy+}"
  graph_latency_threshold_ms = 2000
  scaling_alarm_arns         = ["arn:aws:cloudwatch:us-east-2:000000000000:alarm:TargetTracking-placeholder"]
  worker_service_name        = null
  neptune_cluster_identifier = "scholarchain-test-graph"
  table_names = {
    "artifact-registry" = "scholarchain-test-artifact-registry"
    "service-jobs"      = "scholarchain-test-service-jobs"
    "idempotency-keys"  = "scholarchain-test-idempotency-keys"
    "query-records"     = "scholarchain-test-query-records"
  }
  state_machine_arn = "arn:aws:states:us-east-2:000000000000:stateMachine:scholarchain-test"
  worker_queue_name = null
  worker_dlq_name   = null
}

run "dashboard_shape_without_worker" {
  command = plan

  module {
    source = "./modules/observability"
  }

  assert {
    condition = alltrue([
      for w in jsondecode(aws_cloudwatch_dashboard.this.dashboard_body).widgets : (
        can(tostring(w.properties.region)) &&
        alltrue([
          for m in try(w.properties.metrics, [null]) :
          try(can(m[0]) && (
            (length(m) == 1 && can(tostring(m[0].expression)) && can(regex("^[a-z][A-Za-z0-9_]*$", m[0].id))) ||
            (
              alltrue([for i in range(can(tostring(m[length(m) - 1])) ? length(m) : length(m) - 1) : can(tostring(m[i]))]) &&
              (can(tostring(m[length(m) - 1])) ? length(m) : length(m) - 1) >= 2 &&
              (can(tostring(m[length(m) - 1])) ? length(m) : length(m) - 1) % 2 == 0 &&
              (can(tostring(m[length(m) - 1])) || can(keys(m[length(m) - 1])))
            )
          ), false)
        ])
      ) if w.type == "metric"
    ])
    error_message = "A metric widget has no region, or a metrics entry is not an array of [Namespace, MetricName, DimName, DimValue, ..., optional options object] or [{expression, id}]."
  }

  assert {
    condition = alltrue([
      for w in jsondecode(aws_cloudwatch_dashboard.this.dashboard_body).widgets : (
        (!can(w.properties.period) || try(w.properties.period % 60 == 0 && w.properties.period >= 60, false)) &&
        (!can(w.properties.view) || contains(["timeSeries", "singleValue", "gauge", "bar", "pie", "table"], try(w.properties.view, ""))) &&
        (!can(w.properties.stat) || can(regex("^(SampleCount|Average|Sum|Minimum|Maximum|p[0-9]{1,2}(\\.[0-9]+)?)$", w.properties.stat)))
      ) if w.type == "metric"
    ])
    error_message = "A metric widget has an invalid period, view, or stat."
  }

  # Running tasks (SampleCount), CPU, and memory of all three services, one series per service.
  assert {
    condition = alltrue([
      for want in [["CPUUtilization", "SampleCount"], ["CPUUtilization", "Average"], ["MemoryUtilization", "Average"], ["LiveTaskCount", "Maximum"]] :
      anytrue([
        for w in jsondecode(aws_cloudwatch_dashboard.this.dashboard_body).widgets :
        w.type == "metric" && try(w.properties.stat == want[0 + 1], false) &&
        length(setsubtract(
          ["scholarchain-test-query", "scholarchain-test-graph", "scholarchain-test-evidence"],
          [for m in try(w.properties.metrics, []) : try(m[5], "") if try(m[1] == want[0], false)]
        )) == 0
      ])
    ])
    error_message = "The dashboard must show running tasks (SampleCount), CPU, memory, and live tasks for the query, graph, and evidence services."
  }

  # p50 and p95 latency, and 5xx, of the reader routes.
  assert {
    condition = alltrue([
      for r in ["/v1/graph/{proxy+}", "/v1/evidence/{proxy+}", "/v1/explain/{proxy+}"] : (
        alltrue([for p in ["p50", "p95"] : anytrue([
          for w in jsondecode(aws_cloudwatch_dashboard.this.dashboard_body).widgets :
          w.type == "metric" && anytrue([for m in try(w.properties.metrics, []) : try(m[1] == "Latency" && m[7] == r && m[10].stat == p, false)])
        ])]) &&
        anytrue([
          for w in jsondecode(aws_cloudwatch_dashboard.this.dashboard_body).widgets :
          w.type == "metric" && anytrue([for m in try(w.properties.metrics, []) : try(m[1] == "5xx" && m[7] == r, false)])
        ])
      )
    ])
    error_message = "The dashboard must show p50 and p95 latency and 5xx of the graph, evidence, and explain routes."
  }

  assert {
    condition = anytrue([
      for w in jsondecode(aws_cloudwatch_dashboard.this.dashboard_body).widgets : (
        w.type == "alarm" && can(tostring(w.properties.title)) &&
        length(try(w.properties.alarms, [])) >= 1 && length(try(w.properties.alarms, [])) <= 100 &&
        alltrue([for a in try(w.properties.alarms, []) : can(regex("^arn:aws:cloudwatch:", a))]) &&
        contains(try(w.properties.alarms, []), "arn:aws:cloudwatch:us-east-2:000000000000:alarm:TargetTracking-placeholder")
      )
    ])
    error_message = "The dashboard must have an alarm widget with the autoscaling alarms."
  }

  assert {
    condition = anytrue([
      for w in jsondecode(aws_cloudwatch_dashboard.this.dashboard_body).widgets :
      w.type == "metric" && anytrue([for m in try(w.properties.metrics, []) : can(regex("AWS/NATGateway", try(m[0].expression, "")))])
    ])
    error_message = "The dashboard must show NAT gateway metrics."
  }

  # At most 10 authored alarms; running-task alarms breach on missing data.
  assert {
    condition = length(output.alarm_names) == 10 && length(toset(output.alarm_names)) == 10 && alltrue([
      for a in aws_cloudwatch_metric_alarm.running_tasks :
      a.statistic == "SampleCount" && a.treat_missing_data == "breaching" && a.threshold == 1 && a.comparison_operator == "LessThanThreshold"
    ])
    error_message = "Expected 10 alarms, with running-task alarms on SampleCount below 1 and missing data breaching."
  }

  assert {
    condition     = aws_cloudwatch_metric_alarm.graph_latency.extended_statistic == "p95" && aws_cloudwatch_metric_alarm.graph_latency.dimensions["Resource"] == "/v1/graph/{proxy+}"
    error_message = "The graph latency alarm must be p95 of the graph route."
  }
}

run "dashboard_shape_with_worker" {
  command = plan

  module {
    source = "./modules/observability"
  }

  variables {
    worker_service_name = "scholarchain-test-worker"
    worker_queue_name   = "scholarchain-test-work"
    worker_dlq_name     = "scholarchain-test-work-dlq"
  }

  assert {
    condition = alltrue([
      for w in jsondecode(aws_cloudwatch_dashboard.this.dashboard_body).widgets : (
        can(tostring(w.properties.region)) &&
        alltrue([
          for m in try(w.properties.metrics, [null]) :
          try(can(m[0]) && (
            (length(m) == 1 && can(tostring(m[0].expression)) && can(regex("^[a-z][A-Za-z0-9_]*$", m[0].id))) ||
            (
              alltrue([for i in range(can(tostring(m[length(m) - 1])) ? length(m) : length(m) - 1) : can(tostring(m[i]))]) &&
              (can(tostring(m[length(m) - 1])) ? length(m) : length(m) - 1) >= 2 &&
              (can(tostring(m[length(m) - 1])) ? length(m) : length(m) - 1) % 2 == 0 &&
              (can(tostring(m[length(m) - 1])) || can(keys(m[length(m) - 1])))
            )
          ), false)
        ])
      ) if w.type == "metric"
    ])
    error_message = "A metric widget has no region, or a metrics entry is not an array of [Namespace, MetricName, DimName, DimValue, ..., optional options object] or [{expression, id}]."
  }

  assert {
    condition = alltrue([
      for w in jsondecode(aws_cloudwatch_dashboard.this.dashboard_body).widgets : (
        (!can(w.properties.period) || try(w.properties.period % 60 == 0 && w.properties.period >= 60, false)) &&
        (!can(w.properties.stat) || can(regex("^(SampleCount|Average|Sum|Minimum|Maximum|p[0-9]{1,2}(\\.[0-9]+)?)$", w.properties.stat)))
      ) if w.type == "metric"
    ])
    error_message = "A metric widget has an invalid period or stat."
  }

  # The worker adds its queue widget and its live-task series.
  assert {
    condition = (
      anytrue([
        for w in jsondecode(aws_cloudwatch_dashboard.this.dashboard_body).widgets :
        w.type == "metric" && anytrue([for m in try(w.properties.metrics, []) : try(m[0] == "AWS/SQS" && m[3] == "scholarchain-test-work-dlq", false)])
      ]) &&
      anytrue([
        for w in jsondecode(aws_cloudwatch_dashboard.this.dashboard_body).widgets :
        w.type == "metric" && anytrue([for m in try(w.properties.metrics, []) : try(m[1] == "LiveTaskCount" && m[5] == "scholarchain-test-worker", false)])
      ])
    )
    error_message = "With the worker, the dashboard must show the DLQ and the worker's live tasks."
  }
}
