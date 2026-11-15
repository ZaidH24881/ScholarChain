Rulings on review-03:

Blocking finding 1: add the four missing failure-case tests (IdentifierLink provenance; schema-version checks for MatchCandidate, IdentifierLink, and RejectRecord; malformed RejectRecord ID; blank RejectRecord sourceRecordId). Tests only.
Minor 1: do not add rawValue to the ID. Same-record links with the same subject, identifier kind, normalized value, source, and derivation are one link by design. Document this in the IdentifierLinkId scaladoc with a test, and record a requirement for hadoop-engineer: count such duplicates with a counter and keep the lexicographically smallest rawValue, so output never depends on write order.
Minor 2: keep the stricter control-character rejection; document it and add a test.
Use domain-engineer, checks inside sbt tests only. Run sbt check, then a fresh code-reviewer re-review scoped to these items. Do not commit.
