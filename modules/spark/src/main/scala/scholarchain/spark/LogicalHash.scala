package scholarchain.spark

import org.apache.spark.sql.{Column, DataFrame, functions as F}
import org.apache.spark.sql.types.*
import scholarchain.core.{LogicalRow, LogicalTableHash, RowValue}

/**
 * The core logical content hash `logical-table-v1` ([[LogicalTableHash]], [[LogicalRow]]) of a
 * Spark table, computed with built-in Spark SQL functions only (no UDF, no encoder) and one
 * aggregation; only the single aggregate row reaches the driver, which finishes with
 * [[LogicalTableHash.fromSums]].
 *
 * '''Row text.''' A row is an object of its columns (minus the excluded columns, normally the Hive
 * partition columns), each column named by its key (the column name, or a given key such as a
 * Neptune CSV header name). Values are encoded from the Spark type, recursively:
 *   - null: `null`
 *   - `boolean`: `true` or `false`
 *   - `tinyint`, `smallint`, `int`, `bigint`: `CAST(x AS STRING)` (ASCII decimal)
 *   - `double`: `format_string('%a', x)`, which is `Double.toHexString` (`java.util.Formatter`
 *     formats `%a` without a precision through `Double.toHexString`, and Spark's `format_string`
 *     uses `Locale.US`; `LogicalHashSuite` checks it on 0.1, 1/3, -0.0, subnormals, `MaxValue`,
 *     NaN, and the infinities)
 *   - `string`: `"` + `replace(replace(x, '\', '\\'), '"', '\"')` + `"`
 *   - `array`: `[` + `array_join(transform(x, enc), ',')` + `]`
 *   - `map<string, V>`: `{` + one `enc(key):enc(value)` per key, in `array_sort(map_keys(x))` order
 *     (binary, that is unsigned UTF-8 byte order, the default string collation), joined by `,` +
 *     `}`
 *   - `struct`: `{` + `"name":enc(field)` per field, in unsigned UTF-8 byte order of the names (the
 *     order is fixed on the driver from the schema), joined by `,` + `}`; every field is present
 *
 * Any other Spark type (for example `float`, `decimal`, `date`, or a map with non-string keys) is
 * not a core wire type and is rejected when the expression is built.
 *
 * '''Digest and aggregate.''' `d = sha2(text, 256)`; lane `i` is
 * `CAST(conv(substring(d, 8i + 1, 8), 16, 10) AS DECIMAL(38,0))`; one aggregation computes
 * `count(1)` and the eight exact decimal lane sums.
 *
 * '''Shuffle boundary.''' One partial aggregation per input partition and a single-partition final
 * aggregation of eight decimals and a count (a few bytes per partition).
 */
object LogicalHash:

  val Version: String = LogicalTableHash.Version

  /** `"` + the escaped key + `"`, exactly as core quotes an object key. */
  private def quotedKey(key: String): String = LogicalRow.text(RowValue.Text(key))

  /** The canonical text of a value of Spark type `t` (see the object documentation). */
  def text(c: Column, t: DataType): Column =
    val inner: Column = t match
      case _: StringType =>
        F.concat(
          F.lit("\""),
          F.replace(F.replace(c, F.lit("\\"), F.lit("\\\\")), F.lit("\""), F.lit("\\\"")),
          F.lit("\"")
        )
      case BooleanType => F.when(c, F.lit("true")).otherwise(F.lit("false"))
      case ByteType | ShortType | IntegerType | LongType => c.cast(StringType)
      case DoubleType                                    => F.format_string("%a", c)
      case ArrayType(et, _)                              =>
        F.concat(F.lit("["), F.array_join(F.transform(c, x => text(x, et)), ","), F.lit("]"))
      case MapType(kt: StringType, vt, _) =>
        val members = F.transform(
          F.array_sort(F.map_keys(c)),
          k => F.concat(text(k, kt), F.lit(":"), text(F.element_at(c, k), vt))
        )
        F.concat(F.lit("{"), F.array_join(members, ","), F.lit("}"))
      case s: StructType => obj(s.fields.toSeq.map(f => (f.name, c.getField(f.name), f.dataType)))
      case other         =>
        throw new IllegalArgumentException(s"Spark type $other is not a core wire type")
    F.when(c.isNull, F.lit("null")).otherwise(inner)

  /** The canonical text of an object with the given `(key, column, type)` members. */
  def obj(members: Seq[(String, Column, DataType)]): Column =
    val keys = members.map(_._1)
    require(keys.distinct.size == keys.size, s"duplicate object keys in ${keys.mkString(", ")}")
    val sorted = members.sortWith((a, b) => LogicalRow.utf8Compare(a._1, b._1) < 0)
    val parts  = sorted.zipWithIndex.flatMap { case ((k, c, t), i) =>
      Seq(F.lit((if i > 0 then "," else "") + quotedKey(k) + ":"), text(c, t))
    }
    F.concat((F.lit("{") +: parts :+ F.lit("}"))*)

  /**
   * The row text of `df`: an object of every column not in `exclude`, keyed by `keys(column)` when
   * given (for example a Neptune CSV header name), else by the column name.
   */
  def rowText(
      df: DataFrame,
      exclude: Seq[String] = Nil,
      keys: Map[String, String] = Map.empty
  ): Column =
    obj(
      df.schema.fields.toSeq
        .filterNot(f => exclude.contains(f.name))
        .map(f => (keys.getOrElse(f.name, f.name), df.col(s"`${f.name}`"), f.dataType))
    )

  /**
   * The logical content hash of `df` (see [[rowText]] for `exclude` and `keys`). One Spark job;
   * bounded driver collection: the single aggregate row.
   */
  def compute(
      df: DataFrame,
      exclude: Seq[String] = Nil,
      keys: Map[String, String] = Map.empty
  ): String =
    val digests = df.select(F.sha2(rowText(df, exclude, keys), 256).as("d"))
    val lanes   = (0 until LogicalTableHash.LaneCount).map(i =>
      F.sum(
        F.conv(F.substring(F.col("d"), 8 * i + 1, 8), 16, 10).cast(DecimalType(38, 0))
      ).as(s"lane$i")
    )
    // Bounded: one row.
    val r    = digests.agg(F.count(F.lit(1)).as("n"), lanes*).collect().head
    val sums = (1 to LogicalTableHash.LaneCount).map(i =>
      if r.isNullAt(i) then BigInt(0) else BigInt(r.getDecimal(i).toBigIntegerExact)
    )
    LogicalTableHash.fromSums(r.getLong(0), sums)
