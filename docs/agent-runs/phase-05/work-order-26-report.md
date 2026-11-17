# Phase 5, work order 26: report record (orchestrator)

- **Agent:** `entity-resolution-engineer`
- **Agent status:** `BLOCKED-ON` (owner: orchestrator). The full check is pending and will run after work orders 27 to 29.
- **Narrow checks:** `entityResolution/test` passed 202/202 and `scalafmtCheckAll` passed, both after the last edit. There were no refusals.

## Hard-constraint compliance

The agent reports:

- No path under `gold/` was read, listed, searched, written, or regenerated.
- No `runMain` was run.
- No freeze marker was created.
- One deviation: a single `rg -F "def contentHash"` was run in `modules/core/src/main`. This is read-only but outside the stated search scope.

## Changes

1. **Per-split weights.** Each split uses `available / selected-in-split` for its weights.
   - Strata with no rows in a split are printed as `STRATUM_ABSENT_IN_SPLIT ... estimate=excludes-this-stratum-population`. They are not dropped silently.
   - The basis tag is `per-split-sampling-weighted-estimates`.
   - Per-split counts are required, must sum to `selected`, and must match the gold file.
2. **LabelJoin checksums.**
   - `LabelJoinMain` now requires `--provenance`.
   - The full queue must hash to `queueSha256`.
   - The labelled copy, with its label and notes cells cleared, must hash to `labelingSha256`.
   - Any mismatch is refused.
3. **Frozen-version refusal.** `ReviewQueueMain` refuses to write in these cases:
   - the marker `review-queue-v4.frozen` exists, whether or not the overwrite flag is given;
   - output files exist and `--allow-overwrite-unlabelled` is not given;
   - existing files hold labels.
4. **Golden values.** Six synthetic pair IDs and their splits are pinned as literals, along with the domain and prefix constants. The tautological test was removed.

## Human-relevant consequences

- **Byte-exact labelled copy.** Apart from the label and notes cells, the labelled copy must keep every other byte unchanged. The join refuses a file that was re-saved with any of the following:
  - reordered or sorted rows;
  - CRLF line endings;
  - a BOM;
  - added quoting;
  - trimmed cells;
  - added blank lines.

  Save the copy as plain UTF-8 TSV with LF line endings, in the original row order.
- **Freeze marker.** To record v4 as frozen, the human creates `modules/entity-resolution/gold/review-queue-v4.frozen`. A suggested content is the recorded `shasum` output. No agent may create this file.
