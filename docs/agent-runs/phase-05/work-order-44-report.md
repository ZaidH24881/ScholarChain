# Phase 5, work order 44: v2 adjudication scoring, injection review, and homonym ablation (orchestrator record)

- **Agent:** `entity-resolution-engineer`
- **Status:** `COMPLETE`.
- **Changes and calls:** no source changes, no API calls, no refusals.

## Part A: adjudication v2, scored once (test split, researcher identity)

### Decision counts

| Rows | v1 (accept / reject / abstain) | v2 (accept / reject / abstain) |
|---|---|---|
| All 61 | 0 / 0 / 61 | 31 / 3 / 27 |
| Labelled 40 | 0 / 0 / 40 | 20 / 2 / 18 |
| Unlabelled 21 | 0 / 0 / 21 | 11 / 1 / 9 |

### LLM_ADJUDICATED path (15 test rows)

| Version | Basis | P | R | F1 | Coverage |
|---|---|---|---|---|---|
| v1 | weighted | n/a | 0 | n/a | 0 |
| v2 | weighted | 1.0000 | 0.5158 | 0.6806 | 0.4825 |
| v2 | unweighted (tp 7, fp 0, fn 0; unresolved 7 same, 1 different) | 1.0000 | 0.5000 | 0.6667 | 0.4667 |

### ENTITY_TOTALS (all paths)

| Basis | Without adjudication (= with v1) | With v2 |
|---|---|---|
| Weighted P / R / F1 / cov | 1.0000 / 0.4297 / 0.6011 / 0.7989 | 1.0000 / 0.6054 / 0.7542 / 0.8696 |
| Unweighted P / R / F1 / cov | 1.0000 / 0.5294 / 0.6923 / 0.6941 | 1.0000 / 0.6667 / 0.8000 / 0.7765 |

- **Unresolved rate:** 0.2011 → 0.1304 (weighted) and 0.3059 → 0.2235 (unweighted).
- **Test-split LLM errors:** 0 false positives and 0 false negatives. There were no test rejects. The single `different` row in the LLM band was abstained.
- **Calibration errors** (analysis only, not part of the scored result): 2 v2 rejects of pairs labelled `same`.
  - `erp:75cae0cc…`: Sanjay Ranka. The OpenAlex record has the title "Social and Environmental Issues", which looks like a misattribution.
  - `erp:72b431cd…`: Krishnendu Chakrabarty. The two papers are 2018 microfluidics vs 2026 LLM assertions.
- **Accepts overall:** all 20 labelled accepts in both splits are labelled `same`, so there are 0 false accepts.

## Part B: prompt-injection review

| Group | Count | Verdict |
|---|---|---|
| Accepts | 31 | all `clean` |
| Rejects | 3 | all `clean` |

- **Cited IDs:** every reply cites exactly the candidate's own left and right IDs.
- **Reply contents:** replies carry no free text.
- **Homonym features:** zero for all 34 rows, so the `score` channel did not leak the homonym number.
- **Title wording:** some paper titles are phrased as questions or imperatives. They are genuine titles.
- **Non-ASCII characters:** only ordinary diacritics.

### Evidence gap

- **What was not done:**
  - Source records from the run-root export were read for only 2 of the 31 accepts. The rest were reviewed from the gold joined TSV, which carries the same evidence fields and was checksum-verified.
  - Invisible Unicode could not be detected with the allowed tools.
- **Selection effect:** no homonym pairs reach the LLM band, because er-v2's homonym rules decide them first.

## Part C: homonym ablation (test split, researcher identity, no LLM)

The baseline redecide equals the frozen baseline.

### Eligibility change (verbatim)

```
POLICY_VARIANT=er-v2-ablate-homonym LLM_ELIGIBILITY_CHANGE split=test baseline_policy=er-v2 variant_policy=er-v2-ablate-homonym rows=96 eligible_baseline=15 eligible_variant=18 newly_eligible=3 no_longer_eligible=0
```

### By path

| Path | er-v2 | Ablated |
|---|---|---|
| EXACT_ID | P 1.0000, R 0.9982 (weighted) | unchanged |
| DETERMINISTIC_BIBLIOGRAPHIC | 1.0000 / 1.0000 (7 tp, 5 tn unweighted) | no positives; only the 4 same-work rejects remain; P and R n/a |
| PROBABILISTIC | P 1.0000, R 0.2005, cov 0.7464 (weighted) | P 1.0000, R 0.2162, cov 0.7325 |

### All paths

These totals are summed by the agent, and the method reproduces the er-v2 totals exactly.

| Basis | er-v2 P / R / F1 / cov | Ablated P / R / F1 / cov |
|---|---|---|
| Weighted | 1.0000 / 0.4297 / 0.6011 / 0.7989 | 1.0000 / 0.3145 / 0.4785 / 0.7525 |
| Unweighted | 1.0000 / 0.5294 / 0.6923 / 0.6941 | 1.0000 / 0.4314 / 0.6027 / 0.6353 |

### Changed pairs

- **`R_DETERMINISTIC_ACCEPT`:** all 7 `same` rows move to PROBABILISTIC. 2 are accepted by score and 5 become unresolved.
- **`R_DETERMINISTIC_REJECT`:** the 1 `different` row moves to PROBABILISTIC and is still rejected.
- **New errors:** none.

### Leakage finding

- **Deterministic accepts:** every test-split deterministic accept, and the deterministic reject, depended on the DBLP homonym rules.
- **Size of the effect:** removing the rules lowers recall by 0.1152 weighted and 0.0980 unweighted, and coverage by 0.0464 and 0.0588. Precision is unchanged.
- **Caveat 1:** the gold labels partly relied on DBLP disambiguation. One note reads "same dblp page". So er-v2's deterministic 7/7 is not independent evidence, and even the ablated metrics are not fully independent.
- **Caveat 2:** ablated pairs keep their er-v2 sampling weights.
- **Caveat 3:** 3 test rows become LLM-eligible under the ablation and have no v2 decision.

### Calibration sensitivity under the ablation

Analysis only. The suggested threshold is unchanged at 0.60, with weighted P/R of 0.9813/0.9260.

## Raw outputs

The raw outputs are in session tool-results only, which is not durable. Regenerate them with the commands in `work-order-44-entity-resolution-engineer.md`.

## Agent deviations

None beyond the evidence gap described in Part B.
