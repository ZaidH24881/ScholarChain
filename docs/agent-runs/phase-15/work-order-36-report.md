# Work order 36 report: why the smoke answers abstained (rag-engineer, read-only; saved by the orchestrator after D; condensed)

STATUS: read-only investigation, no file changed. Run before D; saved after dcccef4. No CloudWatch logs were seen by any agent.

## Facts
- Same image as 03:00Z (1bcef4f, digest 4c99116d). The three recorded answers (6g, 9a, retry) have the same seven evidence IDs.
- 9a retry (05:13:08Z): ABSTAINED, MALFORMED_MODEL_OUTPUT, 2 attempts, `$.claims[0].uncertainty: longer than 300` (human's smoke log). The schema caps it at answer-synthesis-output-v2.json:121 (300); prompt v4 states no length. The same schema error appears in Phase 14's records. Three disclosures together exceed 300 characters.
- 9a (05:09:39Z, job-a200954e846c52b950331e31dbe7c2a3, q:922d9b1f8150e4fedb231a7f428352a6): ABSTAINED, reason unrecorded.
- 6g (03:00Z): PARTIALLY_SUPPORTED, 1 of 5. The R4 and R7 removals are correct per contract: edge facts have no natural claim kind, so the model labelled coauthor claims COMPARISON.
- Phase 14's 6 of 6 was one of three Stage D smokes; two ran before fixes, and c6's completeness was not checked. Not a baseline rate.
- 0 of 3 Phase 15 smokes were VERIFIED. Too few for a rate.

## Inference
Best explanation: model variance between calls. No Phase 15 path found: prompts, Planner, Synthesis and Verification are unchanged f159038 to 1bcef4f. Not strictly excluded, because model text is not stored. Nothing time-dependent in our code was found that explains it.

## Defects and candidates (no change in Phase 15)
- Pipeline.scala:286 discards SynthesisResult.attempts.
- Phase 16 candidate experiments E1 to E8 (prompt length statement, schema bound, repeated runs, claim-kind mapping for edge facts): not run. The demo query is unreliable until then.

Refusal: row 42.
