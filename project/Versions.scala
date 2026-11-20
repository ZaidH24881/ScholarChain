// ScholarChain version ledger.
//
// This is the single source of truth for every library, plugin, tool, and
// runtime-image version used by the build.
//
// Ownership (docs/agents.md, "Field-level split on the dependency ledger"):
//   - build-engineer owns the structure: which names exist, how they are
//     grouped, and how build.sbt and project/plugins.sbt consume them.
//   - dependency-updater may change only the string values of existing entries
//     (patch and minor bumps; majors need human approval).
//
// Rules:
//   - Every value is an exact, released version. No ranges, "+", "latest",
//     SNAPSHOT, or other dynamic versions. `verifyLedger` (part of `sbt check`)
//     fails the build if any resolved library dependency revision is dynamic.
//   - Values that sbt or scalafmt must read before this file is compiled are
//     mirrored as literals (project/build.properties, .scalafmt.conf).
//     `verifyLedger` fails the build if a mirror drifts from this ledger.
//   - Hadoop and Spark values track the Amazon EMR release in `emrRelease`.
//     Change them together, never independently.
//
// This file is compiled twice: by the build definition (for build.sbt) and by
// the meta-build (for project/plugins.sbt, via project/project/ledger.sbt).
// Keep it plain Scala 2.12 with no imports and no sbt API.
object Versions {

  // ---- Toolchain -----------------------------------------------------------

  /**
   * Scala 3 LTS line. Must be >= the scala3-library version of every _3 dependency, and its
   * scala3-library_3 must depend on a scala-library no newer than `scalaLibraryCeiling` (3.3.7
   * depends on 2.13.16; 3.3.8 and 3.3.9 depend on 2.13.18).
   */
  val scala = "3.3.7"

  /** Mirrored as a literal in project/build.properties (sbt.version). */
  val sbt = "1.13.1"

  /** Mirrored as a literal in .scalafmt.conf (version). */
  val scalafmt = "3.11.5"

  /** Java bytecode and API level for every module (javac --release, scalac -release). */
  val javaRelease = "17"

  // ---- Runtime platform targets (not resolved by sbt; recorded for policy) --

  /**
   * Amazon EMR release whose Hadoop and Spark versions the job modules compile against. Release
   * guide page: emr-spark800-release.html (Spark 4.0.2-amzn-0, Scala 2.13.16, Hadoop components
   * 3.4.2-amzn-1, Amazon Corretto 17 default).
   */
  val emrRelease = "emr-spark-8.0.0"

  /**
   * The Scala 2.13 standard library on the EMR release's Spark classpath. The Spark job jar
   * excludes scala-library and relies on Spark's copy. The Hadoop job jar bundles scala-library
   * unshaded, because the release guide does not say the YARN MapReduce classpath provides it; its
   * `assembly` fails unless the bundled copy is no newer than this value. `verifyLedger` fails if
   * any project resolves a scala-library newer than this value.
   */
  val scalaLibraryCeiling = "2.13.16"

  /**
   * Services container base image: Eclipse Temurin JRE 17 on Ubuntu Noble, pinned by tag and
   * manifest-list digest. Mirrored as a literal in docker/services/Dockerfile.
   */
  val javaRuntimeImage =
    "eclipse-temurin:17.0.20_8-jre-noble@sha256:39d618b8fda3408cfe792db2b666c0e3db8ea4ae263ab4d0c3805933e5355f45"

  // ---- Libraries -----------------------------------------------------------

  /** The one project-wide JSON library (uPickle / ujson). */
  val upickle = "4.4.3"

  /**
   * The one project-wide test framework. 1.3.3 is the newest release built on scala3-library 3.3.7
   * (1.3.4 to 1.3.6 pull 3.3.8, hence scala-library 2.13.18, above `scalaLibraryCeiling`).
   */
  val munit = "1.3.3"

  /**
   * Typesafe Config (HOCON), compile scope in `core` for the configuration loader. Pure Java, no
   * runtime dependencies. 1.4.9 (2026-06-03) is the newest release at least two weeks old; 1.4.10
   * was published 2026-11-06.
   */
  val typesafeConfig = "1.4.9"

  /**
   * Anthropic Java SDK (com.anthropic:anthropic-java) and its Bedrock backend
   * (com.anthropic:anthropic-java-bedrock), compile scope in `entityResolution` only, for the
   * adjudication client. Both artifacts are released together; keep them on one value. 3.4.0
   * (2026-11-02, Maven Central directory listing) is the newest release at least two weeks old;
   * 3.5.0 was published 2026-11-04. Source: phase-05 work order 28, "Versions". Excluded from the
   * hadoop project (and so from its job jar) in build.sbt.
   */
  val anthropicJava = "3.4.0"

  /**
   * AWS SDK for Java 2.x (software.amazon.awssdk), compile scope in `storage`: the service clients
   * s3, dynamodb, s3vectors, and neptunedata plus the url-connection-client synchronous HTTP
   * client; and compile scope in `rag`: bedrockruntime (Titan embedding adapter, phase-08 work
   * order 01). Every artifact is released together; keep them on one value. 2.57.8 (2026-10-30,
   * Maven Central bom directory listing) is the newest release at least two weeks old; 2.59.3 was
   * published 2026-11-17. s3vectors and neptunedata exist at 2.57.8. Source:
   * docs/agent-runs/phase-07/service-limits.md, "AWS SDK for Java 2.x".
   */
  val awsSdk = "2.57.8"

  /**
   * Cask HTTP server (com.lihaoyi::cask, Scala 3 artifact cask_3), compile scope in `services`
   * only. 0.11.3 (2025-10-18, Maven Central cask_3 directory listing) is the newest release and is
   * at least two weeks old. Built on scala3-library 3.3.4 and uPickle 4.0.2; in `services` both
   * unify on this ledger (scala3-library 3.3.7, scala-library 2.13.16, uPickle 4.4.3, same 4.x
   * major). Brings Undertow 2.3.18.Final. Source: phase-10 work order 02 (rulings-01, item 4).
   */
  val cask = "0.11.3"

  /**
   * Undertow (io.undertow:undertow-core), the HTTP server under Cask. Applied only as a
   * `dependencyOverrides` entry on every project whose classpath carries Cask (`services` and the
   * cross-module test projects); it is not a direct dependency. Overrides Cask 0.11.3's
   * 2.3.18.Final within the 2.3.x patch line for CVE-2025-12543, CVE-2025-9784, and CVE-2024-4109.
   * Source: docs/agent-runs/phase-11/dependency-review.md (phase-11 work order 09, item B).
   */
  val undertow = "2.3.27.Final"

  /** Logging API (compile scope where modules log). */
  val slf4j = "2.0.20"

  /** Logging implementation (Runtime scope only, deployable services only). */
  val logback = "1.6.6"

  /** Hadoop client API; EMR supplies it at runtime (Provided). Matches emrRelease 3.4.2-amzn-1. */
  val hadoop = "3.4.2"

  /**
   * Spark SQL (Scala 2.13 artifacts); EMR supplies Spark at runtime (Provided). Matches emrRelease
   * 4.0.2-amzn-0.
   */
  val spark = "4.0.2"

  /**
   * Jackson family version that Spark 4.0.2 is built on (jackson-module-scala_2.13 2.18.2 accepts
   * only jackson-databind >= 2.18.0 and < 2.19.0). Tracks `spark`; change them together. Applied
   * only as `dependencyOverrides` on the cross-module test projects under tests, where the
   * Anthropic SDK (anthropicJava 3.4.0, Jackson 2.19.4) and Spark share one test classpath. No
   * module or job jar classpath uses it. Source: phase-11 work order 09, item A.
   */
  val sparkJackson = "2.18.2"

  // ---- sbt plugins (consumed by project/plugins.sbt) -----------------------

  object Plugins {
    val sbtScalafmt = "2.6.2"
    val sbtAssembly = "2.5.0"
  }
}
