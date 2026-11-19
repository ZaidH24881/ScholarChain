# Phase 9 rulings 02 (orchestrator, 2026-11-18)

Context: `work-order-02-report.md` (gaps G1 to G4) and `check-01-evidence.txt`, a full check after work orders 01 and 02: passed, 1,302 tests, 0 failed, 391 s.

1. **No Spark rerun in Phase 9.** A rerun derives a new run ID. `LocalRuntime.open` then refuses the Phase 8 vectors, which are scoped to `run-038f46c4fec96549c8eff2ff2e90d2d7`, and the human would have to re-embed. Gaps are closed from data the run and the ER output already hold.
2. **G2 (ranking) goes to storage-engineer as a secondary index on existing items.**
   - Design: a GSI-style index on `researcher-metrics` and `researcher-bridges`, partition = window key (plus metric where needed), sort = the metric value, Query in descending order with a bound.
   - It is built from items that are already loaded. It needs no new core record kind and no Spark change.
   - The real GSI definitions go to infra-engineer in Phases 14–15 as a carry-over.
3. **G1 (identity evidence) goes to storage-engineer through the existing `EntityLinkCache`.**
   - Data: the ER decision output `target/er-decisions/slice-er-v3-adjv2/researcher-decisions` (core `MatchDecision` JSONL) is loaded into the local `EntityLinkCache`.
   - Run check: storage checks that the Spark run consumed that ER output (by manifest or hash) and refuses a mismatch.
   - Resolver evidence: source identifiers, decision, confidence, and policy version for each canonical researcher.
   - Affiliations: none exist (no institution data), and the resolver must say so.
4. **G3 and G4 stay carry-overs (spark-engineer).** Community comparison works per community ID (`community`, `membership`, `neighbourCommunities`), and temporal comparison works from two metric rows (`compareWindows`).
5. **Renumbering.**
   - Work order 03 is now storage-engineer (G1 and G2).
   - rag-engineer becomes work order 04.
6. **Heap.**
   - The real-data runtime needs about 816 MB, so `sbt check` tests never open it; they use small fixtures.
   - The human-run benchmark uses `sbt -J-Xmx2g`. That is a command-line flag, not a build change.
7. **Check time.**
   - 391 s of the 480 s limit, up from 252 s in Phase 8.
   - New rag tests must stay small. If the next full check passes 480 s, the orchestrator stops and reports.
