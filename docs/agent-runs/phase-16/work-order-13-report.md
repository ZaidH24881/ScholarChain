# Work order 13 report (documentation-engineer), condensed by the orchestrator

STATUS: BLOCKED-ON human. docs/evaluation-draft.md written (groups 1, 2, 3, 5, 6, appendix, "Facts I could not find"; 4 and 7 pending). Three refusals (rows 22 to 24). Link check not run; scripts not opened. No script, sbt or docker run.

- ER: 71 of 72 Phase 5 comparisons match; the one difference is er-v3 weighted false negatives 5439.63 vs 5439.62 (rounding is an inference).
- Graph: p14 259 of 259, p8 0 of 259. All 22 small-graph test names are absent from check-06, so only suite totals are evidence. "Expected top coauthor Zhenge Jia" does not hold (Zhaoyan Shen 3, Jia tied at 2); "2 joint publications" does.
- Perf and retrieval logs: no DIFF lines (0 of 270, 0 of 42, 0 of 15).
- Factory first-pass totals: CSV rows sum to 90/79/94 (263), hand addition; the agent's corrected figure is 93/82/94 (269); the difference is not explained. The CSV is the source.
- For the reviewer: its listed unsupported claims (bootstrap unit, "Phase 00 and 01 reports were mostly searched only for status", hand-typed tables, the p99 width ratio, "wrote before the freeze", Billing attribution).
- Orchestrator note: the percentile line below is the orchestrator's addition from round 1 finding m4 (code-reviewer, who read p16_answers.py 960-964); the documentation-engineer did not report it.
- Repair round 1 done except m14 (refusal row 25).
- Percentile methods (from review finding m4, code-reviewer hand-back): p16_er, p16_retrieval and p16_perf use nearest rank; p16_graph uses order statistics 26 and 975; p16_answers interpolates linearly.
