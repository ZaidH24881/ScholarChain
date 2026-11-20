# Phase 11, work order 22: re-review of round 3 on B04-1 (B20-1 to B20-3). This is the final round under R9.

Owner: `code-reviewer`, in a fresh context that has not reviewed WO 16a or WO 20.
Issued by: orchestrator, 2026-11-20. Read-only: use Read, Grep and Glob.

Read first: `docs/agent-runs/phase-11/work-order-16a-report.md`, `work-order-17-report.md`, `work-order-20-report.md` (the findings), `work-order-21-report.md` (the repair), and `work-order-02-code-reviewer-template.md` (severity).

## Scope
- `modules/rag/src/main/scala/scholarchain/rag/runtime/RelationalTerms.scala`
- `modules/rag/src/main/scala/scholarchain/rag/runtime/Verification.scala`, the R5a and R5b paths only
- `modules/rag/src/test/scala/scholarchain/rag/RelationalCoverageSuite.scala` and `RelationalPrecisionSuite.scala`

## Questions
1. Is B20-1 closed? Check every input listed in WO 20 when the bundle names are passed in.
2. Does any input from B16a-1 come back, meaning grounded topic or profile text gets removed? Check the benign corpus and the WO 16a examples.
3. Are B20-2 and B20-3 closed, or acceptably narrowed?
4. Is the residual-risk list in the RelationalTerms.scala header honest and complete for the classes you can find?
5. Do the tests meet review item 10?
6. Is a lexical R5b, with this documented residual risk, acceptable as a fail-closed backstop? Or is a structural rule needed, which would be a claim-contract change that the human would have to rule on?

This is the last allowed round. If a critical or major finding remains, the orchestrator escalates to the human (R9). State clearly whether a further lexical repair could reasonably close it, or whether the remaining risk is inherent to the lexical approach.

## Test evidence
check-14 (after WO 21): 1,682 tests, 1,680 passed, 1 failed (B02b-10, escalated), 1 skipped. rag 138/138, services 80/80, adversarial 189/190 (`check-14-evidence.txt`).

## Output
Use your role's report contract, with ids `B22-<n>`.
