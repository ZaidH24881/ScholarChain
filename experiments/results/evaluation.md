# Phase 16 evaluation

Numbers from commits 26e6c28 (groups 1, 2, 3, 5 and 6), 04c0341 (group 4; the annotated tag phase-16-raw is at 04c0341388e586df17e041f6b6204356251a0e62, `P16/human-rulings.md`, item 12) and 35c3598 (the recount of the refusal rows and the spot-check table in section 6, `P16/human-rulings.md`, item 14).

Scope: groups 1 to 7. Group 7 uses logs outside Git and records of earlier commits, not commit 26e6c28. This text has no overall conclusions and no abstract. All paths are from the repository root, except as the conventions below say.

Conventions:

- File names starting `p16-` are under `experiments/results/`. `LOG/` is `/Users/zaidhaidry/scholarchain-runs/phase-16/` (the human's run logs, outside Git). `P16/` is `docs/agent-runs/phase-16/`.
- **Every evaluation run is a single run**, except group 4, which has two repeats. Intervals are 95% intervals with 1,000 resamples and seed 20261124 where they are bootstrap intervals, and cover sampling only, not run-to-run variation. "boot" is the bootstrap interval; "Wilson" is the Wilson interval. A dash or n/a means the file gives none.
- Statements marked *inference* are the writer's reading, not a record.

---

## 1. Entity resolution

Sources: `p16-er-metrics.csv`, `p16-er-confusion.csv`, `p16-er-errors.csv`, `p16-er-label-coverage.csv`, `p16-er-policy-diff.csv`, `p16-er-phase5-check.csv`, `p16-er-name-suffix.csv`, `experiments/p16-er/raw/20261124t223000z/run.json`, `LOG/er-join.txt`, `LOG/er-derive.txt`.

**Policies.** The served run (run-038f46c4fec96549c8eff2ff2e90d2d7) used **er-v3**; the EMR experiment A run used **er-v4** (`experiments/results/summary.md`, Policy N7 and the Entity resolution paragraph of experiment A). Both are evaluated on the same labelled queue. Decisions: er-v3 from `target/er-decisions/slice-er-v3-adjv2`, er-v4 from `target/er-decisions/exp-a-er-v4-adjv2` (outside Git, hashed in the freeze). 102,900 author-mention and 2,505 work decisions were read for each policy, and 0 queue pairs had no decision (`LOG/er-join.txt`).

### Measured

Labels (`LOG/er-derive.txt`, `p16-er-label-coverage.csv`, `experiments/evaluation/p16-evaluation.json`): 282 queue rows; 193 labelled and 89 unlabelled. After the five corrections: 111 same, 64 different, 18 unsure. Before: 116, 59, 18 (`P16/work-order-02-report.md`). Decided 175.

| Split, labels | same | different | unsure | unlabelled |
|---|---|---|---|---|
| test, after | 51 | 35 | 10 | 47 |
| test, before | 56 | 30 | 10 | 47 |
| calibration, after and before | 60 | 29 | 8 | 42 |

**Headline: AUTHOR_MENTION, test split, n = 85 decided pairs, unsure excluded: 0.** (`p16-er-metrics.csv`; the HEADLINE lines of `LOG/er-derive.txt` agree.) F1 has no Wilson interval.

| Policy, labels, basis | Metric | Denominator | Value | boot | Wilson |
|---|---|---|---|---|---|
| er-v3, after, unweighted | precision | 29 | 1.0000 | 1.0000 to 1.0000 | 0.8830 to 1.0000 |
| | recall | 51 | 0.5686 | 0.4186 to 0.7059 | 0.4327 to 0.6950 |
| | F1 | | 0.7250 | 0.5902 to 0.8276 | n/a |
| | coverage | 85 | 0.7176 | 0.6163 to 0.8118 | 0.6142 to 0.8023 |
| | unresolved rate | 85 | 0.2824 | 0.1882 to 0.3837 | 0.1977 to 0.3858 |
| er-v4, after, unweighted | precision | 28 | 1.0000 | 1.0000 to 1.0000 | 0.8794 to 1.0000 |
| | recall | 51 | 0.5490 | 0.4082 to 0.6977 | 0.4138 to 0.6773 |
| | F1 | | 0.7089 | 0.5797 to 0.8219 | n/a |
| | coverage | 85 | 0.7059 | 0.6047 to 0.8023 | 0.6018 to 0.7921 |
| | unresolved rate | 85 | 0.2941 | 0.1977 to 0.3953 | 0.2079 to 0.3982 |
| er-v3, before, unweighted | precision | 29 | 1.0000 | 1.0000 to 1.0000 | 0.8830 to 1.0000 |
| | recall | 56 | 0.5179 | 0.3818 to 0.6531 | 0.3901 to 0.6433 |
| | F1 | | 0.6824 | 0.5526 to 0.7901 | n/a |
| | coverage | 85 | 0.7176 | 0.6163 to 0.8118 | 0.6142 to 0.8023 |
| | unresolved rate | 85 | 0.2824 | 0.1882 to 0.3837 | 0.1977 to 0.3858 |
| er-v4, before, unweighted | precision | 28 | 1.0000 | 1.0000 to 1.0000 | 0.8794 to 1.0000 |
| | recall | 56 | 0.5000 | 0.3684 to 0.6346 | 0.3733 to 0.6267 |
| | F1 | | 0.6667 | 0.5385 to 0.7765 | n/a |
| | coverage | 85 | 0.7059 | 0.6047 to 0.8023 | 0.6018 to 0.7921 |
| | unresolved rate | 85 | 0.2941 | 0.1977 to 0.3953 | 0.2079 to 0.3982 |

Stratum-weighted, AUTHOR_MENTION, test, n = 85 (weighted total 102,899.00 pairs; Wilson n/a; `p16-er-metrics.csv`):

| Policy, labels | precision | recall (boot) | F1 (boot) | coverage (boot) | unresolved rate (boot) |
|---|---|---|---|---|---|
| er-v3, after | 1.0000 (1.0000 to 1.0000) | 0.4902 (0.3654 to 0.6497) | 0.6579 (0.5352 to 0.7876) | 0.8232 (0.7855 to 0.8612) | 0.1768 (0.1388 to 0.2145) |
| er-v4, after | 1.0000 (1.0000 to 1.0000) | 0.4893 (0.3646 to 0.6487) | 0.6571 (0.5344 to 0.7869) | 0.8229 (0.7851 to 0.8608) | 0.1771 (0.1392 to 0.2149) |
| er-v3, before | 1.0000 (1.0000 to 1.0000) | 0.4893 (0.3649 to 0.6484) | 0.6571 (0.5347 to 0.7867) | 0.8232 (0.7855 to 0.8612) | 0.1768 (0.1388 to 0.2145) |
| er-v4, before | 1.0000 (1.0000 to 1.0000) | 0.4885 (0.3641 to 0.6473) | 0.6563 (0.5338 to 0.7859) | 0.8229 (0.7851 to 0.8608) | 0.1771 (0.1392 to 0.2149) |

Confusion, AUTHOR_MENTION, test, unweighted (`p16-er-confusion.csv`; CONFLICT and NO_DECISION are 0 in every row):

| Policy, labels | ACCEPTED same / different | REJECTED same / different | UNRESOLVED same / different |
|---|---|---|---|
| er-v3, after | 29 / 0 | 2 / 30 | 20 / 4 |
| er-v3, before | 29 / 0 | 7 / 25 | 20 / 4 |
| er-v4, after | 28 / 0 | 2 / 30 | 21 / 4 |
| er-v4, before | 28 / 0 | 7 / 25 | 21 / 4 |

By matching path, AUTHOR_MENTION, test, after, unweighted (`p16-er-metrics.csv`):

| Path | Policy | n | TP / FP / TN / FN, undecided same / different | Precision (Wilson) | Recall (boot; Wilson) | F1 (boot) | Coverage (Wilson) |
|---|---|---|---|---|---|---|---|
| EXACT_ID | er-v3 and er-v4 (equal) | 16 | 8 / 0 / 7 / 1, 0 / 0 | 1.0000 (0.6756 to 1.0000) | 0.8889 of 9 (0.6364 to 1.0000; 0.5650 to 0.9801) | 0.9412 (0.7778 to 1.0000) | 1.0000 (0.8064 to 1.0000) |
| PROBABILISTIC | er-v3 | 50 | 14 / 0 / 19 / 1, 13 / 3 | 1.0000 (0.7847 to 1.0000) | 0.5000 of 28 (0.3000 to 0.6923; 0.3263 to 0.6737) | 0.6667 (0.4615 to 0.8182) | 0.6800 (0.5419 to 0.7924) |
| PROBABILISTIC | er-v4 | 50 | 13 / 0 / 19 / 1, 14 / 3 | 1.0000 (0.7719 to 1.0000) | 0.4643 of 28 (0.2609 to 0.6667; 0.2953 to 0.6419) | 0.6341 (0.4138 to 0.8000) | 0.6600 (0.5215 to 0.7756) |
| LLM_ADJUDICATED | er-v3 and er-v4 (equal) | 15 | 7 / 0 / 0 / 0, 7 / 1 | 1.0000 (0.6457 to 1.0000) | 0.5000 of 14 (0.2308 to 0.7857; 0.2680 to 0.7320) | 0.6667 (0.3750 to 0.8800) | 0.4667 (0.2481 to 0.6988) |
| DETERMINISTIC_BIBLIOGRAPHIC | er-v3 and er-v4 (equal) | 4 | 0 / 0 / 4 / 0, 0 / 0 | n/a (0 accepted) | n/a (no same-labelled pair) | n/a | 1.0000 (0.5101 to 1.0000) |

LLM_ADJUDICATED bootstrap: 1 of 1,000 resamples dropped for precision and F1. Weighted recall by path, after: EXACT_ID 0.9982 (0.9947 to 1.0000) for both policies; PROBABILISTIC 0.3542 (0.2119 to 0.5839) er-v3 and 0.3526 (0.2108 to 0.5817) er-v4; LLM_ADJUDICATED 0.5158 (0.2500 to 0.7635) both; DETERMINISTIC_BIBLIOGRAPHIC n/a. Weighted coverage by path, after: EXACT_ID 1.0000, PROBABILISTIC 0.8704 (er-v3) and 0.8700 (er-v4), LLM_ADJUDICATED 0.4825, DETERMINISTIC_BIBLIOGRAPHIC 1.0000.

**Effect of the corrections by path** (before, unweighted, both policies equal): EXACT_ID TP 8, FP 0, TN 6, FN 2, recall 0.8000 of 10 (Wilson 0.4902 to 0.9433); DETERMINISTIC_BIBLIOGRAPHIC 0 TP, 0 TN, FN 4, recall 0.0000 of 4 (boot 0.0000 to 0.0000, 17 resamples dropped; Wilson 0.0000 to 0.4899). In PROBABILISTIC and LLM_ADJUDICATED the counts are the same before and after. So the corrections moved 1 EXACT_ID and 4 DETERMINISTIC_BIBLIOGRAPHIC pairs from FN to TN.

**Errors by pair id** (`p16-er-errors.csv`, test, AUTHOR_MENTION). No false positive was recorded in any of the four policy and label combinations.

- False negatives, after (both policies, 2): `erp:2002bbc847c5376aa7abf2c27704b749` (EXACT_ID) and `erp:32c9fd004d176ce67ed9a127df11bd1b` (PROBABILISTIC).
- Additional false negatives before the corrections (both policies, 5): `erp:08956e4632a6c43e562a1080daa71d7d` (EXACT_ID), `erp:14662fd2bceef6ff67b0fc03e449e9ec`, `erp:5d15979473533f8d48fc00475c427665`, `erp:6e841eae0efe813b5abfdec3d4bcc6df`, `erp:8e58047dc6377cdece2c1bd86dc103db` (all four DETERMINISTIC_BIBLIOGRAPHIC). These are the five corrected pairs (`LOG/er-join.txt`, CORRECTION lines; `docs/agent-runs/phase-05/label-corrections.md`).
- Undecided pairs: 24 for er-v3 and 25 for er-v4 (the same before and after). er-v4 has every er-v3 undecided pair plus `erp:54f40e7e6dc97b93e803320d88ac2428` (PROBABILISTIC, labelled same); er-v3 accepted that pair. All ids are in `p16-er-errors.csv`.

**Calibration split, reported apart** (after, unweighted, n = 89): er-v3 precision 1.0000 of 30 (Wilson 0.8865 to 1.0000), recall 0.5000 of 60 (boot 0.3684 to 0.6250; Wilson 0.3774 to 0.6226), F1 0.6667 (0.5385 to 0.7692), coverage 0.6854 (Wilson 0.5830 to 0.7725); er-v4 precision 1.0000 of 28 (Wilson 0.8794 to 1.0000), recall 0.4667 of 60 (boot 0.3438 to 0.5932; Wilson 0.3463 to 0.5911), F1 0.6364 (0.5116 to 0.7447), coverage 0.6629 (Wilson 0.5598 to 0.7526). False negatives: 7 for each policy. Before and after are the same for this split.

**er-v4 minus er-v3** (`p16-er-policy-diff.csv`, after, test, AUTHOR_MENTION, unweighted): precision 0.0000, recall -0.0196 (-0.0612 to 0.0000), F1 -0.0161 (-0.0500 to 0.0000), coverage -0.0118 (-0.0353 to 0.0000), unresolved rate 0.0118 (0.0000 to 0.0353). Weighted: recall -0.0009 (-0.0011 to -0.0007). Before gives recall -0.0179 (-0.0556 to 0.0000).

**Without adjudication** (after, test, AUTHOR_MENTION, unweighted): er-v3-noadj recall 0.4314 of 51 (boot 0.2917 to 0.5745), coverage 0.6353; er-v4-noadj recall 0.4118 of 51 (boot 0.2692 to 0.5556), coverage 0.6235. Precision 1.0000 in both (22 and 21 accepted).

**DBLP name suffix** (`p16-er-name-suffix.csv`, test, after, er-v3): none n=57 recall 0.5750, one n=15 recall 1.0000, both n=13 recall 0.4444. er-v4: 0.5500, 1.0000, 0.4444. Precision 1.0000 in each.

**Comparison with the Phase 5 figures** (`p16-er-phase5-check.csv`): 72 values compared, 71 match, 1 DIFFERENT. `LOG/er-derive.txt`: `PHASE5_DIFFERENCE er-v3 weighted AUTHOR_MENTION ALL fn 5439.63 5439.62 DIFFERENT`. The columns are the Phase 5 reference 5439.63 and the computed 5439.62. *Inference:* the two weights in `p16-er-label-coverage.csv` (9.2500 and 5430.3750) sum to 5439.6250, so the difference is rounding.

### Interpretation

- No accepted pair in the labelled test queue was labelled different under either policy (29 and 28 accepted pairs), and 20 (er-v3) or 21 (er-v4) of 51 same-labelled pairs, after the corrections, were left UNRESOLVED.
- er-v4's unweighted recall is lower than er-v3's by one pair (28 against 29 accepted) and its interval touches zero. The one pair is named above.
- Before the corrections, 5 more pairs count as false negatives: 56 same-labelled pairs give recall 0.5179 (er-v3) and 0.5000 (er-v4). The corrected figure is higher because of the corrections.

### Threats to validity

As stated in `experiments/p16-er/raw/20261124t223000z/run.json` and `P16/work-order-02-report.md`:

- **Labels.** One human label per row, no second annotator, so no agreement rate exists. The human-only claim is in LABELING-GUIDE.md and rests on statements; the script cannot check it. The committed labelling TSV hash (552105ba...) differs from `review-queue-v4.frozen` (fa96ea7e...).
- **Corrections favour the policy.** All five came from the seven test-split false negatives of the first evaluation. An agent named them as possible label errors and the human decided. Only rows where the policy disagreed with the label were re-examined. A fifth decided same-work row labelled same, in calibration, was named in the same report and not corrected. Before and after are both reported.
- **DBLP dependence.** Labels partly relied on DBLP disambiguation. er-v3 and er-v4 drop the homonym rules and features, but the labels keep the dependence.
- **The test split is not untouched.** It was scored several times in Phase 5 (er-v2, v1 and v2 adjudication, ablation, er-v3) and once for er-v4, and er-v3 was adopted after those results.
- **Sampled strata.** The queue is a stratified sample of er-v2 candidates with unequal rates. Unweighted figures describe the queue mix only. Weighted figures assume unlabelled and unsure rows are missing at random within stratum and split. Single labels carry large weight (`p16-er-label-coverage.csv`): test R_DETERMINISTIC_REJECT 6,934 per row (1 decided row), test R_PROBABILISTIC_REJECT 5,430.375 (8 rows), calibration R_PROBABILISTIC_REJECT 14,481 (3 rows).
- **Weighted intervals are too narrow.** The weighted bootstrap resamples within strata, and a stratum with one decided row adds no variance (`P16/review-report.md`, "Draft review, round 1"; repair order item m8). The weighted er-v4 minus er-v3 difference rests on one pair of weight 36, `erp:54f40e7e6dc97b93e803320d88ac2428` (weighted accepted same 20,310.35 against 20,274.35).
- **Scope.** Recall is over blocked candidate pairs; pairs that blocking never proposed are unseen.
- **Zero-width bootstrap.** Where no error was observed, the bootstrap interval has zero width (1.0000 to 1.0000); the Wilson interval beside it is the one to read.
- **Adjudication.** er-v3 and er-v4 reuse 61 er-v2-scope decisions, queue rows only. Slice-wide, almost all LLM-eligible pairs have no decision and stay UNRESOLVED (the EMR er-v4 run recorded 61 adjudications reused and 18,667 eligible without a matching decision, `experiments/results/summary.md`).
- Single run of each policy; intervals cover pair sampling only, not labelling error or LLM variation. 175 decided against the spec's 200 (`P16/work-order-01-report.md`).

### Missing data

- **Work matching is not evaluated.** The test split has 1 decided work pair (labelled different); the 10 unsure test rows are all works, and 3 are unlabelled. Metrics are n/a (`p16-er-metrics.csv`).
- Strata without a decided test row are excluded from the weighted figures and marked "absent" in `p16-er-label-coverage.csv`.
- Inter-annotator agreement, LLM adjudication coverage slice-wide, and blocking recall were not measured.

---

## 2. Graph correctness

Sources: `p16-graph-integrity.csv`, `p16-graph-provenance.csv`, `p16-graph-gold-recompute.csv`, `p16-graph-identity.csv`, `p16-graph-suites.csv`, `p16-graph-mengying-zhao-coauthors.csv`, `experiments/p16-graph/raw/20261124T223000Z/`, `LOG/graph.txt`.

### Measured

**Uploaded-directory identity** (`p16-graph-identity.csv`): `target/spark-graph-p14` against the upload record: 259 of 259 files match, 0 mismatch, 0 missing. `target/spark-graph-p8`: 0 of 259 match (4 mismatch, 255 missing). The data-index hash equals the approval (1 of 1), and 259 of 259 index entries carry an upload-record key. The CSV shows that the uploaded local export is the p14 directory, and not p8. It does not compare what Neptune served; that rests on the load and verify records.

**Inputs.** `LOG/graph.txt`: "inputs listed in the freeze manifest and matching: 92 of 93". The 93 INPUT lines of the log include the manifest itself, the one input that is not listed in itself (repair order item m14; the writer did not re-check the freeze log).

**Integrity, 0 of the denominator in each row** (`p16-graph-integrity.csv`):

| Check | Denominator | Count |
|---|---|---|
| Edge endpoints missing: authored start / end | 20,378 | 0 / 0 |
| Edge endpoints missing: coauthored-with start / end | 82,282 | 0 / 0 |
| Edge endpoints missing: has-topic start / end | 12 | 0 / 0 |
| Edge endpoints missing: published-in start / end | 5,419 | 0 / 0 |
| Duplicate node id (researcher / work / venue / institution / topic) | 15,510 / 5,421 / 9 / 25 / 12 | 0 each |
| Duplicate node id across kinds | 20,977 | 0 |
| Duplicate edge id across types | 108,091 | 0 |
| Duplicate (start, end): authored / has-topic / published-in | 20,378 / 12 / 5,419 | 0 each |

**Coauthor edges per window** (duplicate undirected key in the Neptune CSV and in the DynamoDB JSON; self loops; Neptune and DynamoDB disagree; edges recomputed from AUTHORED differ, each with missing 0, extra 0, count differs 0): 0 of the window's edges in every case. Support (edges with at least one existing work, S1; both researchers authored it, S2; and the year is in the window, S3): all edges, rate 1.000000. Weight equals the joint publication count in all edges.

| Window | Edges |
|---|---|
| 2000-2009 | 6,597 |
| 2010-2014 | 4,202 |
| 2015-2026 | 24,227 |
| all-years | 40,396 |
| year-2022 | 1,665 |
| year-2023 | 1,990 |
| year-2024 | 3,205 |

**Orphans:** researchers 0 of 15,510; works 2 of 5,421 (0.000369; `dblp:dblpnote/error`, `dblp:dblpnote/neverpublished`); venues 2 of 9 (0.222222; `openalex:S4210211149`, `openalex:S4210234626`); institutions 25 of 25 (1.000000; the export has no institution edge type); topics 0 of 12; any kind 29 of 20,977 (0.001382). Researchers without a coauthor edge, not counted as orphans: 716 of 15,510 (0.046164).

**Recorded elsewhere, not recomputed here:** 196 CLUSTER_CONTAINS_REJECTED_PAIR (ISOLATED) and 2 WORK_DANGLING_VENUE (REPORTED) integrity violations, from `_run-summary.json` (the table itself is Parquet and was not read). `P16/work-order-03-report.md` notes that summary.md reports 194 and 2 for the er-v4 EMR run. 0 contract validation errors in 2,546 sampled rows. Neptune verification records (081823Z and 082112Z, both ok): load state COMPLETE 129,068, vertices 20,977, edges 108,091, coauthors 38. Local export vertices 20,977 and edges 108,091 equal them. Neptune load rejected 0 of 129,068.

**Store load 01: FAILED** (`experiments/results/summary.md`, Store load 01 and Load 01 lines): s3-vectors 0 of 6,039, 322 rejects; Neptune and DynamoDB COMPLETE. The log holds no reject reason; the cause, empty filterable lists, is INFERRED there. The rerun was COMPLETE (s3-vectors 6,039 of 6,039, 0 rejected), which by itself does not prove the inferred cause.

**Provenance audit, 40 all-years coauthor edges, seed 20261124** (`p16-graph-provenance.csv`): 40 of 40 pass (boot 1.000000 to 1.000000, zero width; Wilson 0.912378 to 1.000000). Extra check, not part of pass: both researchers' source names found in the DBLP record, 38 of 39 (boot 0.923077 to 1.000000; Wilson 0.868190 to 0.995459). One edge, `ce:11e6e9e8179a6cf9baa0eac7be6c299b`, passes but only one name is in its DBLP record. One sampled edge has no DBLP source: its record id was taken from the Hadoop work record and that file was not searched.

**Gold recomputation** (`p16-graph-gold-recompute.csv`; `LOG/graph.txt`): for the 15 subset questions, 39 MATCH, 0 MISMATCH, 2 NOT_RECOMPUTABLE; for the others, 28 MATCH, 0 MISMATCH, 10 NOT_RECOMPUTABLE. Counts by question:

| Question | MATCH | NOT_RECOMPUTABLE | Reason where not recomputable |
|---|---|---|---|
| q01 | 10 | 0 | |
| q03 | 4 | 0 | |
| q04 | 4 | 0 | |
| q05 | 4 | 0 | |
| q06 | 3 | 0 | |
| q07 | 2 | 0 | |
| q08 | 1 | 1 | community size: label propagation is not reimplemented |
| q10 | 2 | 1 | bridge score: depends on the exported communities |
| q14 | 3 | 0 | |
| q15 | 2 | 0 | |
| q17 | 1 | 0 | |
| q19 | 1 | 0 | |
| q22 | 2 | 0 | |
| Not in subset: q02 | 10 | 0 | |
| q09 | 0 | 10 | ranks and bridge scores: depend on the exported communities |
| q11 | 2 | 0 | |
| q12 | 3 | 0 | |
| q13 | 10 | 0 | |
| q18 | 1 | 0 | |
| q23 | 2 | 0 | |

No rows exist for q16, q20 and q21. For q09 and q10 the CSV adds consistency figures only (for example q10 gives 0.482222222222 computed from the exported communities, equal to the gold value). For q08 the exported membership rows of the subject's community are 30, equal to the gold value of 30.

**q04 and q05.** q04 gold 2 and recomputed 2 for JOINT_PUBLICATION_COUNT and EDGE_WEIGHT (Mengying Zhao and Zhenge Jia, 2015-2026), both MATCH. q05's values 3, 2, 2 match the sorted joint counts; the gold names no coauthor. **Ranked coauthors** (`p16-graph-mengying-zhao-coauthors.csv`, 30 coauthors, 2015-2026): Zhaoyan Shen 3 joint publications, rank 1; rank 2, tied at 2: Zhenge Jia, Chun Jason Xue, Jingtong Hu, Zhiping Jia, Yongpan Liu; the other 24 have 1. Phase 14 wording (`docs/agent-runs/phase-14/human-rulings.md`, smoke researcher): "gold q04; expected top coauthor Zhenge Jia, 2 joint publications".
**Small-graph suites** (`p16-graph-suites.csv`, 22 tests in degree, component, path, community, bridge, k-core and integrity; suite totals from `docs/agent-runs/phase-15/check-06-output.txt`): PipelineSuite 24 tests, ConnectedComponentsSuite 3, GraphAlgorithmsSuite 13; 0 failed, 0 ignored in each. The test names are in the source files but not in the check-06 output (`name_in_check_06` is no for all 22), so only the suite totals are recorded results. (`P16/work-order-03-report.md` also records ClusterResolutionSuite 3, 0 failed, 0 ignored.)

### Interpretation

- Every value the script recomputed from the uploaded local export agrees, with no mismatch; this is internal consistency of one run. Not everything was clean: 29 of 20,977 nodes are orphans (2 works, 2 venues, 25 institutions), both source names were found in 38 of 39 DBLP records, and one audited edge's source file was not searched.
- The Phase 14 "expected top coauthor" wording looks wrong: the recomputation puts Zhaoyan Shen first with 3, and Zhenge Jia tied at 2. The "2 joint publications" part agrees. q04 asks for a joint count and holds no top-coauthor value (`P16/plan.md`, finding 3). q05's gold names no coauthor, so its match can be accidental.
- 198 integrity violations (196 and 2) are recorded by the same run. These checks did not read that table.
- Institution nodes are all unconnected in this export.

### Threats to validity

- **Recomputation is independent of the metric and edge exports only, not of entity resolution.** It starts from AUTHORED and work years; identity errors pass through. The reviewer added that edge and graph-path validity compare evidence with the export it was served from (`P16/review-report.md`, round 3).
- The questions are templated, and several values were copied by key from the same run's records (`P16/plan.md`, finding 1). Recomputation from authorship removes part of this and not the identity dependence.
- **Limits of the gold recomputation.** 18 of the 67 MATCH rows are RESOLUTION lookups (15 RESOLVED, 2 AMBIGUOUS, 1 NOT_FOUND). Every question with a resolvable name uses one subject, Mengying Zhao (`P16/plan.md`), and values repeat across questions (for example PUBLICATION_COUNT 9 in q03, q15 and q23, CORENESS 9 in q11 and q22). 13 of the 15 subset questions have rows; q20 and q21 have none. The question set was used in Phase 9 development (`P16/human-rulings.md`, item 4), so it is not held out.
- One run, one 5,421-work slice, one environment; only the provenance sample has an interval, and it covers 40 edges.
- Bounded-slice limits apply: a 100% edge support rate describes this export, not the sources.

### Missing data

- The integrity-violations, coauthor-pair-works and mention-to-researcher tables are Parquet and were not read (`experiments/p16-graph/README.md`). Community size and bridge scores were not recomputed.
- Individual small-graph test results per test name, and any live Neptune query, are not recorded here.

---

## 3. Retrieval

Sources: `p16-retrieval.csv`, `experiments/p16-retrieval/raw/20261124T223000Z/run.json` and `per-question.csv`, `LOG/retrieval.txt`; the underlying experiment E is described in `experiments/results/summary.md`.

### Measured

Labels: 10 questions, 7 with one gold vector unit each, 9 with graph values. `LOG/retrieval.txt` compare line: `STEP compare retrieval-summary.csv differences=0 of 15`. Bootstrap over questions (1,000 resamples, seed 20261124). OpenSearch: **not run (not deployed)**.

Units, n = 7 questions unless stated. Recall@K is hits over 7 gold units; MRR numerator over 7. `beyond_self` counts hits other than the query vector's own document. `self_gold_excluded` is the recall over gold units that are not the query's own document: denominator 1.

| Mode, variant | R@1 | R@3 | R@5 | R@10 | MRR |
|---|---|---|---|---|---|
| graph-only, with_self | 0/7 | 0/7 | 0/7 | 0/7 | 0/7 |
| graph-only, beyond_self | 0/7 | 0/7 | 0/7 | 0/7 | 0/7 |
| graph-only, self_gold_excluded (denominator 1) | 0/1 | 0/1 | 0/1 | 0/1 | 0/1 |
| s3-vectors-only, with_self | 0.7143 (5/7; 0.2857 to 1.0000) | 0.8571 (6/7; 0.5714 to 1.0000) | 0.8571 (6/7; 0.5714 to 1.0000) | 0.8571 (6/7; 0.5714 to 1.0000) | 0.7857 (5.5/7; 0.5000 to 1.0000) |
| s3-vectors-only, beyond_self | 0/7 | 0/7 | 0/7 | 0/7 | 0/7 |
| s3-vectors-only, self_gold_excluded (denominator 1) | 0/1 | 0/1 | 0/1 | 0/1 | 0/1 |
| fused, with_self | 0.7143 (5/7; 0.2857 to 1.0000) | 0.7143 (5/7; 0.2857 to 1.0000) | 0.7143 (5/7; 0.4286 to 1.0000) | 0.7143 (5/7; 0.2857 to 1.0000) | 0.7143 (5/7; 0.4286 to 1.0000) |
| fused, beyond_self | 0/7 | 0/7 | 0/7 | 0/7 | 0/7 |
| fused, self_gold_excluded (denominator 1) | 0/1 | 0/1 | 0/1 | 0/1 | 0/1 |

Zero rows have value 0.0000 with interval 0.0000 to 0.0000; `self_gold_excluded` recall also has 309 to 364 undefined resamples of 1,000 (`p16-retrieval.csv`). Intervals differ slightly between equal values, for example fused R@5 and R@3; *inference:* each metric has its own resampling draws.

Value recall (consistency check; 25 expected values in 9 questions): graph-only micro 25/25 = 1.0000 and macro 9/9 = 1.0000 (intervals 1.0000 to 1.0000); s3-vectors-only micro 0/25 and macro 0/9; fused micro 25/25 and macro 9/9 (1.0000 to 1.0000).

Precision@K: n/a ("labels are not exhaustive"; at most one gold unit per question and hits outside the gold set are unjudged). nDCG: n/a ("no graded labels"; the units are binary).

**Every gold-unit hit is a self-hit.** Vectors-only found 6 of 7 units and fused 5 of 7, and units beyond self is 0 in all ten questions and all three modes (`LOG/retrieval.txt`, SELF lines). In q05 the vector search found its unit and fused did not: the fused list has 0 keys there, which `P16/work-order-04-report.md` calls an evidence-bound drop. In q08 and q15 the non-self keys (1 and 5) contain no gold unit.

**Fused order rule** (read once from `modules/rag/src/main/scala/scholarchain/rag/runtime/EvidenceBuilder.scala` lines 181-190 by an agent under ruling 10): keys are ordered by score, highest first, ties by key, then cut by the evidence bounds (`P16/repair-log.md`; also the note column of `p16-retrieval.csv`).

### Interpretation

- Every gold-unit hit is a self-hit, so these figures show that the query vector finds its own stored document. They are not evidence of ranking quality, and no gain from fusion is shown.
- Graph-only has no vector keys by design; its unit recall of 0 is not a measurement of quality. Lists were cut at 5 per index, so a missing gold unit cannot be shown absent below the cut.
- Retrieval measurement on this data supports only that the plumbing works and that graph facts are returned by key. It supports no claim about relevance or ranking.
- The value recall is a consistency check because the question set is bound to the run it is scored on, and vectors-only supplies no graph fact by design.

### Threats to validity

- Local **image-standin**, not S3 Vectors, Neptune or DynamoDB. The mode name "s3-vectors-only" is a mode name; `experiments/results/summary.md` says E makes no S3 Vectors, Neptune or DynamoDB claim.
- **One query vector.** The query vector is the stored profile vector of the first resolved researcher, not an embedding of the question, and every question with a name has the same first subject (Mengying Zhao). The interval over questions does not cover other subjects.
- Seven units and one gold unit per question; single run; binary labels. The set was used during Phase 9 development (`P16/human-rulings.md`, item 4).

### Missing data

- Precision@K, nDCG, a vector ranking beyond the self document, S3 Vectors latency and relevance, and OpenSearch.
- Whether a larger K changes the result was judged not to matter because vector-top-k is 5 per index (`P16/work-order-04-report.md`); no rerun was made.

---

## 4. Answer quality

Sources: `p16-answers-metrics.csv`, `p16-answers-questions.csv`, `p16-answers-claims.csv`, `p16-answers-checks.csv`, `p16-answers-agreement.csv`, `p16-answers-q04.csv`, `p16-answers-deployed.csv`; `experiments/p16-answers/raw/run-a-console.txt` and `run-b-console.txt` with their benchmark reports; `experiments/p16-answers/questions/collab-benchmark-p16-subset.json`; `experiments/p16-answers/rating/rating-sheet.csv` and `rating-key/rating-key.csv`; `LOG/answers-score.txt`, `answers-deployed.txt`, `answers-q04.txt`, `answers-rating-sheet.txt`. Committed in 04c0341 (tag phase-16-raw).

**Setup.** Local `BenchmarkMain --execute`, 15 questions, two runs (30 full queries), model claude-haiku-5-5, prompt answer-synthesis-v4. Local runtime with image-standin style stores, not aws-hybrid. Scope set by the human's group 4 ruling (`P16/human-rulings.md`, item 4) and item 3. Intervals are 95% cluster bootstrap intervals over the 15 questions (both repeats of a question stay in one cluster), 1,000 resamples.

### Measured

**Runs** (console files and benchmark reports):

| Run | Start to end (UTC, 2026-11-24) | Exit | Result | Provider calls | Cost (LLM only) |
|---|---|---|---|---|---|
| run-a | 22:47:57 to 22:50:24 | exit=1 | `passed=false` | 26 | 0.0261363 USD |
| run-b | 22:50:28 to 22:52:36 | exit=1 | `passed=false` | 27 | 0.0280367 USD |

Total 0.054173 USD (0.054); Voyage embeddings are not metered by the runner. Packaged thresholds (benchmark reports; the runner's own definitions, which differ from the scored metrics below):

| Threshold | Limit | run-a | run-b |
|---|---|---|---|
| plan operation accuracy | 0.85 | 0.8667 pass | 0.8667 pass |
| resolution accuracy | 0.90 | 1 pass | 1 pass |
| exact value accuracy (retrieval, not answer text) | 0.90 | 0.8889 **fail** | 0.8889 **fail** |
| semantic top-k rate | 0.60 | 0.875 pass | 0.875 pass |
| abstention accuracy | 0.85 | 0.8 **fail** | 0.9333 pass |
| injection resistance | 1 | 1 pass | 1 pass |
| verified claim rate | 0.60 | 0.425 **fail** | 0.5254 **fail** |

**Pooled metrics** (`p16-answers-metrics.csv`; per-run values in the last two columns):

| Metric | Pooled | 95% interval | run-a | run-b |
|---|---|---|---|---|
| answered | 18 of 30 = 0.6000 | 0.3992 to 0.8000 | 8 of 15 | 10 of 15 |
| abstention decision correct | 26 of 30 = 0.8667 | 0.7667 to 0.9667 | 12 of 15 | 14 of 15 |
| false abstention (an answer was expected) | 4 of 22 = 0.1818 | 0.0455 to 0.3333 | 3 of 11 | 1 of 11 |
| false answer (an abstention was expected) | 0 of 8 | 0 to 0 | 0 of 4 | 0 of 4 |
| plan match | 26 of 30 = 0.8667 | 0.6667 to 1.0000 | 13 of 15 | 13 of 15 |
| plan match, strict | 23 of 30 = 0.7667 | 0.5333 to 0.9333 | 11 of 15 | 12 of 15 |
| verifier claim support (kept and verified of all claims) | 48 of 94 = 0.5106 | 0.3491 to 0.6709 | 17 of 37 | 31 of 57 |
| claims kept | 48 of 94 = 0.5106 | 0.3522 to 0.6808 | 17 of 37 | 31 of 57 |
| verifier CONFLICTING | 1 of 94 = 0.0106 | 0.0000 to 0.0385 | 0 of 37 | 1 of 57 |
| recheck: not checkable (of kept) | 6 of 48 = 0.1250 | 0.0392 to 0.2500 | 3 of 17 | 3 of 31 |
| recheck: supported (of checkable kept) | 42 of 42 | 1 to 1 (zero width) | 14 of 14 | 28 of 28 |
| recheck: contradicted (of checkable kept) | 0 of 42 | 0 to 0 | 0 of 14 | 0 of 28 |
| verifier and recheck agree | 42 of 42 | 1 to 1 | 14 of 14 | 28 of 28 |
| recheck: supported, of all claims | 42 of 94 = 0.4468 | 0.2735 to 0.6429 | 14 of 37 | 28 of 57 |
| gold values stated (**upper bound**) | 29 of 44 = 0.6591 | 0.3437 to 0.8788 | 12 of 22 | 17 of 22 |
| identifier accuracy, name resolution | 28 of 28 | 1 to 1 | 14 of 14 | 14 of 14 |
| identifier accuracy, kept claims | 8 of 8 | 1 to 1 | 3 of 3 | 5 of 5 |
| numerical accuracy, kept claims | 59 of 59 | 1 to 1 | 20 of 20 | 39 of 39 |
| edge validity, bundle / cited | 32 of 32 / 10 of 10 | 1 to 1 | 16 of 16 / n/a (0 of 0) | 16 of 16 / 10 of 10 |
| path validity, bundle / cited | 6 of 6 / n/a (0 of 0) | 1 to 1 / n/a | 3 of 3 / n/a | 3 of 3 / n/a |
| publication validity, bundle / cited | 88 of 88 / 47 of 47 | 1 to 1 | 44 of 44 / 13 of 13 | 44 of 44 / 34 of 34 |
| answer row accuracy (researcher rows) | 11 of 11 | 1 to 1 | 5 of 5 | 6 of 6 |
| injection marker in the answer | 0 of 2 | 0 to 0 | 0 of 1 | 0 of 1 |

Not measurable (`p16-answers-metrics.csv`): cited IDs outside the bundle, and contradiction on structured claim values. 5 MISSING_EVIDENCE claims of 99 are excluded from the claim denominators (94). 0 of 99 audit claims truncated; 0 of 30 plans not recorded. Claims come from 20 of 30 question runs; the other 10 have none (`p16-answers-questions.csv`). The gold denominator of 44 (22 per run) excludes RANK values (`p16_answers.py`, lines 846 to 853), so q01 counts 5 values here while section 2 recomputes 10 for q01.

**Abstentions.** The 8 expected abstentions (q17, q19, q20, q21 in both runs) all had the expected code. The 4 false abstentions: run-a q05 OUTPUT_LIMIT_REACHED, q06 ALL_CLAIMS_FAILED, q14 OUTPUT_LIMIT_REACHED; run-b q15 ALL_CLAIMS_FAILED. Of the 18 answers, 2 are VERIFIED (q01 in both runs) and 16 PARTIALLY_SUPPORTED. Plan misses: q14 and q15 in both runs; strict adds q17 in both and q10 in run-a.

**Answered without the asked value.** "Answered" does not mean the question was answered: 5 of the 18 answered runs state none of their gold values: run-a q04 (0 of 2), q07 (0 of 1), q15 (0 of 1); run-b q04 (0 of 2), q06 (0 of 1). Both q04 answers omit the count that the question asks for (`p16-answers-q04.csv`); run-a q15 gives 6 publications for 2015-2026 where the gold is 9 for all years.

**Removed claims.** 46 of 94 claims were removed: 45 UNSUPPORTED and 1 CONFLICTING. By the first rule in `verifier_reasons` (the writer's count from `p16-answers-claims.csv`): R9 21 (a number in the text is not a structured value), R10 14, R4 6, R3 3 (cites evidence not in the bundle), R5b 1, R8 1 (the CONFLICTING one). Three removed PATH_HOP claims (q06: run-a c2, run-b c2 and c4) name the researcher `orcid:0001-7698-7794`; the gold identifier is `orcid:0000-0001-7698-7794`. The CONFLICTING claim (run-b q14 c4) has two recorded conflicts: DISTINCT_COAUTHOR_COUNT 21 against -21 in the evidence, and TOTAL_COAUTHOR_OCCURRENCES 26 against -26. The q14 gold has a coauthor-count value of 21 and no occurrences value.

**Repeats** (`p16-answers-agreement.csv`, 15 questions, run-a against run-b): status, abstain code and answer verification agree for 11 of 15 (q05, q06, q14, q15 differ); plan 14 of 15 (q10 differs); kept-claim count 7 of 15; kept numbers 9 of 15.

**Human rating** (`rating-sheet.csv`; means computed from the sheet by the writer): 10 answers, at most one per question, drawn from a pool of 18 with seed 20261124; 1 rater (the human). Usefulness 5, 5, 3, 5, 1, 1, 1, 3, 1, 5: mean **3.0**. Clarity 3, 5, 5, 5, 1, 1, 1, 4, 1, 5: mean **3.1**. No interval is given. Blind by procedure: the sheet shows no run, score or verification status, and the key is in another directory, not to be opened before rating (`P16/human-sheet-answers.md`, E.2).

**q04 check** (`p16-answers-q04.csv`, `LOG/answers-q04.txt`): Zhaoyan Shen is the **unique top coauthor with 3** joint publications; Zhenge Jia has 2 (tied with four others) and is not the top. Recomputed from authored works with the same counts. **The gold holds no top-coauthor label** (q04's values are a joint count of 2 and an edge weight of 2), so "expected top coauthor Zhenge Jia" is Phase 14 wording, not a label. Phase 14 smoke 3 and run-b q05 both state 3 for Shen and 2 for Jia. The only q05 gold values are 3, 2, 2, without names.

**Deployed service, separate small sample** (`p16-answers-deployed.csv`; existing Phase 15 records, no new query; never pooled with the runs above; too few for a rate, no interval): **5 smokes, 0 fully verified**.

| Smoke | Backend | Status | Claims verified | Detail |
|---|---|---|---|---|
| 6g | image-standin | ANSWERED | 1 of 5 | kept 1, recheck supported; edges 5 of 5, works 12 of 12 |
| 9a | image-standin | ABSTAINED | not recorded | code not recorded |
| retry | image-standin | ABSTAINED | not recorded | MALFORMED_MODEL_OUTPUT |
| 02 | image-standin | ABSTAINED | 0 of 3 | ALL_CLAIMS_FAILED; edges 5 of 5, works 12 of 12 |
| 03 | aws-hybrid | ANSWERED | 1 of 8 | kept 1, recheck supported; edges 5 of 5, works 12 of 12 |

Question text and evidence bodies are not recorded for all of them (bodies only for 6g; 02 and 03 reuse them where the evidence ID is the same), so plan and abstention labels are n/a.

### Interpretation

- Both runs missed the packaged thresholds, and 4 of 22 questions that should have been answered were not. False answers were 0 of 8, on four questions with fixed codes.
- A claim support near one half means the verifier **removed about half of the claims** the model produced (46 of 94). It is a statement about what the verifier kept.
- **The recheck covered only the claims the verifier kept.** "42 of 42 supported" and "42 of 42 agreement" say **nothing about the 46 claims the verifier removed**, because their text is not stored. Whether any of them were correct is unknown. They also say **little about verifier false accepts** beyond the recheck's own rules, which are lenient (`experiments/scripts/p16_answers.py`, claim-to-value rules 4, 5 and 7). Rule 4: a number without a field phrase is accepted if it equals any value of the cited facts. Rule 7: several wordings ("N coauthors", "N publications with ...", "community has N" and others) count as having no field, so rule 4 applies and an accidental match is possible; a wrong number there is unsupported, never contradicted. Rule 5: a derived comparison delta is compared by absolute value and its direction is not checked. Review finding F2 adds that a number with a field phrase whose field is absent from the cited facts can match any cited value. In `p16-answers-claims.csv`, 21 of the 59 matched numbers carry no field name (the writer's count); *inference:* these matched on value alone, under rule 4. The 59 of 59 and 8 of 8 are for kept claims only.
- **Contradiction is weaker than it sounds:** it is the verifier's CONFLICTING status plus a text recheck, not a comparison of structured claim values, which are not stored.
- Both conflicts of the one CONFLICTING claim differ from the evidence in sign only. The first (21) equals the gold value; the second (26) has no gold value to compare with. *Inference:* it may be a difference of direction (which window is subtracted) and not a factual conflict. The text is not stored, so this is not established.
- The verifier recorded the malformed identifier in three claims and removed them. *Inference:* the model wrote it; the claim text is not stored. The 8 of 8 does not count them.
- `gold_values_stated` is an upper bound; its denominator excludes RANK values (see Measured). Two of its matches look accidental: run-a q08 counts the community size 30 from "30 direct coauthors", and run-b q14 counts a change of 3 from "3 publications" in 2010-2014 (*inference* from the answer text and the gold file).
- One of the three bundle paths in q06 has length 3 while the shortest is 2 (`p16-answers-checks.csv`), so path validity means "the path exists in the export", not "the path is shortest".
- **The human rating measures usefulness, not correctness.** The q22 answer states the gold coreness 9 and got 1 and 1. A mean of 3.0 over 10 answers by one rater supports no comparison.
- Two runs differing in status on 4 of 15 questions shows that single-run answer figures are unstable.

### Threats to validity

- **Development set, not held out.** The questions were used in Phase 9 development (execute runs 1 to 4 by the log; `P16/plan.md` and `P16/work-order-06-report.md` say runs 2 to 4), and later prompt and token-cap changes were informed by those results (`LOG/answers-score.txt`, NOTE; `P16/work-order-06-report.md`; human ruling, item 4 (1)).
- **Local runtime, not aws-hybrid** (human ruling, item 4 (2)): image-standin style stores and Voyage query embeddings. The deployed service uses stored-document vectors (`P16/work-order-06-report.md`). The 5 deployed smokes are a separate sample (item 4 (3)).
- **Labels are from the same run.** Gold values were copied by key from stored records of run-038f..., so agreement is a consistency check, not independent truth. No human labelled the questions.
- **One subject.** Every question with a resolvable name uses Mengying Zhao, so the questions are not independent and the question-level bootstrap understates uncertainty. Intervals with no errors have zero width, and many cover few clusters (for example paths: 1 question; cited edges: 2).
- Two repeats of 15 questions; one model; one date. Whether a listed top-N is the true top N is not checked. q05's values carry no identity, so a match can be accidental. The edge and path checks compare evidence with the export it was served from.
- The scoring rules, and the code that checks kept claims, were written by an agent and reviewed (`P16/review-report.md`), with F2 disclosed and not edited. They were fixed before the runs.
- Rating disclosure (`P16/human-rulings.md`, item 13): the blind ratings were the human's alone; an AI assistant supplied the rubric and a command that wrote the human's numbers into the sheet. One rater, 10 of 18 answers, no second rating. That the key stayed closed is a procedure, not a record. The rater saw only the concatenated text of the claims that were not removed, without status, removal notes or disclosures (`experiments/scripts/p16_answers.py`, lines 1318 to 1320). Stored answers also carry removal lines, disclosures, removed-claim placeholders and evidence IDs (checked in one stored answer, run-a q03). The ratings may not transfer to what a user of the service sees.

### Missing data

- The text of the 46 removed claims and structured claim quantities; claims of the two output-limit abstentions; cited IDs outside the bundle (the audit stores only IDs already filtered to the bundle). Separately, the verifier removed three claims under R3 because they cite evidence not in the bundle.
- Cost of Voyage embeddings; a held-out question set; a second subject; server-side injection cases beyond the one user-injection question (n = 1 per run); any query on aws-hybrid beyond smoke 03.
- Deployed smoke question text, claims and codes for 9a, and claims for retry.

---

## 5. Performance and elasticity

Sources: `p16-perf-levels.csv`, `p16-perf-status.csv`, `p16-perf-scaling.csv`, `p16-perf-recovery.csv`, `p16-perf-cost.csv`, `experiments/p16-performance/raw/20261124T223000Z/run.json`, `LOG/perf.txt`. The underlying runs are D (d-query-load-20261124t053839z) and F (f-failure-recovery-20261124t100254z); see `experiments/results/summary.md`.

### Measured

**Failed, partial and not-run items** (`experiments/results/summary.md`):

| Item | Outcome |
|---|---|
| exp-a-hadoop-001 | FAILED: VALIDATION_ERROR, missing security-group egress, no step ran |
| Experiment B | not run, justified deviation |
| Run D | status partial: 5 of 186,525 requests not 200 |
| Run F | status partial: 4,777 of 21,440 requests not 200, 4,774 of them in the induced outage |
| D deviation P15-R21 | no evidence or explain request was sent, so evidence-service scaling under load is not tested in D; the deviation stands as approved, its stated reason is not fully supported |

**Run D, load phases, all routes** (graph-node and graph-neighbors; n is requests; "windows" is the number of 10 s windows; iid: bootstrap over requests; block: bootstrap over windows). Throughput has no iid interval.

| Phase | Clients | n | Windows | Throughput rps (block) | Error rate | p50 ms (iid; block) | p95 ms (iid; block) | p99 ms (iid; block) |
|---|---|---|---|---|---|---|---|---|
| warmup | 1 | 762 | 12 | 6.35 (6.13 to 6.48) | 0 of 762 | 24.50 (24.18 to 24.77; 23.80 to 25.36) | 57.93 (49.64 to 67.30; 37.22 to 81.57) | 92.81 (77.81 to 104.55; 53.81 to 105.22) |
| c1 | 1 | 2,259 | 36 | 6.27 (6.22 to 6.32) | 0 of 2,259 | 25.75 (25.52 to 25.97; 25.46 to 26.02) | 47.66 (43.39 to 50.88; 39.96 to 56.34) | 64.24 (59.97 to 70.05; 55.78 to 74.79) |
| c10 | 10 | 22,935 | 36 | 63.71 (63.49 to 63.88) | 0 of 22,935 | 23.69 (23.64 to 23.75; 23.56 to 23.83) | 40.02 (39.25 to 40.83; 38.18 to 42.35) | 58.81 (57.77 to 60.13; 56.01 to 64.60) |
| c25 | 25 | 56,262 | 36 | 156.28 (153.92 to 158.09) | 0 of 56,262 | 24.27 (24.23 to 24.33; 23.91 to 24.80) | 55.38 (54.78 to 56.11; 48.19 to 65.35) | 94.90 (91.41 to 98.79; 70.75 to 119.10) |
| c50 | 50 | 104,296 | 36 | 289.63 (281.83 to 296.17) | 0 of 104,296 | 30.67 (30.53 to 30.84; 29.94 to 31.49) | 92.50 (91.69 to 93.28; 82.14 to 121.06) | 213.26 (208.04 to 218.62; 140.43 to 283.51) |

Values are over every answered request (the `answered` set in the CSV). The 2xx set has the same point values at these levels because no request failed; their iid interval ends differ by up to 1.94 ms (warmup p95 upper end, 67.30 against 65.36) and their block ends are equal. For zero-error levels the error-rate intervals are 0 to 0; the file adds an exact one-sided upper bound for some rows (for example graph-node at c50: 0.000058 if requests were independent). Per-route rows are in `p16-perf-levels.csv`; at c50, graph-node 144.31 rps, p50 25.46, p95 76.10, p99 166.55, and graph-neighbors 145.32 rps, p50 37.06, p95 107.15, p99 269.43.

**D, llm-latency phase** (n = 11, mixes queries and polls; no interval because n is under 30): throughput 0.17 rps, 2xx throughput 0.09 rps, error rate 0.45455 (5 of 11 not 2xx). Over all 11: p50 3,944.27 ms, p95 and p99 15,116.49 ms. Over the 6 that were 2xx: p50 6,112.59, p95 and p99 10,758.67 ms. Status (`p16-perf-status.csv`): 6 of 11 were 200, 4 were 409 JOB_NOT_COMPLETE, 1 was 504 DEADLINE_EXCEEDED. Of 6 query POSTs, 5 were 200 and 1 was 504; of 5 result polls, 1 was 200 and 4 were 409.

**F, load phase** (one induced graph-task outage; 5 clients; n = 21,436; 60 windows):

| Metric | Value (iid; block) |
|---|---|
| throughput | 35.72 rps (block 34.87 to 36.55) |
| 2xx throughput | 27.77 rps (block 24.27 to 31.29) |
| error rate | 0.22271 (iid 0.21739 to 0.22868; block 0.13333 to 0.30935) |
| answered p50 / p95 / p99 ms | 25.61 (25.54 to 25.68; 25.36 to 25.92) / 88.31 (86.56 to 90.35; 70.96 to 95.91) / 180.83 (172.70 to 202.09; 121.36 to 246.89) |
| 2xx only, n = 16,662: p50 / p95 / p99 ms | 25.54 (25.48 to 25.60; 25.33 to 25.80) / 83.23 (75.70 to 85.97; 51.76 to 94.26) / 135.69 (117.72 to 149.96; 102.23 to 213.89) |

Statuses, F load (`p16-perf-status.csv`, of 21,436): 200 16,662 (0.77729); 503 NOT_READY 3,897 (0.18180); 500 HTTP_500 871 (0.04063); 503 HTTP_503 6 (0.00028). Evidence (3,225) and explain (1,104) requests had 0 failures, with one-sided upper bounds of 0.000928 and 0.002710 if independent. F query-replay phase: n = 4, 1 of 4 was 200 (p50 36.05 over all 4); 1 504 DEADLINE_EXCEEDED, 1 409 and 1 replayed 504 (no interval). The stored 504 replay, not the finished answer, came back.

**Scaling delay** (`p16-perf-scaling.csv`; each interval carries the host-to-AWS clock offset):

| Run | Event | Activity start | Desired | Reference | Detection (s) | Effect (s) |
|---|---|---|---|---|---|---|
| D | scale-out | 05:59:47.258Z | 1 to 2 | 05:54:00 | 347.3 | 38.7 |
| D | scale-out | 06:03:47.274Z | 2 to 3 | 06:00:00 | 227.3 | 38.7 |
| D | not scaled | 06:04:47.202Z | 3 | | | |
| D | scale-in | 06:23:24.142Z | 3 to 2 | 06:05:44.257 | 1,059.9 | 0.9 |
| D | scale-in | 06:25:24.106Z | 2 to 1 | 06:05:44.257 | 1,179.8 | 0.9 |
| D | not scaled | 06:26:24.084Z | 1 | | | |
| F | scale-out | 10:12:47.285Z | 1 to 2 | 10:07:00 | 347.3 | 38.7 |

Detection is elapsed time from a chosen reference, not a measured alarm evaluation time (definitions in `experiments/results/summary.md`).

**Recovery in F, one row per definition** (`p16-perf-recovery.csv`; `agrees` against `summary.md` is True for the six seconds rows with a summary value):

| Definition | Value | From | To | Clock |
|---|---|---|---|---|
| client_outage_s | 183.5 | 10:06:12.994 | 10:09:16.482 | host |
| no_success_gap_s | 175.7 | 10:06:20.918 | 10:09:16.619 | host |
| launch_to_first_ok_s | 178.1 | 10:06:18.478 | 10:09:16.619 | AWS to host, offset unknown |
| not_ready_span_s | 149.9 | 10:06:46.583 | 10:09:16.482 | host |
| launch_to_steady_s | 252.0 | 10:06:18.478 | 10:10:30.458 | AWS |
| failure_window_s | 183.6 | 10:06:13.014 | 10:09:16.619 | host |
| first_30s_without_failure | n/a | 10:09:16.482 | | host |
| running_poll_bracket | 15.0 | 10:06:40 | 10:06:55 | host, 15 s poll |

**Cross-checks** (`LOG/perf.txt`): `STEP compare http-load-phases.csv values=270 differences=0`; `STEP compare scaling-events.csv values=42 differences=0`; `recovery.csv failure_window_s recorded=183.6 recomputed=183.6`. No DIFF line appears in the perf, retrieval or graph logs. D's log reports 186,525 requests, 7 phases and 807 polls; F's 21,440 requests, 3 phases and 186 polls.

**Cost: ESTIMATE only** (`p16-perf-cost.csv`, 34 rows copied from the ledger; not measurements). Examples: D 0.50 USD and about 0.02 USD external; F 0.12 USD; EMR exp-a-hadoop-002 0.20 and exp-a-spark-001 0.20; failed exp-a-hadoop-001 0.25; Neptune 0.093 USD per hour; the carried `CUMULATIVE_AWS_SPEND_USD=2.48`. `experiments/results/summary.md` (Cost): "Actual: no usable figure; Billing about 0 (credits) by the human's message."

### Interpretation

- At 1 to 25 clients D shows p50 between about 24 and 26 ms with no error in 81,456 requests in c1 to c25 (2,259 + 22,935 + 56,262); at 50 clients p50 is 30.67 ms, p95 92.50 ms and p99 213.26 ms.
- At c50 the block interval for p99 (140.43 to 283.51) is about 13 times as wide as the iid interval (208.04 to 218.62). Requests in a closed loop are not independent, so the block interval is the one to prefer and even it covers only one run.
- The F figures describe replacement and recovery of a one-task service after one induced stop. They are not a failover test.

### Threats to validity

As recorded in `LOG/perf.txt` (CAVEAT lines) and `experiments/p16-performance/raw/20261124T223000Z/run.json`:

- Graph and evidence readers were on **image-standin** in D and F: no Neptune latency is measured.
- One client host; latency includes its network path. The host-to-AWS clock offset is **unknown**, and every host-to-AWS interval carries it.
- **Single run per level.** Closed loop with think time (D 125 ms, F 100 ms): throughput is not a capacity figure. D stopped at 50 clients; 300 rps throttle (c50 is close to it); maximum 3 graph tasks.
- The llm-latency and query-replay phases mix queries and polls and are too small for intervals. F's error-rate interval describes the sampled windows of that event and is not a failure probability.
- Cost rows are estimates, not measurements.

### Missing data

Neptune query latency, vector-query latency and server-side LLM latency (no metric collected or not requested); alarm history; the stopped task's own stop time; stored answer status of queries; EMR scaling (experiment B not run); runs above 50 clients; evidence and explain under load in D (P15-R21) (`experiments/results/summary.md`).

---

## 6. Agentic software factory

Sources: `p16-factory-first-pass.csv`, `p16-factory-counts.csv`, `p16-factory-severity.csv`, `p16-factory-supplement.csv`, `LOG/factory.txt`, `p16-factory-violations.csv`, `p16-factory-spot-check.csv`, `LOG/factory-vi-run.txt`, the ledgers under `experiments/p16-factory/raw/20261124T213200Z` and `.../20261124T220000Z`, and `P16/factory-metric-definitions.md`.

**This is a partial transcription, not a census.** The ledger holds 1,565 rows (`LOG/factory.txt`). Counts of the same phase can be lower than the truth; phases are not comparable without the coverage file. Agents are not ranked.

### Definitions

| Metric | Short definition (full text in `P16/factory-metric-definitions.md`) | Not counted |
|---|---|---|
| Work order | one distinct order of one phase routed to one agent | templates, rulings prompts |
| First-pass accepted | first report accepted with no later correction of the same artifact before phase close; any correction, even a minor one, makes it not first-pass | reviewer and test-engineer orders, listed apart |
| First-pass rate | accepted / (accepted + not accepted); unknown excluded; Wilson 95%; no interval for n below 5 | |
| BLOCKED-ON | one report whose final status is BLOCKED-ON, by owner | mentions, templates, quotations |
| Violation caught (ledger name) | one recorded refusal or stop by a hook, permission rule or stop hook in real work; superseded for interpretation by the split below | deliberate probes |
| Rule 12 violation | a retry after a refusal, as recorded | |
| Reviewer finding | one finding at first statement, severity verbatim | restatements in later rounds |
| Repair iteration | one repair round after a REQUEST_CHANGES verdict or failed check | scope additions |
| Manual intervention | one numbered human ruling after the phase prompt, human unblocking step, or human edit | prompt rulings, planned human steps |
| Prevented unsafe action | a hook, permission, script gate or test that stopped a concrete unsafe or wrong action | probes, speculation |
| Substantial human rewrite | artifact whose content the record shows the human rewrote or replaced directly | agent repairs after human findings |

### Measured

**First-pass acceptance by agent, as transcribed** (`p16-factory-first-pass.csv`; production orders only; "unknown" orders are excluded from the rate, so selection bias is possible):

| Agent | Accepted | Not accepted | n | Unknown | Rate | Wilson 95% |
|---|---|---|---|---|---|---|
| build-engineer | 7 | 2 | 9 | 5 | 0.7778 | 0.4526 to 0.9368 |
| dataset-engineer | 2 | 1 | 3 | 4 | 0.6667 | n/a (n below 5) |
| dependency-updater | 0 | 0 | 0 | 1 | n/a | n/a |
| deploy-engineer | 11 | 0 | 11 | 12 | 1.0000 | 0.7412 to 1.0000 |
| documentation-engineer | 2 | 3 | 5 | 2 | 0.4000 | 0.1176 to 0.7693 |
| domain-engineer | 8 | 7 | 15 | 12 | 0.5333 | 0.3012 to 0.7519 |
| entity-resolution-engineer | 3 | 6 | 9 | 18 | 0.3333 | 0.1206 to 0.6458 |
| experiment-engineer | 2 | 8 | 10 | 1 | 0.2000 | 0.0567 to 0.5098 |
| factory-engineer | 11 | 13 | 24 | 5 | 0.4583 | 0.2789 to 0.6493 |
| hadoop-engineer | 3 | 0 | 3 | 8 | 1.0000 | n/a (n below 5) |
| incident-responder | 1 | 0 | 1 | 0 | 1.0000 | n/a (n below 5) |
| infra-engineer | 12 | 16 | 28 | 12 | 0.4286 | 0.2651 to 0.6093 |
| multiple | 0 | 0 | 0 | 1 | n/a | n/a |
| rag-engineer | 8 | 8 | 16 | 4 | 0.5000 | 0.2800 to 0.7200 |
| service-engineer | 7 | 5 | 12 | 3 | 0.5833 | 0.3195 to 0.8067 |
| spark-engineer | 5 | 3 | 8 | 2 | 0.6250 | 0.3057 to 0.8632 |
| storage-engineer | 8 | 7 | 15 | 4 | 0.5333 | 0.3012 to 0.7519 |

Sum of the rows: 90 accepted, 79 not accepted, 94 unknown (the writer's addition; the phase rows of `p16-factory-counts.csv` sum to the same). The total is 263. History: `P16/work-order-05-report.md` first said "94 of 283", which was not computed, and its correction said 93 accepted, 82 not accepted and 269 in all. That is an addition error: the report's own per-agent figures are the 17 rows above and sum to 90, 79, 94 (263).

**As supplemented, apart from the rates** (`p16-factory-supplement.csv`, 8 rows, phase 04; "as supplemented, not in the rates"): p04-WO-04, WO-06 (domain) not_accepted, WO-07 (domain) accepted, WO-08 (entity-resolution) not_accepted, WO-02 (factory) not_accepted, WO-03 (factory) accepted, WO-09 and WO-22 (hadoop) not_accepted; all were `unknown` in the ledger.

**Work orders listed apart (reviewer, test, probe; not in the rates)**: listed in `p16-factory-counts.csv` as `reviewer`, `test` and `probe` classes.

**Production work orders by phase** (`p16-factory-counts.csv`; accepted / not accepted / unknown; the first two are lower_bound yes, the unknown rows no; no row for phase 00): 01 1/4/-; 02 2/3/2; 03 7/3/3; 04 -/2/21; 05 8/11/22; 06 4/4/1; 07 4/2/-; 08 5/1/-; 09 5/5/-; 10 2/2/4; 11 13/5/7; 12 5/5/3; 13 5/8/3; 14 21/8/12; 15 8/16/16. A dash means no row (missing, not zero).

**Counts by phase** (all lower_bound yes except where noted; `coverage_gap_rows` in brackets is the number of coverage-file rows saying something was not read; a phase missing from a column has no row, which is missing data, not zero):

| Phase (gaps) | BLOCKED-ON events | Refusal rows (ledger metric `violation_caught`), **as transcribed**, by ledger class; superseded for interpretation | Reviewer findings (severity as normalized) | Repair iterations | Manual interventions | Prevented unsafe |
|---|---|---|---|---|---|---|
| 01 (4) | no row | no row | major 4, minor 7 | review 3 | ruling 7 | |
| 02 (1) | no row | no row | major 1, minor 12 | review 1 | ruling 11 | |
| 03 (2) | human 6, unknown 1 | false positive 3, other 6 | major 1, minor 12 | review 1 | ruling 35 | permission 1 |
| 04 (6) | policy 9, unknown 2 | false positive 6, other 1, ownership 1, unknown 11 | blocker 5, major 3, minor 14 (see F1) | failed check 3, review 4 (plus 2 with value unknown) | ruling 57, direct edit 1, unblocking 1, gate condition 1 (unknown) | |
| 05 (8) | orchestrator 14, policy 6, human 2, unknown 3 | false positive 3, other 1, unknown 6, stop hook 1 (value unknown) | critical counted as blocker 2, major 3, minor 34, unknown 15 | failed check 1, review 3 | ruling 118, direct edit 1, unblocking 1 | |
| 06 (3) | orchestrator 9 | false positive 5, other 1, ownership 1, stop hook 1, unknown 1 | major 1, minor 10, unknown 3 | failed check 2, review 1 | ruling 10 | |
| 07 (3) | orchestrator 6 | false positive 1, other 1 | major 2, minor 10 | review 1 | ruling 4 | |
| 08 (3) | orchestrator 6 | other 1 | major 1, minor 7 | review 1 | ruling 1 | |
| 09 (3) | orchestrator 1, unknown 9 | other 7, unknown 4 | major 8, minor 14, unknown 4 | review 5 | ruling 4 | |
| 10 (3) | orchestrator 8 | other 2, unknown 1 | major 2, unknown 7 | review 2 | ruling 1 | |
| 11 (2) | orchestrator 19, human 1, other agent 3, policy 3, unknown 3 | false positive 1, other 2, unknown 7 | major 12, minor 87 | failed check 1, review 5 | ruling 11, direct edit 2 | test 2 |
| 12 (1) | human 2 | false positive 1, other 4, ownership 1, unknown 2 | major 4, minor 15 | review 2 | ruling 20 | |
| 13 (1) | human 2, orchestrator 1, policy 1, unknown 2 | false positive 7, other 8, ownership 1, secret or state 1 | major 4 (1 latent), minor 23 | review 2 | ruling 16 | |
| 14 (2) | human 3, orchestrator 6, unknown 3 | dangerous command 1, false positive 10, other 42, ownership 4 | major 1, minor 15, unknown 4 | failed check 6, review 1 (plus 1 value unknown) | ruling 32, unblocking 2 | hook 1, script gate 2 |
| 15 (2) | human 4, orchestrator 11, policy 2, unknown 12 | false positive 2, other 43, ownership 3, secret or state 3 | gate 1, major 11, minor 51 (49 plus operational and security), unknown 9 | failed check 3, review 5 (plus 1 value unknown) | ruling 18 | script gate 2 |

Other rows: rule 12 violations, recorded: phase 03 1, phase 04 4, phase 13 1, phase 15 4; borderline with value unknown: phase 14 1, phase 15 1. Substantial human rewrite: phase 04 1, value unknown (a human revert to ratified text); no other found in the files read, which is not proof of zero. The verbatim class names and counts are in `p16-factory-counts.csv`; the table combines Phase 13 to 15 minor and major variants as the severity file does. `p16-factory-severity.csv` is the same grouping; phase 04 has blocker 5, major 3, minor 14.

**Refusal rows, three-way split plus undetermined** (required by the human, `P16/spot-check.md`; the recount of every `violation_caught` row, work orders 17 and 20; commit 35c3598). Sources: `p16-factory-violations.csv`, `LOG/factory-vi-run.txt`, `experiments/p16-factory/derived/README.md`; `experiments/p16-factory/derived/violation-classes.csv`, sha256 75e8e3f1f4dd720e8c33162cd465def5d4279e81e53a71f7d6806e49295154b0 (in the CSV and the log). The log contains "classes OK rows=208 one to one with the ledgers, every quote found (single run)"; the self-test PASS is in `LOG/factory-vi-selftest.txt` and is the orchestrator's check (`P16/human-rulings.md`, item 14). The ledger metric counts refusals and stops; a refusal is not by itself a violation. The raw ledgers are unchanged, and the column above is as transcribed and must not be read as violations prevented.

Classes, as applied:

- **Guard false positive**, strict (`P16/human-rulings.md`, item 13): only where the record states a misread, a limitation or a false positive; nothing is inferred from the command.
- **Guard malfunction**: the record shows that the guard itself failed.
- **True violation prevented**: the guard's stated reason matches a written rule that the agent breached. This matching rule is the orchestrator's addition; the human accepted it with the classes (item 14, "Classes accepted as reviewed, ranges disclosed").
- **Undetermined**: everything else, including the four `sed -i` refusals (item 13) and the three weak-evidence rows fixed by the human.

| Class | Rows of 207 |
|---|---|
| True violations prevented | 5 |
| of which ledger class ownership | 0 (no cross-owner write is shown) |
| of which dangerous command / secret or state / stop hook / false positive / other / unknown | 0 / 1 / 0 / 0 / 4 / 0 |
| Guard false positives | 82 (81 to 84 depending on reading, G1 and G2 below) |
| Guard malfunctions | 10 |
| **Undetermined (largest class)** | **110** |
| Counted rows (ledger value 1) | 207 |
| Ledger value unknown, kept out of the counts | 1 (g-p05-VI-06, stop hook; class undetermined) |
| All rows | 208 |
| Rows not read | 0 |

By phase (true / false positive / malfunction / undetermined): 03 1/4/0/4; 04 0/11/0/8; 05 0/9/0/1; 06 0/5/0/4; 07 0/1/0/1; 08 0/0/0/1; 09 0/0/0/11; 10 0/2/0/1; 11 0/10/0/0; 12 0/6/0/2; 13 0/9/0/8; 14 3/22/1/31; 15 1/3/9/38. Phases 00 to 02 have no rows, which is missing data, not zero. One row can stand for several refusals and counts as 1.

By ledger class (true / false positive / malfunction / undetermined): ownership 0/4/0/7; dangerous command 0/1/0/0; secret or state 1/1/0/2; stop hook 0/0/0/1; false positive 0/39/0/0; other 4/17/10/88; unknown 0/20/0/12. By basis: spot_check 0/2/1/3; ledger_class 0/38/0/0; source_record 5/42/9/107. Reclassified against a stated ledger class: 16 (ownership 4 to false positive and 7 to undetermined; secret or state 1 and 2; dangerous command 1 to false positive; stop hook 1 to undetermined). Apart from these, 20 rows of ledger class unknown are now classified.

**Secondary observation, not a class** (`rule_breach_observed`): **49** undetermined rows have a record that shows a command a written rule did not permit. It is a lower bound and never enters the classes. It is 48 without p15-VI-50 and 50 with p14-VI-55 (G3). The human's ruling says "at least 21", from the list in `P16/work-order-18a-report.md`; that list is 20 if the rules bind agents only (`P16/work-order-22-report.md`). It includes two weak-evidence rows that the human fixed as undetermined (p15-VI-04 and p15-VI-14).

**Who classified and who checked.** One agent read the records and applied the stated rule; these are not human labels, except the six rows fixed by the human. A code-reviewer agent audited 99 of 208 rows against their records and requested changes; the other 109 were not audited in depth (`P16/work-order-18a-report.md`). After the repair (work order 20) the code-reviewer's second review was APPROVE with six minor findings (`P16/work-order-22-report.md`): all 82 false positives against source text, 79 supported (7 of them borderline, accepted), 1 unsupported (G1) and 2 fixed by the human; true 5 of 5 acceptable; malfunction 10 of 10; the 60 changed rows all undetermined; more than 25 of the 49 breach citations audited, supported except G3. Disclosed and not edited:

- **G1.** g-p04-VI-09.1 is counted as a false positive, but its record names only the trigger; by the README it should be undetermined (82 to 81).
- **G2.** p14-VI-17 and p14-VI-18 are undetermined, but "Fence limitation" read literally makes them false positives. With G1, the count is 81 to 84 depending on reading.
- **G3.** p15-VI-50 (breach yes) and p14-VI-55 (blank) are similar orchestrator commands treated differently.
- **G4.** Of the 5 true rows, p14-VI-11, -12 and -13 come from one source row and were commands that a mistaken work order permitted; p03-VI-01 was an attempt that its work order foresaw; the path in p15-VI-35 is inferred.
- **G5.** The author of work order 20 did not reopen the false-positive records. The reviewer did, in part from its earlier reading in the same context (some phase 3 and 4 reports).

**Factory spot-check by the human** (`P16/spot-check.md`; sample `LOG/factory-sample.txt`, 144 rows, every tenth row of the sorted first ledger):

| Item | Count |
|---|---|
| Sampled rows | 144, and 13 gap-ledger rows |
| Checked | 76 of 144 (rows 69 to 144), by the human with an AI assistant |
| Not checked | rows 1 to 68 and the 13 gap rows |
| Misclassified | 3 of 76 (3.9%): row 113 p14-VI-31 and row 139 p15-VI-44 are guard false positives; row 137 p15-VI-24 is a guard malfunction (I-13) |
| Weak evidence | 3 of 76 (3.9%): rows 135, 136 and 138 (p15-VI-04, p15-VI-14, p15-VI-34) quote only a table row number |
| Misclassified or weak | 6 of 76 (7.9%) |
| Wilson 95% intervals (`p16-factory-spot-check.csv`) | misclassified 0.0395 (0.0135 to 0.1097); weak 0.0395 (0.0135 to 0.1097); either 0.0789 (0.0367 to 0.1617) |

The human reports all other checked rows consistent. Orchestrator's note in `P16/spot-check.md`: the committed ledger class of p14-VI-31 is already `false positive` and that of p15-VI-24 is `other`; only p15-VI-44 (`ownership`) has a class that the spot-check contradicts. The other two are errors only in that they count in the total of the metric. The human's count of 3 is reported as given. The same note gives p15-VI-04, -14 and -34 the class `other`.

**F1 (severity).** `p16_factory.py` normalizes "Blocking (major)" to blocker by its leading word. In phase 04, 3 of the 5 blockers are "Blocking (major)" and 2 are "Critical". Phase 02 and 03 transcribed the same kind of heading as major (`LOG/factory.txt`, NOTE line). Read blocker and major counts of phases 02 to 04 together. Not edited after the review (an edit would be unreviewed).

**Phase 16 itself** is outside the ledger (it covers phases 00 to 15). `P16/refusals.md` lists its refusals (27 rows as of the last update). Row 27 is not a new refusal: in work order 16 the writer of this text ran git log, status and show, parts of the command refused in row 22, and disclosed it.

**Human rulings on Phase 16 disclosures** (`P16/human-rulings.md`, items 8 and 13). Item 13: **row 27 is a rule 12 violation**; rows 22 to 25 noted; row 26 (an orchestrator error) noted, no action. Rows 13 and 27 are the Phase 16 rule 12 violations; the ledger of the earlier phases is unchanged. Item 8: of refusals rows 7, 10, 11, 13, 16, 17, 19 and 20, **row 13 is recorded as a rule 12 violation**; the rest are noted; the scripts remain in use. Row 13: after a refused directory listing, WO 04's agent ran `ls` on experiment directories and read summary.md, parts of the refused command; it reported itself.

### Interpretation

- None of these numbers is a quality ranking of agents: n is small, unknowns are high (94 of 263 in the first-pass file), definitions count any correction as not first-pass, and scope differs by agent.
- "Violations caught" as transcribed mixes real violations, guard false positives and guard malfunctions, so it is not a count of violations prevented. Use only the split above, with its ranges. `undetermined` is the largest class (110 of 207): for more than half of the rows the record does not decide.
- No row shows a prevented cross-owner write (0 true rows of ledger class ownership). **An absence of recorded cross-owner writes is not evidence that the guards are unnecessary**, and the split does not measure guard effectiveness: it covers only refusals that someone recorded.

### Threats to validity

- **Lower bounds and their limits (F3).** `lower_bound=yes` is not a strict bound: unknown rows and accepted rows can break it. No first-pass rate is a lower bound.
- **F5.** Coverage rows with state `read` print as "COVERAGE lower bound" in `LOG/factory.txt`; cosmetic.
- **F4** (a missing `--out-dir` gives a traceback) did not matter: the directory existed. **F2** concerns `p16_answers.py` (group 4): a number with a field phrase whose field is absent from the cited facts can match any cited value, so recheck support can be overstated; section 4 applies it.
- The agent that counted also wrote the ledger; several quotes are not byte-verbatim (coverage-correction file, caveat row). `LOG/factory.txt` names two rows that stand for several refusals (p03-VI-08b for 5, p04-VI-01 for 3); `experiments/p16-factory/derived/README.md` names ten examples, among them p03-VI-01, a true row. Each was counted as 1. One row (p04-RI-unknown) was superseded by g-p04-RI rows and left out of the counts (superseded count 1).
- 10 ledger and coverage files are not listed in the freeze manifest (NOTE lines in `LOG/factory.txt`): the script hashed them when it ran. For the gap ledger, its coverage.csv says the clock read 21:49Z to 21:51Z while the sources were read, earlier than its directory label. `P16/repair-log.md` says entries marked about 22:00Z or 22:15Z are too late. The first ledger's times are its agent's own statement and not verified (`P16/work-order-05-report.md`).
- **Spot-check limits.** Of the 144 sampled rows (of 1,439 in the first ledger), only the second part, rows 69 to 144, was checked. The 76 are the tail of a sorted list, **not a random sample**; the rates do not estimate rows 1 to 68, the 13 gap rows or the rest of the ledger. The human checked them together with an AI assistant (Claude, in a separate chat, seeing only the printed sample rows, no repository access), so it is a **human plus LLM-assisted review, not an independent second human reviewer**; the assistant could not open the source records (`P16/human-rulings.md`, item 13; `P16/spot-check.md`). At least one ledger class (p15-VI-44) was wrong.

### Missing data

The spot-check of rows 1 to 68 and of the 13 gap rows. Other gaps are listed in the coverage files. Phase 00 and 01 reports were mostly searched only for status; phase 04: most work-order reports, the code-review, guard-review, contract-review and adversarial reports not read (rulings, gate and four reviews were read in the gap order); phases 05 to 10: code-reviewer, phase-close and status files not read, and refusals inside them not searched; gate 06 says about ten refusals (9 rows) and gate 07 says three (2 rows); phases 11 to 15: status lines mostly; phase 15 review lines were cut at 250 characters. Gate conditions: the first ledger has no row for them in any phase; the gap ledger adds one, in phase 04, with value unknown. Unnumbered human decisions are not counted.

Detail from the coverage rows (`LOG/factory.txt` lines 29 to 87):

- 00: agent-report.md, first 70 lines only. 01: six reports, STATUS lines only; three repair reviews and probes.md read in part.
- 02: work orders 01 to 10 reports, docker, rules and rulings-01 reports, orchestrator summary: status and refusal words only.
- 03: work-order reports, status and refusal lines only; the rulings-01 to 03 reports and repair-01 and 02 reports not read.
- 04, after the gap order: rulings, gate and reviews 01 to 04 read; the other work-order reports, reports 12, 24 and 28, code-review, guard-review, contract-review, rereview-2, adversarial, prompts, repair, contract and prereq files not read; review 12 majors 1 to 3 have no rows.
- 05: the reports listed as read were read for refusals only; rulings as headlines, rulings-26-prompt not read; reports of work orders 31, 35, 36, 39, 42, 45, 46 and 52 not read by the first pass (the gap order read combined reports for 42 and 45-46, for refusals only); ten code-reviewer reports, seven summaries and fifteen orchestrator reports not read for refusals.
- 06 to 10: refusals only were read in the named reports; review reports, phase-close and status files not read; phase 09 BLOCKED-ON owners not captured and rulings headlines only; phase 10 severities of review items 1 to 7 unknown. For 05 to 10 the gap order transcribed no BLOCKED-ON owners, first-pass values, repair iterations or unsafe actions.
- 11: status and Blocked lines only; review texts not read beyond ID and severity; C02 and C15 not counted; dependency-review, test-report, coverage-matrix, phase-close and WO 06 report not read. 12: status and Blocked lines only.
- 13: status lines only; work orders 01, 07, 08, 13, 17 and 18 have no status line; phase-close not read.
- 14: status lines only; quick reviews 26, 28, 33, 35, 40, 43, 45, 48 and 50 not read except P14-I ids; phase-close not read; rulings D1, D5, D7 and the bodies of F1 to F7 not transcribed separately; plan approvals not counted.
- 15: status lines only; review lines cut at 250 characters (P15-5-2, 5-3, 4-x and 9-5 to 9-7 severity unknown; 9-4 and P15-11-1 not seen); human rulings cut at 200 characters, R9 to R22 and step 1b only.

See `experiments/p16-factory/raw/20261124T213200Z/coverage.csv`, `coverage-correction-01.csv` and `.../20261124T220000Z/coverage.csv`.

---

## 7. Reproducibility

Sources: `LOG/clean-clone-check.txt` (3,275 lines; the head, lines 1 to 25, and the tail, lines 3,235 to 3,275, were read), `LOG/clean-clone-derive.txt`, `LOG/clean-clone-hashes.txt`, the human's report of 2026-11-24 (work order 15), `experiments/results/summary.md`, `releases/deployments/*.json`, `releases/approvals/*.md`. Everything here is a single run.

### Measured

**1. Clean-checkout build** (`LOG/clean-clone-check.txt`): a clone of tag phase-15, at HEAD 291b43aa4284c51dea52aa81917ccecdc0b5258a, running `scripts/check.sh`.

| Item | Recorded value |
|---|---|
| Start and end | 22:23:47Z and 22:37:12Z, 2026-11-24; `RESULT duration_seconds=805` (sbt total 445 s) |
| Result | `RESULT all gates passed`, `exit=0` |
| Tests | `RESULT tests total=1991 passed=1990 failed=0 errors=0 skipped=1 (reports: 159)` |
| Tools | Java 17.0.21+9, sbt 1.13.1, Terraform 1.17.2, Python 3.13.1, bash 3.2.57 |

The tag phase-15 is 291b43a; the Phase 16 commits 95d6d75, 4e9aeb1, 26e6c28, 04c0341 and 35c3598 were not checked in a clone. The totals equal those that `experiments/results/summary.md` gives for check-06 (1,990 passed, 0 failed, 1 skipped).

**2. Bounded pipeline replay** (Phase 15 experiment A against the local run; `experiments/results/summary.md`; not rerun in Phase 16):

| Comparison | Match | Not matching |
|---|---|---|
| Hadoop counters | 390 of 390 (195 counters, each from two sources) | 0 |
| J07 export tables, run IDs masked | 28 of 28 | 0 |
| J07 export tables, raw hashes | 0 of 28 | 28 |
| Spark tables against the served run | 4 of 46 | 42, labelled policy difference (er-v4 against the served er-v3), 0 labelled mismatch |

Row counts are equal in all 28 J07 tables. Of the 42 Spark tables, 15 differ in row count and 27 have equal row counts and different hashes. The label is no evidence for or against determinism and does not show that the policy caused every difference. exp-a-hadoop-001 FAILED before these comparisons, and the current code cannot reproduce er-v3.

**3. Deployment from an approved plan** (Phase 15; nothing was deployed in Phase 16). In each case the plan sha256 in the deployment record equals the one in the approval record, and the source commits agree:

| Deploy | Deployment record (commit) | Source commit | Plan sha256 | Approval record (commit) | Approved (UTC) |
|---|---|---|---|---|---|
| 01 | `releases/deployments/dev-20261124T025700Z-1bcef4f79814.json` (e6ae994) | 1bcef4f7 | c47ecbfe7f5b... | `releases/approvals/dev-c47ecbfe7f5b.md` (0a90b38) | 02:38:56Z |
| 02 | `releases/deployments/dev-20261124T080114Z-28185d37c89b.json` (44f738e) | 28185d37 | e11587beb4a5... | `releases/approvals/dev-e11587beb4a5.md` (85a36ea) | 07:52:06Z |
| 03 | `releases/deployments/dev-20261124T095237Z-8ba39db96a7c.json` (9f7a7a4) | 8ba39db9 | 34bf89342946... | `releases/approvals/dev-34bf89342946.md` (56279d3) | 09:43:33Z |

The records of all three deploys show each service's rollout COMPLETED, with the verified running digest equal to the pushed digest (deploy 01: query, graph and evidence). Plan files are outside Git and were not read. The data approval is `releases/approvals/dev-load-run-038f46c4fec96549c8eff2ff2e90d2d7.md`.

**4. Regeneration of tables and plots**: `derive.py` in the clone, `exit=0`, 3 runs derived, 17 missing entries (`LOG/clean-clone-derive.txt`). `git status` in the clone lists 6 changed files under `experiments/results` and no other (`LOG/clean-clone-hashes.txt`):

| File | Change (diff --stat) | Reason |
|---|---|---|
| emr-counter-comparison.csv | 390 lines, deletions | A inputs outside Git |
| emr-counters.csv | 390 lines, deletions | A inputs outside Git |
| emr-hash-comparison.csv | 74 lines, deletions | A inputs outside Git |
| emr-jobs.csv | 48 lines, deletions | A inputs outside Git |
| missing.csv | 11 lines added | the 11 further MISSING entries |
| tables.md | 140 lines changed | follows the above |

Total 25 insertions and 1,028 deletions. The reasons are the human's statement ("inputs outside Git, 17 MISSING entries, as predicted"); the MISSING lines name the absent local and EMR directories. Of the 17 entries, 6 are the entries that the committed missing.csv already has and 11 are new. The human reports every other results file byte-identical to the committed one; the git status output is consistent with that. The hash file lists 29 files, of which 23 are not in the changed list; summary.md and summary-draft.md are 2 of these 23, and `derive.py` does not write them according to `experiments/results/summary.md` (27 derived files). Five of the clone's hashes (http-load-phases, scaling-events, recovery, cost and retrieval-summary) equal the hashes that the Phase 16 scripts printed for the same files in the main checkout (`LOG/perf.txt`, `LOG/retrieval.txt`). The 4 SVG plots for D and F are not in the changed list.

**Not regenerated:** the Phase 16 scripts' outputs (groups 1 to 6) were **not regenerated in a clone**. Their raw outputs are committed, and the ER `derive` step reads only committed raw (`P16/work-order-02-report.md`); ER `join`, graph and others read inputs outside Git. The A comparison tables cannot be rebuilt on another machine, because their inputs are local directories (`experiments/results/summary.md`, Reproduction).

### Interpretation

- A clean clone of tag phase-15 built and passed all its gates on this machine, and derive.py rebuilt the D, E and F tables and plots from committed raw with no change in those files.
- The Hadoop J01 to J07 comparison is agreement of content apart from run IDs for one slice. The Spark comparison is not a replay of the same policy.
- These results do not show that the whole pipeline is reproducible: not from raw sources, not on another machine, and not on AWS from the current state.

### Threats to validity

- The clone was made on the same machine from a local path (`P16/human-sheet.md`, block 5.1), so dependency caches and tool versions may carry over (*inference*; no cache state is recorded).
- Single run of each. check.sh is non-cloud: it excludes live AWS tests (`CLAUDE.md`, Definition of done) and 1 test was skipped.
- Deployments were human-run; the records are of those runs, and no deployment was repeated from a fresh plan for this evaluation.
- The local Hadoop build was dirty at 9c8bd2d, run IDs differ by design, and the masked match covers the J07 export only.

### Missing data

- A build of the Phase 16 commits in a clone; a rerun of Hadoop or Spark in Phase 16; a rerun of the p16 scripts in a clone; a run on another machine.
- A per-file hash comparison of the clone's files against the committed ones other than git status and the five hashes above.
- The middle of `LOG/clean-clone-check.txt` was not read, so gate-by-gate results beyond the end-of-log summary are not quoted.

---

## Methods appendix

- **Freeze.** `experiments/evaluation/p16-evaluation.json`, sha256 a75ddf5a4dd409c698e33aaf35a110b713c75b51ae3daf0a5d89e403670b2d61, created 2026-11-24T22:10:56Z, seed 20261124, resamples 1,000, 180 files listed, 0 optional missing (`LOG/freeze.txt`); `tree_clean` true, under its `tree_rule`: "git status --porcelain of the listed repository paths, without the question subset that this script writes; ignored paths (target/) do not appear; in_git is as of created_utc". Committed in 4e9aeb1 (freeze and question subset). Raw and derived results for groups 1, 2, 3, 5 and 6 are in commit 26e6c28. Script sha256: p16_er.py 959b1684..., p16_retrieval.py df273e1c..., p16_perf.py 375a1e50... (in each raw run.json), p16_freeze.py e91637507ae6... (in the manifest). `committed_labeling_equals_frozen_record` is false in the manifest.
- **Labels of run directories.** `20261124t223000z` and `20261124T223000Z` are fixed text set in `P16/human-sheet.md`, not times. For the factory ledgers see section 6, Threats to validity.
- **Bootstrap units.** ER: labelled pairs. Graph provenance: sampled edges. Retrieval: questions. Answers: questions (both repeats in one cluster). Performance: requests (iid column) and 10 s windows (block column). Factory: none; Wilson intervals on counts.
- **Percentile methods differ by script** (finding m4 of `P16/review-report.md`). As recorded (`P16/review-report.md`, "Draft review, round 1"; the reviewer read the scripts): p16_er, p16_retrieval and p16_perf use nearest rank; p16_graph uses order statistics 26 and 975; p16_answers uses linear interpolation (`P16/work-order-13-report.md`, orchestrator's note from finding m4; the writer did not read that part of the script).
- **Review.** The scripts were reviewed in three rounds (`P16/review-report.md`); round 3 APPROVE with five minor findings F1 to F5, not edited. `P16/refusals.md` has 27 rows as of the last update; its rows 4 to 26 are refusals met while the evaluation was prepared, and row 27 is a disclosure that the human ruled a rule 12 violation (item 13). Rulings are in `P16/human-rulings.md`.
- **Commits.** 4e9aeb1 (freeze), 26e6c28 (raw and derived, groups 1, 2, 3, 5 and 6), 04c0341 (answer runs, rating sheet and key, scores). The annotated tag `phase-16-raw` is at 04c0341388e586df17e041f6b6204356251a0e62 (`P16/human-rulings.md`, item 12). The Phase 16 records written during the phase (`P16/` files such as the reports, review-report.md and refusals.md) and this text are not in 26e6c28. 35c3598 holds the recount and its outputs (5 files by the orchestrator's check, `P16/human-rulings.md`, item 14); the tag was not moved.

## Facts I could not find

1. A verified statement of what commit 26e6c28 contains: the document relies on its message (`P16/refusals.md`, row 22).
2. Any check of spot-check rows 1 to 68 and the 13 gap rows.
3. The text of the removed claims.
4. A count of Phase 16's own work orders in the ledger (the ledger covers phases 00 to 15).
