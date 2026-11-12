# Phase 02 — Work order 01 — build-engineer final report (as returned)

STATUS: COMPLETE (build scope); skeleton directories BLOCKED-ON their owners.
OWNER: build-engineer

FILES CREATED: build.sbt, project/Versions.scala, project/build.properties, project/plugins.sbt,
project/project/ledger.sbt (compiles Versions.scala into the meta-build), .scalafmt.conf, .gitignore,
docker/services/Dockerfile. Compose file: not created (no emulator chosen yet; non-AWS contract tests use port fakes).

## Version ledger (project/Versions.scala)

| Entry | Value |
|---|---|
| scala | 3.3.9 (LTS) |
| sbt | 1.13.1 (mirrored in project/build.properties) |
| scalafmt | 3.11.5 (mirrored in .scalafmt.conf) |
| javaRelease | 17 |
| emrRelease | emr-7.14.0 (Spark 3.5.8-amzn-0, Hadoop 3.4.2-amzn-2, Scala 2.12.18, Java 17) |
| javaRuntimeImage | eclipse-temurin:17.0.20_8-jre-noble@sha256:39d618b8fda3408cfe792db2b666c0e3db8ea4ae263ab4d0c3805933e5355f45 (mirrored in Dockerfile) |
| upickle | 4.4.3 |
| munit | 1.3.6 |
| slf4j | 2.0.20 |
| logback | 1.6.6 |
| hadoop | 3.4.2 |
| spark | 3.5.8 |
| Plugins.sbtScalafmt | 2.6.2 |
| Plugins.sbtAssembly | 2.5.0 |

`verifyLedger` (in `check`) fails on dynamic versions and on mirror drift (probed: `1.+` and scalaVersion drift both rejected).

## Module graph

core; entityResolution→core; hadoop→core,entityResolution; sparkAnalytics→core; storage→core; rag→core,storage;
services→core,rag,storage. Test-only projects contractTests, integrationTests, endToEndTests, adversarialTests
(tests/**) depend on all modules in Test scope. Root aggregates all eleven.
Scopes: upickle Compile (core); munit Test everywhere; slf4j-api Compile (storage, rag, services);
logback-classic Runtime (services); hadoop-client-api/runtime Provided; spark-sql_2.13 Provided with
`CrossVersion.for3Use2_13` (only use).

## Environment input surface

Build reads no environment variables (grep confirmed). Tool-level only: JAVA_HOME, SBT_OPTS, JAVA_OPTS (sbt launcher);
DOCKER_HOST, DOCKER_CONFIG, DOCKER_CONTEXT (docker CLI under dockerLocal). No secrets, endpoints, accounts, registries.

## Packaging

sbt-assembly fat jars for hadoop, sparkAnalytics (`packageJobs`) and services (`dockerLocal`). Provided Hadoop/Spark
excluded; Scala runtime relocated to `scholarchain.shaded.scala.**`; reproducible after clean. module-info.class
discarded, otherwise default merge. Image: pinned Temurin 17 JRE by digest, non-root UID/GID 10001,
`-XX:InitialRAMPercentage=50.0 -XX:MaxRAMPercentage=75.0 -XX:+ExitOnOutOfMemoryError`. Test JVMs forked with Spark
--add-opens and -Xmx2g. `check` excludes MUnit tag `AwsLive`.

## Validation reported

- markTestRun with forced test failure: marker mtime unchanged.
- packageJobs: no org/apache entries, no unshaded scala/ entries, identical hashes after clean.
- dockerLocal: FAILED — Docker daemon not running. Image unverified.
- AwsLive exclusion verified by configuration only (probe blocked by guard-dangerous).

## Risks (agent's list)

1. EMR 7.x Spark is Scala 2.12; Scala 3 can only consume 2.13 artifacts. Works only if Spark code stays on Java/DataFrame
   APIs (no spark.implicits, Scala UDFs, RDD Scala API, case-class encoders, GraphX). Local tests (unshaded, 2.13) cannot
   catch violations; only an EMR sample run proves it. Alternatives (Spark 2.13 runtime on EMR, EMR Serverless/EKS custom
   image) need a human decision.
2. scala.** relocation can break string-named Scala classes.
3. Upstream vs amzn-patched Hadoop/Spark API drift (low).
4. tests/** projects evict hadoop-client 3.3.4→3.4.2 and scala-library 2.13.8→3.3.9 stdlib.
5. Several versions near the 14-day floor (sbt 1.13.1 exactly 14 days).
6. Image digest not pulled. 7. services has no main class yet. 8. "pure functions only" hadoop→entityResolution not
   enforced by the build. 9. sbt writes modules/*/target and tests/*/target in other owners' trees (git-ignored).

## BLOCKED-ON (directories for other owners)

domain-engineer, entity-resolution-engineer, hadoop-engineer, spark-engineer, storage-engineer, service-engineer:
`modules/<x>/src/{main,test}/scala/`; rag-engineer: same plus `prompts/runtime/`, `prompts/schemas/`; test-engineer:
`tests/{contracts,integration,end-to-end,adversarial}/src/test/scala/`; dataset-engineer: `datasets/{scripts,schemas,samples}/`;
infra-engineer: `infra/terraform/{environments,modules}/`, `scripts/` (incl. scripts/check.sh); deploy-engineer: `releases/`;
experiment-engineer: `experiments/`, `load-tests/`; documentation-engineer: `reports/`; incident-responder: `docs/incidents/`.
factory-engineer (optional): record tests/** sbt projects and AwsLive convention in CLAUDE.md.

## Orchestrator verification (2026-11-11 22:05)

`sbt -batch clean Test/compile` → success. `sbt -batch check` → success, `verifyLedger: 43 dependency declarations pinned`,
`markTestRun: updated .claude/.last-test-run` (mtime 22:05). Untracked: .gitignore, .scalafmt.conf, build.sbt, docker/,
project/, docs/agent-runs/phase-02/. Not yet code-reviewed.
