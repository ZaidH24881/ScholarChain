# Phase 14 cost ledger

CUMULATIVE_AWS_SPEND_USD=0.00

Caps (P14-R6): AWS spend limit $24; project cap $25 including APIs; projected total through the Tuesday teardown must stay at or below $20.

## Spend so far
| Date (UTC) | Item | AWS USD | External USD | Source |
|---|---|---|---|---|
| 2026-11-21 to 2026-11-22 | Stage A (agents; no AWS, no paid API) | 0.00 | 0.00 | no AWS or paid call made |

## Prices to verify before the bootstrap plan (human, Stage B step 6)
| Item | Estimate used (infra/terraform/docs/cost-estimate.md) | Verified price (human) | Source page / Billing console |
|---|---|---|---|
| Neptune db.t4g.medium, us-east-2, per hour | about $0.087 (high $0.098) | | |
| NAT Gateway, us-east-2, per hour | about $0.045 | | |
| NAT Gateway data processing, per GB | about $0.045 | | |
| Neptune free-trial eligibility | unknown | | |

## Projection (estimates, infra WO 11 round 1; 60 h, apply 2026-11-22 to teardown 2026-11-24)
| Scenario | Point | High |
|---|---|---|
| Always on (hourly total $0.1657 with the 512/3072 task) | $10.63 | $11.48 |
| Plus loader, smoke, one Phase 15 pipeline, EMR endpoint | $12.97 | $15.07 |
| Same, with Neptune stopped 20 h overnight | $11.23 | $13.11 |
All under $20 and $24; tail risk: CPU-credit worst case (+$14.40) to watch. Re-project after the verified prices.

## From apply onward (Stage C)
Apply start/end timestamps, hourly burn, Neptune stop/start times, LLM and Voyage cost of the smoke test: to be recorded here.

## Verified prices (human, 2026-11-23T00:54:20Z, public AWS pricing pages, region US East (Ohio))
- Neptune db.t4g.medium, Neptune Standard: $0.093/hour (I/O-Optimized $0.125/hour; not used)
- NAT Gateway: $0.045/hour + $0.045/GB processed
- Free trial / credits: not relied on; spend tracked at list price per the course rule (credits count toward the $25 cap)
- Projection: ~$0.175/hour always-on (~$4.20/day); apply Sunday night to teardown Wednesday afternoon ~66 h ~$11.5, plus EMR runs and Phase 15 service additions, total ~$16-19 (< $20 limit)
