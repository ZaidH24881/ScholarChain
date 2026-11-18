package scholarchain.storage

import java.nio.charset.StandardCharsets

/**
 * Documented service limits the storage layer enforces, each with its row in
 * `docs/agent-runs/phase-07/service-limits.md`. They are limits, not operating values: the
 * operating values (batch sizes, item bound) come from configuration and are validated against
 * these.
 */
object ServiceLimits:
  /** D1 "Item size": 400 KB, attribute names included. */
  val DynamoDbMaxItemBytes: Long = 400L * 1024L

  /** D1 "Partition key value": 1 to 2,048 bytes. */
  val DynamoDbMaxPartitionKeyBytes: Int = 2048

  /** D1 "Sort key value": 1 to 1,024 bytes. */
  val DynamoDbMaxSortKeyBytes: Int = 1024

  /** D1 "BatchWriteItem": up to 25 put or delete requests. */
  val DynamoDbBatchWriteMaxItems: Int = 25

  /** D1 "BatchWriteItem": total 16 MB. */
  val DynamoDbBatchWriteMaxBytes: Long = 16L * 1024L * 1024L

  /** D1 "BatchGetItem": up to 100 items. */
  val DynamoDbBatchGetMaxItems: Int = 100

  /** D1 "Query and Scan": 1 MB per call. */
  val DynamoDbQueryPageBytes: Long = 1024L * 1024L

  /** D1 "Table and index names": 3 to 255 characters of `A-Z a-z 0-9 _ - .`. */
  val DynamoDbTableNamePattern: String = "^[A-Za-z0-9_.-]{3,255}$"

  /** D1 "Number": up to 38 digits of precision. */
  val DynamoDbNumberDigits: Int = 38

  /** N2 "Load queue": up to 64 queued jobs when `queueRequest` is `"TRUE"`. */
  val NeptuneMaxQueuedLoads: Int = 64

  /** S1/S5 "Dimension": 1 to 4,096. */
  val VectorMaxDimension: Int = 4096

  /** S1/S3 "Vectors per PutVectors call": 1 to 500. */
  val VectorPutMaxVectors: Int = 500

  /** S1 "Request payload": up to 20 MiB. */
  val VectorMaxRequestBytes: Long = 20L * 1024L * 1024L

  /** S1 "Vectors per GetVectors call": up to 100. */
  val VectorGetMaxVectors: Int = 100

  /** S1 "Vectors per DeleteVectors call": up to 500. */
  val VectorDeleteMaxVectors: Int = 500

  /** S1 "Vectors inserted + deleted per second per index": up to 2,500. */
  val VectorsWrittenPerSecond: Int = 2500

  /** S1 "PutVectors + DeleteVectors requests per second per index": up to 1,000. */
  val VectorWriteRequestsPerSecond: Int = 1000

  /** S1 "Filterable metadata per vector": up to 2 KB. */
  val VectorMaxFilterableMetadataBytes: Int = 2048

  /** S1 "Metadata keys per vector": up to 50. */
  val VectorMaxMetadataKeys: Int = 50

  /** S1/S2/S6 "Non-filterable metadata keys per index": up to 10. */
  val VectorMaxNonFilterableKeys: Int = 10

  /** S1/S2 non-filterable key names: 1 to 63 characters. */
  val VectorMetadataKeyMaxChars: Int = 63

  /** S1/S2 "Filter constraints per query (ENHANCED)": up to 100. */
  val VectorMaxFilterConstraints: Int = 100

  /** S1 "QueryVectors topK": results per page up to 100. */
  val VectorQueryResultsPerPage: Int = 100

  /** S4 "Vector key": 1 to 1,024 characters. */
  val VectorMaxKeyChars: Int = 1024

  /** S5/S6 "Index name": 3 to 63 lower-case letters, digits, `-`, `.`. */
  val VectorIndexNamePattern: String = "^[a-z0-9.-]{3,63}$"

  /** S6 "Vector bucket name": 3 to 63 lower-case letters, digits, `-`. */
  val VectorBucketNamePattern: String = "^[a-z0-9-]{3,63}$"

/** An SDK-free DynamoDB attribute value. Sets and binary are not used by ScholarChain items. */
enum AttrValue:
  case S(value: String)

  /** A number in its decimal string form. */
  case N(value: String)
  case Bool(value: Boolean)
  case Null
  case L(values: Vector[AttrValue])
  case M(values: Map[String, AttrValue])

object AttrValue:
  def integer(n: Long): AttrValue = N(n.toString)

  /**
   * A finite double as a DynamoDB number (shortest decimal form, at most 17 significant digits,
   * within the 38 digits of D1). NaN and infinities have no DynamoDB form.
   */
  def decimal(d: Double): Either[String, AttrValue] =
    if d.isNaN || d.isInfinite then Left(s"$d has no DynamoDB number form")
    else
      val bd = java.math.BigDecimal.valueOf(d).stripTrailingZeros()
      if bd.precision() > ServiceLimits.DynamoDbNumberDigits then
        Left(s"$d needs more than ${ServiceLimits.DynamoDbNumberDigits} digits")
      else Right(N(if bd.signum() == 0 then "0" else bd.toString))

/** Attribute map of one item. */
type Item = Map[String, AttrValue]

/**
 * Item size per D1 ("400 KB, attribute names included, UTF-8 lengths"). The exact byte size of
 * numbers and nested values is not in `service-limits.md`, so this is a conservative estimate: a
 * string is its UTF-8 length; a number counts its decimal string length plus 1 (never less than the
 * documented compact form); booleans and nulls count 1; a list or map counts 3 plus 1 per element
 * on top of its elements (and its member names). Overestimating can only refuse an item close to
 * the limit, never let an oversized one through.
 */
object ItemSize:
  def utf8(s: String): Long = s.getBytes(StandardCharsets.UTF_8).length.toLong

  def value(v: AttrValue): Long = v match
    case AttrValue.S(s)    => utf8(s)
    case AttrValue.N(n)    => n.length.toLong + 1L
    case AttrValue.Bool(_) => 1L
    case AttrValue.Null    => 1L
    case AttrValue.L(vs)   => 3L + vs.map(x => value(x) + 1L).sum
    case AttrValue.M(m)    => 3L + m.map((k, x) => utf8(k) + value(x) + 1L).sum

  def of(item: Item): Long = item.map((k, v) => utf8(k) + value(v)).sum

/** Unsigned UTF-8 byte order of strings and numeric order of numbers, as DynamoDB sorts keys. */
object AttrOrder:
  def compare(a: AttrValue, b: AttrValue): Int = (a, b) match
    case (AttrValue.S(x), AttrValue.S(y)) =>
      java.util.Arrays.compareUnsigned(
        x.getBytes(StandardCharsets.UTF_8),
        y.getBytes(StandardCharsets.UTF_8)
      )
    case (AttrValue.N(x), AttrValue.N(y)) =>
      new java.math.BigDecimal(x).compareTo(new java.math.BigDecimal(y))
    case _ => a.toString.compareTo(b.toString)

/**
 * A condition on the item currently stored under the written key, rendered by the DynamoDB adapter
 * as a `ConditionExpression` with placeholders and evaluated by the fake with the same meaning.
 */
enum Condition:
  case NotExists(attribute: String)
  case Exists(attribute: String)
  case Equals(attribute: String, value: AttrValue)

  /** True when the stored value is a number (or string) below `value`. */
  case LessThan(attribute: String, value: AttrValue)
  case And(left: Condition, right: Condition)
  case Or(left: Condition, right: Condition)

object Condition:
  /** Evaluate against the stored item (`None` when no item exists). */
  def holds(c: Condition, stored: Option[Item]): Boolean =
    def attr(name: String): Option[AttrValue] = stored.flatMap(_.get(name))
    c match
      case NotExists(a)   => attr(a).isEmpty
      case Exists(a)      => attr(a).nonEmpty
      case Equals(a, v)   => attr(a).contains(v)
      case LessThan(a, v) =>
        attr(a).exists(x => sameType(x, v) && AttrOrder.compare(x, v) < 0)
      case And(l, r) => holds(l, stored) && holds(r, stored)
      case Or(l, r)  => holds(l, stored) || holds(r, stored)

  private def sameType(a: AttrValue, b: AttrValue): Boolean = (a, b) match
    case (_: AttrValue.S, _: AttrValue.S) => true
    case (_: AttrValue.N, _: AttrValue.N) => true
    case _                                => false

  /** A rendered condition: expression text with `#nK` names and `:vK` values. */
  final case class Rendered(
      expression: String,
      names: Map[String, String],
      values: Map[String, AttrValue]
  )

  /** Render with placeholders only: attribute names and values never appear in the text. */
  def render(c: Condition): Rendered =
    val names                   = scala.collection.mutable.LinkedHashMap.empty[String, String]
    val values                  = scala.collection.mutable.LinkedHashMap.empty[String, AttrValue]
    def name(a: String): String =
      names.collectFirst { case (k, v) if v == a => k }.getOrElse {
        val k = s"#n${names.size}"
        names(k) = a
        k
      }
    def value(v: AttrValue): String =
      val k = s":v${values.size}"
      values(k) = v
      k
    def go(x: Condition): String = x match
      case NotExists(a)   => s"attribute_not_exists(${name(a)})"
      case Exists(a)      => s"attribute_exists(${name(a)})"
      case Equals(a, v)   => s"${name(a)} = ${value(v)}"
      case LessThan(a, v) => s"${name(a)} < ${value(v)}"
      case And(l, r)      => s"(${go(l)}) AND (${go(r)})"
      case Or(l, r)       => s"(${go(l)}) OR (${go(r)})"
    val text = go(c)
    Rendered(text, names.toMap, values.toMap)

/** DynamoDB key attribute type. */
enum KeyType(val wire: String):
  case S extends KeyType("S")
  case N extends KeyType("N")

/** Key schema of one physical table. */
final case class KeySchema(
    partitionKey: String,
    partitionType: KeyType,
    sortKey: Option[(String, KeyType)]
):
  def keyNames: Vector[String] = partitionKey +: sortKey.map(_._1).toVector

  /** The key attributes of `item`. */
  def keyOf(item: Item): Item = item.view.filterKeys(keyNames.contains).toMap

  /**
   * Problems of the key attributes of `item`: missing, wrong type, empty string (D1: key attributes
   * cannot be empty), or longer than the D1 key byte limits.
   */
  def keyErrors(item: Item): Vector[String] =
    def one(name: String, t: KeyType, maxBytes: Int): Option[String] =
      (item.get(name), t) match
        case (None, _) => Some(s"key attribute '$name' is missing")
        case (Some(AttrValue.S(s)), KeyType.S) if s.trim.isEmpty =>
          Some(s"key attribute '$name' is blank")
        case (Some(AttrValue.S(s)), KeyType.S) if ItemSize.utf8(s) > maxBytes =>
          Some(s"key attribute '$name' has ${ItemSize.utf8(s)} bytes; the limit is $maxBytes")
        case (Some(_: AttrValue.S), KeyType.S) => None
        case (Some(_: AttrValue.N), KeyType.N) => None
        case (Some(v), _) => Some(s"key attribute '$name' must be of type ${t.wire}, was $v")
    (one(partitionKey, partitionType, ServiceLimits.DynamoDbMaxPartitionKeyBytes) ++
      sortKey.flatMap((n, t) => one(n, t, ServiceLimits.DynamoDbMaxSortKeyBytes))).toVector
