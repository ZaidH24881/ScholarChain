Both tasks ran, but the second isn't fully done: the build change works and
  sbt check and packageJobs pass, but I couldn't get the jar contents you asked
  for. Nothing is committed.

  1. Is MapReduce supported on emr-spark-8.0.0?

  The AWS release guide doesn't say either way. MapReduce is installed: the
  component list includes hadoop-mapred 3.4.2-amzn-1, described as "MapReduce
  execution engine libraries for running a MapReduce application", and the page
  lists YARN services and mapred-site and mapred-env settings. But Hadoop is not
  in the release's list of applications, and no sentence on the page says
  MapReduce jobs are supported, unsupported or deprecated. Source:
  https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-spark800-release.html.
  The quotes are saved in
  docs/agent-runs/phase-04/prereq-01-emr-mapreduce-evidence.md.

  2. Hadoop jar bundles the Scala standard libraries

  What changed (build.sbt, plus a comment in project/Versions.scala):
  - Hadoop jar: now bundles both Scala standard libraries (scala-library 2.13.16
    and scala3-library_3), unshaded. A new check stops the build unless exactly
    one scala-library is bundled and it is no newer than 2.13.16.
  - Spark jar: unchanged. It still leaves out scala-library.
  - Hadoop test dependencies: none were added, so the ledger is unchanged.
    build-engineer found that LocalJobRunner, the local MapReduce runner, is
    already inside hadoop-client-api-3.4.2, which is already on the test
    classpath. It judged a full mini-cluster not worth its dependency footprint.
    That is a departure from your instruction to add test dependencies. It
    hasn't been proven yet, because the trial local job was blocked by the hook
    (below).

  Results reported by build-engineer:
  - sbt check: 201 + 4 tests passed, and the ledger check resolved scala-library
    2.13.16.
  - sbt packageJobs: both jars built.
  - Test marker: I checked the timestamps myself; the marker is newer than both
    changed files.

  Not done: the jar contents. The repository's command hook refused two of
  build-engineer's commands, and under the project rules it stopped rather than
  retrying:
  - The jar listing: refused because the hook read the > inside the awk filter
    'NR>3{print $4}' as a file redirect. This looks like a false positive in
    guard-dangerous.sh. 
  - The trial local MapReduce job: refused because its input-file path couldn't
    be resolved to a literal path. 

  build-engineer suggested I run the listing myself. I didn't, because that
  would be a way around a hook refusal. You can run it yourself, for example ! 
  unzip -l modules/hadoop/target/scala-3.3.7/scholarchain-hadoop-assembly-0.1.0-
  SNAPSHOT.jar | grep -E 
  'scala/Predef.class|LazyVals.class|boundary.class|org/apache/(hadoop|spark)',
  and the same for modules/spark/target/scala-3.3.7/scholarchain-spark-assembly-
  0.1.0-SNAPSHOT.jar. Alternatively, have factory-engineer fix the awk false
  positive in the hook.

  Decisions for you:
  1. MapReduce platform: run a small, cost-limited EMR test to confirm hadoop 
     jar works on emr-spark-8.0.0 (this needs your cost approval), or keep the
     Hadoop jobs on an EMR 7.x cluster. 
  2. Local MapReduce test: whether hadoop-engineer should add a test that runs a
     tiny job through LocalJobRunner. That test would show whether you still
     need the test dependencies you asked for.
  3. Library conflicts on EMR: if the cluster's MapReduce environment turns out
     to ship its own scala-library, the two copies could conflict, and the job
     may need mapreduce.job.user.classpath.first. Only a run on EMR will tell.

  The work order and report are in docs/agent-runs/phase-04/, as
  prereq-02-build-engineer.md and prereq-02-report.md.
