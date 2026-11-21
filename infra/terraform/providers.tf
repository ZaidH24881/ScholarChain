# Provider configuration. No profile, no credentials, and no Region literal: the Region comes
# from var.region, whose validation admits only the account's home Region (P12-R2). Credentials
# come from the environment of the human who runs scripts/plan.sh (docs/spec/aws-account-setup.md).
provider "aws" {
  region = var.region

  # Optional account guard. Supplied on the command line by plan.sh, never in a tfvars file.
  allowed_account_ids = length(var.allowed_account_ids) > 0 ? var.allowed_account_ids : null

  default_tags {
    tags = local.required_tags
  }
}
