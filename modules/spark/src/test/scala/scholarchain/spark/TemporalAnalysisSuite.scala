package scholarchain.spark

import org.apache.spark.sql.functions as F
import org.apache.spark.sql.types.{DataTypes, StructType}

/**
 * Job 9 on a two-window fixture (plus a baseline) built in memory; every expected value is computed
 * by hand below.
 *
 * {{{
 *   window a [2010, 2011]                       window b [2012, 2013]
 *   r1 C=2 A=1.00 M=2 comp r1 (3) comm r1 (3)   r1 C=3 A=1.50 M=3 comp r1 (4) comm r1 (2) P=0.5 N=1
 *   r2 C=1 A=1.00 M=1 comp r1 (3) comm r1 (3)   r2 C=1 A=1.00 M=1 comp r1 (4) comm r1 (2) P=0.0 N=0
 *   r3 C=1 A=0.50 M=1 comp r1 (3) comm r1 (3)   r5 C=2 A=2.00 M=2 comp r1 (4) comm r5 (2) P=0.5 N=1
 *   r4 C=0 A=0.00 M=0 comp r4 (1) comm r4 (1)   r6 C=1 A=1.00 M=1 comp r1 (4) comm r5 (2) P=0.0 N=1
 *   (P = 0.0, N = 0 in window a, except r4: P = null)
 * }}}
 *
 * r3 and r4 have no dated work in b, r5 and r6 none in a.
 */
class TemporalAnalysisSuite extends SparkTestSession:

  private val schema = new StructType()
    .add("windowName", DataTypes.StringType)
    .add("researcherId", DataTypes.StringType)
    .add("distinctCoauthorCount", DataTypes.LongType)
    .add("averageCoauthorsPerPaper", DataTypes.DoubleType)
    .add("maximumCoauthorsOnOnePaper", DataTypes.LongType)
    .add("componentId", DataTypes.StringType)
    .add("componentSize", DataTypes.LongType)
    .add("communityId", DataTypes.StringType)
    .add("communitySize", DataTypes.LongType)
    .add("participationCoefficient", DataTypes.DoubleType)
    .add("distinctNeighbourCommunities", DataTypes.LongType)

  private def m(
      w: String,
      r: String,
      c: Long,
      a: Double,
      mx: Long,
      comp: (String, Long),
      comm: (String, Long),
      p: java.lang.Double,
      n: Long
  ): Seq[Any] =
    Seq(w, r, c, a, mx, s"component:${comp._1}", comp._2, s"community:${comm._1}", comm._2, p, n)

  private lazy val metrics = df(
    schema,
    Seq(
      m("a", "r1", 2, 1.0, 2, ("r1", 3), ("r1", 3), 0.0, 0),
      m("a", "r2", 1, 1.0, 1, ("r1", 3), ("r1", 3), 0.0, 0),
      m("a", "r3", 1, 0.5, 1, ("r1", 3), ("r1", 3), 0.0, 0),
      m("a", "r4", 0, 0.0, 0, ("r4", 1), ("r4", 1), null, 0),
      m("b", "r1", 3, 1.5, 3, ("r1", 4), ("r1", 2), 0.5, 1),
      m("b", "r2", 1, 1.0, 1, ("r1", 4), ("r1", 2), 0.0, 0),
      m("b", "r5", 2, 2.0, 2, ("r1", 4), ("r5", 2), 0.5, 1),
      m("b", "r6", 1, 1.0, 1, ("r1", 4), ("r5", 2), 0.0, 1)
    )
  )

  private val all = WindowSpec("all", 2000, 2020)
  private val a   = WindowSpec("a", 2010, 2011)
  private val b   = WindowSpec("b", 2012, 2013)

  test("window pairs: consecutive configured, consecutive yearly, and against the baseline") {
    val yearly = Vector(WindowSpec("year-2011", 2011, 2011), WindowSpec("year-2010", 2010, 2010))
    val cs     = TemporalAnalysis.comparisons(Vector(all, b, a), yearly, "all")
    assertEquals(
      cs.map(c => (c.kind, c.name)),
      Vector(
        TemporalAnalysis.ConsecutiveConfigured -> "a--b",
        TemporalAnalysis.ConsecutiveYearly     -> "year-2010--year-2011",
        TemporalAnalysis.AgainstBaseline       -> "all--a",
        TemporalAnalysis.AgainstBaseline       -> "all--b",
        TemporalAnalysis.AgainstBaseline       -> "all--year-2010",
        TemporalAnalysis.AgainstBaseline       -> "all--year-2011"
      )
    )
  }

  test("inclusion-rule flags: length, overlap, nesting, and like-for-like") {
    val x                                       = WindowSpec("x", 2010, 2014)
    val y                                       = WindowSpec("y", 2012, 2016)
    val z                                       = WindowSpec("z", 2017, 2022)
    def flags(from: WindowSpec, to: WindowSpec) =
      val c = TemporalAnalysis.Comparison(TemporalAnalysis.ConsecutiveConfigured, from, to)
      (c.fromLength, c.toLength, c.differentLength, c.overlappingCoverage, c.nestedCoverage) ->
        (c.likeForLike, c.limitations)
    // Same length (2 years), disjoint: like-for-like.
    assertEquals(flags(a, b), (2, 2, false, false, false) -> (true, Vector.empty))
    // Same length (5 years), sharing 2012-2014: overlapping, not nested.
    assertEquals(flags(x, y), (5, 5, false, true, false) -> (false, Vector("OVERLAPPING_COVERAGE")))
    // 5 years against 6 years, disjoint: different length only.
    assertEquals(flags(y, z), (5, 6, true, false, false) -> (false, Vector("DIFFERENT_LENGTH")))
    // The baseline (21 years) contains every window: different length, overlapping, nested.
    assertEquals(
      flags(all, a),
      (21, 2, true, true, true) ->
        (false, Vector("DIFFERENT_LENGTH", "OVERLAPPING_COVERAGE", "NESTED_COVERAGE"))
    )
    // The flags and the inclusion rule are written into the comparison table.
    val cs = TemporalAnalysis.comparisons(Vector(all, a, b), Vector.empty, "all")
    val t = TemporalAnalysis.comparisonTable(spark, cs).filter(F.col("comparisonName") === "all--a")
    val r = t.collect().head
    assert(!r.getAs[Boolean]("likeForLike"))
    assertEquals(r.getAs[String]("inclusionRule"), TemporalAnalysis.InclusionRule)
    assert(TemporalAnalysis.InclusionRule.contains("works without a year are in no window"))
  }

  test("deltas on the two-window fixture, including researchers absent from one window") {
    val cs = TemporalAnalysis.comparisonTable(
      spark,
      TemporalAnalysis.comparisons(Vector(all, a, b), Vector.empty, "all")
    )
    val d   = TemporalAnalysis.deltas(metrics, cs).filter(F.col("comparisonName") === "a--b")
    val got = rowsOf(
      d,
      "researcherId",
      "presence",
      "distinctCoauthorDelta",
      "averageCoauthorsDelta",
      "maximumCoauthorsDelta",
      "largestComponentTransition",
      "componentSizeDelta",
      "communityCoMembersFrom",
      "communityCoMembersTo",
      "communityCoMembersShared",
      "communityJaccard",
      "participationDelta",
      "neighbourCommunitiesDelta",
      "likeForLike"
    )
    assertEquals(
      got,
      Vector(
        // r1: C 2 -> 3, A 1.0 -> 1.5, M 2 -> 3; largest component in both (sizes 3 and 4).
        // Co-members: a {r2, r3}, b {r2}: shared {r2}, union {r2, r3}: Jaccard 1/2.
        // P 0.0 -> 0.5, N 0 -> 1.
        Vector(
          "r1",
          "BOTH",
          "1",
          "0.5",
          "1",
          "STAYED_IN",
          "1",
          "2",
          "1",
          "1",
          "0.5",
          "0.5",
          "1",
          "true"
        ),
        // r2: no change of C, A, M, P, N; same co-member overlap as r1.
        Vector(
          "r2",
          "BOTH",
          "0",
          "0.0",
          "0",
          "STAYED_IN",
          "1",
          "2",
          "1",
          "1",
          "0.5",
          "0.0",
          "0",
          "true"
        ),
        // r3, r4: no dated work in b; r5, r6: none in a. No deltas, never zeros.
        Vector(
          "r3",
          "FROM_ONLY",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "true"
        ),
        Vector(
          "r4",
          "FROM_ONLY",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "true"
        ),
        Vector(
          "r5",
          "TO_ONLY",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "true"
        ),
        Vector(
          "r6",
          "TO_ONLY",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "null",
          "true"
        )
      )
    )
    // The source values stay visible next to each delta.
    val r1 = d.filter(F.col("researcherId") === "r1").collect().head
    assertEquals(r1.getAs[Long]("fromDistinctCoauthorCount"), 2L)
    assertEquals(r1.getAs[Long]("toDistinctCoauthorCount"), 3L)
    assertEquals(r1.getAs[String]("fromCommunityId"), "community:r1")
    // A singleton on both sides has no co-members: Jaccard is undefined (null), not 1.
    val single = df(
      schema,
      Seq(
        m("a", "s", 0, 0.0, 0, ("s", 1), ("s", 1), null, 0),
        m("b", "s", 0, 0.0, 0, ("s", 1), ("s", 1), null, 0)
      )
    )
    val s =
      TemporalAnalysis.deltas(single, cs).filter(F.col("comparisonName") === "a--b").collect().head
    assertEquals(s.getAs[String]("presence"), "BOTH")
    assertEquals(s.getAs[Long]("communityCoMembersShared"), 0L)
    assert(s.isNullAt(s.fieldIndex("communityJaccard")))
    assert(s.isNullAt(s.fieldIndex("participationDelta"))) // undefined on both sides
    assertEquals(s.getAs[String]("largestComponentTransition"), "STAYED_IN")
  }
