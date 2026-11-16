# Phase 4 work order 14b: hadoop-engineer (rerun of work order 14: XML comments, outcome accounting)

Owner: hadoop-engineer. Territory: `modules/hadoop/**` only.

## Tool route (rulings-08 item 1; read first)
Use the **Read, Grep, and Glob tools** for all reading and searching. Use **Bash only for sbt commands**, and never pipe sbt output into any filter. If the Grep tool is unavailable, use Read and Glob; never fall back to shell grep, sed, awk, find, cat, head, tail, xargs, or pipelines. Edit files only with Write and Edit. This is the designated route from the start, not a retry.

## Context
- The work order being rerun: `work-order-14-hadoop-engineer.md`. All its requirements stand, except where this file and `rulings-08.md` refine them.
- The previous attempt's analysis (no code was written): `work-order-14-report.md`. You may use its root causes and plan, but verify them against the code.
- Failing adversarial tests (test-engineer's; read, never edit) and their current lines: `work-order-13-report.md`.

## Binding rulings (rulings-07 item 3, rulings-08 items 2 to 4)
1. **XML comments are ignored entirely**, including comments that contain record-like text and comments that cross a split boundary. A commented-out record must never be emitted.
2. **Split that starts inside a comment:** a bounded look-back from the split start for the nearest comment boundary. If no boundary is found within the window, **the task fails** rather than emitting a record. The window is a hadoop-module job setting (not a core contract key) with a documented default. Your report must note that gzip input is not splittable, so this path applies only to uncompressed input.
3. **Crossref {A, B, B}:** every input record gets exactly one outcome.
4. **Outcome counters:** keep the existing `CONFLICT_RECORDS` and `REJECTED_RECORDS` counters (and the rest of `scholarchain.pipeline`) unchanged in meaning. Add a separate counter group of exclusive outcomes: **ACCEPTED, DUPLICATE, CONFLICT, REJECTED, OUT_OF_SCOPE**, which must **sum exactly to the input count for every job (J01 to J07)**, with a test per job. Records of unapproved types (incollection, `www` person records, and so on) are OUT_OF_SCOPE, so J01's totals reconcile against the raw input record count. Document each job's counted input unit.
5. Do not pin entity-resolution version literals; use the constants.

## Rules
- On any refusal by a hook, permission rule, or classifier: stop immediately and report `STATUS: BLOCKED-ON` with the verbatim refusal and the policy owner. Do not retry in any form.
- Feature tests under `modules/hadoop/src/test` for each fix, failing without it.
- Run `sbt check` after your last change; it is expected to fail only on the zero-width Unicode adversarial test (entity-resolution-engineer, work order 15). Report the result as returned, and say explicitly if that is the only failure. Also run `sbt "hadoop/Test/runMain scholarchain.hadoop.LocalBoundedPipeline --run-id local-p4-001"` and report its summary, including the new outcome counters per job.
- No background commands. Do not commit.

## Report
Your report contract, plus: root cause and fix for each bug, the per-job input unit and outcome identity, the look-back window setting name and default, the gzip note, and the updated pipeline summary.
