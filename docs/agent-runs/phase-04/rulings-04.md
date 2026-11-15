# Phase 4 rulings 04 (human, on review 02; recorded by orchestrator)

1. **Finding 3.** The IdentifierLink ID includes the source record ID and the derivation method, so distinct links never collide. Duplicates are counted, never overwritten.
2. **Fix now:** findings 1, 2, 3, 4, 5, 7, 9, and 10.
   - Finding 9: normalizers accept the common real-world forms and still reject truly malformed values. The forms are ISBN/ISSN prefixes without a colon, ROR without `https://`, no-break spaces, and DBLP person keys with spaces.
   - Add failure-case tests for every validator rule touched.
3. **Hadoop configuration section.** The `hadoop` section is required only when the hadoop module loads configuration. Services and rag must load without it. Add a test.
4. **Deferred as carry-overs:** finding 6 (policy version on every pipeline record) and finding 8 (`TRUNCATE` block policy, for entity-resolution-engineer).
5. **Process.** domain-engineer does the work. All checks run inside Scala tests through sbt, with no inline shell. Report the new IdentifierLink ID and the full inputs for every frozen ID that changed. Run `sbt check`, then a fresh code-reviewer re-review scoped to these fixes. Do not commit.

Source: the human's message in session, 2026-11-15.
