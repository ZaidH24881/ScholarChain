package scholarchain.core

import java.nio.charset.StandardCharsets

// ---------------------------------------------------------------------------------------------
// Phase 6, repair 03 (review M1): a format-independent logical content hash of an exported table.
// The byte-level [[TableContentHash]] covers data-file bytes, which Parquet does not reproduce
// across JVM processes. The logical hash covers the rows as values, so it does not depend on file
// format, file layout, partitioning, or row order. Everything here is pure and deterministic.
// ---------------------------------------------------------------------------------------------

/**
 * The logical value of one table row or field: the JSON data model, with integers and IEEE 754
 * doubles kept apart (the core wire type decides which one a field is).
 */
enum RowValue:
  case Null
  case Bool(value: Boolean)

  /** A core `Int` or `Long` field. */
  case Int64(value: Long)

  /** A core `Double` field. */
  case Float64(value: Double)
  case Text(value: String)
  case Arr(items: Vector[RowValue])

  /** An object; member order is irrelevant (the encoding sorts members by key). */
  case Obj(fields: Vector[(String, RowValue)])

object RowValue:
  def obj(fields: (String, RowValue)*): RowValue = Obj(fields.toVector)
  def arr(items: RowValue*): RowValue            = Arr(items.toVector)

/**
 * Canonical row encoding `logical-table-v1`: the canonical core JSON of a row, with object members
 * in key order and an exact, JDK-independent number form that Spark SQL can reproduce.
 *
 * '''What a row is.''' For `PARQUET` and `JSONL` tables, a row is one core record: an object of its
 * case-class fields, named as on the JSON wire (the camelCase Scala field names). Hive partition
 * columns (for example `windowName`) are not record fields and are not part of the row. For
 * `CSV_NEPTUNE_OPENCYPHER` tables, which hold no core record, a row is the object from each CSV
 * header name (for example `:ID`, `name:String`, `weight:Double`) to the column value the CSV cell
 * is written from, with a null value for an empty (null) cell.
 *
 * '''Encoding `enc(v)`''' (UTF-8 text, no white space anywhere):
 *   - null (`None`, a null cell): `null`
 *   - boolean: `true` or `false`
 *   - integer (core `Int` or `Long`): ASCII decimal, `-` for negatives, no `+`, no leading zeros
 *     (`Long.toString`; Spark `CAST(x AS STRING)` of an `int` or `bigint`)
 *   - double (core `Double`): `java.lang.Double.toHexString(d)`, for example `0x1.8p1` for 3.0,
 *     `0x1.0p-1` for 0.5, `-0x0.0p0` for -0.0, `0x0.0p0` for 0.0, `0x0.0000000000001p-1022` for the
 *     smallest subnormal, and `NaN`, `Infinity`, `-Infinity` (Spark `format_string('%a', d)`)
 *   - string, and enum (its wire string): `"` + the string with every `\` replaced by `\\` and then
 *     every `"` replaced by `\"` + `"`; every other character, control characters included, is kept
 *     as is (Spark `concat('"', replace(replace(s, '\', '\\'), '"', '\"'), '"')`)
 *   - array (core `Vector`): `[` + the elements' encodings joined by `,` + `]`, in array order
 *   - object (a record, a nested record, or a core `Map[String, V]`): `{` +
 *     `enc(key) ":" enc(value)` per member, joined by `,`, sorted by key in unsigned UTF-8 byte
 *     order (Spark's default binary string order) + `}`; every field is present (a `None` field is
 *     `null`, never omitted)
 *
 * '''Why not the exact uPickle text.''' Spark SQL cannot reproduce uPickle's double rendering, and
 * `CAST(double AS STRING)` is `Double.toString`, whose output changed between JDK releases
 * (JDK-4511638, fixed in JDK 19) and is not always the shortest form on JDK 17. The hex form is
 * exact (it names the IEEE 754 bits), has been specified since Java 5, and is what Spark's
 * `format_string('%a', d)` produces, because `java.util.Formatter` formats `%a` without a precision
 * as `Double.toHexString`. Minimal string escaping is enough because the hash input only has to be
 * injective: an unescaped `"` always ends a string. Keys are sorted so the encoding does not depend
 * on Parquet column order. Integers and doubles stay apart because their tokens differ (a double
 * token always contains `0x` or is `NaN` or `Infinity`).
 *
 * The row text is hashed as its UTF-8 bytes. A lone UTF-16 surrogate, which a Spark string cannot
 * hold, is encoded by the JDK as `?`.
 */
object LogicalRow:

  /** The row of one core record (a case class; see the object documentation). */
  def fromRecord(record: Product): RowValue = fromAny(record)

  /**
   * The logical value of a core field value: `null`, `None`, `Some`, wire enums, `String`,
   * `Boolean`, `Byte`, `Short`, `Int`, `Long`, `Double`, `Map[String, _]`, other iterables
   * (arrays), and case classes (objects). Any other type, including `Float`, is not a core wire
   * type and is rejected with an `IllegalArgumentException`.
   */
  def fromAny(x: Any): RowValue = x match
    case null        => RowValue.Null
    case e: WireEnum => RowValue.Text(e.wire)
    case None        => RowValue.Null
    case Some(v)     => fromAny(v)
    case s: String   => RowValue.Text(s)
    case b: Boolean  => RowValue.Bool(b)
    case n: Byte     => RowValue.Int64(n.toLong)
    case n: Short    => RowValue.Int64(n.toLong)
    case n: Int      => RowValue.Int64(n.toLong)
    case n: Long     => RowValue.Int64(n)
    case d: Double   => RowValue.Float64(d)
    case f: Float    => throw new IllegalArgumentException(s"Float $f is not a core wire type")
    case m: scala.collection.Map[?, ?] =>
      RowValue.Obj(m.toVector.map {
        case (k: String, v) => k -> fromAny(v)
        case (k, _)         =>
          throw new IllegalArgumentException(s"map key '$k' is not a String")
      })
    case it: Iterable[?] => RowValue.Arr(it.iterator.map(fromAny).toVector)
    case p: Product      =>
      RowValue.Obj(p.productElementNames.zip(p.productIterator.map(fromAny)).toVector)
    case other =>
      throw new IllegalArgumentException(s"${other.getClass.getName} is not a core wire type")

  /** Unsigned UTF-8 byte order of two strings. */
  def utf8Compare(a: String, b: String): Int =
    java.util.Arrays.compareUnsigned(
      a.getBytes(StandardCharsets.UTF_8),
      b.getBytes(StandardCharsets.UTF_8)
    )

  /** The canonical row text `enc(v)`. Duplicate object keys are rejected. */
  def text(v: RowValue): String =
    val sb = new java.lang.StringBuilder
    write(v, sb)
    sb.toString

  private def quote(s: String, sb: java.lang.StringBuilder): Unit =
    sb.append('"')
    s.foreach {
      case '\\' => sb.append("\\\\")
      case '"'  => sb.append("\\\"")
      case c    => sb.append(c)
    }
    sb.append('"')

  private def write(v: RowValue, sb: java.lang.StringBuilder): Unit = v match
    case RowValue.Null       => sb.append("null")
    case RowValue.Bool(b)    => sb.append(if b then "true" else "false")
    case RowValue.Int64(n)   => sb.append(n.toString)
    case RowValue.Float64(d) => sb.append(java.lang.Double.toHexString(d))
    case RowValue.Text(s)    => quote(s, sb)
    case RowValue.Arr(items) =>
      sb.append('[')
      items.zipWithIndex.foreach { (item, i) =>
        if i > 0 then sb.append(',')
        write(item, sb)
      }
      sb.append(']')
    case RowValue.Obj(fields) =>
      val keys = fields.map(_._1)
      if keys.distinct.size != keys.size then
        throw new IllegalArgumentException(s"duplicate object keys in ${keys.mkString(", ")}")
      sb.append('{')
      fields.sortWith((a, b) => utf8Compare(a._1, b._1) < 0).zipWithIndex.foreach { (f, i) =>
        if i > 0 then sb.append(',')
        quote(f._1, sb)
        sb.append(':')
        write(f._2, sb)
      }
      sb.append('}')

  /** `hex(SHA-256(utf8(text(v))))`, 64 lower-case hex characters (Spark `sha2(text, 256)`). */
  def digestHex(v: RowValue): String =
    StableHash.sha256Hex(text(v).getBytes(StandardCharsets.UTF_8))

/**
 * Logical content hash of one table, version `logical-table-v1`: a multiset hash of the table's
 * rows ([[LogicalRow]]), computed without a global sort.
 *
 * {{{
 *   for each row r:   d(r)   = hex(SHA-256(utf8(LogicalRow.text(r))))          (64 hex chars)
 *                     lane_i(r) = unsigned value of d(r)[8i, 8i+8) as base-16  (i = 0..7)
 *   over the table:   N      = number of rows
 *                     S_i    = sum of lane_i(r) over all rows, exact          (no overflow)
 *                     L_i    = S_i mod P,  P = 4294967291 = 2^32 - 5 (prime)
 *   result:           "sha256:" + hex(SHA-256(StableHash.encode(
 *                       ["scholarchain/logical-table/v1", decimal(N), hex8(L_0), ..., hex8(L_7)])))
 * }}}
 *
 * `hex8` is 8 lower-case hex digits, zero-padded; `decimal(N)` is ASCII decimal.
 *
 * '''Properties.''' The result depends only on the multiset of row texts: sums commute, so row
 * order, partitioning, and file layout do not matter, and the row text does not depend on the file
 * format. Duplicates are counted, not cancelled: an extra copy of a row changes `N`. For two
 * different multisets with the same `N < P`, every multiplicity difference is a non-zero unit
 * modulo `P`, so, with SHA-256 modelled as a random function, each lane collides with probability
 * about `2^-32` (reducing a 32-bit lane modulo `P` adds a bias of at most `5 / 2^32`) and all eight
 * with probability about `2^-256`. With `N >= P` rows, multiplicity differences that are multiples
 * of `P` cancel. It is a reproducibility and change-detection check, not an authenticator: someone
 * who chooses many rows can construct a collision of a sum-based hash far more cheaply than of
 * SHA-256 (generalized-birthday attacks).
 *
 * '''Spark.''' Per row, with built-in functions only: the row text column (see [[LogicalRow]]),
 * `sha2(text, 256)`, and `CAST(conv(substring(d, 8*i+1, 8), 16, 10) AS DECIMAL(38,0))` for each
 * lane; then one aggregation `count(1)` and `sum(lane_i)` for each lane (exact decimal sums: up to
 * about `2.3e28` rows). The single aggregate row goes to the driver, which calls [[fromSums]].
 */
object LogicalTableHash:
  val Version: String = "logical-table-v1"
  val Domain: String  = "scholarchain/logical-table/v1"

  /** Versions a load manifest may name in `logicalHashVersion`. */
  val Supported: Set[String] = Set(Version)

  val LaneCount: Int = 8

  /** The lane modulus: the largest prime below 2^32. */
  val Modulus: Long = 4294967291L

  /** The eight 32-bit lanes of a 64-hex-character row digest, big-endian. */
  def lanes(digestHex: String): Vector[Long] =
    require(
      digestHex != null && digestHex.length == 64 && digestHex.forall(c =>
        (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')
      ),
      s"a row digest is 64 lower-case hex characters, was '$digestHex'"
    )
    Vector.tabulate(LaneCount)(i =>
      java.lang.Long.parseLong(digestHex.substring(8 * i, 8 * i + 8), 16)
    )

  /**
   * A partial aggregate: row count and exact lane sums of some rows. Partials of disjoint row sets
   * combine with `++` in any order and grouping, as Spark's partial aggregation does.
   */
  final case class Partial(rowCount: Long, laneSums: Vector[BigInt]):
    def ++(other: Partial): Partial =
      Partial(rowCount + other.rowCount, laneSums.zip(other.laneSums).map(_ + _))

    def result: String = fromSums(rowCount, laneSums)

  object Partial:
    val empty: Partial = Partial(0L, Vector.fill(LaneCount)(BigInt(0)))

    def ofRow(row: RowValue): Partial =
      Partial(1L, lanes(LogicalRow.digestHex(row)).map(BigInt(_)))

    def ofRows(rows: Iterable[RowValue]): Partial = rows.foldLeft(empty)(_ ++ ofRow(_))

  private def hex8(v: Long): String = f"$v%08x"

  /**
   * The hash from a row count and the eight lane sums, reduced or not (each sum is taken modulo
   * [[Modulus]] here, so already reduced sums give the same result).
   */
  def fromSums(rowCount: Long, laneSums: Seq[BigInt]): String =
    require(rowCount >= 0, s"rowCount must be >= 0, was $rowCount")
    require(laneSums.size == LaneCount, s"expected $LaneCount lane sums, got ${laneSums.size}")
    require(laneSums.forall(_ >= 0), "lane sums must be >= 0")
    val reduced = laneSums.map(s => (s % BigInt(Modulus)).toLong)
    val parts   = Seq(Domain, rowCount.toString) ++ reduced.map(hex8)
    StableHash.ContentHashPrefix + StableHash.sha256Hex(StableHash.encode(parts))

  /** The hash of a table of generic rows (for example Neptune CSV rows). */
  def computeRows(rows: Iterable[RowValue]): String = Partial.ofRows(rows).result

  /** Reference implementation over decoded core records. */
  def compute(records: Iterable[Product]): String =
    computeRows(records.map(LogicalRow.fromRecord))

  /** The hash of a table without rows. */
  val Empty: String = Partial.empty.result
