# Phase 9 rulings 08 (orchestrator, 2026-11-18)

Context:
- `work-order-13-report.md`: F7 closed and the sweep sound, but F8 is a major (a quantity's `windowName` is not tied), and two related minors were found.
- `check-07-evidence.txt`: passed, 1,366 tests, 327 s.
- `gold-plans-final-3-evidence.txt`: unchanged.

1. **Human decision (AskUserQuestion, 2026-11-18): "Fix and re-review".** Work order 14 (rag-engineer) repairs F8. One more narrow re-review follows.
2. **The rule.** A quantity's `windowName` is a checked value with a declared tie:
   - For a fact quantity that has a window, the quantity's window must equal it. This is already the rule.
   - For a fact quantity with no window, other than a derived delta, a non-null quantity window makes the claim UNSUPPORTED.
   - For a derived comparison delta, the window must be null or one of the comparison's two windows. Those windows are carried in typed form on the fact; they are not parsed from `detail`.

   A rejected quantity window also removes its years from `allowedNumbers`.
3. **The minors go into the same work order, because they are the root cause of the repeated findings.**
   - Add a test-time guard: it compares the field names of `ClaimValues` and `ClaimQuantity` (for example through `productElementNames` on sample instances, or an explicit list checked against the case-class arity) with the declared tie map. A new field with no tie must fail the test.
   - Add a negative test for the pair branch of `onAnchor`, using a hand-built fact.
4. **Process.** The orchestrator runs the full check and gold-plans. Then a narrow re-review of F8 and the guard. That is the last round: any further finding is recorded as a known failure mode and carried over, with no further repair in Phase 9.
