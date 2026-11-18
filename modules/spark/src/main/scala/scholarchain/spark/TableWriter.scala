package scholarchain.spark

import java.nio.charset.StandardCharsets
import org.apache.hadoop.fs.Path
import org.apache.parquet.hadoop.ParquetFileReader
import org.apache.parquet.hadoop.util.HadoopInputFile
import org.apache.spark.sql.{DataFrame, SaveMode, SparkSession, functions as F}
import org.apache.spark.sql.types.StructType

/**
 * The one writer for every table of a run (work order 04 extends it with export layouts and load
 * manifests). A table is written as Parquet to `<runRoot>/<name>`:
 *
 *   - `repartition(outputPartitions, <partition columns>, <first sort key>)` then
 *     `sortWithinPartitions(<partition columns>, <sort keys>)`, so the same logical table and the
 *     same `outputPartitions` give the same rows in the same files on every run (a hash repartition
 *     with an explicit count is not coalesced by adaptive execution);
 *   - `partitionBy(<partition columns>)` when given (for example `windowName`);
 *   - error if the path exists (the job refuses to start when its run directory exists, and never
 *     deletes run output; review m6). Text files are created without overwrite as well.
 *
 * After writing, the table is read back from Parquet; the returned frame is what later jobs use,
 * which cuts the lineage at every table boundary. Row and file counts come from the written files
 * (row counts from the Parquet footers, so counting costs no Spark job).
 */
final class TableWriter(spark: SparkSession, runRoot: String, outputPartitions: Int):
  import TableWriter.Written

  def path(name: String): String = s"$runRoot/$name"

  def write(
      name: String,
      df: DataFrame,
      sortBy: Seq[String],
      partitionBy: Seq[String] = Nil
  ): Written =
    require(sortBy.nonEmpty, s"table $name needs at least one sort key")
    val target  = path(name)
    val hashKey = (partitionBy ++ sortBy.take(1)).map(F.col)
    val shaped  = df
      .repartition(outputPartitions, hashKey*)
      .sortWithinPartitions((partitionBy ++ sortBy).map(F.col)*)
    val writer = shaped.write.mode(SaveMode.ErrorIfExists)
    (if partitionBy.isEmpty then writer else writer.partitionBy(partitionBy*)).parquet(target)
    // Read back with the written schema: an empty partitioned table has no data file to infer a
    // schema from. The partition columns come last, as Spark's partition discovery returns them.
    val frame         = TableWriter.readBack(spark, target, df.schema, partitionBy)
    val (files, rows) = dataFiles(target)
    Written(name, target, rows, files, frame)

  /**
   * Number of Parquet data files below `dir` (recursive) and their total row count, read from the
   * file footers on the driver (no Spark job).
   */
  def dataFiles(dir: String): (Int, Long) =
    val conf = spark.sparkContext.hadoopConfiguration
    val p    = new Path(dir)
    val it   = p.getFileSystem(conf).listFiles(p, true)
    var n    = 0
    var rows = 0L
    // Driver-local counters over a directory listing.
    while it.hasNext do
      val f = it.next().getPath
      if f.getName.endsWith(".parquet") then
        n += 1
        val reader = ParquetFileReader.open(HadoopInputFile.fromPath(f, conf))
        try rows += reader.getRecordCount
        finally reader.close()
    (n, rows)

  /**
   * Write a small UTF-8 text file (manifest or summary) at `<runRoot>/<name>`; fails when the file
   * exists (nothing is replaced).
   */
  def writeText(name: String, text: String): String =
    val p   = new Path(path(name))
    val fs  = p.getFileSystem(spark.sparkContext.hadoopConfiguration)
    val out = fs.create(p, false)
    try out.write(text.getBytes(StandardCharsets.UTF_8))
    finally out.close()
    p.toString

object TableWriter:

  /** A written Parquet table read with its schema (partition columns moved last). */
  def readBack(
      spark: SparkSession,
      path: String,
      schema: StructType,
      partitionBy: Seq[String]
  ): DataFrame =
    val data  = schema.fields.filterNot(f => partitionBy.contains(f.name))
    val parts = partitionBy.flatMap(p => schema.fields.find(_.name == p))
    spark.read.schema(StructType(data ++ parts)).parquet(path)

  /** A written table: its name, path, row and Parquet file counts, and the frame read back. */
  final case class Written(name: String, path: String, rows: Long, files: Int, frame: DataFrame)
