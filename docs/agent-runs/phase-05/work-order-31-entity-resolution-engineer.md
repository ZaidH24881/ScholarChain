# Phase 5, work order 31: support partially labelled gold sets in the evaluation (code only)

- **Owner:** `entity-resolution-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-17
- **Authority:** rulings-14
- **Territory:** `modules/entity-resolution/src/**` only.

## Background

The human labelled 193 of the 282 rows in v4 and left 89 unlabelled. Labelling followed `pair_id` order, which is random with respect to strata. Each labelled row is `same`, `different`, or `unsure`.

`LabelJoin` already allows empty label cells. The evaluation weights from work order 26, however, use `available / selected_in_split`. That would bias the estimates whenever some selected rows are unlabelled or `unsure`.

## Constraints

- **The gold directory is not part of this work order.** Do not read, list, search, or write `modules/entity-resolution/gold/`. Do not run any `runMain`. Use synthetic fixtures only. The real join and the evaluation run come in the next work order.
- **Search ban.** Patterns must never contain `(`, `)`, `>`, or `==>`.
- **Allowed commands.**
  - Read, plus single read-only `ls`, `find`, or `rg -F`, scoped to `modules/entity-resolution/src`, `modules/core/src`, or `docs/agent-runs/phase-05`. Never search all of `modules/`.
  - One command per call. No `;`, `&&`, pipes, redirects, `cd`, `sed`, or glob characters.
- **sbt.**
  - Allowed: `entityResolution/test`, `testOnly`, and `scalafmtCheckAll`. Run them bare, in the foreground, with timeout 600000.
  - Not allowed: `sbt fmt`, and the full `sbt check`.
  - If sbt moves to the background, stop and report `BLOCKED-ON`.
- **Refusals.** On any refusal, stop and report `BLOCKED-ON` with the verbatim refusal. A transient "no verdict" is not a refusal; retry once, unchanged.
- **No real API calls. Do not commit.**

## Required changes

1. **Weights from decided labels.**
   - For each stratum `h` and split `s`, `weight = available_h / decided_{h,s}`.
   - `decided` counts the rows labelled `same` or `different`.
   - Unlabelled rows and `unsure` rows are excluded from metrics and tuning.
   - When `decided_{h,s} = 0` and `available_h > 0`, print the `STRATUM_ABSENT_IN_SPLIT` line as before. Add a reason: `no-decided-labels`.
2. **Label-coverage report.** For each stratum and split, print `selected`, `labelled`, `same`, `different`, `unsure`, `unlabelled`, and `decided`. Also print the totals.
3. **Assumption line.** Print an explicit statement that missing and `unsure` labels are treated as missing at random within each stratum. Note that labelling followed `pair_id` order.
4. **Unchanged behaviour.**
   - Test-split metrics still come only from test rows.
   - Tuning and sensitivity still use only calibration rows.
   - The frozen and redecide prediction paths are unchanged.
5. **Tests.** Use synthetic fixtures. Each test must fail on the old code. Cover these cases:
   - unlabelled rows change the weights;
   - `unsure` rows are excluded;
   - a stratum whose only test rows are unlabelled or `unsure` is flagged absent;
   - the coverage counts are correct;
   - a fully labelled fixture gives the same result as before.
6. **Scope.** Change nothing else.

## Done criteria

- `entityResolution/test` and `scalafmtCheckAll` pass.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check, then the join and evaluation work order)`.
- `COMMANDS RUN` lists every tool call.
