package scholarchain.spark

import org.apache.spark.sql.{DataFrame, SparkSession, functions as F}

/**
 * Job 3: collaboration breadth and team-size measures per researcher and window.
 *
 * Population: a researcher has a row for window `w` when it has at least one AUTHORED work whose
 * canonical year lies in `w` (inclusive bounds). Works without a year are in no window. Let
 * `W(r, w)` be the set of distinct canonical works of `r` in `w`, and `n(p)` the resolved team size
 * of work `p` (distinct canonical researchers on `p`, from the publication-team table). Two
 * mentions of `r` on one work count once.
 *
 *   - `P_r` (`publicationCount`) = `|W(r, w)|`. Solo papers (`n(p) = 1`) count.
 *   - `T_r` (`totalCoauthorOccurrences`) = sum over `p` in `W(r, w)` of `n(p) - 1`. A solo paper
 *     adds 0.
 *   - `A_r` (`averageCoauthorsPerPaper`) = `T_r / P_r`, including solo papers in `P_r`.
 *   - `M_r` (`maximumCoauthorsOnOnePaper`) = max over `p` in `W(r, w)` of `n(p) - 1` (0 when every
 *     paper is solo).
 *   - `maximumTeamWorkIds`: every work of `W(r, w)` with `n(p) - 1 = M_r` (all ties), sorted by
 *     work ID, capped at `maximumTeamWorkIdCap`; `maximumTeamWorkCount` (extension column) is the
 *     uncapped number of tied works, so a truncated list is visible.
 *   - `C_r` (`distinctCoauthorCount`) = number of distinct researchers sharing an edge with `r` in
 *     window `w` (the degree in the window graph).
 *   - `W_r` (`weightedDegree`) = sum of the weights of `r`'s edges in `w`, with weight = joint
 *     publication count. Because the pair-work table is the full expansion of every resolved team,
 *     `W_r = T_r` holds exactly; the run checks it as an invariant (a difference means inconsistent
 *     inputs, for example a mention pair whose mention has no author-paper row).
 *   - `soloPublicationCount` (extension column): works of `W(r, w)` with `n(p) = 1`.
 *
 * Each measure is its own column; there is no combined score. `componentId` and `componentSize` are
 * filled by job 4; `communityId`, `bridge`, and `coreness` stay null until their jobs exist.
 *
 * Shuffle boundaries: the AUTHORED-to-team join (by work ID), `groupBy(window, researcher)` for
 * `P/T/M`, the join back for the maximum-team works, the edge explode and `groupBy(window,
 * researcher)` for `C/W`, and the final joins by `(window, researcher)`.
 */
object CollaborationMetrics:

  def build(
      spark: SparkSession,
      authored: DataFrame,
      teams: DataFrame,
      edges: DataFrame,
      ctx: RunContext
  ): DataFrame =
    val keys        = Seq("windowName", "startYear", "endYear", "researcherId")
    val authorWorks = CoauthorGraph
      .inWindows(
        authored
          .select("researcherId", "workId", "year")
          .distinct()
          .join(teams.select("workId", "teamSize"), Seq("workId")),
        CoauthorGraph.windows(spark, ctx.spec)
      )
      .withColumn("coauthors", (F.col("teamSize") - 1).cast("long"))
      .checkpoint(true) // reused by the P/T/M aggregation and the maximum-team join

    val perResearcher = authorWorks
      .groupBy(keys.map(F.col)*)
      .agg(
        F.count(F.lit(1)).as("publicationCount"),
        F.sum("coauthors").as("totalCoauthorOccurrences"),
        F.max("coauthors").as("maximumCoauthorsOnOnePaper"),
        F.sum(F.when(F.col("teamSize") === 1, 1L).otherwise(0L)).as("soloPublicationCount")
      )

    val maxWorks = authorWorks
      .join(perResearcher.select((keys :+ "maximumCoauthorsOnOnePaper").map(F.col)*), keys)
      .filter(F.col("coauthors") === F.col("maximumCoauthorsOnOnePaper"))
      .groupBy(keys.map(F.col)*)
      .agg(F.array_sort(F.collect_list(F.col("workId"))).as("allMaxWorks"))
      .select(
        (keys.map(F.col) ++ Seq(
          F.slice(F.col("allMaxWorks"), 1, ctx.spec.maximumTeamWorkIdCap).as("maximumTeamWorkIds"),
          F.size(F.col("allMaxWorks")).cast("long").as("maximumTeamWorkCount")
        ))*
      )

    val degree = edges
      .select(F.col("windowName"), F.col("researcherA").as("researcherId"), F.col("weight"))
      .union(
        edges.select(F.col("windowName"), F.col("researcherB").as("researcherId"), F.col("weight"))
      )
      .groupBy("windowName", "researcherId")
      .agg(F.count(F.lit(1)).as("distinctCoauthorCount"), F.sum("weight").as("weightedDegree"))

    perResearcher
      .join(maxWorks, keys)
      .join(degree, Seq("windowName", "researcherId"), "left")
      .select(
        F.col("windowName"),
        F.col("startYear"),
        F.col("endYear"),
        F.col("researcherId"),
        F.col("publicationCount"),
        F.coalesce(F.col("distinctCoauthorCount"), F.lit(0L)).as("distinctCoauthorCount"),
        F.col("totalCoauthorOccurrences"),
        (F.col("totalCoauthorOccurrences")
          .cast("double") / F.col("publicationCount").cast("double"))
          .as("averageCoauthorsPerPaper"),
        F.col("maximumCoauthorsOnOnePaper"),
        F.col("maximumTeamWorkIds"),
        F.coalesce(F.col("weightedDegree"), F.lit(0.0)).as("weightedDegree"),
        F.col("maximumTeamWorkCount"),
        F.col("soloPublicationCount")
      )
