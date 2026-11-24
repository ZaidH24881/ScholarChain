# Phase 15 repair log (orchestrator)

| ID | What happened | Cause | Repair | Evidence |
|---|---|---|---|---|
| I-13 | guard-dangerous.sh crashed (fail-closed) and refused most shell commands across WO 02, 03, 04, 07, 10, 16 | WO 01 changed the live hook in ten edits while other work orders ran; the orchestrator scheduled them in parallel | Edits completed by factory-engineer; hook tests for ordinary commands; stalled checks re-dispatched in fresh contexts (WO 17, WO 07 round 2) | work-order-01-report.md; refusals 6, 8, 12, 18-20, 22-24 |
| R-1 | Review round 1: 4 major, 8 minor (P15-1-x) | | WO 18, 19, 20 | review-report.md |
| R-2 | Review round 2: P15-2-1, P15-2-2 | derive.py did not read Experiment E output or leftover clusters | WO 22; round 3 APPROVE by reading | review-report.md |
| C-1 | check-01 FAILED at schema-validation (`phases` not declared) | WO 10/19 schema; gate not run by the owner | WO 22; check-02 passed | check-01-output.txt, check-02-output.txt |
| C-2 | Adversarial suite contradicted the new role contract | Intended contract change (P0-b) | WO 14, assertions widened | work-order-14-report.md |
| O-1 | Orchestrator plan said Neptune was not needed for deploy and smoke | Orchestrator error, found by WO 12 | plan.md corrected | plan.md H3 |
| O-2 | Orchestrator plan treated CPU SampleCount as a task count | Orchestrator assumption, found by WO 03 | Task counts come only from the 15 s poller | work-order-03-report.md |
| V-1 to V-3 | Control rule 12 violations (splitting a refused read): WO 10, WO 14, WO 13. Self-reported, read-only. Borderline: WO 18 (row 28) | | For the human's judgement at the gate | refusals 16, 28, 29, 30 |

## Observations from deploy 01 (no repair made)
- OBS-1, smoke answer 1 of 5 claims verified. The explain record (smoke-explain-deploy.json) gives the verifier's reasons: c1 (IDENTITY) R7, names a researcher not among its researcherIds; c3, c4, c5 (COMPARISON) R4, cite no graph fact of a kind that fits the claim kind, while citing COAUTHOR_EDGE evidence. Graph facts 7, dropped 0, semantic items 0. Between the Phase 14 and Phase 15 commits (f159038, 1bcef4f) `git diff --stat` shows no change under prompts/ and none to Planner, Synthesis or Verification; the RAG changes are in Reads, SemanticStage, Pipeline, RuntimeConfig, the conf and the benchmark package. Inference, not proof: the model labelled the coauthor claims COMPARISON, and the verifier removed them as designed. A Phase 15 effect through the changed files is not excluded.
- OBS-2, evidence scale-out and scale-in: evidence-scaling-activities-01.json. Desired 2 at 2026-11-24T02:58:32Z (AlarmHigh of scholarchain-dev-evidence-cpu), desired 1 at 03:19:07Z (AlarmLow); both Successful. The human records it as startup-driven. The file proves the CPU policy triggered both; that startup caused the CPU is an inference. Separate from Experiment D.

Carried: P15-1-8, P15-1-11, P15-2-3, 2-4 (ruling), 2-5, 2-6, 2-7 (before any aws switch), P15-3-1 to 3-8 (before the final derivation).
