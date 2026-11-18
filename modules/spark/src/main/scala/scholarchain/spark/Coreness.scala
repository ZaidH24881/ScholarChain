package scholarchain.spark

import org.apache.spark.sql.{DataFrame, Row, SparkSession, functions as F}
import org.apache.spark.sql.types.{DataTypes, StructType}
import org.apache.spark.storage.StorageLevel
import scala.jdk.CollectionConverters.*

/**
 * Job 8: k-core decomposition (coreness) by iterative batch peeling with DataFrames, per window, on
 * the simple unweighted coauthor graph (one edge per pair, weights ignored).
 *
 * '''Algorithm.''' Each group (window) has a current level `k_g`, starting at 0. Every round:
 *
 *   1. compute the degree of every remaining vertex inside the remaining subgraph;
 *   2. per group, `k_g = max(k_g, minimum remaining degree)`;
 *   3. remove every remaining vertex with degree `<= k_g` and assign it coreness `k_g`.
 *
 * The loop ends when no vertex remains (converged) or after `maxIterations` rounds. This is the
 * work order's "for k = 1, 2, ..., repeatedly remove vertices of degree < k until stable, assign k -
 * 1" with two differences that do not change the result: removing degree `<= k` and assigning `k`
 * is the same as removing degree `< k + 1` and assigning `(k + 1) - 1`, and levels that would
 * remove nothing are skipped by jumping to the minimum remaining degree.
 *
 * Correctness: when a level starts, every remaining vertex has degree `>= k`, so the remaining
 * subgraph is a k-core and every remaining vertex has coreness `>= k`. The (k+1)-core is never
 * removed at level `k` (its members keep degree `>= k + 1` inside it), so a vertex with degree
 * `<= k` is not in the (k+1)-core: its coreness is exactly `k`. An isolated vertex gets coreness 0.
 *
 * '''Driver.''' Per round, one row per group (minimum degree and remaining count) reaches the
 * driver, and the level table built from it has one row per group; the graph never does.
 *
 * '''Checkpointing and shuffles.''' The vertex and symmetric edge tables (loop inputs with short
 * lineage) are persisted. Each round's graded vertex table `(grp, id, deg, level)` is the whole
 * loop state (the removed vertices and the remaining vertices are both filters of it), so it is
 * reliably checkpointed in every round; the run spec's `checkpointInterval` (which allows longer
 * gaps elsewhere) is therefore not used here, and the lineage never spans more than one round. Per
 * round: two semi-joins of the edges against the remaining vertices (by `(window, endpoint)`), the
 * degree `groupBy(window, vertex)`, the join back to the remaining vertices (by
 * `(window, vertex)`), and the per-window minimum. The level table is broadcast.
 */
object Coreness:

  /**
   * @param coreness
   *   `(grp, id, coreness, degree)`; `coreness` is null for vertices still present when the cap was
   *   reached; `degree` is the vertex's degree in the full window graph
   * @param rounds
   *   peeling rounds run
   * @param converged
   *   every vertex was assigned a coreness
   */
  final case class Result(coreness: DataFrame, rounds: Int, converged: Boolean)

  private val levelSchema = new StructType()
    .add("grp", DataTypes.StringType, false)
    .add("level", DataTypes.IntegerType, false)

  /**
   * @param vertices
   *   `(grp, id)`
   * @param edges
   *   `(grp, src, dst)`, undirected; unknown endpoints and self-loops are ignored
   */
  def run(
      spark: SparkSession,
      vertices: DataFrame,
      edges: DataFrame,
      maxIterations: Int
  ): Result =
    require(maxIterations >= 1, "maxIterations must be >= 1")
    // Loop inputs (short lineage): persisted, not checkpointed.
    val v   = vertices.select("grp", "id").distinct().persist(StorageLevel.MEMORY_AND_DISK)
    val sym = FrontierBfs
      .symmetric(edges)
      .join(v.select(F.col("grp"), F.col("id").as("a")), Seq("grp", "a"), "left_semi")
      .join(v.select(F.col("grp"), F.col("id").as("b")), Seq("grp", "b"), "left_semi")
      .persist(StorageLevel.MEMORY_AND_DISK)
    val fullDegree = sym.groupBy("grp", "a").agg(F.count(F.lit(1)).as("degree"))

    def degrees(remaining: DataFrame): DataFrame =
      val live = sym
        .join(remaining.select(F.col("grp"), F.col("id").as("a")), Seq("grp", "a"), "left_semi")
        .join(remaining.select(F.col("grp"), F.col("id").as("b")), Seq("grp", "b"), "left_semi")
        .groupBy("grp", "a")
        .agg(F.count(F.lit(1)).as("deg"))
      remaining
        .join(live.withColumnRenamed("a", "id"), Seq("grp", "id"), "left")
        .select(F.col("grp"), F.col("id"), F.coalesce(F.col("deg"), F.lit(0L)).as("deg"))

    var remaining: DataFrame = v
    var level                = Map.empty[String, Int]
    var rounds               = 0
    var left                 = remaining.count() // bounded scalar
    val removedParts         = Vector.newBuilder[DataFrame]
    // Loop state is local to this call on the driver; each round's tables are immutable.
    while left > 0L && rounds < maxIterations do
      rounds += 1
      val deg = degrees(remaining).persist(StorageLevel.MEMORY_AND_DISK)
      // Bounded: one row per group with remaining vertices.
      val minima = deg
        .groupBy("grp")
        .agg(F.min("deg").as("minDeg"))
        .collect()
        .map(r => r.getString(0) -> r.getLong(1).toInt)
      level = level ++ minima.map((g, m) => g -> math.max(level.getOrElse(g, 0), m))
      val levels = F.broadcast(
        spark.createDataFrame(level.toSeq.map((g, k) => Row(g, k)).asJava, levelSchema)
      )
      // The round's whole state: both the removed and the remaining vertices are read from it.
      val graded = Checkpoints.reliable(deg.join(levels, Seq("grp")))
      removedParts += graded
        .filter(F.col("deg") <= F.col("level"))
        .select(F.col("grp"), F.col("id"), F.col("level").as("coreness"))
      remaining = graded.filter(F.col("deg") > F.col("level")).select("grp", "id")
      left = remaining.count() // bounded scalar
      deg.unpersist()

    val removed = removedParts
      .result()
      .foldLeft(
        spark.createDataFrame(
          java.util.List.of[Row](),
          new StructType()
            .add("grp", DataTypes.StringType)
            .add("id", DataTypes.StringType)
            .add("coreness", DataTypes.IntegerType)
        )
      )(_ union _)
    val rawCoreness = v
      .join(removed, Seq("grp", "id"), "left")
      .join(fullDegree.withColumnRenamed("a", "id"), Seq("grp", "id"), "left")
      .select(
        F.col("grp"),
        F.col("id"),
        F.col("coreness"),
        F.coalesce(F.col("degree"), F.lit(0L)).as("degree")
      )
    val coreness = Checkpoints.reliable(rawCoreness) // cut the lineage, then release the inputs
    v.unpersist()
    sym.unpersist()
    Result(coreness, rounds, left == 0L)
