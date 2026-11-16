Rulings:

Rerun work orders 11 and 14 fresh. Each work order states up front: use the Read, Grep, and Glob tools for all reading and searching, and Bash only for sbt commands. If the Grep tool is unavailable, use Read and Glob; never fall back to shell grep, sed, awk, or pipelines. This is the designated route from the start, not a retry. Apply the same instruction to every remaining Phase 4 work order.
Records of unapproved types (incollection, www person records, etc.) get a fifth exclusive outcome, OUT_OF_SCOPE, so outcome totals reconcile against the raw input count.
Keep the existing CONFLICT_RECORDS and REJECTED_RECORDS counters unchanged, and add a separate group of exclusive outcome counters (ACCEPTED, DUPLICATE, CONFLICT, REJECTED, OUT_OF_SCOPE) that must sum exactly to the input count for every job, with a test per job.
Accept the bounded look-back for splits that start inside a comment: if no comment boundary is found within the window, the task fails rather than emitting a record. The window is a hadoop-module job setting with a documented default. Note in the report that gzip input is not splittable, so this path applies only to uncompressed input.
Then continue the queue: work order 15 (entity-resolution-engineer, TextFold), the test-engineer rerun with sbt check, and code review. Do not commit.
