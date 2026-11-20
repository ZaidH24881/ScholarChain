package scholarchain.tests.adversarial

import org.apache.spark.sql.{DataFrame, functions as F}
import org.apache.spark.sql.types.{ArrayType, DataTypes, StructType}
import scholarchain.spark.{
  BenchmarkPair,
  BridgeMeasures,
  ConnectedComponents,
  Coreness,
  PathAnalysis,
  PathSpec
}

/**
 * Phase 11 work order 01, categories 7 and 8: empty and disconnected graphs, and hand-computed
 * known graphs, through the production Spark algorithms (`ConnectedComponents`, `Coreness`,
 * `BridgeMeasures`, `PathAnalysis`) on small in-memory DataFrames. Every expected value is derived
 * in the comments from the algorithm contracts documented on those objects.
 */
class GraphKnownCasesAdversarialSuite extends AdvSparkSuite:

  private val gvSchema =
    new StructType().add("grp", DataTypes.StringType).add("id", DataTypes.StringType)
  private val geSchema = new StructType()
    .add("grp", DataTypes.StringType)
    .add("src", DataTypes.StringType)
    .add("dst", DataTypes.StringType)

  private def gv(grp: String, ids: Seq[String]): DataFrame = df(gvSchema, ids.map(i => Seq(grp, i)))
  private def ge(grp: String, es: Seq[(String, String)]): DataFrame =
    df(geSchema, es.map((a, b) => Seq(grp, a, b)))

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
  private val mSchema = new StructType()
    .add("windowName", DataTypes.StringType)
    .add("researcherId", DataTypes.StringType)
    .add("communityId", DataTypes.StringType)
  private val pairSchema = new StructType()
    .add("pairId", DataTypes.StringType)
    .add("selectionReason", DataTypes.StringType)
    .add("sourceResearcherId", DataTypes.StringType)
    .add("targetResearcherId", DataTypes.StringType)

  private def edges(
      w: String,
      es: Seq[(String, String)],
      weights: Map[(String, String), Double] = Map.empty
  ): DataFrame =
    df(
      eSchema,
      es.map { (x, y) =>
        val (a, b) = if x < y then (x, y) else (y, x)
        val wt     = weights.getOrElse((a, b), 1.0)
        Seq(w, a, b, s"e-$a-$b", wt.toLong, Seq(s"work-$a-$b"), wt, s"ptr/$a/$b")
      }
    )
  private def vertices(w: String, comps: Map[String, Seq[String]]): DataFrame =
    df(vSchema, comps.toSeq.flatMap((c, ms) => ms.map(m => Seq(w, m, c))))
  private def windowNames(ws: String*): DataFrame =
    df(new StructType().add("windowName", DataTypes.StringType), ws.map(w => Seq(w)))
  private def pairs(ps: (String, String, String)*): DataFrame =
    df(pairSchema, ps.map((id, s, t) => Seq(id, "CONFIGURED", s, t)))

  private def cycle(vs: Seq[String]): Seq[(String, String)] =
    vs.indices.map(i => vs(i) -> vs((i + 1) % vs.size))
  private def clique(vs: Seq[String]): Seq[(String, String)] =
    vs.combinations(2).map(p => p(0) -> p(1)).toSeq

  private def coreness(
      grp: String,
      vs: Seq[String],
      es: Seq[(String, String)]
  ): Map[String, (Int, Long)] =
    val r = Coreness.run(spark, gv(grp, vs), ge(grp, es), 20)
    assert(r.converged, s"k-core of $grp did not converge in 20 rounds")
    r.coreness
      .collect()
      .map(row =>
        row.getAs[String]("id") -> (row.getAs[Int]("coreness"), row.getAs[Long]("degree"))
      )
      .toMap

  // ---- 7. empty and disconnected graphs ----------------------------------------------------------

  test("7. empty graph: connected components converge in one round and label nothing") {
    val r = ConnectedComponents.run(gv("g", Nil), ge("g", Nil), 10, 1)
    assert(r.converged)
    assertEquals(r.iterations, 1)
    assertEquals(r.labels.count(), 0L)
  }

  test("7. empty graph: k-core runs zero peeling rounds, is converged, and assigns nothing") {
    val r = Coreness.run(spark, gv("g", Nil), ge("g", Nil), 5)
    assertEquals(r.rounds, 0)
    assert(r.converged)
    assertEquals(r.coreness.count(), 0L)
  }

  test(
    "7. empty graph: bridge measures are empty; benchmark selection gives only configured pairs; paths report ENDPOINT_NOT_IN_WINDOW"
  ) {
    assertEquals(BridgeMeasures.build(df(mSchema, Nil), edges("w", Nil)).count(), 0L)
    val spec =
      PathSpec(3, 100L, "w", Vector(BenchmarkPair("ghost-a", "ghost-b")), 2, 1, 1, 7L, 5, 2, 1, 3)
    val selected = PathAnalysis.selectBenchmarks(spark, vertices("w", Map.empty), spec)
    assertEquals(
      rowsOf(selected, "pairId", "selectionReason", "sourceResearcherId", "targetResearcherId"),
      Vector(Vector("configured-000", PathAnalysis.Configured, "ghost-a", "ghost-b"))
    )
    val paths = PathAnalysis.shortestPaths(
      windowNames("w"),
      vertices("w", Map.empty),
      edges("w", Nil),
      selected,
      3,
      100L,
      1
    )
    assertEquals(
      rowsOf(paths.results, "pairId", "status", "pathLength"),
      Vector(Vector("configured-000", PathAnalysis.EndpointNotInWindow, "null"))
    )
    assertEquals(paths.hops.count(), 0L)
    assertEquals(
      PathAnalysis.estimate(vertices("w", Map.empty), edges("w", Nil), spec, 1).estimates.count(),
      0L
    )
  }

  test(
    "7. vertices without edges: each is its own component, coreness 0, degree 0, participation null"
  ) {
    val ids = Seq("p", "q", "r", "s", "t")
    val cc  = ConnectedComponents.run(gv("g", ids), ge("g", Nil), 10, 1)
    assert(cc.converged)
    assertEquals(rowsOf(cc.labels, "id", "label"), ids.map(i => Vector(i, i)).toVector)
    assertEquals(coreness("g", ids, Nil), ids.map(_ -> (0, 0L)).toMap)
    val b = BridgeMeasures.build(df(mSchema, ids.map(i => Seq("w", i, s"c-$i"))), edges("w", Nil))
    assertEquals(
      rowsOf(
        b,
        "researcherId",
        "degree",
        "participationCoefficient",
        "weightedParticipationCoefficient"
      ),
      ids.map(i => Vector(i, "0", "null", "null")).toVector
    )
  }

  test(
    "7. disconnected graph over two windows: labels never cross windows; self-loops and unknown endpoints are ignored"
  ) {
    // g1: a-b, c-d, isolated e, a self-loop a-a, and an edge a-zz to a vertex that is not in g1.
    // g2: the same four IDs a..d with only b-c. Expected labels are the component minima per window.
    val v = gv("g1", Seq("a", "b", "c", "d", "e")).union(gv("g2", Seq("a", "b", "c", "d")))
    val e = ge("g1", Seq("a" -> "b", "c" -> "d", "a" -> "a", "a" -> "zz"))
      .union(ge("g2", Seq("b" -> "c")))
    val r = ConnectedComponents.run(v, e, 10, 1)
    assert(r.converged)
    assertEquals(
      rowsOf(r.labels, "grp", "id", "label"),
      Vector(
        Vector("g1", "a", "a"),
        Vector("g1", "b", "a"),
        Vector("g1", "c", "c"),
        Vector("g1", "d", "c"),
        Vector("g1", "e", "e"),
        Vector("g2", "a", "a"),
        Vector("g2", "b", "b"),
        Vector("g2", "c", "b"),
        Vector("g2", "d", "d")
      )
    )
    // k-core ignores the self-loop and the unknown endpoint too: every remaining edge is a pendant pair.
    val k = Coreness.run(spark, v, e, 20)
    assert(k.converged)
    assertEquals(
      rowsOf(k.coreness, "grp", "id", "coreness", "degree"),
      Vector(
        Vector("g1", "a", "1", "1"),
        Vector("g1", "b", "1", "1"),
        Vector("g1", "c", "1", "1"),
        Vector("g1", "d", "1", "1"),
        Vector("g1", "e", "0", "0"),
        Vector("g2", "a", "0", "0"),
        Vector("g2", "b", "1", "1"),
        Vector("g2", "c", "1", "1"),
        Vector("g2", "d", "0", "0")
      )
    )
  }

  // ---- 8. known graphs ---------------------------------------------------------------------------

  private val longPath: Vector[String] = (0 until 40).toVector.map(i => f"v$i%02d")

  test(
    "8. components: a 40-vertex path listed from the largest ID converges to the minimum label"
  ) {
    // Edges listed v39-v38, ..., v01-v00: the worst order for plain minimum propagation.
    val es = longPath.reverse.sliding(2).map(p => p(0) -> p(1)).toSeq
    val r  = ConnectedComponents.run(gv("g", longPath.reverse), ge("g", es), 30, 2)
    assert(r.converged, s"not converged after ${r.iterations} rounds")
    assert(r.iterations > 1 && r.iterations <= 30, r.iterations.toString)
    assertEquals(rowsOf(r.labels, "id", "label"), longPath.map(i => Vector(i, "v00")))
  }

  test("8. components: a cap below the rounds needed is reported as not converged") {
    val es = longPath.sliding(2).map(p => p(0) -> p(1)).toSeq
    val r  = ConnectedComponents.run(gv("g", longPath), ge("g", es), 1, 1)
    assertEquals(r.iterations, 1)
    assert(!r.converged)
    // Not every label reached the minimum after one round, which is why the cap must be visible.
    assert(r.labels.filter(F.col("label") =!= "v00").count() > 0L)
  }

  test(
    "8. k-core: Petersen 3, K3,3 3, C6 2, star K1,5 1, and K5 with one pendant per member 4 and 1"
  ) {
    // Petersen: outer cycle 0-4, inner pentagram i-(i+2), spokes i-(i+5); 3-regular, so 3 everywhere.
    val pet  = (0 until 10).map(i => s"p$i")
    val petE = (0 until 5).flatMap(i =>
      Seq(
        s"p$i"       -> s"p${(i + 1) % 5}",
        s"p${i + 5}" -> s"p${(i + 2) % 5 + 5}",
        s"p$i"       -> s"p${i + 5}"
      )
    )
    assertEquals(petE.map(e => Set(e._1, e._2)).distinct.size, 15)
    assertEquals(coreness("pet", pet, petE), pet.map(_ -> (3, 3L)).toMap)
    // K3,3: every vertex has degree 3 inside the whole graph.
    val left  = Seq("l1", "l2", "l3")
    val right = Seq("r1", "r2", "r3")
    val k33E  = for l <- left; r <- right yield l -> r
    assertEquals(coreness("k33", left ++ right, k33E), (left ++ right).map(_ -> (3, 3L)).toMap)
    // C6: a cycle is a 2-core.
    val c6 = Seq("c1", "c2", "c3", "c4", "c5", "c6")
    assertEquals(coreness("c6", c6, cycle(c6)), c6.map(_ -> (2, 2L)).toMap)
    // Star K1,5: round 1 peels the leaves at level 1; the centre then has degree 0 <= 1: coreness 1.
    val leaves = (1 to 5).map(i => s"s$i")
    assertEquals(
      coreness("star", "hub" +: leaves, leaves.map("hub" -> _)),
      (leaves.map(_ -> (1, 1L)) :+ ("hub" -> (1, 5L))).toMap
    )
    // K5 plus a pendant on each member: pendants peel at 1, the clique remains a 4-core.
    val k5      = (1 to 5).map(i => s"k$i")
    val pendant = k5.map(k => k -> s"$k-leaf")
    assertEquals(
      coreness("k5p", k5 ++ pendant.map(_._2), clique(k5) ++ pendant),
      (k5.map(_ -> (4, 5L)) ++ pendant.map(p => p._2 -> (1, 1L))).toMap
    )
  }

  test(
    "8. shortest path on a 6-cycle: the deterministic tie-break, the depth bound, and other components"
  ) {
    // Cycle a-b-c-d-e-f-a plus a separate edge x-y. From a, d is at depth 3 with predecessors c and e:
    // the smaller (c) wins, then b, so a->d is [a,b,c,d]; from d, a has predecessors b and f: [d,c,b,a].
    val ring = Seq("a", "b", "c", "d", "e", "f")
    val v    = vertices("w", Map("component:a" -> ring, "component:x" -> Seq("x", "y")))
    val e    = edges("w", cycle(ring) :+ ("x" -> "y"))
    val r    = PathAnalysis.shortestPaths(
      windowNames("w"),
      v,
      e,
      pairs(
        ("p1", "a", "d"),
        ("p2", "d", "a"),
        ("p3", "a", "y"),
        ("p4", "f", "b"),
        ("p5", "e", "e")
      ),
      3,
      100L,
      1
    )
    assertEquals(
      rowsOf(r.results, "pairId", "status", "pathLength", "pathResearcherIds", "hopEdgeIds"),
      Vector(
        Vector("p1", "FOUND", "3", "[a,b,c,d]", "[e-a-b,e-b-c,e-c-d]"),
        Vector("p2", "FOUND", "3", "[d,c,b,a]", "[e-c-d,e-b-c,e-a-b]"),
        Vector("p3", "DIFFERENT_COMPONENT", "null", "null", "null"),
        Vector("p4", "FOUND", "2", "[f,a,b]", "[e-a-f,e-a-b]"),
        Vector("p5", "FOUND", "0", "[e]", "[]")
      )
    )
    // The same pair with a depth bound of 2 is reported as bounded, never as no path.
    val bounded =
      PathAnalysis.shortestPaths(windowNames("w"), v, e, pairs(("p1", "a", "d")), 2, 100L, 1)
    assertEquals(
      rowsOf(bounded.results, "status", "boundReason", "pathLength"),
      Vector(Vector(PathAnalysis.NoPathWithinBound, "MAX_DEPTH", "null"))
    )
  }

  test("8. bridges: a hub whose four neighbours sit in four other communities has P = 0.75") {
    // Hub h in community H; leaves l1..l4 in C1..C4; weights 1, 1, 1, 3.
    // h: k = 4, all cross, 4 neighbour communities, P = 1 - 4 * (1/4)^2 = 0.75;
    //    s = 6, Pw = 1 - (1 + 1 + 1 + 9) / 36 = 2/3. Each leaf: k = 1 into H, P = 1 - 1 = 0.
    val leaves = Seq("l1", "l2", "l3", "l4")
    val m      = df(mSchema, Seq("w", "h", "H") +: leaves.map(l => Seq("w", l, s"C$l")))
    val e      = edges("w", leaves.map("h" -> _), Map(("h", "l4") -> 3.0))
    val got    = BridgeMeasures
      .build(m, e)
      .collect()
      .map(r =>
        r.getAs[String]("researcherId") -> (
          r.getAs[Long]("degree"),
          r.getAs[Double]("weightedDegree"),
          r.getAs[Long]("crossCommunityDegree"),
          r.getAs[Long]("distinctNeighbourCommunities"),
          r.getAs[Double]("participationCoefficient"),
          r.getAs[Double]("weightedParticipationCoefficient")
        )
      )
      .toMap
    val (k, s, cross, comms, p, pw) = got("h")
    assertEquals((k, s, cross, comms), (4L, 6.0, 4L, 4L))
    assertEqualsDouble(p, 0.75, 1e-12)
    assertEqualsDouble(pw, 2.0 / 3.0, 1e-12)
    leaves.foreach { l =>
      val (lk, _, lc, ln, lp, lpw) = got(l)
      assertEquals((lk, lc, ln), (1L, 1L, 1L), l)
      assertEqualsDouble(lp, 0.0, 1e-12)
      assertEqualsDouble(lpw, 0.0, 1e-12)
    }
  }
