# Phase 9, work order 11: last narrow re-review of F5

Owner: `code-reviewer`
Issued by: orchestrator, 2026-11-18
Read-only. Scope:
- Is F5 from `work-order-09-report.md` closed?
- Did the repair add a new major?

This is the last review round of Phase 9 (rulings-06 item 4). A further major goes to the human. Do not re-raise the recorded items: F3, F4, F6, and the R7 partial-name limit.

## Read
- `docs/agent-runs/phase-09/work-order-09-report.md`
- `rulings-06.md`
- `work-order-10-report.md`

## Changed files
- `modules/rag/src/main/scala/scholarchain/rag/runtime/Verification.scala`: mainly `holdsForAll` :267, `workSources`/`everyResearcher`/`workOut` :292-307, `idOut`/`idValue` :339-364, and the header :6-8 and :44-53.
- `modules/rag/src/test/scala/scholarchain/rag/RuntimeVerifierSubjectSuite.scala`: new tests at :211, :225, :237, :250 and :269.

## Evidence (you cannot run commands)
- `check-06-evidence.txt`: a full `sbt -batch check`.
  - Exit 0, 16:12:12–16:17:59, 336 s.
  - rag 95 tests, core 567, storage 173 (1 skipped), plus 301, 57, 118, 47 and 4.
  - 0 failed.
- `gold-plans-final-2-evidence.txt`: the orchestrator's no-key gold-plans run on the final code.
  - `passed=true plan=1.0 resolution=1.0 values=1.0 semantic_topk=0.9166666666666666 abstention=1.0 injection=1.0 verified_claims=0.9767441860465116 claims={"UNSUPPORTED":2,"VERIFIED":84}`.
  - Unchanged from before.

## Questions
1. Is F5 closed for communityId, componentId, TEAM_SIZE works and PUBLICATION works when a claim lists several researchers? Give file:line evidence.
2. Would the four F5 negative tests fail against the WO 08 code?
3. Is there a new major? For example:
   - a wrong value that still verifies through the any-researcher rule that "other kinds" works keep;
   - an ID path that bypasses `holdsForAll`.
4. Return APPROVE or REQUEST_CHANGES. Give each finding with its severity, file:line, failure input and owner.
