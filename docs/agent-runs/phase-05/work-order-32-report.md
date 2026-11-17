# Phase 5, work order 32: label join and weighted gold-set evaluation (orchestrator record)

- **Agent:** `entity-resolution-engineer`
- **Status:** `COMPLETE`. No source code, `gold/`, label, or config file was changed. Nothing was committed and there were no refusals.
- **Minor deviation:** the agent ran `mkdir -p target/er-eval-v4`. `mkdir` is outside the read-only command set, but the directory is the authorised output location (root build scratch).
- **Joined file:** `target/er-eval-v4/review-queue-v4.joined.tsv`. It is gitignored and can be regenerated from the frozen files plus the labelled copy.

## Join

- `LABEL_JOIN rows=282`, `[success]`.
- `queueSha256`, `labelingSha256` (computed with labels cleared), headers, IDs, and evidence cells all matched.

## Evaluation runs

| Run | Policy | Prediction source | Result |
|---|---|---|---|
| Frozen (headline) | er-v2 | `PREDICTIONS source=frozen-queue-columns` | `[success]` |
| Redecide (check) | er-v2 | re-decided from run root `run-725dd1e5…` | `[success]` |

Neither run made an LLM call: the provider was `none` and `llm-max-calls` was 0.

The two runs produced identical metrics, confusion matrices, sensitivity tables, and error lines. Only the `PREDICTIONS` line and the timing line differ. Re-deciding under er-v2 reproduces the frozen decisions.

## Label coverage

| Split | Selected | Labelled | Same | Different | Unsure | Unlabelled | Decided |
|---|---|---|---|---|---|---|---|
| Calibration | 139 | 97 | 60 | 29 | 8 | 42 | 89 |
| Test | 143 | 96 | 56 | 30 | 10 | 47 | 86 |
| All | 282 | 193 | 116 | 59 | 18 | 89 | 175 |

These counts match `human-label-counts.txt`.

## Absent strata

Every entry below has `reason=no-decided-labels` and `estimate=excludes-this-stratum-population`.

| Split | Strata |
|---|---|
| Calibration | `W_EXACT_ID_REJECT` (2331), `W_ID_DISAGREE_HIGH_SCORE` (2), `W_PROBABILISTIC_LLM_BAND` (1), `W_PROBABILISTIC_REJECT` (171) |
| Test | `R_CROSS_SOURCE_LLM_BAND` (1), `W_EXACT_ID_REJECT` (2331), `W_ID_DISAGREE_HIGH_SCORE` (2), `W_PROBABILISTIC_LLM_BAND` (1) |

## Test-split metrics

### Researcher identity, weighted (per-split sampling-weighted estimates)

| Path | Precision | Recall | F1 | Coverage | Unresolved |
|---|---|---|---|---|---|
| EXACT_ID | 1.0000 | 0.9965 | 0.9982 | 1.0000 | 0 |
| DETERMINISTIC_BIBLIOGRAPHIC | 1.0000 | 0.9908 | 0.9954 | 1.0000 | 0 |
| PROBABILISTIC | 1.0000 | 0.2005 | 0.3341 | 0.7464 | 0.2536 |
| LLM_ADJUDICATED | none | none | none | none | none |

LLM_ADJUDICATED has no figures because the provider is `none`.

### Researcher identity, unweighted (not population estimates)

| Path | Precision | Recall | F1 | Coverage | Confusion |
|---|---|---|---|---|---|
| EXACT_ID | 1.0000 | 0.8000 | 0.8889 | 1.0000 | tp 8, fp 0, tn 6, fn 2 |
| DETERMINISTIC_BIBLIOGRAPHIC | 1.0000 | 0.6364 | 0.7778 | 1.0000 | tp 7, fp 0, tn 1, fn 4 |
| PROBABILISTIC | 1.0000 | 0.3429 | 0.5106 | 0.5439 | tp 12, fp 0, tn 18, fn 1; unresolved 22 same and 4 different |

### Work resolution

Work resolution is effectively unevaluated:

- In the test split, 7 work rows on the EXACT_ID path are all `unsure`.
- The PROBABILISTIC path has one decided work row, a true negative.
- The calibration split has no decided work rows.

## Threshold sensitivity (calibration only; suggestions, not applied)

The configured thresholds are unchanged: accept 0.93, reject 0.35, LLM band [0.65, 0.93).

| Basis | Suggested accept | Suggested reject |
|---|---|---|
| Weighted, researcher | 0.60 (precision 0.9763, recall 0.9077) | 0.55 |
| Unweighted, researcher | 0.60 | 0.35 |

- Weighted precision reaches 1.0 only at a threshold of 0.85 or higher; at 0.85, recall is 0.5404.
- An accept threshold of 0.60 would fall below `llm-band-min` (0.65) and remove the LLM band. That is a match-policy review decision.
- The suggestion rests on 41 positive calibration rows.

## Test-split errors

There are 0 false positives and 7 false negatives, all researcher pairs with provisional outcome REJECTED. That is fewer than the 10 of each needed for an error analysis.

| # | Pair | Stratum | Path | Score | Evidence |
|---|---|---|---|---|---|
| 1 | `erp:08956e46…` | R_ID_DISAGREE_HIGH_SCORE | EXACT_ID | 0.8688 | Same paper `conf/dac/GuanHSHW024`, positions 3 and 1. "Hong Huang" vs "Hantao Huang". Two different ORCIDs. |
| 2 | `erp:2002bbc8…` | R_ID_DISAGREE_HIGH_SCORE | EXACT_ID | 0.8320 | "Martin D. F. Wong" on both sides, two different ORCIDs. `conf/dac/LaiHW17` vs `conf/dac/LiuWLLYW23`. |
| 3 | `erp:14662fd2…` | R_SAME_WORK_DISTINCT_POSITIONS | DETERMINISTIC | 0.8763 | Same paper `conf/dac/0001TYLCTSHWYWC22`, positions 13 and 12. "Tung-Chieh Chen" vs "Tai-Chen Chen". |
| 4 | `erp:5d159794…` | R_SAME_WORK_DISTINCT_POSITIONS | DETERMINISTIC | 0.8681 | Same paper `conf/dac/HoLCC18`, positions 3 and 2. "Yu-Ming Chang" vs "Yuan-Hao Chang 0001". |
| 5 | `erp:6e841eae…` | R_SAME_WORK_DISTINCT_POSITIONS | DETERMINISTIC | 0.8823 | Same paper `conf/dac/DingLDCLL23`, positions 4 and 5. "Keqin Li 0001" vs "Kenli Li 0001". |
| 6 | `erp:8e58047d…` | R_SAME_WORK_DISTINCT_POSITIONS | DETERMINISTIC | 0.8633 | Same paper `conf/dac/JeonLLL25`, positions 1 and 2. "Kangju Lee" vs "Kyeongwon Lee". |
| 7 | `erp:32c9fd00…` | R_PROBABILISTIC_REJECT | PROBABILISTIC | 0.0137 | "Pu Chen" vs "Pengju Chen", 10-year gap. `conf/dac/WangCHR16` vs `conf/dac/ChenNXWWXH26`. |

### Possible label errors (agent finding; human decision)

- **Pairs 1 and 3 to 6.** Each pair is two different author positions on the same paper. In each, the full given names conflict, and each mention's co-author list contains the other mention. These are almost certainly two different people, yet all five are labelled `same`.
  - All 5 decided same-work rows are labelled `same`: 4 in test, plus 1 in calibration.
  - If these labels are `different`, unweighted DETERMINISTIC recall becomes 7/7, and EXACT_ID loses one false negative.
- **Pair 2.** Plausibly one person with two ORCIDs. This is a genuine ambiguity.
- **Pair 7.** Worth a second check by the human.

### Main recall loss

The two probabilistic strata below are entirely unresolved:

- R_PROBABILISTIC_LLM_BAND: 13 of 14 decided test rows are `same`.
- R_PROBABILISTIC_UNRESOLVED: 8 of 11 decided test rows are `same`.

This is expected while LLM adjudication is off.

## Caveats

1. **Gold-set size.** There are 175 decided pairs, against a spec of 200. The 170-pair minimum comes from the instructor's public Teams-channel guidance, which applies class-wide. It is recorded in `docs/spec/instructor-approvals.md`, and it is not an individual approval.
2. **Missing at random.** That labels are missing at random within each stratum and split is an assumption, not a verified fact.
3. **Small strata.** Many test strata have only 1 to 4 decided rows. The weighted figures carry wide uncertainty, and no confidence intervals are produced.
4. **Work resolution** is unevaluated.
5. **No LLM-adjudicated decisions** exist.
6. **Possible label errors** in the same-work stratum, described above.
7. **Tuned thresholds** come from a small calibration set and conflict with the current band layout.

## Raw outputs

- The verbatim frozen-run output is in the agent's hand-back.
- The harness also saved it under the session's `tool-results` directory, which is not durable.
- To regenerate it, re-run `EvaluateGoldMain --gold target/er-eval-v4/review-queue-v4.joined.tsv --provenance modules/entity-resolution/gold/review-queue-v4.provenance.json --predictions frozen`.
