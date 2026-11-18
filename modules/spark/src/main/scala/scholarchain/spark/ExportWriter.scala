package scholarchain.spark

import java.security.MessageDigest
import org.apache.hadoop.fs.Path
import org.apache.parquet.hadoop.ParquetFileReader
import org.apache.parquet.hadoop.util.HadoopInputFile
import org.apache.spark.sql.{DataFrame, SaveMode, SparkSession, functions as F}
import scholarchain.core.{FileFormat, StableHash, TableContentHash}

/**
 * Writer of the export tables of job 11, below `<runRoot>/export/` (the export root that load
 * manifest paths are relative to).
 *
 * Layout and determinism are those of [[TableWriter]]: `repartition(outputPartitions, <partition
 * columns>, <first sort key>)`, `sortWithinPartitions(<partition columns>, <sort keys>)`,
 * Hive-style `partitionBy`, and error if the path exists. Export sort keys are unique keys of their
 * table, so every row has one position: equal logical content gives the same rows in the same files
 * and order on every run. The file bytes are not guaranteed to be equal across JVM processes
 * (Parquet footer metadata is not byte-stable; review M1), so each table carries two hashes:
 *
 *   - the '''file content hash''' (`TableContentHash` over the data files' bytes), which identifies
 *     these exact files, for example to check a copy; process-specific for Parquet;
 *   - the '''logical content hash''' ([[LogicalHash]], core `logical-table-v1`) of the table's
 *     rows, which does not depend on file format, file layout, partitioning, or row order and is
 *     the cross-run reproducibility check. For Parquet tables the row is the core record (the
 *     written table read back, Hive partition columns excluded); for Neptune CSV tables it is the
 *     object from each CSV header name to the typed column value the cell is written from (null for
 *     an empty cell). It costs one aggregation job per table.
 *
 * File statistics are computed on the driver from the written files, without a Spark job: every
 * data file (`part-*`; markers and checksum files are skipped) is streamed once to compute its
 * `StableHash.contentHash`, Parquet row counts come from the file footers, and CSV row counts are
 * the file's line count minus its header line (sanitized text has no line breaks). Streaming every
 * byte through the driver is bounded by the export size; it is the input-hashing carry-over of work
 * order 02 for EMR.
 */
final class ExportWriter(spark: SparkSession, val exportRoot: String, outputPartitions: Int):
  import ExportWriter.*

  private def conf = spark.sparkContext.hadoopConfiguration

  private def shaped(df: DataFrame, sortBy: Seq[String], partitionBy: Seq[String]): DataFrame =
    require(sortBy.nonEmpty, "an export table needs at least one sort key")
    df.repartition(outputPartitions, (partitionBy ++ sortBy.take(1)).map(F.col)*)
      .sortWithinPartitions((partitionBy ++ sortBy).map(F.col)*)

  /** Write a Parquet table at `<exportRoot>/<path>`; the frame is read back lazily. */
  def parquet(
      name: String,
      path: String,
      df: DataFrame,
      sortBy: Seq[String],
      partitionBy: Seq[String] = Nil
  ): Exported =
    val target = s"$exportRoot/$path"
    val w      = shaped(df, sortBy, partitionBy).write.mode(SaveMode.ErrorIfExists)
    (if partitionBy.isEmpty then w else w.partitionBy(partitionBy*)).parquet(target)
    val files = stats(target, FileFormat.Parquet)
    val back  = TableWriter.readBack(spark, target, df.schema, partitionBy)
    Exported(
      name,
      s"$path/",
      FileFormat.Parquet,
      partitionBy.toVector,
      files,
      LogicalHash.compute(back, exclude = partitionBy),
      Some(target),
      Some(df.schema)
    )

  /**
   * Write the loader-ready JSON Lines copy of a written Parquet table at `<exportRoot>/<path>`.
   *
   * '''Rows.''' The Parquet table read back ([[frame]]), so the lines hold exactly the rows of
   * `source`; the Hive partition columns of `source` (for example `windowName`) are partition
   * directories here too and never JSON fields, so each line has exactly the core record's fields.
   * Layout: the same `repartition` and `sortWithinPartitions` as the Parquet table (by partition
   * columns and `sortBy`), so a run's file set and line order are deterministic.
   *
   * '''Writer options''' ([[JsonOptions]]), checked against the core codec (`JsonSupport`, every
   * field present, `None` as `null`, unknown keys rejected):
   *   - `ignoreNullFields=false`: a null column (a core `None`, also inside structs such as
   *     `provenance.contentHash`) is written as an explicit `null`; Spark's default would omit it,
   *     and core decoding requires every field;
   *   - `compression=none`: plain `.json` files, so a JVM loader reads them without a codec;
   *   - `lineSep=\n`: one record per line, every line ends in `\n` (the row count is the line
   *     count);
   *   - default UTF-8 encoding; structs (`window`, `provenance`, `bridge`) are JSON objects with
   *     the core field names; arrays are JSON arrays; `map<string,string>` is a JSON object; enums
   *     are their wire strings (the columns are already strings); integers are JSON integers and
   *     doubles are Jackson's `Double.toString` form, which parses back to the same double.
   *
   * The logical content hash is `source`'s: the same rows, and `logical-table-v1` does not depend
   * on the file format, so it is not computed a second time.
   */
  def jsonLines(name: String, path: String, source: Exported, sortBy: Seq[String]): Exported =
    val target      = s"$exportRoot/$path"
    val partitionBy = source.partitionColumns
    val w           = shaped(frame(source), sortBy, partitionBy).write
      .mode(SaveMode.ErrorIfExists)
      .options(JsonOptions)
    (if partitionBy.isEmpty then w else w.partitionBy(partitionBy*)).json(target)
    Exported(
      name,
      s"$path/",
      FileFormat.JsonLines,
      partitionBy,
      stats(target, FileFormat.JsonLines),
      source.logicalContentHash,
      None,
      None
    )

  /**
   * The first `n` lines of a JSON Lines table, in file path order (bounded driver read: at most `n`
   * lines are kept).
   */
  def sampleLines(e: Exported, n: Int): Vector[String] =
    val dir = new Path(s"$exportRoot/${e.path}")
    val fs  = dir.getFileSystem(conf)
    val b   = Vector.newBuilder[String]
    var got = 0
    // Driver-local read loop over at most `n` lines; no shared state.
    e.files.iterator.takeWhile(_ => got < n).foreach { f =>
      val in = new java.io.BufferedReader(
        new java.io.InputStreamReader(
          fs.open(new Path(dir, f.path)),
          java.nio.charset.StandardCharsets.UTF_8
        )
      )
      try
        var line = in.readLine()
        while line != null && got < n do
          b += line
          got += 1
          line = in.readLine()
      finally in.close()
    }
    b.result()

  /**
   * Write a Neptune openCypher CSV table at `<exportRoot>/<path>`: one header line per file with
   * the given `header` names (positional over the frame's columns), RFC 4180 quoting (`"` doubled).
   */
  def neptuneCsv(
      name: String,
      path: String,
      df: DataFrame,
      sortBy: Seq[String],
      header: Seq[String]
  ): Exported =
    require(header.size == df.columns.length, s"$name: header and columns differ in number")
    val target = s"$exportRoot/$path"
    shaped(df, sortBy, Nil)
      .toDF(header*)
      .write
      .mode(SaveMode.ErrorIfExists)
      .option("header", "true")
      .option("quote", "\"")
      .option("escape", "\"")
      .option("nullValue", "")
      .option("emptyValue", "\"\"")
      .csv(target)
    val files = stats(target, FileFormat.CsvNeptuneOpenCypher)
    // The Neptune row: each header name mapped to the typed value its cell is written from.
    val logical = LogicalHash.compute(df, keys = df.columns.toSeq.zip(header).toMap)
    Exported(
      name,
      s"$path/",
      FileFormat.CsvNeptuneOpenCypher,
      Vector.empty,
      files,
      logical,
      None,
      None
    )

  /** Data files below `dir`, each with its content hash, bytes, and rows, sorted by path. */
  def stats(dir: String, format: FileFormat): Vector[FileStat] =
    val p  = new Path(dir)
    val fs = p.getFileSystem(conf)
    val it = fs.listFiles(p, true)
    val b  = Vector.newBuilder[FileStat]
    // Driver-local listing loop; no shared state.
    while it.hasNext do
      val st = it.next()
      if st.getPath.getName.startsWith("part-") then
        val (bytes, hash, lines) = digest(st.getPath)
        val rows                 = format match
          case FileFormat.Parquet =>
            val reader = ParquetFileReader.open(HadoopInputFile.fromPath(st.getPath, conf))
            try reader.getRecordCount
            finally reader.close()
          case FileFormat.JsonLines => lines // one record per line, each ending in `\n`
          case _ => math.max(0L, lines - 1L) // minus the CSV header line
        val rel = st.getPath.toUri.getPath.stripPrefix(fs.makeQualified(p).toUri.getPath)
        b += FileStat(rel.stripPrefix("/"), bytes, hash, rows)
    b.result().sortBy(_.path)

  /** `(bytes, StableHash.contentHash(bytes), newline count)` of one file, streamed. */
  private def digest(path: Path): (Long, String, Long) =
    val md     = MessageDigest.getInstance("SHA-256")
    val in     = path.getFileSystem(conf).open(path)
    val buffer = new Array[Byte](1 << 16)
    var total  = 0L
    var lines  = 0L
    try
      // Driver-local streaming loop; no shared state.
      var n = in.read(buffer)
      while n >= 0 do
        if n > 0 then
          md.update(buffer, 0, n)
          total += n
          var i = 0
          while i < n do
            if buffer(i) == '\n'.toByte then lines += 1
            i += 1
        n = in.read(buffer)
    finally in.close()
    (total, StableHash.ContentHashPrefix + md.digest().map(b => f"${b & 0xff}%02x").mkString, lines)

  /** The frame of a written Parquet export table (read with its schema; it may have no files). */
  def frame(e: Exported): DataFrame =
    TableWriter.readBack(
      spark,
      e.location.getOrElse(throw new IllegalArgumentException(e.name)),
      e.schema.getOrElse(throw new IllegalArgumentException(e.name)),
      e.partitionColumns
    )

object ExportWriter:

  /** Spark JSON writer options of the loader-ready JSON Lines tables (see [[jsonLines]]). */
  val JsonOptions: Map[String, String] = Map(
    "ignoreNullFields" -> "false",
    "compression"      -> "none",
    "lineSep"          -> "\n"
  )

  /** One data file: path relative to its table directory, bytes, content hash, rows. */
  final case class FileStat(path: String, bytes: Long, contentHash: String, rows: Long)

  /**
   * One exported table.
   *
   * @param path
   *   prefix relative to the export root, with a trailing `/`
   * @param logicalContentHash
   *   core `logical-table-v1` hash of the table's rows ([[LogicalHash]])
   * @param location
   *   the absolute location of a Parquet table (for reading it back)
   */
  final case class Exported(
      name: String,
      path: String,
      format: FileFormat,
      partitionColumns: Vector[String],
      files: Vector[FileStat],
      logicalContentHash: String,
      location: Option[String],
      schema: Option[org.apache.spark.sql.types.StructType]
  ):
    def rows: Long                 = files.map(_.rows).sum
    def fileCount: Int             = files.size
    def logicalHashVersion: String = LogicalHash.Version

    /** Byte-level `TableContentHash` of the data files (process-specific for Parquet). */
    def fileContentHash: String = TableContentHash.compute(files.map(_.contentHash))
