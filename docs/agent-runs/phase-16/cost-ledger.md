# Phase 16 cost ledger

CUMULATIVE_AWS_SPEND_USD=2.48

The line above is the figure carried from Phase 15 by human decision (Billing shows credits, about 0). Limits (P16-R7): AWS beyond the always-on services at most 0.50; external APIs at most 1.00 (at most 30 full queries). Always-on cost from 2026-11-24T21:15Z is ledgered here (P15-R22), at 0.239 per hour (Phase 15 formula rate, ESTIMATE; includes Neptune at 0.093 per hour). Phase split (ruling 11; the boundary is the orchestrator's reading): Phase 16 until the Phase 16 gate, Phase 17 from the gate until teardown. The cumulative line is not updated from estimates; the human replaces it with the Billing figure.

| When (UTC) | Item | AWS USD | External USD | Source |
|---|---|---|---|---|
| from 2026-11-24T21:15Z | Always-on (Neptune, services, NAT, leftover endpoint) | 0.239 per hour ESTIMATE | 0 | Phase 15 ledger rate |
| 2026-11-24T21:15Z to 2026-11-25T00:13Z | Always-on so far, Phase 16 | 2.97 h x 0.239 = 0.71 ESTIMATE | 0 | formula |
| 2026-11-24T21:15Z to 2026-11-25T01:09:57Z | Always-on, Phase 16 total (replaces the running row above; do not add both). Neptune stop requested 01:09:57Z, status "stopping" at 01:11Z (human); "stopped" not yet confirmed here | 3.92 h x 0.239 = 0.94 ESTIMATE | 0 | formula; human message |
| 2026-11-25T01:09:57Z (Neptune stop requested) to teardown | Always-on without Neptune, Phase 17 | 0.239 - 0.093 = 0.146 per hour ESTIMATE (24 h = 3.50, 48 h = 7.01); storage of a stopped cluster not included | 0 | ruling 11 |
| demo (times to be recorded) | Neptune restarted for the demo, Phase 17 | 0.093 per hour ESTIMATE, on top of the row above | 0 | ruling 11 |
| 2026-11-24 | Answer run A and B: 15 questions x 2 = 30 full queries, local runner, claude-haiku-5-5 | 0 | 0.0261363 + 0.0280367 = 0.054173 (runner's actual_usd, LLM only; Voyage not metered) | experiments/p16-answers/raw/run-a-console.txt, run-b-console.txt |
