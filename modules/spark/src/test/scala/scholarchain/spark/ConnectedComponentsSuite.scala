package scholarchain.spark

import org.apache.spark.sql.types.{DataTypes, StructType}

/** Minimum-label propagation with shortcutting on hand-checkable graphs. */
class ConnectedComponentsSuite extends munit.FunSuite with SparkTestSession:

  private val vSchema =
    new StructType().add("grp", DataTypes.StringType).add("id", DataTypes.StringType)
  private val eSchema = new StructType()
    .add("grp", DataTypes.StringType)
    .add("src", DataTypes.StringType)
    .add("dst", DataTypes.StringType)

  // Group g1: a path p1-p2-...-p9 written from the far end (labels must travel 8 hops), a
  // separate pair q1-q2, and a singleton s1. Group g2 reuses vertex names with other edges, so
  // labels must never cross groups. One edge names an unknown vertex and one is a self-loop.
  private val path     = (1 to 9).map(i => s"p$i")
  private val vertices = (path ++ Seq("q1", "q2", "s1")).map(v => Seq("g1", v)) ++
    Seq("p1", "p9", "s1").map(v => Seq("g2", v))
  private val edges = path.reverse.sliding(2).map(p => Seq("g1", p(0), p(1))).toSeq ++ Seq(
    Seq("g1", "q2", "q1"),
    Seq("g1", "s1", "zz-unknown"),
    Seq("g1", "s1", "s1"),
    Seq("g2", "p9", "s1")
  )

  test("components: path, pair, singleton, and per-group isolation") {
    val r = ConnectedComponents.run(df(vSchema, vertices), df(eSchema, edges), 50, 1)
    assert(r.converged)
    val got      = rowsOf(r.labels, "grp", "id", "label")
    val expected =
      (path.map(v => Vector("g1", v, "p1")) ++ Seq(
        Vector("g1", "q1", "q1"),
        Vector("g1", "q2", "q1"),
        Vector("g1", "s1", "s1"),
        Vector("g2", "p1", "p1"),
        Vector("g2", "p9", "p9"),
        Vector("g2", "s1", "p9")
      )).toVector.sortBy(_.mkString("\u0000"))
    assertEquals(got, expected)
    // Shortcutting: a 9-vertex path converges in far fewer rounds than its diameter of 8 plus 1.
    assert(r.iterations < 8, s"took ${r.iterations} rounds")
  }

  test("an iteration cap below convergence is reported, not hidden") {
    val r = ConnectedComponents.run(df(vSchema, vertices), df(eSchema, edges), 1, 1)
    assertEquals(r.iterations, 1)
    assert(!r.converged)
  }

  test("checkpoint interval larger than one gives the same components") {
    val a = ConnectedComponents.run(df(vSchema, vertices), df(eSchema, edges), 50, 1)
    val b = ConnectedComponents.run(df(vSchema, vertices), df(eSchema, edges), 50, 3)
    assertEquals(rowsOf(b.labels, "grp", "id", "label"), rowsOf(a.labels, "grp", "id", "label"))
  }
