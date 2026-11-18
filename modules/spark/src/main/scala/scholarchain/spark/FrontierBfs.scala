package scholarchain.spark

import org.apache.spark.sql.{DataFrame, functions as F}
import org.apache.spark.storage.StorageLevel

/**
 * Bounded multi-source breadth-first search as an iterative DataFrame frontier expansion. Many
 * independent searches run together: each search has a group `grp` (the window, so searches never
 * leave their window's graph) and a key `key` (a benchmark pair ID, or a sampled source). Nothing
 * about the graph reaches the driver; the driver sees one scalar per round (the frontier size).
 *
 * Per round `d = 1, 2, ..., maxDepth`:
 *
 *   1. Expand: join the frontier (the vertices first reached at depth `d - 1`) with the symmetric
 *      adjacency by `(grp, vertex)`; drop vertices the search already visited (`left_anti` on
 *      `(grp, key, vertex)`); per `(grp, key, vertex)` keep the smallest predecessor (ordinal
 *      order). These rows are the vertices first reached at depth `d`.
 *   2. With targets: a search whose target is among the new vertices is done (`FOUND` at `d`).
 *   3. With a frontier cap: a search (not found in this round) whose new frontier has more than
 *      `frontierCap` vertices is done (`FRONTIER_CAP` at `d`); it is not expanded further.
 *   4. The new vertices join the visited table; the next frontier is the new vertices of the
 *      searches that are not done. The loop ends when the frontier is empty or after `maxDepth`
 *      rounds.
 *
 * Final state of each search: `FOUND`, `FRONTIER_CAP`, `MAX_DEPTH` (still expanding when the depth
 * bound was reached), or `EXHAUSTED` (no new vertex; the search reached everything it could).
 *
 * '''Deterministic shortest path.''' Each vertex keeps the smallest predecessor among the vertices
 * of depth `d - 1` adjacent to it. Every such predecessor lies on a shortest path from the source,
 * so following predecessors from the target gives a shortest path; among all shortest paths it is
 * the one whose vertex sequence read from the target back to the source is lexicographically
 * smallest (ordinal order of researcher IDs). The result is the same on every run and partitioning.
 *
 * '''Checkpointing.''' The loop state (visited, frontier, and finished-search tables) is reliably
 * checkpointed every `checkpointInterval` rounds (and once more at the end when rounds remain
 * uncovered) and persisted in between. The loop inputs (seeds, the initial visited table, and the
 * caller's adjacency) have short lineage and are persisted, not checkpointed: a reliable checkpoint
 * costs an extra job that recomputes its input, and only loop state needs its lineage cut.
 *
 * '''Shuffle boundaries per round.''' The adjacency join (by `(grp, vertex)`), the anti-join
 * against the visited table and the `groupBy` for the smallest predecessor (both by
 * `(grp, key, vertex)`), the target join and the frontier-size `groupBy` (by `(grp, key)`), and the
 * anti-join of done searches.
 */
object FrontierBfs:

  /** Final states. */
  val Found: String       = "FOUND"
  val FrontierCap: String = "FRONTIER_CAP"
  val MaxDepth: String    = "MAX_DEPTH"
  val Exhausted: String   = "EXHAUSTED"

  /**
   * @param visited
   *   `(grp, key, vertex, dist, pred)`: every vertex each search reached, with its BFS depth and
   *   its smallest predecessor (null for the source)
   * @param states
   *   `(grp, key, state, stateDepth)`: one row per search; `stateDepth` is the round in which the
   *   state was reached (`FOUND`, `FRONTIER_CAP`) or the last round run (`MAX_DEPTH`, `EXHAUSTED`)
   * @param rounds
   *   rounds run
   */
  final case class Result(visited: DataFrame, states: DataFrame, rounds: Int)

  /** Both directions of every edge `(grp, src, dst)`, without self-loops, as `(grp, a, b)`. */
  def symmetric(edges: DataFrame): DataFrame =
    val e = edges.select("grp", "src", "dst").filter(F.col("src") =!= F.col("dst"))
    e.select(F.col("grp"), F.col("src").as("a"), F.col("dst").as("b"))
      .union(e.select(F.col("grp"), F.col("dst").as("a"), F.col("src").as("b")))
      .distinct()

  /**
   * @param adjacency
   *   `(grp, a, b)`, symmetric (see [[symmetric]])
   * @param seeds
   *   `(grp, key, source)`: one source per search (keys unique within a group)
   * @param targets
   *   `(grp, key, target)` for searches that stop at a target, or `None` (searches run until the
   *   frontier is empty or the depth bound)
   * @param frontierCap
   *   `None` for no cap
   */
  def run(
      adjacency: DataFrame,
      seeds: DataFrame,
      targets: Option[DataFrame],
      maxDepth: Int,
      frontierCap: Option[Long],
      checkpointInterval: Int
  ): Result =
    require(maxDepth >= 1, "maxDepth must be >= 1")
    require(checkpointInterval >= 1, "checkpointInterval must be >= 1")
    // Inputs of the loop (short lineage from the caller's tables): persisted, not checkpointed.
    val searches = seeds.select("grp", "key").distinct().persist(StorageLevel.MEMORY_AND_DISK)
    val initial  = seeds
      .select(
        F.col("grp"),
        F.col("key"),
        F.col("source").as("vertex"),
        F.lit(0).as("dist"),
        F.lit(null).cast("string").as("pred")
      )
      .persist(StorageLevel.MEMORY_AND_DISK)
    var visited: DataFrame  = initial
    var frontier: DataFrame = visited.select("grp", "key", "vertex")
    val noneDone            = searches
      .select(F.col("grp"), F.col("key"), F.lit("").as("state"), F.lit(0).as("stateDepth"))
      .limit(0)
    val stopping = targets.nonEmpty || frontierCap.nonEmpty
    // Finished searches (at most one row per search).
    var done: DataFrame = noneDone
    var pending         = List.empty[DataFrame] // persisted tables not yet covered by a checkpoint
    var depth           = 0
    var frontierSize    = frontier.count()      // bounded scalar
    // Loop state is local to this call on the driver; each round's tables are immutable.
    while frontierSize > 0L && depth < maxDepth do
      depth += 1
      val reached = frontier
        .join(adjacency.withColumnRenamed("a", "vertex"), Seq("grp", "vertex"))
        .select(F.col("grp"), F.col("key"), F.col("b").as("next"), F.col("vertex").as("from"))
        .withColumnRenamed("next", "vertex")
        .join(visited.select("grp", "key", "vertex"), Seq("grp", "key", "vertex"), "left_anti")
        .groupBy("grp", "key", "vertex")
        .agg(F.min("from").as("pred"))
        .select(F.col("grp"), F.col("key"), F.col("vertex"), F.lit(depth).as("dist"), F.col("pred"))
        .persist(StorageLevel.MEMORY_AND_DISK)
      val found = targets match
        case Some(t) =>
          reached
            .join(
              t.select(F.col("grp"), F.col("key"), F.col("target").as("vertex")),
              Seq("grp", "key", "vertex")
            )
            .select(
              F.col("grp"),
              F.col("key"),
              F.lit(Found).as("state"),
              F.lit(depth).as("stateDepth")
            )
        case None => noneDone
      val capped = frontierCap match
        case Some(cap) =>
          reached
            .groupBy("grp", "key")
            .agg(F.count(F.lit(1)).as("n"))
            .filter(F.col("n") > cap)
            .join(found.select("grp", "key"), Seq("grp", "key"), "left_anti")
            .select(
              F.col("grp"),
              F.col("key"),
              F.lit(FrontierCap).as("state"),
              F.lit(depth).as("stateDepth")
            )
        case None => noneDone
      val nowDone =
        if stopping then found.union(capped).persist(StorageLevel.MEMORY_AND_DISK) else noneDone
      val nextFrontier = reached
        .select("grp", "key", "vertex")
        .join(nowDone.select("grp", "key"), Seq("grp", "key"), "left_anti")
      val nextVisited = visited.union(reached)
      val nextDone    = if stopping then done.union(nowDone) else noneDone
      if depth % checkpointInterval == 0 then
        // Checkpoint round: cut every lineage, then release the cached rounds.
        frontier = Checkpoints.reliable(nextFrontier)
        visited = Checkpoints.reliable(nextVisited)
        done = if stopping then Checkpoints.reliable(nextDone) else noneDone
        (reached :: nowDone :: pending).foreach(_.unpersist())
        pending = Nil
      else
        frontier = nextFrontier.persist(StorageLevel.MEMORY_AND_DISK)
        visited = nextVisited
        done = nextDone
        pending = frontier :: reached :: nowDone :: pending
      frontierSize = frontier.count() // bounded scalar; also materializes a persisted frontier

    // A search still holding a frontier after the last round stopped at the depth bound; one with
    // an empty frontier and no other state reached everything it could.
    val stillOpen = frontier.select("grp", "key").distinct().withColumn("open", F.lit(true))
    val rawStates = searches
      .join(done, Seq("grp", "key"), "left")
      .join(stillOpen, Seq("grp", "key"), "left")
      .select(
        F.col("grp"),
        F.col("key"),
        F.coalesce(
          F.col("state"),
          F.when(F.col("open"), F.lit(MaxDepth)).otherwise(F.lit(Exhausted))
        ).as("state"),
        F.coalesce(F.col("stateDepth"), F.lit(depth)).as("stateDepth")
      )
    // Cut the lineage of the outputs, then release every table this call persisted. The states of
    // searches without a stop rule are not used by callers and stay lazy (recomputed if read).
    val states              = if stopping then Checkpoints.reliable(rawStates) else rawStates
    val visitedIsCheckpoint = depth > 0 && depth % checkpointInterval == 0
    if !visitedIsCheckpoint then visited = Checkpoints.reliable(visited)
    (searches :: initial :: pending).foreach(_.unpersist())
    Result(visited, states, depth)
