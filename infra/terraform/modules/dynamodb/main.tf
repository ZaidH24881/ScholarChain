# DynamoDB: every table and index of the storage contract, on demand with a throughput ceiling,
# AWS-owned encryption keys (P12-R4 a), TTL where the contract names a TTL attribute, PITR per
# environment. Physical names: table_prefix + logical name; GSIs: index_prefix + logical name.
# Sources (file and line) are listed per table in docs/infra-design.md.
terraform {
  required_providers {
    aws = {
      source = "hashicorp/aws"
    }
  }
}

variable "table_prefix" {
  type = string
}

variable "index_prefix" {
  type = string
}

variable "pitr_enabled" {
  type = bool
}

variable "deletion_protection" {
  type = bool
}

variable "max_read_request_units" {
  type = number
}

variable "max_write_request_units" {
  type = number
}

locals {
  # Rank indexes (modules/storage Ranking.scala RankIndexes): partition windowKey (S), sort the
  # rank attribute (S), projection INCLUDE recordJson, recordHash, loadRunId.
  rank_projection = ["recordJson", "recordHash", "loadRunId"]
  metric_rank_indexes = {
    "rank-publication-count"              = "rankPublicationCount"
    "rank-distinct-coauthor-count"        = "rankDistinctCoauthorCount"
    "rank-total-coauthor-occurrences"     = "rankTotalCoauthorOccurrences"
    "rank-average-coauthors-per-paper"    = "rankAverageCoauthorsPerPaper"
    "rank-maximum-coauthors-on-one-paper" = "rankMaximumCoauthorsOnOnePaper"
    "rank-weighted-degree"                = "rankWeightedDegree"
    "rank-coreness"                       = "rankCoreness"
  }

  tables = {
    # Runtime tables (storage RuntimeTables.scala RuntimeTableSpecs).
    "run-ledger" = {
      hash = "runId", hash_type = "S", range = null, range_type = null, ttl = null, gsis = {}
    }
    "entity-link-cache" = {
      hash = "lookupKey", hash_type = "S", range = "linkKey", range_type = "S", ttl = "expiresAt"
      gsis = {
        "entity-link-by-target" = {
          hash       = "targetId", hash_type = "S", range = "lookupKey", range_type = "S"
          projection = "INCLUDE", non_key = ["decision", "policyVersion", "expiresAt", "recordJson", "recordHash"]
        }
      }
    }
    "query-session" = {
      hash = "sessionId", hash_type = "S", range = "queryId", range_type = "S", ttl = "expiresAt", gsis = {}
    }
    "evidence-bundle" = {
      hash = "queryId", hash_type = "S", range = "bundleId", range_type = "S", ttl = null, gsis = {}
    }
    "artifact-registry" = {
      hash = "artifactId", hash_type = "S", range = "entryKey", range_type = "S", ttl = null, gsis = {}
    }

    # Request-state tables (storage-contract.md section 3, Phase 11 ruling 5).
    "service-jobs" = {
      hash = "jobId", hash_type = "S", range = null, range_type = null, ttl = "expiresAt", gsis = {}
    }
    "idempotency-keys" = {
      hash = "idempotencyKey", hash_type = "S", range = null, range_type = null, ttl = "expiresAt", gsis = {}
    }
    "query-records" = {
      hash = "jobId", hash_type = "S", range = null, range_type = null, ttl = "expiresAt"
      gsis = {
        "by-query" = {
          hash       = "queryId", hash_type = "S", range = "finishedAt", range_type = "S"
          projection = "ALL", non_key = []
        }
      }
    }

    # Analytics tables of the Spark DYNAMODB manifest (spark Export.scala lines 527-606; storage
    # RuntimeReads.scala AnalyticsTables). Window-scoped tables use the derived windowKey sort key.
    "coauthor-edges" = {
      hash = "edgeId", hash_type = "S", range = null, range_type = null, ttl = null, gsis = {}
    }
    "researcher-metrics" = {
      hash = "researcherId", hash_type = "S", range = "windowKey", range_type = "S", ttl = null
      gsis = {
        for ix, attr in local.metric_rank_indexes : ix => {
          hash       = "windowKey", hash_type = "S", range = attr, range_type = "S"
          projection = "INCLUDE", non_key = local.rank_projection
        }
      }
    }
    "components" = {
      hash = "componentId", hash_type = "S", range = "windowKey", range_type = "S", ttl = null, gsis = {}
    }
    "communities" = {
      hash = "communityId", hash_type = "S", range = "windowKey", range_type = "S", ttl = null, gsis = {}
    }
    "community-membership" = {
      hash = "researcherId", hash_type = "S", range = "windowKey", range_type = "S", ttl = null, gsis = {}
    }
    "researcher-bridges" = {
      hash = "researcherId", hash_type = "S", range = "windowKey", range_type = "S", ttl = null
      gsis = {
        "rank-bridge-score" = {
          hash       = "windowKey", hash_type = "S", range = "rankParticipationCoefficient", range_type = "S"
          projection = "INCLUDE", non_key = local.rank_projection
        }
      }
    }
    "path-results" = {
      hash = "pathResultId", hash_type = "S", range = null, range_type = null, ttl = null, gsis = {}
    }
    "path-hops" = {
      hash = "pathResultId", hash_type = "S", range = "hopIndex", range_type = "N", ttl = null, gsis = {}
    }
  }

  # Every key attribute of a table and its GSIs, de-duplicated by name.
  attributes = {
    for t, spec in local.tables : t => merge(
      { (spec.hash) = spec.hash_type },
      spec.range == null ? {} : { (spec.range) = spec.range_type },
      merge([for g in values(spec.gsis) : merge(
        { (g.hash) = g.hash_type },
        g.range == null ? {} : { (g.range) = g.range_type }
      )]...)
    )
  }
}

resource "aws_dynamodb_table" "this" {
  for_each = local.tables

  name                        = "${var.table_prefix}${each.key}"
  billing_mode                = "PAY_PER_REQUEST"
  hash_key                    = each.value.hash
  range_key                   = each.value.range
  deletion_protection_enabled = var.deletion_protection

  on_demand_throughput {
    max_read_request_units  = var.max_read_request_units
    max_write_request_units = var.max_write_request_units
  }

  dynamic "attribute" {
    for_each = local.attributes[each.key]
    content {
      name = attribute.key
      type = attribute.value
    }
  }

  dynamic "ttl" {
    for_each = each.value.ttl == null ? [] : [each.value.ttl]
    content {
      attribute_name = ttl.value
      enabled        = true
    }
  }

  dynamic "global_secondary_index" {
    for_each = each.value.gsis
    content {
      name               = "${var.index_prefix}${global_secondary_index.key}"
      projection_type    = global_secondary_index.value.projection
      non_key_attributes = global_secondary_index.value.projection == "INCLUDE" ? global_secondary_index.value.non_key : null

      key_schema {
        attribute_name = global_secondary_index.value.hash
        key_type       = "HASH"
      }

      key_schema {
        attribute_name = global_secondary_index.value.range
        key_type       = "RANGE"
      }
    }
  }

  point_in_time_recovery {
    enabled = var.pitr_enabled
  }

  tags = {
    Name         = "${var.table_prefix}${each.key}"
    LogicalTable = each.key
  }
}

output "table_names" {
  value = { for k, t in aws_dynamodb_table.this : k => t.name }
}

output "table_arns" {
  value = { for k, t in aws_dynamodb_table.this : k => t.arn }
}

output "index_names" {
  value = { for k, spec in local.tables : k => [for g in keys(spec.gsis) : "${var.index_prefix}${g}"] }
}

# Logical table groups for IAM.
output "request_state_tables" {
  value = ["service-jobs", "idempotency-keys", "query-records"]
}

output "analytics_tables" {
  value = ["coauthor-edges", "researcher-metrics", "components", "communities", "community-membership", "researcher-bridges", "path-results", "path-hops"]
}

output "runtime_tables" {
  value = ["run-ledger", "entity-link-cache", "query-session", "evidence-bundle", "artifact-registry"]
}
