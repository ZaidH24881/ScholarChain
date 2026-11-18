package scholarchain.spark

import org.apache.spark.sql.functions as F
import org.apache.spark.sql.types.{DataTypes, StructType}
import scholarchain.core.*

/** The Spark-expression ID formulas equal the core formulas. */
class SparkIdsSuite extends munit.FunSuite with SparkTestSession:

  private val strings =
    new StructType().add("a", DataTypes.StringType).add("b", DataTypes.StringType)

  test("idHash, researcher, edge, and content hashes equal the core functions") {
    val m1    = AuthorMentionId.derive(SourceType.Dblp, "conf/x/1", 0)
    val m2    = AuthorMentionId.derive(SourceType.OpenAlex, "W1", 3)
    val frame = df(strings, Seq(Seq(m1, "Ünïcødé title"), Seq(m2, "")))
    val rows  = frame
      .select(
        F.col("a"),
        F.col("b"),
        SparkIds.idHash("scholarchain/test/v1", F.col("a"), F.col("b")).as("h"),
        SparkIds.scholarChainResearcherId(F.col("a")).as("r"),
        SparkIds.contentHash(F.col("b")).as("c")
      )
      .collect()
    assertEquals(rows.length, 2)
    rows.foreach { r =>
      val a = r.getAs[String]("a")
      val b = r.getAs[String]("b")
      assertEquals(r.getAs[String]("h"), StableHash.idHash("scholarchain/test/v1", a, b))
      assertEquals(Right(r.getAs[String]("r")), ResearcherId.scholarChain(Seq(a)))
      assertEquals(r.getAs[String]("c"), StableHash.contentHash(b))
    }
  }

  test("coauthor edge ID equals CoauthorEdgeId.derive for a canonical pair") {
    val a      = "orcid:0000-0002-1825-0097"
    val b      = "sc:r:v1:0123456789abcdef0123456789abcdef"
    val policy = "graph-v1+er-v3+scholarchain-spark-graph-v1"
    val row    = df(strings, Seq(Seq(a, b)))
      .select(
        SparkIds.coauthorEdgeId(F.col("a"), F.col("b"), F.lit(2010), F.lit(2014), F.lit(policy))
      )
      .collect()
      .head
    assertEquals(
      Right(row.getString(0)),
      CoauthorEdgeId.derive(b, a, YearWindow(2010, 2014), policy)
    )
  }

  test("path result, semantic summary, and graph edge IDs equal the core formulas") {
    val a      = "orcid:0000-0002-1825-0097"
    val b      = "sc:r:v1:0123456789abcdef0123456789abcdef"
    val policy = "graph-v1+er-v3+scholarchain-spark-graph-v3"
    val ev     = new StructType()
      .add("a", DataTypes.StringType)
      .add("b", DataTypes.StringType)
      .add("ev", org.apache.spark.sql.types.ArrayType(DataTypes.StringType))
    // Evidence in a non-canonical order with a duplicate: core sorts and de-duplicates it.
    val evidence = Seq("am:zz", "am:aa", "am:zz", "am:mé")
    val row      = df(ev, Seq(Seq(b, a, evidence)))
      .select(
        SparkIds
          .pathResultId(
            F.col("a"),
            F.col("b"),
            F.lit(2015),
            F.lit(2026),
            F.lit(12),
            F.lit(5000L),
            F.lit(policy)
          )
          .as("pr"),
        SparkIds
          .semanticSummaryId(
            SummaryKind.CollaborationPath,
            Seq(F.col("a"), F.col("b")),
            Some((F.lit(2015), F.lit(2026))),
            "collaboration-path-v1"
          )
          .as("ss"),
        SparkIds
          .semanticSummaryId(
            SummaryKind.Work,
            Seq(F.lit("doi:10.1000/x7")),
            None,
            "work-summary-v1"
          )
          .as("ssw"),
        SparkIds
          .graphEdgeId(
            EdgeType.Authored,
            F.col("a"),
            F.lit("doi:10.1000/x7"),
            F.lit(policy),
            F.col("ev")
          )
          .as("ge"),
        SparkIds
          .graphEdgeId(
            EdgeType.CoauthoredWith,
            F.col("b"),
            F.col("a"),
            F.lit(policy),
            F.array(F.lit("ce:1"))
          )
          .as("gc")
      )
      .collect()
      .head
    assertEquals(
      Right(row.getAs[String]("pr")),
      PathResultId.derive(b, a, YearWindow(2015, 2026), 12, 5000L, policy)
    )
    assertEquals(
      row.getAs[String]("ss"),
      SemanticSummaryId.derive(
        SummaryKind.CollaborationPath,
        Seq(b, a),
        Some(YearWindow(2015, 2026)),
        "collaboration-path-v1"
      )
    )
    assertEquals(
      row.getAs[String]("ssw"),
      SemanticSummaryId.derive(SummaryKind.Work, Seq("doi:10.1000/x7"), None, "work-summary-v1")
    )
    assertEquals(
      Right(row.getAs[String]("ge")),
      GraphEdgeId.derive(EdgeType.Authored, b, "doi:10.1000/x7", policy, evidence)
    )
    // Column `a` holds the `sc:` ID and column `b` the ORCID. For the undirected type the Spark form
    // takes the stored canonical order (orcid < sc); core canonicalizes whatever order it is given.
    assertEquals(
      Right(row.getAs[String]("gc")),
      GraphEdgeId.derive(EdgeType.CoauthoredWith, b, a, policy, Seq("ce:1"))
    )
  }

  test("ORCID and OpenAlex checks agree with the core validators") {
    val valid15 = "000000015109370"
    val shared  = s"orcid:0000-0001-5109-370${Orcid.checkCharacter(valid15)}"
    val xCheck  = (0 until 100000).iterator
      .map(i => f"0000000$i%08d")
      .find(d => Orcid.checkCharacter(d) == 'X')
      .get
    val withX =
      s"orcid:${xCheck.take(4)}-${xCheck.slice(4, 8)}-${xCheck.slice(8, 12)}-${xCheck.drop(12)}X"
    val values = Seq(
      "orcid:0000-0002-1825-0097",
      "orcid:0000-0002-1825-0098",
      shared,
      withX,
      "orcid:0000-0002-1825-009",
      "openalex:A123",
      "openalex:W123",
      "dblp-person:Ann",
      null
    )
    val frame = df(new StructType().add("id", DataTypes.StringType), values.map(v => Seq(v)))
    val got   = frame
      .select(
        F.col("id"),
        SparkIds.isOrcidId("id").as("orcid"),
        SparkIds.isOpenAlexAuthorId(F.col("id")).as("oa")
      )
      .collect()
      .map(r =>
        (Option(r.getAs[String]("id")), r.getAs[Boolean]("orcid"), Option(r.get(2)).contains(true))
      )
      .toVector
    values.foreach { v =>
      val expectedOrcid =
        Option(v).exists(s => s.startsWith("orcid:") && ResearcherId.validate(s).isRight)
      val expectedOa =
        Option(v).exists(s => s.startsWith("openalex:") && ResearcherId.validate(s).isRight)
      val (_, o, a) = got.find(_._1 == Option(v)).get
      assertEquals(o, expectedOrcid, s"orcid check of $v")
      assertEquals(a, expectedOa, s"openalex check of $v")
    }
    assert(got.exists((id, o, _) => id.contains(withX) && o), "an X check character is accepted")
  }
