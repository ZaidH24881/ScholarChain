# Phase 9, work order 14 report (rag-engineer, F8 repair and field-coverage guard), transcribed by the orchestrator

STATUS: BLOCKED-ON
BLOCKED-ON OWNER: orchestrator (full sbt check pending)

## Changes
- **Model.scala:226-227, :244.** `GraphFact` gains `comparedWindows: Option[(YearWindow, YearWindow)] = None`. GraphStages.scala:133-135 and :168 set it in `FactBuilder.comparison`.
- **Verification.scala:281-292.** New `sameOnAnchor`, the factored-out candidate selection.
- **Verification.scala:296-303.** New `quantityWindowTied`, the FACT_WINDOW tie. It returns:
  - true when the quantity has no window;
  - false for an unconfigured window name;
  - equality when the fact quantity is windowed;
  - one of `comparedWindows` for a derived delta;
  - false otherwise.
- **Verification.scala:305-327.** `quantity` now also requires that tie. If it fails, R10 gives `VerifierText.WindowUntied` (:201).
- **Verification.scala:554-563, :609.** In `allowedNumbers`, a quantity window's years count only when that window is tied.
- **Header.** The header text gains a "Quantity window" paragraph (:32-41).
- **Guard.** Verification.scala:152-163 adds `QuantityTie` and `QuantityPart`, which give each `ClaimQuantity` field a declared tie. The test at RuntimeVerifierSubjectSuite.scala:554 compares the `productElementNames` of `ClaimValues` and `ClaimQuantity` with `CheckedValue` and `QuantityPart`. It also checks arity and duplicates, and the explicit field lists.
- **Unchanged.** No change to the gold synthesizer, question set, prompts or schemas.

## Tests (RuntimeVerifierSubjectSuite.scala)
- **:468, F8 (a).** A delta whose window is "2000-2009" is UNSUPPORTED (R9, 2 numbers). The variant with no years in the text is UNSUPPORTED with WindowUntied. The test also asserts the typed `comparedWindows`.
- **:490, control.** A delta with a null window, 2010-2014 or 2015-2026 is VERIFIED.
- **:506, F8 (b).** A MENTION_COUNT with a window is UNSUPPORTED. With a null window it is VERIFIED.
- **:524, onAnchor pair branch.** A negative test with a hand-built forged METRIC fact.

The claim that these tests fail without the fix is by analysis only; they were not run against the WO 12 code.

## Results
- `sbt -batch scalafmtCheckAll rag/test`, after the last change: success. 109 passed: 104 existing plus 5 new.

## Coverage table
The work order 12 table, plus these rows:

| Value | Tie | Location | Tests |
|---|---|---|---|
| Quantity windowName | FACT_WINDOW | :296, :305/:323, :557 | :468, :490, :506 |
| Pair quantity | — | — | dedicated negative test :524 |
| ClaimQuantity field → tie | `QuantityPart` | :152-163 | guard :554 |

## Risks
1. Under `--execute`, a windowed mention count or a third-window delta is removed. This fails safe, but the v2 prompt does not explain it.
2. Fail-without-fix is shown by analysis, not by a run.
3. The guard checks field names, not whether each field is enforced.

## Commands run
52 calls, listed in the agent's report. Call 30 was an Edit whose match failed; the next edit corrected it.
