# Phase 11, work order 11 report (hadoop-engineer): CDATA phantom record. Archived and summarized by the orchestrator, 2026-11-20. The results are those the agent reported.

STATUS: BLOCKED-ON (orchestrator: full sbt check pending)
OWNER: hadoop-engineer

Fix (`modules/hadoop/src/main/scala/scholarchain/hadoop/dblp/DblpRecordScanner.scala`):
- CDATA sections are now character data, like comments. They are skipped outside a record, copied verbatim inside one, and handled across split boundaries.
- A new `enum SkippedSection { Comment, Cdata }` and `OpenSection` replace `openCommentAt`. `SectionLookback.openSectionAt` replaces `CommentLookback`.
- The look-back reads `[start - window, start + window)` in every possible starting state, drops any reading that would need a section longer than the window, and fails closed with the new `DblpSectionLookbackAmbiguousException` if readings disagree.
- CDATA sections share the comment window key `scholarchain.hadoop.dblp.comment-window-bytes` (default 1 MiB, range 16 B to 256 MiB). An over-long section fails the task with `DblpCommentTooLongException`, which now carries a section label.
- The scanner doc comment about end tags with white space was corrected.
- J01's job graph, key and value contracts, counters and reject reasons are unchanged.

Tests:
- New `modules/hadoop/src/test/scala/scholarchain/hadoop/DblpCdataSuite.scala` (9 tests): CDATA phantom record; `</article>` inside CDATA; a CDATA section outside a record; comment and CDATA openers nested in each other; every split position and size with a 1 MiB and a 200 B window; look-back offsets; pruning and ambiguity; window bounds; J01 under LocalJobRunner (6 works, no rejects).
- `DblpCommentSuite.scala` was updated for the renamed API.
- The new suite was not run against the old code. The agent argues it would fail: the phantom and ghost records would be emitted, a record would be cut, and the suite would not compile against the old API.

Narrow results: `hadoop/test` Total 127, Failed 0. `adversarialTests/testOnly` DblpMarkup and DblpXml: Total 16, Failed 0, including the WO 01 CDATA test. `scalafmtCheckAll` passed after `hadoop/scalafmt hadoop/Test/scalafmt` (shell formatting). The scanner suites passed again afterwards (17/17).

Process notes:
- The first sbt call ran from `docs/agent-runs/phase-11`, the orchestrator's session working directory at the time. It failed with "Neither build.sbt nor a 'project' directory" and printed "starting sbt server in the background". The orchestrator checked: no stray sbt process, and no `project`, `target` or `.bsp` directory was left in `docs/agent-runs/phase-11`.
- The agent then ran each sbt call as `env -C /Users/zaidhaidry/ScholarChain sbt ...`. No refusals.

Risks reported:
- The look-back fails closed on rare valid XML in which a section holds an opener of the other kind across the window. DBLP does not use CDATA.
- The per-split look-back read doubles, to up to 2 × window (2 MiB at the default).
