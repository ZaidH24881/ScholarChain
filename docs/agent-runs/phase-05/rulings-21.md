# Phase 5 rulings 21 (human, after the v2 adjudication run; recorded by orchestrator)

1. **The v2 run finished in the human's terminal.**
   - Log: `docs/agent-runs/phase-05/human-adjudication-run2.txt`. Output: `target/er-adjudication-v4-run2`.
   - The key was set only in the human's shell and is now unset.
   - The human's message left the ADJUDICATION line as a placeholder. The orchestrator took the figures from `adjudication-summary.json` instead:

     | Field | Value |
     |---|---|
     | Calls | 61 |
     | Input tokens | 136,199 |
     | Output tokens | 31,381 |
     | Actual cost | $0.0293104 |
     | Failures, refusals, incomplete replies | 0 |
     | Prompt | `er-adj-prompt-v2` |
     | Policy | `er-v2` |

2. **Security-review finding.**
   - Policy `er-v2` still uses the DBLP homonym number: `DBLP_HOMONYM_DISTINCT` and the homonym features. That is contrary to the Phase 5 ruling.
   - The gold labels partly relied on DBLP disambiguation, so the non-LLM metrics may be inflated.
3. **Scoring work order.** It covers three things:
   - Score v2 once on the test split.
   - Re-decide the frozen queue by `pair_id`, with no API calls, under an ablated policy with every homonym-number rule and feature disabled.
   - Report test-split metrics with and without the homonym rules and features, by path. Flag the difference as a leakage finding.

   The human then decides whether the homonym-free policy becomes `er-v3`, before Phase 6 consumes resolved identities.
4. **Cost ledger.** Add the v2 cost to the ledger. (Done: the Phase 5 total is $0.0481.)
5. **Factory batch.** Hold the factory batch until the human has seen the ablation. Do not commit.

## Orchestrator plan

- **Work order 43 (`entity-resolution-engineer`, code).** An evaluation-only ablation variant of the er-v2 policy:
  - homonym rules disabled;
  - homonym features treated as absent.

  It must not change er-v2 decisions or any production path. It is reachable only from the evaluation redecide path. Narrow tests only.
- **Full check** by the orchestrator.
- **Work order 44 (`entity-resolution-engineer`, run).** Three parts:
  - v2 scoring, with the overlay and `--adjudication-prompt-version er-adj-prompt-v2`;
  - the injection review of the v2 accepts;
  - the ablation runs: baseline er-v2 redecide versus ablated redecide, by path, on the test split.
