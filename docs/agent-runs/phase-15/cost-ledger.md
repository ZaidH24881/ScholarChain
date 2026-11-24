# Phase 15 cost ledger

CUMULATIVE_AWS_SPEND_USD=2.48

The value above is carried from Phase 14 (conservative through 2026-11-23T09:30Z) and does not yet include the burn since then (below). The human replaces it with the Billing figure (H1). Limits: spend limit $24; project target at most $20; Phase 15 allowance at most $6 AWS and $1 external (P15-R7), raised to $8 AWS by P15-R20 and to $9 AWS by P15-R22 (from the Phase 15 close, always-on cost is ledgered under Phase 16/17).

## Burn since the Phase 14 figure (estimate)
Neptune stopped about 09:12Z. About $0.082/hour without Neptune (Phase 14 ledger): 2026-11-23T09:30Z to 2026-11-24T00:30Z is 15 h, about $1.23. Projected cumulative at 00:30Z: about $2.48 (Billing to confirm).

## Phase 15 estimate (before any run; all are estimates)
| Item | Basis | USD |
|---|---|---|
| Baseline without Neptune to Tue 18:00Z | 17.5 h x 0.082 | 1.44 |
| Neptune on, 12 h | 12 x 0.093 | 1.12 |
| graph + evidence tasks (512/3072 ARM), 2 for 16 h | 32 task-h x about 0.027 (Fargate ARM list, to be confirmed) | 0.86 |
| Extra tasks while scaled out | 4 task-h x 0.027 | 0.11 |
| EMR A: 2 clusters, 2 x m7g.xlarge, about 1 h each | 4 instance-h x about 0.21, plus EBS | 0.90 |
| S3 Vectors, DynamoDB load (about 190k writes), S3 | | 0.50 |
| API Gateway (at most 300k requests) plus access logs | | 0.50 |
| Alarms (4 new), CloudWatch metrics and logs | | 0.50 |
| Total AWS | | 5.93 (allowance 6.00; includes the baseline burn) |
| EMR B (only if run) | not included | about 0.70 |
| External: 20 full queries | about 0.003 each | 0.06 |

The always-on baseline and Neptune are 2.56 of the total; without them the experiments' own cost is about 3.4. The margin under $6 is thin, so Neptune runs only while needed, and B is run only if actual figures leave room.

## Experiment A worst case recomputed (P15-R10, 2026-11-24 about 02:45Z)
Script formula (run-bounded-pipeline.sh:1267-1291): instances x ceil((maximum runtime + idle) / 3600) x (rate 0.21 + 0.02 EBS) + 1.00 S3 and log allowance (enforced minimum). Values that keep runtime plus idle within 60 min and satisfy "maximum runtime > step timeout + 600": idle 600 s, maximum runtime 3000 s, step timeout 2340 s (39 min).

| | Per run | Two runs (Hadoop, Spark) |
|---|---|---|
| Bound (2 instances x 1 h x 0.23 + 1.00) | 1.46 | 2.92 |
| of which the fixed allowance (not expected spend) | 1.00 | 2.00 |
| of which instance time | 0.46 | 0.92 |
| Bound if the emr-7.x fallback is also used (3 runs) | | 4.38 |

Note: 60 min of maximum runtime plus 10 min idle would round up to 2 h (1.92 per run), so the lifetime is read as runtime plus idle.

Remaining allowance: 6.00 minus the other rows (5.93 - 0.90 = 5.03) = 0.97.
**RESULT: 2.92 > 0.97. The recomputed worst case exceeds the remaining allowance. STOP before section 8 (P15-R10); human ruling needed.** The instance-time part alone (0.92) is within 0.97. Section 8 is not released; sections 6 and 7 are unaffected.
UPDATE: the human then released section 8 at 2.00 per run (human-rulings.md, "Section 8 confirmation"), emr-7 fallback only if the remaining allowance covers its 1.46 bound (today it does not). Phase worst case with A at 2.92: 7.95, above the 6.00 allowance; at the estimate of 0.90: 5.93.

## Ledger entries
Allowance is 8.00 since P15-R20 (was 6.00). Projection after P15-R20: worst case 5.03 (other rows) + 0.25 (001) + 2.92 (002 and Spark at 1.46 each) = 8.20, above 8.00 by 0.20; likely about 6.18. Compare actuals with Billing before 8k; stop if above 8.00. Every figure below is an estimate.

| When (UTC) | Item | AWS USD | External USD | Source |
|---|---|---|---|---|
| 2026-11-24T04:32:09Z to 05:04:21Z | exp-a-hadoop-001, FAILED (VALIDATION_ERROR, no step ran) | 0.25 ESTIMATE (P15-R20) | 0 | releases/pipeline-runs/dev-exp-a-hadoop-001.json |
| 2026-11-24T05:38:40Z to 06:45:44Z | Experiment D, 186,525 requests | 0.50 ESTIMATE (the plan's figure; D's derivation replaces it) | about 0.02 ESTIMATE (6 LLM calls) | experiments/d-query-load/raw/.../phases.json |
| 2026-11-24T02:16Z onward | Neptune running (idle overnight) | 0.093 per hour, about 0.43 from 02:16Z to 06:56Z ESTIMATE | 0 | human: Neptune running since 02:16:51Z |
| 2026-11-24 | LLM calls: 6g, 9a, 9a-retry (3 smokes) + 6 in D = 9 of 20 | 0 | about 0.03 ESTIMATE | human message; D run record |
| 2026-11-24T08:05:11Z to 08:17:09Z | Load rerun (all three stores COMPLETE) and two verifications (08:18Z, 08:21Z) | 0.10 ESTIMATE | 0 | releases/load-runs/dev-run-038f46c4fec96549c8eff2ff2e90d2d7*.json |
| 2026-11-24T08:01Z | Smoke 02, ABSTAINED (LLM call 10 of 20) | 0 | about 0.003 ESTIMATE | docs/agent-runs/phase-15/smoke-answer-02.json |
| 2026-11-24T08:25:47Z to 08:44:50Z | exp-a-hadoop-002, PROVEN (2 x m7g.xlarge, 19 min wall: 2 x 0.318 h x 0.23 = 0.146, plus S3 and logs) | 0.20 ESTIMATE (0.50 is used in the cost rule) | 0 | releases/pipeline-runs/dev-exp-a-hadoop-002.json |
| 2026-11-24T08:47:30Z | Cost rule before 7d: S = 3.49 without EMR 002; 3.99 with RUNS=0.50 (3.69 with the 0.20 estimate); S + 1.46 = 5.45, within 8.00. Computed by the orchestrator: the human's message held a placeholder for the S line | | | morning-sheet.md section 6 formula |
| 2026-11-24T08:53:47Z to 09:10:54Z | exp-a-spark-001, PROVEN (2 x m7g.xlarge, 17 min wall: 2 x 0.285 h x 0.23 = 0.13, plus S3 and logs) | 0.20 ESTIMATE (0.50 in the cost rule) | 0 | releases/pipeline-runs/dev-exp-a-spark-001.json |
| 2026-11-24T09:56:53Z | Smoke 03, ANSWERED PARTIALLY_SUPPORTED | 0 | about 0.003 ESTIMATE | docs/agent-runs/phase-15/smoke-answer-03.json |
| 2026-11-24T10:02:52Z to 10:18:17Z | Experiment F, 21,440 requests | 0.12 ESTIMATE (the manifest's figure) | about 0.003 ESTIMATE (one query run, one replay) | experiments/f-failure-recovery/raw/.../run-record.json |
| 2026-11-24T10:24Z | Cost rule S at 10:24Z by the same formula: 4.87 with RUNS=1.00, 4.99 with F's 0.12 (hand evaluation, experiment-engineer) | | | work-order-46-report.md |
| 2026-11-24 | Full queries executed: 12 (3 smokes, 6 D, 2 smokes, 1 F); 13 by the load generator's rule that counts a replay | 0 | | work-order-46-report.md |

| 2026-11-24T20:30Z | Cost rule S, by hand, same formula: 7.29 with RUNS=1.00, 7.41 with F's 0.12 (6.81 if the two EMR runs are 0.20 each). Rate 0.239 per hour, so 8.00 is reached about 23:00Z (about 01:30Z at 0.20 each). A possible second graph task since 10:12Z is not included | | | orchestrator |
| 2026-11-24T20:08Z | Human: Billing still credits, about 0; keep 2.48 and the estimates. Experiment E: local, no AWS or LLM cost expected | 0 | 0 | human message |

The cumulative-spend line above is the carried 2.48, kept by the human's decision of 2026-11-24.

Leftover: VPC endpoint vpce-0546ed2ed603baaf0 (emr-service-cell01), created by EMR. An interface endpoint is billed per hour while it exists. Leave it for cleanup.sh; verify that cleanup.sh inventories it.
