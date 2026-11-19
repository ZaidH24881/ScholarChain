# Phase 9 rulings 07 (orchestrator, 2026-11-18)

Context:
- `work-order-11-report.md`: F5 is closed. F7 is a major: the same lever reached through METRIC_VALUE, BRIDGE, COMPARISON and TIME_WINDOW claims that carry works.
- `check-06-evidence.txt`: passed, 1,362 tests, 336 s.
- `gold-plans-final-2-evidence.txt`: unchanged.

1. **The human chose "General fix now" (AskUserQuestion, 2026-11-18).** This is the third route to the same defect, so the repair is one general rule, not another per-kind patch.
2. **The general rule (subject closure).** Every value checked in `checkValues` has one explicit tie mode. Only two modes exist:
   - **(a) Single-subject facts** (every fact kind except EDGE, NO_EDGE, PATH and NO_PATH). The value must be anchored to a named researcher, or it must hold, through `holdsForAll`, for every researcher in `researcherIds`. No per-claim-kind exception is allowed. This covers works, communityId, componentId, windows and any other non-quantity value.
   - **(b) Pairwise facts** (EDGE, NO_EDGE, PATH and NO_PATH). The value must be on a cited pairwise fact whose ends are all in the claim's `researcherIds`.

   A value with no declared tie mode is a compile-time or test-time failure, not a silent "any researcher" match. Quantities keep their M2 anchors (`researcherId`/`otherResearcherId` in `researcherIds`) and also must match a fact whose subject is that anchor.
3. **Coverage.** The work order requires a table with every value type, its tie mode, and its test. The re-review sweeps every value type against that table, not only F7.
4. **Process.** The orchestrator runs the full check and gold-plans, then gives a last re-review. A further major goes to the human with the recommendation to record it as a failure mode, since the phase has now had three repair rounds.
