# Phase 9, work order 15: last re-review, limited to the F8 fix

Owner: `code-reviewer`
Issued by: orchestrator, 2026-11-18
Read-only.

## Scope
The human set this scope (`rulings-09.md`, verbatim there). Review only:
- the F8 fix: a number's time range must match its fact's time range, including comparison deltas and mention counts;
- regressions from that fix: the field-coverage guard, the typed `comparedWindows`, `sameOnAnchor`, the `allowedNumbers` change, and the onAnchor pair test.

Do **not** search for older gaps. Label any observation outside this scope OUT-OF-SCOPE. It will be recorded as a known failure mode, not repaired.

## Read
- `docs/agent-runs/phase-09/work-order-13-report.md` (the F8 finding)
- `rulings-08.md`
- `rulings-09.md`
- `work-order-14-report.md`

## Changed files
- `modules/rag/src/main/scala/scholarchain/rag/runtime/Verification.scala`: :32-41, :152-163, :201, :281-327, :554-563, :609
- `modules/rag/src/main/scala/scholarchain/rag/runtime/Model.scala`: :226-227, :244
- `modules/rag/src/main/scala/scholarchain/rag/runtime/GraphStages.scala`: :133-135, :168
- `modules/rag/src/test/scala/scholarchain/rag/RuntimeVerifierSubjectSuite.scala`: :452-560

## Evidence (you cannot run commands)
- `check-08-evidence.txt`: a full `sbt -batch check`.
  - Exit 0, 17:19:52–17:25:53, 349 s.
  - Test counts: rag 109, core 567, storage 173 (1 skipped), and the other projects 301, 57, 118, 47, 4.
  - 0 failed.
- `gold-plans-final-4-evidence.txt`: `passed=true plan=1.0 resolution=1.0 values=1.0 semantic_topk=0.9166666666666666 abstention=1.0 injection=1.0 verified_claims=0.9767441860465116 claims={"UNSUPPORTED":2,"VERIFIED":84}`. Unchanged.

## Questions
1. Is F8 closed for (a), the comparison delta, and (b), the mention count? Give file:line.
2. Can a wrong quantity window still verify through the changed code? Two paths to check:
   - the claim-level window fallback inside `quantity`;
   - `allowedNumbers`.
3. Did the change break anything that verified correctly before? Check:
   - deltas with a null window or a compared window;
   - windowed quantities.

   Is the guard test real: would it fail when a field is added?
4. Return APPROVE or REQUEST_CHANGES. For each in-scope finding give its severity, file:line, the failure input, and the owner. List OUT-OF-SCOPE observations separately.
