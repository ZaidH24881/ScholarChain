# Phase 9, work order 09: final narrow re-review of F1 (and F2)

Owner: `code-reviewer`
Issued by: orchestrator, 2026-11-18
Read-only. Scope:
- Is F1 from `work-order-07-report.md` closed?
- Is the F2 test real?
- Did the repair add a new major?

Do not re-raise recorded minors F3 and F4 (rulings-05 item 3) or the R7 partial-name limit (rulings-05 item 2). Under rulings-05 item 4, this is the last review round of Phase 9. A further major goes to the human.

## Read
- `docs/agent-runs/phase-09/work-order-07-report.md` (F1, F2)
- `rulings-05.md`
- `work-order-08-report.md` (the repair, the subject-tie table, and the tests)

## Changed files
- `modules/rag/src/main/scala/scholarchain/rag/runtime/Verification.scala` (mainly lines 229-352 and the rule header 21-45)
- `modules/rag/src/main/scala/scholarchain/rag/runtime/Model.scala` (comment at 171-175)
- New: `modules/rag/src/test/scala/scholarchain/rag/RuntimeVerifierSubjectSuite.scala`

## Evidence (you cannot run commands)
- `check-05-evidence.txt`: full `sbt -batch check` after the repair. Exit 0, 08:26:04 to 08:32:18, 363 s. Rag 90 tests; core 567; storage 173 (1 skipped); 301, 57, 118, 47 and 4 tests in the other projects. 0 failed.
- `gold-plans-final-evidence.txt`: the orchestrator's no-key gold-plans run on the final code. `passed=true plan=1.0 resolution=1.0 values=1.0 semantic_topk=0.9166666666666666 abstention=1.0 injection=1.0 verified_claims=0.9767441860465116 claims={"UNSUPPORTED":2,"VERIFIED":84} provider_calls=0`. This is identical to WO 06.

## Questions
1. Is F1 closed for each variant?
   - (a) a neighbour communityId presented as membership;
   - (b) a TEAM_SIZE work that is not in maximumTeamWorkIds;
   - (c) a cross-subject communityId or componentId.

   Give file:line evidence for each.
2. Would the three required tests (:72, :120, :154) and the F2 tests (:205, :225) fail against the WO 06 code?
3. Is there a new major? For example:
   - a subject definition ("first researcherId") that misattributes some fact kind, so a wrong value verifies;
   - a LINKS_INTO_COMMUNITY marker that a membership claim can carry to bypass the tie.
4. Return APPROVE or REQUEST_CHANGES. Give each finding with its severity, file:line, failure input and owner.
