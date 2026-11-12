// ScholarChain sbt multi-project build.
//
// Owner: build-engineer. Version values live only in project/Versions.scala.
//
// ---------------------------------------------------------------------------
// Environment input surface
// ---------------------------------------------------------------------------
// This build definition reads NO environment variables: there is no sys.env,
// System.getenv, or sys.props lookup anywhere in build.sbt or project/**.
// Build behavior is a pure function of the repository contents and the pinned
// versions in project/Versions.scala.
//
// Inputs consumed by tools outside this file (standard, not read by the build):
//   JAVA_HOME, SBT_OPTS, JAVA_OPTS  - sbt launcher JVM selection and options.
//   DOCKER_HOST, DOCKER_CONFIG,      - read by the docker CLI that `dockerLocal`
//   DOCKER_CONTEXT                     invokes; the build passes none of them.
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
//                    compile (main + test, every project), all tests not
//                    tagged AwsLive (unit, contract, adversarial), then
//                    markTestRun, which writes .claude/.last-test-run only
//                    after every test task has succeeded
//   sbt packageJobs  assembly jars for the EMR jobs (hadoop, sparkAnalytics)
//   sbt dockerLocal  local services image scholarchain-services:local
//
// Tests that need live AWS must carry the MUnit tag "AwsLive"; they are
// excluded from every test run started by this build.

import sbtassembly.AssemblyPlugin.autoImport._

ThisBuild / organization      := "scholarchain"
ThisBuild / version           := "0.1.0-SNAPSHOT"
ThisBuild / scalaVersion      := Versions.scala
ThisBuild / versionScheme     := Some("early-semver")
Global / onChangedBuildSource := ReloadOnSourceChanges

// ---------------------------------------------------------------------------
// Keys
// ---------------------------------------------------------------------------

lazy val markTestRun =
  taskKey[Unit]("Run every aggregated test task; on success only, update .claude/.last-test-run")
lazy val verifyLedger =
  taskKey[Unit]("Fail if a dependency version is dynamic or a ledger mirror has drifted")
lazy val dockerLocalBuild =
  taskKey[Unit]("Build the services image locally (no push, no registry)")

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

lazy val forkedTestSettings = Seq(
  Test / fork := true,
  Test / javaOptions ++= java17Opens ++ Seq("-Xmx2g", "-Djava.awt.headless=true")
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

// EMR job jars. No shading or renaming of any class.
//   - Hadoop and Spark are Provided, so they are not in the jar.
//   - scala-library (the Scala 2.13 standard library) is excluded by jar file
//     name: the EMR release ships it (Versions.scalaLibraryCeiling).
//   - scala3-library_3 is bundled unshaded. Scala 3 code needs it at runtime
//     (scala.runtime.LazyVals, scala.deriving, scala.util.boundary, ...) and
//     the cluster does not ship it. It contains no class that scala-library
//     also contains, and it was compiled against the same 2.13.16 library.
//   assemblyPackageScala / assembleArtifact is not used: it would drop
//   scala3-library_3 together with scala-library.
lazy val emrJobAssembly = assemblyCommon ++ Seq(
  assembly / assemblyExcludedJars := {
    (assembly / fullClasspath).value.filter(_.data.getName.startsWith("scala-library-"))
  },
  assembly / assemblyJarName := s"${name.value}-assembly-${version.value}.jar"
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
  .settings(name := "scholarchain-entity-resolution")

lazy val hadoop = (project in file("modules/hadoop"))
  .dependsOn(core, entityResolution)
  .settings(commonSettings, forkedTestSettings, emrJobAssembly)
  .settings(
    name := "scholarchain-hadoop",
    libraryDependencies ++= hadoopProvided
  )

lazy val sparkAnalytics = (project in file("modules/spark"))
  .dependsOn(core)
  .settings(commonSettings, forkedTestSettings, emrJobAssembly)
  .settings(
    name := "scholarchain-spark",
    libraryDependencies ++= sparkProvided
  )

lazy val storage = (project in file("modules/storage"))
  .disablePlugins(AssemblyPlugin)
  .dependsOn(core)
  .settings(commonSettings)
  .settings(
    name := "scholarchain-storage",
    libraryDependencies += slf4j
  )

lazy val rag = (project in file("modules/rag"))
  .disablePlugins(AssemblyPlugin)
  .dependsOn(core, storage)
  .settings(commonSettings)
  .settings(
    name := "scholarchain-rag",
    libraryDependencies += slf4j
  )

lazy val services = (project in file("modules/services"))
  .dependsOn(core, rag, storage)
  .settings(commonSettings, assemblyCommon)
  .settings(
    name := "scholarchain-services",
    libraryDependencies ++= Seq(slf4j, logback),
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
        .map(_.withConfigurations(Some("test")))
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
      IO.write(marker, s"${java.time.Instant.now()} sbt check: tests passed\n")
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
    dockerLocalBuild := {
      val log     = streams.value.log
      val base    = (ThisBuild / baseDirectory).value
      val jar     = (services / assembly).value
      val context = base / "target" / "docker" / "services"
      IO.delete(context)
      IO.createDirectory(context)
      IO.copyFile(jar, context / "app.jar")
      IO.copyFile(base / "docker" / "services" / "Dockerfile", context / "Dockerfile")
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
  ";scalafmtCheckAll ;scalafmtSbtCheck ;verifyLedger ;Test/compile ;markTestRun"
)
addCommandAlias("packageJobs", ";hadoop/assembly ;sparkAnalytics/assembly")
addCommandAlias("dockerLocal", ";dockerLocalBuild")
