Rulings on review-02:

Finding 3: include the source record ID and the derivation method in the IdentifierLink ID, so distinct links never collide. Duplicates are counted, never overwritten.
Fix now: findings 1, 2, 3, 4, 5, 7, 9, and 10. For 9, normalizers accept the common real-world forms (ISBN/ISSN prefixes without a colon, ROR without https://, no-break spaces, DBLP person keys with spaces) and still reject truly malformed values. Add failure-case tests for every validator rule touched.
Also: the hadoop configuration section is required only when the hadoop module loads configuration; services and rag must load without it. Add a test.
Defer 6 (policy version everywhere) and 8 (TRUNCATE policy, for entity-resolution-engineer) as carry-overs.
Use the domain-engineer agent; all checks inside Scala tests run through sbt, no inline shell. Report the new IdentifierLink ID and the full inputs for every frozen ID that changed, so I can recompute them. Run sbt check, then a fresh code-reviewer re-review scoped to these fixes. Do not commit.
