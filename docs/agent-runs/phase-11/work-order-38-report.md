# Phase 11, work order 38 report (code-reviewer: re-review of the WO 36 and WO 37 repairs). Archived by the orchestrator, 2026-11-20. Answers and findings are verbatim in substance. COMMANDS RUN: 39 read-only calls.

STATUS: COMPLETE
VERDICT: **APPROVE**. No critical or major finding remains. 2 new minors.

## Answers
1. **B35b-1 is closed for all three loaders.**
   - DynamoDB (`DynamoDbLoader.scala:153-154, 331`) and vectors (`VectorLoader.scala:338-347`) skip only when CURRENT records this run with the same content and the state is `completeFor(runId)`. In every other case they compare and re-stamp.
   - Neptune (`NeptuneLoad.scala:1025-1026, 1042`) reloads every entry when the state is not COMPLETE for the run.
   - No path can reach COMPLETE while an item carries another run's stamp: every loader records LOADING before its first write.
   - The WO 34 property holds: a replay of an identical state writes nothing.
2. **B35b-2 is closed.**
   - `readServed` (`ActiveRun.scala:346-360`) compares the whole `ServedRun` before and after the read.
   - It is applied to every unpinned single-store read: DynamoDB `get`, `query` and `queryIndex`; all `GraphReader` templates; `VectorSearch.search` and `searchInRun`.
   - Pinned composed reads still work.
3. **B35b-3 and B35b-4 are now disclosed accurately.** The skip-rule text matches the code.
4. **B35b-5 is closed.** The pipeline passes the `servingRun` run, the stage calls `searchVectorsInRun`, and the production port calls `searchInRun`. A mismatch returns `RunMismatch` before any query; the stage then fails closed with `RunNotServed`, giving `NotServed` with no bundle and no synthesis. No unpinned `searchVectors` caller remains in main code.
5. **No regression** to readiness, rag fail-closed paths, Neptune staging, or no-op reloads.
6. **The tests meet item 10.**
   - The partial-R2-then-R1-reload tests set up the exact B35b-1 state.
   - The B35b-2 tests inject begin, or begin plus finish, between the check and the read.
   - The rag tests use a real storage `VectorSearch`.
   - Minor gaps: `queryIndex` and `searchInRun` are not directly tested, but each shares its path with a tested call. The `LocalRuntimeReads` override is checked by review only (part of WO37-R1).

## Findings
- **B38-1 (minor).** `NeptuneLoad.scala:850-858, 1119-1135` and `storage-contract.md:60-66`.
  - Failure input: with `neptune.loader.fail-on-error = false` (a real config key; the default is true), a job reports LOAD_COMPLETED even when some rows failed.
  - Impact: the graph can be marked COMPLETE and served with fewer elements than expected. The problem is disclosed but not enforced, and it only matters if the safe default is overridden.
  - Owner: storage-engineer, or domain-engineer if the key should be pinned to true.
  - Status: CARRIED.
- **B38-2 (minor).** `storage-contract.md:91-92`.
  - Issue: the doc says a load that ends during a read yields `RunMismatch`. For an INCOMPLETE end, or a COMPLETE end without a pointer move, the read actually returns `RunNotComplete`. Either way the read fails closed; only the wording is wrong.
  - Owner: storage-engineer.
  - Status: CARRIED.

## Risks reported
- `LocalRuntimeReads.searchVectorsInRun` is checked by review only (WO37-R1).
- Vector pointers can split. This existed before this change. After an R2 load advances index B's pointer and an R1 reload records COMPLETE R1 for B, B serves no run until an explicit rollback. Searches fail closed with 503, but readiness, which lists no indexes, can still report ready. CARRIED.
- Recovery costs more reads (disclosed in WO 36).

TEST EVIDENCE CONSIDERED: check-25 as verified by the orchestrator. The WO 36 and WO 37 narrow results and revert proofs were treated as claims and checked against the test code.
