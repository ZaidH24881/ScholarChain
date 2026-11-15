Before the Phase 4 work order, settle the Phase 2 carry-over:

Use WebFetch on the AWS EMR release guide for emr-spark-8.0.0 and report whether Hadoop MapReduce (YARN MapReduce jobs) is supported on that release, with the URL and exact evidence. Do not guess.
Use the build-engineer agent to make the hadoop job jar bundle the Scala 3 and Scala 2.13 standard libraries (unshaded), since MapReduce does not provide them, while the Spark job jar keeps excluding scala-library. Add the Hadoop test dependencies needed for local MapReduce tests in Test scope, pinned in the ledger. Run sbt check and packageJobs, and report the jar contents.
Do not commit. Stop after both and report.
