# Phase 17 cost ledger

CUMULATIVE_AWS_SPEND_USD=20.34

The line above is the final measured gross figure: the human's Cost Explorer read, 2026-11-30 00:26 CST (06:26Z, about 24 h after teardown), November 2026, Estimated=True (human-rulings.md, "Final Billing"). Gross usage is UnblendedCost excluding record types Credit and Refund: 20.3405216903 USD. Net after credits (UnblendedCost and NetUnblendedCost, all record types) is -0.0000001932 USD. Against the targets:
- the 20 USD target is **NOT MET**, by 0.34 USD;
- the 24 USD limit is **not exceeded** (headroom 3.66);
- credits covered the spend.

The figure is still flagged Estimated by AWS, so the November invoice may differ slightly.

The figure before it was 18.09. That is the AWS Billing figure the human reported on 2026-11-28 (spend-limit email, as of 14:11Z; human-rulings.md, "Cost ruling"). That ruling said "Billing is real spend, not credits"; the final read shows the spend was covered by credits (net about 0). Both statements are kept as given. The 18.09 figure replaced the carried 2.48. The top drivers as reported:
- NAT gateway hours: 5.89
- Fargate ARM vCPU: 5.64
- Fargate ARM GB: 3.72

Billing lags behind usage, so the real figure at 14:11Z may be higher. Every other figure below is an ESTIMATE unless marked otherwise.

Limits (P17-R8): the always-on cost until teardown plus the live session; at most 1 paid smoke query plus at most 5 demo queries; LLM at most 0.10 USD; no new AWS resources. Project target at most 20 USD, spend limit 24 USD (P15-R7, Phase 15 gate).

## Prior phases (estimates, from their ledgers)
| Phase | USD | Source |
|---|---|---|
| Phases 14 to 15 (carried) | 2.48 | docs/agent-runs/phase-15/cost-ledger.md line 3 |
| Phase 15 experiments and deploys | about 7.6 | docs/agent-runs/phase-15/human-gate.md, Cost |
| Phase 16 always-on | 0.94 | docs/agent-runs/phase-16/cost-ledger.md |
| Phase 16 external (LLM) | 0.054 | docs/agent-runs/phase-16/cost-ledger.md |
| Estimated cumulative before Phase 17 | about 11.0 AWS + about 0.10 external | sum |

## Phase 17
| When (UTC) | Item | AWS USD | External USD | Source |
|---|---|---|---|---|
| from 2026-11-25T01:10Z | Always-on without Neptune (services, NAT, leftover endpoint) | 0.146 per hour | 0 | Phase 16 ledger, ruling 11 |
| 2026-11-25T01:10Z to 2026-11-26T02:40Z | Always-on so far | 25.5 h x 0.146 = 3.72 | 0 | formula |
| live session (to be recorded) | Neptune running | 0.093 per hour on top | 0 | Phase 16 ledger |
| live session (to be recorded) | Smoke query (1) and demo queries (at most 5) | 0 | at most 0.10 | P17-R8 |

| 2026-11-26T02:40Z to 2026-11-28T14:11Z | Always-on estimate, for comparison | 59.5 h x 0.146 = 8.69 | 0 | formula |
| 2026-11-28T14:11Z | **Billing (measured), cumulative over all phases** | **18.09** | — | human, spend-limit email |

| 2026-11-28T14:11Z to about 2026-11-29T06:20Z (terraform destroy, teardown-2.txt) | Always-on until teardown | about 16.2 h x 0.146 = about 2.36 | 0 | formula; the end time is approximate |
| live session 2026-11-29, about 04:20Z to 06:20Z | Neptune running | about 2 h x 0.093 = about 0.19 | 0 | formula; the L1 start time is in ~/scholarchain-runs (not in the repository): NOT RECORDED here |
| live session | Paid queries: smoke 04 (q 1/6) and L4 (q 2/6), 2 of 6. No paid demo take ran: Part 2 used only free replays of the L4 key (idempotent-replayed: true) | 0 | at most 0.10 (P17-R8) | smoke-04.txt:151, live-query-01.json; human statement 2026-11-29 (human-rulings.md) |
| after teardown | Log groups: none kept (all 4 were deleted by terraform destroy; repair-log T-3, E-3) | 0 | 0 | log-group-decision.md, "Outcome" |
| **estimate at teardown** | 18.09 measured + about 2.55 | **about 20.6** | — | sum |
| 2026-11-30T06:26Z | **Final Billing (measured, Cost Explorer, November 2026, Estimated=True), November 2026 only; any spend in other months is not in this figure** | **gross 20.34** (20.3405216903); net after credits -0.0000001932 | — | human statement, human-rulings.md "Final Billing" |

Final check: the estimate at teardown (about 20.6) against the measured gross (20.34) is a difference of about -0.26. Paid LLM queries in Phase 17: 2 of 6 (external, at most 0.10).

Estimate check: by 14:11Z the estimates add up to about 11.0 + 3.72 + 8.69 = 23.4, against the measured 18.09. The records do not explain the difference; it may be billing lag, or the Phase 15 estimate of about 7.6 may be high. The measured figure governs. At the reported figure, the headroom to the 24 USD limit is 5.91.

The 2026-11-28 ruling (live session and teardown tonight) supersedes the following. Break-even for the 20 USD target, on the earlier estimates: teardown by about 2026-11-27T13:00Z (see human-rulings.md Q2).
