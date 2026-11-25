# Phase 16 plan (2026-11-24, about 21:45Z = 15:45 CST)

Close target 23:00 CST tonight; hard stop Wednesday 10:00 CST, after which unfinished groups are missing data.

## Findings before planning
1. **Benchmark provenance (gate 1).** `prompts/benchmark/collab-benchmark-v2.json` (sha256 54f72d72...a523, last commit 32c55ff).
   - Read from `collab-benchmark-spec-v2.md`: questions come from fixed templates; gold values from a deterministic generator over the exports of run-038f.... Identities and rankings use the generator's own rules. **Metric, edge, path, component and community values are copied by key from the stored records of the same run the system serves.**
   - So the labels do not come from the answer prompt, but agreement with them is a consistency check, not evidence that the graph is right. They are not independent truth, and P16-R2 is met only on the first point. No human labelled these questions.
   - Not checked: the generator code itself (written in an agent work order, Phase 9).
   - The set was used in Phase 9 execute runs 2 to 4 (run 4: 2026-11-18). Whether answer prompts v2 to v4 were changed after seeing those results is to be established (WO 06). If yes, the set is a development set, not held out.
   - Every question with a resolvable name uses one subject, Mengying Zhao.
   - Mitigation: WO 03 recomputes what it can from authorship and source records instead of the exported metric records.
2. **q05 gold is weak.** Its three values (3, 2, 2) carry no coauthor identity, so a match can be accidental.
3. **q04 is not a top-coauthor label.** It asks how often Mengying Zhao and Zhenge Jia published together (gold 2). The Phase 14 answer (Zhaoyan Shen 3, Zhenge Jia 2) agrees with q04 and with q05's 3, 2, 2. The Phase 14 wording "expected top coauthor" looks like the error. To be confirmed by WO 03.
4. **ER labels.** The guide says labels are human-only. `human-label-counts.txt` lists 193 labels (116 same, 59 different, 18 unsure) of 282 queue rows (283 lines with the header; to be confirmed). Five were corrected from same to different on 2026-11-17, after the first evaluation, so before and after are both reported. WO 01 establishes which label file is committed.

## Work orders
| WO | Owner | Output | Reuses | Estimate |
|---|---|---|---|---|
| 01 | experiment-engineer | freeze manifest, question subset, inventory rows | all label and raw files | 40 min |
| 02 | experiment-engineer | p16_er.py | gold queue v4, er-v3 and er-v4 decisions, phase-05 | 60 min |
| 03 | experiment-engineer | p16_graph.py | run-038f local outputs, verify records, test suites | 75 min |
| 04 | experiment-engineer | p16_retrieval.py, p16_perf.py | E, D, F raw | 60 min |
| 05 | experiment-engineer | factory ledger, p16_factory.py | phases 00 to 15 | 90 min |
| 06 | experiment-engineer | p16_answers.py, human commands, rating sheet | BenchmarkMain | 75 min |
| 07 | code-reviewer | verdict on manifest, scripts, raw | all above | 30 min |
| 08 | documentation-engineer | evaluation.md, evaluation-summary.md | after tag phase-16-raw | 60 min |

Files are disjoint, so 01 to 06 run in parallel as drafting. **No measurement runs before the human commits the freeze manifest.** One sbt at a time; WO 02 first, then WO 03 if it needs one.

Execution: repository Python is not in the script-authority table, so agents write scripts and the human runs them (as with derive.py).

## Harness decision (group 4, human ruling 3)
Local `BenchmarkMain --execute`. Cheapest existing harness, no AWS, keeps audit records. It measures the local runtime with local data, not the deployed service (the five Phase 15 smokes remain the deployed evidence). Questions fixed here before any run: q01, q03, q04, q05, q06, q07, q08, q10, q14, q15, q17, q19, q20, q21, q22 (15), chosen to cover graph operations, the four abstention codes, user injection and q04. Two runs.

## Group 7 (human-run; commands at the first stop)
Clean clone of tag phase-15 and scripts/check.sh; derive.py in the clone with output hashes compared. The A comparison inputs are outside Git, so its tables cannot regenerate in a clone (summary.md, Reproduction); those are expected differences, reported as missing data. Replay and deployment are cited from Phase 15.

## Human-run steps
H1 commit the freeze manifest. H2 clean clone, check.sh, derive.py. H3 p16 scripts: self-test, then run. H4 answer run: dry run, run A, run B. H5 rating sheet. H6 spot-check 10% of the factory ledger. H7 commit raw, tag phase-16-raw. H8 review and gate.

## Cut order
Retrieval K variants; second answer repeat; rating sheet; factory detail below the required metrics.
