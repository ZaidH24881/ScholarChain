# Phase 5 rulings 01 (human, after work order 01; recorded by orchestrator)

1. **Carry-overs accepted as proposed.**
   - A score of exactly 0.93 is accepted and never sent to the LLM.
   - The band that reaches the LLM is [0.65, 0.93).
   - A score of exactly 0.35 is unresolved.
   - Missing ORCID/OpenAlex profile names are treated as absent.
   - TRUNCATE stays unsupported. Pairs lost when blocks are split count against coverage.
2. **Prompt location.** The adjudication prompt and its schema live in `modules/entity-resolution` resources, versioned with the scoring policy.
3. **Guard refusal.** The source-pipe refusal from work order 01 is accepted as a known false positive.
4. **Standing instruction change.** Grep and Glob are unavailable in this session.
   - For reading and searching, use the Read tool, plus plain single read-only commands (`ls`, `find`, `rg -F` with simple patterns), with no pipes and no redirects.
   - Run sbt with no pipes.
   - Stop on any refusal.
   - The role-file tool list is a carry-over for factory-engineer.
5. **Routing.** Route the domain-engineer config work now: the LLM call limit, the adjudication model ID, and loading entity-resolution settings without cloud keys. Run sbt check, then stop.
6. **Data.** The human is running the bounded fetch scripts. Do not re-issue work order 01 until the human reports the data is ready. Do not commit.
