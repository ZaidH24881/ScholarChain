# Work order 35 report: infra-engineer (saved by the orchestrator; condensed)

STATUS: BLOCKED-ON (review, full check). New tests/emr-security-groups.tftest.hcl; modified modules/network/main.tf and docs/infra-design.md. No AWS call, plan, apply, script, sbt or docker; no refusal. `terraform init -backend=false` was needed for the new test file.

Two defects: (1) primary and core groups had no egress (the observed failure); (2) the endpoint (service-access) group had no 443 ingress in Terraform (whether EMR added one is unknown).

Documented by AWS: emr-man-sec-groups (EMR adds missing inbound rules, not the minimum outbound ones; core minimum egress is all TCP to the S3 prefix list, all traffic to core and primary, 443 to service-access; primary 443 to service-access on emr-spark-8; service-access needs inbound 443); emr-spark800-release and emr-clusters-in-a-vpc (EMR uses endpoint service aws.api.<region>.emr-service-cell01 in our VPC, so vpce-0546ed2ed603baaf0 is that endpoint; 8443/9443 not required); vpc-security-groups (DNS, DHCP, IMDS, NTP not filtered).
Inferred: primary to core all traffic; no primary-to-primary; no service-access egress; 443 is enough for S3; a security-group source satisfies the endpoint ingress.
Drift: separate rule resources, `ignore_changes = [ingress, egress]`; EMR-added rules are not removed. InvalidPermission.Duplicate is possible only if one of the 9 rules already exists. Do not change a group description (replaces it).
Destinations: S3 via the gateway endpoint (prefix list); EMR via the EMR interface endpoint; KMS, STS, CloudWatch, SSM, SQS, EC2 not used by the nodes as configured; no NAT rule and no 0.0.0.0/0 rule.

9 rules, all module.network: aws_vpc_security_group_egress_rule.emr[primary-to-core, primary-to-service, primary-to-s3, core-to-primary, core-to-core, core-to-service, core-to-s3]; aws_vpc_security_group_ingress_rule.emr_service_from[primary, core].
Tests: 3 offline files, 4 runs passed after restore; each rule removed alone failed (exit 1); fmt and validate pass; trivy: 2 pre-existing AWS-0104, none on new rules. Not yet a gate in scripts/check.sh.

Predicted plan: **cycle 2 add=12 change=3 destroy=3** (3/3/3 plus 9); cycle 3 add=3 change=3 destroy=3. Change may be 4 or 5 only if the extras are the dashboard and/or API stage in place. IAM none, stateful none. SG part: exactly 9 created; nothing on aws_security_group.*; no cidr_ipv4 or cidr_ipv6.

Risks: 443-only to S3 is narrower than AWS's documented all TCP (see WO 35b); system-bucket permissions of the node role unconfirmed; primary-only check in EMR's error message; emr-7 fallback would need 8443/9443; only a cluster run confirms the fix.

Human, read-only, before the cycle 2 plan:
`aws ec2 describe-security-group-rules --profile scholarchain --region us-east-2 --filters Name=group-id,Values=sg-0796ef377ab567239,sg-084ba22cc4749fd27,sg-0738775ecb232228f --query 'SecurityGroupRules[].[GroupId,IsEgress,IpProtocol,FromPort,ToPort,ReferencedGroupInfo.GroupId,PrefixListId,CidrIpv4,SecurityGroupRuleId]' --output table`
STOP if any egress row exists, or an inbound 443 on sg-0738775ecb232228f from the two node groups.
