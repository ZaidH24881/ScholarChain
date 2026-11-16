package scholarchain.hadoop

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path as JPath}
import scholarchain.core.*
import scholarchain.core.config.{ConfigLoader, HadoopConfig}

/** Shared fixtures for the Hadoop module's tests. */
object TestSupport:
  val RunIdV: String = "run-0123456789abcdef0123456789abcdef"

  lazy val repoRoot: JPath = LocalRepo.root()

  val Snapshots: Map[SourceType, String] = Map(
    SourceType.Dblp     -> "2026-11-01",
    SourceType.OpenAlex -> "2026-11-12",
    SourceType.Orcid    -> "2026-10-13",
    SourceType.Crossref -> "2026-11-12"
  )

  /** `ConfigLoader.loadHadoop` with the packaged defaults and optional HOCON overrides. */
  def hadoopConfig(hocon: String = ""): HadoopConfig =
    val env =
      if hocon.isEmpty then Map.empty[String, String]
      else
        val f = Files.createTempFile("scholarchain-hadoop-test", ".conf")
        Files.writeString(f, hocon, StandardCharsets.UTF_8)
        f.toFile.deleteOnExit()
        Map(ConfigLoader.ConfigFileEnv -> f.toString)
    ConfigLoader.loadHadoop(env).fold(e => throw new IllegalStateException(e.toString), identity)

  def settings(h: HadoopConfig = hadoopConfig()): TaskSettings =
    TaskSettings(
      h,
      RunIdV,
      Snapshots,
      HadoopPipeline.snapshotTag(Snapshots),
      Some(repoRoot.toString)
    )

  /** A fixed build identity for tests that do not depend on the running build. */
  val TestIdentity: RunIdentity = RunIdentity(
    PipelineVersions.CodeVersion,
    BuildIdentity("0123456789abcdef0123456789abcdef01234567", false),
    PipelineVersions.Components
  )

  /** A run with the given run ID [[RunIdV]] (`RunIdSource.Given`) and [[TestIdentity]]. */
  def givenRun(
      outputRoot: org.apache.hadoop.fs.Path,
      inputRoot: Option[String],
      h: HadoopConfig
  ): PipelineRun =
    PipelineRun.resolve(RunIdV, Nil, Snapshots, outputRoot, inputRoot, h, TestIdentity)

  def sample(rel: String): JPath = repoRoot.resolve("datasets/samples").resolve(rel)

  def sampleBytes(rel: String): Array[Byte] = Files.readAllBytes(sample(rel))

  def sampleLines(rel: String): Vector[String] =
    new String(sampleBytes(rel), StandardCharsets.UTF_8).linesIterator
      .filter(_.trim.nonEmpty)
      .toVector

  def raw(text: String, offset: Long = 0L, path: String = "test/input.jsonl"): RawInput =
    RawInput.utf8(path, Some(offset), text)

  def validOrThrow[A](a: A)(using v: Validator[A]): A =
    Validation.validate(a).fold(e => throw new AssertionError(e.mkString("\n")), identity)

  def tempDir(prefix: String): JPath = Files.createTempDirectory(prefix)
