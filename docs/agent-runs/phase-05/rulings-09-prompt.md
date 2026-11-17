Rulings on work order 22:

Build queue v4: add a cross-source researcher stratum and a SAME_WORK_DISTINCT_POSITIONS stratum, keeping the seed, existing pair IDs, and the er-split-v1 rule. Labels stay empty.
Definition of “same work” (record it in the labeling guide and the policy docs): a preprint and its published version are the SAME work; a conference paper and its extended journal version are DIFFERENT works. Labels follow this definition, and the guide wording must not lean toward any predicted answer.
Approve the full repair bundle for entity-resolution-engineer in one work order: sampling-weighted evaluation (weight = available/selected per stratum, plus per-stratum reporting); neutral guide wording; a labeling copy without the provisional, score, path, rule, reason, and feature columns, joined back by pair_id; leakage-guard additions; recomputing the split from pair_id and re-deciding predictions by pair_id so later policies can be evaluated against frozen labels; the LLM-eligibility fix; documenting empty strata and the backfill.
The generic-title work rule is a carry-over, required before any scale-up run.
I will run shasum -a 256 on the final queue files myself at freeze time.
Then the full sbt check and one fresh code-reviewer review of the final queue. This is the last review before the freeze: only a major finding that would force relabeling blocks it; everything else becomes a carry-over. One sbt at a time. Do not commit.
