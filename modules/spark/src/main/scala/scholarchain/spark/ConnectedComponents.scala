package scholarchain.spark

import org.apache.spark.sql.{DataFrame, functions as F}
import org.apache.spark.storage.StorageLevel

/**
 * Connected components of an undirected graph by iterative minimum-label propagation with
 * shortcutting, written with DataFrame operations only. Nothing about the graph is collected to the
 * driver; the only driver-side values are the per-iteration changed-label count (one scalar).
 *
 * Several independent graphs are processed together by a group key `grp` (for example one graph per
 * year window): vertices and edges carry `grp`, and labels never cross groups.
 *
 * Algorithm (labels are vertex IDs, compared as strings in ordinal order):
 *
 *   1. `label(v) = v` for every vertex.
 *   2. Propagate: `cand(v) = min(label(v), min over neighbours u of label(u))`.
 *   3. Shortcut: `label'(v) = min(cand(v), cand(cand(v)))`. This is safe because every label is a
 *      vertex of the same component and never exceeds the vertex it labels, so it only moves a
 *      label to a smaller vertex of the same component; it shortens chains, so long paths need far
 *      fewer rounds than plain propagation.
 *   4. Stop when no label changed in a round (converged) or after `maxIterations` rounds.
 *
 * At convergence every label equals the minimum vertex of its component: the propagation step left
 * labels unchanged, so labels are constant along every edge, hence constant on the component, and
 * the minimum vertex `m` has `label(m) = m` because labels never exceed their vertex and stay
 * inside the component.
 *
 * Checkpointing: the label table is reliably checkpointed ([[Checkpoints.reliable]], to the
 * directory set on the SparkContext by the job, without inheriting the compounding join-size
 * estimate) every `checkpointInterval` rounds, which truncates the lineage of the loop; between
 * checkpoints it is persisted. The symmetric edge table is checkpointed once before the loop.
 *
 * Shuffle boundaries per round: the propagation join (edges by source vertex), the `groupBy` for
 * the minimum, the shortcut self-join (by label), and the change-count join (by vertex). All are
 * keyed by `(grp, vertex)` hash partitioning with `spark.sql.shuffle.partitions` partitions.
 */
object ConnectedComponents:

  /**
   * @param labels
   *   `(grp, id, label)` for every vertex
   * @param iterations
   *   rounds run
   * @param converged
   *   true when the last round changed no label; false means the cap was reached and the labels are
   *   not guaranteed to be components (the caller records an invariant failure)
   */
  final case class Result(labels: DataFrame, iterations: Int, converged: Boolean)

  /**
   * @param vertices
   *   `(grp: string, id: string)`; duplicates are removed
   * @param edges
   *   `(grp: string, src: string, dst: string)`, undirected; both endpoints must be vertices of the
   *   same group (edges with an unknown endpoint or a self-loop are ignored)
   */
  def run(
      vertices: DataFrame,
      edges: DataFrame,
      maxIterations: Int,
      checkpointInterval: Int
  ): Result =
    require(maxIterations >= 1, "maxIterations must be >= 1")
    require(checkpointInterval >= 1, "checkpointInterval must be >= 1")
    val v = vertices.select(F.col("grp"), F.col("id")).distinct()

    val known = edges
      .select(F.col("grp"), F.col("src"), F.col("dst"))
      .filter(F.col("src") =!= F.col("dst"))
      .join(v.withColumnRenamed("id", "src"), Seq("grp", "src"), "left_semi")
      .join(v.withColumnRenamed("id", "dst"), Seq("grp", "dst"), "left_semi")
    val symmetric = known
      .select(F.col("grp"), F.col("src").as("a"), F.col("dst").as("b"))
      .union(known.select(F.col("grp"), F.col("dst").as("a"), F.col("src").as("b")))
      .distinct()
      .checkpoint(true)

    var labels: DataFrame =
      v.select(F.col("grp"), F.col("id"), F.col("id").as("label")).checkpoint(true)
    var iteration = 0
    var converged = false
    // Loop state is local to this call on the driver; each round's tables are immutable.
    while !converged && iteration < maxIterations do
      iteration += 1
      val pushed = symmetric
        .join(labels.withColumnRenamed("id", "a"), Seq("grp", "a"))
        .select(F.col("grp"), F.col("b").as("id"), F.col("label"))
      val cand = labels
        .select("grp", "id", "label")
        .union(pushed)
        .groupBy("grp", "id")
        .agg(F.min("label").as("label"))
      val hop = cand.select(F.col("grp"), F.col("id").as("label"), F.col("label").as("hopLabel"))
      val shortcut = cand
        .join(hop, Seq("grp", "label"), "left")
        .select(
          F.col("grp"),
          F.col("id"),
          F.least(F.col("label"), F.coalesce(F.col("hopLabel"), F.col("label"))).as("label")
        )
      val next =
        if iteration % checkpointInterval == 0 then Checkpoints.reliable(shortcut)
        else shortcut.persist(StorageLevel.MEMORY_AND_DISK)
      // Bounded scalar: the number of vertices whose label changed in this round.
      val changed = next
        .join(labels.withColumnRenamed("label", "previous"), Seq("grp", "id"))
        .filter(F.col("label") =!= F.col("previous"))
        .count()
      labels.unpersist()
      labels = next
      converged = changed == 0L
    Result(labels, iteration, converged)
