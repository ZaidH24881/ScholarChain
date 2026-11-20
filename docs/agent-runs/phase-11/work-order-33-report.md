# Phase 11, work order 33 report (domain-engineer): er-v4 in core config. Archived and summarized by the orchestrator, 2026-11-20.

STATUS: BLOCKED-ON (orchestrator: full sbt check pending). No refusals.
OWNER: domain-engineer

Changes:
- `scholarchain-reference.conf:185`: `policy-version = "er-v4"`. The comment now cites `human-rulings.md` rulings 1 and 2 and `modules/entity-resolution/POLICY-AMENDMENTS.md`, and says er-v4 supersedes er-v3.
- `src/test/resources/scholarchain-no-hadoop.conf:50`: `er-v4`.
- `EntityResolutionConfigSuite.scala:260` and `AdjudicationConfigSuite.scala:110` now assert the er-v4 default.
- Left unchanged on purpose:
  - validation-only literals;
  - composite strings in the frozen wire fixtures (`graph-v1+er-v3+...`). These are example data, not config defaults.

Results:

| Suite | Total | Failed |
|---|---|---|
| `core/test` | 623 | 0 |
| `entityResolution/test` (no environment override) | 317 | 0 |
| `MatchPolicyAdversarialSuite` | 11 | 1 |

`scalafmtCheckAll`: success.

The 9 version refusals are gone. The remaining failure:
- **Test:** "9. two different people with one common name on one work are REJECTED by the same-work rule" (`MatchPolicyAdversarialSuite.scala:491`).
- **Expected** `rulesFired == Vector("SAME_WORK_DISTINCT_POSITIONS")`; **got** `Vector("SAME_WORK_DISTINCT_POSITIONS", "COAUTHOR_COLLISION_UNCORROBORATED")`.
- The outcome and path are unchanged: REJECTED, DeterministicBibliographic.

## Orchestrator disposition
WO 28 says it added the ruling 2 gate code to `rulesFired` on purpose, as a full diagnostic list. For this pair the uncorroborated collision is a true fact. The new list is therefore the correct er-v4 value.

Updating the test to the new exact list keeps exact equality, so it is not a weakening under R6. Routed to test-engineer in WO 32.

Fixture example strings that mention er-v3 stay as frozen example data. Changing them would be a separate decision.
