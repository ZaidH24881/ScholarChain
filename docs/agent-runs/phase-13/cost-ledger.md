# Phase 13 cost ledger

| Date | Item | Provider | Spend (USD) | Evidence |
|---|---|---|---|---|
| 2026-11-21 | Live AWS calls by agents | AWS | 0.00 | P13-R1: no agent has credentials; no aws CLI, terraform plan, or apply by any agent |
| 2026-11-21 | Human-run dry runs (`--dry-run`, P13-R2) | AWS | 0.00 | Dry runs make no AWS or network call |
| 2026-11-21 | Human-run `scripts/plan.sh` (plan-03, non-destructive; read-only API calls) | AWS | 0.00 | A plan creates no resources |
| 2026-11-21 | Embedding and LLM calls | Voyage, Anthropic | 0.00 | None made |

Machine-readable cumulative project AWS spend, read by `scripts/run-bounded-pipeline.sh --cost-ledger` and `scripts/run-experiment.sh --cost-ledger` (exactly one such line; updated by the orchestrator from billing evidence each phase):

CUMULATIVE_AWS_SPEND_USD=0.00

**Phase 13 AWS spend: $0.00. Phase 13 external spend: $0.00.** Remaining project budget: $24.00 AWS spend limit (account), minus prior phases ($0.00).
