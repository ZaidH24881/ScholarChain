# Phase 16 evaluation summary (for Phase 17)

Numbers from commits 26e6c28, 04c0341 (tag phase-16-raw) and 35c3598 (factory recount). Details, intervals and all limits are in `experiments/results/evaluation.md`. Paths are from the repository root; files starting `p16-` are in `experiments/results/`. All evaluation runs are single runs, except two repeats in group 4. No overall conclusion is drawn.

| Group | Measured | Main limitation |
|---|---|---|
| 1 Entity resolution | Test split, author mentions, n = 85 decided pairs: precision 1.0000 of 29 (Wilson 0.8830 to 1.0000), recall 0.5686 of 51 for er-v3; er-v4 recall 0.5490 (`p16-er-metrics.csv`) | One annotator; five label corrections favour the policy; DBLP dependent; the test split was reused in development; works not evaluated |
| 2 Graph correctness | 39 MATCH, 0 MISMATCH, 2 not recomputable on the 15 subset questions; 40 of 40 audited edges pass; orphans 29 of 20,977 (`p16-graph-gold-recompute.csv`, `p16-graph-provenance.csv`, `p16-graph-integrity.csv`) | Independent of the metric and edge exports only, not of entity resolution; one subject; 198 recorded integrity violations not rechecked |
| 3 Retrieval | Gold units beyond the query's own document: 0 of 7 in all three modes; vectors-only finds 6 of 7 with self-hits (`p16-retrieval.csv`) | One query vector, image-standin; no evidence of ranking quality |
| 4 Answer quality | 18 of 30 question runs answered; verifier claim support 48 of 94 = 0.51 (0.35 to 0.67); false abstention 4 of 22; false answer 0 of 8 (`p16-answers-metrics.csv`) | Development set, local runtime, not aws-hybrid; a single subject (Mengying Zhao); gold values copied from the same run, so agreement is a consistency check; the recheck covers only claims the verifier kept |
| 4b Deployed service | 5 smokes, 0 fully verified (`p16-answers-deployed.csv`) | Too few for a rate; existing records only |
| 5 Performance | 50 clients: 289.63 rps, p50 30.67 ms, p95 92.50 ms, 0 errors of 104,296; F outage 183.5 s by the client-outage definition (`p16-perf-levels.csv`, `p16-perf-recovery.csv`) | Image-standin readers, one client host, unknown clock offset, single run per level |
| 6 Factory | First-pass orders: 90 accepted, 79 not, 94 unknown (263; `p16-factory-first-pass.csv`); refusal rows, 207 counted: undetermined 110 (largest), guard false positive 82 (81 to 84 depending on reading), malfunction 10, true violation prevented 5 (3 from one source row), none a cross-owner write (`p16-factory-violations.csv`); spot-check 3 misclassified and 3 weak of 76 checked of 144 (`p16-factory-spot-check.csv`) | Partial transcription, lower bounds; one agent's reading, reviewed by an agent in part (99 of 208 rows, then all 82 false positives); spot-check human plus LLM-assisted, not a random sample |
| 7 Reproducibility | Clean clone of phase-15: exit 0, 1,990 passed, 1 skipped of 1,991; Hadoop counters 390 of 390; J07 tables 28 of 28 with run IDs masked, raw hashes 0 of 28; Spark tables 4 of 46, the other 42 labelled policy difference (er-v4 against er-v3), which does not show that the policy caused every difference (clean-clone logs, `experiments/results/summary.md`) | Same machine; the A comparison inputs are outside Git; p16 outputs not regenerated in a clone |

Human rating (10 answers, 1 rater, blind by procedure): mean usefulness 3.0 and clarity 3.1 (`experiments/p16-answers/rating/rating-sheet.csv`). It measures usefulness, not correctness. The ratings were the human's alone; an AI assistant supplied the rubric and a command that wrote the human's numbers into the sheet.

## Negative results

- Both answer runs `passed=false`, exit 1 (run-a failed three packaged thresholds, run-b two). Cost 0.054 USD, LLM only.
- 4 false abstentions (q05, q06, q14, q15); 46 of 94 claims removed by the verifier; the two runs differ in status on 4 of 15 questions; 5 of 18 answers state none of their gold values, including both q04 answers.
- 0 of 5 deployed smokes fully verified; three abstained.
- Experiment E: every gold-unit hit is a self-hit.
- Experiment F: status partial, 4,777 of 21,440 requests not 200 (4,774 in the induced outage).
- exp-a-hadoop-001 (EMR) FAILED: VALIDATION_ERROR, no step ran.
- Store load 01 FAILED: s3-vectors 0 of 6,039, cause inferred.
- Experiment D: status partial, 5 of 186,525; evidence and explain routes not tested under load (P15-R21). Experiment B not run.
- Ledger rows counted as "violations caught" are mostly undetermined (110 of 207) or guard false positives (82); 49 undetermined rows show a rule breach as a secondary lower-bound observation (48 or 50 by reading), outside the classes. An absence of recorded cross-owner writes is not evidence that the guards are unnecessary.
- Two control rule 12 violations by agents in Phase 16 (refusals rows 13 and 27).

## Not measured

Work matching, blocking recall, a held-out question set, live Neptune latency, retrieval ranking quality, OpenSearch (not deployed), the text of removed claims, and the Phase 16 commits in a clean clone.
