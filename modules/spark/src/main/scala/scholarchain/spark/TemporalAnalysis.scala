package scholarchain.spark

import org.apache.spark.sql.{Column, DataFrame, Row, SparkSession, functions as F}
import org.apache.spark.sql.expressions.Window
import org.apache.spark.sql.types.{ArrayType, BooleanType, DataTypes, StructType}
import scala.jdk.CollectionConverters.*

/**
 * Job 9: temporal collaboration analysis. The selected measures of jobs 3 to 7 are already computed
 * per window (the configured windows plus the yearly snapshots `year-<y>` of [[TemporalSpec]],
 * which every job computes as ordinary windows); this job compares them between windows, per
 * researcher.
 *
 * '''Inclusion rules''' ([[InclusionRule]], written into every output): a researcher exists in a
 * window only when they have at least one AUTHORED work whose canonical year lies in the window
 * (inclusive bounds); works without a year are in no window; windows differ in length and may
 * overlap. A researcher present in only one window of a pair has no deltas (`presence` says which
 * side), never a zero.
 *
 * '''Window pairs''' ([[comparisons]]), each with `delta = to - from`:
 *   - `CONSECUTIVE_CONFIGURED`: consecutive configured windows other than the baseline, in
 *     `(startYear, endYear, name)` order;
 *   - `CONSECUTIVE_YEARLY`: consecutive yearly snapshots;
 *   - `AGAINST_BASELINE`: from the baseline window (normally `all-years`) to every other window.
 *
 * Every pair records its flags: `differentLength` (the inclusive year spans differ),
 * `overlappingCoverage` (the spans share a year), `nestedCoverage` (one span contains the other),
 * and `likeForLike` (same length and no overlap). A pair that is not like-for-like carries its
 * `limitations` codes and must not be read as a like-for-like change. Lengths are nominal (the
 * configured bounds), not the years that hold data.
 *
 * '''Per-researcher measures''' (both sides, and the delta when present in both):
 *   - `C_r` (distinct coauthors), `A_r` (average coauthors per paper), `M_r` (largest team);
 *   - component: whether the researcher is in the window's largest component (largest size, ties:
 *     smallest component ID) on each side, the transition (`STAYED_IN`, `ENTERED`, `LEFT`,
 *     `STAYED_OUT`), and the component size delta;
 *   - community: community IDs are per window and not comparable, so the change is measured by the
 *     overlap of the researcher's '''co-members''' (the other members of their community) between
 *     the two windows: shared co-members `S`, co-members on each side, and the Jaccard index
 *     `|S| / |from co-members union to co-members|`. Co-members exclude the researcher, so two
 *     singletons have no co-members and their Jaccard index is null (undefined), not 1. Only
 *     researchers present in both windows can be shared. Computed without pair expansion: `|S| =
 *     n(c_from, c_to) - 1`, where `n` counts the researchers of both windows with that community
 *     pair;
 *   - bridges: the unweighted participation coefficient (null when the degree is 0, so its delta is
 *     null too) and the number of distinct neighbouring communities.
 *
 * '''Shuffle boundaries.''' The comparison table is tiny and broadcast. The two side joins (by
 * window), the full outer join of the sides (by comparison and researcher), the community-pair
 * `groupBy(comparison, c_from, c_to)` and its join back, and the largest-component ranking (by
 * window).
 */
object TemporalAnalysis:

  val DeltaVersion: String      = "spark-temporal-delta-v1"
  val ComparisonVersion: String = "spark-window-comparison-v1"

  val ConsecutiveConfigured: String = "CONSECUTIVE_CONFIGURED"
  val ConsecutiveYearly: String     = "CONSECUTIVE_YEARLY"
  val AgainstBaseline: String       = "AGAINST_BASELINE"

  val InclusionRule: String =
    "A researcher is in a window only when they have at least one AUTHORED work whose canonical " +
      "year lies in the window (inclusive bounds); works without a year are in no window; windows " +
      "differ in length and may overlap, so a delta between windows of different lengths or " +
      "overlapping coverage is not a like-for-like change."

  /** One window pair. */
  final case class Comparison(kind: String, from: WindowSpec, to: WindowSpec):
    def name: String                 = s"${from.name}--${to.name}"
    private def len(w: WindowSpec)   = w.endYear - w.startYear + 1
    def fromLength: Int              = len(from)
    def toLength: Int                = len(to)
    def differentLength: Boolean     = fromLength != toLength
    def overlappingCoverage: Boolean =
      math.max(from.startYear, to.startYear) <= math.min(from.endYear, to.endYear)
    def nestedCoverage: Boolean =
      overlappingCoverage &&
        ((from.window.containsWindow(to.window)) || (to.window.containsWindow(from.window)))
    def likeForLike: Boolean        = !differentLength && !overlappingCoverage
    def limitations: Vector[String] =
      Vector(
        Option.when(differentLength)("DIFFERENT_LENGTH"),
        Option.when(overlappingCoverage)("OVERLAPPING_COVERAGE"),
        Option.when(nestedCoverage)("NESTED_COVERAGE")
      ).flatten

  /** The window pairs of a run (see the object documentation). */
  def comparisons(
      configured: Vector[WindowSpec],
      yearly: Vector[WindowSpec],
      baseline: String
  ): Vector[Comparison] =
    val base  = configured.find(_.name == baseline)
    val order = (w: WindowSpec) => (w.startYear, w.endYear, w.name)
    val chain = configured.filterNot(_.name == baseline).sortBy(order)
    val years = yearly.sortBy(order)
    def consecutive(kind: String, ws: Vector[WindowSpec]) =
      ws.sliding(2).collect { case Seq(a, b) => Comparison(kind, a, b) }.toVector
    consecutive(ConsecutiveConfigured, chain) ++ consecutive(ConsecutiveYearly, years) ++
      base.toVector.flatMap(b => (chain ++ years).map(w => Comparison(AgainstBaseline, b, w)))

  private val comparisonSchema = new StructType()
    .add("comparisonName", DataTypes.StringType, false)
    .add("comparisonKind", DataTypes.StringType, false)
    .add("fromWindow", DataTypes.StringType, false)
    .add("toWindow", DataTypes.StringType, false)
    .add("fromStartYear", DataTypes.IntegerType, false)
    .add("fromEndYear", DataTypes.IntegerType, false)
    .add("toStartYear", DataTypes.IntegerType, false)
    .add("toEndYear", DataTypes.IntegerType, false)
    .add("fromLength", DataTypes.IntegerType, false)
    .add("toLength", DataTypes.IntegerType, false)
    .add("differentLength", BooleanType, false)
    .add("overlappingCoverage", BooleanType, false)
    .add("nestedCoverage", BooleanType, false)
    .add("likeForLike", BooleanType, false)
    .add("limitations", ArrayType(DataTypes.StringType, false), false)
    .add("inclusionRule", DataTypes.StringType, false)

  /** The comparisons as a small DataFrame, one row per pair. */
  def comparisonTable(spark: SparkSession, cs: Vector[Comparison]): DataFrame =
    spark.createDataFrame(
      cs.map(c =>
        Row(
          c.name,
          c.kind,
          c.from.name,
          c.to.name,
          c.from.startYear,
          c.from.endYear,
          c.to.startYear,
          c.to.endYear,
          c.fromLength,
          c.toLength,
          c.differentLength,
          c.overlappingCoverage,
          c.nestedCoverage,
          c.likeForLike,
          c.limitations,
          InclusionRule
        )
      ).asJava,
      comparisonSchema
    )

  private val measures = Seq(
    "distinctCoauthorCount",
    "averageCoauthorsPerPaper",
    "maximumCoauthorsOnOnePaper",
    "componentId",
    "componentSize",
    "communityId",
    "communitySize",
    "participationCoefficient",
    "distinctNeighbourCommunities"
  )

  /**
   * Per-researcher deltas of every comparison.
   *
   * @param metrics
   *   the merged metrics table: `(windowName, researcherId)` plus the [[measures]] columns
   * @param comparisons
   *   [[comparisonTable]] output
   */
  def deltas(metrics: DataFrame, comparisons: DataFrame): DataFrame =
    val m       = metrics.select((Seq("windowName", "researcherId") ++ measures).map(F.col)*)
    val largest = m
      .select("windowName", "componentId", "componentSize")
      .distinct()
      .withColumn(
        "rank",
        F.row_number()
          .over(
            Window
              .partitionBy("windowName")
              .orderBy(F.desc("componentSize"), F.asc("componentId"))
          )
      )
      .filter(F.col("rank") === 1)
      .select(F.col("windowName"), F.col("componentId").as("largestComponentId"))
    val withLargest = m
      .join(F.broadcast(largest), Seq("windowName"))
      .withColumn("inLargest", F.col("componentId") === F.col("largestComponentId"))
      .drop("largestComponentId")
    val cmp = F.broadcast(comparisons.select("comparisonName", "fromWindow", "toWindow"))
    def side(window: String, prefix: String): DataFrame =
      val cols = (measures :+ "inLargest").map(c => F.col(c).as(prefix + c.capitalize))
      cmp
        .join(withLargest.withColumnRenamed("windowName", window), Seq(window))
        .select((Seq(F.col("comparisonName"), F.col("researcherId")) ++ cols)*)
    val joined = side("fromWindow", "from")
      .withColumn("inFrom", F.lit(true))
      .join(
        side("toWindow", "to").withColumn("inTo", F.lit(true)),
        Seq("comparisonName", "researcherId"),
        "full_outer"
      )
    val both    = F.col("inFrom").isNotNull && F.col("inTo").isNotNull
    val pairKey = Seq("comparisonName", "fromCommunityId", "toCommunityId")
    val shared  = joined
      .filter(both)
      .groupBy(pairKey.map(F.col)*)
      .agg(F.count(F.lit(1)).as("pairMembers"))
    def delta(c: String): Column =
      F.when(both, F.col(s"to${c.capitalize}") - F.col(s"from${c.capitalize}"))
    val coFrom = (F.col("fromCommunitySize") - 1L).cast("long")
    val coTo   = (F.col("toCommunitySize") - 1L).cast("long")
    val inter  = (F.col("pairMembers") - 1L).cast("long")
    val union  = coFrom + coTo - inter
    joined
      .join(shared, pairKey, "left")
      .join(comparisons, Seq("comparisonName"))
      .select(
        F.col("comparisonName"),
        F.col("comparisonKind"),
        F.col("fromWindow"),
        F.col("toWindow"),
        F.col("researcherId"),
        F.when(both, F.lit("BOTH"))
          .when(F.col("inFrom").isNotNull, F.lit("FROM_ONLY"))
          .otherwise(F.lit("TO_ONLY"))
          .as("presence"),
        F.col("fromDistinctCoauthorCount"),
        F.col("toDistinctCoauthorCount"),
        delta("distinctCoauthorCount").as("distinctCoauthorDelta"),
        F.col("fromAverageCoauthorsPerPaper"),
        F.col("toAverageCoauthorsPerPaper"),
        delta("averageCoauthorsPerPaper").as("averageCoauthorsDelta"),
        F.col("fromMaximumCoauthorsOnOnePaper"),
        F.col("toMaximumCoauthorsOnOnePaper"),
        delta("maximumCoauthorsOnOnePaper").as("maximumCoauthorsDelta"),
        F.col("fromInLargest").as("fromInLargestComponent"),
        F.col("toInLargest").as("toInLargestComponent"),
        F.when(both && F.col("fromInLargest") && F.col("toInLargest"), F.lit("STAYED_IN"))
          .when(both && !F.col("fromInLargest") && F.col("toInLargest"), F.lit("ENTERED"))
          .when(both && F.col("fromInLargest") && !F.col("toInLargest"), F.lit("LEFT"))
          .when(both, F.lit("STAYED_OUT"))
          .as("largestComponentTransition"),
        F.col("fromComponentSize"),
        F.col("toComponentSize"),
        delta("componentSize").as("componentSizeDelta"),
        F.col("fromCommunityId"),
        F.col("toCommunityId"),
        F.when(both, coFrom).as("communityCoMembersFrom"),
        F.when(both, coTo).as("communityCoMembersTo"),
        F.when(both, inter).as("communityCoMembersShared"),
        F.when(both && union > 0L, inter.cast("double") / union.cast("double"))
          .as("communityJaccard"),
        F.col("fromParticipationCoefficient"),
        F.col("toParticipationCoefficient"),
        delta("participationCoefficient").as("participationDelta"),
        F.col("fromDistinctNeighbourCommunities"),
        F.col("toDistinctNeighbourCommunities"),
        delta("distinctNeighbourCommunities").as("neighbourCommunitiesDelta"),
        F.col("likeForLike"),
        F.col("limitations")
      )

  /** Delta columns summarized per comparison in the run summary. */
  val DeltaColumns: Seq[String] = Seq(
    "distinctCoauthorDelta",
    "averageCoauthorsDelta",
    "maximumCoauthorsDelta",
    "componentSizeDelta",
    "communityJaccard",
    "participationDelta",
    "neighbourCommunitiesDelta"
  )
