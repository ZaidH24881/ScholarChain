# Phase 9, work order 13 report (code-reviewer, last re-review, full sweep), transcribed by the orchestrator

VERDICT: REQUEST_CHANGES. Under rulings-07 item 4, the remaining major goes to the human.

## F7 and the sweep
- **F7 is closed for METRIC_VALUE, BRIDGE, COMPARISON and TIME_WINDOW.** `workKinds` (:370-373) and `workSources` (:377-381) feed `tied` (:342-347), which in turn feeds `holdsForAll` (:327-332). The test at RuntimeVerifierSubjectSuite.scala:301-315 covers this.
- **Every row of the coverage table is correct.**
- **No "any researcher" fallback decides a match.** The `about`/`relevant` uses that remain only pick between Conflict and NotFound, pick titles, or narrow sources.
- **The assumptions do not let a wrong value verify.** The reviewer checked three: that every PATH node counts as an end, that pair quantities keep the M2 anchor, and that work source kinds are chosen by claim kind.

## Findings
- **F8, major. A quantity's `windowName` is not tied when the fact quantity has no window. This predates WO 12; it comes from the M2 quantity code.**
  - Where: Verification.scala:261 (`fq.derived || fq.window.forall(...)`), :266, and :497-501 (`allowedNumbers` adds the quantity window's years).
  - Failure (a): a COMPARISON delta (derived, window None) carries `windowName: "2000-2009"`, and the text says "Between 2000 and 2009 … changed by <delta>". It is VERIFIED.
  - Failure (b): an IDENTITY MENTION_COUNT carries a made-up window. It is also VERIFIED.
  - Claim-level `windowName` is not affected. Gold-plans does not exercise this path, but the v2 prompt asks the model for `windowName` on every quantity.
  - Repair direction: reject a non-null quantity window when the matched fact quantity has no window. For deltas, require a null window or one of the comparison's two windows, carried in typed form. Add negative tests for (a) and (b).
  - Owner: rag-engineer.
- **Minor.** The claim that a value with no tie "does not compile" covers only the `CheckedValue` enum. The fields of `ClaimValues` and `ClaimQuantity` are not tied to it, and F8 is a live example of that gap.
- **Minor.** The pair branch of `onAnchor` (:247) has no test that fails without it, because `sameEnds` already enforces the same rule.

## Commands run
18 calls, all Read, Grep or Glob.
