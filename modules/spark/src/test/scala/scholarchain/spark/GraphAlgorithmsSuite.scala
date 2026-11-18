package scholarchain.spark

import org.apache.spark.sql.{DataFrame, Row, functions as F}
import org.apache.spark.sql.types.{ArrayType, DataTypes, StructType}

/**
 * Jobs 5 to 8 directly on small in-memory graphs (no pipeline run). Every expected value is
 * computed by hand in the comments.
 */
class GraphAlgorithmsSuite extends SparkTestSession:

  // The algorithm calls here persist their inputs and hand back lazy outputs that the tests read;
  // release every cached table of the shared session before the next suite runs.
  override def afterAll(): Unit =
    try spark.catalog.clearCache()
    finally super.afterAll()

  private val vSchema = new StructType()
    .add("windowName", DataTypes.StringType)
    .add("researcherId", DataTypes.StringType)
    .add("componentId", DataTypes.StringType)
  private val eSchema = new StructType()
    .add("windowName", DataTypes.StringType)
    .add("researcherA", DataTypes.StringType)
    .add("researcherB", DataTypes.StringType)
    .add("edgeId", DataTypes.StringType)
    .add("jointPublicationCount", DataTypes.LongType)
    .add("representativeWorkIds", ArrayType(DataTypes.StringType))
    .add("weight", DataTypes.DoubleType)
    .add("pairWorkPointer", DataTypes.StringType)

  private def edgesOf(
      window: String,
      pairs: Seq[(String, String)],
      weights: Map[(String, String), Double] = Map.empty
  ): DataFrame =
    df(
      eSchema,
      pairs.map { (x, y) =>
        val (a, b) = if x < y then (x, y) else (y, x)
        val w      = weights.getOrElse((a, b), 1.0)
        Seq(window, a, b, s"e-$a-$b", w.toLong, Seq(s"work-$a-$b"), w, s"ptr/$a/$b")
      }
    )

  private def verticesOf(window: String, comps: Map[String, Seq[String]]): DataFrame =
    df(vSchema, comps.toSeq.flatMap((c, ms) => ms.map(m => Seq(window, m, c))))

  private val windowNames =
    df(new StructType().add("windowName", DataTypes.StringType), Seq(Seq("w")))

  // ---- checkpoints -----------------------------------------------------------------------------

  test("loop checkpoints do not inherit compounding join-size estimates") {
    // A loop state joined with itself every round: with Dataset.checkpoint the estimate is raised
    // to a power each round (8 rounds: more than 2^256 times the start); with the helper it stays
    // at Spark's fixed default for a fresh relation, whatever the round.
    val schema = new StructType().add("k", DataTypes.StringType).add("v", DataTypes.StringType)
    var x      = df(schema, Seq(Seq("a", "1"), Seq("b", "2")))
    val sizes  = (1 to 8).map { _ =>
      x = Checkpoints.reliable(x.join(x.withColumnRenamed("v", "w"), Seq("k")).select("k", "v"))
      x.queryExecution.optimizedPlan.stats.sizeInBytes
    }
    assertEquals(sizes.distinct.size, 1, sizes.toString)
    assertEquals(rowsOf(x, "k", "v"), Vector(Vector("a", "1"), Vector("b", "2")))
  }

  // ---- BFS -------------------------------------------------------------------------------------

  // Diamond a-b, a-c, b-d, c-d with the tail d-e-f; a separate pair x-y; an isolated z.
  // Components: {a..f}, {x, y}, {z}.
  private val bfsEdgeList =
    Seq("a" -> "b", "a" -> "c", "b" -> "d", "c" -> "d", "d" -> "e", "e" -> "f", "x" -> "y")
  private val bfsVertices = Map(
    "component:a" -> Seq("a", "b", "c", "d", "e", "f"),
    "component:x" -> Seq("x", "y"),
    "component:z" -> Seq("z")
  )
  private val pairSchema = new StructType()
    .add("pairId", DataTypes.StringType)
    .add("selectionReason", DataTypes.StringType)
    .add("sourceResearcherId", DataTypes.StringType)
    .add("targetResearcherId", DataTypes.StringType)
  private def pairs(ps: (String, String, String)*): DataFrame =
    df(pairSchema, ps.map((id, s, t) => Seq(id, "CONFIGURED", s, t)))

  private lazy val bfs = PathAnalysis.shortestPaths(
    windowNames,
    verticesOf("w", bfsVertices),
    edgesOf("w", bfsEdgeList),
    pairs(
      ("p1", "a", "d"),
      ("p2", "d", "a"),
      ("p3", "a", "x"),
      ("p4", "a", "f"),
      ("p5", "a", "a"),
      ("p6", "a", "q"),
      ("p7", "a", "e")
    ),
    3,
    100L,
    2
  )

  test("BFS: shortest path on a known graph, with hop evidence") {
    val r = rowsOf(
      bfs.results,
      "pairId",
      "status",
      "boundReason",
      "pathLength",
      "pathResearcherIds",
      "hopEdgeIds"
    )
    assertEquals(
      r,
      Vector(
        Vector("p1", "FOUND", "null", "2", "[a,b,d]", "[e-a-b,e-b-d]"),
        Vector("p2", "FOUND", "null", "2", "[d,b,a]", "[e-b-d,e-a-b]"),
        Vector("p3", "DIFFERENT_COMPONENT", "null", "null", "null", "null"),
        Vector("p4", "NO_PATH_WITHIN_BOUND", "MAX_DEPTH", "null", "null", "null"), // a-f is 4 hops
        Vector("p5", "FOUND", "null", "0", "[a]", "[]"),
        Vector("p6", "ENDPOINT_NOT_IN_WINDOW", "null", "null", "null", "null"),
        Vector("p7", "FOUND", "null", "3", "[a,b,d,e]", "[e-a-b,e-b-d,e-d-e]")
      )
    )
    assertEquals(
      rowsOf(
        bfs.hops.filter(F.col("pairId") === "p1"),
        "hopIndex",
        "fromResearcherId",
        "toResearcherId",
        "edgeId",
        "jointPublicationCount",
        "representativeWorkIds",
        "pairWorkPointer"
      ),
      Vector(
        Vector("1", "a", "b", "e-a-b", "1", "[work-a-b]", "ptr/a/b"),
        Vector("2", "b", "d", "e-b-d", "1", "[work-b-d]", "ptr/b/d")
      )
    )
  }

  test("BFS: the tie-break does not depend on input order or partitioning") {
    // Both a-b-d and a-c-d are shortest; the smallest predecessor (b) wins every time.
    val shuffled = edgesOf("w", bfsEdgeList.reverse.map(_.swap)).repartition(3)
    val again    = PathAnalysis.shortestPaths(
      windowNames,
      verticesOf("w", bfsVertices).repartition(3),
      shuffled,
      pairs(("p1", "a", "d"), ("p2", "d", "a")),
      3,
      100L,
      1
    )
    assertEquals(
      rowsOf(again.results, "pairId", "pathResearcherIds"),
      Vector(Vector("p1", "[a,b,d]"), Vector("p2", "[d,b,a]"))
    )
  }

  test("BFS: a frontier above the cap is reported, not hidden") {
    // From a, depth 1 reaches {b, c}: two vertices exceed a cap of 1 before d is found.
    val capped = PathAnalysis.shortestPaths(
      windowNames,
      verticesOf("w", bfsVertices),
      edgesOf("w", bfsEdgeList),
      pairs(("p1", "a", "d")),
      3,
      1L,
      1
    )
    assertEquals(
      rowsOf(capped.results, "status", "boundReason", "searchDepth"),
      Vector(Vector("NO_PATH_WITHIN_BOUND", "FRONTIER_CAP", "1"))
    )
  }

  // ---- path-length estimator -------------------------------------------------------------------

  test("path length: every source sampled on a path graph gives the exact values") {
    // Path a-b-c-d. Ordered pair distances: six of 1, four of 2, two of 3.
    // Mean = (6 + 8 + 6) / 12 = 5/3. Sorted, position 0.9 * 11 = 9.9 lies between the 10th value
    // (2) and the 11th (3): p90 = 2 + 0.9 * (3 - 2) = 2.9.
    // Window t (same call, depth bound 3) holds the path p1-...-p5: ordered distances 8 of 1, 6 of
    // 2, 4 of 3, and 2 of 4. The two distance-4 pairs are beyond the bound: reached 18, unreached
    // 2, mean (8 + 12 + 12) / 18 = 16/9, not exact.
    val five = Seq("p1", "p2", "p3", "p4", "p5")
    val v    =
      verticesOf("w", Map("component:a" -> Seq("a", "b", "c", "d"), "component:z" -> Seq("z")))
        .union(verticesOf("t", Map("component:p1" -> five)))
    val e = edgesOf("w", Seq("a" -> "b", "b" -> "c", "c" -> "d"))
      .union(edgesOf("t", five.sliding(2).map(p => p(0) -> p(1)).toSeq))
    val spec = PathSpec(3, 100L, "w", Vector.empty, 0, 0, 0, 1L, 10, 2, 5, 3)
    val all  = PathAnalysis.estimate(v, e, spec, 2).estimates.collect()
    assertEquals(all.length, 2) // the singleton is below the minimum size
    val r = all.find(_.getAs[String]("windowName") == "w").get
    assertEquals(r.getAs[String]("componentId"), "component:a")
    assertEquals(r.getAs[Long]("sources"), 4L)
    assertEquals(r.getAs[Long]("reachedPairs"), 12L)
    assertEquals(r.getAs[Long]("unreachedPairs"), 0L)
    assertEqualsDouble(r.getAs[Double]("averagePathLength"), 5.0 / 3.0, 1e-12)
    assertEqualsDouble(r.getAs[Double]("effectiveDiameter"), 2.9, 1e-12)
    assertEquals(r.getAs[Int]("maxObservedDistance"), 3)
    assert(r.getAs[Boolean]("exact"))

    // Truncation at the depth bound is reported, not hidden.
    val t = all.find(_.getAs[String]("windowName") == "t").get
    assertEquals(t.getAs[Long]("reachedPairs"), 18L)
    assertEquals(t.getAs[Long]("unreachedPairs"), 2L)
    assertEqualsDouble(t.getAs[Double]("averagePathLength"), 16.0 / 9.0, 1e-12)
    assert(!t.getAs[Boolean]("exact"))
  }

  // ---- label propagation -----------------------------------------------------------------------

  private val clique1                 = Seq("v1", "v2", "v3", "v4")
  private val clique2                 = Seq("v5", "v6", "v7", "v8")
  private def clique(vs: Seq[String]) = vs.combinations(2).map(p => p(0) -> p(1)).toSeq
  private val twoCliques              = clique(clique1) ++ clique(clique2) :+ ("v4" -> "v5")

  // One LPA run over two windows: "w" holds the two cliques, "pair" a single edge u-w (the
  // bipartite case that oscillated forever under the work order 03 synchronous update). The cap of
  // 5 rounds is not reached: both windows reach a fixed point in round 3. Every step below holds
  // for any seed, because the independent sets are forced (see the comments).
  private lazy val lpa = CommunityDetection.build(
    verticesOf("w", Map("c" -> (clique1 ++ clique2)))
      .union(verticesOf("pair", Map("c" -> Seq("u", "w")))),
    edgesOf("w", twoCliques).union(edgesOf("pair", Seq("u" -> "w"))),
    CommunitySpec(5, 0.0, 11L),
    2
  )

  test("label propagation: two cliques joined by one edge give two communities") {
    // Round 1 (synchronous; all scores tie at 1, so the smallest neighbour label wins): v1 -> v2,
    // v2..v4 -> v1, v5 -> v4, v6..v8 -> v5. Round 2: only v1 (three v1 votes against its v2) and v5
    // (three v5 votes against its v4) are unstable; they are not adjacent, so both update whatever
    // their keys: v1 -> v1, v5 -> v5. Round 3: no vertex is unstable (v4 sees 3 x v1 and 1 x v5,
    // v5 sees 3 x v5 and 1 x v1): stop, converged.
    val out = lpa
    assert(out.lpa.converged)
    assertEquals(out.lpa.iterations, 3)
    assertEquals(out.lpa.lastRound("w"), (8L, 0L, 0.0)) // fixed point: no unstable vertex
    assertEquals(out.lpa.lastApplied("w"), 2L)
    assertEquals(out.lpa.fixedPointRound.get("w"), Some(3))
    assertEquals(out.lpa.stopRuleSinceRound.get("w"), Some(3)) // threshold 0: the fixed point
    // Review m1: the window reached its fixed point in round 3, so its records say converged.
    val conv = CommunityDetection.windowConvergence(out.lpa)
    assertEquals(
      conv("w"),
      CommunityDetection.WindowConvergence(CommunityDetection.FixedPoint, true, 3, Some(3), 0L, 0.0)
    )
    assertEquals(
      conv("w").parameters,
      Map(
        "stopReason"            -> "FIXED_POINT",
        "fixedPointRound"       -> "3",
        "finalUnstableCount"    -> "0",
        "finalUnstableFraction" -> "0.0"
      )
    )
    val members = rowsOf(
      out.membership.filter(F.col("windowName") === "w"),
      "researcherId",
      "communityId",
      "communitySize"
    )
    assertEquals(
      members,
      (clique1.map(v => Vector(v, "community:v1", "4")) ++ clique2.map(v =>
        Vector(v, "community:v5", "4")
      )).toVector
    )
    assertEquals(
      rowsOf(
        out.crossEdges.filter(F.col("windowName") === "w"),
        "edgeId",
        "communityA",
        "communityB"
      ),
      Vector(Vector("e-v4-v5", "community:v1", "community:v5"))
    )
    // m = 13; each community: 6 internal edges, degree sum 13. Q = 2 * (6/13 - (13/26)^2).
    val q = out.quality.filter(F.col("windowName") === "w").collect().head
    assertEqualsDouble(q.getAs[Double]("modularity"), 12.0 / 13.0 - 0.5, 1e-12)
    assertEqualsDouble(q.getAs[Double]("unweightedModularity"), 12.0 / 13.0 - 0.5, 1e-12)
    assertEquals(q.getAs[Long]("crossCommunityEdges"), 1L)
  }

  test("label propagation: the work order 03 oscillating bipartite edge now converges") {
    // Round 1 (synchronous): u -> w and w -> u, the swap that repeated forever before. Round 2: both
    // are unstable and adjacent, so only the one with the smaller key updates and takes the other's
    // label. Round 3: both agree, nothing is unstable. One community {u, w}, named after u.
    val out = lpa
    assert(out.lpa.converged)
    assertEquals(out.lpa.lastRound("pair"), (2L, 0L, 0.0))
    assertEquals(out.lpa.lastApplied("pair"), 1L)
    assertEquals(out.lpa.fixedPointRound.get("pair"), Some(3))
    assertEquals(
      rowsOf(out.membership.filter(F.col("windowName") === "pair"), "researcherId", "communityId"),
      Vector(Vector("u", "community:u"), Vector("w", "community:u"))
    )
  }

  test("label propagation: the cap stops a run before its fixed point and says so") {
    // With a cap of 2 the pair is still unstable after its round-2 update was evaluated: round 2
    // applies the update, so the loop ends by the cap without a stability round.
    val capped = CommunityDetection.labelPropagation(
      verticesOf("pair", Map("c" -> Seq("u", "w")))
        .select(F.col("windowName").as("grp"), F.col("researcherId").as("id")),
      edgesOf("pair", Seq("u" -> "w")).select(
        F.col("windowName").as("grp"),
        F.col("researcherA").as("src"),
        F.col("researcherB").as("dst"),
        F.col("weight")
      ),
      2,
      0.0,
      11L,
      1
    )
    assert(!capped.converged)
    assertEquals(capped.iterations, 2)
    assertEquals(
      capped.lastRound("pair"),
      (2L, 2L, 1.0)
    ) // both unstable when round 2 was evaluated
    assertEquals(capped.fixedPointRound.get("pair"), None)
    assertEquals(capped.stopRuleSinceRound.get("pair"), None)
    // Review m1: a window stopped by the cap is not converged; it used both rounds.
    val conv = CommunityDetection.windowConvergence(capped)("pair")
    assertEquals(
      conv,
      CommunityDetection.WindowConvergence(CommunityDetection.RoundCap, false, 2, None, 2L, 1.0)
    )
    assertEquals(conv.parameters.get("stopReason"), Some("ROUND_CAP"))
    assertEquals(conv.parameters.get("fixedPointRound"), None)
  }

  test("label propagation: a window stopped by the change threshold is not converged") {
    // Windows "w" (two cliques) and "iso" (z without edges), threshold 0.3. Round 1: iso has no
    // unstable vertex (its fixed point); w has 8 of 8 unstable, so round 1 is applied. Round 2: w
    // has 2 of 8 unstable (v1 and v5), 0.25 < 0.3, and iso 0: the stop rule ends the loop without
    // applying round 2. w stopped by the threshold with 2 vertices still unstable.
    val out = CommunityDetection.labelPropagation(
      verticesOf("w", Map("c" -> (clique1 ++ clique2)))
        .union(verticesOf("iso", Map("c" -> Seq("z"))))
        .select(F.col("windowName").as("grp"), F.col("researcherId").as("id")),
      edgesOf("w", twoCliques).select(
        F.col("windowName").as("grp"),
        F.col("researcherA").as("src"),
        F.col("researcherB").as("dst"),
        F.col("weight")
      ),
      5,
      0.3,
      11L,
      2
    )
    assert(out.converged) // the loop-level flag: the stop rule, not the cap, ended the loop
    assertEquals(out.iterations, 2)
    val conv = CommunityDetection.windowConvergence(out)
    assertEquals(
      conv("w"),
      CommunityDetection.WindowConvergence(
        CommunityDetection.ChangeThreshold,
        false,
        2,
        None,
        2L,
        0.25
      )
    )
    assertEquals(
      conv("w").parameters,
      Map(
        "stopReason"            -> "CHANGE_THRESHOLD",
        "finalUnstableCount"    -> "2",
        "finalUnstableFraction" -> "0.25"
      )
    )
    // iso reached its fixed point in round 1: converged, with 1 round used.
    assertEquals(
      conv("iso"),
      CommunityDetection.WindowConvergence(CommunityDetection.FixedPoint, true, 1, Some(1), 0L, 0.0)
    )
  }

  test("label propagation: per-window rounds to the fixed point and to the stop rule") {
    // Windows "w" (two cliques), "pair" (u-w), and "iso" (one vertex z without edges), threshold
    // 0.3. Round 1: iso has no vote, so no unstable vertex (fixed point and stop rule in round 1);
    // w has 8 of 8 unstable, pair 2 of 2. Round 2: w has 2 of 8 unstable (v1 and v5, see the
    // two-cliques test), 0.25 < 0.3, so w meets the stop rule from round 2 on; pair has 2 of 2, so
    // the loop goes on and applies round 2 everywhere. Round 3: nothing is unstable anywhere.
    val out = CommunityDetection.labelPropagation(
      verticesOf("w", Map("c" -> (clique1 ++ clique2)))
        .union(verticesOf("pair", Map("c" -> Seq("u", "w"))))
        .union(verticesOf("iso", Map("c" -> Seq("z"))))
        .select(F.col("windowName").as("grp"), F.col("researcherId").as("id")),
      edgesOf("w", twoCliques)
        .union(edgesOf("pair", Seq("u" -> "w")))
        .select(
          F.col("windowName").as("grp"),
          F.col("researcherA").as("src"),
          F.col("researcherB").as("dst"),
          F.col("weight")
        ),
      5,
      0.3,
      11L,
      2
    )
    assert(out.converged)
    assertEquals(out.iterations, 3)
    assertEquals(out.fixedPointRound, Map("iso" -> 1, "w" -> 3, "pair" -> 3))
    assertEquals(out.stopRuleSinceRound, Map("iso" -> 1, "w" -> 2, "pair" -> 3))
    assertEquals(out.lastRound("iso"), (1L, 0L, 0.0))
    // Review m1: per-window rounds used differ (iso 1, w and pair 3), and all three windows reached
    // a fixed point, so all are converged; w met the threshold in round 2 but kept updating.
    val conv = CommunityDetection.windowConvergence(out)
    assertEquals(conv.view.mapValues(_.iterations).toMap, Map("iso" -> 1, "w" -> 3, "pair" -> 3))
    assert(conv.values.forall(c => c.converged && c.stopReason == CommunityDetection.FixedPoint))
  }

  test("label propagation: results do not depend on partitioning") {
    // Two cliques, the bipartite pair, and a 6-cycle with a chord, read with 1 and with 5 input
    // partitions and 2 or 7 shuffle partitions: the same communities.
    val cycle = Seq(
      "c1" -> "c2",
      "c2" -> "c3",
      "c3" -> "c4",
      "c4" -> "c5",
      "c5" -> "c6",
      "c6" -> "c1",
      "c1" -> "c4"
    )
    val vs =
      verticesOf("w", Map("c" -> (clique1 ++ clique2 ++ Seq("c1", "c2", "c3", "c4", "c5", "c6"))))
        .union(verticesOf("pair", Map("c" -> Seq("u", "w"))))
    val es = edgesOf("w", twoCliques ++ cycle, Map(("v4", "v5") -> 2.0, ("c1", "c4") -> 3.0))
      .union(edgesOf("pair", Seq("u" -> "w")))
    def membership(parts: Int, shuffle: String): Vector[Vector[String]] =
      val before = spark.conf.get("spark.sql.shuffle.partitions")
      spark.conf.set("spark.sql.shuffle.partitions", shuffle)
      try
        val out = CommunityDetection.build(
          vs.repartition(parts),
          es.repartition(parts),
          CommunitySpec(20, 0.0, 5L),
          1
        )
        assert(out.lpa.converged)
        rowsOf(out.membership, "windowName", "researcherId", "communityId", "communitySize")
      finally spark.conf.set("spark.sql.shuffle.partitions", before)
    assertEquals(membership(5, "7"), membership(1, "2"))
  }

  // ---- bridges ---------------------------------------------------------------------------------

  test("bridges: cross-community degree and participation by hand, including k = 0") {
    // Communities A = v1..v4, B = v5..v8, D = {v10}, C = {v9} (isolated). Edges: both cliques,
    // v4-v5 (weight 2), v10-v1, v10-v8; all other weights 1.
    val mSchema = new StructType()
      .add("windowName", DataTypes.StringType)
      .add("researcherId", DataTypes.StringType)
      .add("communityId", DataTypes.StringType)
    val membership = df(
      mSchema,
      clique1.map(v => Seq("w", v, "A")) ++ clique2.map(v => Seq("w", v, "B")) ++
        Seq(Seq("w", "v9", "C"), Seq("w", "v10", "D"))
    )
    val e = edgesOf("w", twoCliques ++ Seq("v1" -> "v10", "v8" -> "v10"), Map(("v4", "v5") -> 2.0))
    val got = BridgeMeasures
      .build(membership, e)
      .collect()
      .map(r =>
        r.getAs[String]("researcherId") -> (
          r.getAs[Long]("degree"),
          r.getAs[Long]("crossCommunityDegree"),
          r.getAs[Double]("crossCommunityWeight"),
          r.getAs[Long]("distinctNeighbourCommunities"),
          Option(r.getAs[Any]("participationCoefficient")).map(_.asInstanceOf[Double]),
          Option(r.getAs[Any]("weightedParticipationCoefficient")).map(_.asInstanceOf[Double])
        )
      )
      .toMap
    // v4: k = 4 (3 into A, 1 into B): P = 1 - (9 + 1)/16 = 0.375; s = 5 (3 + 2): Pw = 1 - 13/25.
    assertEquals(got("v4"), (4L, 1L, 2.0, 1L, Some(0.375), Some(1.0 - 13.0 / 25.0)))
    assertEquals(got("v5"), (4L, 1L, 2.0, 1L, Some(0.375), Some(1.0 - 13.0 / 25.0)))
    // v1: 3 into A, 1 into D: P = Pw = 0.375.
    assertEquals(got("v1"), (4L, 1L, 1.0, 1L, Some(0.375), Some(0.375)))
    assertEquals(got("v2"), (3L, 0L, 0.0, 0L, Some(0.0), Some(0.0)))
    // v10: one edge into A, one into B: P = 1 - (1/4 + 1/4) = 0.5; two neighbouring communities.
    assertEquals(got("v10"), (2L, 2L, 2.0, 2L, Some(0.5), Some(0.5)))
    // v9: no edge, participation undefined.
    assertEquals(got("v9"), (0L, 0L, 0.0, 0L, None, None))
  }

  // ---- k-core ----------------------------------------------------------------------------------

  test("k-core: 4-clique with a pendant path, triangle with a tail, isolated vertex") {
    // g1: clique a, b, c, d (coreness 3), path d-e-f (coreness 1), isolated i (0).
    // g2: triangle x, y, z (2) with the tail z-t (1).
    val vSchema2 =
      new StructType().add("grp", DataTypes.StringType).add("id", DataTypes.StringType)
    val e2Schema = new StructType()
      .add("grp", DataTypes.StringType)
      .add("src", DataTypes.StringType)
      .add("dst", DataTypes.StringType)
    val vs = df(
      vSchema2,
      Seq("a", "b", "c", "d", "e", "f", "i").map(v => Seq("g1", v)) ++
        Seq("x", "y", "z", "t").map(v => Seq("g2", v))
    )
    val es = df(
      e2Schema,
      clique(Seq("a", "b", "c", "d")).map((s, d) => Seq("g1", s, d)) ++
        Seq(Seq("g1", "d", "e"), Seq("g1", "e", "f")) ++
        Seq(Seq("g2", "x", "y"), Seq("g2", "y", "z"), Seq("g2", "x", "z"), Seq("g2", "z", "t"))
    )
    val r = Coreness.run(spark, vs, es, 20)
    assert(r.converged)
    assertEquals(
      rowsOf(r.coreness, "grp", "id", "coreness", "degree"),
      Vector(
        Vector("g1", "a", "3", "3"),
        Vector("g1", "b", "3", "3"),
        Vector("g1", "c", "3", "3"),
        Vector("g1", "d", "3", "4"),
        Vector("g1", "e", "1", "2"),
        Vector("g1", "f", "1", "1"),
        Vector("g1", "i", "0", "0"),
        Vector("g2", "t", "1", "1"),
        Vector("g2", "x", "2", "2"),
        Vector("g2", "y", "2", "2"),
        Vector("g2", "z", "2", "3")
      )
    )
    // A cap below the rounds needed leaves vertices without coreness and says so.
    val short = Coreness.run(spark, vs, es, 1)
    assert(!short.converged)
    assert(short.coreness.filter(F.col("coreness").isNull).count() > 0L)
  }
