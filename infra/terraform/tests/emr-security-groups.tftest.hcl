# Offline test of the EMR security-group rules (P15-R19, Phase 15 work order 35).
#
#   terraform -chdir=infra/terraform test -filter=tests/emr-security-groups.tftest.hcl
# The AWS provider is mocked and the run is a plan against the network module alone, so there is no
# AWS call, no credential, and no read or write of the working state. It covers two resources,
# aws_vpc_security_group_egress_rule.emr and aws_vpc_security_group_ingress_rule.emr_service_from:
# their instances are compared as sorted lists, so removing, changing, adding, or repeating a rule in
# either one fails. It does not see any other resource (a test cannot list resources by type), so a
# new rule resource that targets an EMR group would pass; review covers that. It does not see the
# inbound rules that EMR adds. That EMR accepts these rules is not tested here; only a cluster run
# can show it.

mock_provider "aws" {}

# Different prefix-list IDs, so a rule that uses the DynamoDB endpoint instead of S3 fails.
override_resource {
  target          = aws_vpc_endpoint.gateway["s3"]
  override_during = plan
  values          = { prefix_list_id = "pl-s3" }
}

override_resource {
  target          = aws_vpc_endpoint.gateway["dynamodb"]
  override_during = plan
  values          = { prefix_list_id = "pl-dynamodb" }
}

override_resource {
  target          = aws_security_group.emr["primary"]
  override_during = plan
  values          = { id = "sg-primary" }
}

override_resource {
  target          = aws_security_group.emr["core"]
  override_during = plan
  values          = { id = "sg-core" }
}

override_resource {
  target          = aws_security_group.emr["service-access"]
  override_during = plan
  values          = { id = "sg-service" }
}

variables {
  name_prefix              = "scholarchain-test"
  region                   = "us-east-2"
  vpc_cidr                 = "10.20.0.0/16"
  az_suffixes              = ["a", "b"]
  nat_gateway_count        = 1
  enable_flow_logs         = false
  flow_log_destination_arn = "arn:aws:s3:::scholarchain-test/flow"
  container_port           = 8080
  neptune_port             = 8182
}

run "emr_rules_are_exactly_the_documented_minimum" {
  command = plan

  module {
    source = "./modules/network"
  }

  # 1. One rule per documented destination, no more.
  assert {
    condition = sort([
      for r in aws_vpc_security_group_egress_rule.emr : join(" ", [
        r.security_group_id, r.ip_protocol, coalesce(r.from_port, -1), coalesce(r.to_port, -1),
        coalesce(r.referenced_security_group_id, r.prefix_list_id)
      ])
      ]) == sort([
      "sg-primary -1 -1 -1 sg-core",
      "sg-primary tcp 443 443 sg-service",
      "sg-primary tcp 0 65535 pl-s3",
      "sg-core -1 -1 -1 sg-primary",
      "sg-core -1 -1 -1 sg-core",
      "sg-core tcp 443 443 sg-service",
      "sg-core tcp 0 65535 pl-s3",
    ])
    error_message = "EMR egress rules differ from the minimum set. Got: ${join("; ", sort([for r in aws_vpc_security_group_egress_rule.emr : join(" ", [r.security_group_id, r.ip_protocol, coalesce(r.from_port, -1), coalesce(r.to_port, -1), try(coalesce(r.referenced_security_group_id, r.prefix_list_id), "none")])]))}"
  }

  # 2. The EMR interface endpoint admits both node groups on 443.
  assert {
    condition = sort([
      for r in aws_vpc_security_group_ingress_rule.emr_service_from :
      join(" ", [r.security_group_id, r.ip_protocol, r.from_port, r.to_port, r.referenced_security_group_id])
      ]) == sort([
      "sg-service tcp 443 443 sg-primary",
      "sg-service tcp 443 443 sg-core",
    ])
    error_message = "The service-access group must admit TCP 443 from exactly the EMR primary and core groups. Got: ${join("; ", sort([for r in aws_vpc_security_group_ingress_rule.emr_service_from : join(" ", [r.security_group_id, r.ip_protocol, r.from_port, r.to_port, r.referenced_security_group_id])]))}"
  }

  # 3. No CIDR source or destination, and a reason on every rule.
  assert {
    condition = alltrue([
      for r in concat(values(aws_vpc_security_group_egress_rule.emr), values(aws_vpc_security_group_ingress_rule.emr_service_from)) :
      r.cidr_ipv4 == null && r.cidr_ipv6 == null && length(r.description) > 0
    ])
    error_message = "The EMR rules must have no CIDR and must have a description."
  }
}
