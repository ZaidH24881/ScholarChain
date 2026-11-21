# Phase 12 cost ledger

| Date | Item | Provider | Spend (USD) | Evidence |
|---|---|---|---|---|
| 2026-11-20 | Live AWS calls by agents | AWS | 0.00 | P12-R1: no agent has credentials; no aws CLI, terraform plan, or apply by any agent |
| 2026-11-20 | Human-run `scripts/plan.sh` (non-destructive plan; read-only API calls) | AWS | 0.00 | A plan creates no resources |
| 2026-11-20 | Embedding and LLM calls | Voyage, Anthropic | 0.00 | None made |

Machine-readable cumulative project AWS spend, read by `scripts/run-bounded-pipeline.sh --cost-ledger` (exactly one such line; updated by the orchestrator from billing evidence each phase):

CUMULATIVE_AWS_SPEND_USD=0.00

**Phase 12 external spend to date: $0.00.** Remaining project budget for later phases: $24.00 AWS spend limit (account), minus prior phases ($0.00).
