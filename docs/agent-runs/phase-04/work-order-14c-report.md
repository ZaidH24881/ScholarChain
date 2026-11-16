# Phase 4 work orders 14b/14c: hadoop-engineer (summary recorded by orchestrator)

Agent status (14c): FAILED — harness moved its first narrow sbt command to the background after 180 s; per the work order it stopped. It changed no files. Orchestrator disposition: hadoop work **verified by the orchestrator** (control rule 11); the overall `sbt check` still fails only on the entity-resolution-owned Unicode test.

## Orchestrator verification
- Plain `sbt -batch check` (rulings-09), completed 2026-11-15 20:08:48, exit 1, 627 s (moved to background by the harness at 600 s; log 57 MB, mostly Hadoop DEBUG output, not archived). Format and verifyLedger passed ("44 dependency declarations pinned; ledger mirrors consistent", "resolved scala-library 2.13.16 (ceiling 2.13.16)"). entity resolution 85/85, core 322/322, hadoop 87/87, contracts 4/4. adversarial: Total 40, Failed 1, Passed 39 — only `UnicodeAdversarialSuite` (zero-width; work order 15). The main-session Stop hook's run gave the same result. No source file changed after this run.
- The agent's narrow run (background task, exit 0, 217 s): DblpCommentSuite 8/8, OutcomeAccountingSuite 8/8, PipelineIntegrationSuite 15/15 (31 passed).
- `sbt -batch "hadoop/Test/runMain scholarchain.hadoop.LocalBoundedPipeline --run-id local-p4-001"`: success, 41 s. Output: `work-order-14c-orchestrator-pipeline-run.txt`.

## Outcome identity per job (local run; ACCEPTED + DUPLICATE + CONFLICT + REJECTED + OUT_OF_SCOPE = INPUT_RECORDS)
| Job | Unit | A | D | C | R | OOS | Input | |
|---|---|---|---|---|---|---|---|---|
| J01 | scanned DBLP record | 2 | 0 | 0 | 0 | 7 | 9 | holds |
| J02 | JSON line / ORCID file | 12 | 0 | 0 | 0 | 0 | 12 | holds |
| J03 | identifier observation | 150 | 20 | 0 | 0 | 0 | 170 | holds |
| J04 | work | 10 | 0 | 0 | 0 | 0 | 10 | holds |
| J05 | candidate block | 333 | 0 | 0 | 0 | 12 | 345 | holds |
| J06 | work (team key) | 10 | 0 | 0 | 0 | 0 | 10 | holds |
| J07 | record line | 928 | 1 | 0 | 0 | 0 | 929 | holds |
Rejects: none. Max team 17; largest pair expansion 136; largest blocking group 4 before and after splitting (unchanged).

## Fixes (agent's reading of the 14b code; no gaps found)
1. Comments inside a record are copied verbatim and never scanned for start tags (root cause: `<inproceedings` inside a comment taken as a record start).
2. Split starting inside a comment: `CommentLookback.openCommentAt` reads `[max(0, start - window), start + 3)` for an unclosed `<!--`; the scanner fails any comment longer than the window (`DblpCommentTooLongException`), failing the job so J01 reducers never write. Setting `scholarchain.hadoop.dblp.comment-window-bytes`, default 1048576, range 16–268435456 (hadoop-module job setting). **Gzip input is not splittable** (`isSplitable` false with a codec), so the look-back applies only to uncompressed input; the comment-length bound applies to both.
3. {A, B, B}: sort by (payload, origin); kept copy ACCEPTED, first copy of each further distinct payload CONFLICT and rejected once as CONFLICTING_DUPLICATE, repeats DUPLICATE. For this input REJECTED_RECORDS drops from 2 to 1.
4. New `scholarchain.outcomes` group; `scholarchain.pipeline` counters unchanged in meaning; one LocalJobRunner test per job in OutcomeAccountingSuite; summary prints each identity as holds/VIOLATED.

## Harness limit
Subagent Bash commands are moved to the background after 180 s regardless of the 600000 ms timeout; the orchestrator's limit is 600 s. A full `sbt check` (≈627 s) cannot run in the foreground for anyone, and narrow hadoop suites exceed 180 s for subagents.
