// ScholarChain sbt multi-project build.
//
// Owner: build-engineer. Version values live only in project/Versions.scala.
//
// ---------------------------------------------------------------------------
// Environment input surface
// ---------------------------------------------------------------------------
// This build definition reads NO environment variables: there is no sys.env or
// System.getenv lookup anywhere in build.sbt or project/**. Build behavior is
// a pure function of the repository contents and the pinned versions in
// project/Versions.scala, plus one JVM check:
//
//   JDK guard (project/JdkGuard.scala): `Global / onLoad` reads the JVM system
//   properties java.specification.version, java.version, and java.home of the
//   JVM running sbt, and fails the build at load time unless
//   java.specification.version is exactly "17" (emr-spark-8.0.0 runs Amazon
//   Corretto 17). Every task, including check, fmt, and packageJobs, is
//   therefore refused on any other JDK. Forked test JVMs leave `javaHome`
//   unset, so sbt forks them from the same java.home as sbt itself; the guard
//   covers them too. `verifyJdkGuard` (part of `sbt check`) tests the predicate.
//
// Inputs consumed by tools outside this file (standard, not read by the build):
//   JAVA_HOME, SBT_OPTS, JAVA_OPTS  - sbt launcher JVM selection and options.
//   DOCKER_HOST, DOCKER_CONFIG,      - read by the docker CLI that `dockerLocal`
//   DOCKER_CONTEXT                     invokes; the build passes none of them.
//   GIT_DIR, GIT_WORK_TREE,          - read by the git CLI that `gitBuildIdentity`
//   GIT_INDEX_FILE                     invokes (see "Build identity" below); the
//                                      build sets none of them.
//
// No secrets, cloud endpoints, account IDs, Regions, registry URLs, or
// deployment steps belong in this file. `dockerLocal` builds a local image
// only and never pushes or tags for a remote registry.
//
// ---------------------------------------------------------------------------
// Aliases (the commands named in CLAUDE.md)
// ---------------------------------------------------------------------------
//   sbt fmt          format all Scala sources and build files
//   sbt check        definition of done: format check, ledger check,
//                    JDK guard predicate check (verifyJdkGuard), compile (main + test, every project), all tests not
//                    tagged AwsLive (unit, contract, adversarial), then
//                    markTestRun, which writes .claude/.last-test-run only
//                    after every test task has succeeded
//   sbt packageJobs  assembly jars for the EMR jobs (hadoop, sparkAnalytics)
//   sbt dockerLocal  local services image scholarchain-services:local
//   sbt storageAwsLive  only the storage tests tagged AwsLive (Phase 14/15;
//                    never part of check or markTestRun; see AwsLiveTests)
//
// Tests that need live AWS must carry the MUnit tag "AwsLive"; they are
// excluded from every Test run started by this build, including check and
// markTestRun. Only the explicit storageAwsLive path selects them.

import sbtassembly.AssemblyPlugin.autoImport._

ThisBuild / organization      := "scholarchain"
ThisBuild / version           := "0.1.0-SNAPSHOT"
ThisBuild / scalaVersion      := Versions.scala
ThisBuild / versionScheme     := Some("early-semver")
Global / onChangedBuildSource := ReloadOnSourceChanges

// JDK guard: fail at build load time on any JDK other than 17 (see the header
// and project/JdkGuard.scala). Runs before any task can start.
Global / onLoad := {
  val previous = (Global / onLoad).value
  (state: State) => {
    JdkGuard.enforce()
    previous(state)
  }
}

// ---------------------------------------------------------------------------
// Keys
// ---------------------------------------------------------------------------

lazy val markTestRun =
  taskKey[Unit]("Run every aggregated test task; on success only, update .claude/.last-test-run")
lazy val verifyLedger =
  taskKey[Unit]("Fail if a dependency version is dynamic or a ledger mirror has drifted")
lazy val verifyBundledScalaLibrary =
  taskKey[Unit](
    "Fail unless the job jar bundles exactly one scala-library within the ledger ceiling"
  )
lazy val verifyJdkGuard =
  taskKey[Unit]("Fail unless the JDK guard predicate accepts exactly \"17\"")
lazy val dockerLocalBuild =
  taskKey[Unit]("Build the services image locally (no push, no registry)")
lazy val gitBuildIdentity =
  taskKey[(String, Boolean)]("Git commit (40 hex, or unknown) and dirty flag at build time")

// MUnit tag excluded from every build-driven test run.
val AwsLiveTag = "AwsLive"

// ---------------------------------------------------------------------------
// Dependencies (all versions from project/Versions.scala)
// ---------------------------------------------------------------------------

lazy val upickle        = "com.lihaoyi"   %% "upickle"         % Versions.upickle
lazy val munit          = "org.scalameta" %% "munit"           % Versions.munit   % Test
lazy val typesafeConfig = "com.typesafe"   % "config"          % Versions.typesafeConfig
lazy val slf4j          = "org.slf4j"      % "slf4j-api"       % Versions.slf4j
lazy val logback        = "ch.qos.logback" % "logback-classic" % Versions.logback % Runtime

// Anthropic Java SDK plus its Bedrock backend (com.anthropic.bedrock.backends).
// Java artifacts, no Scala binary suffix. Compile scope in entityResolution only,
// for the adjudication client. The SDK uses Jackson internally; application JSON
// stays on uPickle.
lazy val anthropicSdk = Seq(
  "com.anthropic" % "anthropic-java"         % Versions.anthropicJava,
  "com.anthropic" % "anthropic-java-bedrock" % Versions.anthropicJava
)

// hadoop depends on entityResolution for pure blocking-key and feature functions
// only. Excluding the SDK organization prunes the SDK and every transitive
// dependency reached only through it from all hadoop classpaths, and so from the
// hadoop job jar.
lazy val anthropicSdkExclusions = Seq(ExclusionRule(organization = "com.anthropic"))

// AWS SDK for Java 2.x, compile scope in `storage` (rag and services see these
// clients only transitively through storage), plus bedrockruntime in `rag`
// (below). Java artifacts, no Scala binary suffix,
// explicit versions from the ledger (no BOM import, so verifyLedger sees every
// revision). One synchronous HTTP client: url-connection-client (JDK
// HttpURLConnection, no extra transitive libraries). The service modules'
// default HTTP clients, netty-nio-client (async), apache-client and
// apache5-client (sync; 2.57.8 pulls apache5-client and Apache HttpClient 5),
// are excluded on each ModuleID so the exclusion is carried to every project
// that depends on storage. With exactly one HTTP implementation on the
// classpath the SDK cannot pick an unintended one. Storage code builds its
// clients with UrlConnectionHttpClient and must not use the async clients.
lazy val awsSdkHttpExclusions = Seq(
  ExclusionRule(organization = "software.amazon.awssdk", name = "netty-nio-client"),
  ExclusionRule(organization = "software.amazon.awssdk", name = "apache-client"),
  ExclusionRule(organization = "software.amazon.awssdk", name = "apache5-client")
)
lazy val awsSdk = Seq("s3", "dynamodb", "s3vectors", "neptunedata", "url-connection-client")
  .map(artifact =>
    ("software.amazon.awssdk" % artifact % Versions.awsSdk).excludeAll(awsSdkHttpExclusions: _*)
  )

// Bedrock Runtime synchronous client, compile scope in `rag` only, for the
// Titan Text Embeddings V2 adapter (the configurable alternative to Voyage).
// Same ledger value and the same HTTP-client exclusions as the storage SDK
// artifacts, so url-connection-client (reached through storage) stays the only
// HTTP implementation on the rag and services classpaths.
lazy val awsSdkBedrockRuntime =
  ("software.amazon.awssdk" % "bedrockruntime" % Versions.awsSdk)
    .excludeAll(awsSdkHttpExclusions: _*)

// Secrets Manager synchronous client, compile scope in `services` only, for the
// services API key in AWS (phase-10 rulings-01, item 5). Same ledger value and
// HTTP-client exclusions, so url-connection-client stays the only SDK HTTP
// implementation on the services classpath.
lazy val awsSdkSecretsManager =
  ("software.amazon.awssdk" % "secretsmanager" % Versions.awsSdk)
    .excludeAll(awsSdkHttpExclusions: _*)

// Cask HTTP server (Scala 3 artifact, uses uPickle), compile scope in `services`
// only (phase-10 rulings-01, item 4). Its uPickle unifies on Versions.upickle.
lazy val cask = "com.lihaoyi" %% "cask" % Versions.cask

// Undertow override for every project whose classpath carries Cask (services and
// the cross-module test projects): 2.3.18.Final -> Versions.undertow, same 2.3.x
// line (phase-11 dependency-review.md). An override, not a direct dependency.
lazy val undertowOverride = Seq("io.undertow" % "undertow-core" % Versions.undertow)

// Jackson alignment for the cross-module test projects only. Spark 4.0.2's
// jackson-module-scala_2.13 2.18.2 refuses jackson-databind outside [2.18, 2.19),
// while the Anthropic SDK (compile scope in entityResolution) brings 2.19.4.
// The whole family is pinned to Spark's Versions.sparkJackson there. Module
// classpaths and job jars are unchanged.
lazy val sparkJacksonOverrides = Seq(
  "com.fasterxml.jackson.core"     % "jackson-annotations"       % Versions.sparkJackson,
  "com.fasterxml.jackson.core"     % "jackson-core"              % Versions.sparkJackson,
  "com.fasterxml.jackson.core"     % "jackson-databind"          % Versions.sparkJackson,
  "com.fasterxml.jackson.datatype" % "jackson-datatype-jdk8"     % Versions.sparkJackson,
  "com.fasterxml.jackson.datatype" % "jackson-datatype-jsr310"   % Versions.sparkJackson,
  "com.fasterxml.jackson.module"   % "jackson-module-kotlin"     % Versions.sparkJackson,
  "com.fasterxml.jackson.module"   % "jackson-module-scala_2.13" % Versions.sparkJackson
)

// Hadoop: Java-only artifacts, no Scala binary suffix. Supplied by EMR.
lazy val hadoopProvided = Seq(
  "org.apache.hadoop" % "hadoop-client-api"     % Versions.hadoop % Provided,
  "org.apache.hadoop" % "hadoop-client-runtime" % Versions.hadoop % Provided
)

// Spark: only Scala 2.13 artifacts can be consumed from Scala 3, so this is the
// one unavoidable use of CrossVersion.for3Use2_13. Supplied by EMR
// (emr-spark-8.0.0: Spark 4.0.2 built for Scala 2.13.16).
lazy val sparkProvided = Seq(
  ("org.apache.spark" %% "spark-sql" % Versions.spark % Provided)
    .cross(CrossVersion.for3Use2_13)
)

// ---------------------------------------------------------------------------
// Common settings
// ---------------------------------------------------------------------------

lazy val commonSettings = Seq(
  scalacOptions ++= Seq(
    "-release",
    Versions.javaRelease,
    "-encoding",
    "utf8",
    "-deprecation",
    "-feature",
    "-unchecked"
  ),
  javacOptions ++= Seq("--release", Versions.javaRelease, "-encoding", "UTF-8"),
  libraryDependencies += munit,
  Test / testOptions += Tests.Argument(TestFrameworks.MUnit, s"--exclude-tags=$AwsLiveTag"),
  Test / parallelExecution := true,
  publish / skip           := true
)

// JVM flags Spark (and local Hadoop runners) need on Java 17.
lazy val java17Opens = Seq(
  "java.base/java.lang",
  "java.base/java.lang.invoke",
  "java.base/java.lang.reflect",
  "java.base/java.io",
  "java.base/java.net",
  "java.base/java.nio",
  "java.base/java.util",
  "java.base/java.util.concurrent",
  "java.base/java.util.concurrent.atomic",
  "java.base/jdk.internal.ref",
  "java.base/sun.nio.ch",
  "java.base/sun.nio.cs",
  "java.base/sun.security.action",
  "java.base/sun.util.calendar"
).map(p => s"--add-opens=$p=ALL-UNNAMED")

// Forked test JVMs. `javaHome` is deliberately left unset, so sbt forks them
// from the java.home of the JVM running sbt, which the JDK guard has checked.
// Logging: the build-owned project/test-logging/logback-test.xml (root WARN)
// replaces logback's built-in DEBUG default wherever logback-classic is on the
// test classpath. It selects no SLF4J provider and excludes nothing.
lazy val forkedTestSettings = Seq(
  Test / fork := true,
  Test / javaOptions ++= java17Opens ++ Seq("-Xmx2g", "-Djava.awt.headless=true"),
  Test / javaOptions += {
    val config =
      (ThisBuild / baseDirectory).value / "project" / "test-logging" / "logback-test.xml"
    s"-Dlogback.configurationFile=${config.getAbsolutePath}"
  }
)

// Assembly policy shared by every fat jar.
lazy val assemblyCommon = Seq(
  assembly / test                  := {},
  assembly / assemblyMergeStrategy := {
    // sbt-assembly's default handles META-INF manifests and signatures
    // (discard), META-INF/services (distinct lines), and reference.conf (concat).
    val default = (assembly / assemblyMergeStrategy).value
    (path: String) =>
      path match {
        case "module-info.class"                   => MergeStrategy.discard
        case x if x.endsWith("/module-info.class") => MergeStrategy.discard
        case x                                     => default(x)
      }
  }
)

// EMR job jars. No shading or renaming of any class, in either jar.
//   - Hadoop and Spark are Provided, so they are not in either jar.
//   - scala3-library_3 is bundled unshaded in both jars. Scala 3 code needs it
//     at runtime (scala.runtime.LazyVals, scala.deriving, scala.util.boundary,
//     ...) and the cluster does not ship it. It contains no class that
//     scala-library also contains, and it was compiled against 2.13.16.
//   - scala-library (the Scala 2.13 standard library) differs per job type:
//       Spark jar:  excluded by jar file name. Spark's own classpath on the
//                   EMR release ships it (Versions.scalaLibraryCeiling).
//       Hadoop jar: bundled unshaded. MapReduce tasks run on Hadoop's YARN
//                   classpath, which the EMR release guide does not say
//                   provides scala-library (phase-04 prereq-01 evidence).
//                   `assembly` fails unless exactly one scala-library jar,
//                   no newer than Versions.scalaLibraryCeiling, is bundled.
//   assemblyPackageScala / assembleArtifact is not used: it would drop
//   scala3-library_3 together with scala-library.
lazy val emrJobAssemblyCommon = assemblyCommon ++ Seq(
  assembly / assemblyJarName := s"${name.value}-assembly-${version.value}.jar"
)

lazy val sparkJobAssembly = emrJobAssemblyCommon ++ Seq(
  assembly / assemblyExcludedJars := {
    (assembly / fullClasspath).value.filter(_.data.getName.startsWith("scala-library-"))
  }
)

lazy val hadoopJobAssembly = emrJobAssemblyCommon ++ Seq(
  verifyBundledScalaLibrary := {
    val jars = (assembly / fullClasspath).value
      .filter(_.data.getName.startsWith("scala-library-"))
      .map(_.data.getName)
    val revisions                    = jars.map(_.stripPrefix("scala-library-").stripSuffix(".jar"))
    def numeric(v: String): Seq[Int] =
      v.split("[.-]").toSeq.take(3).map(s => scala.util.Try(s.toInt).getOrElse(0))
    def newer(a: String, b: String): Boolean =
      numeric(a).zip(numeric(b)).find { case (p, q) => p != q }.exists { case (p, q) => p > q }
    if (revisions.size != 1)
      sys.error(
        s"hadoop assembly: expected exactly one scala-library jar, found ${jars.mkString(", ")}"
      )
    if (newer(revisions.head, Versions.scalaLibraryCeiling))
      sys.error(
        s"hadoop assembly: scala-library ${revisions.head} is newer than ceiling ${Versions.scalaLibraryCeiling}"
      )
    streams.value.log.info(s"hadoop assembly: bundling scala-library ${revisions.head} unshaded")
  },
  assembly := assembly.dependsOn(verifyBundledScalaLibrary).value
)

// ---------------------------------------------------------------------------
// Build identity (git commit and dirty flag)
// ---------------------------------------------------------------------------
// The EMR job jars and the hadoop module's runtime classpath carry the git
// commit the build was made from, so jobs can fold it into their run IDs.
// The names below are a contract; job code reads exactly these:
//
//   Jar manifest attributes (hadoop and sparkAnalytics assemblies):
//     ScholarChain-Git-Commit: <40 lowercase hex> | unknown
//     ScholarChain-Git-Dirty:  true | false
//
//   Managed resource on the hadoop module's Compile classpath (therefore also
//   on its Test classpath, `hadoop/Test/runMain`, LocalJobRunner tests, and
//   inside the hadoop assembly), at the classpath root:
//     scholarchain-build.properties
//       git.commit=<40 lowercase hex> | unknown
//       git.dirty=true | false
//
// Determinism: the values depend only on the repository state at build time
// (HEAD commit; any tracked change or untracked, non-ignored file makes the
// tree dirty). No timestamps, host names, or user names are recorded, and the
// properties file is written without the java.util.Properties date comment.
// Fallback: outside a git repository, when git is not installed, when HEAD
// does not resolve, or when HEAD is not a 40-hex SHA-1 object name, the build
// does not fail; it records git.commit=unknown and git.dirty=true and logs a
// warning, so an unidentified build can never pass as a clean one.

ThisBuild / gitBuildIdentity := {
  val log  = streams.value.log
  val base = (ThisBuild / baseDirectory).value
  // Runs git in the repository root; None on a non-zero exit or when git cannot
  // be started. --no-optional-locks keeps `git status` from rewriting the index.
  def git(args: String*): Option[String] = {
    val out  = new StringBuilder
    val plog = scala.sys.process.ProcessLogger(l => out.append(l).append('\n'), _ => ())
    val cmd  = Seq("git", "--no-optional-locks", "-C", base.getAbsolutePath) ++ args
    val exit = scala.util.Try(scala.sys.process.Process(cmd, base).!(plog)).getOrElse(-1)
    if (exit == 0) Some(out.toString) else None
  }
  val head   = git("rev-parse", "--verify", "HEAD^{commit}").map(_.trim)
  val commit = head.filter(_.matches("[0-9a-f]{40}"))
  val status = git("status", "--porcelain", "--untracked-files=normal")
  if (commit.isDefined && status.isDefined) (commit.get, status.get.trim.nonEmpty)
  else {
    log.warn("gitBuildIdentity: git commit unavailable; recording commit=unknown dirty=true")
    ("unknown", true)
  }
}

lazy val buildIdentityManifest = Seq(
  assembly / packageOptions += {
    val identity = (ThisBuild / gitBuildIdentity).value
    val commit   = ("ScholarChain-Git-Commit", identity._1)
    val dirty    = ("ScholarChain-Git-Dirty", identity._2.toString)
    Package.ManifestAttributes(commit, dirty)
  }
)

lazy val buildIdentityResource = Seq(
  Compile / resourceGenerators += Def.task {
    val identity = (ThisBuild / gitBuildIdentity).value
    val file     = (Compile / resourceManaged).value / "scholarchain-build.properties"
    val content  = s"git.commit=${identity._1}\ngit.dirty=${identity._2}\n"
    if (!file.exists || IO.read(file) != content) IO.write(file, content)
    Seq(file)
  }.taskValue
)

// ---------------------------------------------------------------------------
// Projects (module graph: CLAUDE.md, "Module dependency boundaries")
// ---------------------------------------------------------------------------

lazy val core = (project in file("modules/core"))
  .disablePlugins(AssemblyPlugin)
  .settings(commonSettings)
  .settings(
    name := "scholarchain-core",
    libraryDependencies ++= Seq(upickle, typesafeConfig)
  )

lazy val entityResolution = (project in file("modules/entity-resolution"))
  .disablePlugins(AssemblyPlugin)
  .dependsOn(core)
  .settings(commonSettings)
  .settings(
    name := "scholarchain-entity-resolution",
    libraryDependencies ++= anthropicSdk
  )

lazy val hadoop = (project in file("modules/hadoop"))
  .dependsOn(core, entityResolution)
  .settings(
    commonSettings,
    forkedTestSettings,
    hadoopJobAssembly,
    buildIdentityManifest,
    buildIdentityResource
  )
  .settings(
    name := "scholarchain-hadoop",
    libraryDependencies ++= hadoopProvided,
    excludeDependencies ++= anthropicSdkExclusions
  )

lazy val sparkAnalytics = (project in file("modules/spark"))
  .dependsOn(core)
  .settings(commonSettings, forkedTestSettings, sparkJobAssembly, buildIdentityManifest)
  .settings(
    name := "scholarchain-spark",
    libraryDependencies ++= sparkProvided
  )

// Explicit AwsLive run path (Phase 14/15 only): the test configuration
// `AwsLiveTests` of `storage` shares the Test sources, classpath, and fork
// setting (it extends Test), but has its own testOptions: it selects only tests
// tagged AwsLive. Its testOptions are defined by Defaults.testTasks in that
// configuration, so they never see the `--exclude-tags=AwsLive` argument that
// commonSettings adds to Test; any exclusion of the tag is also filtered out
// defensively. Run it with
//   sbt storageAwsLive                                  (all AwsLive tests)
//   sbt "storage/AwsLiveTests/testOnly <suite>"         (one suite)
// `check` and `markTestRun` run only `Test / test`, which keeps excluding
// AwsLive, so this configuration is never part of them, and nothing here can
// change Test's options in a running session. The build reads no environment
// variables for this path; the tests themselves refuse to run without an
// explicit environment profile (storage-engineer's guard).
lazy val AwsLiveTests = config("awsLiveTests").extend(Test)

lazy val awsLiveTestSettings = inConfig(AwsLiveTests)(Defaults.testTasks) ++ Seq(
  AwsLiveTests / testOptions := {
    val excludeArgs = Set(s"--exclude-tags=$AwsLiveTag")
    val kept        = (AwsLiveTests / testOptions).value.flatMap {
      case Tests.Argument(framework, args) =>
        val rest = args.filterNot(excludeArgs.contains)
        if (rest.isEmpty) None else Some(Tests.Argument(framework, rest))
      case other => Some(other)
    }
    kept :+ Tests.Argument(TestFrameworks.MUnit, s"--include-tags=$AwsLiveTag")
  }
)

// Storage tests stay unforked: they run against in-memory fakes and golden
// files, and an extra test JVM would cost memory on the 8 GB development host.
lazy val storage = (project in file("modules/storage"))
  .disablePlugins(AssemblyPlugin)
  .configs(AwsLiveTests)
  .dependsOn(core)
  .settings(commonSettings, awsLiveTestSettings)
  .settings(
    name := "scholarchain-storage",
    libraryDependencies ++= slf4j +: awsSdk
  )

lazy val rag = (project in file("modules/rag"))
  .disablePlugins(AssemblyPlugin)
  .dependsOn(core, storage)
  .settings(commonSettings)
  .settings(
    name := "scholarchain-rag",
    libraryDependencies ++= Seq(slf4j, awsSdkBedrockRuntime)
  )

lazy val services = (project in file("modules/services"))
  .dependsOn(core, rag, storage)
  .settings(commonSettings, assemblyCommon)
  .settings(
    name := "scholarchain-services",
    libraryDependencies ++= Seq(slf4j, logback, cask, awsSdkSecretsManager),
    dependencyOverrides ++= undertowOverride,
    // One image; the service role is chosen at runtime by services.role
    // (SCHOLARCHAIN_SERVICE_ROLE). Source: service-engineer.
    Compile / mainClass        := Some("scholarchain.services.Main"),
    assembly / mainClass       := Some("scholarchain.services.Main"),
    assembly / assemblyJarName := "scholarchain-services-assembly.jar"
  )

// Cross-module tests (owned by test-engineer). Test scope only: each depends
// on the modules' compile output from its Test configuration.
lazy val crossModuleDeps: Seq[ClasspathDep[ProjectReference]] = Seq(
  core             % Test,
  entityResolution % Test,
  hadoop           % Test,
  sparkAnalytics   % Test,
  storage          % Test,
  rag              % Test,
  services         % Test
)

def crossModuleTestProject(id: String, dir: String): Project =
  Project(id, file(s"tests/$dir"))
    .disablePlugins(AssemblyPlugin)
    .dependsOn(crossModuleDeps: _*)
    .settings(commonSettings, forkedTestSettings)
    .settings(
      name := s"scholarchain-tests-$dir",
      // Provided Hadoop/Spark APIs must be visible to cross-module tests.
      libraryDependencies ++= (hadoopProvided ++ sparkProvided)
        .map(_.withConfigurations(Some("test"))),
      // These projects have no production artifact, so both overrides affect
      // test classpaths only.
      dependencyOverrides ++= sparkJacksonOverrides ++ undertowOverride
    )

lazy val contractTests    = crossModuleTestProject("contractTests", "contracts")
lazy val integrationTests = crossModuleTestProject("integrationTests", "integration")
lazy val endToEndTests    = crossModuleTestProject("endToEndTests", "end-to-end")
lazy val adversarialTests = crossModuleTestProject("adversarialTests", "adversarial")

lazy val modules: Seq[ProjectReference] =
  Seq(core, entityResolution, hadoop, sparkAnalytics, storage, rag, services)
lazy val crossModuleTests: Seq[ProjectReference] =
  Seq(contractTests, integrationTests, endToEndTests, adversarialTests)

// ---------------------------------------------------------------------------
// Root
// ---------------------------------------------------------------------------

lazy val root = (project in file("."))
  .disablePlugins(AssemblyPlugin)
  .aggregate((modules ++ crossModuleTests): _*)
  .settings(
    name           := "scholarchain",
    publish / skip := true,
    markTestRun    := {
      // Every aggregated Test/test task must succeed before the body runs. A
      // failing test fails this task and the marker is not touched.
      val _      = (Test / test).all(ScopeFilter(inAggregates(ThisProject))).value
      val marker = (ThisBuild / baseDirectory).value / ".claude" / ".last-test-run"
      // The marker records only that every aggregated test passed. It runs
      // inside `sbt check` and also alone, so it does not claim that the
      // format, ledger, or JDK-guard steps ran.
      IO.write(marker, s"${java.time.Instant.now()} markTestRun: all aggregated tests passed\n")
      streams.value.log.info(s"markTestRun: updated $marker")
    },
    verifyLedger := {
      val log     = streams.value.log
      val base    = (ThisBuild / baseDirectory).value
      val deps    = libraryDependencies.all(ScopeFilter(inAggregates(ThisProject))).value.flatten
      val dynamic = deps.filter { m =>
        val r = m.revision.toLowerCase
        r.contains("+") || r.contains("latest") || r.contains("snapshot") ||
        r.startsWith("[") || r.startsWith("(") || r.trim.isEmpty
      }
      val errors = scala.collection.mutable.ListBuffer.empty[String]
      dynamic.foreach(m => errors += s"dynamic or unpinned version: $m")

      def mirror(file: File, pattern: scala.util.matching.Regex, expected: String, what: String)
          : Unit = {
        val found = IO.readLines(file).collectFirst { case pattern(v) => v.trim }
        if (!found.contains(expected))
          errors += s"$what in ${base.toPath.relativize(file.toPath)} is ${found.getOrElse("missing")}, ledger says $expected"
      }
      mirror(
        base / "project" / "build.properties",
        """^\s*sbt\.version\s*=\s*(\S+)\s*$""".r,
        Versions.sbt,
        "sbt.version"
      )
      mirror(
        base / ".scalafmt.conf",
        """^\s*version\s*=\s*"?([^"\s]+)"?\s*$""".r,
        Versions.scalafmt,
        "scalafmt version"
      )
      mirror(
        base / "docker" / "services" / "Dockerfile",
        """^FROM\s+(\S+)\s*$""".r,
        Versions.javaRuntimeImage,
        "base image"
      )
      if (sbtVersion.value != Versions.sbt)
        errors += s"running sbt ${sbtVersion.value}, ledger says ${Versions.sbt}"
      if (scalaVersion.value != Versions.scala)
        errors += s"scalaVersion ${scalaVersion.value}, ledger says ${Versions.scala}"

      // scala-library ceiling: the EMR release ships Scala 2.13.16, so no
      // compile, runtime, provided, or test classpath may resolve a newer one.
      def numeric(v: String): Seq[Int] =
        v.split("[.-]").toSeq.take(3).map(s => scala.util.Try(s.toInt).getOrElse(0))
      def newer(a: String, b: String): Boolean = {
        val (x, y) = (numeric(a), numeric(b))
        x.zip(y).find { case (p, q) => p != q }.exists { case (p, q) => p > q }
      }
      val scalaLibs = for {
        report <- update.all(ScopeFilter(inAggregates(ThisProject))).value
        conf   <- report.configurations
        if Set("compile", "runtime", "provided", "test").contains(conf.configuration.name)
        mod <- conf.modules
        if mod.module.organization == "org.scala-lang" && mod.module.name == "scala-library"
        if !mod.evicted
      } yield (conf.configuration.name, mod.module.revision)
      val resolvedScalaLibs = scalaLibs.map(_._2).distinct.sorted
      scalaLibs.distinct
        .filter { case (_, rev) => newer(rev, Versions.scalaLibraryCeiling) }
        .foreach { case (conf, rev) =>
          errors += s"scala-library $rev resolved in $conf, ledger ceiling is ${Versions.scalaLibraryCeiling}"
        }
      if (resolvedScalaLibs.isEmpty) errors += "scala-library not found in any resolved classpath"

      if (errors.nonEmpty) {
        errors.foreach(e => log.error(s"verifyLedger: $e"))
        sys.error(s"verifyLedger failed with ${errors.size} problem(s)")
      }
      log.info(
        s"verifyLedger: ${deps.size} dependency declarations pinned; ledger mirrors consistent"
      )
      log.info(
        s"verifyLedger: resolved scala-library ${resolvedScalaLibs.mkString(", ")} " +
          s"(ceiling ${Versions.scalaLibraryCeiling})"
      )
    },
    verifyJdkGuard := {
      val log      = streams.value.log
      val failures = JdkGuard.selfTestFailures
      if (failures.nonEmpty) {
        failures.foreach(f => log.error(s"verifyJdkGuard: $f"))
        sys.error(s"verifyJdkGuard failed with ${failures.size} problem(s)")
      }
      log.info(
        s"verifyJdkGuard: accepts ${JdkGuard.accepted.mkString(", ")}; rejects " +
          JdkGuard.rejected.map(v => s"'$v'").mkString(", ") + ", null; running JDK " +
          s"${sys.props("java.specification.version")} accepted"
      )
    },
    dockerLocalBuild := {
      val log     = streams.value.log
      val base    = (ThisBuild / baseDirectory).value
      val jar     = (services / assembly).value
      val context = base / "target" / "docker" / "services"
      IO.delete(context)
      IO.createDirectory(context)
      IO.copyFile(jar, context / "app.jar")
      IO.copyFile(base / "docker" / "services" / "Dockerfile", context / "Dockerfile")
      // The image carries a copy of the repository prompts/ directory
      // (/opt/scholarchain/prompts/). No data is passed, so the
      // scholarchain-data stage stays empty and so does /opt/scholarchain/data/.
      val prompts = base / "prompts"
      if (!prompts.isDirectory) sys.error(s"dockerLocal: $prompts is not a directory")
      IO.copyDirectory(prompts, context / "prompts")
      val tag = "scholarchain-services:local"
      // ECS Fargate runs the service on ARM64; pin the image platform so an
      // amd64 host or runner cannot produce a wrong-architecture image.
      val cmd = Seq(
        "docker",
        "build",
        "--platform",
        "linux/arm64",
        "--tag",
        tag,
        context.getAbsolutePath
      )
      log.info(s"dockerLocal: ${cmd.mkString(" ")}")
      val exit = scala.sys.process.Process(cmd, base).!
      if (exit != 0) sys.error(s"dockerLocal: docker build exited with $exit")
      log.info(s"dockerLocal: built local image $tag (not pushed)")
    }
  )

// ---------------------------------------------------------------------------
// Aliases
// ---------------------------------------------------------------------------

addCommandAlias("fmt", ";scalafmtAll ;scalafmtSbt")
addCommandAlias(
  "check",
  ";scalafmtCheckAll ;scalafmtSbtCheck ;verifyLedger ;verifyJdkGuard ;Test/compile ;markTestRun"
)
addCommandAlias("packageJobs", ";hadoop/assembly ;sparkAnalytics/assembly")
addCommandAlias("dockerLocal", ";dockerLocalBuild")
// Phase 14/15 only; never part of check or markTestRun. See AwsLiveTests above.
addCommandAlias("storageAwsLive", ";storage/AwsLiveTests/test")
