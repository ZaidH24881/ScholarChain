# Phase 4 rulings 08 (human, on work orders 11 and 14; recorded by orchestrator)

1. **Reruns.** Work orders 11 and 14 are rerun fresh. Each work order states up front: use the Read, Grep, and Glob tools for all reading and searching, and Bash only for sbt commands. If the Grep tool is unavailable, use Read and Glob; never fall back to shell grep, sed, awk, or pipelines. This is the designated route from the start, not a retry. The same instruction applies to every remaining Phase 4 work order.
2. **OUT_OF_SCOPE.** Records of unapproved types (incollection, www person records, and so on) get a fifth exclusive outcome, OUT_OF_SCOPE, so outcome totals reconcile against the raw input count.
3. **Outcome counters.** Keep the existing CONFLICT_RECORDS and REJECTED_RECORDS counters unchanged. Add a separate group of exclusive outcome counters (ACCEPTED, DUPLICATE, CONFLICT, REJECTED, OUT_OF_SCOPE) that must sum exactly to the input count for every job, with a test per job.
4. **Split inside a comment.** The bounded look-back is accepted. If no comment boundary is found within the window, the task fails rather than emitting a record. The window is a hadoop-module job setting with a documented default. The report must note that gzip input is not splittable, so this path applies only to uncompressed input.
5. **Queue.** Then work order 15 (entity-resolution-engineer, TextFold), the test-engineer rerun with `sbt check`, and code review. Do not commit.

Source: the human's message in session, 2026-11-15.
