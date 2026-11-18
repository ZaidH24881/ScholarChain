package scholarchain.spark

import org.apache.spark.sql.{DataFrame, Row, SparkSession, functions as F}
import org.apache.spark.sql.types.{DataTypes, StructType}
import scala.jdk.CollectionConverters.*
import scholarchain.core.RecordKind

/**
 * Job 2: the temporal weighted coauthorship graph.
 *
 * '''Pair-work table''' (`coauthor-pair-works`, the stable pointer to every supporting work): one
 * row per logical `(researcherA, researcherB, workId)` with `researcherA < researcherB` (ordinal),
 * the canonical work's `year` (null when unknown), and `pairSource`. It is built from:
 *
 *   1. `MENTION_PAIR`: every Hadoop mention-pair candidate mapped onto canonical researchers (via
 *      mention resolution) and canonical works (via work resolution). Pairs whose two mentions
 *      resolve to one researcher are self-pairs and are dropped (counted). Pair order is
 *      canonicalized with `least`/`greatest`. Duplicates (the same researcher pair from several
 *      mention pairs of one work, for example after a merge or from two source records of the same
 *      work) are collapsed, so each logical `(pair, work)` counts once.
 *   2. `TEAM_EXPANSION`: for canonical works with more than one source record or member work ID,
 *      all pairs of the resolved team. Hadoop expands each source record's team separately, so two
 *      researchers who appear only on different source records of one canonical work would
 *      otherwise never form a pair. When both sources produce a pair, `MENTION_PAIR` is kept.
 *
 * With both sources the pair set equals the full expansion of every resolved team, which makes
 * `W_r = T_r` an exact invariant of job 3 (checked there).
 *
 * '''Edges''' (`coauthor-edges`, core `CoauthorEdge`): for each configured window and pair, over
 * the pair-works whose year lies in the window (inclusive bounds):
 *
 *   - `jointPublicationCount`: number of distinct supporting works
 *   - `collaborationSpan`: first and last collaboration year (inside the window)
 *   - `weight = jointPublicationCount` (as a double), the spec's `W_r` edge weight
 *   - `representativeWorkIds`: up to `representativeWorkIdCap` supporting works, most recent year
 *     first, ties by work ID; the full list is in the pair-work table, named by the edge's
 *     `provenance.sourceRecordId` (`coauthor-pair-works/researcherA=<a>/researcherB=<b>`) plus the
 *     window bounds
 *   - `edgeId`: core `CoauthorEdgeId` over the pair, window, and record policy version
 *
 * Works without a year are in the pair-work table but in no window (counted in the summary).
 *
 * Shuffle boundaries: the two mention-resolution joins (by mention ID), the work-resolution and
 * work-year joins (by work ID), the team self-join (by work ID, multi-record works only), the
 * de-duplicating `groupBy(a, b, workId)`, and the per-window `groupBy(window, a, b)`. The window
 * table is tiny and broadcast, so assigning rows to windows does not shuffle.
 */
object CoauthorGraph:

  final case class Output(
      pairWorks: DataFrame,
      edges: DataFrame,
      violations: DataFrame,
      stats: DataFrame
  )

  val PairWorkSchemaVersion: String = "coauthor-pair-work-v1"
  val MentionPair: String           = "MENTION_PAIR"
  val TeamExpansion: String         = "TEAM_EXPANSION"

  /** The configured windows as a small DataFrame `(windowName, startYear, endYear)`. */
  def windows(spark: SparkSession, spec: RunSpec): DataFrame =
    val schema = new StructType()
      .add("windowName", DataTypes.StringType, false)
      .add("startYear", DataTypes.IntegerType, false)
      .add("endYear", DataTypes.IntegerType, false)
    val rows = spec.windows.map(w => Row(w.name, w.startYear, w.endYear))
    spark.createDataFrame(rows.asJava, schema)

  /** Rows of `df` (with a nullable int `year`) joined to every window that contains the year. */
  def inWindows(df: DataFrame, windowsDf: DataFrame): DataFrame =
    df.filter(F.col("year").isNotNull)
      .join(
        F.broadcast(windowsDf),
        F.col("year") >= F.col("startYear") && F.col("year") <= F.col("endYear")
      )

  /**
   * @param mentionPairs
   *   Hadoop mention-pair candidates
   * @param mentionResolution
   *   `(mentionId, researcherId)`
   * @param workResolution
   *   `(workId, canonicalWorkId)`
   * @param works
   *   canonical works `(workId, year, sourceRecordCount, memberWorkIds)`
   * @param teams
   *   publication teams `(workId, researcherIds)`
   */
  def build(
      spark: SparkSession,
      mentionPairs: DataFrame,
      mentionResolution: DataFrame,
      workResolution: DataFrame,
      works: DataFrame,
      teams: DataFrame,
      ctx: RunContext
  ): Output =
    val ma =
      mentionResolution.select(F.col("mentionId").as("mentionA"), F.col("researcherId").as("ra"))
    val mb =
      mentionResolution.select(F.col("mentionId").as("mentionB"), F.col("researcherId").as("rb"))
    val mapped = mentionPairs
      .select(
        F.col("mentionA"),
        F.col("mentionB"),
        F.col("workId"),
        F.col("provenance.sourceRecordId").as("sourceRecordId")
      )
      .join(ma, Seq("mentionA"), "left")
      .join(mb, Seq("mentionB"), "left")
      .join(workResolution.select("workId", "canonicalWorkId"), Seq("workId"), "left")
      .checkpoint(true) // reused by the violations, the pair set, and the statistics

    val unknownMention = F.col("ra").isNull || F.col("rb").isNull
    val unknownWork    = F.col("canonicalWorkId").isNull
    val violations     = Violations.rows(
      mapped.filter(unknownMention || unknownWork),
      F.when(unknownMention, F.lit("PAIR_UNKNOWN_MENTION")).otherwise(F.lit("PAIR_UNKNOWN_WORK")),
      "MENTION_PAIR",
      F.col("workId"),
      F.col("mentionA"),
      F.col("mentionB"),
      Violations.none,
      Violations.none,
      F.col("sourceRecordId"),
      "EXCLUDED"
    )
    val valid   = mapped.filter(!(unknownMention || unknownWork))
    val nonSelf = valid
      .filter(F.col("ra") =!= F.col("rb"))
      .select(
        F.least(F.col("ra"), F.col("rb")).as("researcherA"),
        F.greatest(F.col("ra"), F.col("rb")).as("researcherB"),
        F.col("canonicalWorkId").as("workId"),
        F.lit(MentionPair).as("pairSource")
      )

    val multiRecord = works
      .filter(F.col("sourceRecordCount") > 1 || F.size(F.col("memberWorkIds")) > 1)
      .select("workId")
    val members = teams
      .join(multiRecord, Seq("workId"), "left_semi")
      .select(F.col("workId"), F.explode(F.col("researcherIds")).as("r"))
    val expanded = members
      .withColumnRenamed("r", "researcherA")
      .join(members.withColumnRenamed("r", "researcherB"), Seq("workId"))
      .filter(F.col("researcherA") < F.col("researcherB"))
      .select(
        F.col("researcherA"),
        F.col("researcherB"),
        F.col("workId"),
        F.lit(TeamExpansion).as("pairSource")
      )

    val pairWorks = nonSelf
      .union(expanded)
      .groupBy("researcherA", "researcherB", "workId")
      .agg(F.min("pairSource").as("pairSource"))
      .join(works.select("workId", "year"), Seq("workId"))
      .select(
        F.lit(PairWorkSchemaVersion).as("schemaVersion"),
        F.col("researcherA"),
        F.col("researcherB"),
        F.col("workId"),
        F.col("year"),
        F.col("pairSource")
      )

    val stats = mapped.agg(
      F.count(F.lit(1)).as("mentionPairRows"),
      F.sum(F.when(unknownMention, 1).otherwise(0)).cast("long").as("unknownMentionPairs"),
      F.sum(F.when(!unknownMention && unknownWork, 1).otherwise(0))
        .cast("long")
        .as("unknownWorkPairs"),
      F.sum(F.when(!(unknownMention || unknownWork) && F.col("ra") === F.col("rb"), 1).otherwise(0))
        .cast("long")
        .as("selfPairsDropped"),
      F.sum(F.when(!(unknownMention || unknownWork) && F.col("ra") =!= F.col("rb"), 1).otherwise(0))
        .cast("long")
        .as("mappedNonSelfPairRows")
    )

    Output(pairWorks, edges(spark, pairWorks, ctx), violations, stats)

  /** Aggregate pair-works into one edge per window and pair (see the object documentation). */
  def edges(spark: SparkSession, pairWorks: DataFrame, ctx: RunContext): DataFrame =
    val edgeVersion = RecordKind.CoauthorEdge.current
    val cap         = ctx.spec.representativeWorkIdCap
    inWindows(pairWorks, windows(spark, ctx.spec))
      .groupBy("windowName", "startYear", "endYear", "researcherA", "researcherB")
      .agg(
        F.count(F.lit(1)).as("jointPublicationCount"),
        F.min("year").as("firstYear"),
        F.max("year").as("lastYear"),
        F.slice(
          F.array_sort(F.collect_list(F.struct(F.negate(F.col("year")).as("k"), F.col("workId")))),
          1,
          cap
        ).getField("workId")
          .as("representativeWorkIds")
      )
      .select(
        F.lit(edgeVersion).as("schemaVersion"),
        SparkIds
          .coauthorEdgeId(
            F.col("researcherA"),
            F.col("researcherB"),
            F.col("startYear"),
            F.col("endYear"),
            F.lit(ctx.recordPolicyVersion)
          )
          .as("edgeId"),
        F.col("researcherA"),
        F.col("researcherB"),
        F.struct(F.col("startYear"), F.col("endYear")).as("window"),
        F.col("jointPublicationCount"),
        F.struct(F.col("firstYear").as("startYear"), F.col("lastYear").as("endYear"))
          .as("collaborationSpan"),
        F.col("jointPublicationCount").cast("double").as("weight"),
        F.col("representativeWorkIds"),
        ctx
          .derivedProvenance(
            F.concat(
              F.lit("coauthor-pair-works/researcherA="),
              F.col("researcherA"),
              F.lit("/researcherB="),
              F.col("researcherB")
            ),
            edgeVersion
          )
          .as("provenance"),
        // Partition column of the written table (extension; the window bounds are in `window`).
        F.col("windowName")
      )
