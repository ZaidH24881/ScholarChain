package scholarchain.spark

import org.apache.spark.sql.{DataFrame, Row, SparkSession, functions as F}
import org.apache.spark.sql.expressions.Window
import org.apache.spark.sql.types.{DataTypes, StructType}
import scala.jdk.CollectionConverters.*

/**
 * Job 5: benchmark shortest paths and per-component path-length estimates, per window.
 *
 * '''Inputs''' (both per window):
 *   - vertices `(windowName, researcherId, componentId)`: the job 4 component table;
 *   - edges `(windowName, researcherA, researcherB, edgeId, jointPublicationCount,
 *     representativeWorkIds, pairWorkPointer)`: the job 2 coauthor edges; `pairWorkPointer` is the
 *     edge's `provenance.sourceRecordId`, which names the full supporting-work list in
 *     `graph/coauthor-pair-works`.
 *
 * '''Benchmark selection rule''' ([[selectBenchmarks]]). Deterministic, on the components of the
 * configured selection window. Every researcher gets the sampling key
 * `sha2(<seed> ":" <researcherId>, 256)`; "the first n" means the n smallest `(key, researcherId)`.
 * `L` is the largest component (ties: smallest component ID). With `s_0, s_1, ...` the first
 * researchers of `L` and `o_0, o_1, ...` the first researchers outside `L`:
 *   - `SAMPLED_LARGEST_COMPONENT` pair i = `(s_2i, s_2i+1)`, for i < `sampledPairs`;
 *   - `CROSS_COMPONENT` pair i = `(s_i, o_i)`, for i < `crossComponentPairs`;
 *   - `SAME_RESEARCHER` pair i = `(s_i, s_i)`, for i < `sameResearcherPairs`;
 *   - `CONFIGURED`: the spec's explicit pairs, as given.
 * Fewer pairs are produced when the window has fewer researchers. Only these bounded ID samples
 * reach the driver. The selected pairs are evaluated in every window.
 *
 * '''Path result per (pair, window)''' ([[shortestPaths]]), in this order:
 *   - `ENDPOINT_NOT_IN_WINDOW`: an endpoint has no dated work in the window;
 *   - `FOUND` with length 0: source equals target;
 *   - `DIFFERENT_COMPONENT`: the endpoints are in different job 4 components (exact);
 *   - otherwise a bounded BFS ([[FrontierBfs]]) from the source: `FOUND` (one shortest path, with
 *     the deterministic tie-break of [[FrontierBfs]]), or `NO_PATH_WITHIN_BOUND` with `boundReason`
 *     `MAX_DEPTH` (target farther than `maxDepth` hops) or `FRONTIER_CAP` (the search's frontier
 *     exceeded `frontierCap` vertices before reaching the target). An exhausted search inside one
 *     component would contradict job 4; it is reported as `NO_PATH` with `boundReason` `EXHAUSTED`
 *     and counted as an invariant failure by the job.
 *
 * Path evidence: one hop row per edge of a found path, with the edge ID, joint publication count,
 * representative (supporting) work IDs, and the pair-work pointer to the full supporting list.
 *
 * '''Path-length estimator''' ([[estimate]]). For each window, the components with at least
 * `estimatorMinComponentSize` researchers, largest first (ties: smallest ID), at most
 * `estimatorMaxComponents`. In each, the K sources with the smallest sampling keys (all members
 * when the component has at most K). A BFS without target or cap runs from every source to
 * `estimatorMaxDepth`. Over all (source, reached member) pairs with distance > 0:
 *   - `averagePathLength` = mean distance;
 *   - `effectiveDiameter` = 90th percentile of the distances, linearly interpolated (Spark
 *     `percentile`);
 *   - `maxObservedDistance`.
 * When every member is a source and no distance exceeds the depth bound, both values are exact
 * (`exact = true`) over all ordered member pairs. Bias: (1) sampling: K sources see the component
 * from K points only, and the smallest-key rule is a uniform sample only in expectation; (2)
 * truncation: members farther than `estimatorMaxDepth` from a source are not counted
 * (`unreachedPairs`), which biases both values downwards; the estimator reports that count rather
 * than hiding it.
 *
 * '''Shuffle boundaries.''' Those of [[FrontierBfs]], plus the endpoint-component joins (by window
 * and researcher), the hop reconstruction joins (by window, pair, vertex), the hop evidence join
 * (by window and canonical pair), the estimator's ranking windows (by window, and by window and
 * component), and the estimator aggregation (by window and component).
 */
object PathAnalysis:

  val SampledLargest: String = "SAMPLED_LARGEST_COMPONENT"
  val CrossComponent: String = "CROSS_COMPONENT"
  val SameResearcher: String = "SAME_RESEARCHER"
  val Configured: String     = "CONFIGURED"

  val Found: String               = "FOUND"
  val NoPathWithinBound: String   = "NO_PATH_WITHIN_BOUND"
  val DifferentComponent: String  = "DIFFERENT_COMPONENT"
  val EndpointNotInWindow: String = "ENDPOINT_NOT_IN_WINDOW"
  val NoPath: String              = "NO_PATH"

  /** The sampling key of a researcher ID column under `seed`. */
  def samplingKey(
      seed: Long,
      researcherId: org.apache.spark.sql.Column
  ): org.apache.spark.sql.Column =
    F.sha2(F.concat(F.lit(s"$seed:"), researcherId), 256)

  private val pairSchema = new StructType()
    .add("pairId", DataTypes.StringType, false)
    .add("selectionReason", DataTypes.StringType, false)
    .add("sourceResearcherId", DataTypes.StringType, false)
    .add("targetResearcherId", DataTypes.StringType, false)

  /**
   * The benchmark pairs `(pairId, selectionReason, sourceResearcherId, targetResearcherId)` (see
   * the object documentation). Bounded driver collection: at most
   * `max(2 * sampledPairs, crossComponentPairs, sameResearcherPairs)` IDs of the largest component,
   * `crossComponentPairs` IDs outside it, and one component row.
   */
  def selectBenchmarks(
      spark: SparkSession,
      vertices: DataFrame,
      p: PathSpec
  ): DataFrame =
    val inWindow = vertices
      .filter(F.col("windowName") === p.selectionWindow)
      .withColumn("sk", samplingKey(p.seed, F.col("researcherId")))
    // Bounded: one row.
    val largest = inWindow
      .groupBy("componentId")
      .agg(F.count(F.lit(1)).as("n"))
      .orderBy(F.desc("n"), F.asc("componentId"))
      .limit(1)
      .collect()
      .headOption
      .map(_.getAs[String]("componentId"))
    def firstIds(df: DataFrame, n: Int): Vector[String] =
      if n <= 0 then Vector.empty
      else
        // Bounded: at most n IDs.
        df.orderBy("sk", "researcherId")
          .limit(n)
          .select("researcherId")
          .collect()
          .toVector
          .map(_.getString(0))
    val (inside, outside) = largest match
      case None    => (Vector.empty[String], Vector.empty[String])
      case Some(l) =>
        val need = Seq(2 * p.sampledPairs, p.crossComponentPairs, p.sameResearcherPairs).max
        (
          firstIds(inWindow.filter(F.col("componentId") === l), need),
          firstIds(inWindow.filter(F.col("componentId") =!= l), p.crossComponentPairs)
        )
    def id(reason: String, i: Int): String = f"${reason.toLowerCase.replace('_', '-')}-$i%03d"
    val sampled                            = (0 until p.sampledPairs)
      .takeWhile(i => 2 * i + 1 < inside.size)
      .map(i => Row(id(SampledLargest, i), SampledLargest, inside(2 * i), inside(2 * i + 1)))
    val cross = (0 until p.crossComponentPairs)
      .takeWhile(i => i < inside.size && i < outside.size)
      .map(i => Row(id(CrossComponent, i), CrossComponent, inside(i), outside(i)))
    val same = (0 until p.sameResearcherPairs)
      .takeWhile(_ < inside.size)
      .map(i => Row(id(SameResearcher, i), SameResearcher, inside(i), inside(i)))
    val configured = p.configuredPairs.zipWithIndex.map((bp, i) =>
      Row(id(Configured, i), Configured, bp.source, bp.target)
    )
    spark.createDataFrame((sampled ++ cross ++ same ++ configured).asJava, pairSchema)

  /**
   * @param results
   *   one row per (pair, window); see the object documentation
   * @param hops
   *   `(windowName, pairId, hopIndex, fromResearcherId, toResearcherId, edgeId,
   *   jointPublicationCount, representativeWorkIds, pairWorkPointer)` for every found path
   * @param bfsRounds
   *   BFS rounds run
   * @param release
   *   unpersists the call's cached tables; call it after `results` and `hops` are written
   */
  final case class Paths(results: DataFrame, hops: DataFrame, bfsRounds: Int, release: () => Unit)

  /**
   * @param windowNames
   *   `(windowName)`: every configured window
   * @param pairs
   *   [[selectBenchmarks]] output
   */
  def shortestPaths(
      windowNames: DataFrame,
      vertices: DataFrame,
      edges: DataFrame,
      pairs: DataFrame,
      maxDepth: Int,
      frontierCap: Long,
      checkpointInterval: Int
  ): Paths =
    val cache  = new Persisted
    val v      = vertices.select("windowName", "researcherId", "componentId")
    val placed = cache.keep(
      pairs
        .crossJoin(windowNames.select("windowName"))
        .join(
          v.select(
            F.col("windowName"),
            F.col("researcherId").as("sourceResearcherId"),
            F.col("componentId").as("sourceComponentId")
          ),
          Seq("windowName", "sourceResearcherId"),
          "left"
        )
        .join(
          v.select(
            F.col("windowName"),
            F.col("researcherId").as("targetResearcherId"),
            F.col("componentId").as("targetComponentId")
          ),
          Seq("windowName", "targetResearcherId"),
          "left"
        )
        .withColumn(
          "precheck",
          F.when(
            F.col("sourceComponentId").isNull || F.col("targetComponentId").isNull,
            F.lit(EndpointNotInWindow)
          ).when(F.col("sourceResearcherId") === F.col("targetResearcherId"), F.lit(Found))
            .when(
              F.col("sourceComponentId") =!= F.col("targetComponentId"),
              F.lit(DifferentComponent)
            )
        )
    ) // read by the seeds, targets, cursor, and results

    val searched  = placed.filter(F.col("precheck").isNull)
    val adjacency = cache.keep(
      FrontierBfs
        .symmetric(
          edges.select(
            F.col("windowName").as("grp"),
            F.col("researcherA").as("src"),
            F.col("researcherB").as("dst")
          )
        )
        .join(
          searched.select(F.col("windowName").as("grp")).distinct(),
          Seq("grp"),
          "left_semi"
        )
    ) // read in every BFS round
    val bfs = FrontierBfs.run(
      adjacency,
      searched.select(
        F.col("windowName").as("grp"),
        F.col("pairId").as("key"),
        F.col("sourceResearcherId").as("source")
      ),
      Some(
        searched.select(
          F.col("windowName").as("grp"),
          F.col("pairId").as("key"),
          F.col("targetResearcherId").as("target")
        )
      ),
      maxDepth,
      Some(frontierCap),
      checkpointInterval
    )
    val states = bfs.states // checkpointed by the BFS

    // Walk predecessors from each found target back to its source; one join per hop.
    val found = states.filter(F.col("state") === FrontierBfs.Found)
    // Bounded scalar: the longest found path (at most maxDepth).
    val longest = found.agg(F.max("stateDepth")).collect().head
    val maxLen  = if longest.isNullAt(0) then 0 else longest.getInt(0)
    val visited = bfs.visited.select("grp", "key", "vertex", "dist", "pred")
    var cursor  = found
      .join(
        searched.select(
          F.col("windowName").as("grp"),
          F.col("pairId").as("key"),
          F.col("targetResearcherId").as("vertex")
        ),
        Seq("grp", "key")
      )
      .select("grp", "key", "vertex")
    val hopParts = Vector.newBuilder[DataFrame]
    // At most maxLen joins; the cursor holds one vertex per found path.
    for _ <- 1 to maxLen do
      val step = cursor.join(visited, Seq("grp", "key", "vertex")).filter(F.col("pred").isNotNull)
      hopParts += step.select(
        F.col("grp"),
        F.col("key"),
        F.col("dist").as("hopIndex"),
        F.col("pred").as("fromResearcherId"),
        F.col("vertex").as("toResearcherId")
      )
      cursor = step.select(F.col("grp"), F.col("key"), F.col("pred").as("vertex"))
    val hopSchema = new StructType()
      .add("grp", DataTypes.StringType)
      .add("key", DataTypes.StringType)
      .add("hopIndex", DataTypes.IntegerType)
      .add("fromResearcherId", DataTypes.StringType)
      .add("toResearcherId", DataTypes.StringType)
    val rawHops = hopParts
      .result()
      .foldLeft(
        pairs.sparkSession.createDataFrame(java.util.List.of[Row](), hopSchema)
      )(_ union _)
    val evidence = edges.select(
      F.col("windowName").as("grp"),
      F.col("researcherA").as("ea"),
      F.col("researcherB").as("eb"),
      F.col("edgeId"),
      F.col("jointPublicationCount"),
      F.col("representativeWorkIds"),
      F.col("pairWorkPointer")
    )
    // Read by the results and written as its own table.
    val hops = cache.keep(
      rawHops
        .withColumn("ea", F.least(F.col("fromResearcherId"), F.col("toResearcherId")))
        .withColumn("eb", F.greatest(F.col("fromResearcherId"), F.col("toResearcherId")))
        .join(evidence, Seq("grp", "ea", "eb"), "left")
        .select(
          F.col("grp").as("windowName"),
          F.col("key").as("pairId"),
          F.col("hopIndex"),
          F.col("fromResearcherId"),
          F.col("toResearcherId"),
          F.col("edgeId"),
          F.col("jointPublicationCount"),
          F.col("representativeWorkIds"),
          F.col("pairWorkPointer")
        )
    )

    val ordered = hops
      .groupBy("windowName", "pairId")
      .agg(
        F.array_sort(
          F.collect_list(F.struct(F.col("hopIndex"), F.col("toResearcherId"), F.col("edgeId")))
        ).as("seq")
      )
    val results = placed
      .join(
        states.select(
          F.col("grp").as("windowName"),
          F.col("key").as("pairId"),
          F.col("state"),
          F.col("stateDepth")
        ),
        Seq("windowName", "pairId"),
        "left"
      )
      .join(ordered, Seq("windowName", "pairId"), "left")
      .select(
        F.col("pairId"),
        F.col("selectionReason"),
        F.col("sourceResearcherId"),
        F.col("targetResearcherId"),
        F.col("windowName"),
        F.coalesce(
          F.col("precheck"),
          F.when(F.col("state") === FrontierBfs.Found, F.lit(Found))
            .when(
              F.col("state").isin(FrontierBfs.MaxDepth, FrontierBfs.FrontierCap),
              F.lit(NoPathWithinBound)
            )
            .otherwise(F.lit(NoPath))
        ).as("status"),
        F.when(F.col("precheck").isNull && F.col("state") =!= FrontierBfs.Found, F.col("state"))
          .as("boundReason"),
        F.when(F.col("precheck") === Found, F.lit(0))
          .when(F.col("state") === FrontierBfs.Found, F.col("stateDepth"))
          .as("pathLength"),
        F.when(
          F.col("precheck") === Found,
          F.array(F.col("sourceResearcherId"))
        ).when(
          F.col("state") === FrontierBfs.Found,
          F.concat(F.array(F.col("sourceResearcherId")), F.col("seq").getField("toResearcherId"))
        ).as("pathResearcherIds"),
        F.when(F.col("precheck") === Found, F.array().cast("array<string>"))
          .when(F.col("state") === FrontierBfs.Found, F.col("seq").getField("edgeId"))
          .as("hopEdgeIds"),
        F.when(F.col("precheck").isNull, F.col("stateDepth")).as("searchDepth"),
        F.lit(maxDepth).as("maxDepth"),
        F.lit(frontierCap).as("frontierCap"),
        F.col("sourceComponentId"),
        F.col("targetComponentId")
      )
    Paths(results, hops, bfs.rounds, () => cache.release())

  /**
   * @param estimates
   *   one row per estimated (window, component): `componentSize`, `sources`, `reachedPairs`,
   *   `unreachedPairs`, `averagePathLength`, `effectiveDiameter`, `maxObservedDistance`, `exact`,
   *   `maxDepth`, `sourcesPerComponent`, `seed`
   * @param bfsRounds
   *   BFS rounds run
   * @param release
   *   unpersists the call's cached tables; call it after `estimates` is written
   */
  final case class Estimates(estimates: DataFrame, bfsRounds: Int, release: () => Unit)

  def estimate(
      vertices: DataFrame,
      edges: DataFrame,
      p: PathSpec,
      checkpointInterval: Int
  ): Estimates =
    val cache  = new Persisted
    val v      = vertices.select("windowName", "researcherId", "componentId")
    val sizes  = v.groupBy("windowName", "componentId").agg(F.count(F.lit(1)).as("componentSize"))
    val chosen = sizes
      .filter(F.col("componentSize") >= p.estimatorMinComponentSize)
      .withColumn(
        "rank",
        F.row_number()
          .over(
            Window
              .partitionBy("windowName")
              .orderBy(F.desc("componentSize"), F.asc("componentId"))
          )
      )
      .filter(F.col("rank") <= p.estimatorMaxComponents)
      .drop("rank")
    // Read by the seeds and the aggregation.
    val sources = cache.keep(
      v
        .join(
          chosen.select("windowName", "componentId"),
          Seq("windowName", "componentId"),
          "left_semi"
        )
        .withColumn("sk", samplingKey(p.seed, F.col("researcherId")))
        .withColumn(
          "rank",
          F.row_number()
            .over(
              Window
                .partitionBy("windowName", "componentId")
                .orderBy(F.asc("sk"), F.asc("researcherId"))
            )
        )
        .filter(F.col("rank") <= p.estimatorSourcesPerComponent)
        .select("windowName", "componentId", "researcherId")
    )
    val adjacency = cache.keep(
      FrontierBfs
        .symmetric(
          edges.select(
            F.col("windowName").as("grp"),
            F.col("researcherA").as("src"),
            F.col("researcherB").as("dst")
          )
        )
        .join(chosen.select(F.col("windowName").as("grp")).distinct(), Seq("grp"), "left_semi")
    ) // every round
    val bfs = FrontierBfs.run(
      adjacency,
      sources.select(
        F.col("windowName").as("grp"),
        F.col("researcherId").as("key"),
        F.col("researcherId").as("source")
      ),
      None,
      p.estimatorMaxDepth,
      None,
      checkpointInterval
    )
    val dists = bfs.visited
      .filter(F.col("dist") > 0)
      .select(F.col("grp").as("windowName"), F.col("key").as("researcherId"), F.col("dist"))
      .join(sources, Seq("windowName", "researcherId"))
      .groupBy("windowName", "componentId")
      .agg(
        F.count(F.lit(1)).as("reachedPairs"),
        F.avg("dist").as("averagePathLength"),
        F.expr("percentile(dist, 0.9)").as("effectiveDiameter"),
        F.max("dist").as("maxObservedDistance")
      )
    val sourceCounts =
      sources.groupBy("windowName", "componentId").agg(F.count(F.lit(1)).as("sources"))
    val estimates = chosen
      .join(sourceCounts, Seq("windowName", "componentId"))
      .join(dists, Seq("windowName", "componentId"), "left")
      .select(
        F.col("windowName"),
        F.col("componentId"),
        F.col("componentSize"),
        F.col("sources"),
        F.coalesce(F.col("reachedPairs"), F.lit(0L)).as("reachedPairs"),
        (F.col("sources") * (F.col("componentSize") - 1L) - F
          .coalesce(F.col("reachedPairs"), F.lit(0L)))
          .as("unreachedPairs"),
        F.col("averagePathLength"),
        F.col("effectiveDiameter"),
        F.col("maxObservedDistance"),
        F.lit(p.estimatorMaxDepth).as("maxDepth"),
        F.lit(p.estimatorSourcesPerComponent).as("sourcesPerComponent"),
        F.lit(p.seed).as("seed")
      )
      .withColumn(
        "exact",
        F.col("sources") === F.col("componentSize") && F.col("unreachedPairs") === 0L
      )
    Estimates(estimates, bfs.rounds, () => cache.release())
