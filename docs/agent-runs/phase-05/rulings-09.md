# Phase 5 rulings 09 (human, after work order 18; recorded by orchestrator)

1. **Fix `SAME_WORK_DISTINCT_POSITIONS` now.**
   - The rule applies only to two mentions from the same source dataset, with different author positions on the same work.
   - Add tests, including the OpenAlex–Crossref same-person case.
   - If any strata change, regenerate the queue as v3:
     - keep the seed;
     - keep pair IDs where possible;
     - keep the `er-split-v1` rule;
     - labels stay empty.
2. **Policy version bump before the freeze.**
   - `domain-engineer` bumps `entity-resolution.policy-version` to `er-v2`.
   - Then `entity-resolution-engineer` matches it.
3. **One combined review.** Send work orders 17 and 18 and these fixes to `code-reviewer` as one review of the final queue.
4. **Freeze.**
   - Once the review approves, the queue is frozen.
   - After the human labels it, no policy change regenerates it.
   - Later changes are evaluated against the frozen labels.
5. **Process.** One sbt at a time. Agents run narrow tasks only; the orchestrator runs the full check. Do not commit.
