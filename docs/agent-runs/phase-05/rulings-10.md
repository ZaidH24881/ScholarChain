# Phase 5 rulings 10 (human, after work order 22; recorded by orchestrator)

1. **Queue v4.**
   - Add a cross-source researcher stratum and a `SAME_WORK_DISTINCT_POSITIONS` stratum.
   - Keep the seed, the existing pair IDs, and the `er-split-v1` rule.
   - Labels stay empty.
2. **Definition of "same work".**
   - A preprint and its published version are the **SAME** work.
   - A conference paper and its extended journal version are **DIFFERENT** works.
   - Record this in the labelling guide and the policy docs. Labels follow this definition.
   - The guide wording must not lean toward any predicted answer.
3. **Repair bundle.** Approved for `entity-resolution-engineer` as a single work order:
   - sampling-weighted evaluation: weight = available/selected per stratum, plus per-stratum reporting;
   - neutral wording in the labelling guide;
   - a labelling copy without the provisional, score, path, rule, reason, and feature columns, joined back by `pair_id`;
   - additions to the leakage guard;
   - recompute the split from `pair_id`, and re-decide predictions by `pair_id`, so later policies can be evaluated against frozen labels;
   - the LLM-eligibility fix;
   - documentation of empty strata and the backfill.
4. **Generic-title work rule.** Carried over. It is required before any scale-up run.
5. **Freeze checksums.** The human runs `shasum -a 256` on the final queue files at freeze time.
6. **Final check and review.**
   - Run the full sbt check, then one fresh `code-reviewer` review of the final queue.
   - This is the last review before the freeze. It is blocked only by a major finding that would force relabelling. Everything else becomes a carry-over.
   - One sbt at a time. Do not commit.
