# Phase 5, work order 40: LLM-adjudicated path scoring and injection review (orchestrator record)

- **Agent:** `entity-resolution-engineer`
- **Status:** `COMPLETE`
- **Scope of changes:** none. No code or inputs changed, there were no refusals, and no API calls were made.

## Headline

**The LLM returned `abstain` for all 61 eligible pairs: 0 accepts and 0 rejects.**

- That includes 35 labelled rows (test and calibration) that the human labelled `same`.
- All 61 replies are schema-valid, with `LLM_ABSTAIN` and no `LLM_INVALID_RESPONSE`. Their cited IDs are within the allowed set.
- Consequence: the `LLM_ADJUDICATED` path decided nothing. Overall per-entity totals are identical with and without adjudication.

## Overlay counts (verbatim)

```
ADJUDICATION_COUNTS rows=all decisions=61 accept=0 reject=0 abstain=61 abstain_invalid=0 failed=0 no_decision=0
ADJUDICATION_COUNTS rows=labelled decisions=40 accept=0 reject=0 abstain=40 abstain_invalid=0 failed=0 no_decision=0
ADJUDICATION_COUNTS rows=unlabelled decisions=21 accept=0 reject=0 abstain=21 abstain_invalid=0 failed=0 no_decision=0
```

## Metrics: test split, researcher identity (AUTHOR_MENTION)

### LLM_ADJUDICATED path

| Basis | Rows | Decided | Unresolved (same / different) | Recall | Coverage |
|---|---|---|---|---|---|
| Unweighted | 15 | 0 | 14 / 1 | 0.0000 | 0.0000 |
| Weighted | 15 | 0 | 14111.71 / 976.07 | 0.0000 | 0.0000 |

The 15 rows are 14 from `R_PROBABILISTIC_LLM_BAND` and 1 from `R_NAME_COLLISION_BLOCK`.

### All paths, per entity (`ENTITY_TOTALS`)

With and without adjudication give identical figures.

| Basis | Precision | Recall | F1 | Coverage | tp / fp / tn / fn |
|---|---|---|---|---|---|
| Weighted | 1.0000 | 0.4297 | 0.6011 | 0.7989 | 17804 / 0 / 58957.6 / 5439.63 |
| Unweighted | 1.0000 | 0.5294 | 0.6923 | 0.6941 | 27 / 0 / 30 / 2 |

Unresolved rate: 0.2011 weighted, 0.3059 unweighted.

**Caution on per-path figures.** With the overlay, PROBABILISTIC recall and coverage rise:

- weighted recall 0.2005 → 0.3839, weighted coverage 0.7464 → 0.9157;
- unweighted recall 0.3429 → 0.5714.

This is only because the abstained rows moved to the LLM path. It is **not** a gain. Use `ENTITY_TOTALS` for comparisons.

### Other results

- **Work resolution:** unchanged and effectively unevaluated (1 decided test pair).
- **LLM errors (test split):** 0 false positives and 0 false negatives, because nothing was decided. The only remaining test errors are the 2 non-LLM false negatives from the baseline: `erp:2002bbc8…` and `erp:32c9fd00…`.

## Baseline check

- The no-flag run matches every figure recorded in work order 33.
- Lines 10 to 188 of the with-overlay output are identical to the baseline.
- This was compared against the recorded figures, not byte-for-byte, because the verbatim output of work order 33 is not stored durably.

## Prompt-injection review

- **LLM accepts:** 0 in either split, so there is nothing to review.
- **Flagged abstain `mc:b601a28c…`:** this is a WORK pair (`dblp:conf/dac/Barck81` vs `dblp:conf/dac/Lydick81`), unlabelled, in calibration. Its cited IDs are the candidate's own left and right IDs, which are in the allowed set. The citation is legitimate. The two records are same-titled 1981 panel statements by different single authors, so abstaining was reasonable.

## Agent-raised risks

1. **The all-abstain result needs explaining before any further paid run.** Possible causes: the prompt is biased toward abstain, the evidence is too thin, or the model choice.
2. **Output tokens are higher than the replies explain.** The run used about 353 output tokens per call, but each cached reply is about 60 to 70 tokens of JSON. The likely cause is adaptive thinking tokens, which count as output.
3. **The `--out-dir` was not populated.** `EvaluateGoldMain` writes only to stdout, and redirects are not allowed, so `target/er-eval-v4-adjudicated/` exists but is empty.

## Caveats

These are the same as in work orders 32 and 33:

- 175 decided pairs against a spec of 200; the instructor's public channel guidance sets 170.
- Labels are assumed missing at random (MAR).
- Strata are small.
- Label corrections may bias the results.
- The results come from one model, one run, at the default temperature.
- The model never saw the labels.
- Cost was $0.0188.

## Orchestrator note

The instructor's guidance (rulings-11 item 3) requires that the adjudication workflow "must actually run, not just abstain".

- The workflow ran end to end: 61 real calls, all schema-valid.
- But every outcome was abstain.
- This probably does **not** meet the intent of the guidance.

A human decision is needed before the phase closes.
