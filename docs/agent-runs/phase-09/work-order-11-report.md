# Phase 9, work order 11 report (code-reviewer, last narrow F5 re-review), transcribed by the orchestrator

VERDICT: REQUEST_CHANGES. One major remains; under rulings-06 item 4 it goes to the human.

## F5
F5 is closed for communityId, componentId, TEAM_SIZE works and PUBLICATION works when a claim lists several researchers:
- `holdsForAll` is at Verification.scala:267-272.
- Every ID path goes through `idValue` (Verification.scala:351-356, 368-369).
- The work rule is at Verification.scala:296-311.

The four F5 negative tests would fail against the WO 08 code. This is by analysis; the tests were not run against that code.

## Finding F7 (major, residual of F5 through another claim kind)
- **Where:** Verification.scala:300 (`case _ => (own, own.flatMap(_.works))`), :302-303 (`everyResearcher` covers only TEAM_SIZE and PUBLICATION), and :311. The header at :49-50 wrongly calls the "other kinds" works pairwise.
- **Failure input:** a METRIC_VALUE claim (BRIDGE, COMPARISON and TIME_WINDOW claims work the same way) with:
  - `researcherIds` [Ada, Wen1];
  - citations of both METRIC facts;
  - `works` set to Wen1's maximum-team work.

  The result is VERIFIED, although that work is not on any fact about Ada. METRIC facts carry `maximumTeamWorkIds` as their works (GraphStages.scala:92).
- **Repair direction:** apply `holdsForAll` to every work whose source fact is not pairwise, whatever the claim kind, and add a test for a METRIC_VALUE claim with [Ada, Wen1].
- **Owner:** rag-engineer.

## Not re-raised
F3, F4, F6, and the R7 partial-name limit.

## Commands run
13 calls, all Read or Grep.
