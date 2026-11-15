# Phase 4 prerequisite 2: work order for build-engineer

Owner: build-engineer. Files in scope: `build.sbt`, `project/Versions.scala` (structure plus new entries), and other `project/**` files if needed. No other path.

## Background

`emrJobAssembly` in `build.sbt` currently excludes `scala-library-*.jar` from both EMR job jars, on the assumption that the cluster ships the Scala 2.13 library. That holds for Spark (Spark's own classpath has scala-library 2.13.16). It does not hold for Hadoop MapReduce tasks: the YARN MapReduce classpath on emr-spark-8.0.0 is Hadoop's, and the release guide makes no statement that it provides scala-library. Evidence: `docs/agent-runs/phase-04/prereq-01-emr-mapreduce-evidence.md`.

## Required changes

1. **Hadoop job jar** (`hadoop/assembly`): bundle both `scala3-library_3` and `scala-library` (2.13), **unshaded and unrenamed** (CLAUDE.md: the Scala standard library is never shaded or renamed). Hadoop stays `Provided` and must not appear in the jar.
2. **Spark job jar** (`sparkAnalytics/assembly`): unchanged behavior. It keeps excluding `scala-library-*.jar` and keeps bundling `scala3-library_3` unshaded. Spark stays `Provided`.
3. Split the shared assembly settings as needed so the two policies are explicit, and update the comments in `build.sbt` and the doc comment on `Versions.scalaLibraryCeiling` (which currently says "Job jars never bundle scala-library") so they are accurate.
4. The scala-library bundled in the Hadoop jar must be exactly `Versions.scalaLibraryCeiling` (2.13.16) or older; `verifyLedger` must still pass.
5. **Hadoop test dependencies** for local MapReduce tests (for example LocalJobRunner and, if justified, a mini-cluster): add them to the `hadoop` project in `Test` scope only, pinned through new ledger entries in `project/Versions.scala`, matching `Versions.hadoop` (3.4.2) unless you document why another value is needed. Choose the minimal set; explain why each artifact is needed. They must not leak into the assembly. Check that they do not drag in a scala-library newer than the ceiling, a second JSON library, or a second test framework.
6. Do not write application source or tests under `modules/**` (that is `hadoop-engineer`'s territory). If proving local MapReduce works needs a test in `modules/hadoop/src/test`, report that as a follow-up for `hadoop-engineer` instead.

## Verification

- Run `sbt check` after your last change and paste the result line.
- Run `sbt packageJobs` and paste the result.
- List the jar contents with `unzip -l` (or `jar tf`) piped through filters, and report for each jar:
  - total entry count and jar size;
  - whether `scala/Predef.class` (scala-library) is present;
  - whether `scala/runtime/LazyVals.class` and `scala/util/boundary.class` (scala3-library) are present;
  - whether any `org/apache/hadoop/` or `org/apache/spark/` classes are present (they must not be);
  - whether any shaded or relocated Scala packages are present (they must not be);
  - the top-level package directories in the jar.
- Run `sbt "hadoop/Test/dependencyTree"` or an equivalent `show hadoop/Test/fullClasspath` and report the added test artifacts and the resolved scala-library version.

## Constraints

- Follow CLAUDE.md and `docs/agents.md`. Do not commit. Do not run any cloud command.
- If a hook or permission refuses a call, stop and report `STATUS: BLOCKED-ON` with the verbatim refusal (control rule 12).
- Final report: STATUS, files changed, the diff summary, COMMANDS RUN with outcomes, the jar-content facts above, risks, and follow-ups.
