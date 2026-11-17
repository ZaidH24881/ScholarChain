package scholarchain.hadoop

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path as JPath}
import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.mapreduce.Job
import scala.jdk.CollectionConverters.*
import scholarchain.core.SourceType

/** The repository checkout and its committed dataset samples, for local runs and tests. */
object LocalRepo:

  /**
   * Walk up from the working directory to the directory that holds `build.sbt` and the manifest.
   */
  def root(start: JPath = JPath.of(sys.props("user.dir")).toAbsolutePath): JPath =
    Iterator
      .iterate(start.normalize())(_.getParent)
      .takeWhile(_ != null)
      .find(d =>
        Files.isRegularFile(d.resolve("build.sbt")) && Files.isRegularFile(
          d.resolve("datasets/dataset-manifest.yaml")
        )
      )
      .getOrElse(throw new IllegalStateException(s"no repository root above $start"))

  def samples(root: JPath): JPath = root.resolve("datasets/samples")

  private def files(dir: JPath, suffix: String): Vector[JPath] =
    if !Files.isDirectory(dir) then Vector.empty
    else
      val s = Files.list(dir)
      try
        s.iterator()
          .asScala
          .filter(p => Files.isRegularFile(p) && p.getFileName.toString.endsWith(suffix))
          .toVector
          .sortBy(_.getFileName.toString)
      finally s.close()

  def hpath(p: JPath): Path = new Path(p.toAbsolutePath.normalize().toUri.toString)

  /** Every committed sample as pipeline input. */
  def sampleInputs(root: JPath): PipelineInputs =
    val s = samples(root)
    PipelineInputs(
      files(s.resolve("dblp"), ".xml").map(hpath),
      hpath(
        files(s.resolve("dblp"), ".dtd").headOption
          .getOrElse(throw new IllegalStateException("no DBLP DTD sample"))
      ),
      Vector(s.resolve("openalex/works.jsonl")).filter(Files.isRegularFile(_)).map(hpath),
      Vector(s.resolve("openalex/authors.jsonl")).filter(Files.isRegularFile(_)).map(hpath),
      Vector(s.resolve("crossref/works.jsonl")).filter(Files.isRegularFile(_)).map(hpath),
      files(s.resolve("orcid"), ".xml").map(hpath)
    )

  /**
   * Dataset snapshot per source from `datasets/dataset-manifest.yaml`: the dataset's
   * `snapshot_date`, or, when that is `unknown` (API-only datasets), the first sample
   * `retrieved_on` date of that dataset.
   */
  def manifestSnapshots(root: JPath): Map[SourceType, String] =
    val lines = Files
      .readAllLines(root.resolve("datasets/dataset-manifest.yaml"), StandardCharsets.UTF_8)
      .asScala
      .toVector
    val Key   = "^  ([a-z_]+):\\s*$".r
    val Snap  = "^\\s+snapshot_date:\\s*\"([^\"]+)\"\\s*$".r
    val Retr  = "^\\s+retrieved_on:\\s*\"([^\"]+)\"\\s*$".r
    val start = lines.indexWhere(_ == "datasets:")
    val end   =
      lines.indexWhere(l => l.nonEmpty && !l.startsWith(" ") && !l.startsWith("#"), start + 1)
    val section = lines.slice(start + 1, if end < 0 then lines.size else end)
    val blocks  = section.zipWithIndex.collect { case (Key(k), i) => (k, i) }
    val bounds  = blocks.zip(blocks.drop(1).map(_._2) :+ section.size)
    val byKey   = bounds.map { case ((k, from), to) =>
      val body = section.slice(from + 1, to)
      val snap = body.collectFirst { case Snap(d) => d }.filter(_ != "unknown")
      val retr = body.collectFirst { case Retr(d) => d }
      k -> snap.orElse(retr)
    }.toMap
    val sources = Map(
      "dblp"     -> SourceType.Dblp,
      "openalex" -> SourceType.OpenAlex,
      "orcid"    -> SourceType.Orcid,
      "crossref" -> SourceType.Crossref
    )
    sources.map { (k, s) =>
      s -> byKey
        .get(k)
        .flatten
        .getOrElse(throw new IllegalStateException(s"manifest has no snapshot date for '$k'"))
    }

  /**
   * Client completion poll interval, in milliseconds, for local test jobs.
   *
   * `Job.waitForCompletion` sleeps `mapreduce.client.completion.pollinterval` between status
   * checks, and Hadoop's default is 5000 ms. A LocalJobRunner job over the committed samples
   * finishes in well under a second, so with the default every test job waits about 5 s for nothing
   * (phase 5 work order 04, proposal P1a). Hadoop ignores values below 1. This is a client-side
   * wait only: it changes no job input, output, counter, or task behavior, and it is set in test
   * configuration only, never in production or EMR configuration.
   */
  val CompletionPollIntervalMs: Int = 50

  /** A LocalJobRunner configuration whose scratch space is `scratch`. */
  def localConf(scratch: JPath): Configuration =
    val c = new Configuration()
    c.setInt(Job.COMPLETION_POLL_INTERVAL_KEY, CompletionPollIntervalMs)
    c.set("mapreduce.framework.name", "local")
    c.set("fs.defaultFS", "file:///")
    c.set("hadoop.tmp.dir", scratch.resolve("hadoop-tmp").toAbsolutePath.toString)
    c.set("mapreduce.cluster.local.dir", scratch.resolve("mapred-local").toAbsolutePath.toString)
    c.set(
      "mapreduce.jobtracker.staging.root.dir",
      scratch.resolve("staging").toAbsolutePath.toString
    )
    c
