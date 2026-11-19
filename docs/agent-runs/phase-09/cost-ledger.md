# Phase 9 cost ledger (orchestrator; counts toward the $25 project cap)

Prices: Phase 5 ledger. Claude Haiku 5.5 is $0.10 per million input tokens and $0.50 per million output tokens. `voyage-4-lite` is $0.02 per million tokens.

| Date | Item | Provider / model | Run by | Calls | Tokens | List price USD | Billed USD | Evidence |
|---|---|---|---|---|---|---|---|---|
| 2026-11-18 | Benchmark --execute, attempt 1: every call HTTP 401 `authentication_error` (key rejected) | Anthropic / `claude-haiku-5-5` | human, own terminal | 23 (all 401) | 0 | 0 | 0 | `human-execute-output.txt`; `benchmark-execute-1795044960752.json` (`actualUsd` 0); `execute-01-diagnosis.md` |
| 2026-11-18 18:11–18:13 | Benchmark --execute, attempt 2: 23 planner + 18 synthesis calls; 16 synthesis replies truncated at max_tokens | Anthropic / `claude-haiku-5-5` | human, own terminal | 41 | per call in the 23 audit records; not summed in the report | **0.036168** (run-reported `actual_usd`, provider usage × Phase 5 prices) | not checked against the console | `human-execute-output-2.txt`; `benchmark-execute-1795047227596.json`; `execute-02-diagnosis.md` |
| 2026-11-18 18:11–18:13 | Query embeddings during attempt 2 | Voyage / `voyage-4-lite` | human, own terminal | 14 | not reported | < 0.0001 (short query texts) | 0 (free tier) | `benchmark-execute-1795047227596.json` (`embeddingCalls` 14) |

| 2026-11-18 | Benchmark --execute, attempt 3: thinking disabled; 23 planner + 21 synthesis calls (3 of them output-validation retries); 12 synthesis replies stopped at max_tokens; no authentication abort | Anthropic / `claude-haiku-5-5` | human, own terminal | 44 | per call in the 23 audit records; not summed in the report | **0.038375** (run-reported `actual_usd`) | not checked against the console | `human-execute-output-3.txt`; `benchmark-execute-1795054669410.json`; `execute-03-analysis.md` |
| 2026-11-18 | Query embeddings during attempt 3 | Voyage / `voyage-4-lite` | human, own terminal | 14 | not reported | < 0.0001 | 0 (free tier) | `benchmark-execute-1795054669410.json` (`embeddingCalls` 14) |

| 2026-11-18 | Benchmark --execute, attempt 4: override `$HOME/scholarchain-run4.conf` (`scholarchain-rag.runtime.llm.synthesis-max-tokens = 4096`); 23 planner + 21 synthesis calls (4 output-validation retries); no abort | Anthropic / `claude-haiku-5-5` | human, own terminal | 44 | per call in the 23 audit records | **0.0477288** (run-reported `actual_usd`; dry-run worst case $0.4626022) | not checked against the console | `human-execute-output-4.txt`; `benchmark-execute-1795055876930.json`; `execute-04-analysis.md`; `human-benchmark-run-4-prompt.md` |
| 2026-11-18 | Query embeddings during attempt 4 | Voyage / `voyage-4-lite` | human, own terminal | 13 | not reported | < 0.0001 | 0 (free tier) | `benchmark-execute-1795055876930.json` (`embeddingCalls` 13) |

**Phase 9 total at list price: $0.1222718** (attempt 2 $0.036168 + attempt 3 $0.038375 + attempt 4 $0.0477288), plus negligible Voyage amounts. Attempt 3 cost 10.7% of its $0.3588 worst case; attempt 4 cost 10.3% of its $0.4626 worst case.

- **Estimate vs actual:** the dry-run worst case was $0.3587622 for 80 calls. Attempt 2 cost 10.1% of that, over 41 calls.
- **Thinking is included:** the output tokens include Haiku 5.5's adaptive thinking, which the request did not disable (`execute-02-diagnosis.md`).

**Running project total at list price:**

| Phase | Provider | USD |
|---|---|---|
| Phase 5 | Anthropic | 0.0481310 |
| Phase 8 | Voyage | 0.0087384 |
| Phase 9 | Anthropic | 0.1222718 |
| **Total** | | **0.1791412** |

**Remaining under the $25 cap: about $24.82.** No AWS cost.
