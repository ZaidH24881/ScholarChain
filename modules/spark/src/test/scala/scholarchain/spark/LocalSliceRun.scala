package scholarchain.spark

import java.nio.file.{Files, Path as JPath}
import org.apache.spark.sql.SparkSession

/**
 * Local run of the Spark graph job on `local[*]` from a run spec (or a written run manifest).
 *
 * {{{
 *   sbt "sparkAnalytics/Test/runMain scholarchain.spark.LocalSliceRun modules/spark/src/test/resources/local-slice-spec.json"
 * }}}
 *
 * Relative paths in the spec (and the spec path itself) are resolved against the repository root
 * (the directory holding `build.sbt` and `CLAUDE.md`), so the committed spec names the slice inputs
 * under `target/` without machine-specific paths. Outputs go where the spec says (the committed
 * spec uses `target/spark-graph/`). Prints the run ID, the output directory, and the run summary.
 */
object LocalSliceRun:

  def repoRoot(start: JPath = JPath.of(sys.props("user.dir")).toAbsolutePath): JPath =
    Iterator
      .iterate(start.normalize())(_.getParent)
      .takeWhile(_ != null)
      .find(d =>
        Files.isRegularFile(d.resolve("build.sbt")) && Files.isRegularFile(d.resolve("CLAUDE.md"))
      )
      .getOrElse(throw new IllegalStateException(s"no repository root above $start"))

  private def resolve(root: JPath, p: String): String =
    if p.contains("://") || p.startsWith("file:") || JPath.of(p).isAbsolute then p
    else root.resolve(p).normalize().toString

  /** One exported table of two runs: logical and file content hashes (`None`: not in that run). */
  final case class TableComparison(
      name: String,
      format: String,
      logicalA: Option[String],
      logicalB: Option[String],
      fileA: Option[String],
      fileB: Option[String]
  ):
    def logicalMatch: Boolean = logicalA.isDefined && logicalA == logicalB
    def fileMatch: Boolean    = fileA.isDefined && fileA == fileB

  /**
   * Compare the exported tables of two runs (from each run's summary) by their logical content hash
   * (`logical-table-v1`, the reproducibility check) and, for information, by their byte-level file
   * content hash (process-specific for Parquet). One entry per table name of either run.
   */
  def compareExports(a: ujson.Value, b: ujson.Value): Vector[TableComparison] =
    def tables(s: ujson.Value) = s("export")("tables").arr.map(t => t("name").str -> t).toMap
    val (ta, tb)               = (tables(a), tables(b))
    def field(m: Map[String, ujson.Value], n: String, f: String): Option[String] =
      m.get(n).flatMap(_.obj.get(f)).map(_.str)
    (ta.keySet ++ tb.keySet).toVector.sorted.map { n =>
      TableComparison(
        n,
        field(ta, n, "format").orElse(field(tb, n, "format")).getOrElse("?"),
        field(ta, n, "logicalContentHash"),
        field(tb, n, "logicalContentHash"),
        field(ta, n, "fileContentHash"),
        field(tb, n, "fileContentHash")
      )
    }

  /**
   * {{{
   *   LocalSliceRun <spec-or-manifest.json> [--output-root <dir>] [--compare-to <run root>]
   * }}}
   * `--output-root` replaces the spec's output root (and puts checkpoints below it), which leaves
   * the run ID unchanged (paths are not run parameters), so a manifest can be re-run next to the
   * first run. `--compare-to` compares every exported table's logical content hash (and, for
   * information, its file content hash) with another run's and writes the result to
   * `_reproducibility.json` in the new run directory.
   */
  def main(args: Array[String]): Unit =
    val usage =
      "usage: LocalSliceRun <spec-or-manifest.json (relative to the repository root)> " +
        "[--output-root <dir>] [--compare-to <run root>]"
    require(args.nonEmpty && args.length % 2 == 1, usage)
    val options = args.drop(1).grouped(2).map(a => a(0) -> a(1)).toMap
    require(options.keySet.subsetOf(Set("--output-root", "--compare-to")), usage)
    val root  = repoRoot()
    val spark = SparkSession
      .builder()
      .master("local[*]")
      .appName("scholarchain-spark-graph-local")
      .config("spark.ui.enabled", "false")
      .getOrCreate()
    try
      val (raw, expected) = SparkGraphJob.loadSpec(spark, resolve(root, args(0)))
      val outputRoot      = options.get("--output-root").fold(raw.outputRoot)(identity)
      val checkpointDir   =
        options.get("--output-root").fold(raw.checkpointDir)(o => s"${o.stripSuffix("/")}/_ckpt")
      val spec = raw.copy(
        hadoopRunRoot = resolve(root, raw.hadoopRunRoot),
        decisionRoot = resolve(root, raw.decisionRoot),
        outputRoot = resolve(root, outputRoot),
        checkpointDir = resolve(root, checkpointDir)
      )
      val out =
        try SparkGraphJob.run(spark, spec, expected)
        catch
          case scala.util.control.NonFatal(e) =>
            // Spark stack traces are long; show where in this module the failure surfaced.
            System.err.println(s"SPARK_GRAPH_FAILED ${e.getClass.getName}: ${e.getMessage}")
            e.getStackTrace
              .filter(_.getClassName.startsWith("scholarchain."))
              .foreach(f => System.err.println(s"SPARK_GRAPH_FAILED_AT $f"))
            throw e
      println(s"SPARK_GRAPH_RUN runId=${out.runId}")
      println(s"SPARK_GRAPH_OUTPUT ${out.runRoot}")
      println(ujson.write(out.summary, indent = 2))
      options.get("--compare-to").foreach { other =>
        val otherRoot    = resolve(root, other)
        val otherSummary = ujson.read(
          RunResolution.readText(
            s"$otherRoot/_run-summary.json",
            spark.sparkContext.hadoopConfiguration
          )
        )
        val cmp                    = compareExports(otherSummary, out.summary)
        def opt(s: Option[String]) = s.fold(ujson.Null: ujson.Value)(ujson.Str(_))
        val result                 = ujson.Obj(
          "runA"               -> otherRoot,
          "runB"               -> out.runRoot,
          "runIdA"             -> otherSummary("runId").str,
          "runIdB"             -> out.runId,
          "logicalHashVersion" -> LogicalHash.Version,
          "tables"             -> cmp.size,
          "logicalMatches"     -> cmp.count(_.logicalMatch),
          "logicalMismatches"  -> cmp.count(!_.logicalMatch),
          "fileHashMatches"    -> cmp.count(_.fileMatch),
          "fileHashMismatches" -> cmp.count(!_.fileMatch),
          "comparison"         -> ujson.Arr.from(cmp.map { c =>
            ujson.Obj(
              "name"         -> c.name,
              "format"       -> c.format,
              "logicalA"     -> opt(c.logicalA),
              "logicalB"     -> opt(c.logicalB),
              "logicalMatch" -> c.logicalMatch,
              "fileA"        -> opt(c.fileA),
              "fileB"        -> opt(c.fileB),
              "fileMatch"    -> c.fileMatch
            )
          })
        )
        new TableWriter(spark, out.runRoot, 1)
          .writeText("_reproducibility.json", ujson.write(result, indent = 2))
        println(
          s"SPARK_GRAPH_COMPARE tables=${cmp.size} logicalMatches=${cmp.count(_.logicalMatch)} " +
            s"fileHashMatches=${cmp.count(_.fileMatch)}"
        )
        cmp.foreach { c =>
          println(
            s"SPARK_GRAPH_COMPARE_TABLE ${c.name} ${c.format} logical=" +
              s"${if c.logicalMatch then "MATCH" else "DIFFER"} file=" +
              s"${if c.fileMatch then "MATCH" else "DIFFER"} " +
              s"${c.logicalA.getOrElse("missing")} ${c.logicalB.getOrElse("missing")}"
          )
        }
      }
    finally spark.stop()
