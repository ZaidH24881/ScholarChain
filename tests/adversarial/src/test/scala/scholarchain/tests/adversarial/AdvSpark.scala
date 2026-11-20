package scholarchain.tests.adversarial

import java.nio.file.Files
import org.apache.spark.sql.{DataFrame, Row, SparkSession, functions as F}
import org.apache.spark.sql.types.StructType
import scala.concurrent.duration.*
import scala.jdk.CollectionConverters.*

/**
 * One small local Spark session for the adversarial test JVM (`local[2]`, two shuffle partitions,
 * no UI), with a reliable-checkpoint directory in the system temporary directory. The module test
 * helper `SparkTestSession` is not on this classpath, so this mirrors its settings. Suites never
 * stop the session; sbt ends the forked JVM after the run.
 */
object AdvSpark:
  lazy val session: SparkSession =
    val s = SparkSession
      .builder()
      .master("local[2]")
      .appName("scholarchain-adversarial-tests")
      .config("spark.ui.enabled", "false")
      .config("spark.sql.shuffle.partitions", "2")
      .config("spark.default.parallelism", "2")
      .config("spark.sql.sources.partitionColumnTypeInference.enabled", "false")
      .config("spark.sql.codegen.wholeStage", "false")
      .config("spark.sql.adaptive.enabled", "false")
      // The production job turns this off for its iterative loops (SparkGraphJob.run).
      .config("spark.sql.constraintPropagation.enabled", "false")
      .getOrCreate()
    s.sparkContext.setCheckpointDir(
      Files.createTempDirectory("scholarchain-adv-spark-ckpt").toString
    )
    s

/** Base for adversarial Spark suites: the shared session and small DataFrame helpers. */
trait AdvSparkSuite extends munit.FunSuite:
  def spark: SparkSession = AdvSpark.session

  override def munitTimeout: Duration = 5.minutes

  override def beforeAll(): Unit =
    super.beforeAll()
    val _ = spark // start the shared session outside every test's timeout

  override def afterAll(): Unit =
    try spark.catalog.clearCache()
    finally super.afterAll()

  def df(schema: StructType, rows: Seq[Seq[Any]]): DataFrame =
    spark.createDataFrame(rows.map(r => Row.fromSeq(r)).asJava, schema)

  /** Rows of `frame` (selected columns) as sorted string vectors, for order-free comparison. */
  def rowsOf(frame: DataFrame, cols: String*): Vector[Vector[String]] =
    frame
      .select(cols.map(F.col)*)
      .collect()
      .toVector
      .map(r => (0 until r.length).toVector.map(i => show(r.get(i))))
      .sortBy(_.mkString("\u0000"))

  def show(v: Any): String = v match
    case s: scala.collection.Seq[?] => s.map(show).mkString("[", ",", "]")
    case r: Row => (0 until r.length).map(i => show(r.get(i))).mkString("{", ",", "}")
    case other  => String.valueOf(other)
