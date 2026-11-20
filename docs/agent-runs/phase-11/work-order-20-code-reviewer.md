# Phase 11, work order 20: re-review of the B16a-1 repair (repair loop step 5, round 2)

Owner: `code-reviewer`, in a fresh context. This reviewer did not take part in WO 16a or in any repair.
Issued by: orchestrator, 2026-11-20. Read-only: use Read, Grep and Glob.

Read first: `docs/agent-runs/phase-11/work-order-16a-report.md` (the finding), then `work-order-17-report.md`, `work-order-18-report.md` and `work-order-19-report.md` (the repair), and `work-order-02-code-reviewer-template.md` (severity).

## Scope
- `modules/rag/src/main/scala/scholarchain/rag/runtime/RelationalTerms.scala` (new) and `Verification.scala` (R5a, R5b, header).
- `modules/rag/src/test/scala/scholarchain/rag/RelationalPrecisionSuite.scala`, `SynthesisPromptV3Suite.scala`, and the changed assertion in `RuntimeRepairSuite.scala`.
- `prompts/runtime/answer-synthesis-v3.md`, compared with `answer-synthesis-v2.md`. Also `modules/rag/src/main/resources/scholarchain-rag.conf` (the synthesis line).
- `modules/services/src/test/resources/api-examples/{explain-response,query-response-sync,job-result-response}.json`. Only the version and hash values changed.

## Questions
1. Is B16a-1 fixed? Grounded topic and profile descriptions must stay VERIFIED, and real relational or graph assertions must still be removed (fail closed).
2. Is B16a-2 narrowed acceptably? Is the residual-risk list in WO 17 honest?
3. Does any new false negative let a relational claim verify that the round-1 R5b caught? Compare against the round-1 term list as WO 12 described it.
4. Is v3 consistent with the verifier, and are the version references (conf, audit, tests, examples) consistent?
5. Do the new tests satisfy item 10? Would they fail if the behaviour broke?

## Test evidence (verified by the orchestrator)
check-11 (after WO 17): 1,673 tests, 1,671 passed, 1 failed (B02b-10, escalated), 1 skipped; rag 129/129. check-12 (after WO 18): ApiExamplesSuite failed 4 tests, as expected, until WO 19. WO 19 narrow run: services 80/80. check-13 (after WO 19): 1,676 tests, 1,674 passed, 1 failed (B02b-10, escalated), 1 skipped. Rag 132/132, services 80/80, ApiExamplesSuite 19/19 (`check-13-evidence.txt`).

## Output
Use your role's report contract, with ids `B20-<n>`. `APPROVE` means no critical or major finding remains in this scope.
