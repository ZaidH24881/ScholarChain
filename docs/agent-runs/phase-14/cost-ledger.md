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

| Date (UTC) | Item | AWS USD | External USD | Source |
|---|---|---|---|---|
| 2026-11-23 ~02:51 onward | Deploy-03 apply. Neptune, the NAT and the rest created (167/168). Hourly burn has run from about 02:51-03:02Z; amount pending the Billing console. | pending | 0.00 | deploy-03.txt; state-backup timestamp |
| 2026-11-23 ~05:30 | Stage D smoke 1 (H4): one synthesis call on claude-haiku-5-5, abstained OUTPUT_LIMIT_REACHED. Voyage $0. | 0.00 | ~0.001 (human estimate; to be confirmed from the Anthropic console) | human report; ruling F5 |

| 2026-11-23 morning | F6 local raw capture: 3 calls (planner, v3 synthesis, v2 fallback) on claude-haiku-5-5, run locally | 0.00 | 0.0039853 | human report; ruling F7 |

| 2026-11-23 morning | F7 local confirmation: 2 calls (planner, v4 synthesis), both ACCEPTED, answerStatus PARTIALLY_SUPPORTED | 0.00 | 0.0027531 | human report |

D08 verified (human, ruling F5 record): task definition :3, Fargate startup 118493 ms, keySource secrets-manager, ready=true. That proves the /tmp fix (F4).

CUMULATIVE_AWS_SPEND_USD stays at its recorded value above until the human reads the Billing console. It is not estimated here.

## Verified prices (human, 2026-11-23T00:54:20Z, public AWS pricing pages, region US East (Ohio))
- Neptune db.t4g.medium, Neptune Standard: $0.093/hour (I/O-Optimized $0.125/hour; not used)
- NAT Gateway: $0.045/hour + $0.045/GB processed
- Free trial / credits: not relied on; spend tracked at list price per the course rule (credits count toward the $25 cap)
- Projection: ~$0.175/hour always-on (~$4.20/day); apply Sunday night to teardown Wednesday afternoon ~66 h ~$11.5, plus EMR runs and Phase 15 service additions, total ~$16-19 (< $20 limit)
