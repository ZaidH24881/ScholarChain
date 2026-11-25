# Work order 03 report (experiment-engineer), condensed by the orchestrator

STATUS: BLOCKED-ON human (run) and human ruling (disclosures). Created experiments/scripts/p16_graph.py and experiments/p16-graph/README.md. Never run or parsed. Four refusals (refusals.md rows 10 to 12); disclosures: read named files after R1, and R3 read the upload record whose sha lines R2 refused.

- **Served directory not proven:** upload-record part UUIDs match the p14 file names opened, and p14's _run-summary names p14 as runRoot; p8 not excluded. The script hashes every uploaded key in both and exits 4 without a full match.
- **Recorded Neptune verify** (081823Z, 082112Z): load-state 129068, vertices 20977, edges 108091, coauthors 38, all ok; load had 0 rejected.
- **Recorded integrity violations:** 196 CLUSTER_CONTAINS_REJECTED_PAIR (ISOLATED) and 2 WORK_DANGLING_VENUE (REPORTED), 198 rows. Table taken as Parquet (not opened). Note: summary.md reports 194 and 2 for the er-v4 EMR run.
- **q04 unresolved until the run.** Not computed.
- **Small-graph suites, check-06, suite totals only:** ConnectedComponentsSuite 3, GraphAlgorithmsSuite 13, PipelineSuite 24, ClusterResolutionSuite 3; 0 failed, 0 ignored in each.
- The script recomputes gold values independently of the exported metric, rank and edge records only; identity errors pass through. Community size and bridge scores not recomputable.
- Human commands: in the human checklist.
