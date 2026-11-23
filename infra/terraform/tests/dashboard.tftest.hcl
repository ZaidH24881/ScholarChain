# Offline shape test of the CloudWatch dashboard body (human ruling F1, Phase 14 work order 25).
#
# Run by scripts/check.sh (gate terraform-dashboard-test) as
#   terraform -chdir=infra/terraform test -filter=tests/dashboard.tftest.hcl
# The AWS provider is mocked, every run is a plan against the module alone, and terraform test
# keeps its own in-memory state, so there is no AWS call, no credential, and no read or write of
# the working state. The rendered body is checked against the dashboard body structure
# (https://docs.aws.amazon.com/AmazonCloudWatch/latest/monitoring/CloudWatch-Dashboard-Body-Structure.html):
#   - every metric widget has a region and a metrics array of arrays;
#   - each metrics entry is either [ {expression, ...} ] or
#     [ Namespace, MetricName, DimName, DimValue, ..., optional trailing options object ]
#     (strings only, an even number of dimension strings, at most one object and only last);
#   - period, where set, is a multiple of 60; view and stat, where set, are valid values.

mock_provider "aws" {}

variables {
  name_prefix                = "scholarchain-test"
  region                     = "us-east-2"
  query_log_group_name       = "/scholarchain/test/ecs/query"
  api_id                     = "testapi"
  ecs_cluster_name           = "scholarchain-test"
  query_service_name         = "scholarchain-test-query"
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
            (length(m) == 1 && can(tostring(m[0].expression))) ||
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
    error_message = "A metric widget has no region, or a metrics entry is not an array of [Namespace, MetricName, DimName, DimValue, ..., optional options object] or [{expression}]."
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

  assert {
    condition = length([
      for w in jsondecode(aws_cloudwatch_dashboard.this.dashboard_body).widgets : w
      if w.type == "metric" && anytrue([for m in try(w.properties.metrics, []) : try(m[1] == "LiveTaskCount", false)])
    ]) == 1
    error_message = "The dashboard must show the ECS live (running) task count."
  }

  assert {
    condition = anytrue([
      for w in jsondecode(aws_cloudwatch_dashboard.this.dashboard_body).widgets :
      w.type == "metric" && anytrue([for m in try(w.properties.metrics, []) : can(regex("AWS/NATGateway", try(m[0].expression, "")))])
    ])
    error_message = "The dashboard must show NAT gateway metrics."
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
            (length(m) == 1 && can(tostring(m[0].expression))) ||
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
    error_message = "A metric widget has no region, or a metrics entry is not an array of [Namespace, MetricName, DimName, DimValue, ..., optional options object] or [{expression}]."
  }
}
