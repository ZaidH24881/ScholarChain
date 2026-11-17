# Phase 5, work order 33: re-run after the label corrections (orchestrator record)

- **Agent:** `entity-resolution-engineer`
- **Status:** `COMPLETE`. No source code, `gold/`, labels, or configuration changed, and nothing was refused.
- **Output:** `target/er-eval-v4-corrected/review-queue-v4.joined.tsv`
- **"Before" join:** `target/er-eval-v4/` was not touched.

## Join and checks

- The join reported `LABEL_JOIN rows=282` with `[success]`. Checksums, headers, IDs, and evidence cells all matched.
- The 5 pairs listed in `label-corrections.md` now read `different`, and all 5 are in the test split.
- Every other row's label is unchanged. The `same`, `different`, and `unsure` listings were compared per pair ID.
- Both prediction runs succeeded:
  - frozen predictions at 12:49:12;
  - re-decided predictions at 12:49:31.
- The two runs differ only in the PREDICTIONS line and the timing line.

## Label coverage

The test split moved from 56 same / 30 different / 10 unsure to 51 / 35 / 10. Calibration is unchanged.

| Split | same | different | unsure | decided |
|---|---|---|---|---|
| Calibration | 60 | 29 | 8 | 89 |
| Test | 51 | 35 | 10 | 86 |
| All | 111 | 64 | 18 | 175 |

## Test split, researcher identity: before and after the corrections

### Weighted (per-split sampling-weighted estimates)

| Path | Before P / R / F1 | After P / R / F1 |
|---|---|---|
| EXACT_ID | 1.0000 / 0.9965 / 0.9982 | 1.0000 / 0.9982 / 0.9991 |
| DETERMINISTIC_BIBLIOGRAPHIC | 1.0000 / 0.9908 / 0.9954 | 1.0000 / 1.0000 / 1.0000 |
| PROBABILISTIC | 1.0000 / 0.2005 / 0.3341 | unchanged |
| LLM_ADJUDICATED | none | none (provider is `none`) |

- PROBABILISTIC coverage is 0.7464 and its unresolved rate is 0.2536, both before and after.
- Weighted confusion after the corrections:
  - EXACT_ID: tp 5197, fp 0, tn 2411.75, fn 9.25
  - DETERMINISTIC_BIBLIOGRAPHIC: tp 6682, fp 0, tn 6996, fn 0
  - PROBABILISTIC: tp 5925, fp 0, tn 49549.85, fn 5430.38; unresolved 18191.71 same and 2506.07 different

### Unweighted (not population estimates)

| Path | Before P / R / F1 (tp, fp, tn, fn) | After P / R / F1 (tp, fp, tn, fn) |
|---|---|---|
| EXACT_ID | 1.0000 / 0.8000 / 0.8889 (8, 0, 6, 2) | 1.0000 / 0.8889 / 0.9412 (8, 0, 7, 1) |
| DETERMINISTIC_BIBLIOGRAPHIC | 1.0000 / 0.6364 / 0.7778 (7, 0, 1, 4) | 1.0000 / 1.0000 / 1.0000 (7, 0, 5, 0) |
| PROBABILISTIC | 1.0000 / 0.3429 / 0.5106 (12, 0, 18, 1) | unchanged |

PROBABILISTIC also has 22 unresolved `same` rows and 4 unresolved `different` rows, before and after.

### Work entity

Unchanged and effectively unevaluated: the test split has only 1 decided work pair.

## Errors after the corrections (test split)

There are 0 false positives and 2 false negatives.

| Pair | Stratum / path | Score | Details |
|---|---|---|---|
| `erp:2002bbc847c5376aa7abf2c27704b749` | R_ID_DISAGREE_HIGH_SCORE / EXACT_ID | 0.8320 | "Martin D. F. Wong" on both sides, with two different ORCIDs. Possibly one person; the human kept the `same` label. |
| `erp:32c9fd004d176ce67ed9a127df11bd1b` | R_PROBABILISTIC_REJECT / PROBABILISTIC | 0.0137 | "Pu Chen" vs "Pengju Chen", with a 10-year gap. The human kept the `same` label. |

The main recall loss is unchanged: every pair in the LLM-band and unresolved strata stays unresolved while adjudication is off.

## Bias note (required by rulings-16 item 2)

The corrections were limited to pairs that the first evaluation flagged. So they could only remove errors the policy appeared to make. Unflagged pairs were not re-reviewed, for example accepted pairs that may really be `different`. The corrected metrics may therefore be biased upward, which is why both sets of metrics are reported.

**Addendum (work order 34 review, minor finding 11).** Work order 32 also flagged one calibration row in `R_SAME_WORK_DISTINCT_POSITIONS`. The human reviewed it and, under rulings-16 item 1, kept it as `same`. That row feeds the 0.60 calibration sensitivity suggestion.

## Sensitivity analysis (calibration split only, analysis only, not applied)

The calibration split did not change, because all corrections were in the test split.

| Basis | Suggested accept | Precision | Recall | Suggested reject |
|---|---|---|---|---|
| Weighted | 0.60 | 0.9763 | 0.9077 | 0.55 |
| Unweighted | 0.60 | 0.9737 | 0.9024 | 0.35 |

- The suggestion rests on 41 positive calibration rows.
- An accept threshold of 0.60 would fall below the LLM band's lower bound of 0.65.
- Thresholds are unchanged (rulings-16 item 3).

## Caveats

These are the same as in work order 32:

- **Gold-set size:** 175 decided pairs against the spec's 200. The 170 minimum comes from the instructor's public Teams-channel guidance, recorded in `docs/spec/instructor-approvals.md`.
- **Missing labels:** missing at random (MAR) is assumed, not verified.
- **Small strata:** some strata are small, and no confidence intervals are produced.
- **Work entity:** work resolution is unevaluated.
- **LLM decisions:** there are none.
- **Correction bias:** see the bias note above.
- **Raw output:** the verbatim frozen-run output is in the agent's report. The tool-results copy is not durable. To regenerate it, rerun `EvaluateGoldMain --gold target/er-eval-v4-corrected/review-queue-v4.joined.tsv --provenance modules/entity-resolution/gold/review-queue-v4.provenance.json --predictions frozen`.
