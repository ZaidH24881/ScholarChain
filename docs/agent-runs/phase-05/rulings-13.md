# Phase 5 rulings 13 (human, after work order 27; recorded by orchestrator)

1. **Work order 27 is re-issued.**
   - The work order 27 refusal is accepted as the known false positive.
   - Work order 27 is re-issued to a fresh `domain-engineer` as work order 30. It carries the earlier survey and an explicit ban on `(` and `>` in search patterns.
2. **Standing rule for the rest of Phase 5.**
   - When the guard refuses a command only because a read-only search pattern contained a banned character, treat it as this known false positive.
   - In that case the orchestrator re-issues the work to a fresh agent, restates the ban, and does not ask the human.
   - Each such case is recorded in the work-order report.
   - Any other refusal still stops for a human ruling.
3. **Documented exception to the no-Scala-defaults rule.** The trailing nested field `adjudication: AdjudicationConfig = AdjudicationConfig.Disabled` is accepted.
4. **Next steps.**
   - After work order 30, run work orders 28 and 29, then the full check.
   - No real API call runs.
   - Do not commit.
