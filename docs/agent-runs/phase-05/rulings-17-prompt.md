Rulings on work order 34:

Yes, do the pre-run hardening: prices must be above 0 whenever calls are enabled; --execute refuses if ANTHROPIC_LOG is set or the key variable is missing; invalid or truncated replies are never cached; cache hits are marked in the decision. Other minors are carry-overs. Narrow sbt, then your full check.
Dry-run settings: provider anthropic; model claude-haiku-5-5; cost.input-usd-per-mtok 0.10 and cost.output-usd-per-mtok 0.50 (Anthropic’s published Haiku 5.5 price for prompts under 100k tokens, https://platform.claude.com/docs/en/about-claude/pricing); cost.max-output-tokens 1024, because adaptive thinking counts as output; cost.max-run-usd 1.00; llm-max-calls 60.
Scope of the first real run: only the pairs in the frozen v4 queue (both splits) that the policy sends to adjudication, so the LLM-adjudicated path can be scored against my labels. The model never sees the labels. If the tool can’t scope to a pair list, report what change that needs.
After the hardening passes the full check, run the dry run with these settings and report eligible pairs, planned calls, per-call cost, and total estimate. Then stop for my security review. Do not commit.
