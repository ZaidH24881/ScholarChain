package scholarchain.spark

import org.apache.spark.sql.{DataFrame, functions as F}
import org.apache.spark.sql.expressions.Window
import org.apache.spark.storage.StorageLevel

/**
 * Job 6: communities by weighted label propagation (LPA), per window, as an iterative DataFrame
 * algorithm with a deterministic semi-synchronous schedule.
 *
 * '''Proposal.''' Labels start as the vertex's own researcher ID. In a round, every vertex with at
 * least one edge computes its best label: the label with the largest summed edge weight among its
 * neighbours' current labels (edge weight = the job 2 `weight`, the joint publication count). Ties
 * are broken deterministically: first the vertex's current label if it is among the tied labels,
 * then the smallest label (ordinal order). The vertex's own label does not vote. A vertex is
 * '''unstable''' when its best label differs from its current label, which, by the tie rule, means
 * some label scores strictly more than its current one. A vertex without edges is never unstable (a
 * singleton community).
 *
 * '''Schedule (work order 05 repair of the synchronous update).'''
 *   - Round 1 is synchronous: every unstable vertex takes its best label at once. From singleton
 *     labels this is the classic first LPA step; it makes the dominant label of a dense group
 *     appear in one round.
 *   - Rounds 2, 3, ... are semi-synchronous: only an independent set of unstable vertices updates.
 *     Every unstable vertex gets the key `(sha2(<seed> ":" <round> ":" <id>, 256), id)`; an
 *     unstable vertex updates when its key is smaller than the key of every unstable neighbour (a
 *     Luby-style local minimum, the same idea as the colour-class schedule of Cordasco and Gargano
 *     with a fresh, seeded random order per round). Two adjacent vertices never update together,
 *     which removes the two-cycles of synchronous LPA (two tied endpoints swapping labels every
 *     round).
 *
 * '''Convergence argument.''' Let `Phi` be the total weight of edges whose endpoints share a label.
 * From round 2 on, an updating vertex moves to a label that scores strictly more than its current
 * one, and none of its neighbours changes in that round, so `Phi` grows by the score difference of
 * each updating vertex. Weights are joint publication counts (integers), so `Phi` grows by at least
 * 1 in every round that applies a change, and `Phi <= m` (the window's total weight). In every
 * round with an unstable vertex, the unstable vertex with the globally smallest key is updated. So
 * the schedule reaches a fixed point (no unstable vertex) after at most `1 + m` rounds;
 * `maxIterations` is a safety cap, and `converged` records whether the rule, not the cap, stopped
 * the loop.
 *
 * '''Stopping.''' Each round first counts the unstable vertices per window. The loop stops, with
 * `converged = true` and without applying that round, when in every window no vertex is unstable or
 * the unstable fraction is below `minChangeFraction` (0 = an exact fixed point). Otherwise it
 * applies the round's updates; after `maxIterations` rounds it stops with `converged = false`. For
 * every window the last evaluated unstable count and fraction and the changes applied in the last
 * applied round are recorded.
 *
 * '''Per-window convergence (review m1).''' The loop-level `converged` above says only which rule
 * ended the loop. Each window's community records carry their own [[WindowConvergence]]:
 * `converged = true` only when that window reached a fixed point (0 unstable vertices); a window
 * that stopped through the change-threshold rule or the round cap has `converged = false`.
 * `iterations` is the rounds used for that window, and `algorithmParameters` adds `stopReason`
 * (`FIXED_POINT`, `CHANGE_THRESHOLD`, or `ROUND_CAP`), `fixedPointRound` (when reached),
 * `finalUnstableCount`, and `finalUnstableFraction`. Labels and the stop rule are unchanged.
 *
 * '''Limitations.''' The bound `1 + m` is loose; the result depends on the seed (the schedule) and
 * is one stable labelling among many; the smallest-label tie rule favours small IDs; LPA does not
 * optimize modularity; fewer vertices change per round than in the synchronous update, so more
 * rounds are needed.
 *
 * '''Community IDs.''' `communityId = "community:" + the smallest researcher ID with that label`,
 * so the ID always names a member and does not depend on which vertex's label won. Like component
 * IDs, community IDs are per window.
 *
 * '''Quality.''' LPA does not optimize modularity. Modularity of the result is reported as a
 * quality figure, computed with aggregations only: `Q = sum over c of (L_c / m - (D_c / 2m)^2)`,
 * where `m` is the total edge weight of the window, `L_c` the weight of edges inside community `c`,
 * and `D_c` the summed weighted degree of its members. An unweighted variant (every edge weight 1)
 * is reported separately. `Q` is null for a window without edges.
 *
 * '''Checkpointing and shuffles.''' The symmetric weighted edge table (a loop input with short
 * lineage) is persisted; the labels (the loop state) are reliably checkpointed every
 * `checkpointInterval` applied rounds and persisted in between. Per round: the vote join (by
 * `(window, neighbour)`), the vote `groupBy(window, vertex, label)`, the join to the vertex's
 * current label and the ranking window (by `(window, vertex)`), the per-window unstable count, the
 * neighbour-key join and `groupBy(window, vertex)` of the independent set (rounds >= 2), the join
 * back to all vertices (by `(window, vertex)`), and a per-window change count.
 */
object CommunityDetection:

  val CommunityPrefix: String = "community:"

  /** Algorithm name recorded on every community. */
  val AlgorithmName: String = "weighted-label-propagation-semisync"

  /**
   * @param labels
   *   `(grp, id, label)`
   * @param iterations
   *   rounds evaluated (the stopping round included)
   * @param converged
   *   the loop stopped by the stability rule, not by the cap
   * @param lastRound
   *   per group of the last evaluated round: `(vertices, unstable, unstableFraction)`
   * @param lastApplied
   *   per group, labels changed in the last round that applied updates
   * @param fixedPointRound
   *   per group, the first evaluated round in which the group had no unstable vertex; absent when
   *   it never did. A group at a fixed point stays there: only unstable vertices update, and groups
   *   (windows) share no edges
   * @param stopRuleSinceRound
   *   per group, the first evaluated round from which the group met the stop rule (no unstable
   *   vertex, or an unstable fraction below `minChangeFraction`) in every later evaluated round;
   *   absent when the group did not meet it in the last evaluated round. All groups run in one
   *   loop, so a group that meets the rule early keeps updating its unstable vertices until every
   *   group meets it
   */
  final case class LpaResult(
      labels: DataFrame,
      iterations: Int,
      converged: Boolean,
      lastRound: Map[String, (Long, Long, Double)],
      lastApplied: Map[String, Long],
      fixedPointRound: Map[String, Int],
      stopRuleSinceRound: Map[String, Int]
  )

  /** Stop reason of a window: it reached a fixed point (0 unstable vertices). */
  val FixedPoint: String = "FIXED_POINT"

  /**
   * Stop reason of a window: the `minChangeFraction` rule stopped the loop before its fixed point.
   */
  val ChangeThreshold: String = "CHANGE_THRESHOLD"

  /** Stop reason of a window: the loop stopped at the round cap, not at its fixed point. */
  val RoundCap: String = "ROUND_CAP"

  /**
   * How label propagation ended for one window (review m1, rulings-03 item (b)).
   *
   * @param stopReason
   *   [[FixedPoint]] when the window reached a fixed point in some evaluated round (it then stays
   *   there: only unstable vertices update, and windows share no edges); otherwise
   *   [[ChangeThreshold]] when the loop stopped by the stop rule (the window's unstable fraction
   *   was below `minChangeFraction` in the last evaluated round, and no update was applied after
   *   it), or [[RoundCap]] when the loop stopped at `maxIterations`
   * @param converged
   *   true exactly for [[FixedPoint]]
   * @param iterations
   *   rounds used for this window: the fixed-point round for [[FixedPoint]] (the round that found
   *   no unstable vertex; later rounds change nothing in the window), else every evaluated round of
   *   the loop (the window's vertices could update in each of them)
   * @param fixedPointRound
   *   the first evaluated round with no unstable vertex in the window, when reached
   * @param finalUnstableCount
   *   unstable vertices of the window in the last evaluated round (for [[RoundCap]], counted before
   *   that round's updates were applied)
   * @param finalUnstableFraction
   *   `finalUnstableCount / vertices` (0 for a window without vertices)
   */
  final case class WindowConvergence(
      stopReason: String,
      converged: Boolean,
      iterations: Int,
      fixedPointRound: Option[Int],
      finalUnstableCount: Long,
      finalUnstableFraction: Double
  ):
    /** The per-window entries added to `algorithmParameters` (`fixedPointRound` when reached). */
    def parameters: Map[String, String] =
      Map(
        "stopReason"            -> stopReason,
        "finalUnstableCount"    -> finalUnstableCount.toString,
        "finalUnstableFraction" -> finalUnstableFraction.toString
      ) ++ fixedPointRound.map(r => "fixedPointRound" -> r.toString)

  /** The [[WindowConvergence]] of every group (window) of a label propagation run. */
  def windowConvergence(r: LpaResult): Map[String, WindowConvergence] =
    r.lastRound.map { case (g, (_, unstable, fraction)) =>
      val fixed  = r.fixedPointRound.get(g)
      val reason =
        if fixed.isDefined then FixedPoint else if r.converged then ChangeThreshold else RoundCap
      g -> WindowConvergence(
        reason,
        fixed.isDefined,
        fixed.getOrElse(r.iterations),
        fixed,
        unstable,
        fraction
      )
    }

  /** The algorithm parameters recorded on every community record. */
  def parameters(spec: CommunitySpec): Map[String, String] = Map(
    "maxIterations"     -> spec.maxIterations.toString,
    "minChangeFraction" -> spec.minChangeFraction.toString,
    "seed"              -> spec.seed.toString,
    "schedule"          -> "round-1-synchronous-then-independent-set",
    "tieBreak"          -> "score-then-current-label-then-smallest-label",
    "weight"            -> "jointPublicationCount"
  )

  /**
   * @param vertices
   *   `(grp, id)`
   * @param edges
   *   `(grp, src, dst, weight)`, undirected; edges with an unknown endpoint or a self-loop are
   *   ignored
   */
  def labelPropagation(
      vertices: DataFrame,
      edges: DataFrame,
      maxIterations: Int,
      minChangeFraction: Double,
      seed: Long,
      checkpointInterval: Int
  ): LpaResult =
    require(maxIterations >= 1, "maxIterations must be >= 1")
    require(checkpointInterval >= 1, "checkpointInterval must be >= 1")
    val v     = vertices.select("grp", "id").distinct()
    val known = edges
      .select(F.col("grp"), F.col("src"), F.col("dst"), F.col("weight").cast("double"))
      .filter(F.col("src") =!= F.col("dst"))
      .join(v.withColumnRenamed("id", "src"), Seq("grp", "src"), "left_semi")
      .join(v.withColumnRenamed("id", "dst"), Seq("grp", "dst"), "left_semi")
    val sym = known
      .select(F.col("grp"), F.col("src").as("v"), F.col("dst").as("u"), F.col("weight"))
      .union(
        known.select(F.col("grp"), F.col("dst").as("v"), F.col("src").as("u"), F.col("weight"))
      )
      .groupBy("grp", "v", "u")
      .agg(F.sum("weight").as("w"))
      .persist(StorageLevel.MEMORY_AND_DISK) // loop input, read in every round
    // Bounded: one row per group (window).
    val sizes = v
      .groupBy("grp")
      .agg(F.count(F.lit(1)).as("n"))
      .collect()
      .map(r => r.getString(0) -> r.getLong(1))
      .toMap

    var labels: DataFrame =
      v.select(F.col("grp"), F.col("id"), F.col("id").as("label"))
        .persist(StorageLevel.MEMORY_AND_DISK)
    var labelsCheckpointed = false
    var applied            = 0
    var iteration          = 0
    var stop               = false
    var last               = sizes.map((g, n) => g -> (n, 0L, 0.0))
    var lastApplied        = Map.empty[String, Long]
    var fixedPointRound    = Map.empty[String, Int]
    var stopRuleSince      = Map.empty[String, Int]
    // Loop state is local to this call on the driver; each round's tables are immutable.
    while !stop && iteration < maxIterations do
      iteration += 1
      val current = labels.select(F.col("grp"), F.col("id"), F.col("label"))
      val votes   = sym
        .join(current.withColumnRenamed("id", "u"), Seq("grp", "u"))
        .groupBy("grp", "v", "label")
        .agg(F.sum("w").as("score"))
        .join(
          current.select(F.col("grp"), F.col("id").as("v"), F.col("label").as("own")),
          Seq("grp", "v")
        )
      // Unstable vertices with their best label and their schedule key of this round; read by the
      // count, the independent-set join (twice), and the update.
      val proposals = votes
        .withColumn(
          "rank",
          F.row_number()
            .over(
              Window
                .partitionBy("grp", "v")
                .orderBy(
                  F.desc("score"),
                  (F.col("label") === F.col("own")).cast("int").desc,
                  F.asc("label")
                )
            )
        )
        .filter(F.col("rank") === 1 && F.col("label") =!= F.col("own"))
        .select(
          F.col("grp"),
          F.col("v").as("id"),
          F.col("label").as("newLabel"),
          F.struct(
            F.sha2(F.concat(F.lit(s"$seed:$iteration:"), F.col("v")), 256).as("h"),
            F.col("v").as("id")
          ).as("key")
        )
        .persist(StorageLevel.MEMORY_AND_DISK)
      // Bounded: one row per group with at least one unstable vertex.
      val unstable = proposals
        .groupBy("grp")
        .agg(F.count(F.lit(1)).as("n"))
        .collect()
        .map(r => r.getString(0) -> r.getLong(1))
        .toMap
      last = sizes.map { (g, n) =>
        val u = unstable.getOrElse(g, 0L)
        g -> (n, u, if n == 0L then 0.0 else u.toDouble / n.toDouble)
      }
      def meetsStopRule(u: Long, f: Double): Boolean = u == 0L || f < minChangeFraction
      fixedPointRound = fixedPointRound ++ last.collect {
        case (g, (_, 0L, _)) if !fixedPointRound.contains(g) => g -> iteration
      }
      stopRuleSince = last.collect {
        case (g, (_, u, f)) if meetsStopRule(u, f) => g -> stopRuleSince.getOrElse(g, iteration)
      }
      stop = last.values.forall((_, u, f) => meetsStopRule(u, f))
      if !stop then
        val selected =
          if iteration == 1 then proposals.select("grp", "id", "newLabel")
          else
            val keys  = proposals.select(F.col("grp"), F.col("id"), F.col("key"))
            val rival = sym
              .join(keys.select(F.col("grp"), F.col("id").as("v")), Seq("grp", "v"), "left_semi")
              .join(
                keys.select(F.col("grp"), F.col("id").as("u"), F.col("key").as("uk")),
                Seq("grp", "u")
              )
              .groupBy("grp", "v")
              .agg(F.min("uk").as("rival"))
              .withColumnRenamed("v", "id")
            proposals
              .join(rival, Seq("grp", "id"), "left")
              .filter(F.col("rival").isNull || F.col("key") < F.col("rival"))
              .select("grp", "id", "newLabel")
        val updated = current
          .join(selected, Seq("grp", "id"), "left")
          .select(
            F.col("grp"),
            F.col("id"),
            F.coalesce(F.col("newLabel"), F.col("label")).as("label"),
            F.col("newLabel").isNotNull.as("changed")
          )
        applied += 1
        val checkpointRound = applied % checkpointInterval == 0
        val next            =
          if checkpointRound then Checkpoints.reliable(updated)
          else updated.persist(StorageLevel.MEMORY_AND_DISK)
        // Bounded: one row per group with at least one change.
        lastApplied = next
          .filter(F.col("changed"))
          .groupBy("grp")
          .agg(F.count(F.lit(1)).as("changed"))
          .collect()
          .map(r => r.getString(0) -> r.getLong(1))
          .toMap
        labels.unpersist()
        labels = next
        labelsCheckpointed = checkpointRound
      proposals.unpersist()
    // Cut the lineage of the result (unless the last applied round was a checkpoint round), then
    // release the loop's cached tables.
    val result = if labelsCheckpointed then labels else Checkpoints.reliable(labels)
    if result ne labels then labels.unpersist()
    sym.unpersist()
    LpaResult(
      result.select("grp", "id", "label"),
      iteration,
      stop,
      last,
      lastApplied,
      fixedPointRound,
      stopRuleSince
    )

  /**
   * @param membership
   *   `(windowName, researcherId, communityId, communitySize)`
   * @param communities
   *   `(windowName, communityId, communitySize, internalEdges, internalWeight, degreeSum,
   *   weightedDegreeSum)`
   * @param crossEdges
   *   `(windowName, edgeId, researcherA, researcherB, communityA, communityB, weight)` for edges
   *   whose endpoints are in different communities
   * @param quality
   *   per window `(windowName, communities, crossCommunityEdges, modularity, unweightedModularity)`
   * @param release
   *   unpersists the call's cached tables; call it after the outputs are written and read
   */
  final case class Output(
      membership: DataFrame,
      communities: DataFrame,
      crossEdges: DataFrame,
      quality: DataFrame,
      lpa: LpaResult,
      release: () => Unit
  )

  /**
   * @param vertices
   *   `(windowName, researcherId)`
   * @param edges
   *   `(windowName, edgeId, researcherA, researcherB, weight)`
   */
  def build(
      vertices: DataFrame,
      edges: DataFrame,
      spec: CommunitySpec,
      checkpointInterval: Int
  ): Output =
    val lpa = labelPropagation(
      vertices.select(F.col("windowName").as("grp"), F.col("researcherId").as("id")),
      edges.select(
        F.col("windowName").as("grp"),
        F.col("researcherA").as("src"),
        F.col("researcherB").as("dst"),
        F.col("weight")
      ),
      spec.maxIterations,
      spec.minChangeFraction,
      spec.seed,
      checkpointInterval
    )
    val labelled = lpa.labels.select(
      F.col("grp").as("windowName"),
      F.col("id").as("researcherId"),
      F.col("label")
    )
    val byLabel = labelled
      .groupBy("windowName", "label")
      .agg(
        F.min("researcherId").as("anchor"),
        F.count(F.lit(1)).as("communitySize")
      )
    val cache = new Persisted
    // Read by the edge placement and the community table.
    val membership = cache.keep(
      labelled
        .join(byLabel, Seq("windowName", "label"))
        .select(
          F.col("windowName"),
          F.col("researcherId"),
          F.concat(F.lit(CommunityPrefix), F.col("anchor")).as("communityId"),
          F.col("communitySize")
        )
    )

    val ca = membership.select(
      F.col("windowName"),
      F.col("researcherId").as("researcherA"),
      F.col("communityId").as("communityA")
    )
    val cb = membership.select(
      F.col("windowName"),
      F.col("researcherId").as("researcherB"),
      F.col("communityId").as("communityB")
    )
    val placed = cache.keep(
      edges
        .select("windowName", "edgeId", "researcherA", "researcherB", "weight")
        .join(ca, Seq("windowName", "researcherA"))
        .join(cb, Seq("windowName", "researcherB"))
    )
    val crossEdges = placed
      .filter(F.col("communityA") =!= F.col("communityB"))
      .select(
        "windowName",
        "edgeId",
        "researcherA",
        "researcherB",
        "communityA",
        "communityB",
        "weight"
      )
    val internal = placed
      .filter(F.col("communityA") === F.col("communityB"))
      .groupBy(F.col("windowName"), F.col("communityA").as("communityId"))
      .agg(F.count(F.lit(1)).as("internalEdges"), F.sum("weight").as("internalWeight"))
    val endpointDegrees = placed
      .select(F.col("windowName"), F.col("communityA").as("communityId"), F.col("weight"))
      .union(
        placed.select(F.col("windowName"), F.col("communityB").as("communityId"), F.col("weight"))
      )
      .groupBy("windowName", "communityId")
      .agg(F.count(F.lit(1)).as("degreeSum"), F.sum("weight").as("weightedDegreeSum"))
    val communities = membership
      .select("windowName", "communityId", "communitySize")
      .distinct()
      .join(internal, Seq("windowName", "communityId"), "left")
      .join(endpointDegrees, Seq("windowName", "communityId"), "left")
      .select(
        F.col("windowName"),
        F.col("communityId"),
        F.col("communitySize"),
        F.coalesce(F.col("internalEdges"), F.lit(0L)).as("internalEdges"),
        F.coalesce(F.col("internalWeight"), F.lit(0.0)).as("internalWeight"),
        F.coalesce(F.col("degreeSum"), F.lit(0L)).as("degreeSum"),
        F.coalesce(F.col("weightedDegreeSum"), F.lit(0.0)).as("weightedDegreeSum")
      )

    val totals = placed
      .groupBy("windowName")
      .agg(
        F.sum("weight").as("m"),
        F.count(F.lit(1)).as("mu"),
        F.sum(F.when(F.col("communityA") =!= F.col("communityB"), 1L).otherwise(0L))
          .as("crossCommunityEdges")
      )
    val quality = communities
      .join(totals, Seq("windowName"), "left")
      .groupBy("windowName")
      .agg(
        F.count(F.lit(1)).as("communities"),
        // Constant per window (from `totals`); max picks it deterministically.
        F.max(F.coalesce(F.col("crossCommunityEdges"), F.lit(0L))).as("crossCommunityEdges"),
        F.sum(
          F.col("internalWeight") / F.col("m") -
            F.pow(F.col("weightedDegreeSum") / (F.col("m") * 2.0), 2.0)
        ).as("modularity"),
        F.sum(
          F.col("internalEdges").cast("double") / F.col("mu").cast("double") -
            F.pow(F.col("degreeSum").cast("double") / (F.col("mu").cast("double") * 2.0), 2.0)
        ).as("unweightedModularity")
      )
    Output(membership, communities, crossEdges, quality, lpa, () => cache.release())
