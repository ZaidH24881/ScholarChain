# Phase 4 rulings 09 (human, on work order 14b; recorded by orchestrator)

1. **Orchestrator verification.** Run plain `sbt -batch check` now, with no redirect, no pipes, and no filters. This is the designated verification command under control rule 11, not a retry of the refused log redirect. It is the standing form for all orchestrator verification in this phase.
2. **Work order 14b: option (a).** A fresh hadoop-engineer rerun continues from the files already in the tree and verifies them. Its work order says: run sbt in the foreground with the Bash timeout set to the maximum (600000 ms); run narrow tasks first (`hadoop/testOnly` for the suites touched), then the full `sbt check`; never background sbt or wait on a background process; use Read, Grep, and Glob for reading and searching, and Bash only for sbt; stop on any refusal.
3. The same sbt instructions apply to work order 15 and the test-engineer rerun. Then continue the queue to code review. Do not commit.

Source: the human's message in session, 2026-11-15.
