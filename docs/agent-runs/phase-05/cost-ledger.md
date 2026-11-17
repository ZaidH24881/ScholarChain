# Phase 5 cost ledger (orchestrator; counts toward the $25 project cap)

| Date | Item | Provider / model | Run by | Calls | Input tokens | Output tokens | Actual USD | Evidence |
|---|---|---|---|---|---|---|---|---|
| 2026-11-17 | First LLM adjudication run, scoped to the frozen v4 queue (61 in-scope eligible pairs) | Anthropic API / `claude-haiku-5-5` | human, in their own terminal | 61 | 80,611 | 21,519 | **0.0188206** | `human-adjudication-run.txt`; `target/er-adjudication-v4-run1/` |

| 2026-11-17 | Second LLM adjudication run, prompt `er-adj-prompt-v2`, same scope (61 pairs) | Anthropic API / `claude-haiku-5-5` | human, in their own terminal | 61 | 136,199 | 31,381 | **0.0293104** | `human-adjudication-run2.txt`; `target/er-adjudication-v4-run2/adjudication-summary.json` |

**Phase 5 total: $0.0481310.**

**Remaining under the $25 cap: $24.95**, assuming no earlier phase spent anything. No AWS or other API cost has been recorded for Phase 5.

- The v2 dry-run worst-case estimate was $0.0500. Actual spend was 59% of it.
- The v2 run had 0 failures, 0 refusals, 0 incomplete replies, 0 calls charged at worst case, and no limit or budget hits.

## Notes

- Prices used: $0.10 input and $0.50 output per million tokens. This is Anthropic's published Haiku 5.5 price for prompts under 100k tokens (rulings-17).
- The dry-run worst-case estimate was $0.0412 for 61 calls. Actual spend was 46% of that estimate.
