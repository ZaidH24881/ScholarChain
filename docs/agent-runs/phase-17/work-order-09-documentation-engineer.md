# Work order 09 (documentation-engineer): Q6 wording and the README Q1 row

Rules: docs/agent-runs/phase-17/common-rules.md. Estimate 15 min. Human ruling Q6 (human-rulings.md): replace the Q5 sentence everywhere with the corrected wording.

1. In README.md, docs/deliverables.md and reports/final-report.md (and any other file you own that has it), replace each statement of the bounded-rerun gate item with exactly:
   "MET BY ARCHIVED EVIDENCE, NOT RE-EXECUTED IN PHASE 17: the Phase 15 EMR rerun (exp-a-hadoop-002 + exp-a-spark-001, proven; 390/390 Hadoop counters equal to the local run; Spark 4 of 46 tables equal, 42 a recorded policy difference (er-v4 vs er-v3)) plus LocalBoundedPipelineSuite in the clean check plus the Phase 17 dry run."
   Known places: README.md:130, reports/final-report.md:158, docs/deliverables.md:190. WO 08 also reported adding it after README line 349 (the bounded exercise paragraph) and in deliverables section 4: check there too, including shortened forms. Use `rg -F -n "390/390"` and `rg -F -n "NOT RE-EXECUTED"` on the named files only. In deliverables.md:190, the evidence column must also cite the Spark comparison source (summary.md, experiment A, "Comparison with the local run"), next to emr-counter-comparison.csv.
2. In README.md section 9, the deadline row (near line 372) still says "open question Q1". Replace it with the deliverables.md section 5 text: "extended by the instructor according to the project owner (2026-11-26); safety tag submission-candidate-1 at 45aabd8".
3. Do not edit docs/agent-runs/** (these hold historical records).

Report: each edit with file and line, and the rg output after the edits, which must show no remaining "390/390 counters equal".
