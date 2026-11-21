# Data lake: one bucket per storage area (raw, curated, graph, rag, reports, logs) plus the
# infrastructure artifacts bucket (job jars, EMR bootstrap, pipeline staging). Every bucket:
# bucket-owner-enforced ownership, all public access blocked, SSE-S3 (AWS-managed keys, P12-R4 a),
# TLS-only bucket policy, abort of incomplete multipart uploads, server access logs to the logs
# bucket. Glue is not used: no module reads a Glue catalog.
terraform {
  required_providers {
    aws = {
      source = "hashicorp/aws"
    }
  }
}

variable "bucket_prefix" {
  type = string
}

variable "account_id" {
  type = string
}

variable "partition" {
  type = string
}

variable "force_destroy" {
  type = bool
}

variable "log_object_expiry_days" {
  type     = number
  nullable = true
}

variable "report_object_expiry_days" {
  type     = number
  nullable = true
}

variable "noncurrent_version_expiry_days" {
  type = number
}

locals {
  # versioned: keep prior object versions (raw inputs and derived outputs are write-once by
  # contract; versioning guards against an accidental overwrite or delete).
  # expiry_days: lifecycle expiry of current objects (logs and reports only, P12-R5).
  buckets = {
    raw       = { versioned = true, expiry_days = null }
    curated   = { versioned = true, expiry_days = null }
    graph     = { versioned = true, expiry_days = null }
    rag       = { versioned = true, expiry_days = null }
    artifacts = { versioned = true, expiry_days = null }
    reports   = { versioned = false, expiry_days = var.report_object_expiry_days }
    logs      = { versioned = false, expiry_days = var.log_object_expiry_days }
  }
  versioned        = { for k, v in local.buckets : k => v if v.versioned }
  access_logged    = { for k, v in local.buckets : k => v if k != "logs" }
  access_log_root  = "s3-access/"
  flow_log_root    = "vpc-flow-logs/"
  bucket_arn_glob  = "arn:${var.partition}:s3:::${var.bucket_prefix}-*"
  logs_bucket_name = "${var.bucket_prefix}-logs"
}

resource "aws_s3_bucket" "this" {
  for_each = local.buckets

  bucket        = "${var.bucket_prefix}-${each.key}"
  force_destroy = var.force_destroy

  tags = {
    Name        = "${var.bucket_prefix}-${each.key}"
    StorageArea = each.key
  }
}

resource "aws_s3_bucket_ownership_controls" "this" {
  for_each = local.buckets

  bucket = aws_s3_bucket.this[each.key].id
  rule {
    object_ownership = "BucketOwnerEnforced"
  }
}

resource "aws_s3_bucket_public_access_block" "this" {
  for_each = local.buckets

  bucket                  = aws_s3_bucket.this[each.key].id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_server_side_encryption_configuration" "this" {
  for_each = local.buckets

  bucket = aws_s3_bucket.this[each.key].id
  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }
}

resource "aws_s3_bucket_versioning" "this" {
  for_each = local.versioned

  bucket = aws_s3_bucket.this[each.key].id
  versioning_configuration {
    status = "Enabled"
  }
}

resource "aws_s3_bucket_lifecycle_configuration" "this" {
  for_each = local.buckets

  bucket = aws_s3_bucket.this[each.key].id

  rule {
    id     = "abort-incomplete-multipart-uploads"
    status = "Enabled"
    filter {}
    abort_incomplete_multipart_upload {
      days_after_initiation = 1
    }
  }

  dynamic "rule" {
    for_each = each.value.versioned ? [1] : []
    content {
      id     = "expire-noncurrent-versions"
      status = "Enabled"
      filter {}
      noncurrent_version_expiration {
        noncurrent_days = var.noncurrent_version_expiry_days
      }
    }
  }

  dynamic "rule" {
    for_each = each.value.expiry_days == null ? [] : [each.value.expiry_days]
    content {
      id     = "expire-objects"
      status = "Enabled"
      filter {}
      expiration {
        days = rule.value
      }
    }
  }

  depends_on = [aws_s3_bucket_versioning.this]
}

resource "aws_s3_bucket_logging" "this" {
  for_each = local.access_logged

  bucket        = aws_s3_bucket.this[each.key].id
  target_bucket = aws_s3_bucket.this["logs"].id
  target_prefix = "${local.access_log_root}${each.key}/"
}

data "aws_iam_policy_document" "bucket" {
  for_each = local.buckets

  statement {
    sid     = "DenyInsecureTransport"
    effect  = "Deny"
    actions = ["s3:*"]
    resources = [
      aws_s3_bucket.this[each.key].arn,
      "${aws_s3_bucket.this[each.key].arn}/*",
    ]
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

  dynamic "statement" {
    for_each = each.key == "logs" ? [1] : []
    content {
      sid       = "AllowS3ServerAccessLogs"
      effect    = "Allow"
      actions   = ["s3:PutObject"]
      resources = ["${aws_s3_bucket.this[each.key].arn}/${local.access_log_root}*"]
      principals {
        type        = "Service"
        identifiers = ["logging.s3.amazonaws.com"]
      }
      condition {
        test     = "StringEquals"
        variable = "aws:SourceAccount"
        values   = [var.account_id]
      }
      condition {
        test     = "ArnLike"
        variable = "aws:SourceArn"
        values   = [local.bucket_arn_glob]
      }
    }
  }

  dynamic "statement" {
    for_each = each.key == "logs" ? [1] : []
    content {
      sid       = "AllowVpcFlowLogDelivery"
      effect    = "Allow"
      actions   = ["s3:PutObject"]
      resources = ["${aws_s3_bucket.this[each.key].arn}/${local.flow_log_root}AWSLogs/${var.account_id}/*"]
      principals {
        type        = "Service"
        identifiers = ["delivery.logs.amazonaws.com"]
      }
      condition {
        test     = "StringEquals"
        variable = "aws:SourceAccount"
        values   = [var.account_id]
      }
    }
  }

  dynamic "statement" {
    for_each = each.key == "logs" ? [1] : []
    content {
      sid       = "AllowVpcFlowLogAclCheck"
      effect    = "Allow"
      actions   = ["s3:GetBucketAcl"]
      resources = [aws_s3_bucket.this[each.key].arn]
      principals {
        type        = "Service"
        identifiers = ["delivery.logs.amazonaws.com"]
      }
      condition {
        test     = "StringEquals"
        variable = "aws:SourceAccount"
        values   = [var.account_id]
      }
    }
  }
}

resource "aws_s3_bucket_policy" "this" {
  for_each = local.buckets

  bucket = aws_s3_bucket.this[each.key].id
  policy = data.aws_iam_policy_document.bucket[each.key].json

  depends_on = [aws_s3_bucket_public_access_block.this, aws_s3_bucket_ownership_controls.this]
}

output "bucket_names" {
  value = { for k, b in aws_s3_bucket.this : k => b.bucket }
}

output "bucket_arns" {
  value = { for k, b in aws_s3_bucket.this : k => b.arn }
}

output "logs_bucket_name" {
  value = local.logs_bucket_name
}

output "flow_log_destination_arn" {
  value = "${aws_s3_bucket.this["logs"].arn}/${local.flow_log_root}"
}
