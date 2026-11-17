# Phase 5 rulings 14 (human, labelling complete; recorded by orchestrator)

1. **Labelling is done.**
   - The human labelled 193 of the 282 pairs in `modules/entity-resolution/gold/review-queue-v4.labeling.tsv`, working in queue order. Queue order is `pair_id` order, which is random with respect to strata and split.
   - The human used a personal helper script that shows one pair at a time, with no predictions, and edits only the label and notes cells.
   - Evidence came from the on-screen fields, plus DBLP record pages and person (pid) pages where needed.
2. **Counts** (from `docs/agent-runs/phase-05/human-label-counts.txt`):

   | Split | same | different | unsure | decided |
   |---|---|---|---|---|
   | calibration | 60 | 29 | 8 | 89 |
   | test | 56 | 30 | 10 | 86 |
   | **total** | 116 | 59 | 18 | **175** |

   The human states that 175 decided pairs is above the instructor-approved minimum of 170.
3. **Proceed.** Once the current work orders pass the full check, run the label join and the weighted gold-set evaluation on the test split. Do not commit.

## Orchestrator notes

1. **The 170 minimum is not yet recorded.**
   - `docs/agent-runs/phase-05/` and the Phase 5 work order call for "at least 200 manually reviewed candidate pairs".
   - `docs/spec/instructor-approvals.md` does not exist yet (checked 2026-11-17).
   - The human should save the instructor approval of the 170 minimum, and the adjudication guidance from rulings-11 item 3, in that file. It is human-owned.
   - Until then, the shortfall against 200 is reported as an open item.
2. **89 rows are unlabelled.**
   - Sampling weights must be computed from the labelled, decided rows in each stratum and split, not from the rows selected. Otherwise the population estimates are biased.
   - Missingness is plausibly at random within each stratum, because labelling followed `pair_id` order. That is an assumption, and it is reported.
   - `unsure` rows are excluded from the metrics and reported per stratum.
   - Strata with no decided test rows are flagged as absent, not dropped.
   - The current code (work order 26) weights by `selected_in_split`. It needs a change before the evaluation can run. That change is work order 31.
