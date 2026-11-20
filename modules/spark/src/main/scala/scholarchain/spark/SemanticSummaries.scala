package scholarchain.spark

import org.apache.spark.sql.{Column, DataFrame, functions as F}
import org.apache.spark.sql.expressions.Window
import scholarchain.core.{RecordKind, SourceType, SummaryKind}

/**
 * Job 10: semantic-context preparation. Renders core `SemanticSummary` texts for a bounded,
 * configured selection ([[SummarySpec]]) with Spark SQL string functions, from versioned templates.
 *
 * '''Rules.'''
 *   - Every number in a text is rendered from a computed column (integers as decimal text, doubles
 *     with a fixed number of decimals, `format_string` with `Locale.US`), and every record a number
 *     comes from is named in `evidenceIds`. The tests recompute every rendered number from the
 *     source tables.
 *   - Source text (titles and names) is untrusted data ([[clean]]): control, format, and line or
 *     paragraph separator characters become spaces, white space is collapsed, double quotes become
 *     single quotes, and the result is cut to the configured number of code points. It is only ever
 *     concatenated as a value, inside double quotes, never used as a format string or template, so
 *     it cannot act as a template directive. Numbers inside quoted source text are part of that
 *     text, not rendered numbers.
 *   - The text length is checked against the configured bound (`maxTextCodePoints`, at most
 *     `SemanticSummary.MaxTextCodePoints`); the bounded inputs keep every text far below it, and a
 *     longer text would be counted by the job as an invariant failure.
 *
 * '''Templates and selection''' (window kinds per configured summary window):
 *   - `RESEARCHER_PROFILE` ([[ProfileTemplate]]): researchers of the window's largest component
 *     (largest size, ties: smallest component ID), most publications first, then ID; measures
 *     `P_r, C_r, T_r, A_r, M_r, W_r`, component and community size, coreness, and participation
 *     coefficient (each shown only when present), and the most recent works. Evidence: the metrics
 *     row key, the researcher, component, and community IDs, and the listed works.
 *   - `COMMUNITY` ([[CommunityTemplate]]): the largest communities; size, internal edges and
 *     weight, degree sum, and the members with the most coauthors. Evidence: the community row key,
 *     the community ID, and the listed members and their metrics row keys.
 *   - `COLLABORATION_PATH` ([[PathTemplate]]): found benchmark paths with at least one hop; each
 *     hop's endpoints and joint publication count. Evidence: the path result ID, the endpoint
 *     researchers, and each hop's coauthor edge ID.
 *   - `WORK` ([[WorkTemplate]], no window): the works with the largest resolved team, then the most
 *     recent, then work ID; year, venue, team size, the first listed authors, and topics. Evidence:
 *     the work, venue, listed authors, and topics.
 *   - `TOPIC` ([[TopicTemplate]], no window): topics with the most linked works; linked works,
 *     distinct authors, and example works. Evidence: the topic and the listed works.
 */
object SemanticSummaries:

  val ProfileTemplate: String   = "researcher-profile-v1"
  val CommunityTemplate: String = "community-summary-v1"
  val PathTemplate: String      = "collaboration-path-v1"
  val WorkTemplate: String      = "work-summary-v1"
  val TopicTemplate: String     = "topic-summary-v1"

  val SummaryVersion: String = RecordKind.SemanticSummary.current

  /** Untrusted text made safe for a template slot (see the object documentation). */
  def clean(text: Column, maxCodePoints: Int): Column =
    val spaced  = F.regexp_replace(text, "[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", " ")
    val quotes  = F.regexp_replace(spaced, "\"", "'")
    val single  = F.trim(F.regexp_replace(quotes, "\\s+", " "))
    val bounded = F.trim(F.substring(single, 1, maxCodePoints))
    F.when(bounded.isNull || bounded === "", F.lit("[untitled]")).otherwise(bounded)

  private def q(c: Column): Column           = F.concat(F.lit("\""), c, F.lit("\""))
  private def int(c: Column): Column         = c.cast("long").cast("string")
  private def dec(c: Column, d: Int): Column = F.format_string(s"%.${d}f", c)
  private def windowText: Column             =
    F.concat(
      F.lit("in window "),
      q(F.col("windowName")),
      F.lit(" (years "),
      int(F.col("window.startYear")),
      F.lit(" to "),
      int(F.col("window.endYear")),
      F.lit(")")
    )

  /** Decimals of rendered doubles: averages and degrees, and participation coefficients. */
  val AverageDecimals: Int       = 2
  val ParticipationDecimals: Int = 3

  /**
   * @param metrics
   *   the merged metrics table (with `window`, `componentSize`, `communitySize`,
   *   `participationCoefficient`)
   * @param researchers
   *   canonical researchers
   * @param works
   *   canonical works
   * @param authored
   *   AUTHORED rows
   * @param teams
   *   publication teams
   * @param communities
   *   job 6 community table
   * @param pathResults
   *   contract path results ([[Export.paths]]: `pathResultId`, core `status`, `windowName`)
   * @param pathHops
   *   contract path hops ([[Export.paths]])
   * @param venues
   *   canonical venues
   * @param topics
   *   canonical topics
   * @param topicLinks
   *   `(workId, topicId)` on canonical works
   */
  final case class Inputs(
      metrics: DataFrame,
      researchers: DataFrame,
      works: DataFrame,
      authored: DataFrame,
      teams: DataFrame,
      communities: DataFrame,
      pathResults: DataFrame,
      pathHops: DataFrame,
      venues: DataFrame,
      topics: DataFrame,
      topicLinks: DataFrame
  )

  /** Common columns of every kind before hashing. */
  private val Shape = Seq(
    "summaryKind",
    "subjectIds",
    "windowName",
    "window",
    "templateVersion",
    "text",
    "evidenceIds",
    "summaryId",
    "sourceRecordId"
  )

  private def ranked(df: DataFrame, partition: Seq[String], order: Column*): DataFrame =
    df.withColumn(
      "__rank",
      F.row_number().over(Window.partitionBy(partition.map(F.col)*).orderBy(order*))
    )

  /**
   * The first `k` rows of `df` in `order`, as a distributed top-K (Phase 11, B03b-3).
   *
   * `orderBy(order).limit(k)` is planned as `TakeOrderedAndProject`: every partition keeps only its
   * own first `k` rows, and only those (at most `k` per partition) are merged in one task. It
   * replaces `row_number()` over an unpartitioned window followed by `rank <= k`, which moves every
   * row of `df` into a single partition and task before ranking.
   *
   * The selection and its order are identical to the window form whenever `order` is a total order
   * on the rows, which every caller guarantees by ending `order` with a unique key (for example
   * `workId` or `topicId`): both take the first `k` rows of the same sort, with the same null
   * ordering (`desc` is nulls last, `asc` nulls first). `k = 0` selects nothing in both forms. The
   * result is not cached; callers only join it.
   */
  def topK(df: DataFrame, k: Int, order: Column*): DataFrame =
    require(k >= 0, s"k must be >= 0, was $k")
    df.orderBy(order*).limit(k)

  /** Selection order of `WORK` summaries: largest team, then most recent, then work ID (unique). */
  def WorkOrder: Seq[Column] =
    Seq(F.desc("teamSize"), F.desc_nulls_last("year"), F.asc("workId"))

  /** Selection order of `TOPIC` summaries: most linked works, then topic ID (unique). */
  def TopicOrder: Seq[Column] = Seq(F.desc("linkedWorks"), F.asc("topicId"))

  /** A sorted, bounded list of structs per key; `order` is the first struct field. */
  private def topList(df: DataFrame, keys: Seq[String], limit: Int, fields: Column*): DataFrame =
    df.withColumn("__item", F.struct(fields*))
      .groupBy(keys.map(F.col)*)
      .agg(F.slice(F.array_sort(F.collect_list(F.col("__item"))), 1, limit).as("items"))

  def build(in: Inputs, spec: SummarySpec, ctx: RunContext): DataFrame =
    val inWindows = F.col("windowName").isin(spec.windows*)
    val names     = in.researchers.select(
      F.col("researcherId"),
      clean(F.col("displayName"), spec.nameMaxCodePoints).as("name")
    )
    val titles = in.works.select(
      F.col("workId"),
      clean(F.col("title"), spec.titleMaxCodePoints).as("title"),
      F.col("year"),
      F.col("venueId")
    )
    val metrics = in.metrics.filter(inWindows)

    // ---- RESEARCHER_PROFILE ----------------------------------------------------------------------
    val largest = ranked(
      metrics.select("windowName", "componentId", "componentSize").distinct(),
      Seq("windowName"),
      F.desc("componentSize"),
      F.asc("componentId")
    ).filter(F.col("__rank") === 1).select("windowName", "componentId")
    val profiled = ranked(
      metrics.join(largest, Seq("windowName", "componentId"), "left_semi"),
      Seq("windowName"),
      F.desc("publicationCount"),
      F.asc("researcherId")
    ).filter(F.col("__rank") <= spec.researcherProfileLimit).drop("__rank")
    val recent = topList(
      in.authored
        .select("researcherId", "workId")
        .distinct()
        .join(titles, Seq("workId"))
        .join(
          profiled.select(F.col("windowName"), F.col("researcherId"), F.col("window")),
          Seq("researcherId")
        )
        .filter(
          F.col("year") >= F.col("window.startYear") && F.col("year") <= F.col("window.endYear")
        ),
      Seq("windowName", "researcherId"),
      spec.listLimit,
      F.negate(F.col("year")).as("k"),
      F.col("workId"),
      F.col("title"),
      F.col("year")
    )
    val profiles = profiled
      .join(names, Seq("researcherId"))
      .join(recent, Seq("windowName", "researcherId"), "left")
      .select(
        F.lit(SummaryKind.ResearcherProfile.wire).as("summaryKind"),
        F.array(F.col("researcherId")).as("subjectIds"),
        F.col("windowName"),
        F.col("window"),
        F.lit(ProfileTemplate).as("templateVersion"),
        F.concat_ws(
          "",
          F.lit("Researcher profile of "),
          q(F.col("name")),
          F.lit(" "),
          windowText,
          F.lit(": "),
          int(F.col("publicationCount")),
          F.lit(" publications, "),
          int(F.col("distinctCoauthorCount")),
          F.lit(" distinct coauthors, "),
          int(F.col("totalCoauthorOccurrences")),
          F.lit(" coauthor occurrences, "),
          dec(F.col("averageCoauthorsPerPaper"), AverageDecimals),
          F.lit(" average coauthors per paper, largest team with "),
          int(F.col("maximumCoauthorsOnOnePaper")),
          F.lit(" coauthors, weighted degree "),
          dec(F.col("weightedDegree"), AverageDecimals),
          F.lit(". Member of the largest connected component of the window ("),
          int(F.col("componentSize")),
          F.lit(" researchers) and of a label-propagation community of "),
          int(F.col("communitySize")),
          F.lit(" researchers"),
          F.when(
            F.col("coreness").isNotNull,
            F.concat(F.lit("; coreness "), int(F.col("coreness")))
          ),
          F.when(
            F.col("participationCoefficient").isNotNull,
            F.concat(
              F.lit("; participation coefficient "),
              dec(F.col("participationCoefficient"), ParticipationDecimals)
            )
          ),
          F.lit("."),
          F.when(
            F.size(F.col("items")) > 0,
            F.concat(
              F.lit(" Recent works: "),
              F.array_join(
                F.transform(
                  F.col("items"),
                  x =>
                    F.concat(
                      q(x.getField("title")),
                      F.lit(" ("),
                      int(x.getField("year")),
                      F.lit(")")
                    )
                ),
                "; "
              ),
              F.lit(".")
            )
          )
        ).as("text"),
        F.array_distinct(
          F.concat(
            F.array(
              F.concat(
                F.lit("researcher-metrics/"),
                F.col("windowName"),
                F.lit("/"),
                F.col("researcherId")
              ),
              F.col("researcherId"),
              F.col("componentId"),
              F.col("communityId")
            ),
            F.coalesce(
              F.col("items").getField("workId"),
              F.array().cast("array<string>")
            )
          )
        ).as("evidenceIds"),
        SparkIds
          .semanticSummaryId(
            SummaryKind.ResearcherProfile,
            Seq(F.col("researcherId")),
            Some((F.col("window.startYear"), F.col("window.endYear"))),
            ProfileTemplate
          )
          .as("summaryId"),
        F.concat(
          F.lit("researcher-metrics/"),
          F.col("windowName"),
          F.lit("/"),
          F.col("researcherId")
        ).as("sourceRecordId")
      )

    // ---- COMMUNITY ---------------------------------------------------------------------------
    val chosenCommunities = ranked(
      in.communities.filter(inWindows),
      Seq("windowName"),
      F.desc("communitySize"),
      F.asc("communityId")
    ).filter(F.col("__rank") <= spec.communityLimit).drop("__rank")
    val leaders = topList(
      metrics
        .select("windowName", "researcherId", "communityId", "distinctCoauthorCount")
        .join(
          chosenCommunities.select("windowName", "communityId"),
          Seq("windowName", "communityId")
        )
        .join(names, Seq("researcherId")),
      Seq("windowName", "communityId"),
      spec.listLimit,
      F.negate(F.col("distinctCoauthorCount")).as("k"),
      F.col("researcherId"),
      F.col("name"),
      F.col("distinctCoauthorCount").as("coauthors"),
      F.col("windowName").as("w")
    )
    val communities = chosenCommunities
      .join(leaders, Seq("windowName", "communityId"), "left")
      .select(
        F.lit(SummaryKind.Community.wire).as("summaryKind"),
        F.array(F.col("communityId")).as("subjectIds"),
        F.col("windowName"),
        F.col("window"),
        F.lit(CommunityTemplate).as("templateVersion"),
        F.concat_ws(
          "",
          F.lit("Collaboration community "),
          windowText,
          F.lit(", found by label propagation: "),
          int(F.col("communitySize")),
          F.lit(" researchers, "),
          int(F.col("internalEdges")),
          F.lit(" internal coauthor edges with total weight "),
          dec(F.col("internalWeight"), AverageDecimals),
          F.lit(", member degree sum "),
          int(F.col("degreeSum")),
          F.lit("."),
          F.when(
            F.size(F.col("items")) > 0,
            F.concat(
              F.lit(" Members with the most coauthors: "),
              F.array_join(
                F.transform(
                  F.col("items"),
                  x =>
                    F.concat(
                      q(x.getField("name")),
                      F.lit(" ("),
                      int(x.getField("coauthors")),
                      F.lit(" coauthors)")
                    )
                ),
                "; "
              ),
              F.lit(".")
            )
          )
        ).as("text"),
        F.array_distinct(
          F.concat(
            F.array(
              F.concat(
                F.lit("communities/"),
                F.col("windowName"),
                F.lit("/"),
                F.col("communityId")
              ),
              F.col("communityId")
            ),
            F.coalesce(F.col("items").getField("researcherId"), F.array().cast("array<string>")),
            F.coalesce(
              F.transform(
                F.col("items"),
                x =>
                  F.concat(
                    F.lit("researcher-metrics/"),
                    x.getField("w"),
                    F.lit("/"),
                    x.getField("researcherId")
                  )
              ),
              F.array().cast("array<string>")
            )
          )
        ).as("evidenceIds"),
        SparkIds
          .semanticSummaryId(
            SummaryKind.Community,
            Seq(F.col("communityId")),
            Some((F.col("window.startYear"), F.col("window.endYear"))),
            CommunityTemplate
          )
          .as("summaryId"),
        F.concat(F.lit("communities/"), F.col("windowName"), F.lit("/"), F.col("communityId"))
          .as("sourceRecordId")
      )

    // ---- COLLABORATION_PATH ------------------------------------------------------------------
    val found = ranked(
      in.pathResults.filter(
        inWindows && F.col("status") === PathAnalysis.Found && F.col("pathLength") >= 1
      ),
      Seq("windowName"),
      F.asc("pairId")
    ).filter(F.col("__rank") <= spec.pathLimit).drop("__rank")
    val hopText = in.pathHops
      .join(found.select("pathResultId"), Seq("pathResultId"), "left_semi")
      .join(
        names.select(F.col("researcherId").as("fromResearcherId"), F.col("name").as("fromName")),
        Seq("fromResearcherId")
      )
      .join(
        names.select(F.col("researcherId").as("toResearcherId"), F.col("name").as("toName")),
        Seq("toResearcherId")
      )
      .groupBy("pathResultId")
      .agg(
        F.array_sort(
          F.collect_list(
            F.struct(
              F.col("hopIndex"),
              F.col("fromName"),
              F.col("toName"),
              F.col("jointPublicationCount"),
              F.col("edgeId")
            )
          )
        ).as("items")
      )
    val paths = found
      .join(hopText, Seq("pathResultId"))
      .join(
        names
          .select(F.col("researcherId").as("sourceResearcherId"), F.col("name").as("sourceName")),
        Seq("sourceResearcherId")
      )
      .join(
        names
          .select(F.col("researcherId").as("targetResearcherId"), F.col("name").as("targetName")),
        Seq("targetResearcherId")
      )
      .select(
        F.lit(SummaryKind.CollaborationPath.wire).as("summaryKind"),
        F.array(F.col("sourceResearcherId"), F.col("targetResearcherId")).as("subjectIds"),
        F.col("windowName"),
        F.col("window"),
        F.lit(PathTemplate).as("templateVersion"),
        F.concat_ws(
          "",
          F.lit("Shortest collaboration path "),
          windowText,
          F.lit(" from "),
          q(F.col("sourceName")),
          F.lit(" to "),
          q(F.col("targetName")),
          F.lit(": "),
          int(F.col("pathLength")),
          F.lit(" hops. "),
          F.array_join(
            F.transform(
              F.col("items"),
              x =>
                F.concat(
                  F.lit("Hop "),
                  int(x.getField("hopIndex")),
                  F.lit(": "),
                  q(x.getField("fromName")),
                  F.lit(" and "),
                  q(x.getField("toName")),
                  F.lit(", "),
                  int(x.getField("jointPublicationCount")),
                  F.lit(" joint publications.")
                )
            ),
            " "
          )
        ).as("text"),
        F.array_distinct(
          F.concat(
            F.array(
              F.col("pathResultId"),
              F.col("sourceResearcherId"),
              F.col("targetResearcherId")
            ),
            F.col("items").getField("edgeId")
          )
        ).as("evidenceIds"),
        SparkIds
          .semanticSummaryId(
            SummaryKind.CollaborationPath,
            Seq(F.col("sourceResearcherId"), F.col("targetResearcherId")),
            Some((F.col("window.startYear"), F.col("window.endYear"))),
            PathTemplate
          )
          .as("summaryId"),
        F.col("pathResultId").as("sourceRecordId")
      )

    // ---- WORK --------------------------------------------------------------------------------
    val chosenWorks = topK(
      in.teams
        .select("workId", "teamSize", "researcherIds")
        .join(titles, Seq("workId")),
      spec.workLimit,
      WorkOrder*
    )
    val workAuthors = topList(
      chosenWorks
        .select(
          F.col("workId"),
          F.posexplode(F.col("researcherIds")).as(Seq("pos", "researcherId"))
        )
        .join(names, Seq("researcherId")),
      Seq("workId"),
      spec.listLimit,
      F.col("pos"),
      F.col("researcherId"),
      F.col("name")
    ).withColumnRenamed("items", "authors")
    val workTopics = topList(
      in.topicLinks
        .join(chosenWorks.select("workId"), Seq("workId"), "left_semi")
        .join(
          in.topics
            .select(F.col("topicId"), clean(F.col("name"), spec.nameMaxCodePoints).as("name")),
          Seq("topicId")
        ),
      Seq("workId"),
      spec.listLimit,
      F.col("topicId"),
      F.col("name")
    ).withColumnRenamed("items", "topicItems")
    val venueNames =
      in.venues.select(
        F.col("venueId"),
        clean(F.col("name"), spec.nameMaxCodePoints).as("venueName")
      )
    val worksOut = chosenWorks
      .join(workAuthors, Seq("workId"), "left")
      .join(workTopics, Seq("workId"), "left")
      .join(venueNames, Seq("venueId"), "left")
      .select(
        F.lit(SummaryKind.Work.wire).as("summaryKind"),
        F.array(F.col("workId")).as("subjectIds"),
        F.lit(null).cast("string").as("windowName"),
        F.lit(null)
          .cast("struct<startYear:int,endYear:int>")
          .as("window"),
        F.lit(WorkTemplate).as("templateVersion"),
        F.concat_ws(
          "",
          F.lit("Work "),
          q(F.col("title")),
          F.when(F.col("year").isNotNull, F.concat(F.lit(" ("), int(F.col("year")), F.lit(")")))
            .otherwise(F.lit(" (year unknown)")),
          F.when(
            F.col("venueName").isNotNull,
            F.concat(F.lit(", published in "), q(F.col("venueName")))
          ),
          F.lit(", with "),
          int(F.col("teamSize")),
          F.lit(" resolved authors"),
          F.when(
            F.size(F.col("authors")) > 0,
            F.concat(
              F.lit(", including "),
              F.array_join(F.transform(F.col("authors"), x => q(x.getField("name"))), ", ")
            )
          ),
          F.lit("."),
          F.when(
            F.size(F.col("topicItems")) > 0,
            F.concat(
              F.lit(" Topics: "),
              F.array_join(F.transform(F.col("topicItems"), x => q(x.getField("name"))), ", "),
              F.lit(".")
            )
          )
        ).as("text"),
        F.array_distinct(
          F.concat(
            F.array(F.col("workId")),
            F.when(F.col("venueName").isNotNull, F.array(F.col("venueId")))
              .otherwise(F.array().cast("array<string>")),
            F.coalesce(F.col("authors").getField("researcherId"), F.array().cast("array<string>")),
            F.coalesce(F.col("topicItems").getField("topicId"), F.array().cast("array<string>"))
          )
        ).as("evidenceIds"),
        SparkIds
          .semanticSummaryId(SummaryKind.Work, Seq(F.col("workId")), None, WorkTemplate)
          .as("summaryId"),
        F.col("workId").as("sourceRecordId")
      )

    // ---- TOPIC -------------------------------------------------------------------------------
    val topicStats = in.topicLinks
      .select("workId", "topicId")
      .distinct()
      .join(in.authored.select("workId", "researcherId"), Seq("workId"), "left")
      .groupBy("topicId")
      .agg(
        F.count_distinct(F.col("workId")).as("linkedWorks"),
        F.count_distinct(F.col("researcherId")).as("authors")
      )
    val chosenTopics = topK(
      topicStats
        .join(
          in.topics
            .select(F.col("topicId"), clean(F.col("name"), spec.nameMaxCodePoints).as("name")),
          Seq("topicId")
        ),
      spec.topicLimit,
      TopicOrder*
    )
    val topicWorks = topList(
      in.topicLinks
        .select("workId", "topicId")
        .distinct()
        .join(chosenTopics.select("topicId"), Seq("topicId"), "left_semi")
        .join(titles, Seq("workId")),
      Seq("topicId"),
      spec.listLimit,
      F.coalesce(F.negate(F.col("year")), F.lit(Int.MaxValue)).as("k"),
      F.col("workId"),
      F.col("title"),
      F.col("year")
    )
    val topicsOut = chosenTopics
      .join(topicWorks, Seq("topicId"), "left")
      .select(
        F.lit(SummaryKind.Topic.wire).as("summaryKind"),
        F.array(F.col("topicId")).as("subjectIds"),
        F.lit(null).cast("string").as("windowName"),
        F.lit(null).cast("struct<startYear:int,endYear:int>").as("window"),
        F.lit(TopicTemplate).as("templateVersion"),
        F.concat_ws(
          "",
          F.lit("Topic "),
          q(F.col("name")),
          F.lit(": "),
          int(F.col("linkedWorks")),
          F.lit(" linked works with "),
          int(F.col("authors")),
          F.lit(" distinct resolved authors."),
          F.when(
            F.size(F.col("items")) > 0,
            F.concat(
              F.lit(" Example works: "),
              F.array_join(
                F.transform(
                  F.col("items"),
                  x =>
                    F.concat(
                      q(x.getField("title")),
                      F.when(
                        x.getField("year").isNotNull,
                        F.concat(F.lit(" ("), int(x.getField("year")), F.lit(")"))
                      ).otherwise(F.lit(" (year unknown)"))
                    )
                ),
                "; "
              ),
              F.lit(".")
            )
          )
        ).as("text"),
        F.array_distinct(
          F.concat(
            F.array(F.col("topicId")),
            F.coalesce(F.col("items").getField("workId"), F.array().cast("array<string>"))
          )
        ).as("evidenceIds"),
        SparkIds
          .semanticSummaryId(SummaryKind.Topic, Seq(F.col("topicId")), None, TopicTemplate)
          .as("summaryId"),
        F.col("topicId").as("sourceRecordId")
      )

    val all = Seq(profiles, communities, paths, worksOut, topicsOut)
      .map(_.select(Shape.map(F.col)*))
      .reduce(_ unionByName _)
    val hash = SparkIds.contentHash(F.col("text"))
    all.select(
      F.lit(SummaryVersion).as("schemaVersion"),
      F.col("summaryId"),
      F.col("summaryKind"),
      F.col("subjectIds"),
      F.col("window"),
      F.col("templateVersion"),
      F.col("text"),
      hash.as("contentHash"),
      F.col("evidenceIds"),
      ctx
        .provenance(
          F.lit(SourceType.ScholarChain.wire),
          F.col("sourceRecordId"),
          SummaryVersion,
          hash
        )
        .as("provenance"),
      // Partition column of the written table (null for summaries without a window).
      F.col("windowName")
    )
