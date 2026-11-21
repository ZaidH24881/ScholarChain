# EMR support resources. No cluster resource: the workflow state machine creates one transient
# cluster per run (P12-R4 f). This module holds the EMR service role, the EC2 instance role and
# profile, and the security configuration. The EMR-managed security groups are in the network
# module; the log and bootstrap locations are prefixes of the logs and artifacts buckets.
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

variable "bucket_arns" {
  description = "Data-lake bucket ARNs by area."
  type        = map(string)
}

variable "prefixes" {
  type = map(string)
}

variable "emr_log_prefix" {
  type = string
}

variable "emr_bootstrap_prefix" {
  type = string
}

variable "job_jar_prefix" {
  type = string
}

variable "pipeline_work_prefix" {
  type = string
}

# ---------------------------------------------------------------------------------------------
# EMR service role (assumed by EMR). AmazonEMRServicePolicy_v2 acts only on resources tagged
# for-use-with-amazon-emr-managed-policies = true: the VPC, the app subnets, and the EMR security
# groups (network module), and the cluster itself (RunJobFlow Tags in the workflow module; EMR
# propagates the tag to the instances, volumes, ENIs, and launch templates it creates).
# ---------------------------------------------------------------------------------------------

data "aws_iam_policy_document" "service_trust" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["elasticmapreduce.amazonaws.com"]
    }
    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [var.account_id]
    }
    condition {
      test     = "ArnLike"
      variable = "aws:SourceArn"
      values   = ["arn:${var.partition}:elasticmapreduce:${var.region}:${var.account_id}:*"]
    }
  }
}

resource "aws_iam_role" "service" {
  name               = "${var.name_prefix}-emr-service"
  description        = "EMR service role for the transient pipeline clusters"
  assume_role_policy = data.aws_iam_policy_document.service_trust.json
}

resource "aws_iam_role_policy_attachment" "service_managed" {
  role       = aws_iam_role.service.name
  policy_arn = "arn:${var.partition}:iam::aws:policy/service-role/AmazonEMRServicePolicy_v2"
}

data "aws_iam_policy_document" "service_pass_role" {
  statement {
    sid       = "PassInstanceRole"
    actions   = ["iam:PassRole"]
    resources = [aws_iam_role.instance.arn]
    condition {
      test     = "StringEquals"
      variable = "iam:PassedToService"
      values   = ["ec2.amazonaws.com"]
    }
  }
}

resource "aws_iam_role_policy" "service_pass_role" {
  name   = "pass-instance-role"
  role   = aws_iam_role.service.id
  policy = data.aws_iam_policy_document.service_pass_role.json
}

# ---------------------------------------------------------------------------------------------
# EC2 instance role (the cluster nodes): S3 only, scoped to the prefixes the jobs read and write.
# ---------------------------------------------------------------------------------------------

data "aws_iam_policy_document" "instance_trust" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ec2.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "instance" {
  name               = "${var.name_prefix}-emr-instance"
  description        = "EMR cluster node role: S3 access to the pipeline prefixes only"
  assume_role_policy = data.aws_iam_policy_document.instance_trust.json
}

locals {
  # Read-only inputs.
  read_paths = {
    raw_input     = { bucket = "raw", prefix = var.prefixes.raw }
    job_jars      = { bucket = "artifacts", prefix = var.job_jar_prefix }
    emr_bootstrap = { bucket = "artifacts", prefix = var.emr_bootstrap_prefix }
  }
  # Read and write outputs. The S3A committers delete their own temporary objects, so delete is
  # granted on these output prefixes only.
  write_paths = {
    curated          = { bucket = "curated", prefix = var.prefixes.curated }
    graph            = { bucket = "graph", prefix = var.prefixes.graph }
    rag              = { bucket = "rag", prefix = var.prefixes.rag }
    semantic_context = { bucket = "rag", prefix = var.prefixes.semantic_context }
    pipeline_work    = { bucket = "artifacts", prefix = var.pipeline_work_prefix }
  }
  list_paths = merge(local.read_paths, local.write_paths, {
    emr_logs = { bucket = "logs", prefix = var.emr_log_prefix }
  })
}

data "aws_iam_policy_document" "instance" {
  statement {
    sid       = "ReadInputs"
    actions   = ["s3:GetObject"]
    resources = [for p in values(local.read_paths) : "${var.bucket_arns[p.bucket]}/${p.prefix}*"]
  }

  statement {
    sid = "ReadWriteOutputs"
    actions = [
      "s3:GetObject",
      "s3:PutObject",
      "s3:DeleteObject",
      "s3:AbortMultipartUpload",
      "s3:ListMultipartUploadParts",
    ]
    resources = [for p in values(local.write_paths) : "${var.bucket_arns[p.bucket]}/${p.prefix}*"]
  }

  statement {
    sid       = "WriteEmrLogs"
    actions   = ["s3:PutObject"]
    resources = ["${var.bucket_arns["logs"]}/${var.emr_log_prefix}*"]
  }

  dynamic "statement" {
    for_each = local.list_paths
    content {
      sid       = "List${replace(title(replace(statement.key, "_", " ")), " ", "")}"
      actions   = ["s3:ListBucket", "s3:ListBucketMultipartUploads"]
      resources = [var.bucket_arns[statement.value.bucket]]
      condition {
        test     = "StringLike"
        variable = "s3:prefix"
        values   = ["${statement.value.prefix}*"]
      }
    }
  }

  statement {
    sid       = "BucketLocation"
    actions   = ["s3:GetBucketLocation"]
    resources = distinct([for p in values(local.list_paths) : var.bucket_arns[p.bucket]])
  }
}

resource "aws_iam_role_policy" "instance" {
  name   = "pipeline-s3"
  role   = aws_iam_role.instance.id
  policy = data.aws_iam_policy_document.instance.json
}

resource "aws_iam_instance_profile" "instance" {
  name = "${var.name_prefix}-emr-instance"
  role = aws_iam_role.instance.name
}

# ---------------------------------------------------------------------------------------------
# Security configuration: IMDSv2 only, hop limit 1. Data at rest in S3 uses the bucket default
# (SSE-S3); EMRFS encryption settings do not apply on emr-spark-8 (no EMRFS, S3A only).
# ---------------------------------------------------------------------------------------------

resource "aws_emr_security_configuration" "this" {
  name = "${var.name_prefix}-emr"

  configuration = jsonencode({
    EncryptionConfiguration = {
      EnableInTransitEncryption = false
      EnableAtRestEncryption    = false
    }
    InstanceMetadataServiceConfiguration = {
      MinimumInstanceMetadataServiceVersion = 2
      HttpPutResponseHopLimit               = 1
    }
  })
}

output "service_role_arn" {
  value = aws_iam_role.service.arn
}

output "service_role_name" {
  value = aws_iam_role.service.name
}

output "instance_role_arn" {
  value = aws_iam_role.instance.arn
}

output "instance_profile_name" {
  value = aws_iam_instance_profile.instance.name
}

output "instance_profile_arn" {
  value = aws_iam_instance_profile.instance.arn
}

output "security_configuration_name" {
  value = aws_emr_security_configuration.this.name
}
