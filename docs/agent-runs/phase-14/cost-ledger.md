# Phase 14 cost ledger

CUMULATIVE_AWS_SPEND_USD=1.25

The value above is a conservative orchestrator estimate through 2026-11-23T09:30Z, pending the Billing console (see "AWS burn" below). The human replaces it with the Billing figure at the gate. It is set high rather than at 0.00, so the budget checks in run-bounded-pipeline.sh and run-experiment.sh never understate spend.

Caps (P14-R6): AWS spend limit $24; project cap $25 including APIs; projected total through the Tuesday teardown must stay at or below $20.

## Verified prices (human, 2026-11-23T00:54:20Z, public AWS pricing pages, US East (Ohio))
- Neptune db.t4g.medium, Neptune Standard: $0.093/hour (I/O-Optimized $0.125/hour; not used).
- NAT Gateway: $0.045/hour + $0.045/GB processed.
- Free trial and credits: not relied on; spend is tracked at list price per the course rule (credits count toward the $25 cap).
- Human projection: about $0.175/hour always-on (about $4.20/day); apply Sunday night to teardown Wednesday afternoon, about 66 h, about $11.5; plus EMR runs and Phase 15 service additions, about $16-19 in total (< $20 limit).

## Timeline (UTC, 2026-11-23)
| Time | Event | Source |
|---|---|---|
| about 00:4x | ECR bootstrap deploy (ECR repository, lifecycle policy, 3 secret containers) and secret puts | bootstrap deployment record; human report |
| 02:51 | Deploy-03 apply starts (state backup timestamp). Neptune, the NAT and the rest are created (167/168); the dashboard fails (F1). | deploy-03.txt; human report |
| about 03:02 | Neptune instance creation complete ("Creation complete after 10m52s") | human report |
| 03:47 | Deploy-07 apply (state backup 20261123T034743Z); verify fails (F3) | human report |
| 05:11-05:13 | Deploy-08 (state backup 051147Z, record 051341Z); healthy | deployment record |
| about 05:30 | Stage D smoke 1: OUTPUT_LIMIT_REACHED (F5) | human report |
| 06:14-06:42 | Plan 09 approval; deploy-09; smoke 2 MALFORMED_MODEL_OUTPUT at 06:42:17 (F6) | human report |
| overnight | Neptune stopped by the human (time not recorded), then restarted before smoke 3 ("Neptune is starting", about 08:4x) | human reports |
| 09:03-09:05 | Deploy-10 (state backup 090314Z, record 090555Z) | deployment record |
| about 09:1x | Smoke 3 passed (Stage D) | stage-d-smoke-3.txt |
| about 09:12 | Neptune stopped | human report |

The NAT, ECS (one 512/3072 task), API Gateway, CloudWatch, DynamoDB and S3 keep running after 09:12, at about $0.082/hour (the human projection of $0.175 minus Neptune's $0.093).

## AWS burn (orchestrator estimate, pending Billing)
- From 02:51 to 09:30 is about 6.65 h at up to $0.175/hour, about $1.16. Neptune was stopped for part of the night, so this is an upper bound.
- Add ECR storage, 3 secrets (pro-rated), CloudWatch logs and data transfer: a few cents.
- The estimate is rounded up to $1.25 (the value at the top).
- No EMR run happened in Phase 14.

## External (API) spend
| When | Item | USD | Source |
|---|---|---|---|
| about 05:30 | Smoke 1: 1 synthesis call (haiku-5-5), abstained | ~0.001 (human estimate) | human report |
| 06:42 | Smoke 2: planner plus 2 synthesis attempts (4096 cap), abstained | ~0.002-0.004 (human estimate) | human report |
| morning | F6 local raw capture, 3 calls | 0.0039853 | capture.json |
| morning | F7 local confirmation, 2 calls | 0.0027531 | capture-f7.json |
| about 09:1x | Smoke 3: planner plus synthesis, ANSWERED/VERIFIED | ~0.002-0.004 (human estimate) | human report |
| all | Voyage | 0.00 | query embeddings disabled; the stand-in rebuild was cache-only ($0) |

Total external: about $0.012-0.016, to be confirmed from the Anthropic console.

## Projection
- The remaining always-on burn without Neptune is about $0.082/hour, about $2/day.
- With Neptune started for Phase 15 Track 2 work (about +$0.093/hour while on) and EMR runs in Phase 15, the human's $16-19 projection through Wednesday teardown stands.
- AWS spend so far, about $1.25, is well under the $24 limit and the $20 projection ceiling.

## Stage A
| Date (UTC) | Item | AWS USD | External USD | Source |
|---|---|---|---|---|
| 2026-11-21 to 2026-11-22 | Stage A (agents; no AWS, no paid API) | 0.00 | 0.00 | no AWS or paid call made |
