# Phase 5 rulings 16 (human, after work order 32; recorded by orchestrator)

1. **Label corrections.**
   - The human re-reviewed the flagged pairs and corrected only clear errors.
   - Every change is logged in `docs/agent-runs/phase-05/label-corrections.md`. Only labels and notes were changed.
   - Five pairs changed from `same` to `different`: `erp:08956e46…`, `erp:14662fd2…`, `erp:5d159794…`, `erp:6e841eae…`, and `erp:8e58047d…`.
   - These pairs were not changed:
     - the calibration row in the same-work stratum;
     - `erp:2002bbc8…`;
     - `erp:32c9fd00…`.
2. **Re-run with before and after.**
   - Re-run the join and the evaluation.
   - Report metrics both before and after the corrections.
   - State in the report that corrections were limited to pairs flagged by the evaluation, which is a possible source of bias.
3. **Thresholds.**
   - Do not change thresholds now.
   - Report the calibration suggestion of 0.60 as sensitivity analysis only.
4. **Code review.** After the re-run, one `code-reviewer` review covers work orders 26 and 28 to 31, plus the evaluation.
5. **Adjudication before phase close.**
   - The instructor requires the adjudication workflow to be tested before the phase closes.
   - After the review, the orchestrator prepares the dry-run cost estimate for the unresolved and LLM-band pairs.
   - The human then does the security review and sets the key.
6. **Phase-close batch.** The `factory-engineer` batch is approved as listed:
   - the SubagentStop concurrency fix;
   - role-file tool lists;
   - the `sbt check` description;
   - the guard's `(` false positive.
7. **Do not commit.**
