# S3 Vectors: one vector bucket and the five contract indexes (core s3-vectors.indexes), float32,
# dimension 1024, the contract distance metric, SSE-S3 (AES256), and the six non-filterable
# metadata keys of storage VectorMetadata.NonFilterableKeys (S3Vectors.scala lines 284-291), which
# storage VectorIndexSpecs.verify checks against the live index. Index properties are immutable
# after creation (S6), so a change to any of them replaces the index.
terraform {
  required_providers {
    aws = {
      source = "hashicorp/aws"
    }
  }
}

variable "vector_bucket_name" {
  type = string
}

variable "indexes" {
  type = map(string)
}

variable "dimension" {
  type = number
}

variable "distance_metric" {
  type = string
}

variable "account_id" {
  type = string
}

variable "force_destroy" {
  type = bool
}

locals {
  non_filterable_keys = ["metadataVersion", "vectorKey", "contentHash", "textRef", "evidenceRef", "sidecarHash"]
}

resource "aws_s3vectors_vector_bucket" "this" {
  vector_bucket_name = var.vector_bucket_name
  force_destroy      = var.force_destroy

  encryption_configuration {
    sse_type = "AES256"
  }

  tags = {
    Name = var.vector_bucket_name
  }
}

resource "aws_s3vectors_index" "this" {
  for_each = var.indexes

  vector_bucket_name = aws_s3vectors_vector_bucket.this.vector_bucket_name
  index_name         = each.value
  data_type          = "float32"
  dimension          = var.dimension
  distance_metric    = var.distance_metric

  encryption_configuration {
    sse_type = "AES256"
  }

  metadata_configuration {
    non_filterable_metadata_keys = local.non_filterable_keys
  }

  tags = {
    Name        = each.value
    IndexConfig = each.key
  }
}

# Access policy: deny every principal outside this account. Access inside the account is granted
# only by the identity policies of the query (read) and worker (load) task roles.
data "aws_iam_policy_document" "bucket" {
  statement {
    sid     = "DenyOutsideAccount"
    effect  = "Deny"
    actions = ["s3vectors:*"]
    resources = [
      aws_s3vectors_vector_bucket.this.vector_bucket_arn,
      "${aws_s3vectors_vector_bucket.this.vector_bucket_arn}/*",
    ]
    principals {
      type        = "*"
      identifiers = ["*"]
    }
    condition {
      test     = "StringNotEquals"
      variable = "aws:PrincipalAccount"
      values   = [var.account_id]
    }
  }
}

resource "aws_s3vectors_vector_bucket_policy" "this" {
  vector_bucket_arn = aws_s3vectors_vector_bucket.this.vector_bucket_arn
  policy            = data.aws_iam_policy_document.bucket.json
}

output "vector_bucket_name" {
  value = aws_s3vectors_vector_bucket.this.vector_bucket_name
}

output "vector_bucket_arn" {
  value = aws_s3vectors_vector_bucket.this.vector_bucket_arn
}

output "index_arns" {
  value = { for k, ix in aws_s3vectors_index.this : k => ix.index_arn }
}

output "index_names" {
  value = { for k, ix in aws_s3vectors_index.this : k => ix.index_name }
}
