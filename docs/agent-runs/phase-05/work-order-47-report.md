# Phase 5, work order 47: er-v3 headline evaluation and leakage comparison (orchestrator record)

- **Agent:** `entity-resolution-engineer`
- **Status:** `COMPLETE`. No source changes, no API calls, no refusals.
- **Runs:**
  1. er-v3 re-decided, with reused v2 adjudication decisions
  2. er-v3 without adjudication
  3. er-v2 re-decided; this equals the frozen er-v2 baseline

## Reuse of v2 decisions (verbatim)

```
ADJUDICATION_REUSE_COUNTS rows=all reused=61 accept=31 reject=3 abstain=27 abstain_invalid=0 evidence_mismatch=0 key_mismatch=0 failed=0 no_decision=14 no_matching_decision=14 ineligible_ignored=0
ADJUDICATION_REUSE_COUNTS rows=labelled reused=40 accept=20 reject=2 abstain=18 abstain_invalid=0 evidence_mismatch=0 key_mismatch=0 failed=0 no_decision=10 no_matching_decision=10 ineligible_ignored=0
ADJUDICATION_REUSE_COUNTS rows=unlabelled reused=21 accept=11 reject=1 abstain=9 abstain_invalid=0 evidence_mismatch=0 key_mismatch=0 failed=0 no_decision=4 no_matching_decision=4 ineligible_ignored=0
```

- **All 61 v2 decisions were reused.** Every one matched on evidence, score, prompt, and model. Only the `policyVersion` label in the request differed, as recorded in the work order 46 interpretation.
- **Correction to rulings-22.** Rulings-22 assumed 3 pairs would become newly LLM-eligible. That figure was the test split only.
  - Queue-wide, **14** pairs are newly eligible under er-v3 and have no v2 decision: 10 labelled and 4 unlabelled.
  - Only the 3 test-split pairs affect the headline.
  - All 14 stay UNRESOLVED, and no API call was made.

## Headline: er-v3 with adjudication v2 (test split, researcher identity)

| Basis | Precision | Recall | F1 | Coverage | Unresolved |
|---|---|---|---|---|---|
| Weighted | 1.0000 | 0.4902 | 0.6579 | 0.8232 | 0.1768 |
| Unweighted | 1.0000 | 0.5686 | 0.7250 | 0.7176 | 0.2824 |

- **Unweighted confusion:** tp 29, fp 0, tn 30, fn 2, unresolved 24 (20 labelled same, 4 labelled different).
- **Weighted results by path:**

  | Path | Precision | Recall | Coverage |
  |---|---|---|---|
  | EXACT_ID | 1.0000 | 0.9982 | 1.0000 |
  | DETERMINISTIC_BIBLIOGRAPHIC | n/a (only 4 same-work rejects, all tn) | n/a | 1.0000 |
  | PROBABILISTIC | 1.0000 | 0.3542 | 0.8704 |
  | LLM_ADJUDICATED | 1.0000 | 0.5158 | 0.4825 |

  The LLM_ADJUDICATED path covers 15 rows: 7 accepts (all correct) and 8 abstains.
- **Test errors:** the same 2 false negatives as before, and no false positives.
  - `erp:2002bbc8…`: EXACT_ID ORCID disagreement, labelled same.
  - `erp:32c9fd00…`: PROBABILISTIC reject.
- **Work resolution:** effectively unevaluated.

## Leakage comparison (test split, all paths; P / R / F1 / coverage)

| Policy | Basis | Without adjudication | With adjudication v2 |
|---|---|---|---|
| er-v2 | weighted | 1.0000 / 0.4297 / 0.6011 / 0.7989 | 1.0000 / 0.6054 / 0.7542 / 0.8696 |
| er-v2 | unweighted | 1.0000 / 0.5294 / 0.6923 / 0.6941 | 1.0000 / 0.6667 / 0.8000 / 0.7765 |
| **er-v3** | **weighted** | 1.0000 / 0.3145 / 0.4785 / 0.7525 | **1.0000 / 0.4902 / 0.6579 / 0.8232** |
| **er-v3** | **unweighted** | 1.0000 / 0.4314 / 0.6027 / 0.6353 | **1.0000 / 0.5686 / 0.7250 / 0.7176** |

- **Deterministic path.** er-v3 removes `DBLP_HOMONYM_DISTINCT`, `DBLP_PERSON_KEY_EQUAL`, and the homonym features. As a result:
  - All 7 test `R_DETERMINISTIC_ACCEPT` pairs (labelled same) move to PROBABILISTIC. 2 are accepted by score and 5 become unresolved. 3 of those 5 are, by inference, the newly eligible pairs that have no v2 decision.
  - The 1 deterministic reject moves to PROBABILISTIC and is still rejected.
- **Size of the effect.** Precision stays at 1.0000 under both policies. Recall falls by 0.115 weighted and 0.098 unweighted, with or without adjudication.
- **Adjudication's contribution under er-v3.** Recall rises by 0.176 weighted and 0.137 unweighted. Coverage rises by 0.071 weighted and 0.082 unweighted. Adjudication adds no errors.
- **Caveat.** The human's labels partly relied on DBLP disambiguation. Neither policy's metrics are fully independent of that.

## Calibration sensitivity (analysis only; thresholds unchanged)

- **Suggested thresholds:** accept 0.60, with weighted P 0.9813 and R 0.9260.
- **At 0.85 and above:** precision reaches 1.0000.
- **Current setting:** the configured accept threshold of 0.93 is more conservative than the suggestion.

## Documented findings (rulings-22 item 2)

- **Calibration false negatives:** `erp:75cae0cc…` (Ranka) and `erp:72b431cd…` (Chakrabarty).
- **Injection-review evidence gap:** only 2 of 31 accepts were checked against the raw records.
- **Pairs without a v2 decision:** 14 queue-wide, of which 3 are in the test split.

## Caveats

- **Gold set size.** There are 175 decided pairs, against a spec of 200. The 170 floor comes from public channel guidance.
- **Missing labels.** Treated as missing at random (MAR).
- **Strata.** Some strata are small, and some are absent from a split.
- **Label corrections.** The corrections may bias the results.
- **Model and run.** One model, one run, default temperature. The LLM never saw any label.
- **Reused decisions.** They carry `policyVersion: er-v2` evidence.
- **Cost.** $0.0481 in total ($0.0188 + $0.0293). No new calls were made.
- **Durability.** The raw outputs exist only in session tool-results, which are not durable. Regenerate them with the commands in work order 47.
