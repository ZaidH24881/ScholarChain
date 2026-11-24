# Cost estimate, `dev` environment (the course cleanup-mode environment; Phase 12, work orders 01 and 03)

All figures are **estimates**. Region us-east-2 (US East, Ohio), on-demand, USD. The aws-docs MCP
server reads only docs.aws.amazon.com, so the published pricing pages (aws.amazon.com/.../pricing)
could not be fetched in this work order. The unit prices below are the published list prices as
known to the author and **must be verified by the human on the cited pages before plan sign-off**.
Where a price was uncertain, an upper bound is given and used in the "high" column.

**The Neptune and NAT prices are to be verified by the human on the AWS pricing page before
sign-off** (ruling Q2): https://aws.amazon.com/neptune/pricing/ and
https://aws.amazon.com/vpc/pricing/. They are the two largest lines and decide the $12 bound.

## 1. Always-on resources (dev defaults)

| Resource | Quantity | Unit price (estimate) | $/hour | $/day | Source |
|---|---|---|---|---|---|
| NAT gateway (hours) | 1 | $0.045 per hour (to be verified by the human on the AWS pricing page before sign-off) | 0.0450 | 1.080 | https://aws.amazon.com/vpc/pricing/ |
| Public IPv4 address (NAT EIP) | 1 | $0.005 per hour | 0.0050 | 0.120 | https://aws.amazon.com/vpc/pricing/ (Public IPv4) |
| Neptune `db.t4g.medium` instance | 1 | ~$0.087 per hour (high: $0.098, the `db.t3.medium` price); to be verified by the human on the AWS pricing page before sign-off; excludes CPU-credit charges (section 3.1) | 0.0870 | 2.088 | https://aws.amazon.com/neptune/pricing/ |
| Fargate query task, ARM64, 0.5 vCPU + 3 GB (Phase 14; was 0.25 vCPU + 1 GB = $0.0117/h, section 7) | 1 | $0.03238 per vCPU-hour, $0.00356 per GB-hour | 0.0269 | 0.645 | https://aws.amazon.com/fargate/pricing/ |
| Secrets Manager secrets | 3 | $0.40 per secret-month (prorated) | 0.0017 | 0.040 | https://aws.amazon.com/secrets-manager/pricing/ |
| Cloud Map private DNS namespace (Route 53 hosted zone) | 1 | $0.50 per zone-month (not prorated) | n/a | $0.50 per month, once | https://aws.amazon.com/route53/pricing/ |
| Cloud Map registered instance | 1 | $0.10 per instance-month | 0.0001 | 0.003 | https://aws.amazon.com/cloud-map/pricing/ |
| API Gateway HTTP API + VPC link | requests only | $1.00 per million requests; no charge for the VPC link | ~0 | ~0 | https://aws.amazon.com/api-gateway/pricing/ |
| Interface VPC endpoints (Terraform) | 0 | n/a (S3 and DynamoDB gateway endpoints are free) | 0 | 0 | https://aws.amazon.com/privatelink/pricing/ |
| CloudWatch: 6 + 2 alarms, 1 dashboard, 2 log metrics, logs | within free tier (10 alarms, 3 dashboards, 10 custom metrics, 5 GB logs) | 0 | 0 | https://aws.amazon.com/cloudwatch/pricing/ |
| ECR storage (about 0.3 GB) | 1 repo | $0.10 per GB-month | ~0 | 0.001 | https://aws.amazon.com/ecr/pricing/ |
| DynamoDB (16 on-demand tables, idle), S3, S3 Vectors storage | idle | per request / per GB-month | ~0 | ~0.02 | https://aws.amazon.com/dynamodb/pricing/, https://aws.amazon.com/s3/pricing/ |
| Neptune storage and I/O (small graph) | idle | $0.10 per GB-month, $0.20 per million I/O | ~0 | ~0.02 | https://aws.amazon.com/neptune/pricing/ |
| **Hourly total (excluding the flat Route 53 zone)** | | | **0.1657** (Phase 12: 0.1505) | **3.98** (Phase 12: 3.61) | |

Not running by default: the worker service (gated, 0 tasks), any EMR cluster (transient per
pipeline run), Neptune serverless (not selected), OpenSearch (not deployed), KMS customer keys
(none).

### 1.1 EMR-created service interface endpoint (outside Terraform; human-rulings-02 item 5)

On `emr-spark-8.0.0` private-subnet clusters EMR creates its own service interface endpoint in
the project VPC (`docs/infra-design.md`, section 3.4). It is not in the table above because
Terraform does not create it. **Estimate, to be verified by the human:** an interface endpoint is
billed per Availability Zone per hour while it exists, in any state including pending
(https://docs.aws.amazon.com/prescriptive-guidance/latest/integrate-third-party-services/architecture-1.html,
"VPC endpoint hourly charge"), at about **$0.01 per AZ-hour** plus about $0.01 per GB processed
(https://aws.amazon.com/privatelink/pricing/, not fetchable through the aws-docs server). With one
AZ (the clusters use one app subnet) that is about $0.24 per day, $0.72 per 72 h; with two AZs
about $1.44 per 72 h. If EMR deletes the endpoint when the cluster ends, the cost is a few cents
per run. If it stays, `scripts/smoke-test.sh` reports it (`RESULT emr_network_leftovers=<n>`) and
`scripts/cleanup.sh` deletes it before the network teardown. The 72-hour totals in section 2 do
not include it; the worst case (2 AZs, all 72 h) adds about $1.44 to the high column.

## 2. 72-hour deployed window (P12-R4 j: must be at most $12)

Phase 12 figures (query task 0.25 vCPU + 1 GB). The Phase 14 task size changes them; see the
Phase 14 rows below the table and section 7.

| Line | Estimate | High |
|---|---|---|
| Always-on hourly total x 72 | 0.1505 x 72 = 10.84 | (0.1505 - 0.087 + 0.098) x 72 = 11.63 |
| Route 53 hosted zone (flat) | 0.50 | 0.50 |
| NAT data processing (about 2 GB: image pulls, model and AWS API calls) at $0.045 per GB (to be verified) | 0.09 | 0.18 (4 GB) |
| Request charges (API, DynamoDB, S3, S3 Vectors) and log ingestion | 0.10 | 0.20 |
| **72-hour total, Neptune running all 72 h** | **11.53** | **12.51** |
| Stop Neptune when idle for 24 of the 72 h (README runbook) | -2.09 | -2.35 |
| **72-hour total with the idle stop** | **9.44** | **10.16** |
| Phase 14: query task 0.5 vCPU + 3 GB, +$0.0152 per hour x 72 | +1.10 | +1.10 |
| **Phase 14, 72-hour total, Neptune running all 72 h** | **12.62** | **13.60** |
| **Phase 14, 72-hour total with the idle stop** | **10.53** | **11.25** |

Phase 14 note: with the larger query task the 72-hour point estimate with Neptune running all
72 hours ($12.62) exceeds the P12-R4 j $12 bound; with the idle stop both cases stay under it
($10.53 and $11.25). The Phase 14 window is planned at 60 hours (section 7).

Result (Phase 12): with Neptune running all 72 hours, the point estimate ($11.53) is within the $12 bound
with $0.47 of headroom, and the high case ($12.51, if the `db.t4g.medium` price is the
`db.t3.medium` price) exceeds it. With the documented human step "stop Neptune when idle"
(README.md) for 24 of the 72 hours, both cases are under the bound ($9.44 and $10.16). The work
order 03 changes add no hourly cost (the IAM, state-machine, and gating changes are free). The
Neptune instance price, the NAT price, and the CPU-credit risk (section 3.1) remain to be verified.

## 3. Neptune: provisioned versus serverless (P12-R4 e)

| Option | Smallest capacity | $/hour (estimate) | 72 h |
|---|---|---|---|
| Provisioned `db.t4g.medium` (smallest class; `t3`/`t4g` exist only as `medium`, docs: https://docs.aws.amazon.com/neptune/latest/userguide/instance-types.html) | 1 instance | ~0.087 (high 0.098) | 6.26 (7.06) |
| Serverless | minimum 1.0 NCU (docs: https://docs.aws.amazon.com/neptune/latest/userguide/neptune-serverless-capacity-scaling.html) | 1 x ~0.1608 per NCU-hour | 11.58 |

Provisioned `db.t4g.medium` is cheaper per hour by about 46%, so it is the default
(`neptune_mode = "provisioned"`). Engine version 1.4.8.1 (deployed to all Regions from
2026-10-06, docs: https://docs.aws.amazon.com/neptune/latest/userguide/engine-releases-1.4.8.1.html).
The `t3`/`t4g` classes are "not intended for production" (instance-types page), which is accepted
for a course window.

Free trial (unverified): new Neptune accounts may get 750 free hours of `db.t3.medium` or
`db.t4g.medium` in their first 30 days. This is **unverified** for this account and is not
counted; the human checks eligibility in AWS Billing before sign-off.

### 3.1 CPU credits on the burstable instance (ruling Q2)

- **Pinning to "standard" is not supported.** Neptune configures its `T3` class like EC2
  unlimited mode, and there is no setting to change it: "Neptune's T3 instance class is configured
  like the Amazon EC2 unlimited mode"
  (https://docs.aws.amazon.com/neptune/latest/userguide/manage-console-instances-t3.html). The
  Terraform resource `aws_neptune_cluster_instance` (hashicorp/aws 6.70.0, registry docs) has no
  credit-specification argument. The documentation page covers `T3`; that `T4g` behaves the same
  is assumed, not documented on that page.
- **Charge (risk).** The ruling and the orchestrator's search give $0.15 per vCPU-hour for
  Neptune T-class CPU credits (to be verified by the human on the AWS pricing page). The Neptune
  `T3` documentation page above states $0.05 for every -60 CPU credits (one vCPU-hour) when the
  instance sustains a negative credit balance for 24 hours. The higher figure is used here.
- **Size of the risk.** Baseline is 20% per vCPU (the same page). `db.t4g.medium` has 2 vCPUs.
  Worst case, both vCPUs at 100% for the whole 72 hours: 2 x 0.8 x 72 = 115.2 vCPU-hours above
  baseline, $17.28 at $0.15 ($5.76 at $0.05), which would break the $12 bound. Expected case: the
  dev graph is a bounded sample and queries are human-driven; idle time earns credits (up to 576
  for a `t3.medium`), so the expected charge is $0. Bulk loads and long Gremlin or openCypher
  queries are the burst sources (query timeout 120 s, `neptune_query_timeout`).
- **Accepted risk (human-rulings-02 item 4).** The human accepted the unlimited CPU-credit mode.
  The residual risk is the surplus-credit charge above: worst case $17.28 per 72 h at $0.15 per
  vCPU-hour, expected $0.
- **Alarm.** `scholarchain-dev-neptune-cpu` (observability module, alarm 4; retuned by
  human-rulings-03 "Retune existing to 30 min"): Neptune `CPUUtilization` Average above 80% in 6
  of 6 consecutive 5-minute periods (30 minutes). It is the only Neptune CPU alarm, present in
  every configuration; the count-gated second alarm was removed. Like every alarm in this root it
  has no action (no SNS topic, free tier); the human watches its state on the dashboard or in the
  console during loads. Alarm budget: 6 module alarms + 2 target-tracking alarms = 8 of 10 in
  `dev`; with the optional worker 6 + 2 + 2 = 10. Cost: within the 10-alarm free tier (the
  reviewer's unverified point that metric-math alarms may be billed per metric remains open: the
  `errors` alarm reads 6 metrics, so the human checks the CloudWatch pricing page).
- **Mitigation.** Stop Neptune when idle (README.md); watch `CPUCreditBalance` and
  `CPUUtilization` for the cluster in CloudWatch during load tests; if sustained use is planned,
  `neptune_mode = "serverless"` at 1 NCU (section 3 table) has no CPU-credit charge but costs more
  per hour.

## 4. One bounded pipeline run (EMR + loaders)

| Line | Quantity | Unit price (estimate) | Cost |
|---|---|---|---|
| EMR `m7g.xlarge` (EC2 + EMR uplift) | at most 3 instances (managed-scaling cap) x 1.5 h (execution timeout 5400 s) = 4.5 instance-hours | ~$0.1632 EC2 + ~$0.0408 EMR = ~$0.204 per instance-hour | 0.92 |
| EBS on the EMR nodes | 4.5 instance-hours | allowance $0.02 per instance-hour (scripts/config minimum) | 0.09 |
| S3 requests, storage, and EMR logs | per run | allowance $1.00 (scripts/config minimum) | 1.00 |
| Step Functions standard transitions | about 30 | $0.025 per 1,000 | ~0 |
| Loaders (allowance; no loader runner exists yet, infra-design.md 3.1): Fargate-sized 0.5 vCPU + 2 GB, ARM64 | 1 h | ~$0.0233 per hour | 0.02 |
| DynamoDB loads | about 100,000 writes | ~$0.625 per million write units | 0.06 |
| Neptune bulk load I/O, S3 Vectors puts and storage | small sample | per I/O / per GB | 0.05 |
| Voyage embeddings | sample run | first 200M tokens free (rag conf:41-43) | 0 |
| **Per run (worst case at the caps)** | | | **2.14** |

A typical run (2 instances, 1 h) is about $1.50. Both are under the $8 per-run cap enforced by
`scripts/run-bounded-pipeline.sh`. Sources: https://aws.amazon.com/emr/pricing/,
https://aws.amazon.com/ec2/pricing/on-demand/, https://aws.amazon.com/step-functions/pricing/.

## 5. Options if the verified price breaks the $12 bound

1. Stop the Neptune cluster when idle: the documented human runbook step in README.md, "Stop
   Neptune when idle" (a stopped cluster bills storage and backups only; Neptune starts a stopped
   cluster again after 7 days;
   https://docs.aws.amazon.com/neptune/latest/userguide/manage-console-stop-start.html). Each idle
   hour saves about $0.087 ($0.098 high); 24 h of the 72 h saves about $2.09. It is a manual step,
   not a script, and no agent performs it.
2. Shorten the deployed window to 66 hours (saves about $0.90 at the high price).
3. Scale the query service to 0 when idle (saves $0.28 per day).
4. Confirm the Neptune free-trial eligibility (750 instance hours, unverified) with AWS Billing;
   if eligible, the Neptune instance line drops to $0 (CPU credits may still be charged).

## 6. Bounded defaults (cost safety)

ECS graph and evidence 1..3 tasks each (Phase 15, section 8); ECS query 1..2 tasks (dev: 1..1 since Phase 14 ruling T3; a deploy briefly runs 2 tasks at
min 100 / max 200 percent); worker 0..2 (gated off); EMR on-demand only, at most 4 instances (default
3), idle termination at most 900 s, execution timeout 5400 s with the state machine's own
deadline 600 s earlier (cluster terminated on every caught failure path), at most 12 steps; DynamoDB
on-demand with a ceiling of 200 read and 200 write request units per table; API throttling burst
20, rate 10 per second; log retention 7 days; logs and reports expire after 14 and 30 days;
noncurrent object versions expire after 7 days.

## 7. Phase 14 query task size and the 60-hour projection (E1 ruling, point 3)

The approved run, the vector stand-in, and the ER decisions are baked into the image (E1 ruling,
option C), so the dev query task grows from 0.25 vCPU + 1 GB to 0.5 vCPU + 3 GB
(`query_cpu = 512`, `query_memory = 3072`, `environments/dev.tfvars`), a valid Fargate size
(https://docs.aws.amazon.com/AmazonECS/latest/developerguide/fargate-tasks-services.html, "Task CPU
and memory"). Prices: the Fargate ARM64 list prices already cited in section 1 ($0.03238 per
vCPU-hour, $0.00356 per GB-hour, https://aws.amazon.com/fargate/pricing/; estimates, to be verified
by the human).

| Size | vCPU cost | Memory cost | $/hour | $/day |
|---|---|---|---|---|
| Phase 12: 0.25 vCPU + 1 GB | 0.25 x 0.03238 = 0.008095 | 1 x 0.00356 = 0.00356 | 0.011655 | 0.280 |
| Phase 14: 0.5 vCPU + 3 GB | 0.5 x 0.03238 = 0.01619 | 3 x 0.00356 = 0.01068 | 0.02687 | 0.645 |
| **Increase** | | | **0.015215 (about $0.015)** | **0.365** |

No cost line comes from health checks: the query service has no load balancer and no container
health check, and no health-check grace period is set (ruling G1), so ECS waits only for RUNNING.

The always-on hourly total becomes 0.1505 - 0.0117 + 0.0269 = **$0.1657** (high, with the
`db.t3.medium` Neptune price: **$0.1767**). Over 60 hours the increase is 0.0152 x 60 = **$0.91**.

60-hour projection (the Phase 14 deployed window). Baseline: the work order 01 figures
(`docs/agent-runs/phase-14/work-order-01-report.md`, Q6), recomputed with the new task size. Fixed
lines as in section 2: Route 53 zone $0.50, NAT data $0.09 (high $0.18), requests and logs $0.10
(high $0.20). Extras: one loader run, the smoke test, one Phase 15 bounded pipeline run, and the
EMR-created endpoint (work order 01: $2.34, high $3.59).

| Case | Phase 12 size (work order 01) | Point | High |
|---|---|---|---|
| Always on, 60 h: 0.1657 x 60 + 0.69 (high 0.1767 x 60 + 0.88) | $9.72 / $10.57 | **$10.63** | **$11.48** |
| Plus loader, smoke, one pipeline run, EMR endpoint | $12.06 / $14.16 | **$12.97** | **$15.07** |
| Same, with Neptune stopped 20 h overnight (-0.087 x 20; high -0.098 x 20) | $10.32 / $12.20 | **$11.23** | **$13.11** |

All cases stay under $20 and under the account's $24 spend limit, unless the Neptune CPU-credit
charge approaches its worst case (section 3.1). Not counted: the brief second query task during
each rolling deploy (min 100 / max 200 percent; minutes per deploy, under $0.01 each) and any task
run as a one-off loader with a size override (allowance in section 4). If the ledger kept by the
orchestrator under `docs/agent-runs/` carries a 60-hour projection, its Fargate line changes by
the same +$0.91 (the orchestrator updates it; infra does not write there).

## 8. Phase 15: graph and evidence services (P15-R1 P0-b; estimates)

Window: 16 h (Phase 15 cost ledger). Unit prices as in section 1; CloudWatch list prices ($0.10 per
alarm-month, $0.30 per custom-metric-month, prorated hourly) are to be verified by the human.

| Item | Basis | USD |
|---|---|---|
| graph + evidence base tasks, 512/3072 ARM64 | 2 x 16 h x 0.0269 | 0.86 |
| Scaled-out tasks | at most 4 more tasks; 4 task-h x 0.0269 | 0.11 |
| Worst case, both services at 3 tasks for all 16 h (not planned) | 6 x 16 x 0.0269 | 2.58 |
| Alarms: 16 in total, 6 above the free tier | 6 x 0.10 x 16/720 | 0.01 |
| Route-level API metrics | 3 routes x 6 metrics x 0.30 x 16/720 | 0.12 |
| Cloud Map instances and health checks, NAT image pulls of new tasks | small | under 0.10 |

The graph and evidence lines are the ledger's 0.86 and 0.11; the alarms and metrics are inside its
0.50 CloudWatch line. Without a window end the base tasks add $0.0537 per hour ($1.29 per day), so
they are removed (or the window closed) after the experiments. Not a cost: the Neptune egress rule.
