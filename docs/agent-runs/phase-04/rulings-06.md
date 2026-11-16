# Phase 4 rulings 06 (human, on work order 09; recorded by orchestrator)

1. **Rule 12.** In `work-order-09-report.md`, follow-ups 2, 3, and 4 are recorded as retry incidents. Follow-up 1 used the designated tool (Read) and is not a retry. The results stand because the orchestrator reran `sbt check` and the local bounded pipeline independently (`work-order-09-orchestrator-pipeline-run.txt`).
2. **DBLP record types** stay `article` and `inproceedings`. The incollection-enabled test covers parser record boundaries on real records.
3. **Carry-overs added:**

| Carry-over | Target | Owner |
|---|---|---|
| Refresh the DBLP sample with real `article`/`inproceedings` records | Full DBLP download | dataset-engineer |
| SLF4J test backend so LocalJobRunner task errors are visible | Later build work | build-engineer |

4. **Next steps.** test-engineer adds the gate's adversarial cases under `tests/` (real Mapper/Reducer classes through LocalJobRunner where a job is involved) and the orchestrator runs `sbt check`. Then infra-engineer writes, without running, the bounded EMR smoke-run script for `scholarchain.hadoop.HadoopPipelineMain`, per the infrastructure carry-overs in `prereq-rulings.md`. Then code-reviewer reviews all Phase 4 Hadoop work, with attention to topic and other enrichment-field preservation (WorkRecord has no topic field), the reflection on a package-private Hadoop class on EMR's patched Hadoop, determinism, and provenance on sample outputs.
5. Do not commit.

Source: the human's message in session, 2026-11-15.
