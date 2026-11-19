# Phase 9 rulings 09 (orchestrator, 2026-11-18)

**Human instruction (verbatim):**

> "Re-review scope: only the F8 fix (a number's time range must match its fact's, including comparison deltas and mention counts) and regressions from it. No new search for older gaps. Any finding outside that scope is recorded as a known failure mode and carried over, not repaired. On APPROVE, give me the --execute benchmark commands and the dry-run cost."

1. The work order 15 re-review is limited to the F8 repair from work order 14, and to regressions it causes. Regressions include changes made in that work order: the field-coverage guard, the typed comparison windows, and the onAnchor test.
2. A finding outside that scope is recorded as a known failure mode and carried over to rag-engineer. It is not repaired in Phase 9.
3. On APPROVE, the orchestrator runs a fresh `--dry-run` on the final code. It then gives the human the `--execute` commands with the dry-run worst-case cost.
