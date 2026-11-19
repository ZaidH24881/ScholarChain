# Phase 9, work order 15 report (code-reviewer, F8-only re-review), transcribed by the orchestrator

VERDICT: APPROVE. No critical or major findings within scope.

## Answers
- **F8 closed.**
  - (a) Comparison delta. The delta is tied to the typed `comparedWindows` (Verification.scala:296-303, 313-317; GraphStages.scala:168). `allowedNumbers` (:557-564) adds a window's years only if that window is tied. The test at :468-488 fails without the fix (traced, not run).
  - (b) Mention count. A named window falls through to `else false` (:303). Test :506-522.
- **No wrong window gets through `allowedNumbers`.** It shares `sameOnAnchor` and `quantityWindowTied` with `quantity`.
- **No regressions.**
  - Null and compared delta windows behave as before.
  - Windowed quantities are equivalent to before.
  - `sameOnAnchor` is a pure extraction.
  - The guard test (:554-583) would fail if a field were added.
  - The onAnchor pair test fails without the pair branch.

## Minors (recorded as known failure modes and carried over to rag-engineer)
1. **Claim-level window on a delta.** When a delta's quantity window is null, the claim-level window is checked only by `windowOut` and not against `comparedWindows` (:306, :298). In a bundle with a METRIC fact for a third window, the delta would verify under that window. Production stages never build such a bundle (GraphStages.scala:545-554).
2. **`QuantityPart` ties are declarations only.** Nothing matches on them, so the guard proves that every field has a declared tie, not that the tie is enforced.

## Out of scope (recorded as known failure modes)
- **R9 is a set check.** Any allowed number may appear anywhere in the claim text, so a value can be paired with the wrong window in prose.
- **Delta labels.** A delta labelled with one of the two compared windows reads as if it covers only that window. Rulings-08 allows this, but the v2 prompt does not explain it.

## Evidence
- check-08, confirmed by grep: rag 109 passed and 0 failed across all projects, 349 s.

## Commands run
19 calls, all Read or Grep.
