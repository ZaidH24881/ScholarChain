# Phase 5 rulings 17 (human, after work order 34; recorded by orchestrator)

1. **Pre-run hardening.**
   - Prices must be above 0 whenever calls are enabled.
   - `--execute` refuses to run if `ANTHROPIC_LOG` is set or if the key variable is missing.
   - Invalid or truncated replies are never cached.
   - Cache hits are marked in the decision.
   - All other minor findings are carry-overs.
   - Agents run narrow sbt; the orchestrator then runs the full check.
2. **Dry-run settings.**

   | Setting | Value |
   |---|---|
   | provider | `anthropic` |
   | model | `claude-haiku-5-5` |
   | `cost.input-usd-per-mtok` | 0.10 |
   | `cost.output-usd-per-mtok` | 0.50 |
   | `cost.max-output-tokens` | 1024 (adaptive thinking counts as output) |
   | `cost.max-run-usd` | 1.00 |
   | `llm-max-calls` | 60 |

   The prices are Anthropic's published Haiku 5.5 prices for prompts under 100k tokens: https://platform.claude.com/docs/en/about-claude/pricing.
3. **Scope of the first real run.**
   - Only the pairs in the frozen v4 queue (both splits) that the policy sends to adjudication, so that the LLM-adjudicated path can be scored against the human labels.
   - The model never sees the labels.
   - If the tool cannot scope the run to a pair list, report what change that needs.
4. **Next steps.**
   - After the hardening passes the full check, run the dry run with these settings.
   - Report eligible pairs, planned calls, per-call cost, and the total estimate.
   - Then stop for the human security review.
   - Do not commit.

## Orchestrator plan

The `AdjudicationMain` CLI has no pair-list option, so scoping needs a change. The plan:

- **Work order 35 (`domain-engineer`, core).** Add the validation that prices must be > 0 when `llm-max-calls > 0`.
- **Work order 36 (`entity-resolution-engineer`).**
  - The remaining hardening items from item 1.
  - A `--queue <full queue TSV>` scope option on `review/AdjudicationMain`. The tool reads only the candidate IDs from the unlabelled full queue (`review-queue-v4.tsv`). It never reads the labelling copy or a joined file, so labels cannot reach the prompt.
- **Then:** the orchestrator runs the full check, then the dry run.
