# Phase 5, work order 23: report record (orchestrator)

- **Agent:** `entity-resolution-engineer`
- **Agent status:** `BLOCKED-ON` (owner: orchestrator). There were no hook or permission refusals.

## Gates

| Gate | Run by | Result |
|---|---|---|
| `entityResolution/test` | agent | 193/193, 22:28:42 |
| `scalafmtCheckAll` | agent | success, 22:28:03 |
| Full `sbt -batch check` | orchestrator (sole sbt) | core 391/0, entityResolution 193/0, contracts 4/0, adversarial 47/0, hadoop 118/0 |

The full check updated the `markTestRun` marker. Work order 23 is accepted on the test gate.

## Deviations (minor, recorded)

- One sbt call was prefixed with `cd … &&`.
- One `sed -n 1,5p` read was used. It is not on the allowed command list.
- One `rg --glob=*.scala` call was rejected by zsh and did not run.
- The scalafmt CLI is still not on PATH, so the format hook skipped. Files were formatted by hand.

## Queue v4

### Files

| File | Rows | sha256 |
|---|---|---|
| `gold/review-queue-v4.tsv` | 282 | `e73d670a…7813` |
| `gold/review-queue-v4.labeling.tsv` | 282 | `fa96ea7e…3c` |
| `gold/review-queue-v4.provenance.json` | – | – |

Two generator runs produced identical bytes.

### Lineage

- Supersedes v3. Lineage is [v1, v2, v3]. Files v1 to v3 are untouched.
- Against v3: 260 pair IDs kept, 22 added, 0 dropped, 0 moved.

### Added rows (supplemental, quota only, no backfill)

| Stratum | Selected / available |
|---|---|
| `R_SAME_WORK_DISTINCT_POSITIONS` | 10/62 |
| `R_CROSS_SOURCE_ACCEPT` | 6/36 |
| `R_CROSS_SOURCE_REJECT` | 5/155 |
| `R_CROSS_SOURCE_LLM_BAND` | 1/1 |
| `R_CROSS_SOURCE_UNRESOLVED` | 0/0 |

Totals:

- Calibration / test: 139 / 143.
- Researcher / work: 254 / 28.

### Stratum placement (first match wins)

1. CONFLICT
2. `SAME_WORK_DISTINCT_POSITIONS` deterministic
3. Cross-source researcher pair, by outcome or band
4. The v3 rules

### Labelling copy

- **Columns:**
  - `pair_id`, `split`, `entity_type`;
  - for each side: `source`, `source_record_id`, `name`, `title`, `year`, `venue`, `coauthors`, `identifiers`, `affiliations`, `position`;
  - `label`, `notes`.
- **Excluded:** no stratum, score, band, outcome, path, rules, reason, or features.
- **Order:** sorted by `pair_id`.
- **`LabelJoin`:** joins labels back by `pair_id`. It refuses unknown, missing, or duplicate IDs, and edited evidence.
- **Labels:** all label cells are empty.

## Repairs

- **Sampling-weighted evaluation.**
  - Weights are available/selected for each stratum.
  - Weighted metrics (precision, recall, F1, confusion matrix, coverage) are reported by entity type and match path.
  - Unweighted figures are reported per stratum, tagged as not population estimates.
  - Tuning and sensitivity use calibration rows only.
- **Split check.** The split is recomputed from `pair_id`, and a row with a mismatched split is refused.
- **Predictions.**
  - `Predictions.frozen` uses the predictions stored with the queue.
  - `Predictions.redecide` re-decides from the run root by `pair_id`, and refuses foreign pairs or a foreign policy version.
- **LLM eligibility.** It now requires `LLM_BAND_PENDING`.
- **Leakage guard.** New forms were added, each with a planted test.
- **Documentation.**
  - Empty strata and the backfill are documented.
  - The 50/50 claim is corrected.
- **Labelling guide.** It was rewritten with neutral wording and now includes the "same work" definition. The definition is also in the scaladoc of `MatchPolicy` and `FeatureCatalog`.

## Open human items raised by the agent

1. **Labelling-copy columns.** The copy includes three columns beyond the listed ones: `entity_type` and the two `*_position` columns. They are evidence only. Changing this is a one-line edit.
2. **Rules that contradict the "same work" definition.** Matching was deliberately not changed in this work order. The contradictions:
   - (a) A preprint DOI against its published DOI gives REJECT.
   - (b) A shared arXiv ID with a different DOI gives CONFLICT.
   - (c) A conference paper and its journal version can be ACCEPTED, through `WORK_TITLE_YEAR_AUTHORS_EQUAL` or probabilistically.
   - (d) A conference paper and its journal version with a shared arXiv ID give CONFLICT.
   - (e) `same_work` compares work IDs, so it is never true across versions of a work.
   - (f) The year-gap and venue features push preprint/published pairs toward reject.
3. **Statistical noise.**
   - Some strata are tiny: `R_CROSS_SOURCE_LLM_BAND` has 1 calibration row and 0 test rows.
   - Some weights are large: `R_PROBABILISTIC_REJECT` is about 2,896.
   - None of the 20 DBLP–OpenAlex exact-ID rejects was sampled.
