# Phase 9, work order 14: repair of F8 (quantity windowName tie) and the field-coverage guard

Owner: `rag-engineer`
Issued by: orchestrator, 2026-11-18
Territory: `modules/rag/**` and `prompts/**` only.

## Read first
- `docs/agent-runs/phase-09/work-order-13-report.md` (F8 and the minors)
- `rulings-08.md` (the rule; the human chose "Fix and re-review")
- your own `work-order-12-report.md`
- `standing-instructions.md`

## Process rules
Same as work order 12:
- narrow sbt only: `rag/test`, `rag/Test/compile`, `scalafmtCheckAll`, and `rag/scalafmt rag/Test/scalafmt` if needed; one at a time;
- no pipes, interpreters, or shell variables;
- `rg -F` patterns must hold no `|`, `(`, `*`, `$`, `>`, or backslash;
- to find test line numbers, use `rg -n -F "test"` on the file, or Read it;
- a refusal ends that line of work.

## Required
1. **F8 (rulings-08 item 2).**
   - Tie a quantity's `windowName` as the ruling describes.
   - Carry the comparison's two windows in typed form on the COMPARISON fact (GraphStages `FactBuilder.comparison`), not only in `detail`.
   - A rejected quantity window must not add its years to `allowedNumbers`.
   - Update the header and the R10 text.
2. **Field-coverage guard (rulings-08 item 3).** Add a test that fails when a field of `ClaimValues` or `ClaimQuantity` has no declared tie. Show that it would fail by naming the field set it compares.
3. **Tests that fail without the fix:**
   - (a) a COMPARISON delta whose quantity window is "2000-2009", where the comparison is between two other windows: UNSUPPORTED, and the years 2000 and 2009 in the text are not allowed;
   - (b) an IDENTITY MENTION_COUNT with a non-null quantity window: UNSUPPORTED;
   - a control: a delta whose window is null, or is one of the two compared windows: VERIFIED;
   - a negative test for the pair branch of `onAnchor`, using a hand-built fact.
4. **Gold synthesizer.** If you change it, say so. Do not change the question set.

## Report
- The changes, with file:line.
- The updated coverage table: add the quantity-window row, and list the covering tests by file:line.
- The results of `sbt -batch rag/test` and `scalafmtCheckAll`, both run after your last source change.
- `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- `COMMANDS RUN`, listing every tool call.
