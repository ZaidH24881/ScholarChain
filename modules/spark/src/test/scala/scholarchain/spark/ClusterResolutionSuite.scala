package scholarchain.spark

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.types.{DataTypes, StructType}

/** Accepted-only clustering, the four outcomes, and integrity violations. */
class ClusterResolutionSuite extends munit.FunSuite with SparkTestSession:

  private val idSchema = new StructType().add("id", DataTypes.StringType)
  private val dSchema  = new StructType()
    .add("sourceId", DataTypes.StringType)
    .add("targetId", DataTypes.StringType)
    .add("decision", DataTypes.StringType)
    .add("confidence", DataTypes.DoubleType)
    .add("candidateId", DataTypes.StringType)
    .add("matchPath", DataTypes.StringType)

  private val ids = Seq("a", "b", "c", "d", "e", "f", "g", "x", "y", "z")
  private def d(s: String, t: String, outcome: String, conf: Double = 0.95): Seq[Any] =
    Seq(s, t, outcome, conf, s"mc:$s$t", "MATCH_PATH_PROBABILISTIC")

  // a-b-c accepted transitively (c-a never compared); d-e unresolved; e-f rejected; f-g conflict;
  // x-y and y-z accepted but x-z rejected: a violation cluster. One decision names an unknown
  // entity and one compares an entity with itself.
  private val decisions = Seq(
    d("a", "b", "ACCEPTED", 0.97),
    d("b", "c", "ACCEPTED", 0.94),
    d("d", "e", "UNRESOLVED", 0.7),
    d("e", "f", "REJECTED", 0.1),
    d("f", "g", "CONFLICT", 0.5),
    d("x", "y", "ACCEPTED"),
    d("y", "z", "ACCEPTED"),
    d("x", "z", "REJECTED", 0.2),
    d("a", "unknown", "ACCEPTED"),
    d("g", "g", "ACCEPTED")
  )

  private def run(policy: ViolationPolicy) =
    ClusterResolution.run(
      "AUTHOR_MENTION",
      df(idSchema, ids.map(Seq(_))),
      df(dSchema, decisions),
      policy,
      20,
      1
    )

  private def assignment(frame: DataFrame) =
    rowsOf(frame, "id", "anchor", "clusterSize", "isolated")

  test(
    "transitive accepted merge; unresolved, rejected, and conflict never merge; violators isolated"
  ) {
    val r = run(ViolationPolicy.Isolate)
    assert(r.converged)
    assertEquals(
      assignment(r.assignment),
      Vector(
        Vector("a", "a", "3", "false"),
        Vector("b", "a", "3", "false"),
        Vector("c", "a", "3", "false"),
        Vector("d", "d", "1", "false"),
        Vector("e", "e", "1", "false"),
        Vector("f", "f", "1", "false"),
        Vector("g", "g", "1", "false"),
        Vector("x", "x", "1", "true"),
        Vector("y", "y", "1", "true"),
        Vector("z", "z", "1", "true")
      )
    )
    // Merged mentions carry their best incident accepted confidence.
    val conf =
      r.assignment.filter("id = 'b'").select("maxAcceptedConfidence").collect().head.getDouble(0)
    assertEqualsDouble(conf, 0.97, 1e-12)
    assertEquals(
      rowsOf(
        r.violations,
        "violationType",
        "subjectId",
        "relatedIdA",
        "relatedIdB",
        "decision",
        "resolution"
      ),
      Vector(
        Vector("CLUSTER_CONTAINS_REJECTED_PAIR", "x", "x", "z", "REJECTED", "ISOLATED"),
        Vector("DECISION_SELF_PAIR", "g", "g", "g", "ACCEPTED", "EXCLUDED"),
        Vector("DECISION_UNKNOWN_SUBJECT", "null", "a", "unknown", "ACCEPTED", "EXCLUDED")
      )
    )
  }

  test("KEEP_AND_FLAG keeps the violating cluster and still records the violation") {
    val r   = run(ViolationPolicy.KeepAndFlag)
    val xyz = assignment(r.assignment).filter(row => Set("x", "y", "z").contains(row.head))
    assertEquals(
      xyz,
      Vector(
        Vector("x", "x", "3", "false"),
        Vector("y", "x", "3", "false"),
        Vector("z", "x", "3", "false")
      )
    )
    assertEquals(
      rowsOf(r.violations.filter("violationType like 'CLUSTER%'"), "subjectId", "resolution"),
      Vector(Vector("x", "KEPT"))
    )
  }

  test("a conflict pair inside an accepted cluster is a CONFLICT violation") {
    val r = ClusterResolution.run(
      "WORK",
      df(idSchema, Seq(Seq("w1"), Seq("w2"), Seq("w3"))),
      df(
        dSchema,
        Seq(d("w1", "w2", "ACCEPTED"), d("w2", "w3", "ACCEPTED"), d("w1", "w3", "CONFLICT"))
      ),
      ViolationPolicy.Isolate,
      20,
      1
    )
    assertEquals(
      rowsOf(r.violations, "violationType", "entityType", "subjectId"),
      Vector(Vector("CLUSTER_CONTAINS_CONFLICT_PAIR", "WORK", "w1"))
    )
    assertEquals(
      rowsOf(r.assignment, "id", "anchor"),
      Vector(Vector("w1", "w1"), Vector("w2", "w2"), Vector("w3", "w3"))
    )
  }
