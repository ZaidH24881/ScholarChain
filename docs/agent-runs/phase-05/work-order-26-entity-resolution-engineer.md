# Phase 5, work order 26: post-labelling repairs (step a)

- **Owner:** `entity-resolution-engineer` (fresh context)
- **Issued by:** orchestrator, 2026-11-16
- **Authority:** rulings-11 item 4, rulings-12
- **Territory:** `modules/entity-resolution/src/**` only

## Hard constraint: the human is labelling now (rulings-12 item 2)

- Do **not** read, list, search, write, or regenerate anything under `modules/entity-resolution/gold/`. That includes:
  - `rg` or `find` over the module root, which would touch `gold/`. Scope every search to `src/`.
  - running `ReviewQueueMain`, `LabelJoinMain`, or `EvaluateGoldMain` against anything.
- Tests use their own synthetic fixtures, for example `RunRootFixture` and temporary directories.
- Do not pin real v4 pair IDs that you would have to read from `gold/`. Pin golden values from synthetic inputs instead (item 4).

## Read first

- `docs/agent-runs/phase-05/rulings-11.md`, `docs/agent-runs/phase-05/rulings-12.md`
- `docs/agent-runs/phase-05/work-order-24-review-report.md`: carry-over findings 1, 3, and 4
- Under `src/`:
  - `evaluation/Evaluation.scala`, `evaluation/SamplingDesign.scala`, `evaluation/EvaluateGoldMain.scala`, `evaluation/GoldSet.scala`
  - `review/LabelJoin.scala`, `review/ReviewQueueMain.scala`, `review/SplitRule.scala`
  - the related test suites

## Required changes

1. **Per-split sampling weights** (work order 24, finding 1).
   - The weight for a row in split `s` of stratum `h` is `available_h / selected_{h,s}`, using the per-split selected counts recorded in the provenance.
   - Use these per-split weights for:
     - weighted test-split metrics;
     - weighted calibration-split tuning and sensitivity.
   - When a stratum has no rows in a split, flag it explicitly in the output, for example `STRATUM_ABSENT_IN_SPLIT`. Say whether the estimate excludes that stratum's population. It must never be silently dropped.
   - Fix the scaladoc claim that the weighted counts "estimate the input run's candidate population" so it matches what the code now does.
   - Add synthetic-fixture tests where the per-split and whole-stratum weights differ, including a stratum with 0 test rows. The tests must fail on the old code.
2. **`LabelJoin` verifies checksums** (finding 3).
   - Before joining, verify the full queue's sha256 and the labelling copy's evidence. Use the provenance `queueSha256`, and `labelingSha256` for the unlabelled copy.
   - The labelled copy's sha256 will differ, because labels were added. So verify that the labelled copy, with its `label` and `notes` cells cleared, hashes to `labelingSha256`.
   - Refuse on any mismatch.
   - Add tests for: a match, a tampered queue, and a tampered evidence cell in the labelled copy.
3. **Refuse to regenerate a frozen version** (finding 3).
   - `ReviewQueueMain` refuses to write a queue version whose output files already exist, unless an explicit flag is given, for example `--allow-overwrite-unlabelled`.
   - Even with that flag, it refuses if the version is recorded as frozen. Define the marker, for example a `<version>.frozen` file next to the queue, or a provenance field. Document how the human freezes a version. Do not create any marker in `gold/`.
   - Test both refusals in a temporary directory.
4. **Golden pair-ID and split values** (finding 4).
   - Replace the tautological assertion at `ReviewQueueSuite:22` with golden values.
   - Pin `SplitRule` pair ID and split assignment for a handful of fixed synthetic inputs (entity type plus two IDs), as literal strings.
   - The test must fail if `PairDomain`, `PairPrefix`, the wire form, or the split rule changes.
5. **Change nothing else.**
   - Matching behaviour, policy version, and the queue format stay as they are.
   - Do not weaken any test.

## Standing instructions

- **Reading and searching:** use the Read tool, plus single read-only `ls`, `find`, or `rg -F` commands, scoped to `modules/entity-resolution/src` or `docs/agent-runs/phase-05`.
  - Patterns must never contain `(`, `)`, `>`, or `==>`.
  - One command per call: no `;`, `&&`, pipes, redirects, or `cd`.
  - No glob characters such as `*` or `!` in arguments.
  - No `sed`.
- **sbt:** only `sbt -batch entityResolution/test`, `sbt -batch "entityResolution/testOnly ..."`, and `sbt -batch scalafmtCheckAll`. Run them bare, in the foreground, with timeout 600000.
  - No `sbt fmt`, no `runMain`, no full `sbt check`.
  - If sbt moves to the background, do not poll it. Stop and report `BLOCKED-ON` with the task ID.
- **Refusals:** on any refusal, stop and report `BLOCKED-ON` with the verbatim refusal. A transient "classifier gave no verdict" is not a refusal; retry once, unchanged.
- Do not commit.

## Done criteria

- `entityResolution/test` and `scalafmtCheckAll` pass after your last change.
- Report `STATUS: BLOCKED-ON` with `BLOCKED-ON OWNER: orchestrator (full sbt check pending)`.
- In the report, confirm that no path under `gold/` was read or written.
- `COMMANDS RUN` lists every tool call.
