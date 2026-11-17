# Phase 5 rulings 22 (human, after work order 44; recorded by orchestrator)

1. **Adopt er-v3 in Phase 5.**
   - er-v3 is the homonym-free policy: every DBLP homonym-number rule and feature is removed.
   - `domain-engineer` bumps `entity-resolution.policy-version` to `er-v3`.
   - `entity-resolution-engineer` makes er-v3 the default.
   - **Evaluation.** Evaluate er-v3 against the frozen labels by re-deciding by `pair_id`.
     - Reuse the v2 adjudication decisions where the cache key matches.
     - Make no new API calls.
     - The 3 newly LLM-eligible pairs stay unresolved and are reported.
   - **Reporting.**
     - The Phase 5 headline metrics are er-v3 plus adjudication v2.
     - er-v2 and the ablation are reported as the leakage finding, with the caveat that the human's labels partly relied on DBLP disambiguation.
2. **Accepted as documented findings:**
   - the 2 calibration false negatives;
   - the injection-review evidence gap (2 of 31 accepts checked against raw records);
   - the 3 pairs without a v2 decision.
3. **After er-v3 passes the full check:**
   - start the approved phase-close `factory-engineer` batch:
     - the SubagentStop concurrency fix;
     - role-file tool lists;
     - the `sbt check` description;
     - the guard's `(` false positive;
   - then a final `code-reviewer` pass over er-v3 and the batch;
   - then stop for human ratification.
4. **Do not commit.**

## Orchestrator note: interpreting "where the cache key matches"

**The problem.** The adjudication cache key is (input hash, prompt version, model, policy version). The v2 decisions carry policy version `er-v2`, so a strict key match against er-v3 would never succeed.

**What the orchestrator applies instead.** A v2 decision is reused for an er-v3-eligible pair only when all four conditions hold:

1. the er-v3 request for that pair has the **same input hash**, meaning the evidence actually sent, including `score`, is identical;
2. the prompt is the same (`er-adj-prompt-v2`);
3. the model is the same (`claude-haiku-5-5`);
4. the pair is eligible under er-v3.

The policy-version difference is allowed and recorded. Any pair whose er-v3 evidence differs is left unresolved and counted.

This is reported to the human as an interpretation.

## Sequence

| Step | Owner | What |
|---|---|---|
| Work order 45 | `domain-engineer` | Config bump to er-v3 |
| Work order 46 | `entity-resolution-engineer` | er-v3 as the default policy, plus evaluation reuse of v2 decisions |
| Full check | orchestrator | — |
| Work order 47 | `entity-resolution-engineer` | er-v3 evaluation runs |
| Work order 48 | `factory-engineer` | Phase-close batch |
| Work order 49 | `code-reviewer` | Final review |
| — | human | Ratification |
