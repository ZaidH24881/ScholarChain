# Neptune: one cluster with a single instance (provisioned db.t4g.medium by default, or
# db.serverless at minimum NCU), in the private data subnets, IAM database authentication on,
# storage encrypted with the AWS-managed key, not publicly accessible, audit logs exported with
# bounded retention, and the bulk-loader role (assumed by Neptune, read-only on the graph prefix).
#
# CPU credits (Phase 12 ruling Q2): the burstable classes cannot be pinned to "standard". Neptune
# configures its T3 class like EC2 unlimited mode, with no setting to change it
# (https://docs.aws.amazon.com/neptune/latest/userguide/manage-console-instances-t3.html), and
# aws_neptune_cluster_instance (hashicorp/aws 6.70.0) has no credit-specification argument. The
# CPU-credit charge is a documented cost risk (docs/cost-estimate.md). Stop the cluster when idle
# (README.md, "Stop Neptune when idle").
#
# The bulk-loader role stays ungated: it is attached to the cluster (iam_roles), Neptune assumes
# it only when a caller starts a bulk load, and it can only read the graph prefix.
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

variable "account_id" {
  type = string
}

variable "subnet_ids" {
  type = list(string)
}

variable "security_group_id" {
  type = string
}

variable "port" {
  type = number
}

variable "mode" {
  type = string
}

variable "instance_class" {
  type = string
}

variable "engine_version" {
  type = string
}

variable "parameter_group_family" {
  type = string
}

variable "serverless_min_ncu" {
  type = number
}

variable "serverless_max_ncu" {
  type = number
}

variable "backup_retention_days" {
  type = number
}

variable "deletion_protection" {
  type = bool
}

variable "skip_final_snapshot" {
  type = bool
}

variable "log_retention_days" {
  type = number
}

variable "graph_bucket_arn" {
  type = string
}

variable "graph_prefix" {
  type = string
}

locals {
  cluster_identifier = "${var.name_prefix}-graph"
  serverless         = var.mode == "serverless"
}

resource "aws_neptune_subnet_group" "this" {
  name       = "${var.name_prefix}-neptune"
  subnet_ids = var.subnet_ids

  tags = {
    Name = "${var.name_prefix}-neptune"
  }
}

resource "aws_neptune_cluster_parameter_group" "this" {
  name        = "${var.name_prefix}-neptune-cluster"
  family      = var.parameter_group_family
  description = "ScholarChain Neptune cluster parameters"

  parameter {
    name  = "neptune_enable_audit_log"
    value = "1"
  }
}

resource "aws_neptune_parameter_group" "this" {
  name        = "${var.name_prefix}-neptune-instance"
  family      = var.parameter_group_family
  description = "ScholarChain Neptune instance parameters"

  parameter {
    name  = "neptune_query_timeout"
    value = "120000"
  }
}

# Neptune creates /aws/neptune/<cluster>/audit on first export; creating it first bounds retention.
resource "aws_cloudwatch_log_group" "audit" {
  name              = "/aws/neptune/${local.cluster_identifier}/audit"
  retention_in_days = var.log_retention_days
}

# Bulk-loader role: Neptune assumes it to read the graph export (load CSVs and the staging copies
# under <graph prefix>neptune-staging/). Separate from every runtime role (P12-R6).
data "aws_iam_policy_document" "loader_trust" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["rds.amazonaws.com"]
    }
    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [var.account_id]
    }
  }
}

resource "aws_iam_role" "loader" {
  name               = "${var.name_prefix}-neptune-bulk-load"
  description        = "Assumed by Neptune to bulk-load graph CSVs from the graph prefix"
  assume_role_policy = data.aws_iam_policy_document.loader_trust.json
}

data "aws_iam_policy_document" "loader" {
  statement {
    sid       = "ReadGraphObjects"
    actions   = ["s3:GetObject"]
    resources = ["${var.graph_bucket_arn}/${var.graph_prefix}*"]
  }

  statement {
    sid       = "ListGraphPrefix"
    actions   = ["s3:ListBucket"]
    resources = [var.graph_bucket_arn]
    condition {
      test     = "StringLike"
      variable = "s3:prefix"
      values   = ["${var.graph_prefix}*"]
    }
  }
}

resource "aws_iam_role_policy" "loader" {
  name   = "read-graph-prefix"
  role   = aws_iam_role.loader.id
  policy = data.aws_iam_policy_document.loader.json
}

resource "aws_neptune_cluster" "this" {
  cluster_identifier                   = local.cluster_identifier
  engine                               = "neptune"
  engine_version                       = var.engine_version
  port                                 = var.port
  neptune_subnet_group_name            = aws_neptune_subnet_group.this.name
  vpc_security_group_ids               = [var.security_group_id]
  neptune_cluster_parameter_group_name = aws_neptune_cluster_parameter_group.this.name
  iam_database_authentication_enabled  = true
  storage_encrypted                    = true
  backup_retention_period              = var.backup_retention_days
  preferred_backup_window              = "07:00-08:00"
  copy_tags_to_snapshot                = true
  deletion_protection                  = var.deletion_protection
  skip_final_snapshot                  = var.skip_final_snapshot
  final_snapshot_identifier            = var.skip_final_snapshot ? null : "${local.cluster_identifier}-final"
  apply_immediately                    = true
  iam_roles                            = [aws_iam_role.loader.arn]
  enable_cloudwatch_logs_exports       = ["audit"]

  dynamic "serverless_v2_scaling_configuration" {
    for_each = local.serverless ? [1] : []
    content {
      min_capacity = var.serverless_min_ncu
      max_capacity = var.serverless_max_ncu
    }
  }

  tags = {
    Name = local.cluster_identifier
  }

  depends_on = [aws_cloudwatch_log_group.audit, aws_iam_role_policy.loader]
}

resource "aws_neptune_cluster_instance" "this" {
  identifier                   = "${local.cluster_identifier}-1"
  cluster_identifier           = aws_neptune_cluster.this.id
  engine                       = "neptune"
  instance_class               = local.serverless ? "db.serverless" : var.instance_class
  neptune_parameter_group_name = aws_neptune_parameter_group.this.name
  auto_minor_version_upgrade   = true
  apply_immediately            = true

  tags = {
    Name = "${local.cluster_identifier}-1"
  }
}

output "cluster_identifier" {
  value = aws_neptune_cluster.this.cluster_identifier
}

output "cluster_resource_id" {
  value = aws_neptune_cluster.this.cluster_resource_id
}

output "endpoint" {
  value = aws_neptune_cluster.this.endpoint
}

output "reader_endpoint" {
  value = aws_neptune_cluster.this.reader_endpoint
}

output "port" {
  value = aws_neptune_cluster.this.port
}

output "instance_identifier" {
  value = aws_neptune_cluster_instance.this.identifier
}

output "loader_role_arn" {
  value = aws_iam_role.loader.arn
}

output "audit_log_group_name" {
  value = aws_cloudwatch_log_group.audit.name
}
