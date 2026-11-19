# Phase 9, work order 09 report (code-reviewer, final narrow re-review), transcribed by the orchestrator

VERDICT: REQUEST_CHANGES. Under rulings-05 item 4, the remaining major goes to the human.

## F1 and F2
- **F1, closed for single-researcher claims:**
  - (a) A neighbour communityId presented as membership: Verification.scala:250-261 and 309-311.
  - (b) A TEAM_SIZE work that is not in maximumTeamWorkIds: Verification.scala:275-277 and 288, with GraphStages.scala:92.
  - (c) A cross-subject ID, closed only when `researcherIds` lists the subject alone (see F5).
- **F2, closed:** NameFold folding at Verification.scala:342-355, covered by the tests at :205 and :225.
- **Tests:** :72, :120, :154 and :225 would fail against the WO 06 code. :205 would pass against the WO 06 code, but it fails if R7 is removed.
- **Subject definition:** no fact kind is misattributed.

## Findings
- **F5, major (residual of F1(c), and of the TEAM_SIZE and PUBLICATION ties).**
  - Where: Verification.scala:245-246. `about` accepts a fact about *any* claim researcher. `researcherIds` comes from the model (Synthesis.scala:92), and R7 does not limit extra IDs.
  - Failure: a COMMUNITY claim lists researcherIds [Ada, Wen1], cites both researchers' COMMUNITY facts, and gives Wen1's communityId. It comes back VERIFIED, although Ada is not in that community. The same lever works for componentId, TEAM_SIZE works and PUBLICATION works.
  - The new tests all use single-researcher claims, and gold-plans cannot show this.
  - Repair direction: a single-valued ID must hold for every claim researcher (or for one declared subject); fail safe otherwise; add a test with [Ada, Wen1].
  - Owner: rag-engineer.
- **F6, minor.**
  - Failure: a claim's text says "belongs to community N" while it carries a correct LINKS_INTO_COMMUNITY quantity. It verifies on its structured value.
  - This is the accepted limit that prose meaning is not checked (WO 08 risk 5).

## Evidence
- check-05 lines confirmed by grep.
- Gold-plans evidence taken from the work order summary.
- No test exercises F5.

## Commands run
14 calls, all Read or Grep.
