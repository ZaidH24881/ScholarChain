# Network: one VPC in two AZs. Public subnets hold only the NAT gateway(s). Private app subnets
# hold the Fargate tasks, the API Gateway VPC link, and the transient EMR clusters. They have a
# default route to NAT, which the query and worker tasks use (Anthropic, Voyage, and AWS APIs); the
# EMR security groups allow no CIDR egress, so EMR nodes cannot use it (P15-R19). Private data subnets
# hold Neptune and have no default route. Free gateway endpoints for S3 and DynamoDB; Terraform
# creates no interface endpoints (P12-R4 b), but EMR creates its own service interface endpoint here.
# Security groups are chained by role; Terraform defines no ingress from a CIDR range.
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

variable "region" {
  type = string
}

variable "vpc_cidr" {
  type = string
}

variable "az_suffixes" {
  type = list(string)
}

variable "nat_gateway_count" {
  type = number
}

variable "enable_flow_logs" {
  type = bool
}

variable "flow_log_destination_arn" {
  type = string
}

variable "container_port" {
  type = number
}

variable "neptune_port" {
  type = number
}

locals {
  azs          = [for s in var.az_suffixes : "${var.region}${s}"]
  public_cidrs = [for i, _ in local.azs : cidrsubnet(var.vpc_cidr, 8, i)]      # /24
  app_cidrs    = [for i, _ in local.azs : cidrsubnet(var.vpc_cidr, 4, 1 + i)]  # /20
  data_cidrs   = [for i, _ in local.azs : cidrsubnet(var.vpc_cidr, 6, 32 + i)] # /22
  emr_tag      = { "for-use-with-amazon-emr-managed-policies" = "true" }       # AmazonEMRServicePolicy_v2 condition
  anywhere_v4  = "0.0.0.0/0"
}

resource "aws_vpc" "this" {
  cidr_block           = var.vpc_cidr
  enable_dns_support   = true
  enable_dns_hostnames = true

  # EMR tag on the VPC: on emr-spark-8 (and EMR 8.x) private-subnet clusters, EMR creates the EMR
  # service interface endpoint in this VPC, and AmazonEMRServicePolicy_v2 allows
  # ec2:CreateVpcEndpoint and ec2:ModifyVpcEndpoint only when the VPC, subnet, and security group
  # carry the tag (statement CreateAndModifyEmrServiceVPCEndpoint, policy v6). The same tag lets the
  # policy create default EMR security groups in this VPC, which the pipeline never needs because
  # it always passes the three security groups below.
  # https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-clusters-in-a-vpc.html
  # https://docs.aws.amazon.com/aws-managed-policy/latest/reference/AmazonEMRServicePolicy_v2.html
  tags = merge(local.emr_tag, {
    Name = var.name_prefix
  })
}

# The default security group keeps no rules, so nothing can use it by accident.
resource "aws_default_security_group" "this" {
  vpc_id = aws_vpc.this.id

  tags = {
    Name = "${var.name_prefix}-default-unused"
  }
}

resource "aws_internet_gateway" "this" {
  vpc_id = aws_vpc.this.id

  tags = {
    Name = var.name_prefix
  }
}

resource "aws_subnet" "public" {
  count = length(local.azs)

  vpc_id                  = aws_vpc.this.id
  cidr_block              = local.public_cidrs[count.index]
  availability_zone       = local.azs[count.index]
  map_public_ip_on_launch = false

  tags = {
    Name = "${var.name_prefix}-public-${var.az_suffixes[count.index]}"
    Tier = "public"
  }
}

resource "aws_subnet" "app" {
  count = length(local.azs)

  vpc_id            = aws_vpc.this.id
  cidr_block        = local.app_cidrs[count.index]
  availability_zone = local.azs[count.index]

  tags = merge(local.emr_tag, {
    Name = "${var.name_prefix}-app-${var.az_suffixes[count.index]}"
    Tier = "app"
  })
}

resource "aws_subnet" "data" {
  count = length(local.azs)

  vpc_id            = aws_vpc.this.id
  cidr_block        = local.data_cidrs[count.index]
  availability_zone = local.azs[count.index]

  tags = {
    Name = "${var.name_prefix}-data-${var.az_suffixes[count.index]}"
    Tier = "data"
  }
}

resource "aws_eip" "nat" {
  count = var.nat_gateway_count

  domain = "vpc"

  tags = {
    Name = "${var.name_prefix}-nat-${var.az_suffixes[count.index]}"
  }
}

resource "aws_nat_gateway" "this" {
  count = var.nat_gateway_count

  allocation_id = aws_eip.nat[count.index].id
  subnet_id     = aws_subnet.public[count.index].id

  tags = {
    Name = "${var.name_prefix}-nat-${var.az_suffixes[count.index]}"
  }

  depends_on = [aws_internet_gateway.this]
}

resource "aws_route_table" "public" {
  vpc_id = aws_vpc.this.id

  route {
    cidr_block = local.anywhere_v4
    gateway_id = aws_internet_gateway.this.id
  }

  tags = {
    Name = "${var.name_prefix}-public"
  }
}

resource "aws_route_table_association" "public" {
  count = length(local.azs)

  subnet_id      = aws_subnet.public[count.index].id
  route_table_id = aws_route_table.public.id
}

# One app route table per AZ; with one NAT gateway both use it (single-AZ egress risk).
resource "aws_route_table" "app" {
  count = length(local.azs)

  vpc_id = aws_vpc.this.id

  route {
    cidr_block     = local.anywhere_v4
    nat_gateway_id = aws_nat_gateway.this[min(count.index, var.nat_gateway_count - 1)].id
  }

  tags = {
    Name = "${var.name_prefix}-app-${var.az_suffixes[count.index]}"
  }
}

resource "aws_route_table_association" "app" {
  count = length(local.azs)

  subnet_id      = aws_subnet.app[count.index].id
  route_table_id = aws_route_table.app[count.index].id
}

# Data subnets: no default route. Neptune initiates connections only to S3, for bulk loads, through
# the S3 gateway endpoint.
resource "aws_route_table" "data" {
  vpc_id = aws_vpc.this.id

  tags = {
    Name = "${var.name_prefix}-data"
  }
}

resource "aws_route_table_association" "data" {
  count = length(local.azs)

  subnet_id      = aws_subnet.data[count.index].id
  route_table_id = aws_route_table.data.id
}

resource "aws_vpc_endpoint" "gateway" {
  for_each = toset(["s3", "dynamodb"])

  vpc_id            = aws_vpc.this.id
  service_name      = "com.amazonaws.${var.region}.${each.key}"
  vpc_endpoint_type = "Gateway"
  route_table_ids   = concat(aws_route_table.app[*].id, [aws_route_table.data.id])

  tags = {
    Name = "${var.name_prefix}-${each.key}"
  }
}

resource "aws_flow_log" "this" {
  count = var.enable_flow_logs ? 1 : 0

  vpc_id                   = aws_vpc.this.id
  traffic_type             = "REJECT"
  log_destination_type     = "s3"
  log_destination          = var.flow_log_destination_arn
  max_aggregation_interval = 600

  tags = {
    Name = "${var.name_prefix}-reject"
  }
}

# ---------------------------------------------------------------------------------------------
# Security groups, chained by role:
#   API Gateway VPC link -> query service (container port) -> Neptune (8182)
#   worker service -> Neptune (8182)
#   EMR primary and core -> each other, the EMR endpoint (service-access, 443), and S3 (TCP);
#   EMR adds the inbound rules of primary and core.
# ---------------------------------------------------------------------------------------------

resource "aws_security_group" "vpc_link" {
  name        = "${var.name_prefix}-vpc-link"
  description = "API Gateway HTTP API VPC link: egress to the query service only"
  vpc_id      = aws_vpc.this.id

  tags = {
    Name = "${var.name_prefix}-vpc-link"
  }
}

resource "aws_security_group" "query" {
  name        = "${var.name_prefix}-query"
  description = "Query service tasks: ingress from the VPC link only"
  vpc_id      = aws_vpc.this.id

  tags = {
    Name = "${var.name_prefix}-query"
  }
}

resource "aws_security_group" "worker" {
  name        = "${var.name_prefix}-worker"
  description = "Worker and loader tasks: no ingress"
  vpc_id      = aws_vpc.this.id

  tags = {
    Name = "${var.name_prefix}-worker"
  }
}

resource "aws_security_group" "neptune" {
  name        = "${var.name_prefix}-neptune"
  description = "Neptune: ingress on the Neptune port from the query and worker tasks only"
  vpc_id      = aws_vpc.this.id

  tags = {
    Name = "${var.name_prefix}-neptune"
  }
}

resource "aws_vpc_security_group_egress_rule" "vpc_link_to_query" {
  security_group_id            = aws_security_group.vpc_link.id
  description                  = "To the query service container port"
  ip_protocol                  = "tcp"
  from_port                    = var.container_port
  to_port                      = var.container_port
  referenced_security_group_id = aws_security_group.query.id
}

resource "aws_vpc_security_group_ingress_rule" "query_from_vpc_link" {
  security_group_id            = aws_security_group.query.id
  description                  = "From the API Gateway VPC link"
  ip_protocol                  = "tcp"
  from_port                    = var.container_port
  to_port                      = var.container_port
  referenced_security_group_id = aws_security_group.vpc_link.id
}

resource "aws_vpc_security_group_egress_rule" "https_out" {
  for_each = {
    query  = aws_security_group.query.id
    worker = aws_security_group.worker.id
  }

  security_group_id = each.value
  description       = "HTTPS to AWS APIs (gateway endpoints and NAT) and the Anthropic and Voyage APIs (NAT)"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  cidr_ipv4         = local.anywhere_v4
}

resource "aws_vpc_security_group_egress_rule" "to_neptune" {
  for_each = {
    query  = aws_security_group.query.id
    worker = aws_security_group.worker.id
  }

  security_group_id            = each.value
  description                  = "To Neptune"
  ip_protocol                  = "tcp"
  from_port                    = var.neptune_port
  to_port                      = var.neptune_port
  referenced_security_group_id = aws_security_group.neptune.id
}

resource "aws_vpc_security_group_ingress_rule" "neptune_from" {
  for_each = {
    query  = aws_security_group.query.id
    worker = aws_security_group.worker.id
  }

  security_group_id            = aws_security_group.neptune.id
  description                  = "From the ${each.key} tasks"
  ip_protocol                  = "tcp"
  from_port                    = var.neptune_port
  to_port                      = var.neptune_port
  referenced_security_group_id = each.value
}

# Neptune bulk load (Phase 15): the cluster reads the CSVs from S3 through the gateway endpoint. The
# Neptune group had no egress rule at all (Terraform removes the default one), so the read would be
# dropped. Egress 443 to the S3 prefix list only; no other destination.
resource "aws_vpc_security_group_egress_rule" "neptune_to_s3" {
  security_group_id = aws_security_group.neptune.id
  description       = "Bulk load reads from S3 (gateway endpoint)"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  prefix_list_id    = aws_vpc_endpoint.gateway["s3"].prefix_list_id
}

# EMR-managed security groups: created without inline rules and tagged for AmazonEMRServicePolicy_v2.
# EMR adds the missing inbound rules at cluster creation, so Terraform ignores rule drift here; EMR
# does not add outbound rules to custom groups, so the rules after this resource do (P15-R19). The
# description stays as created: changing it would replace the groups.
resource "aws_security_group" "emr" {
  for_each = toset(["primary", "core", "service-access"])

  name                   = "${var.name_prefix}-emr-${each.key}"
  description            = "EMR-managed ${each.key} security group (rules maintained by EMR)"
  vpc_id                 = aws_vpc.this.id
  revoke_rules_on_delete = true

  tags = merge(local.emr_tag, {
    Name = "${var.name_prefix}-emr-${each.key}"
  })

  lifecycle {
    ignore_changes = [ingress, egress]
  }
}

# Minimum rules for emr-spark-8 in a private subnet. Every destination is a security group of this
# cluster or the S3 prefix list; there is no CIDR rule, so the nodes cannot reach the internet
# through NAT. The service-access group sits on the EMR interface endpoint, which never opens
# connections, so it has no egress (the 8443 and 9443 rules are for EMR 7.x and earlier only).
# All TCP to the S3 prefix list is AWS's documented minimum for the core group ("Editing outbound
# rules"); the primary group gets the same width by choice. The human may narrow either to 443.
# https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-man-sec-groups.html
# https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-spark800-release.html
locals {
  emr_egress = merge(
    {
      primary-to-core    = { from = "primary", to = "core", ports = null, why = "Cluster daemons (HDFS, YARN, shuffle; dynamic ports) to the core nodes" }
      core-to-primary    = { from = "core", to = "primary", ports = null, why = "Cluster daemons (HDFS, YARN, shuffle; dynamic ports) to the primary node" }
      core-to-core       = { from = "core", to = "core", ports = null, why = "HDFS replication and shuffle between core nodes" }
      primary-to-service = { from = "primary", to = "service-access", ports = [443, 443], why = "EMR cluster manager through the EMR interface endpoint" }
      core-to-service    = { from = "core", to = "service-access", ports = [443, 443], why = "EMR cluster manager through the EMR interface endpoint" }
    },
    {
      for g in ["primary", "core"] : "${g}-to-s3" => { from = g, to = null, ports = [0, 65535], why = "S3 data, logs, repositories (gateway endpoint); all TCP: AWS documented minimum for EMR core nodes, primary kept the same" }
    }
  )
}

resource "aws_vpc_security_group_egress_rule" "emr" {
  for_each = local.emr_egress

  security_group_id            = aws_security_group.emr[each.value.from].id
  description                  = each.value.why
  ip_protocol                  = each.value.ports == null ? "-1" : "tcp"
  from_port                    = try(each.value.ports[0], null)
  to_port                      = try(each.value.ports[1], null)
  referenced_security_group_id = each.value.to == null ? null : aws_security_group.emr[each.value.to].id
  prefix_list_id               = each.value.to == null ? aws_vpc_endpoint.gateway["s3"].prefix_list_id : null
}

# Inbound on the EMR interface endpoint. EMR documents the VPC CIDR as the source and may add that
# rule itself; a security-group source is narrower and never duplicates EMR's CIDR rule.
resource "aws_vpc_security_group_ingress_rule" "emr_service_from" {
  for_each = toset(["primary", "core"])

  security_group_id            = aws_security_group.emr["service-access"].id
  description                  = "EMR ${each.key} nodes to the cluster manager through the EMR interface endpoint"
  ip_protocol                  = "tcp"
  from_port                    = 443
  to_port                      = 443
  referenced_security_group_id = aws_security_group.emr[each.key].id
}

output "vpc_id" {
  value = aws_vpc.this.id
}

output "public_subnet_ids" {
  value = aws_subnet.public[*].id
}

output "app_subnet_ids" {
  value = aws_subnet.app[*].id
}

output "data_subnet_ids" {
  value = aws_subnet.data[*].id
}

output "security_group_ids" {
  value = {
    vpc_link           = aws_security_group.vpc_link.id
    query              = aws_security_group.query.id
    worker             = aws_security_group.worker.id
    neptune            = aws_security_group.neptune.id
    emr_primary        = aws_security_group.emr["primary"].id
    emr_core           = aws_security_group.emr["core"].id
    emr_service_access = aws_security_group.emr["service-access"].id
  }
}

output "nat_public_ips" {
  value = aws_eip.nat[*].public_ip
}
