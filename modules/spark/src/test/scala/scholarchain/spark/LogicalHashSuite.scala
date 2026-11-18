package scholarchain.spark

import org.apache.spark.sql.{DataFrame, Row, functions as F}
import org.apache.spark.sql.types.{ArrayType, DataTypes, MapType, StructType}
import scala.jdk.CollectionConverters.*
import scholarchain.core.{LogicalRow, LogicalTableHash, RowValue}

/**
 * The Spark implementation of the core logical content hash `logical-table-v1` ([[LogicalHash]])
 * against the core reference ([[LogicalTableHash]]) on the same rows, the `%a` double form against
 * `Double.toHexString`, and independence from partitioning and file format.
 */
class LogicalHashSuite extends SparkTestSession:
  import LogicalHashSuite.*

  private val inner = new StructType()
    .add("name", DataTypes.StringType)
    .add("value", DataTypes.DoubleType)
  private val schema = new StructType()
    .add("id", DataTypes.StringType)
    .add("flag", DataTypes.BooleanType)
    .add("small", DataTypes.IntegerType)
    .add("big", DataTypes.LongType)
    .add("d", DataTypes.DoubleType)
    .add("opt", DataTypes.StringType)
    .add("optD", DataTypes.DoubleType)
    .add("tags", ArrayType(DataTypes.StringType))
    .add("inners", ArrayType(inner))
    .add("props", MapType(DataTypes.StringType, DataTypes.StringType))
    .add("nested", inner)
    .add("counts", ArrayType(DataTypes.LongType))

  /** Spark row values of a test record: options to null, case classes to rows. */
  private def toSpark(x: Any): Any = x match
    case None                          => null
    case Some(v)                       => toSpark(v)
    case m: scala.collection.Map[?, ?] => m.map((k, v) => k -> toSpark(v)).toMap
    case v: Vector[?]                  => v.map(toSpark)
    case p: Product                    => Row.fromSeq(p.productIterator.map(toSpark).toSeq)
    case other                         => other

  private def frame(rs: Seq[Sample]): DataFrame =
    spark.createDataFrame(
      rs.map(r => toSpark(r).asInstanceOf[Row]).asJava,
      schema
    )

  private lazy val samplesFrame = frame(samples)

  test("format_string('%a', d) is Double.toHexString on every kind of double") {
    val s      = new StructType().add("d", DataTypes.DoubleType)
    val values = Seq(
      0.1,
      1.0 / 3.0,
      2.0 / 3.0,
      -0.0,
      0.0,
      1.0,
      3.0,
      0.5,
      -123456.789,
      Double.MaxValue,
      Double.MinValue,
      Double.MinPositiveValue, // the smallest subnormal
      java.lang.Double.MIN_NORMAL,
      java.lang.Double.MIN_NORMAL / 3.0, // a subnormal
      -1e-310,
      1e300,
      Double.NaN,
      Double.PositiveInfinity,
      Double.NegativeInfinity
    )
    val got = df(s, values.map(Seq(_)))
      .select(F.col("d"), F.format_string("%a", F.col("d")).as("hex"))
      .collect()
      .toVector
      .map(r => (r.getDouble(0), r.getString(1)))
    assertEquals(got.size, values.size)
    got.foreach((d, hex) => assertEquals(hex, java.lang.Double.toHexString(d), s"$d"))
    // A few by hand (JDK documentation of Double.toHexString).
    val byHand = got.map(_._2).toSet
    Seq("0x1.999999999999ap-4", "-0x0.0p0", "0x0.0000000000001p-1022", "0x1.fffffffffffffp1023")
      .foreach(h => assert(byHand.contains(h), h))
    // And the encoded rows of the same values equal core's text.
    val doubles = df(s, values.map(Seq(_)))
    val text    = doubles
      .select(LogicalHash.rowText(doubles).as("t"))
      .collect()
      .map(_.getString(0))
      .sorted
      .toVector
    assertEquals(
      text,
      values.map(d => LogicalRow.text(RowValue.obj("d" -> RowValue.Float64(d)))).sorted.toVector
    )
  }

  test("row text and table hash equal the core reference on the same rows") {
    val sparkText = samplesFrame
      .select(LogicalHash.rowText(samplesFrame).as("t"))
      .collect()
      .map(_.getString(0))
      .sorted
      .toVector
    val coreText = samples.map(s => LogicalRow.text(LogicalRow.fromRecord(s))).sorted.toVector
    assertEquals(sparkText, coreText)
    assertEquals(LogicalHash.compute(samplesFrame), LogicalTableHash.compute(samples))
    // Map keys and struct fields are in unsigned UTF-8 byte order: U+FFFD (EF BF BD) sorts before
    // U+1F600 (F0 9F 98 80), although UTF-16 order is the reverse.
    val first = coreText.find(_.contains("\"x\"")).get
    assert(first.indexOf("\"�\":") < first.indexOf("\"😀\":"), first)
    // Duplicates count: removing the duplicate row changes the hash.
    assertNotEquals(
      LogicalHash.compute(samplesFrame.dropDuplicates("id", "big", "d")),
      LogicalHash.compute(samplesFrame)
    )
    // Excluded columns (Hive partition columns) and renamed keys (Neptune headers).
    assertEquals(
      LogicalHash.compute(samplesFrame.withColumn("windowName", F.lit("w")), Seq("windowName")),
      LogicalTableHash.compute(samples)
    )
    assertEquals(
      LogicalHash.compute(samplesFrame.select("id", "small"), keys = Map("id" -> ":ID")),
      LogicalTableHash.computeRows(
        samples.map(s =>
          RowValue.obj(":ID" -> RowValue.Text(s.id), "small" -> RowValue.Int64(s.small))
        )
      )
    )
    // No rows: the core empty-table hash.
    assertEquals(LogicalHash.compute(samplesFrame.limit(0)), LogicalTableHash.Empty)
    // A type that is not a core wire type is refused when the expression is built.
    intercept[IllegalArgumentException](
      LogicalHash.rowText(samplesFrame.select(F.col("small").cast("float").as("f")))
    )
  }

  test("the hash does not change under repartitioning, row order, or a Parquet vs JSON rewrite") {
    val expected = LogicalTableHash.compute(samples)
    assertEquals(LogicalHash.compute(samplesFrame), expected)
    assertEquals(LogicalHash.compute(samplesFrame.repartition(7)), expected)
    assertEquals(LogicalHash.compute(samplesFrame.orderBy(F.desc("id")).coalesce(1)), expected)
    val dir = tempDir("sc-logical-hash")
    samplesFrame.repartition(3).write.parquet(dir.resolve("parquet").toString)
    samplesFrame.coalesce(1).write.json(dir.resolve("json").toString)
    val parquet = spark.read.schema(schema).parquet(dir.resolve("parquet").toString)
    val json    = spark.read.schema(schema).json(dir.resolve("json").toString)
    assertEquals(parquet.count(), samples.size.toLong)
    assertEquals(json.count(), samples.size.toLong)
    assertEquals(LogicalHash.compute(parquet), expected)
    assertEquals(LogicalHash.compute(json), expected)
  }

object LogicalHashSuite:
  final case class Inner(name: String, value: Double)

  final case class Sample(
      id: String,
      flag: Boolean,
      small: Int,
      big: Long,
      d: Double,
      opt: Option[String],
      optD: Option[Double],
      tags: Vector[String],
      inners: Vector[Inner],
      props: Map[String, String],
      nested: Option[Inner],
      counts: Vector[Long]
  )

  private val first = Sample(
    "a\"b\\c x",
    true,
    -5,
    Long.MinValue,
    0.1,
    Some(""),
    None,
    Vector("x", "", "é\u0007"),
    Vector(Inner("n1", -0.0), Inner("😀", Double.MinPositiveValue)),
    Map("b" -> "1", "a" -> "2", "�" -> "3", "😀" -> "4", "Z" -> "5", "aa" -> "6"),
    Some(Inner("q", 1.0 / 3.0)),
    Vector(1L, -2L)
  )

  /** Hand-picked rows: escaping, empty values, nulls, non-ASCII keys, and awkward doubles. */
  val samples: Vector[Sample] = Vector(
    first,
    Sample(
      "plain",
      false,
      0,
      Long.MaxValue,
      Double.MaxValue,
      None,
      Some(Double.NaN),
      Vector.empty,
      Vector.empty,
      Map.empty,
      None,
      Vector.empty
    ),
    Sample(
      "line\nbreak\ttab",
      true,
      Int.MaxValue,
      0L,
      -0.0,
      Some("\\\""),
      Some(Double.PositiveInfinity),
      Vector("\"quoted\""),
      Vector(Inner("", java.lang.Double.MIN_NORMAL / 3.0)),
      Map("k" -> "v", "nullValue" -> null),
      Some(Inner("\\", 2.0 / 3.0)),
      Vector(0L)
    ),
    first, // a duplicate row: counted, not cancelled
    Sample(
      "neg",
      false,
      Int.MinValue,
      -1L,
      Double.NegativeInfinity,
      Some("null"),
      Some(Double.MinValue),
      Vector("null"),
      Vector(Inner("v", -1e-310)),
      Map("null" -> "null"),
      Some(Inner("w", 1e300)),
      Vector(Long.MaxValue, Long.MinValue)
    )
  )
