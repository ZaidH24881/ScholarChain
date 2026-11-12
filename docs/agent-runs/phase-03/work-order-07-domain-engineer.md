# Phase 03 — Work order 07 — domain-engineer: remove Semantic Scholar from core

Authority: `docs/agent-runs/phase-03/rulings-03.md` ruling 7 (Semantic Scholar is excluded from the project) and `rulings-04.md` item 6. Your previous report: `docs/agent-runs/phase-03/work-order-03-report.md`. Your writes must stay under `modules/core/**`.

## Change
1. Remove `SEMANTIC_SCHOLAR` from `SourceType`, along with every reference to it in main and test code under `modules/core`.
2. Remove the code that exists only to support Semantic Scholar: the `s2:<40 hex>` work-ID namespace and its parser or validator, and any related precedence entry. Update the documented work-ID precedence to match.
   - If a piece of code is shared with other sources, leave it and report it.
   - If anything else is S2-specific and you are unsure, list it rather than guess.
3. Update the affected tests:
   - Decoding `"SEMANTIC_SCHOLAR"` as a `SourceType` must now fail with the unknown-value error. Add a test for this.
   - An `s2:` work ID must now be rejected as malformed. Add a test for this.
   - If a frozen wire file under `src/test/resources/wire/` contains Semantic Scholar data, report it. Changing a frozen wire example needs a schema-version consideration, so explain how you handled it.
4. Make no other changes.

## Verify and report
- Run `grep -rn -i -E 'semantic|s2:' modules/core/src` before and after the change, and paste both outputs.
- Run `sbt -batch check` without a pipe, then `echo "EXIT=$?"` (the shell is zsh). Paste the real tail with test counts. It must pass after your last source change.
- Use your report contract.
