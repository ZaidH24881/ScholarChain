# Phase 9 rulings 03 (orchestrator, 2026-11-18)

Context: `work-order-03-report.md`.

1. **G1a (ER confidence per canonical researcher) is a carry-over to spark-engineer.** It needs a `CanonicalResearcher` JSONL export, and that needs a Spark rerun. Under rulings-02 item 1 there is no rerun in Phase 9. Re-embedding would also be needed.
2. **The resolver in Phase 9 discloses its evidence.** Its disambiguation evidence is:
   - the canonical ID and its namespace (an `orcid:` or `openalex:` ID is a source identifier);
   - exact match on the normalized name;
   - the mention count;
   - coauthor context (top direct coauthors);
   - the ER decisions available through `IdentityReads.byIdentifier` on the canonical ID, where any exist.

   Every answer that depends on identity states that per-researcher ER match confidence is not available in this run. A homonym with no deciding rule leads to candidates or an abstention, never a silent choice.
3. **Benchmark JVM.** It needs `-J-Xmx2g`: the runtime with ER decisions uses about 1.1 GB.
