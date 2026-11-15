# Phase 4 prerequisites: human rulings (recorded by orchestrator)

Source: the human architect's message of 2026-11-14 following `prereq-report.md`. Recorded verbatim in substance; the human decision is the authority, this file is the record.

## Rulings

1. **MapReduce platform.** MapReduce stays on `emr-spark-8.0.0` provisionally, based on the `hadoop-mapred` and YARN components listed in the release guide (evidence: `prereq-01-emr-mapreduce-evidence.md`). The first EMR smoke run must prove that a Hadoop job jar runs. Fallback: EMR 7.x for the Hadoop jobs.
2. **Hadoop test dependencies.** build-engineer's finding is accepted: LocalJobRunner (in `hadoop-client-api` 3.4.2) needs no extra test dependencies. The acceptance is conditional on hadoop-engineer's Phase 4 local integration tests running real jobs through LocalJobRunner. If those tests need more dependencies, the orchestrator routes that to build-engineer.
3. **Jar contents.** Verified by the human: `human-jar-hadoop.txt` and `human-jar-spark.txt`.
   - Hadoop jar: `scala/Predef.class`, `scala/runtime/LazyVals.class`, `scala/util/boundary.class` present; no `org/apache/hadoop` or `org/apache/spark` entries in the filtered listing.
   - Spark jar: `scala/runtime/LazyVals.class`, `scala/util/boundary.class` present; `scala/Predef.class` absent (scala-library excluded); no `org/apache/hadoop` or `org/apache/spark` entries.
   - This closes the jar-content gap in `prereq-02-report.md`.
4. **Guard false positive.** The awk `>` misread as a redirect (`prereq-02-report.md`, run 22) joins the existing carry-over "Guard false positives on text inside inline commands (factory-engineer, later)" from `docs/agent-runs/phase-03/human-gate.md`.
5. Do not commit.

## Carry-overs added

| Carry-over | Target phase | Owner |
|---|---|---|
| First EMR smoke run must prove a Hadoop job jar runs on `emr-spark-8.0.0`; fallback EMR 7.x for Hadoop jobs | Infrastructure | infra-engineer (script, plan), deploy-engineer (execution after human approval) |
| Possible scala-library classpath conflict between the bundled 2.13.16 and the cluster MapReduce classpath; candidate fix `mapreduce.job.user.classpath.first` | Infrastructure | infra-engineer, build-engineer if packaging changes |
| Phase 4 local integration tests must run real jobs through LocalJobRunner; extra test dependencies, if any, go to build-engineer | Phase 4 | hadoop-engineer, then build-engineer |
| Guard false positive: `>` inside an awk program parsed as a redirect | Later control-plane phase | factory-engineer, human ratification |
