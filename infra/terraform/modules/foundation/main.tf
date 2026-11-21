# Foundation: account facts, the optional budget, and the optional cost-allocation tags.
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

variable "enable_budget" {
  type = bool
}

variable "budget_limit_usd" {
  type = number
}

variable "budget_alert_emails" {
  type = list(string)
}

variable "budget_thresholds_percent" {
  type    = list(number)
  default = [50, 75, 90]
}

variable "enable_cost_allocation_tags" {
  type = bool
}

variable "cost_allocation_tag_keys" {
  type    = list(string)
  default = ["Project", "Environment", "CostCenter"]
}

data "aws_caller_identity" "current" {}

data "aws_partition" "current" {}

# Optional monthly cost budget (P12-R4 i). Default off: the account's own 24 USD spend limit
# already alerts at 50/75/90%.
resource "aws_budgets_budget" "monthly" {
  count = var.enable_budget ? 1 : 0

  name         = "${var.name_prefix}-monthly"
  budget_type  = "COST"
  limit_amount = format("%.2f", var.budget_limit_usd)
  limit_unit   = "USD"
  time_unit    = "MONTHLY"

  dynamic "notification" {
    for_each = toset(var.budget_thresholds_percent)
    content {
      comparison_operator        = "GREATER_THAN"
      threshold                  = notification.value
      threshold_type             = "PERCENTAGE"
      notification_type          = "ACTUAL"
      subscriber_email_addresses = var.budget_alert_emails
    }
  }

  lifecycle {
    precondition {
      condition     = length(var.budget_alert_emails) > 0
      error_message = "enable_budget needs at least one budget_alert_emails recipient (pass it on the command line)."
    }
  }
}

# Optional cost-allocation tag activation. Human action; possibly unavailable in this account
# (advanced features not activated, docs/spec/aws-account-setup.md).
resource "aws_ce_cost_allocation_tag" "this" {
  for_each = var.enable_cost_allocation_tags ? toset(var.cost_allocation_tag_keys) : toset([])

  tag_key = each.value
  status  = "Active"
}

output "account_id" {
  value = data.aws_caller_identity.current.account_id
}

output "partition" {
  value = data.aws_partition.current.partition
}
