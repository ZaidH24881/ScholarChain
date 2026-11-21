# Terraform and provider pins (Phase 12, work order 01; P12-R3).
#
# Terraform is pinned to the exact CLI used for fmt and validate in Phase 12. The hashicorp/aws
# provider is pinned to an exact release that ships the aws_s3vectors_* resources and is at least
# two weeks older than the Phase 12 work (the registry's latest on 2026-11-20 was 6.73.0; see
# docs/infra-design.md, "Pins"). The dependency lock file .terraform.lock.hcl is committed.
terraform {
  required_version = "= 1.17.2"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "= 6.70.0"
    }
  }
}
