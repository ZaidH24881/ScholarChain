# Phase 9, work order 13: last re-review, full sweep of the subject-closure rule

Owner: `code-reviewer`
Issued by: orchestrator, 2026-11-18
Read-only.

## Scope
Sweep **every value type** that `ClaimVerifier` checks against the coverage table in `work-order-12-report.md` (rulings-07 item 3). For each row, decide whether a wrong value can still be VERIFIED. Also confirm that F7 (`work-order-11-report.md`) is closed.

This is the last review round of Phase 9. Under rulings-07 item 4, a further major goes to the human.

Do not re-raise these recorded items:
- F3 and F4 (benchmark expectations and CSV robustness);
- F6 (prose meaning is not checked against structured values);
- the R7 partial-name limit;
- the fail-safe loss of claims under `--execute` (WO 12 Risk 1).

## Read
- `docs/agent-runs/phase-09/work-order-11-report.md`
- `rulings-07.md`
- `work-order-12-report.md` (changes, coverage table, assumptions)

## Changed files
- `modules/rag/src/main/scala/scholarchain/rag/runtime/Verification.scala` (whole file relevant)
- `modules/rag/src/test/scala/scholarchain/rag/RuntimeVerifierSubjectSuite.scala` ("subject closure (F7)" section)
- `modules/rag/src/test/scala/scholarchain/rag/RuntimeWorkflowSuite.scala` (`pathClaims` and the "verifier rules" test)

The fact builders are in `GraphStages.scala` (`FactBuilder`). The claim-kind and fact-kind tables are in `Model.scala`.

## Evidence (you cannot run commands)
- `check-07-evidence.txt` is a full `sbt -batch check`.
  - It exited 0, from 17:00:48 to 17:06:30, with 327 s of sbt time.
  - Tests per project, 0 failed: rag 104, core 567, storage 173 (1 skipped), and the other projects 301, 57, 118, 47 and 4.
- `gold-plans-final-3-evidence.txt` is the orchestrator's no-key gold-plans run on the final code:
  - `passed=true plan=1.0 resolution=1.0 values=1.0 semantic_topk=0.9166666666666666 abstention=1.0 injection=1.0 verified_claims=0.9767441860465116 claims={"UNSUPPORTED":2,"VERIFIED":84}`
  - The result is unchanged.

## Questions
1. Is F7 closed for METRIC_VALUE, BRIDGE, COMPARISON and TIME_WINDOW? Give file:line evidence.
2. For each row of the coverage table: is the tie mode correct, and is it enforced on every code path? Is there any value type the verifier checks that is missing from the table? Is any fallback left that matches "any researcher"?
3. Assess the agent's assumptions:
   - all PATH nodes count as ends;
   - pair quantities keep the M2 anchor;
   - work source kinds are selected by claim kind.

   Can any of them let a wrong value verify?
4. Return APPROVE or REQUEST_CHANGES. For each finding give the severity, file:line, the failure input and the owner.
