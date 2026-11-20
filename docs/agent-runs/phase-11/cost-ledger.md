# Phase 11 cost ledger (R2)

| Date | Item | Provider | Spend (USD) | Evidence |
|---|---|---|---|---|
| 2026-11-19 | Live AWS calls | AWS | 0.00 | R1: none allowed; no work order permits aws CLI, Terraform, or a live SDK client |
| 2026-11-19 | Embedding calls | Voyage | 0.00 | R2: fake embedding clients only |
| 2026-11-19 | LLM calls (runtime) | Anthropic | 0.00 | R2: stub and fake LLM clients only |
| 2026-11-19 | Public advisory web search (orchestrator, R4) | (none billed to the project) | 0.00 | `r4-advisory-research.md` |

**Phase 11 external spend: $0.00** (reconfirmed at phase close, 2026-11-20). No AWS CLI, Terraform or live SDK call was made by any work order. No Voyage or Anthropic call was made: every LLM and embedding path in the tests used fakes or stubs. Agents downloaded artifacts through sbt/Coursier from Maven Central (WO 09), which is free.

Agent model usage for the Claude Code session itself is not project cloud spend and is not recorded here.
