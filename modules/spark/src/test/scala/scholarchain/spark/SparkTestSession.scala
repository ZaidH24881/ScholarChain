package scholarchain.spark

import java.nio.file.{Files, Path as JPath}
import java.util.concurrent.TimeUnit
import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.sql.types.StructType
import scala.concurrent.duration.Duration
import scala.jdk.CollectionConverters.*

/**
 * One local Spark session for the test JVM, shared by every suite (`local[2]`, two shuffle
 * partitions, no UI). Suites never stop it; sbt ends the forked JVM after the run.
 */
object SharedSpark:
  lazy val session: SparkSession =
    val s = SparkSession
      .builder()
      .master("local[2]")
      .appName("scholarchain-spark-tests")
      .config("spark.ui.enabled", "false")
      .config("spark.sql.shuffle.partitions", "2")
      .config("spark.default.parallelism", "2")
      .config("spark.sql.sources.partitionColumnTypeInference.enabled", "false")
      // Test data is tiny and every query is new: compiling whole-stage code costs more than it
      // saves. Results are the same with or without code generation.
      .config("spark.sql.codegen.wholeStage", "false")
      // Adaptive re-planning only pays off on large shuffles (the fixture run spec disables it too).
      .config("spark.sql.adaptive.enabled", "false")
      .getOrCreate()
    s.sparkContext.setCheckpointDir(Files.createTempDirectory("sc-spark-ckpt").toString)
    s

/**
 * Base for every Spark suite: the shared session and small DataFrame helpers.
 *
 * Timeouts. munit's default per-test timeout is 30 s. The full `sbt check` runs other projects'
 * forked test JVMs at the same time, so a Spark test that takes a few seconds alone can take many
 * times longer there (Phase 6 repair 01: a 30 s timeout hit under `sbt check`). Spark suites
 * therefore use [[SparkTestSession.TestTimeout]] (120 s). Expensive shared work never runs inside a
 * test body: the session is started in `beforeAll`, which munit does not time, and suites with an
 * expensive fixture (for example `PipelineSuite`) build it in their own `beforeAll`.
 */
trait SparkTestSession extends munit.FunSuite:
  def spark: SparkSession = SharedSpark.session

  override def munitTimeout: Duration = SparkTestSession.TestTimeout

  override def beforeAll(): Unit =
    super.beforeAll()
    val _ = spark // start the shared session outside every test's timeout

  def df(schema: StructType, rows: Seq[Seq[Any]]): DataFrame =
    spark.createDataFrame(rows.map(r => Row.fromSeq(r)).asJava, schema)

  def tempDir(prefix: String): JPath = Files.createTempDirectory(prefix)

  /** Rows of `frame` (selected columns) as sorted string tuples, for order-free comparison. */
  def rowsOf(frame: DataFrame, cols: String*): Vector[Vector[String]] =
    frame
      .select(cols.map(org.apache.spark.sql.functions.col)*)
      .collect()
      .toVector
      .map(r => (0 until r.length).toVector.map(i => show(r.get(i))))
      .sortBy(_.mkString("\u0000"))

  def show(v: Any): String = v match
    case s: scala.collection.Seq[?] => s.map(show).mkString("[", ",", "]")
    case r: Row => (0 until r.length).map(i => show(r.get(i))).mkString("{", ",", "}")
    case other  => String.valueOf(other)

object SparkTestSession:

  /** Per-test timeout for Spark suites: 4x munit's 30 s default, for a loaded machine. */
  val TestTimeout: Duration = Duration(120, TimeUnit.SECONDS)
