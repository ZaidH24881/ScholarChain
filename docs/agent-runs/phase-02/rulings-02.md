# Phase 02 — Human rulings after review 01 (transcribed by the orchestrator, 2026-11-12)

1. **Ruling 1 is reopened and replaced.** The Spark runtime is now `emr-spark-8.0.0` (Spark 4.0.2, Scala 2.13.16, Corretto 17), per the AWS EMR release guide, replacing EMR 7.14.
2. **build-engineer** (work order 08):
   - Update the ledger to Spark 4.0.2 and the Hadoop version that matches emr-spark-8.0.0.
   - Remove the `scala.**` shade rule from the job jars, and do not bundle the Scala 2.13 library (the cluster provides it).
   - Keep the build's scala-library no newer than 2.13.16.
   - Confirm from the release guide whether Hadoop MapReduce jobs are supported on emr-spark-8.0.0, and report it.
   - Pin `docker build` to `--platform linux/arm64`.
   - Make `app.jar` root-owned and read-only in the image.
   - Run `sbt check` and `packageJobs`; report the new ledger and risks.
3. **factory-engineer** (work order 09):
   - Rewrite the CLAUDE.md "Runtime platform invariants":
     - Spark targets emr-spark-8.0.0 on Scala 2.13.
     - The Scala standard library is never shaded or renamed.
     - DataFrame and Java APIs remain preferred, per the spec.
     - S3 access uses S3A (no EMRFS).
     - The arm64 rule states that it is enforced by `--platform` in `dockerLocal`.
   - Add a known limitation: a quoted `STATUS: BLOCKED-ON` or `FAILED` in the orchestrator's final message waives the main-session stop check.
   - Edit tool only. Run the validator.
4. **Records.** Correct the hook-test count in the work order 07 records: 16 new tests, not 17. Done by the orchestrator in `repair-01-report.md` and `review-01-work-order.md`.
5. **Deferred to later phases:** the shared `AwsLive` tag, and enforcement of hadoop/entityResolution purity.
6. Do not commit. Then run a fresh code-reviewer on the changes against `review-01-report.md`.
