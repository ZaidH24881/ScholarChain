# Phase 15 cost ledger

CUMULATIVE_AWS_SPEND_USD=2.48

The value above is carried from Phase 14 (conservative through 2026-11-23T09:30Z) and does not yet include the burn since then (below). The human replaces it with the Billing figure (H1). Limits: spend limit $24; project target at most $20; Phase 15 allowance at most $6 AWS and $1 external (P15-R7).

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

## Ledger entries
| When (UTC) | Item | AWS USD | External USD | Source |
|---|---|---|---|---|
