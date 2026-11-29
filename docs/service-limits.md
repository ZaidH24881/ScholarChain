# Service limits and Region availability used by ScholarChain

Author: Zaid Haidry, zhaid3@uic.edu, CS441, UIC. Phase 17, work order 02.

Region: us-east-2 (US East, Ohio), the project account (see the deployment records), environment `dev` ([deploy 03 report](../releases/deployments/dev-20261124T095237Z-8ba39db96a7c.md)). "Re-verified" means the documentation-engineer read the AWS documentation page through the `aws-docs` MCP server (public documentation, no credentials) on **2026-11-25**. "Configured" values come from committed configuration and Terraform, never from documentation. "Observed" means a human-run record shows the resource working. Anthropic and Voyage limits were not re-verified (no network access in this phase); their values come from committed configuration.

## 1. Limits and the values the implementation uses

| Service and limit | Documented limit | Value used (configured) | Observed in us-east-2 | Source of the limit, date |
|---|---|---|---|---|
| S3 Vectors: Region | us-east-2 listed, endpoint `s3vectors.us-east-2.api.aws` | dev uses us-east-2 | bucket and 5 indexes OK at smoke 03 | [S3 Vectors Regions](https://docs.aws.amazon.com/AmazonS3/latest/userguide/s3-vectors-regions-quotas.html), re-verified 2026-11-25 |
| S3 Vectors: dimension per vector | 1 to 4,096 | 1024 (`dimension = 1024`, [scholarchain-reference.conf](../modules/core/src/main/resources/scholarchain-reference.conf) line 149; Voyage `output-dimension = 1024`, [scholarchain-rag.conf](../modules/rag/src/main/resources/scholarchain-rag.conf) line 49) | indexes report dimension 1024, cosine (deploy 03 report, section 6) | [S3 Vectors limitations](https://docs.aws.amazon.com/AmazonS3/latest/userguide/s3-vectors-limitations.html), re-verified 2026-11-25 |
| S3 Vectors: indexes per vector bucket | 10,000 | 5 | 5 | same page |
| S3 Vectors: vectors per index | up to 2 billion | 6,039 loaded in total | 6,039 of 6,039 ([load record](../releases/load-runs/dev-run-038f46c4fec96549c8eff2ff2e90d2d7.json)) | same page |
| S3 Vectors: vectors per PutVectors call | up to 500 | `put-batch-size = 500` (reference.conf line 151) | load rerun COMPLETE in 605,164 ms | same page |
| S3 Vectors: request payload | up to 20 MiB | `max-request-bytes = 20000000` (line 152) | | same page |
| S3 Vectors: vectors per GetVectors call | up to 100 | `get-batch-size = 100` (line 153) | | same page |
| S3 Vectors: vectors inserted per second per index | up to 2,500 | `min-put-interval-ms = 200` with batch 500 (line 154) | | same page |
| S3 Vectors: filterable metadata per vector | 40 KB on ENHANCED, 2 KB on CLASSIC indexes | `max-filterable-metadata-bytes = 2048` (line 155), the CLASSIC bound; which index type Terraform creates is NOT RECORDED in the files read | load 01 failed with 322 rejects, cause inferred (empty filterable lists), not a size limit ([summary](../experiments/results/summary.md)) | same page |
| S3 Vectors: filter constraints per QueryVectors (ENHANCED) | up to 100 | `max-filter-constraints = 100` (line 157) | | same page |
| S3 Vectors: top-K per QueryVectors | up to 10,000 | `vector-top-k = 5`, `max-top-k = 50` ([scholarchain-rag.conf](../modules/rag/src/main/resources/scholarchain-rag.conf) lines 106, 246) | | same page |
| Neptune: engine | 1.4.8.1, deployed to all Regions from 2026-10-06; openCypher `Neptune-9.0.20190305-1.0`, Gremlin 3.7.1 | `neptune_engine_version = "1.4.8.1"` ([variables.tf](../infra/terraform/variables.tf) line 323) | cluster and `scholarchain-dev-graph-1` available at smoke 03 | [Neptune 1.4.8.1](https://docs.aws.amazon.com/neptune/latest/userguide/engine-releases-1.4.8.1.html), re-verified 2026-11-25; first cited by [Phase 12 cost estimate](agent-runs/phase-12/cost-estimate.md) |
| Neptune: instance class | t3 and t4g offered in medium only; "not intended for use in a production environment"; free tier 750 instance hours for new customers | `neptune_instance_class = "db.t4g.medium"` ([dev.tfvars](../infra/terraform/environments/dev.tfvars) line 35) | db.t4g.medium created 2026-11-23 ([Phase 14 close](agent-runs/phase-14/phase-close-report.md)) | [Neptune instance types](https://docs.aws.amazon.com/neptune/latest/userguide/instance-types.html), re-verified 2026-11-25 |
| Neptune: price | not in AWS documentation pages; the human read the public pricing page | 0.093 USD per hour, Neptune Standard, US East (Ohio) | | human, 2026-11-23T00:54:20Z ([Phase 14 cost ledger](agent-runs/phase-14/cost-ledger.md)) |
| DynamoDB: item size | 400 KB, attribute names included | `max-item-bytes = 409600` ([scholarchain-reference.conf](../modules/core/src/main/resources/scholarchain-reference.conf) line 126); request records above 350 KB refused ([storage contract](../modules/storage/docs/storage-contract.md), section 3.4) | | [DynamoDB constraints](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/Constraints.html), re-verified 2026-11-25 |
| DynamoDB: capacity mode | on demand | 16 on-demand tables, PITR off in dev ([Phase 12 close](agent-runs/phase-12/phase-close-report.md); dev.tfvars line 29) | 16 tables ACTIVE at smoke 03 | on-demand behaviour not re-verified beyond the item-size page |
| DynamoDB: TTL | epoch seconds, background deletion without a guaranteed time | every read treats `expiresAt <= now` as absent | evidence records expire after 3600 s (P15-R13) | [storage contract](../modules/storage/docs/storage-contract.md), section 3 (not re-verified) |
| ECS Fargate: 64-bit ARM | Linux only; platform version 1.4.0 or later; the only listed exception is the US East (N. Virginia) `use1-az3` Availability Zone | `cpu_architecture = "ARM64"`, `operating_system_family = "LINUX"` ([runtime main.tf](../infra/terraform/modules/runtime/main.tf) lines 349-350, 444-445) | three services running in us-east-2 at deploy 03 | [ECS ARM64](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/ecs-arm64.html), re-verified 2026-11-25 |
| ECS Fargate: task size | 512 CPU allows 1, 2, 3 or 4 GB | 512 CPU, 3072 MiB for query ([dev.tfvars](../infra/terraform/environments/dev.tfvars) lines 45-46) and the readers | | [ECS task definition parameters](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/task_definition_parameters.html), "Task size", re-verified 2026-11-25 |
| API Gateway HTTP API: integration timeout | maximum 30 seconds, cannot be increased | `timeout_milliseconds = 29000` ([runtime main.tf](../infra/terraform/modules/runtime/main.tf) line 607; [readers.tf](../infra/terraform/modules/runtime/readers.tf) lines 249, 263); service synchronous deadline 15,000 ms (reference.conf line 287) | smoke 03 POST 504 DEADLINE_EXCEEDED at the 15 s service deadline | [HTTP API quotas](https://docs.aws.amazon.com/apigateway/latest/developerguide/http-api-quotas.html), re-verified 2026-11-25 |
| API Gateway: throttling | account and stage quotas not re-verified | readers burst 300, rate 300 per second (dev.tfvars lines 64-65); default-route variables 20 and 10 ([variables.tf](../infra/terraform/variables.tf) lines 640-649) | no 429 in D at 50 clients | configured values only |
| EMR: release | emr-spark-8.0.0, initial release 2026-05-21, standard support to 2028-05-20; Spark 4.0.2-amzn-0, Scala 2.13.16, Corretto 17 default; EMRFS no longer available, use S3A; EMR provisions a VPC endpoint `emr-service-cell01` in private subnets; at most 100 steps added or cancelled per request | `emr_release_label = "emr-spark-8.0.0"`, m7g.xlarge, 1 core (dev.tfvars lines 75-78) | exp-a-hadoop-002 and exp-a-spark-001 proven; Spark 4.0.2-amzn-0 recorded; endpoint vpce-0546ed2ed603baaf0 left behind | [emr-spark-8.0.0 release](https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-spark800-release.html), re-verified 2026-11-25; first recorded in Phase 2 ([CLAUDE.md](../CLAUDE.md), Spark runtime) |
| EMR: primary security group egress | outbound HTTPS 443 to the service access security group | Terraform fixed after exp-a-hadoop-001 failed for missing egress (P15-R19) | | same page; [summary](../experiments/results/summary.md), experiment A |
| Anthropic model | not re-verified | `model-id = "claude-haiku-5-5"` ([scholarchain-rag.conf](../modules/rag/src/main/resources/scholarchain-rag.conf) line 189); planner 600 and synthesis 4,096 output tokens (lines 208, 214); request timeout 30,000 ms (line 205); prices 0.10 input and 0.50 output USD per million tokens (lines 234-235, "Anthropic's published Haiku 5.5" by the config comment) | recorded in every smoke explain record | committed configuration; Phase 5 cost ledger named in the config comment |
| Voyage embedding model | not re-verified | `model-id = "voyage-4-lite"`, output dimension 1024, max 32,000 tokens per text, request timeout 60,000 ms (scholarchain-rag.conf lines 48-60); version token `ems1-8904872500bf63ee` (dev.tfvars line 72) | 6,039 of 6,039 vectors carry that version (dev.tfvars comment) | committed configuration |

## 2. Bounded configured values (not service limits)

| Bound | Value | Source |
|---|---|---|
| Query tasks | desired 1, max 1 | [dev.tfvars](../infra/terraform/environments/dev.tfvars) lines 47-48 |
| Reader tasks | 1 to 3, CPU target 50%, cooldown 60 s | lines 60-63 |
| Synchronous deadline, downstream timeout, workflow retries, concurrent LLM calls | 15,000 ms, 5,000 ms, 2, 8 | [scholarchain-reference.conf](../modules/core/src/main/resources/scholarchain-reference.conf) lines 287-290 |
| Path depth, context token budget | 6, 12,000 | lines 272-273 |
| Storage SDK call timeout, attempts | 10,000 ms, 5 attempts | lines 83-90 |
| LLM per run: calls, USD; per process USD | 80, 0.50, 2.00 | [scholarchain-rag.conf](../modules/rag/src/main/resources/scholarchain-rag.conf) lines 222-231 |
| Retrieval: vector top-k, neighbours, path depth, path limit | 5, 5, 4, 3 | lines 240-250 |
| EMR run cap, maximum runtime, step timeout, idle | 2.00 USD, 3000 s, 2340 s, 600 s | [summary](../experiments/results/summary.md), experiment A |
| Log retention | 7 days | dev.tfvars line 22 |

## 3. What was not re-verified

- Anthropic and Voyage model availability, prices and rate limits (no network in Phase 17; values are configuration).
- Fargate, NAT and S3 Vectors prices (Phase 14 human verification covered Neptune and NAT only: NAT 0.045 USD per hour plus 0.045 per GB, [Phase 14 cost ledger](agent-runs/phase-14/cost-ledger.md)).
- API Gateway account-level throttling quotas, DynamoDB on-demand throughput quotas, and the S3 Vectors index type (CLASSIC or ENHANCED) that Terraform creates.
