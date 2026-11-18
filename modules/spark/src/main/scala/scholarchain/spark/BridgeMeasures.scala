package scholarchain.spark

import org.apache.spark.sql.{DataFrame, functions as F}

/**
 * Job 7: bridge measures, computed exactly from the job 6 community membership, per window.
 *
 * For researcher `i` in window `w`, over the coauthor edges of `w` (simple graph: one edge per
 * pair):
 *
 *   - `degree` `k_i`: number of incident edges (distinct coauthors in the window); `weightedDegree`
 *     `s_i`: their summed weight (joint publications).
 *   - `crossCommunityDegree`: incident edges whose other endpoint is in a different community;
 *     `crossCommunityWeight`: their summed weight.
 *   - `distinctNeighbourCommunities`: number of distinct communities, other than `i`'s own, that
 *     contain a neighbour of `i`.
 *   - `participationCoefficient` `P_i = 1 - sum over c of (k_ic / k_i)^2`, where `k_ic` is the
 *     number of `i`'s edges into community `c` (own community included). Unweighted. `P_i = 0` when
 *     every neighbour is in one community; it approaches 1 when the edges spread evenly over many
 *     communities. For `k_i = 0` it is undefined and stored as null.
 *   - `weightedParticipationCoefficient`: the same with `s_ic / s_i` (edge weights); a separate
 *     column, never mixed with the unweighted one; null when `s_i = 0`.
 *
 * `ResearcherMetrics.bridge` carries exactly one named measure: [[BridgeName]] =
 * `participationCoefficient` (unweighted), null when `k_i = 0`. The other measures stay their own
 * columns.
 *
 * '''Limitations.''' These are community-relative measures, not betweenness: they depend entirely
 * on the community method (job 6, label propagation, which can split or merge communities
 * differently on small changes of the graph), they say nothing about shortest paths through `i`,
 * and in small communities or for low-degree researchers they are unstable (a researcher with two
 * edges can only have `P` in {0, 0.5}). Approximate betweenness is not computed.
 *
 * '''Shuffle boundaries.''' The two membership joins (by `(window, researcher)`), the
 * `groupBy(window, researcher, own community, neighbour community)`, the `groupBy(window,
 * researcher)`, and the join back to every vertex.
 */
object BridgeMeasures:

  val BridgeName: String = "participationCoefficient"

  /**
   * @param membership
   *   `(windowName, researcherId, communityId)`: every vertex of every window
   * @param edges
   *   `(windowName, researcherA, researcherB, weight)`
   * @return
   *   one row per membership row: `(windowName, researcherId, communityId, degree, weightedDegree,
   *   crossCommunityDegree, crossCommunityWeight, distinctNeighbourCommunities,
   *   participationCoefficient, weightedParticipationCoefficient)`
   */
  def build(membership: DataFrame, edges: DataFrame): DataFrame =
    val m   = membership.select("windowName", "researcherId", "communityId")
    val e   = edges.select("windowName", "researcherA", "researcherB", "weight")
    val sym = e
      .select(
        F.col("windowName"),
        F.col("researcherA").as("v"),
        F.col("researcherB").as("u"),
        F.col("weight")
      )
      .union(
        e.select(
          F.col("windowName"),
          F.col("researcherB").as("v"),
          F.col("researcherA").as("u"),
          F.col("weight")
        )
      )
      .filter(F.col("v") =!= F.col("u"))
    val withCommunities = sym
      .join(
        m.select(F.col("windowName"), F.col("researcherId").as("v"), F.col("communityId").as("cv")),
        Seq("windowName", "v")
      )
      .join(
        m.select(F.col("windowName"), F.col("researcherId").as("u"), F.col("communityId").as("cu")),
        Seq("windowName", "u")
      )
    val perCommunity = withCommunities
      .groupBy("windowName", "v", "cv", "cu")
      .agg(F.count(F.lit(1)).as("kc"), F.sum("weight").as("sc"))
    val cross   = F.col("cu") =!= F.col("cv")
    val perNode = perCommunity
      .groupBy("windowName", "v")
      .agg(
        F.sum("kc").as("degree"),
        F.sum("sc").as("weightedDegree"),
        F.sum(F.when(cross, F.col("kc")).otherwise(0L)).as("crossCommunityDegree"),
        F.sum(F.when(cross, F.col("sc")).otherwise(0.0)).as("crossCommunityWeight"),
        F.sum(F.when(cross, 1L).otherwise(0L)).as("distinctNeighbourCommunities"),
        F.sum(F.col("kc") * F.col("kc")).as("kSquares"),
        F.sum(F.col("sc") * F.col("sc")).as("sSquares")
      )
    val degree   = F.coalesce(F.col("degree"), F.lit(0L))
    val weighted = F.coalesce(F.col("weightedDegree"), F.lit(0.0))
    m.join(
      perNode.withColumnRenamed("v", "researcherId"),
      Seq("windowName", "researcherId"),
      "left"
    ).select(
      F.col("windowName"),
      F.col("researcherId"),
      F.col("communityId"),
      degree.as("degree"),
      weighted.as("weightedDegree"),
      F.coalesce(F.col("crossCommunityDegree"), F.lit(0L)).as("crossCommunityDegree"),
      F.coalesce(F.col("crossCommunityWeight"), F.lit(0.0)).as("crossCommunityWeight"),
      F.coalesce(F.col("distinctNeighbourCommunities"), F.lit(0L))
        .as("distinctNeighbourCommunities"),
      F.when(
        degree > 0L,
        F.greatest(
          F.lit(0.0),
          F.lit(1.0) - F.col("kSquares").cast("double") / F.pow(degree.cast("double"), 2.0)
        )
      ).as("participationCoefficient"),
      F.when(
        weighted > 0.0,
        F.greatest(F.lit(0.0), F.lit(1.0) - F.col("sSquares") / F.pow(weighted, 2.0))
      ).as("weightedParticipationCoefficient")
    )
