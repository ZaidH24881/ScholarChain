# Phase 5, work order 33: re-run the label join and evaluation after the human's label corrections

- **Owner:** `entity-resolution-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-17
- **Authority:** rulings-16 items 2 and 3

## Read first

- `docs/agent-runs/phase-05/rulings-16.md`
- `docs/agent-runs/phase-05/label-corrections.md`, which lists the 5 corrected pairs
- `docs/agent-runs/phase-05/work-order-32-entity-resolution-engineer.md`, the procedure to repeat
- `docs/agent-runs/phase-05/work-order-32-report.md`, the "before" results

## Access

- **Read only:** the three v4 files in `modules/entity-resolution/gold/`.
- **Do not** modify, regenerate, or delete anything in `gold/`, and do not run `ReviewQueueMain`.
- **No agent writes labels.**
- **Write only** under `target/er-eval-v4-corrected/`.
  - Leave `target/er-eval-v4/` untouched. It holds the "before" joined file.
  - Create the new directory with `mkdir -p` (allowed for this path only), or use the program's own output.

## Steps

Run each step with a separate, bare, foreground `sbt -batch "entityResolution/runMain ..."` and a timeout of 600000. Use the same arguments as in work order 32, but write the output to `target/er-eval-v4-corrected/review-queue-v4.joined.tsv`.

1. **Join.** Run `LabelJoinMain` with the same arguments, writing to the new output path. If the join refuses, stop and report the exact message.
2. **Verify the corrections.** Use `rg -F` on the new joined file. Confirm that each of the 5 pair IDs in `label-corrections.md` now carries `different`. Confirm that no other pair's label differs from the "before" joined file. Compare the two files with `rg -F` per pair ID; do not use pipes or diff tools.
3. **Evaluate (frozen predictions).** Run `EvaluateGoldMain --predictions frozen` on the new joined file.
4. **Evaluate (redecide cross-check).** Run `EvaluateGoldMain --predictions redecide` on the same run root as in work order 32.

## Report

1. **Verbatim output** of the corrected frozen run.
2. **Coverage before and after.** Expect 5 rows to move from `same` to `different`. State the new calibration and test totals for same / different / unsure.
3. **Before and after metrics.** Give a table for the test split, weighted and unweighted, for researcher and work entities, by match path:
   - precision, recall, and F1;
   - coverage and unresolved rate;
   - the confusion matrix.
4. **Errors.** List the test false positives and false negatives after the corrections.
5. **Bias note.** State plainly: corrections were limited to pairs flagged by the first evaluation, so they can only remove errors the policy appeared to make. This may bias the corrected metrics upward. Both sets of metrics are reported for that reason.
6. **Sensitivity analysis.**
   - Report the calibration sensitivity and the tuned-threshold suggestion after the corrections.
   - Thresholds are not changed (rulings-16 item 3).
   - Label the suggestion as sensitivity analysis only.
7. **Redecide check.** Confirm that the redecide run matches the frozen run.
8. **Caveats.** Repeat the work order 32 caveats:
   - the gold set has 175 decided pairs against the spec's 200;
   - the instructor's public Teams-channel guidance in `docs/spec/instructor-approvals.md` sets a 170 minimum;
   - missing labels are assumed missing at random (MAR);
   - several strata are small;
   - work resolution is unevaluated;
   - no LLM decisions were made.

## Standing instructions

- **Shell commands:** Read, plus single read-only `ls`, `find`, or `rg -F`, plus `mkdir -p target/er-eval-v4-corrected`.
  - Patterns must never contain `(`, `)`, `>`, or `==>`.
  - Do not use `;`, `&&`, pipes, redirects, `cd`, `sed`, or glob characters.
- **sbt:** no code changes, no `sbt fmt`, no full `sbt check`. You are the only agent allowed to run sbt right now. If the harness moves sbt to the background, stop and report `BLOCKED-ON`.
- **Refusals:** on any refusal, stop and report `BLOCKED-ON` with the verbatim message. A transient "no verdict" is not a refusal; retry once, unchanged.
- **No API calls. Do not commit.**

## Done criteria

- All steps succeed and the report is complete.
- Report `STATUS: COMPLETE`, since no source changes are made.
- `COMMANDS RUN` lists every tool call.
