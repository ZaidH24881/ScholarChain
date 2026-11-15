I've recorded your rulings in docs/agent-runs/phase-04/prereq-rulings.md.
  Nothing is committed.

  Jar contents: I read your two listings and they confirm the packaging:
  - Hadoop jar: has scala/Predef.class, which comes from the Scala 2.13 library,
    plus LazyVals and boundary from the Scala 3 library. No Hadoop or Spark
    classes are in it.
  - Spark jar: has LazyVals and boundary but no Predef.class, so scala-library
    is still left out as intended. No Hadoop or Spark classes either.

  That fills the gap left in build-engineer's report.

  Carry-overs now on record:
  - Infrastructure phase: the first EMR smoke run must prove a Hadoop job jar
    runs on emr-spark-8.0.0, with EMR 7.x as the fallback for the Hadoop jobs.
  - Infrastructure phase: the possible scala-library clash with the cluster's
    MapReduce classpath. The likely fix is mapreduce.job.user.classpath.first.
  - Phase 4: hadoop-engineer's local integration tests must run real jobs
    through LocalJobRunner. If they need more dependencies, that goes to
    build-engineer.
  - Later control-plane phase: the awk > false positive is added to the existing
    guard false-positive item from the Phase 3 human gate (factory-engineer).

  I'll include the LocalJobRunner test requirement in hadoop-engineer's work
  order when your Phase 4 work order arrives.
