# Workflow and messaging: the bounded EMR pipeline state machine and, when its name is supplied,
# the worker SQS queue with its dead-letter queue. EventBridge: no rule is defined (nothing
# schedules or reacts to events); Step Functions creates its own managed rules for the EMR .sync
# integrations.
#
# The state machine creates one transient on-demand cluster per execution (Spark, plus Hadoop on
# the emr-7.x fallback), runs the 1..max_steps steps of the execution input one at a time, and
# terminates the cluster at the end and on every failure path (Phase 12 ruling Q1(b)):
#
#   CountSteps -> CheckInput --(bad input)--> RejectInput (Fail; no cluster exists)
#     -> CheckSteps (Map: each step has a string Name and HadoopJarStep.Jar) --(bad step)-->
#        RejectInput
#     -> CreateCluster (request-response: the ClusterId is known as soon as RunJobFlow returns)
#          --(error)--> CreateClusterFailed (Fail; RunJobFlow returned no cluster)
#     -> RunWithDeadline (Parallel):
#          branch "steps":    RunSteps (Map, one addStep.sync at a time; steps queue while the
#                             cluster is STARTING) -> StepsDone (Fail "StepsComplete", the
#                             success signal that ends the Parallel early)
#          branch "deadline": WaitForDeadline (Wait: execution timeout minus the termination
#                             allowance) -> DeadlineExceeded (Fail "DeadlineExceeded")
#          Catch "StepsComplete" -> TerminateCluster -> Succeeded
#          Catch States.ALL (step failure, step timeout, cluster start failure, deadline)
#                -> TerminateAfterFailure -> PipelineFailed (Fail)
#     Both terminate tasks retry (bounded) and, if termination still fails, end in
#     TerminateFailed (Fail); idle auto-termination (<= 900 s) is then the backstop.
#
# The deadline branch makes the execution budget a catchable error, so the cluster is terminated
# by the state machine before the execution-level TimeoutSeconds (a backstop that no Catch can
# see) fires. Paths the state machine cannot catch: a human StopExecution and the backstop
# timeout; on those, idle auto-termination ends the cluster after the running step. A missing or
# non-array "steps" makes CountSteps fail with States.Runtime, but before any cluster exists.
#
# IAM for the CreateCluster request (B08-6 check, human-rulings-04 item 1): the Service
# Authorization Reference lists elasticmapreduce:RunJobFlow, elasticmapreduce:AddTags, and
# iam:PassRole as the actions of the RunJobFlow operation
# (https://docs.aws.amazon.com/service-authorization/latest/reference/list_emr.html). The EMR
# auto-termination guide also asks for PutAutoTerminationPolicy before auto-termination policies
# can be applied (https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-auto-termination-policy.html),
# so it is granted (statement SetAutoTerminationPolicy): resource cluster/* in this account and
# region, without a tag condition since Phase 14 ruling D6 (whether EMR checks a resource tag on
# this action before the launch tags exist is undocumented). PutManagedScalingPolicy is not granted: neither the reference nor the managed scaling
# guide says RunJobFlow with a ManagedScalingPolicy needs it. If the Phase 14 smoke run shows
# otherwise, RunJobFlow fails with AccessDenied before a cluster exists (CreateClusterFailed).
#
# Retries (bounded): only the two terminate tasks retry (TerminateJobFlows is idempotent).
# CreateCluster does not retry: RunJobFlow is not idempotent, and a retry after a lost response
# would start a second, untracked cluster. AddStep does not retry: steps write write-once outputs,
# so a re-run is not safe; the step failure ends the run and terminates the cluster.
#
# Failure logging: execution logging at level ERROR to the pipeline log group (failed states and
# the failed execution, without execution input or output).
#
# Execution input:
#   { "runLabel": "<a-z0-9- label>",
#     "steps": [ { "Name": "...", "HadoopJarStep": { "Jar": "command-runner.jar", "Args": [...] } } ] }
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

variable "partition" {
  type = string
}

variable "region" {
  type = string
}

variable "account_id" {
  type = string
}

variable "state_machine_name" {
  type = string
}

variable "log_group_name" {
  type = string
}

variable "log_retention_days" {
  type = number
}

variable "release_label" {
  type = string
}

variable "applications" {
  type = list(string)
}

variable "primary_instance_type" {
  type = string
}

variable "core_instance_type" {
  type = string
}

variable "core_instance_count" {
  type = number
}

variable "max_instances" {
  type = number
}

variable "idle_timeout_seconds" {
  type = number
}

variable "step_timeout_seconds" {
  type = number
}

variable "max_steps" {
  type = number
}

variable "execution_timeout_seconds" {
  type = number
}

variable "subnet_id" {
  type = string
}

variable "emr_primary_sg_id" {
  type = string
}

variable "emr_core_sg_id" {
  type = string
}

variable "emr_service_access_sg_id" {
  type = string
}

variable "emr_service_role_arn" {
  type = string
}

variable "emr_service_role_name" {
  type = string
}

variable "emr_instance_role_arn" {
  type = string
}

variable "emr_instance_profile_name" {
  type = string
}

variable "security_configuration_name" {
  type = string
}

variable "log_uri" {
  type = string
}

variable "tags" {
  type = map(string)
}

variable "worker_queue_name" {
  type     = string
  nullable = true
}

variable "worker_dlq_name" {
  type     = string
  nullable = true
}

locals {
  worker_enabled = var.worker_queue_name != null

  # AmazonEMRServicePolicy_v2 (the EMR service role) acts only on resources tagged
  # for-use-with-amazon-emr-managed-policies = true; the tag must be passed at RunJobFlow, and EMR
  # propagates it to the instances, volumes, ENIs, and launch templates it creates
  # (https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-managed-iam-policies.html).
  emr_managed_policy_tag_key = "for-use-with-amazon-emr-managed-policies"
  cluster_tag_map            = merge(var.tags, { (local.emr_managed_policy_tag_key) = "true" })
  cluster_tags               = [for k, v in local.cluster_tag_map : { Key = k, Value = v }]

  # Time kept back from the execution budget for TerminateAfterFailure and its retries.
  termination_allowance_seconds = 600
  deadline_seconds              = var.execution_timeout_seconds - local.termination_allowance_seconds

  # Bounded retry of the idempotent terminate tasks: 3 retries, 30 s, 60 s, 120 s.
  terminate_retry = [{
    ErrorEquals     = ["States.ALL"]
    IntervalSeconds = 30
    MaxAttempts     = 3
    BackoffRate     = 2
  }]
  terminate_catch = [{
    ErrorEquals = ["States.ALL"]
    ResultPath  = "$.terminateError"
    Next        = "TerminateFailed"
  }]

  definition = {
    Comment        = "ScholarChain bounded EMR pipeline: transient cluster, sequential steps, terminate at end and on failure"
    TimeoutSeconds = var.execution_timeout_seconds
    StartAt        = "CountSteps"
    States = {
      CountSteps = {
        Type       = "Pass"
        Parameters = { "count.$" = "States.ArrayLength($.steps)" }
        ResultPath = "$.check"
        Next       = "CheckInput"
      }
      CheckInput = {
        Type = "Choice"
        Choices = [{
          And = [
            { Variable = "$.runLabel", IsPresent = true },
            { Variable = "$.runLabel", IsString = true },
            { Variable = "$.check.count", NumericGreaterThanEquals = 1 },
            { Variable = "$.check.count", NumericLessThanEquals = var.max_steps },
          ]
          Next = "CheckSteps"
        }]
        Default = "RejectInput"
      }
      # B08-6: every step item must have a string Name and an object HadoopJarStep with a string
      # Jar before any cluster exists. AddStep resolves "$.Step.Name" and "$.Step.HadoopJarStep"
      # as paths; a missing one is a States.Runtime error, which no Catch (States.ALL included)
      # sees, so it would leave the cluster to idle termination. And evaluates its rules in order,
      # so IsString runs only after IsPresent matched (state-choice.html, Choice Rules).
      CheckSteps = {
        Type           = "Map"
        ItemsPath      = "$.steps"
        MaxConcurrency = 1
        ItemProcessor = {
          ProcessorConfig = { Mode = "INLINE" }
          StartAt         = "CheckStep"
          States = {
            CheckStep = {
              Type = "Choice"
              Choices = [{
                And = [
                  { Variable = "$.Name", IsPresent = true },
                  { Variable = "$.Name", IsString = true },
                  { Variable = "$.HadoopJarStep", IsPresent = true },
                  { Variable = "$.HadoopJarStep.Jar", IsPresent = true },
                  { Variable = "$.HadoopJarStep.Jar", IsString = true },
                ]
                Next = "StepOk"
              }]
              Default = "BadStep"
            }
            StepOk = {
              Type = "Succeed"
            }
            BadStep = {
              Type  = "Fail"
              Error = "InvalidStep"
              Cause = "Every step needs a string Name and a HadoopJarStep object with a string Jar"
            }
          }
        }
        ResultPath = null
        Catch = [{
          ErrorEquals = ["States.ALL"]
          ResultPath  = "$.error"
          Next        = "RejectInput"
        }]
        Next = "CreateCluster"
      }
      RejectInput = {
        Type  = "Fail"
        Error = "InvalidInput"
        Cause = "The input needs a string runLabel and 1 to ${var.max_steps} steps, each with a string Name and a HadoopJarStep with a string Jar"
      }
      CreateCluster = {
        Type     = "Task"
        Resource = "arn:${var.partition}:states:::elasticmapreduce:createCluster"
        Parameters = {
          "Name.$"              = "States.Format('${var.name_prefix}-{}', $.runLabel)"
          ReleaseLabel          = var.release_label
          Applications          = [for a in var.applications : { Name = a }]
          ServiceRole           = var.emr_service_role_name
          JobFlowRole           = var.emr_instance_profile_name
          SecurityConfiguration = var.security_configuration_name
          LogUri                = var.log_uri
          VisibleToAllUsers     = true
          AutoTerminationPolicy = { IdleTimeout = var.idle_timeout_seconds }
          ManagedScalingPolicy = {
            ComputeLimits = {
              UnitType                     = "Instances"
              MinimumCapacityUnits         = 1 + var.core_instance_count
              MaximumCapacityUnits         = var.max_instances
              MaximumOnDemandCapacityUnits = var.max_instances
              MaximumCoreCapacityUnits     = var.max_instances
            }
          }
          Instances = {
            KeepJobFlowAliveWhenNoSteps   = true
            TerminationProtected          = false
            Ec2SubnetId                   = var.subnet_id
            EmrManagedMasterSecurityGroup = var.emr_primary_sg_id
            EmrManagedSlaveSecurityGroup  = var.emr_core_sg_id
            ServiceAccessSecurityGroup    = var.emr_service_access_sg_id
            InstanceGroups = [
              { Name = "primary", InstanceRole = "MASTER", Market = "ON_DEMAND", InstanceType = var.primary_instance_type, InstanceCount = 1 },
              { Name = "core", InstanceRole = "CORE", Market = "ON_DEMAND", InstanceType = var.core_instance_type, InstanceCount = var.core_instance_count },
            ]
          }
          Tags = local.cluster_tags
        }
        ResultSelector = { "ClusterId.$" = "$.ClusterId" }
        ResultPath     = "$.cluster"
        Catch = [{
          ErrorEquals = ["States.ALL"]
          ResultPath  = "$.error"
          Next        = "CreateClusterFailed"
        }]
        Next = "RunWithDeadline"
      }
      CreateClusterFailed = {
        Type  = "Fail"
        Error = "CreateClusterFailed"
        Cause = "RunJobFlow failed and returned no cluster ID, so no cluster is known to this execution; any cluster started by a lost response has no steps and ends by idle auto-termination"
      }
      RunWithDeadline = {
        Type = "Parallel"
        Branches = [
          {
            StartAt = "RunSteps"
            States = {
              RunSteps = {
                Type           = "Map"
                ItemsPath      = "$.steps"
                MaxConcurrency = 1
                ItemSelector = {
                  "ClusterId.$" = "$.cluster.ClusterId"
                  "Step.$"      = "$$.Map.Item.Value"
                }
                ItemProcessor = {
                  ProcessorConfig = { Mode = "INLINE" }
                  StartAt         = "AddStep"
                  States = {
                    AddStep = {
                      Type           = "Task"
                      Resource       = "arn:${var.partition}:states:::elasticmapreduce:addStep.sync"
                      TimeoutSeconds = var.step_timeout_seconds
                      Parameters = {
                        "ClusterId.$" = "$.ClusterId"
                        Step = {
                          "Name.$"          = "$.Step.Name"
                          ActionOnFailure   = "CONTINUE"
                          "HadoopJarStep.$" = "$.Step.HadoopJarStep"
                        }
                      }
                      # The DescribeStep result is not needed; dropping it keeps the Map output
                      # (and the Parallel output) far below the payload quota.
                      ResultPath = null
                      End        = true
                    }
                  }
                }
                ResultPath = null
                Next       = "StepsDone"
              }
              StepsDone = {
                Type  = "Fail"
                Error = "StepsComplete"
                Cause = "Every step succeeded (success signal that ends the deadline branch)"
              }
            }
          },
          {
            StartAt = "WaitForDeadline"
            States = {
              WaitForDeadline = {
                Type    = "Wait"
                Seconds = local.deadline_seconds
                Next    = "DeadlineExceeded"
              }
              DeadlineExceeded = {
                Type  = "Fail"
                Error = "DeadlineExceeded"
                Cause = "The steps did not finish within the execution budget"
              }
            }
          },
        ]
        ResultPath = null
        Catch = [
          {
            ErrorEquals = ["StepsComplete"]
            ResultPath  = null
            Next        = "TerminateCluster"
          },
          # States.ALL does not catch States.DataLimitExceeded; it must be named explicitly
          # (concepts-error-handling.html, Error names).
          {
            ErrorEquals = ["States.DataLimitExceeded"]
            ResultPath  = null
            Next        = "TerminateAfterFailure"
          },
          {
            ErrorEquals = ["States.ALL"]
            ResultPath  = "$.error"
            Next        = "TerminateAfterFailure"
          },
        ]
        Next = "TerminateCluster"
      }
      TerminateCluster = {
        Type       = "Task"
        Resource   = "arn:${var.partition}:states:::elasticmapreduce:terminateCluster.sync"
        Parameters = { "ClusterId.$" = "$.cluster.ClusterId" }
        ResultPath = null
        Retry      = local.terminate_retry
        Catch      = local.terminate_catch
        Next       = "Succeeded"
      }
      Succeeded = {
        Type = "Succeed"
      }
      TerminateAfterFailure = {
        Type       = "Task"
        Resource   = "arn:${var.partition}:states:::elasticmapreduce:terminateCluster.sync"
        Parameters = { "ClusterId.$" = "$.cluster.ClusterId" }
        ResultPath = null
        Retry      = local.terminate_retry
        Catch      = local.terminate_catch
        Next       = "PipelineFailed"
      }
      PipelineFailed = {
        Type  = "Fail"
        Error = "PipelineFailed"
        Cause = "An EMR step failed or timed out, the cluster did not start, or the execution budget ran out; the cluster was terminated"
      }
      TerminateFailed = {
        Type  = "Fail"
        Error = "TerminateFailed"
        Cause = "terminateCluster failed after 3 retries; the cluster ends by idle auto-termination, and the human must check it in the EMR console"
      }
    }
  }

  cluster_arn_glob = "arn:${var.partition}:elasticmapreduce:${var.region}:${var.account_id}:cluster/*"
}

resource "aws_cloudwatch_log_group" "pipeline" {
  name              = var.log_group_name
  retention_in_days = var.log_retention_days
}

data "aws_iam_policy_document" "states_trust" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["states.amazonaws.com"]
    }
    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [var.account_id]
    }
  }
}

resource "aws_iam_role" "states" {
  name               = "${var.name_prefix}-emr-pipeline-states"
  description        = "Step Functions: create, drive, and terminate the transient pipeline cluster"
  assume_role_policy = data.aws_iam_policy_document.states_trust.json
}

data "aws_iam_policy_document" "states" {
  statement {
    sid       = "CreateTaggedCluster"
    actions   = ["elasticmapreduce:RunJobFlow"]
    resources = ["*"] # AWS: RunJobFlow has no resource ARN before the cluster exists
    # Both conditions match the Tags that CreateCluster sends (local.cluster_tags).
    condition {
      test     = "StringEquals"
      variable = "aws:RequestTag/Project"
      values   = [var.tags["Project"]]
    }
    condition {
      test     = "StringEquals"
      variable = "aws:RequestTag/${local.emr_managed_policy_tag_key}"
      values   = [local.cluster_tag_map[local.emr_managed_policy_tag_key]]
    }
  }

  statement {
    sid       = "TagNewCluster"
    actions   = ["elasticmapreduce:AddTags"]
    resources = [local.cluster_arn_glob]
    condition {
      test     = "StringEquals"
      variable = "aws:RequestTag/Project"
      values   = [var.tags["Project"]]
    }
  }

  statement {
    sid = "DriveOwnClusters"
    actions = [
      "elasticmapreduce:DescribeCluster",
      "elasticmapreduce:TerminateJobFlows",
      "elasticmapreduce:SetTerminationProtection",
      "elasticmapreduce:AddJobFlowSteps",
      "elasticmapreduce:DescribeStep",
      "elasticmapreduce:CancelSteps",
      "elasticmapreduce:ListSteps",
    ]
    resources = [local.cluster_arn_glob]
    condition {
      test     = "StringEquals"
      variable = "elasticmapreduce:ResourceTag/Project"
      values   = [var.tags["Project"]]
    }
  }

  # human-rulings-04 item 1. The Service Authorization Reference lists resource type cluster* and
  # the condition keys aws:ResourceTag/${TagKey} and elasticmapreduce:ResourceTag/${TagKey} for
  # PutAutoTerminationPolicy (https://docs.aws.amazon.com/service-authorization/latest/reference/list_emr.html);
  # Phase 14 ruling D6: no tag condition. No document says whether EMR evaluates a resource-tag
  # condition on this action before or after the RunJobFlow tags are attached, so the condition
  # could deny the auto-termination policy at launch. The statement stays scoped to this account
  # and Region's clusters (local.cluster_arn_glob) and to this one action (docs/iam-review.md, s. 7).
  statement {
    sid       = "SetAutoTerminationPolicy"
    actions   = ["elasticmapreduce:PutAutoTerminationPolicy"]
    resources = [local.cluster_arn_glob]
  }

  statement {
    sid       = "PassClusterRoles"
    actions   = ["iam:PassRole"]
    resources = [var.emr_service_role_arn, var.emr_instance_role_arn]
    condition {
      test     = "StringEquals"
      variable = "iam:PassedToService"
      values   = ["elasticmapreduce.amazonaws.com", "ec2.amazonaws.com"]
    }
  }

  # Managed rules of the two .sync integrations in use (addStep.sync, terminateCluster.sync);
  # createCluster is request-response, so its RunJobFlow rule is not needed.
  statement {
    sid     = "SyncIntegrationRules"
    actions = ["events:PutTargets", "events:PutRule", "events:DescribeRule"]
    resources = [
      "arn:${var.partition}:events:${var.region}:${var.account_id}:rule/StepFunctionsGetEventForEMRAddJobFlowStepsRule",
      "arn:${var.partition}:events:${var.region}:${var.account_id}:rule/StepFunctionsGetEventForEMRTerminateJobFlowsRule",
    ]
  }

  statement {
    sid = "ExecutionLogDelivery"
    actions = [
      "logs:CreateLogDelivery",
      "logs:GetLogDelivery",
      "logs:UpdateLogDelivery",
      "logs:DeleteLogDelivery",
      "logs:ListLogDeliveries",
      "logs:PutResourcePolicy",
      "logs:DescribeResourcePolicies",
      "logs:DescribeLogGroups",
    ]
    resources = ["*"] # AWS: CloudWatch Logs vended-log delivery actions have no resource-level permissions
  }
}

resource "aws_iam_role_policy" "states" {
  name   = "emr-pipeline"
  role   = aws_iam_role.states.id
  policy = data.aws_iam_policy_document.states.json
}

resource "aws_sfn_state_machine" "pipeline" {
  name       = var.state_machine_name
  role_arn   = aws_iam_role.states.arn
  type       = "STANDARD"
  definition = jsonencode(local.definition)

  # ERROR: every failed state and failed execution is logged (the Fail states above carry an
  # explicit error and cause). Execution data is not logged (step arguments hold S3 paths and run
  # labels only, but nothing in them is needed for triage).
  logging_configuration {
    log_destination        = "${aws_cloudwatch_log_group.pipeline.arn}:*"
    include_execution_data = false
    level                  = "ERROR"
  }

  depends_on = [aws_iam_role_policy.states]
}

# ---------------------------------------------------------------------------------------------
# Worker queue (only when the contract supplies the names; see worker_queue_name).
# ---------------------------------------------------------------------------------------------

resource "aws_sqs_queue" "worker_dlq" {
  count = local.worker_enabled ? 1 : 0

  name                      = var.worker_dlq_name
  message_retention_seconds = 1209600
  sqs_managed_sse_enabled   = true
}

resource "aws_sqs_queue" "worker" {
  count = local.worker_enabled ? 1 : 0

  name                       = var.worker_queue_name
  visibility_timeout_seconds = 900
  message_retention_seconds  = 345600
  receive_wait_time_seconds  = 20
  sqs_managed_sse_enabled    = true

  redrive_policy = jsonencode({
    deadLetterTargetArn = aws_sqs_queue.worker_dlq[0].arn
    maxReceiveCount     = 3
  })
}

data "aws_iam_policy_document" "queue_tls" {
  for_each = local.worker_enabled ? { worker = aws_sqs_queue.worker[0].arn, dlq = aws_sqs_queue.worker_dlq[0].arn } : {}

  statement {
    sid       = "DenyInsecureTransport"
    effect    = "Deny"
    actions   = ["sqs:*"]
    resources = [each.value]
    principals {
      type        = "*"
      identifiers = ["*"]
    }
    condition {
      test     = "Bool"
      variable = "aws:SecureTransport"
      values   = ["false"]
    }
  }
}

resource "aws_sqs_queue_policy" "this" {
  for_each = data.aws_iam_policy_document.queue_tls

  queue_url = each.key == "worker" ? aws_sqs_queue.worker[0].id : aws_sqs_queue.worker_dlq[0].id
  policy    = each.value.json
}

output "state_machine_arn" {
  value = aws_sfn_state_machine.pipeline.arn
}

output "state_machine_name" {
  value = aws_sfn_state_machine.pipeline.name
}

output "states_role_arn" {
  value = aws_iam_role.states.arn
}

output "worker_queue_url" {
  value = local.worker_enabled ? aws_sqs_queue.worker[0].id : null
}

output "worker_queue_name" {
  value = local.worker_enabled ? aws_sqs_queue.worker[0].name : null
}

output "worker_dlq_name" {
  value = local.worker_enabled ? aws_sqs_queue.worker_dlq[0].name : null
}
