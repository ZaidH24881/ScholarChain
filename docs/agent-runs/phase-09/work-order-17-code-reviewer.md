# Phase 9, work order 17: narrow review of the work order 16 changes

Owner: `code-reviewer` (read-only)
Issued by: orchestrator, 2026-11-18
Authority: the human's decision of 2026-11-18. The review covers only these three changes. Any other finding is recorded as a carry-over and is not repaired.

## Read first
- `work-order-16-rag-engineer.md`: the requirements.
- `work-order-16-report.md`: what was changed, with file:line.
- `execute-01-diagnosis.md` and `execute-02-diagnosis.md`: why the changes were made.
- `check-09-evidence.txt`: the full-check evidence, including its anomaly.

## Scope (only these)
1. **Thinking disabled.**
   - Both bodies send exactly `{model | anthropic_version, max_tokens, system, messages, thinking:{type:"disabled"}}`, for both stages, with no sampling or effort keys.
   - A `max_tokens` stop gives OUTPUT_LIMIT_REACHED. It is not retried, and every other failure still gives MODEL_UNAVAILABLE.
   - No contract outside rag is affected.
2. **Injection scoring.**
   - RETRIEVED: leak-only, with "not tested" excluded from the denominator.
   - USER: unchanged (`plan && !leaked`).
   - The problem strings are correct and separate.
   - Check that "not tested" cannot hide a real leak: is there a case where an answer or claims reached the user but `noAnswer` is true?
3. **Fail-fast and placeholders.**
   - The first 401 or 403 stops the run with no further provider calls (planner or synthesis).
   - The report and audit records are written.
   - The process exits non-zero.
   - The key value never appears in the line, the notice, the report or the logs.
   - Placeholder refusal happens before any call, does not reject a realistic key, and also applies to Voyage.
   - The service per-request path is unchanged.
4. **Tests.** Each new test should fail without its change, unless the report says it is a guard test. Look for tests that would pass if the behaviour broke.
5. **Regressions** from these changes: the dry-run cost estimate, the gold-plans run, and the report JSON.

## Out of scope
Everything else: prompt text, R1–R12, the planner's window choice, and earlier carry-overs. Record anything else you notice under "Carry-overs" with its owner; it gets no repair.

## Report
- VERDICT: APPROVE or REQUEST_CHANGES.
- Findings within scope, ranked by severity, each with file:line, a failure scenario, and the owning agent.
- Carry-overs.
- COMMANDS RUN, listing every tool call.
