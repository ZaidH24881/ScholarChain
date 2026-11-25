# Phase 16 data inventory

The authoritative inventory is the freeze manifest, experiments/evaluation/p16-evaluation.json (committed in 4e9aeb1 by the human; `--check` reported 180 files and 0 problems): path, sha256, last commit, in_git, role, provenance, rows and llm_assisted for every listed file. This page says what each group reuses. Hashes below are from work order 01's hand-back, taken 2026-11-24T21:31Z at 95d6d75; the manifest governs.

| Group | Data | Commit | sha256 (first 12) | Measures | Limits |
|---|---|---|---|---|---|
| 1 ER | modules/entity-resolution/gold/review-queue-v4.tsv, .labeling.tsv, .provenance.json, .frozen, LABELING-GUIDE.md | 59ec7df, fc4e97b | see manifest | Human labels of 282 sampled pairs: 111 same, 64 different, 18 unsure, 89 unlabelled (corrected); 116, 59, 18 before | Statements of human-only labelling; five corrections in the policy's favour; one annotator; partly DBLP dependent |
| 1 ER | docs/agent-runs/phase-05/label-corrections.md, human-label-counts.txt | fc4e97b | 9622d75368db, 5d227add5fe2 | Corrections and pre-correction counts | No split column |
| 1 ER | docs/agent-runs/phase-05/adjudication-run1 and run2 | fc4e97b | ee9973decfa6, 6a16dfeff823 (decisions) | LLM adjudications, 61 each (claude-haiku-5-5) | Predictions, never labels |
| 1 ER | target/er-decisions/slice-er-v3-adjv2, exp-a-er-v4-adjv2 | not in Git | manifest directory rows | er-v3 (served) and er-v4 decisions | Outside Git |
| 2 graph | target/spark-graph-p14 run-038f... exports; releases/load-runs records; DBLP slice | exports not in Git | manifest rows | Served run exports, Neptune load and verify records | Upload record matches p14 259 of 259, p8 0 of 259 |
| 2 graph | docs/agent-runs/phase-15/check-06-output.txt | committed | manifest | Small-graph suites | Suite totals only |
| 3 retrieval | experiments/e-retrieval-modes/raw; prompts/benchmark/collab-benchmark-v2.json | 8c71bb3 (E), 32c55ff (set) | 54f72d727692 (set) | Ten questions, three modes | Gold values copied from the same run; self-hits only; image-standin |
| 4 answers | experiments/p16-answers/questions/collab-benchmark-p16-subset.json; prompts/runtime; prompts/schemas | 4e9aeb1 | manifest | 15 benchmark questions | Development set, not held out; not the deployed service |
| 4 answers | docs/agent-runs/phase-15/smoke-answer-*, smoke-explain-* | committed | manifest | Deployed smokes | Answer and explain JSON for 6g, 02, 03 only |
| 5 performance | experiments/d-query-load/raw, experiments/f-failure-recovery/raw | dcccef4, 47fd2fc | manifest | Load, latency, scaling, recovery | image-standin readers, one host, unknown clock offset, single runs |
| 6 factory | docs/agent-runs/phase-00 to phase-15 | committed | n/a | Transcribed ledger | Partial transcription, lower bounds |
| 7 reproducibility | Phase 15 records (A comparison, deploy records), tag phase-15 | 291b43a | n/a | Replay, deployment, regeneration | EMR and local comparison inputs outside Git |

Question and prompt hashes from work order 01: collab-benchmark-v2.json 54f72d727692..., v1 6b1230050f44..., spec-v2.json f8eed2ecde1f..., spec-v2.md 8bc62e7ccbaa...; answer-synthesis-v4.md edbf65a12d47..., query-planner-v1.md 353c2c707443..., answer-synthesis-output-v2.json 8a4ea28b2dfc....
