Rulings:

Spark runtime: accept Spark Java/DataFrame-only code against the Scala 2.13 artifacts on EMR 7.14, per the spec’s instruction to use Java or DataFrame APIs. Record as a project requirement that no Scala-specific Spark APIs are used (no spark.implicits, Scala UDFs, Scala RDD API, case-class encoders, or GraphX), and that an EMR smoke run of a sample job happens as early as infrastructure allows. Revisit only if that smoke run fails.
Yes: route the empty-directory work to each owning agent (placeholder files only, no logic). Then have test-engineer add the first tests: one passing contract test and one AwsLive-tagged test, to prove sbt check runs tests and skips AwsLive.
Then rerun sbt check from a clean state, confirm the marker updates, and show me the .gitignore contents.
Do not commit. Do not send to code-reviewer yet.
