# Phase 02 — Work order 08 — build-engineer report (condensed record) and orchestrator acceptance

STATUS: COMPLETE · OWNER: build-engineer · Files modified: `project/Versions.scala`, `build.sbt`, `docker/services/Dockerfile`.

## Release facts

Source: https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-spark800-release.html. They match the ruling:
- Scala 2.13.16; Spark 4.0.2-amzn-0; Corretto 17 is the default JVM.
- `hadoop-client` and every `hadoop-*` component are 3.4.2-amzn-1.
- "EMRFS is no longer available. Use the S3A connector".

## MapReduce

Unconfirmed; needs a human ruling.
- The release lists component `hadoop-mapred` ("MapReduce execution engine libraries…") and the `mapred-site` and `mapred-env` classifications.
- But the application list is AmazonCloudWatchAgent, Delta, Hudi, Iceberg, JupyterEnterpriseGateway, Livy and Spark, with no Hadoop, and the guide says "This release focuses on Spark".
- Nothing in the guide says `hadoop jar` or YARN MapReduce steps are supported or unsupported.

## Ledger delta

| Entry | Old | New |
|---|---|---|
| scala | 3.3.9 | 3.3.7 (3.3.8+ need scala-library 2.13.18) |
| munit | 1.3.6 | 1.3.3 (1.3.4+ need scala3-library 3.3.8) |
| emrRelease | emr-7.14.0 | emr-spark-8.0.0 |
| spark | 3.5.8 | 4.0.2 |
| scalaLibraryCeiling | — | 2.13.16 (new) |
| hadoop | 3.4.2 | 3.4.2 (the comment cites 3.4.2-amzn-1) |

Everything else is unchanged.

## Packaging

- The `scala.**` shade rule is removed.
- scala-library is excluded from both job jars via `assemblyExcludedJars`.
- scala3-library_3 3.3.7 is bundled unshaded: it has 0 class overlap with scala-library 2.13.16 and was built against exactly 2.13.16.
- Both jars contain no `scholarchain/shaded/`, no `org/apache/`, and no scala-library classes.
- `verifyLedger` now fails if any configuration resolves a scala-library newer than the ceiling. Negative probe: transient munit 1.3.6 gives `scala-library 2.13.18 resolved in test, ledger ceiling is 2.13.16`.

## Image

- `docker build --platform linux/arm64`.
- `app.jar` is root:root 0444, and `/opt/scholarchain` is root:root 0755.
- Runtime user is 10001: the jar is readable, and neither the jar nor the directory is writable.
- arm64 and the JVM percentage flags were confirmed.

## Risks raised

1. MapReduce support is unconfirmed (human).
2. The hadoop job jar has no scala-library, and `hadoop jar` MR tasks likely lack it on the classpath. Options: infra adds the cluster's Spark scala-library to the MR classpath, or a human ruling bundles 2.13.16 in the hadoop jar only.
3. The Scala 3 runtime on the cluster is unproven until an EMR sample run.
4. Scala and munit are held below their newest versions while EMR ships 2.13.16.
5. munit 1.3.3 prints "1 failed, 1 ignored, 0 total" for the excluded tripwire suite. It is harmless: sbt reports Failed 0, and the test fails for real when the exclusion is removed.
6. Spark 4.0.2 upstream is built against Hadoop 3.4.1, which is evicted to 3.4.2.
7. The `--add-opens` list has not been rechecked for Spark 4.
8. services has no main class yet.
9. `COPY --chmod` needs BuildKit.
10. The CLAUDE.md text is out of date until work order 09.

## Orchestrator acceptance (control rule 11, pending ratification)

- The marker `.claude/.last-test-run` (01:06:46) is newer than `build.sbt` (01:05:58), `project/Versions.scala` (01:05:32) and the `Dockerfile` (01:05:58).
- The orchestrator also ran `sbt -batch clean check` (output in `work-order-08-sbt-check.txt`): EXIT=0, `resolved scala-library 2.13.16 (ceiling 2.13.16)`, `Passed: Total 3, Failed 0, Errors 0, Passed 3`, `markTestRun: updated`. The tripwire line shows the munit 1.3.3 display quirk.
- Accepted.
