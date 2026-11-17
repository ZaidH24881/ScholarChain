package scholarchain.tests.adversarial

import java.nio.charset.{Charset, StandardCharsets}
import java.nio.file.{Files, Path as JPath}
import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.mapreduce.Job
import scholarchain.core.*
import scholarchain.core.config.{ConfigLoader, HadoopConfig}
import scholarchain.hadoop.*
import scholarchain.hadoop.jobs.JobSpec

/**
 * Fixtures for the cross-module adversarial tests. Module test helpers are not on this classpath,
 * so everything here is built from the modules' main classes only. Every fixture is written to a
 * fresh temporary directory, never into the repository.
 */
object Adv:
  val RunIdV: String = "run-a0e0a0e0a0e0a0e0a0e0a0e0a0e0a0e0"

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
        val f = Files.createTempFile("scholarchain-adv-config", ".conf")
        Files.writeString(f, hocon, StandardCharsets.UTF_8)
        f.toFile.deleteOnExit()
        Map(ConfigLoader.ConfigFileEnv -> f.toString)
    ConfigLoader.loadHadoop(env).fold(e => throw new IllegalStateException(e.toString), identity)

  def settings(h: HadoopConfig = hadoopConfig()): TaskSettings =
    TaskSettings(h, RunIdV, Snapshots, HadoopPipeline.snapshotTag(Snapshots), None)

  def tempDir(prefix: String): JPath = Files.createTempDirectory(s"scholarchain-adv-$prefix")

  def hpath(p: JPath): Path = new Path(p.toAbsolutePath.normalize().toUri.toString)

  def write(dir: JPath, name: String, text: String, cs: Charset = StandardCharsets.UTF_8): JPath =
    val f = dir.resolve(name)
    Files.write(f, text.getBytes(cs))
    f

  /**
   * Client-side completion poll interval for local test jobs, in milliseconds.
   * `Job.waitForCompletion` sleeps this long between status checks, and Hadoop's default of 5000 ms
   * made every local job wait about 5 s after it had already finished (work order 04, bottleneck
   * A). Hadoop ignores values below 1, so this is a small positive value. Test-only: it changes no
   * job output or production configuration.
   */
  val CompletionPollIntervalMs: Int = 50

  /** A LocalJobRunner configuration (`mapreduce.framework.name=local`) with its own scratch. */
  def localConf(extra: Map[String, String] = Map.empty): Configuration =
    val scratch = tempDir("scratch")
    val c       = new Configuration()
    c.setInt(Job.COMPLETION_POLL_INTERVAL_KEY, CompletionPollIntervalMs)
    c.set("mapreduce.framework.name", "local")
    c.set("fs.defaultFS", "file:///")
    c.set("hadoop.tmp.dir", scratch.resolve("hadoop-tmp").toAbsolutePath.toString)
    c.set("mapreduce.cluster.local.dir", scratch.resolve("mapred-local").toAbsolutePath.toString)
    c.set(
      "mapreduce.jobtracker.staging.root.dir",
      scratch.resolve("staging").toAbsolutePath.toString
    )
    extra.foreach((k, v) => c.set(k, v))
    c

  /**
   * A run built with the production factory `PipelineRun.resolve`. The label is the fixed run ID
   * [[RunIdV]], so the resolution is `RunIdSource.Given` and the run ID stays [[RunIdV]]. The build
   * identity is the running build's (`RunIdentity.current()`). No recorded inputs are passed: the
   * given-ID path does not derive the ID from them, and these suites do not inspect the manifest.
   */
  def pipelineRun(h: HadoopConfig = hadoopConfig(), inputRoot: Option[JPath] = None): PipelineRun =
    PipelineRun.resolve(
      RunIdV,
      Vector.empty,
      Snapshots,
      hpath(tempDir("out")),
      inputRoot.map(_.toAbsolutePath.normalize().toString),
      h,
      RunIdentity.current()
    )

  /** A run of single jobs through the real `PipelineSteps`. */
  final case class Steps(run: PipelineRun, steps: PipelineSteps, conf: Configuration):
    def lines(spec: JobSpec, dir: String): Vector[String] =
      OutputFiles.readLines(conf, run.dir(spec, dir))

    def records[A: upickle.default.Reader](spec: JobSpec, dir: String): Vector[A] =
      lines(spec, dir).map(Codec.decode[A](_, dir))

    def rejects(spec: JobSpec): Vector[RejectRecord] = records[RejectRecord](spec, Dirs.Rejects)

    /** Every record line below the run root, by directory relative to it. */
    def everything: Map[String, Vector[String]] = Adv.everything(run, conf)

  /** Every record line below the run root of `run`, sorted, by directory relative to the root. */
  def everything(run: PipelineRun, conf: Configuration): Map[String, Vector[String]] =
    val fs   = run.runRoot.getFileSystem(conf)
    val root = run.runRoot
    OutputFiles
      .recordDirs(fs, root)
      .map(d => root.toUri.relativize(d.toUri).getPath -> OutputFiles.readLines(conf, d).sorted)
      .toMap

  def steps(
      h: HadoopConfig = hadoopConfig(),
      dtd: Option[JPath] = None,
      extra: Map[String, String] = Map.empty,
      inputRoot: Option[JPath] = None
  ): Steps =
    val run  = pipelineRun(h, inputRoot)
    val conf = localConf(extra)
    Steps(run, PipelineSteps(conf, run, dtd.map(hpath)), conf)

  /** The standard counters of a job, for whole-report comparisons. */
  def scholarchainCounters(j: JobReport): Vector[CounterValue] =
    j.counters.filter(_.group.startsWith("scholarchain."))

  // ------------------------------------------------------------------------------------------
  // DBLP fixtures
  // ------------------------------------------------------------------------------------------

  /** A minimal DBLP DTD: character entities in the DBLP style, plus optional extra declarations. */
  def dtdText(extra: String = ""): String =
    s"""<!-- minimal DBLP DTD for adversarial tests -->
       |<!ENTITY % field "author|title|year|journal|booktitle|ee|url">
       |<!ELEMENT dblp (article|inproceedings)*>
       |<!ENTITY ouml   "&#246;" >
       |<!ENTITY uuml   "&#252;" >
       |<!ENTITY eacute "&#233;" >
       |<!ENTITY auml   "&#228;" >
       |$extra
       |""".stripMargin

  def writeDtd(dir: JPath, extra: String = ""): JPath =
    write(dir, "dblp.dtd", dtdText(extra), StandardCharsets.ISO_8859_1)

  /** A DBLP document: XML declaration, DOCTYPE, and the given body inside `<dblp>`. */
  def dblpDoc(
      body: String,
      encoding: String = "UTF-8",
      doctype: String = "<!DOCTYPE dblp SYSTEM \"dblp.dtd\">"
  ): String =
    s"""<?xml version="1.0" encoding="$encoding"?>
       |$doctype
       |<dblp>
       |$body
       |</dblp>
       |""".stripMargin

  def article(
      key: String,
      title: String,
      authors: Seq[String] = Seq("Ada Lovelace"),
      year: Option[String] = Some("2020"),
      extra: String = "",
      tpe: String = "article"
  ): String =
    val as = authors.map(a => s"<author>$a</author>").mkString
    val y  = year.fold("")(v => s"<year>$v</year>")
    s"""<$tpe mdate="2026-01-01" key="$key">$as<title>$title</title>$y<journal>J. Adv.</journal>$extra</$tpe>"""

  def works(s: Steps, spec: JobSpec): Vector[WorkRecord] = s.records[WorkRecord](spec, Dirs.Works)

  // ------------------------------------------------------------------------------------------
  // Work fixtures built with the production builders
  // ------------------------------------------------------------------------------------------

  /** A validated Crossref-style work built by the production `RecordBuilders`. */
  def crossrefWork(
      doi: String,
      title: String,
      authors: Seq[String],
      year: Option[Int] = Some(2021),
      s: TaskSettings = settings()
  ): WorkRecord =
    val b = scholarchain.hadoop.normalize.RecordBuilders(s)
    b.work(
      SourceType.Crossref,
      doi,
      title,
      year,
      None,
      Some(doi),
      None,
      authors.toVector.map(n =>
        scholarchain.hadoop.normalize
          .AuthorInput(n, b.normalizedName(n), Vector.empty, Vector.empty)
      ),
      None
    ).fold(f => throw new IllegalStateException(f.toString), identity)

  def writeWorks(dir: JPath, name: String, ws: Seq[WorkRecord]): JPath =
    write(dir, name, ws.map(Codec.encode(_)).mkString("", "\n", "\n"))

  /** All `C(n, 2)`. */
  def pairs(n: Long): Long = if n < 2 then 0L else n * (n - 1) / 2
