# Phase 4 rulings 05 (human, on review 03; recorded by orchestrator)

1. **Blocking finding 1.** Add the four missing failure-case tests: IdentifierLink provenance; the schema-version checks for MatchCandidate, IdentifierLink, and RejectRecord; a malformed RejectRecord ID; and a blank RejectRecord `sourceRecordId`. Tests only.
2. **Minor 1.** Do not add `rawValue` to the IdentifierLink ID. Same-record links that share subject, identifier kind, normalized value, source, and derivation are one link by design. Document this in the `IdentifierLinkId` scaladoc and add a test. Record a requirement for hadoop-engineer: count such duplicates with a counter and keep the lexicographically smallest `rawValue`, so output never depends on write order.
3. **Minor 2.** Keep the stricter control-character rejection. Document it and add a test.
4. **Process.** domain-engineer does the work, and checks run only inside sbt tests. Run `sbt check`, then a fresh code-reviewer re-review scoped to these items. Do not commit.

Source: the human's message in session, 2026-11-15.
