package scholarchain.storage

import scholarchain.core.*

// ---------------------------------------------------------------------------------------------
// Ranking indexes (Phase 9, work order 03, gap G2). A ranking read ("the top researchers of a
// window by weighted degree") is a Query of a global secondary index over items that are already
// loaded: partition = `windowKey`, sort = a rank key of the metric value, read in descending order
// with a configured bound. No new record kind, no Spark change, and no scan.
// ---------------------------------------------------------------------------------------------

/**
 * Physical index names: the configured prefix (`dynamodb.index-prefix`, proposed) followed by the
 * logical index name, so no index name is a literal of the runtime. Logical names are code
 * contracts, like logical table names.
 */
final class IndexNames(prefix: String):
  private val Pattern = ServiceLimits.DynamoDbTableNamePattern.r

  def physical(logical: String): Either[String, String] =
    val name = prefix + logical
    Either.cond(
      Pattern.matches(name),
      name,
      s"index name '$name' violates the DynamoDB index name rules (3 to 255 of A-Z a-z 0-9 _ - .)"
    )

/**
 * One rankable value: the metric, the table and the numeric attribute it is read from, the rank
 * attribute the loader writes, and the logical index over it.
 */
final case class RankIndex(
    metric: CollaborationMetric,
    logicalTable: String,
    valueAttribute: String,
    rankAttribute: String,
    logicalIndex: String
):
  /** The index definition (for the fakes and for Terraform), under its physical name. */
  def index(physicalName: String): SecondaryIndex =
    SecondaryIndex(
      physicalName,
      RankIndexes.PartitionKey -> KeyType.S,
      rankAttribute            -> KeyType.S,
      RankIndexes.Projected
    )

// Rank key. For an item of researcher-metrics or researcher-bridges, the loader writes, for each
// rankable numeric attribute present in the item, a string attribute rank<Attribute> (for example
// rankWeightedDegree) of the form <16 lower-case hex digits>#<researcherId>. The hex digits are
// the IEEE 754 bits of the value as a double (Double.doubleToLongBits, with -0.0 written as 0.0).
// Every rankable value is finite and non-negative (core validation), and for such doubles the bit
// pattern, read as an unsigned number, grows with the value, so the byte order of the key is the
// numeric order of the value, exactly (no rounding; integer counts below 2^53 are exact doubles).
// The #<researcherId> suffix makes the key unique within a window and breaks ties
// deterministically: in a descending Query (ScanIndexForward = false), equal values come in
// descending byte order of the researcher ID. An absent optional value (coreness,
// participationCoefficient) writes no rank attribute, so the item is not in that index (sparse).
// The native numeric attribute (for example weightedDegree, type N) stays as it was; the rank key
// only orders. The records are still read from recordJson.

/** The rank attributes and their indexes (see the rank key comment above). */
object RankIndexes:
  val PartitionKey: String = "windowKey"

  /**
   * Non-key attributes projected into every rank index (`INCLUDE`): what the reader needs to return
   * the exact record of the active run.
   */
  val Projected: Vector[String] =
    Vector(ItemAttributes.RecordJson, ItemAttributes.RecordHash, ItemAttributes.LoadRunId)

  private def rankName(attr: String): String = "rank" + attr.head.toUpper + attr.tail

  private def metric(m: CollaborationMetric, attr: String, logicalIndex: String) =
    RankIndex(m, AnalyticsTables.ResearcherMetrics, attr, rankName(attr), logicalIndex)

  import CollaborationMetric.*

  /** The researcher-metrics indexes, one per rankable metric. */
  val researcherMetrics: Vector[RankIndex] = Vector(
    metric(PublicationCount, "publicationCount", "rank-publication-count"),
    metric(DistinctCoauthorCount, "distinctCoauthorCount", "rank-distinct-coauthor-count"),
    metric(TotalCoauthorOccurrences, "totalCoauthorOccurrences", "rank-total-coauthor-occurrences"),
    metric(
      AverageCoauthorsPerPaper,
      "averageCoauthorsPerPaper",
      "rank-average-coauthors-per-paper"
    ),
    metric(
      MaximumCoauthorsOnOnePaper,
      "maximumCoauthorsOnOnePaper",
      "rank-maximum-coauthors-on-one-paper"
    ),
    metric(WeightedDegree, "weightedDegree", "rank-weighted-degree"),
    metric(Coreness, "coreness", "rank-coreness")
  )

  /**
   * The bridge index: the bridge score is the participation coefficient (the `bridge` metric the
   * Spark run names `participationCoefficient` in every metrics row).
   */
  val bridgeScore: RankIndex = RankIndex(
    BridgeScore,
    AnalyticsTables.ResearcherBridges,
    "participationCoefficient",
    rankName("participationCoefficient"),
    "rank-bridge-score"
  )

  val all: Vector[RankIndex] = researcherMetrics :+ bridgeScore

  /** The rank attribute names; none may be a loadable attribute (see [[AnalyticsCodec]]). */
  val attributeNames: Set[String] = all.map(_.rankAttribute).toSet

  /** Not rankable: identifiers, not values. */
  val unrankable: Set[CollaborationMetric] = Set(Component, Community)

  def forMetric(m: CollaborationMetric): Either[StorageError, RankIndex] =
    if unrankable.contains(m) then
      Left(
        StorageError.NotRankable(
          m.wire,
          "it is an identifier (component or community ID), not an ordered value"
        )
      )
    else if m == BridgeScore then
      Left(StorageError.NotRankable(m.wire, "bridge scores are ranked by rankBridges"))
    else
      researcherMetrics
        .find(_.metric == m)
        .toRight(StorageError.NotRankable(m.wire, "no rank index is defined for it"))

  /** The order-preserving rank key of a finite, non-negative `value` (see the comment above). */
  def rankKey(value: Double, researcherId: String): Either[String, String] =
    if value.isNaN || value.isInfinite || value < 0.0 then
      Left(s"rank value $value is not finite and non-negative")
    else if researcherId == null || researcherId.isEmpty then Left("rank key needs a researcher ID")
    else
      val bits = java.lang.Double.doubleToLongBits(if value == 0.0 then 0.0 else value)
      Right(f"$bits%016x#$researcherId")

  /** The value of a rank key (the inverse of [[rankKey]] on its numeric part). */
  def valueOf(rankKey: String): Either[String, Double] =
    rankKey.split("#", 2) match
      case Array(hex, _) if hex.length == 16 =>
        scala.util
          .Try(java.lang.Double.longBitsToDouble(java.lang.Long.parseUnsignedLong(hex, 16)))
          .toEither
          .left
          .map(_ => s"'$rankKey' is not a rank key")
      case _ => Left(s"'$rankKey' is not a rank key")

  private val tableOf: Map[RecordKind, String] = Map(
    RecordKind.ResearcherMetrics -> AnalyticsTables.ResearcherMetrics,
    RecordKind.ResearcherBridge  -> AnalyticsTables.ResearcherBridges
  )

  /**
   * The rank attributes of an item of `kind` (researcher metrics or researcher bridges), from its
   * top-level numeric attributes and `researcherId`; empty for every other kind.
   */
  def attributes(kind: RecordKind, attrs: Item): Either[String, Item] =
    val table   = tableOf.get(kind)
    val indexes = all.filter(i => table.contains(i.logicalTable))
    if indexes.isEmpty then Right(Map.empty)
    else
      attrs.get("researcherId") match
        case Some(AttrValue.S(id)) =>
          indexes.foldLeft[Either[String, Item]](Right(Map.empty)) { (acc, i) =>
            acc.flatMap { m =>
              attrs.get(i.valueAttribute) match
                case None                 => Right(m)
                case Some(AttrValue.N(n)) =>
                  n.toDoubleOption
                    .toRight(s"${i.valueAttribute} is not a number: $n")
                    .flatMap(rankKey(_, id))
                    .map(k => m + (i.rankAttribute -> AttrValue.S(k)))
                case Some(other) => Left(s"${i.valueAttribute} must be a number, was $other")
            }
          }
        case _ => Left("a rankable item needs a string researcherId")

  /** The rank indexes of the analytics table `logicalTable`, under their physical `names`. */
  def indexesOf(logicalTable: String, names: IndexNames): Either[String, Vector[SecondaryIndex]] =
    all
      .filter(_.logicalTable == logicalTable)
      .foldLeft[Either[String, Vector[SecondaryIndex]]](Right(Vector.empty))((acc, i) =>
        acc.flatMap(v => names.physical(i.logicalIndex).map(p => v :+ i.index(p)))
      )

/** One ranked row: its 1-based position, the researcher, the ranked value, and the exact record. */
final case class RankedRow[A](rank: Int, researcherId: String, value: Double, record: A)

/**
 * A ranking of one window: the metric, the active `dynamodb` run that served it (every record's own
 * `provenance` names the run that produced it, its policy version, and its schema version), and at
 * most `limit` rows, highest value first.
 */
final case class Ranking[A](
    metric: CollaborationMetric,
    window: YearWindow,
    runId: String,
    rows: Vector[RankedRow[A]]
)
