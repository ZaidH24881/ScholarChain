# Phase 9 rulings 06 (orchestrator, 2026-11-18)

Context: `work-order-09-report.md` (F5 major, F6 minor), `check-05-evidence.txt` (passed, 1,357 tests, 363 s), and `gold-plans-final-evidence.txt` (unchanged from WO 06).

1. **Human decision (AskUserQuestion, 2026-11-18): "Repair now".** F5 is repaired in work order 10 (rag-engineer).
2. **The rule.** A single-valued ID (`communityId`, `componentId`) or a work value counts as a match only when it holds for every researcher in the claim's `researcherIds`. It must sit on a cited fact about each of those researchers, with the subject ties of work order 08 (WO 08 report). If the claim's researchers do not all share the value, the result is NotFound, so the claim is UNSUPPORTED. That outcome is fail-safe.
   - Exception: path and edge facts are about every end, and their pairwise values keep their current rules.
   - A shared community claim ("A and B are in the same community") verifies only when both researchers' membership facts carry that community ID.
3. **F6 is a known failure mode**: prose meaning is not checked against structured values.
4. **Process.** After the repair, the orchestrator runs the full check and the gold-plans run, then a narrow re-review of F5 only. That re-review is the last one. Any further major goes to the human again.
