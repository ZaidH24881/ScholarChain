# Phase 5, work order 24: final pre-freeze review record (orchestrator)

- **Agent:** `code-reviewer`
- **Status:** `COMPLETE`
- **Verdict:** **APPROVE.** Queue v4 is fit to freeze. No finding is FREEZE-BLOCKING; all are CARRY-OVER.

## Confirmed

1. **Labelling copy.**
   - It contains no stratum, outcome, path, block key, candidate ID, score, or feature.
   - The header matches `LabelingColumns`. Rows are sorted by `pair_id`.
   - Every one of the 282 rows has both source record IDs, and every label and notes cell is empty.
   - The extra columns `entity_type`, `a_position`, and `b_position` are acceptable evidence, not hints.
2. **`LabelJoin`.**
   - It uses exact headers.
   - It refuses unknown, missing, or duplicate IDs, any changed evidence cell (including `split`), and any bad label.
   - It merges by `pair_id`.
   - Spreadsheet damage fails closed.
   - No path silently mis-assigns a label.
3. **Pair IDs and split.**
   - Pair IDs and splits are derived only from the pair.
   - Spot checks match across v1 to v4.
   - Nothing was moved or dropped.
4. **Guide.**
   - The "same work" definition is correct.
   - The wording is neutral.
   - The vocabulary is clear.
5. **Strata and weights.**
   - Cross-checked against decision totals.
   - The weights equal available / selected.
6. **Work order 22 findings.** All are resolved or carried over.
7. **"Same work" rule contradictions.** These affect predictions only and can be re-decided against frozen labels.

## Carry-over findings

1. **Major, carry-over. Must be fixed before any evaluation numbers are reported.**
   - **Problem:** weighted metrics apply whole-stratum weights (available / selected over both splits) to the test subset alone, and to the calibration subset alone for tuning.
   - **Should be:** available / selected-in-split.
   - **Size of the error:** up to about 1.9 times between strata. For example, R_PROBABILISTIC_LLM_BAND has 24 test rows out of 57, so its test weight should be 569.4 but 239.7 is used.
   - **Silent drop:** strata with no rows in a split disappear from the estimate without warning (R_CROSS_SOURCE_LLM_BAND and W_PROBABILISTIC_LLM_BAND have 0 test rows).
   - **Locations:** `Evaluation.scala:423-436`, `SamplingDesign.scala:9, 23-24`, `EvaluateGoldMain.scala:157`.
   - **Owner:** `entity-resolution-engineer`.
2. **Minor. Guide gaps for work relationships outside the two ruled cases.**
   - Panel position statements with the same title (for example, labelling line 253).
   - Same-title papers by different authors (line 208).
   - A late-breaking short paper against its later full paper.
   - `unsure` with notes covers these. **Optional:** a human ruling before labelling.
3. **Minor. `LabelJoin` does not check checksums.**
   - It does not check `queueSha256` or `labelingSha256`, and the generator can overwrite unlabelled v4 files after the freeze.
   - Labels still land on the correct `pair_id`.
   - Mitigation: the human's freeze `shasum`.
4. **Minor. No golden-value test for pair-ID derivation.**
   - `ReviewQueueSuite:22` asserts `x == x`, which can never fail.
   - `redecide` would fail closed on drift.
5. **Minor (data limit). Cross-source strata are thin and clustered.**
   - All 12 cross-source rows come from 2 works.
   - There is no DBLP–OpenAlex or DBLP–Crossref accept in the run.
   - None of the 20 DBLP–OpenAlex exact-ID rejects was sampled.
6. **Minor. Matching rules contradict the "same work" definition.** See `work-order-23-report.md`, open item 2 (a)–(f). Affects predictions only.
7. **Minor. Earlier carry-overs.**
   - Namespace counting (work order 22, minor 6).
   - A compile-time leakage boundary (`build-engineer`).

## Freeze procedure (human)

1. Run `shasum -a 256` on `review-queue-v4.tsv`, `review-queue-v4.labeling.tsv`, and `review-queue-v4.provenance.json`.
2. Compare against the provenance values:
   - queue: `e73d670a…7813`
   - labelling copy: `fa96ea7e…3c`
3. Label `review-queue-v4.labeling.tsv` only.
