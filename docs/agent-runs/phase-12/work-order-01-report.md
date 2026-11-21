# Phase 12, work order 01 report (infra-engineer), recorded by the orchestrator

STATUS: BLOCKED-ON (owner: orchestrator, then human). The Terraform is written. Two work-order stop conditions fired: there is no contract name for the worker queue, and the 72-hour cost bound is not proven.

## Files
- Root: `infra/terraform/{versions,providers,variables,locals,main,outputs}.tf`, `backend.tf.example`, `.terraform.lock.hcl`, `README.md`.
- Environments: `environments/course.tfvars`, `environments/persistent.tfvars.example`.
- Modules: `modules/{foundation,network,data-lake,dynamodb,s3-vectors,neptune,emr,identity,workflow,runtime,observability}/main.tf`.
- Docs: `infra/terraform/docs/{infra-design,cost-estimate,iam-review,security-scan}.md`.

## Validation (agent-reported)
- `terraform fmt -check -recursive`: exit 0. The first run reformatted 4 files.
- `terraform -chdir=infra/terraform init -backend=false`: installed hashicorp/aws v6.70.0 and created the lock file.
- `terraform validate`: "Success! The configuration is valid." It was run twice, the second time after the last edit.
- `trivy config`: 13 findings (14 with course.tfvars: CRITICAL 2, HIGH 5, MEDIUM 1, LOW 6). All are accepted with reasons in `security-scan.md`; none is fixed in code.

## Expected plan (not run; P12-R1)
add=174 change=0 destroy=0 for a fresh state with course.tfvars. By module: data_lake 53, network 39, dynamodb 16, s3_vectors 7, neptune 8, emr 7, identity 11, workflow 4, runtime 20, observability 9. The worker (queue, DLQ, task, service, autoscaling, DLQ alarm) is gated off by `worker_queue_name = null`.

## Pins and choices
- Terraform 1.17.2 and hashicorp/aws 6.70.0. The latest is 6.73.0; the release date of 6.70.0 is unconfirmed.
- Neptune 1.4.8.1 on db.t4g.medium (fallback db.t3.medium).
- Ingress: an API Gateway HTTP API with a VPC link to Cloud Map.
- Query task: 0.25 vCPU / 1 GB on ARM64.
- EMR caps: 3 × m7g.xlarge, managed scaling max 4.

## Cost (agent estimate, unverified prices)
| Item | Estimate |
|---|---|
| Always-on rate | about $0.1505/h, $3.61/day |
| 72-hour window | $11.53 point, $12.51 high (bound: $12) |
| One bounded pipeline run | up to about $2.14 |

The deciding unknown is the us-east-2 price of Neptune db.t4g.medium. The aws-docs MCP server cannot fetch aws.amazon.com pricing pages. An orchestrator web search found no official us-east-2 number either. That search did surface two points:
- Neptune T-class instances can incur CPU-credit charges at $0.15 per vCPU-hour.
- New Neptune users get 750 free hours of db.t3.medium or db.t4g.medium in their first 30 days.

## IAM (new)
- **8 roles:** ecs-execution, query-task (runtime reader), worker-task (loader), deployment, neptune-bulk-load, emr-service, emr-instance (with its instance profile), and emr-pipeline-states.
- **`*` exceptions E1 to E4:** ECR auth token, RunJobFlow (request-tag condition), Step Functions log delivery, ECS register/describe task definition. Each is documented in iam-review.md.
- **Delete grant:** `s3:DeleteObject` is granted only for the EMR S3A committers, on output prefixes.
- **Bedrock:** gated by a variable that defaults to off.

## Agent-raised risks
1. The approved environment list in `docs/agents.md` is `dev`, while P12-R3 names `course`.
2. The code needs runtime writes that P12-R6 does not grant: QuerySessions, EvidenceBundles, and the reports-bucket PutObject for oversized items.
3. `dynamodb.index-prefix` has no config key or environment binding.
4. The query service will start unready until Phase 14 adds prompts, runtime paths, and secret values.
5. Single-AZ NAT egress.
6. Process deviations: one `rg` for "terraform", and pipes into head, tail, and rg. None was refused.
7. B03-12 is only partly done: Terraform outputs the Neptune staging prefix, and the cleanup script is WO 03.
8. Contract drift: `storage-contract.md:217` names the GSI `by-target`, while the code uses `entity-link-by-target`. Terraform follows the code.
