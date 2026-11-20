package scholarchain.spark

import java.nio.file.{Files, Path as JPath}
import java.util.Locale
import org.apache.spark.sql.{DataFrame, Row, functions as F}
import org.apache.spark.sql.types.{DataTypes, StructType}
import scala.jdk.CollectionConverters.*
import scholarchain.core.{
  DynamoDbLoadSpec,
  FileFormat,
  Json,
  LoadManifest,
  LoadManifestEntry,
  LoadTarget,
  LogicalRow,
  LogicalTableHash,
  RowValue,
  PathStatus,
  RecordKind,
  ResearcherId,
  RunManifest,
  RunManifestHash,
  StableHash,
  StoreCounts,
  TableContentHash,
  Validation
}
import GraphFixture.*

/**
 * Jobs 1 to 4 end to end on [[GraphFixture]]. Every expected value below is computed by hand from
 * the fixture table in [[GraphFixture]].
 *
 * The fixture pipeline (write the fixture, run jobs 1 to 4) is built once per suite in `beforeAll`,
 * outside every test's timeout, so no single test pays for it. Each output table is read and cached
 * once and shared by the tests; the cache is released in `afterAll`.
 */
class PipelineSuite extends SparkTestSession:

  private lazy val root    = tempDir("sc-spark-pipeline")
  private lazy val written = GraphFixture.writeTo(root)
  private lazy val spec    = GraphFixture.spec(written._1, written._2, root)
  private lazy val outcome = SparkGraphJob.run(spark, spec)

  /**
   * B03-1 and B03b-2 (Phase 11, ruling 3): the fixture with a component iteration cap of 1. The
   * fixture has edges, so the first round changes labels and the cap is reached. The run must fail
   * with `RunNotLoadable` after writing its summary, and write no load manifest.
   */
  private lazy val capped: Either[Throwable, SparkGraphJob.Outcome] =
    try
      Right(
        SparkGraphJob.run(
          spark,
          spec.copy(
            outputRoot = root.resolve("capped-out").toString,
            checkpointDir = root.resolve("capped-ckpt").toString,
            componentMaxIterations = 1
          )
        )
      )
    catch case scala.util.control.NonFatal(e) => Left(e)

  override def beforeAll(): Unit =
    super.beforeAll()
    // Build the shared fixture pipeline once, before any test runs, then the capped run (B03-1).
    val _ = (outcome, capped)

  override def afterAll(): Unit =
    try tables.values.foreach(_.unpersist())
    finally super.afterAll()

  // Tests run one at a time; TrieMap keeps the memo safe even if that changes.
  private val tables = scala.collection.concurrent.TrieMap.empty[String, DataFrame]

  private def table(name: String): DataFrame =
    tables.getOrElseUpdate(name, spark.read.parquet(s"${outcome.runRoot}/$name").cache())

  private def sc(ms: Seq[String]): String = ResearcherId.scholarChain(ms).fold(sys.error, identity)

  private lazy val ids: Map[String, String] = Map(
    "Alice" -> AliceOrcid,
    "Bob"   -> sc(bob),
    "Bob3"  -> sc(Seq(bob3)),
    "Carol" -> sc(Seq(r1.mention(2))),
    "Dave"  -> sc(Seq(r3.mention(1))),
    "Eve"   -> sc(Seq(r4.mention(1))),
    "Frank" -> sc(Seq(r5.mention(0))),
    "Gina"  -> sc(gina),
    "Hank"  -> sc(hank),
    "Hank3" -> sc(Seq(hank3)),
    "Ivan"  -> "openalex:A2",
    "X1"    -> sc(Seq(xavier(0))),
    "X2"    -> sc(Seq(xavier(1))),
    "X3"    -> sc(Seq(xavier(2))),
    "Y1"    -> sc(Seq(r14.mention(0))),
    "Y2"    -> sc(Seq(r15.mention(0))),
    "Zed"   -> sc(Seq(zed.mentionId))
  )
  private lazy val nameOf: Map[String, String] = ids.map(_.swap)

  private def summaryNum(path: String*): Double =
    path.foldLeft(outcome.summary: ujson.Value)((j, k) => j(k)).num

  test("job 1: canonical researchers, IDs, display names, and mention status") {
    val rs = table("canonical/researchers")
    assertEquals(
      rowsOf(rs, "researcherId").flatten.map(nameOf).sorted,
      ids.keys.toVector.sorted
    )
    val byName = rs.collect().map(r => nameOf(r.getAs[String]("researcherId")) -> r).toMap
    assertEquals(byName("Alice").getAs[String]("displayName"), "Alice Smith")
    assertEquals(byName("Alice").getAs[String]("idBasis"), "ORCID")
    assertEquals(show(byName("Alice").getAs[Any]("memberMentionIds")), show(alice.sorted))
    assertEquals(byName("Bob").getAs[String]("displayName"), "Robert Jones") // 2-2 tie, longer wins
    assertEquals(byName("Ivan").getAs[String]("idBasis"), "OPENALEX")
    // A shared ORCID (Eve, Frank) and an invalid ORCID (Carol) never become researcher IDs.
    Seq("Eve", "Frank", "Carol").foreach(n =>
      assertEquals(byName(n).getAs[String]("idBasis"), "SCHOLARCHAIN")
    )
    assert(byName("Eve").getAs[Boolean]("orcidSharedWithOtherCluster"))
    assertEquals(show(byName("Carol").getAs[Any]("rejectedExternalIds")), s"[$BadOrcid]")
    assertEquals(show(byName("Carol").getAs[Any]("externalIds")), "[]")

    val status =
      rowsOf(table("canonical/mention-resolution").groupBy("status").count(), "status", "count")
    assertEquals(
      status,
      Vector(
        Vector("CONFLICT", "2"),
        Vector("ISOLATED_BY_VIOLATION", "3"),
        Vector("MERGED", "16"),
        Vector("NEVER_COMPARED", "4"),
        Vector("REJECTED_ONLY", "2"),
        Vector("UNRESOLVED", "2")
      )
    )
    assertEquals(summaryNum("researchers", "canonicalResearchers"), 17.0)
    assertEquals(summaryNum("researchers", "unresolvedMentionsSingleton"), 2.0)
    assertEquals(summaryNum("researchers", "mergedClusters"), 4.0)
  }

  test("job 1: canonical works, work merge, AUTHORED, teams, and entity tables") {
    val works = table("canonical/works")
    assertEquals(works.count(), 14L)
    val x9 = works.filter(F.col("workId") === r9.workId).collect().head
    assertEquals(show(x9.getAs[Any]("memberWorkIds")), show(Seq(r8.workId, r9.workId).sorted))
    assertEquals(x9.getAs[Int]("sourceRecordCount"), 2)
    assertEquals(works.filter(F.col("year").isNull).count(), 1L)

    val authored = table("canonical/authored")
    assertEquals(authored.count(), 28L) // every fixture mention except Zed (unknown work)
    val teams = rowsOf(table("canonical/publication-teams"), "workId", "teamSize", "researcherIds")
      .map(r =>
        r(0) -> (
          r(1),
          r(2).stripPrefix("[").stripSuffix("]").split(",").map(nameOf).sorted.mkString(",")
        )
      )
      .toMap
    assertEquals(teams(r7a.workId), ("3", "Alice,Bob,Ivan"))
    assertEquals(teams(r9.workId), ("3", "Gina,Hank,Hank3"))
    assertEquals(teams(r13.workId), ("2", "Alice,Bob")) // Alice's two mentions count once
    assertEquals(teams.size, 14)

    assertEquals(
      rowsOf(table("canonical/venues"), "venueId", "name"),
      Vector(Vector("dblp-venue:conf/t", "Venue T via conf/t/1"))
    )
    assertEquals(table("canonical/institutions").count(), 1L)
    assertEquals(table("canonical/topics").count(), 1L)
  }

  test("integrity violations are recorded, never hidden") {
    val v = rowsOf(
      table("integrity-violations").groupBy("violationType", "entityType", "resolution").count(),
      "violationType",
      "entityType",
      "resolution",
      "count"
    )
    assertEquals(
      v,
      Vector(
        Vector("AUTHORSHIP_UNKNOWN_MENTION", "AUTHORSHIP", "EXCLUDED", "1"),
        Vector("AUTHORSHIP_UNKNOWN_WORK", "AUTHORSHIP", "EXCLUDED", "1"),
        Vector("CLUSTER_CONTAINS_REJECTED_PAIR", "AUTHOR_MENTION", "ISOLATED", "1"),
        Vector("DECISION_UNKNOWN_SUBJECT", "AUTHOR_MENTION", "EXCLUDED", "1"),
        Vector("PAIR_UNKNOWN_MENTION", "MENTION_PAIR", "EXCLUDED", "1"),
        Vector("WORK_DANGLING_VENUE", "WORK", "REPORTED", "1")
      )
    )
    val cluster = table("integrity-violations")
      .filter(F.col("violationType") === "CLUSTER_CONTAINS_REJECTED_PAIR")
      .collect()
      .head
    assertEquals(cluster.getAs[String]("subjectId"), xavier.min)
    assertEquals(
      Set(cluster.getAs[String]("relatedIdA"), cluster.getAs[String]("relatedIdB")),
      Set(xavier(0), xavier(2))
    )
  }

  test(
    "job 2: self-pairs dropped, pairs canonical and de-duplicated, team expansion for multi-record works"
  ) {
    val pw = table("graph/coauthor-pair-works")
    assertEquals(pw.filter(F.col("researcherA") >= F.col("researcherB")).count(), 0L)
    val got = rowsOf(pw, "researcherA", "researcherB", "workId", "pairSource")
      .map(r => (Vector(nameOf(r(0)), nameOf(r(1))).sorted.mkString("-"), r(2), r(3)))
      .sorted
    val mp = CoauthorGraph.MentionPair
    val te = CoauthorGraph.TeamExpansion
    assertEquals(
      got,
      Vector(
        ("Alice-Bob", r1.workId, mp),
        ("Alice-Bob", r13.workId, mp),
        ("Alice-Bob", r2.workId, mp),
        ("Alice-Bob", r7a.workId, mp),
        ("Alice-Carol", r1.workId, mp),
        ("Alice-Dave", r3.workId, mp),
        ("Alice-Ivan", r7a.workId, mp),
        ("Bob-Carol", r1.workId, mp),
        ("Bob-Ivan", r7a.workId, te),
        ("Bob3-Eve", r4.workId, mp),
        ("Gina-Hank", r6.workId, mp),
        ("Gina-Hank", r9.workId, mp),
        ("Gina-Hank3", r9.workId, mp),
        ("Hank-Hank3", r9.workId, te)
      ).sorted
    )
    assertEquals(summaryNum("graph", "mentionPairRows"), 15.0)
    assertEquals(summaryNum("graph", "selfPairsDropped"), 1.0)
    assertEquals(summaryNum("graph", "unknownMentionPairs"), 1.0)
    assertEquals(summaryNum("graph", "mappedNonSelfPairRows"), 13.0)
    assertEquals(summaryNum("graph", "logicalPairWorks"), 14.0)
    assertEquals(summaryNum("graph", "teamExpansionOnlyPairWorks"), 2.0)
    assertEquals(summaryNum("graph", "pairWorksWithoutYear"), 1.0)
  }

  test("job 2: windowed edges with inclusive bounds, spans, weights, and representative works") {
    val got = rowsOf(
      table("graph/coauthor-edges"),
      "windowName",
      "researcherA",
      "researcherB",
      "jointPublicationCount",
      "weight",
      "collaborationSpan",
      "representativeWorkIds",
      "window"
    ).map(r => Vector(r(0), Vector(nameOf(r(1)), nameOf(r(2))).sorted.mkString("-")) ++ r.drop(3))
      .sortBy(_.mkString("|"))
    def e(w: String, pair: String, n: Int, span: (Int, Int), reps: Seq[String], win: (Int, Int)) =
      Vector(
        w,
        pair,
        n.toString,
        s"${n.toDouble}",
        s"{${span._1},${span._2}}",
        reps.mkString("[", ",", "]"),
        s"{${win._1},${win._2}}"
      )
    val all      = (1900, 2100)
    val w1       = (2010, 2014)
    val w2       = (2015, 2020)
    val expected = Vector(
      e("all-years", "Alice-Bob", 4, (2010, 2018), Seq(r7a.workId, r13.workId, r2.workId), all),
      e("all-years", "Alice-Carol", 1, (2010, 2010), Seq(r1.workId), all),
      e("all-years", "Bob-Carol", 1, (2010, 2010), Seq(r1.workId), all),
      e("all-years", "Alice-Dave", 1, (2015, 2015), Seq(r3.workId), all),
      e("all-years", "Gina-Hank", 2, (2019, 2020), Seq(r6.workId, r9.workId), all),
      e("all-years", "Alice-Ivan", 1, (2018, 2018), Seq(r7a.workId), all),
      e("all-years", "Bob-Ivan", 1, (2018, 2018), Seq(r7a.workId), all),
      e("all-years", "Gina-Hank3", 1, (2019, 2019), Seq(r9.workId), all),
      e("all-years", "Hank-Hank3", 1, (2019, 2019), Seq(r9.workId), all),
      e("w2010-2014", "Alice-Bob", 3, (2010, 2014), Seq(r13.workId, r2.workId, r1.workId), w1),
      e("w2010-2014", "Alice-Carol", 1, (2010, 2010), Seq(r1.workId), w1),
      e("w2010-2014", "Bob-Carol", 1, (2010, 2010), Seq(r1.workId), w1),
      e("w2015-2020", "Alice-Bob", 1, (2018, 2018), Seq(r7a.workId), w2),
      e("w2015-2020", "Alice-Dave", 1, (2015, 2015), Seq(r3.workId), w2),
      e("w2015-2020", "Gina-Hank", 2, (2019, 2020), Seq(r6.workId, r9.workId), w2),
      e("w2015-2020", "Alice-Ivan", 1, (2018, 2018), Seq(r7a.workId), w2),
      e("w2015-2020", "Bob-Ivan", 1, (2018, 2018), Seq(r7a.workId), w2),
      e("w2015-2020", "Gina-Hank3", 1, (2019, 2019), Seq(r9.workId), w2),
      e("w2015-2020", "Hank-Hank3", 1, (2019, 2019), Seq(r9.workId), w2),
      // The yearly snapshot year-2019 holds only doi:10.1000/x9 (r6 is 2020).
      e("year-2019", "Gina-Hank", 1, (2019, 2019), Seq(r9.workId), (2019, 2019)),
      e("year-2019", "Gina-Hank3", 1, (2019, 2019), Seq(r9.workId), (2019, 2019)),
      e("year-2019", "Hank-Hank3", 1, (2019, 2019), Seq(r9.workId), (2019, 2019))
    ).sortBy(_.mkString("|"))
    assertEquals(got, expected)
  }

  /** `(P, C, T, A, M, maximum-team works, W, solo)` per researcher name. */
  private def metricsOf(
      window: String
  ): Map[String, (Long, Long, Long, Double, Long, String, Double, Long)] =
    table("metrics/researcher-metrics")
      .filter(F.col("windowName") === window)
      .collect()
      .map { r =>
        nameOf(r.getAs[String]("researcherId")) -> (
          r.getAs[Long]("publicationCount"),
          r.getAs[Long]("distinctCoauthorCount"),
          r.getAs[Long]("totalCoauthorOccurrences"),
          r.getAs[Double]("averageCoauthorsPerPaper"),
          r.getAs[Long]("maximumCoauthorsOnOnePaper"),
          show(r.getAs[Any]("maximumTeamWorkIds")),
          r.getAs[Double]("weightedDegree"),
          r.getAs[Long]("soloPublicationCount")
        )
      }
      .toMap

  private def ws(ws: String*): String = ws.sorted.mkString("[", ",", "]")

  test("job 3: P, C, T, A, M (with ties), W, and solo papers per window") {
    val all = metricsOf("all-years")
    assertEquals(
      all.keySet,
      Set(
        "Alice",
        "Bob",
        "Carol",
        "Dave",
        "Frank",
        "Gina",
        "Hank",
        "Hank3",
        "Ivan",
        "X1",
        "X2",
        "X3",
        "Y1",
        "Y2"
      )
    )
    assertEquals(all("Alice"), (5L, 4L, 7L, 1.4, 2L, ws(r1.workId, r7a.workId), 7.0, 0L))
    assertEquals(all("Bob"), (4L, 3L, 6L, 1.5, 2L, ws(r1.workId, r7a.workId), 6.0, 0L))
    assertEquals(all("Carol"), (1L, 2L, 2L, 2.0, 2L, ws(r1.workId), 2.0, 0L))
    assertEquals(all("Dave"), (1L, 1L, 1L, 1.0, 1L, ws(r3.workId), 1.0, 0L))
    assertEquals(all("Frank"), (1L, 0L, 0L, 0.0, 0L, ws(r5.workId), 0.0, 1L))
    assertEquals(all("Gina"), (2L, 2L, 3L, 1.5, 2L, ws(r9.workId), 3.0, 0L))
    assertEquals(all("Hank"), (2L, 2L, 3L, 1.5, 2L, ws(r9.workId), 3.0, 0L))
    assertEquals(all("Hank3"), (1L, 2L, 2L, 2.0, 2L, ws(r9.workId), 2.0, 0L))
    assertEquals(all("Ivan"), (1L, 2L, 2L, 2.0, 2L, ws(r7a.workId), 2.0, 0L))
    assertEquals(all("X1"), (1L, 0L, 0L, 0.0, 0L, ws(r10.workId), 0.0, 1L))

    val early = metricsOf("w2010-2014")
    assertEquals(early.keySet, Set("Alice", "Bob", "Carol", "X1", "X2", "X3"))
    val (p, c, t, a, m, mw, w, s) = early("Alice")
    assertEquals((p, c, t, m, mw, w, s), (3L, 2L, 4L, 2L, ws(r1.workId), 4.0, 0L))
    assertEqualsDouble(a, 4.0 / 3.0, 1e-12)

    val late = metricsOf("w2015-2020")
    assertEquals(
      late.keySet,
      Set("Alice", "Bob", "Dave", "Frank", "Gina", "Hank", "Hank3", "Ivan", "Y1", "Y2")
    )
    assertEquals(late("Alice"), (2L, 3L, 3L, 1.5, 2L, ws(r7a.workId), 3.0, 0L))
    assertEquals(late("Bob"), (1L, 2L, 2L, 2.0, 2L, ws(r7a.workId), 2.0, 0L))
  }

  test("job 4: components per window (path, triangle, singletons) and summary") {
    val comps                                       = table("graph/components")
    def membersOf(window: String): Set[Set[String]] =
      comps
        .filter(F.col("windowName") === window)
        .collect()
        .groupBy(_.getAs[String]("componentId"))
        .values
        .map(_.map(r => nameOf(r.getAs[String]("researcherId"))).toSet)
        .toSet
    assertEquals(
      membersOf("all-years"),
      Set(Set("Alice", "Bob", "Carol", "Dave", "Ivan"), Set("Gina", "Hank", "Hank3")) ++
        Seq("Frank", "X1", "X2", "X3", "Y1", "Y2").map(Set(_))
    )
    assertEquals(
      membersOf("w2015-2020"),
      Set(
        Set("Alice", "Bob", "Dave", "Ivan"),
        Set("Gina", "Hank", "Hank3"),
        Set("Frank"),
        Set("Y1"),
        Set("Y2")
      )
    )
    val aliceComponent = comps
      .filter(F.col("windowName") === "all-years" && F.col("researcherId") === AliceOrcid)
      .collect()
      .head
    assertEquals(
      aliceComponent.getAs[String]("componentId"),
      "component:" + Seq("Alice", "Bob", "Carol", "Dave", "Ivan").map(ids).min
    )
    assertEquals(aliceComponent.getAs[Long]("componentSize"), 5L)

    def window(w: String, k: String) = summaryNum("components", "perWindow", w, k)
    assertEquals(window("all-years", "researchers"), 14.0)
    assertEquals(window("all-years", "components"), 8.0)
    assertEquals(window("all-years", "largestComponentSize"), 5.0)
    assertEqualsDouble(window("all-years", "largestComponentFraction"), 5.0 / 14.0, 1e-12)
    assertEquals(window("all-years", "singletons"), 6.0)
    assertEquals(window("w2010-2014", "components"), 4.0)
    assertEquals(window("w2010-2014", "singletons"), 3.0)
    assertEquals(window("w2015-2020", "components"), 5.0)
    assertEquals(window("w2015-2020", "largestComponentSize"), 4.0)
  }

  test("jobs 5 to 8 in the pipeline: merged metrics, configured path, Spark statistics") {
    val m   = table("metrics/researcher-metrics").filter(F.col("windowName") === "all-years")
    val got = m
      .collect()
      .map(r =>
        nameOf(r.getAs[String]("researcherId")) -> (
          r.getAs[Int]("coreness"),
          Option(r.getAs[org.apache.spark.sql.Row]("bridge")).map(_.getAs[String]("name"))
        )
      )
      .toMap
    // Alice-Bob-Carol and Alice-Bob-Ivan triangles plus the pendant Dave; Gina-Hank-Hank3 triangle.
    Seq("Alice", "Bob", "Carol", "Ivan", "Gina", "Hank", "Hank3").foreach(n =>
      assertEquals(got(n), (2, Some(BridgeMeasures.BridgeName)), n)
    )
    assertEquals(got("Dave"), (1, Some(BridgeMeasures.BridgeName)))
    assertEquals(got("Frank"), (0, None)) // no edge: participation undefined, bridge null
    assertEquals(m.filter(F.col("communityId").isNull).count(), 0L)

    val configured = rowsOf(
      table("paths/path-results").filter(F.col("selectionReason") === PathAnalysis.Configured),
      "windowName",
      "status",
      "pathLength"
    )
    assertEquals(
      configured,
      Vector(
        Vector("all-years", PathAnalysis.Found, "1"),
        Vector("w2010-2014", PathAnalysis.EndpointNotInWindow, "null"),
        Vector("w2015-2020", PathAnalysis.Found, "1"),
        Vector("year-2019", PathAnalysis.EndpointNotInWindow, "null")
      )
    )
    // The semi-synchronous label propagation reaches a fixed point in every window.
    assert(outcome.summary("communities")("converged").bool)
    outcome
      .summary("communities")("perWindow")
      .obj
      .foreach((w, v) => assertEquals(v("finalUnstable").num, 0.0, w))
    // Review m1: each community record carries its own window's convergence. Threshold 0, so every
    // window stops at its fixed point, and `iterations` is that window's fixed-point round.
    val perWindow = outcome.summary("communities")("perWindow")
    val records   = table("communities/communities").collect().toVector
    assertEquals(records.map(_.getAs[String]("windowName")).toSet, perWindow.obj.keySet.toSet)
    records.foreach { r =>
      val w      = r.getAs[String]("windowName")
      val params = r.getAs[scala.collection.Map[String, String]]("algorithmParameters")
      val round  = perWindow(w)("fixedPointRound").num.toInt
      assertEquals(params("stopReason"), CommunityDetection.FixedPoint, w)
      assert(r.getAs[Boolean]("converged"), w)
      assertEquals(r.getAs[Int]("iterations"), round, w)
      assertEquals(params("fixedPointRound"), round.toString, w)
      assertEquals(params("finalUnstableCount"), "0", w)
      assertEquals(params("finalUnstableFraction"), "0.0", w)
      assertEquals(perWindow(w)("stopReason").str, CommunityDetection.FixedPoint, w)
      assertEquals(perWindow(w)("iterations").num.toInt, round, w)
    }
    assert(outcome.summary("coreness")("converged").bool)
    val stats = outcome.summary("sparkStatistics")
    assert(stats("jobsStarted").num > 0.0)
    assert(stats("stagesCompleted").num > 0.0)
    assert(stats("shuffleWriteBytes").num > 0.0)
  }

  test("run manifest, contract validation, and invariants") {
    assertEquals(
      summaryNum("invariantFailureCount"),
      0.0,
      ujson.write(outcome.summary("invariantFailures"))
    )
    val contract = outcome.summary("contractValidation").obj
    assertEquals(contract.size, 8)
    contract.foreach((name, v) => assertEquals(v("errors").num, 0.0, name))
    assert(contract("canonical/researchers")("sampled").num == 17.0)
    val manifest = ujson.read(
      RunResolution.readText(
        s"${outcome.runRoot}/_run-manifest.json",
        spark.sparkContext.hadoopConfiguration
      )
    )
    assertEquals(manifest("runId").str, outcome.runId)
    assertEquals(manifest("resolved")("hadoopRunId").str, HadoopRunId)
    assertEquals(manifest("recordPolicyVersion").str, "graph-v1+er-v3+scholarchain-spark-graph-v3")
    assert(manifest("resolved")("inputFiles").arr.size > 10)
    assert(manifest("resolved")("decisionManifestSha256").str.startsWith("sha256:"))
  }

  test(
    "a re-run from the written manifest reproduces the run ID, every table, and logical hashes"
  ) {
    val (reSpec, expected) = SparkGraphJob.loadSpec(spark, s"${outcome.runRoot}/_run-manifest.json")
    assertEquals(expected, Some(outcome.runId))
    val second =
      SparkGraphJob.run(spark, reSpec.copy(outputRoot = root.resolve("rerun").toString), expected)
    assertEquals(second.runId, outcome.runId)
    val all    = outcome.summary("tables").arr.toVector
    val tables = all.filter(_("rows").num > 0).map(_("name").str)
    assertEquals(all.size, 27)
    assertEquals(
      second.summary("tables").arr.map(t => t("name").str -> t("rows").num).toMap,
      all.map(t => t("name").str -> t("rows").num).toMap
    )
    tables.foreach { name =>
      val a = table(name)
      val b = spark.read.parquet(s"${second.runRoot}/$name")
      assertEquals(rowsOf(b, b.columns.toSeq*), rowsOf(a, a.columns.toSeq*), name)
    }
    // Every exported table (Parquet and Neptune CSV) has the same logical content hash in both runs.
    // This compares row content, not file bytes: Parquet files are not byte-stable across JVM
    // processes (review M1), and this test runs both runs in one JVM, so it makes no claim about
    // file bytes. The cross-process evidence is the LocalSliceRun --compare-to record.
    def hashes(o: SparkGraphJob.Outcome): Map[String, String] =
      o.summary("export")("tables")
        .arr
        .map(t => t("name").str -> t("logicalContentHash").str)
        .toMap
    assertEquals(hashes(second), hashes(outcome))
    // 26 Parquet tables, 9 Neptune CSV tables, and 13 loader-ready JSON Lines tables (8 DynamoDB,
    // 5 S3 Vectors).
    assertEquals(hashes(outcome).size, 48)
    // A different nonce is a different run.
    val third = RunResolution.runId(
      RunResolution.coreManifest(
        spec.copy(nonce = "fixture-2"),
        RunResolution.resolve(spec, spark.sparkContext.hadoopConfiguration),
        BuildIdentity.current()
      )
    )
    assertNotEquals(third, outcome.runId)
  }

  // ---- job 9 ------------------------------------------------------------------------------------

  test("job 9: window pairs, inclusion-rule flags, and fixture deltas") {
    val t     = outcome.summary("temporal")
    val pairs = t("comparisons").arr.map(c => c("name").str -> c).toMap
    // Configured windows besides the baseline: w2010-2014 (5 years) then w2015-2020 (6 years); one
    // yearly snapshot (no yearly chain); every window against all-years.
    assertEquals(
      pairs.keySet,
      Set(
        "w2010-2014--w2015-2020",
        "all-years--w2010-2014",
        "all-years--w2015-2020",
        "all-years--year-2019"
      )
    )
    val consecutive = pairs("w2010-2014--w2015-2020")
    assert(consecutive("differentLength").bool && !consecutive("overlappingCoverage").bool)
    assert(!consecutive("likeForLike").bool)
    assertEquals(consecutive("limitations").arr.map(_.str).toVector, Vector("DIFFERENT_LENGTH"))
    assertEquals(
      pairs("all-years--year-2019")("limitations").arr.map(_.str).toVector,
      Vector("DIFFERENT_LENGTH", "OVERLAPPING_COVERAGE", "NESTED_COVERAGE")
    )
    assert(t("inclusionRule").str.contains("works without a year are in no window"))
    // all-years has 14 researchers, w2015-2020 has 10, all of them also in all-years.
    val r = pairs("all-years--w2015-2020")("researchers")
    assertEquals((r("both").num, r("fromOnly").num, r("toOnly").num), (10.0, 4.0, 0.0))
    // w2010-2014 {Alice, Bob, Carol, X1..X3} and w2015-2020 share Alice and Bob.
    val c = pairs("w2010-2014--w2015-2020")("researchers")
    assertEquals((c("both").num, c("fromOnly").num, c("toOnly").num), (2.0, 4.0, 8.0))
    val d = table("temporal/researcher-deltas")
      .filter(F.col("comparisonName") === "w2010-2014--w2015-2020")
      .collect()
      .map(r => nameOf(r.getAs[String]("researcherId")) -> r)
      .toMap
    // Alice: C 2 -> 3 (Bob, Carol, then Bob, Dave, Ivan), M 2 -> 2.
    assertEquals(d("Alice").getAs[Long]("distinctCoauthorDelta"), 1L)
    assertEquals(d("Alice").getAs[Long]("maximumCoauthorsDelta"), 0L)
    // Largest component: {Alice, Bob, Carol} (size 3) in w2010-2014, {Alice, Bob, Dave, Ivan} later.
    assertEquals(d("Alice").getAs[String]("largestComponentTransition"), "STAYED_IN")
    assertEquals(d("Alice").getAs[Long]("componentSizeDelta"), 1L)
    assertEquals(d("Carol").getAs[String]("presence"), "FROM_ONLY")
    assert(d("Carol").isNullAt(d("Carol").fieldIndex("distinctCoauthorDelta")))
    assertEquals(d("Dave").getAs[String]("presence"), "TO_ONLY")
    assert(!d("Alice").getAs[Boolean]("likeForLike"))
  }

  // ---- job 10 -----------------------------------------------------------------------------------

  private def f(d: Double, digits: Int): String = String.format(Locale.US, s"%.${digits}f", d)

  /** Numbers rendered in a summary text: every decimal token outside double-quoted source text. */
  private def renderedNumbers(text: String): Vector[String] =
    "[0-9]+(\\.[0-9]+)?".r.findAllIn("\"[^\"]*\"".r.replaceAllIn(text, " ")).toVector

  /**
   * The numbers each summary must render, recomputed from the source tables (in template order).
   */
  private def expectedNumbers(s: Row): Vector[String] =
    val kind     = s.getAs[String]("summaryKind")
    val subjects = s.getAs[scala.collection.Seq[String]]("subjectIds").toVector
    val window   = Option(s.getAs[Row]("window")).map(w => (w.getInt(0), w.getInt(1)))
    val bounds   = window.toVector.flatMap((a, b) => Vector(a.toString, b.toString))
    val wName    = s.getAs[String]("windowName")
    val metrics  = table("metrics/researcher-metrics").filter(F.col("windowName") === wName)
    def metricsOf(r: String): Row = metrics.filter(F.col("researcherId") === r).collect().head
    def years(works: DataFrame, limit: Int): Vector[String] =
      works
        .select("workId", "year")
        .distinct()
        .collect()
        .toVector
        .sortBy(r =>
          (Option(r.get(1)).fold(Int.MaxValue)(y => -y.asInstanceOf[Int]), r.getString(0))
        )
        .take(limit)
        .flatMap(r => Option(r.get(1)).map(_.toString))
    val limit = spec.summaries.listLimit
    kind match
      case "RESEARCHER_PROFILE" =>
        val m        = metricsOf(subjects.head)
        val (lo, hi) = window.get
        val works    = table("canonical/authored")
          .filter(F.col("researcherId") === subjects.head)
          .select("workId")
          .join(table("canonical/works"), Seq("workId"))
          .filter(F.col("year").between(lo, hi))
        bounds ++ Vector(
          m.getAs[Long]("publicationCount").toString,
          m.getAs[Long]("distinctCoauthorCount").toString,
          m.getAs[Long]("totalCoauthorOccurrences").toString,
          f(m.getAs[Double]("averageCoauthorsPerPaper"), 2),
          m.getAs[Long]("maximumCoauthorsOnOnePaper").toString,
          f(m.getAs[Double]("weightedDegree"), 2),
          m.getAs[Long]("componentSize").toString,
          m.getAs[Long]("communitySize").toString
        ) ++ Option(m.getAs[Any]("coreness")).map(_.toString) ++
          Option(m.getAs[Any]("participationCoefficient")).map(p => f(p.asInstanceOf[Double], 3)) ++
          years(works, limit)
      case "COMMUNITY" =>
        val c = table("communities/communities")
          .filter(F.col("windowName") === wName && F.col("communityId") === subjects.head)
          .collect()
          .head
        val leaders = metrics
          .filter(F.col("communityId") === subjects.head)
          .collect()
          .toVector
          .map(r => (r.getAs[Long]("distinctCoauthorCount"), r.getAs[String]("researcherId")))
          .sortBy((n, id) => (-n, id))
          .take(limit)
          .map(_._1.toString)
        bounds ++ Vector(
          c.getAs[Long]("communitySize").toString,
          c.getAs[Long]("internalEdges").toString,
          f(c.getAs[Double]("internalWeight"), 2),
          c.getAs[Long]("degreeSum").toString
        ) ++ leaders
      case "COLLABORATION_PATH" =>
        val (src, dst) = (subjects(0), subjects(1))
        val p          = exported("paths/path-results")
          .filter(
            F.col("windowName") === wName && F.col("sourceResearcherId") === src &&
              F.col("targetResearcherId") === dst
          )
          .collect()
          .head
        val hops = exported("paths/path-hops")
          .filter(F.col("pathResultId") === p.getAs[String]("pathResultId"))
          .collect()
          .toVector
          .sortBy(_.getAs[Int]("hopIndex"))
          .flatMap(h =>
            Vector(
              h.getAs[Int]("hopIndex").toString,
              h.getAs[Long]("jointPublicationCount").toString
            )
          )
        bounds ++ Vector(p.getAs[Int]("pathLength").toString) ++ hops
      case "WORK" =>
        val w    = table("canonical/works").filter(F.col("workId") === subjects.head).collect().head
        val team = table("canonical/publication-teams")
          .filter(F.col("workId") === subjects.head)
          .collect()
          .head
        Option(w.getAs[Any]("year")).map(_.toString).toVector :+ team
          .getAs[Int]("teamSize")
          .toString
      case "TOPIC" =>
        val links   = table("canonical/work-topics").filter(F.col("topicId") === subjects.head)
        val authors = links.join(table("canonical/authored"), Seq("workId")).select("researcherId")
        Vector(
          links.select("workId").distinct().count().toString,
          authors.distinct().count().toString
        ) ++ years(links.join(table("canonical/works"), Seq("workId")), limit)

  test("job 10: every number in every summary is recomputed from its source tables") {
    val all    = table("semantic/summaries").collect().toVector
    val byKind = all.groupBy(_.getAs[String]("summaryKind")).view.mapValues(_.size).toMap
    // Profiles: the five researchers of the all-years largest component. Paths: the found paths of
    // all-years with at least one hop. Works: the three three-person teams. Topics: openalex:T1.
    assertEquals(byKind("RESEARCHER_PROFILE"), 5)
    assertEquals(byKind("WORK"), 3)
    assertEquals(byKind("TOPIC"), 1)
    assert(byKind("COMMUNITY") >= 1 && byKind("COLLABORATION_PATH") >= 1, byKind.toString)
    all.foreach { s =>
      val text = s.getAs[String]("text")
      assertEquals(renderedNumbers(text), expectedNumbers(s), text)
      assert(s.getAs[scala.collection.Seq[String]]("evidenceIds").nonEmpty, text)
      assertEquals(s.getAs[String]("contentHash"), StableHash.contentHash(text))
    }
    // The checker fails on a number that traces to no evidence.
    val profile = all.find(_.getAs[String]("summaryKind") == "RESEARCHER_PROFILE").get
    assertNotEquals(
      renderedNumbers(profile.getAs[String]("text") + " Ranked 42."),
      expectedNumbers(profile)
    )
    // Alice's profile, by hand: 5 publications, 4 coauthors, 7 occurrences, A = 1.40, M = 2, W = 7,
    // component 5, coreness 2; recent works x7 (2018) then conf/t/3 (2015).
    val alice = all
      .find(s =>
        s.getAs[String]("summaryKind") == "RESEARCHER_PROFILE" &&
          s.getAs[scala.collection.Seq[String]]("subjectIds").head == AliceOrcid
      )
      .get
    val n = renderedNumbers(alice.getAs[String]("text"))
    assertEquals(n.take(10), Vector("1900", "2100", "5", "4", "7", "1.40", "2", "7.00", "5", n(9)))
    assertEquals(n.takeRight(2), Vector("2018", "2015"))
  }

  test("job 10: untrusted titles are sanitized and inert") {
    val x7 = table("semantic/summaries")
      .filter(F.col("summaryKind") === "WORK" && F.array_contains(F.col("subjectIds"), r7a.workId))
      .collect()
      .head
      .getAs[String]("text")
    // Control characters (BEL, newline) and the bidi override became spaces, double quotes became
    // single quotes, and the format directive and braces stay literal text inside the quotes.
    assert(x7.startsWith("Work \"Evil '%s' {{x}} Title of conf/t/7\" (2018)"), x7)
    assert(!x7.exists(c => Character.isISOControl(c) || c == '‮'), x7)
  }

  // ---- job 11 -----------------------------------------------------------------------------------

  private lazy val exportRoot = s"${outcome.runRoot}/${Export.ExportDir}"

  private def exported(name: String): DataFrame =
    tables.getOrElseUpdate(
      s"export:$name",
      spark.read.parquet(s"$exportRoot/parquet/$name").cache()
    )

  private def manifestOf(t: LoadTarget): LoadManifest =
    val text = Files.readString(
      JPath.of(s"$exportRoot/${ExportJob.ManifestDir}/${t.wire.toLowerCase.replace('_', '-')}.json")
    )
    Json.decode[LoadManifest](text).fold(e => fail(e), identity)

  /** File hashes recomputed independently from the bytes on disk (part files only). */
  private def recomputedHash(relPath: String): (String, Long) =
    val dir   = JPath.of(exportRoot, relPath)
    val files = Files
      .walk(dir)
      .iterator()
      .asScala
      .toVector
      .filter(p => Files.isRegularFile(p) && p.getFileName.toString.startsWith("part-"))
    (
      TableContentHash.compute(files.map(p => StableHash.contentHash(Files.readAllBytes(p)))),
      files.size
    )

  test("job 11: every exported contract row is decoded and validated by core") {
    val s3 = manifestOf(LoadTarget.S3)
    assertEquals(s3.entries.size, 24) // every Parquet table except the two temporal ones
    // An empty partitioned table has no data file to read (the fixture's communities equal its
    // components, so it has no cross-community edge); its count is checked from the manifest.
    s3.entries.filter(_.rowCount > 0).foreach { e =>
      val rows = spark.read.parquet(s"$exportRoot/${e.path}").collect().toVector
      assertEquals(rows.size.toLong, e.rowCount, e.tableName)
      val check  = ContractRows.byFamily(e.recordKind)
      val errors = rows.flatMap(check)
      assertEquals(errors, Vector.empty, e.tableName)
    }
    assertEquals(s3.entries.map(_.recordKind).toSet.size, 17) // every exported contract kind
    assert(s3.entries.exists(_.recordKind == RecordKind.CanonicalWork.family))
    val nonEmpty = s3.entries.filter(_.rowCount > 0).map(_.tableName).toSet
    Seq(
      "nodes/graph-nodes",
      "edges/authored",
      "edges/coauthored-with",
      "edges/published-in",
      "edges/has-topic",
      "components/components",
      "communities/communities",
      "paths/path-hops",
      "semantic-summaries/work"
    ).foreach(n => assert(nonEmpty.contains(n), n))
    assertEquals(
      exported("metrics/researcher-metrics").columns.toSet,
      Set(
        "schemaVersion",
        "researcherId",
        "window",
        "publicationCount",
        "distinctCoauthorCount",
        "totalCoauthorOccurrences",
        "averageCoauthorsPerPaper",
        "maximumCoauthorsOnOnePaper",
        "maximumTeamWorkIds",
        "weightedDegree",
        "componentId",
        "communityId",
        "bridge",
        "coreness",
        "provenance",
        "windowName"
      )
    )
    // One ComponentRecord per component: 8 components in all-years (see the job 4 test).
    assertEquals(
      exported("components/components").filter(F.col("windowName") === "all-years").count(),
      8L
    )
    val ev = outcome.summary("export")
    assertEquals(ev("pathEvidence")("errors").num, 0.0)
    ev("referentialChecks").obj.foreach((k, n) => assertEquals(n.num, 0.0, k))
  }

  test("job 11: path statuses map onto core statuses; nothing without one is exported") {
    val statuses =
      exported("paths/path-results").select("status").distinct().collect().map(_.getString(0))
    assert(statuses.forall(s => PathStatus.fromWire(s).isRight), statuses.mkString(","))
    val internal = table("paths/path-results").count()
    val excluded = outcome.summary("export")("pathExclusions").obj.values.map(_.num.toLong).sum
    assertEquals(exported("paths/path-results").count() + excluded, internal)
    // Unit mapping, including the two NO_PATH_WITHIN_BOUND bounds and the unmapped NO_PATH.
    val schema = new org.apache.spark.sql.types.StructType()
      .add("s", org.apache.spark.sql.types.DataTypes.StringType)
      .add("b", org.apache.spark.sql.types.DataTypes.StringType)
    val got = df(
      schema,
      Seq(
        Seq("FOUND", null),
        Seq("NO_PATH_WITHIN_BOUND", "MAX_DEPTH"),
        Seq("NO_PATH_WITHIN_BOUND", "FRONTIER_CAP"),
        Seq("DIFFERENT_COMPONENT", null),
        Seq("ENDPOINT_NOT_IN_WINDOW", null),
        Seq("NO_PATH", "EXHAUSTED")
      )
    ).select(F.col("s"), Export.coreStatus(F.col("s"), F.col("b")).as("core"))
    assertEquals(
      rowsOf(got, "s", "core").toSet,
      Set(
        Vector("FOUND", "FOUND"),
        Vector("NO_PATH_WITHIN_BOUND", "NO_PATH_WITHIN_BOUND"),
        Vector("NO_PATH_WITHIN_BOUND", "FRONTIER_CAP"),
        Vector("DIFFERENT_COMPONENT", "DIFFERENT_COMPONENT"),
        Vector("ENDPOINT_NOT_IN_WINDOW", "ENDPOINT_NOT_IN_WINDOW"),
        Vector("NO_PATH", "null")
      )
    )
  }

  test("job 11: load manifests validate, and their hashes and counts match the files") {
    val runManifest = Json
      .decode[RunManifest](
        ujson.write(
          ujson.read(Files.readString(JPath.of(s"${outcome.runRoot}/_run-manifest.json")))(
            "manifest"
          )
        )
      )
      .fold(e => fail(e), identity)
    LoadTarget.all.foreach { t =>
      val m = manifestOf(t)
      assertEquals(Validation.validate(m).left.toOption, None, t.wire)
      assertEquals(m.runManifestHash, RunManifestHash.compute(runManifest))
      assertEquals(m.provenance.runId, outcome.runId)
      m.entries.foreach { e =>
        assert(!e.path.startsWith("/") && !e.path.contains(":"), e.path)
        val (hash, files) = recomputedHash(e.path)
        assertEquals(e.fileContentHash, hash, e.tableName)
        assertEquals(e.logicalHashVersion, LogicalTableHash.Version, e.tableName)
        assertEquals(e.fileCount, files.toLong, e.tableName)
      }
    }
    // Ruling 3 (B03-1): load-manifest-v3.1 with the run ID and the run's expected rows per serving
    // store, recounted here from the manifests' own entries, identical in all four manifests.
    val all                       = LoadTarget.all.map(manifestOf)
    def rows(t: LoadTarget): Long = manifestOf(t).entries.map(_.rowCount).sum
    val expected                  =
      StoreCounts(rows(LoadTarget.Neptune), rows(LoadTarget.DynamoDb), rows(LoadTarget.S3Vectors))
    all.foreach { m =>
      assertEquals(m.schemaVersion, LoadManifest.V3_1, m.target.wire)
      assertEquals(m.runId, Some(outcome.runId), m.target.wire)
      assertEquals(m.expectedCounts, Some(expected), m.target.wire)
    }
    assert(
      expected.neptune > 0 && expected.dynamoDb > 0 && expected.s3Vectors > 0,
      expected.toString
    )
    assertEquals(LoadManifest.runSetErrors(all), Vector.empty)
    // The S3 Vectors count is one vector per semantic summary.
    assertEquals(expected.s3Vectors, table("semantic/summaries").count())
    val ex = outcome.summary("export")("expectedCounts")
    assertEquals(
      (ex("neptune").num.toLong, ex("dynamoDb").num.toLong, ex("s3Vectors").num.toLong),
      (expected.neptune, expected.dynamoDb, expected.s3Vectors)
    )
    // The summary records the load decision, and was written no later than any manifest.
    val load = outcome.summary("load")
    assert(load("loadable").bool)
    assertEquals(
      load("manifests").arr.map(_.str).toVector,
      LoadTarget.all.map(t => s"${Export.ExportDir}/${ExportJob.manifestPath(t)}")
    )
    val summaryTime =
      Files.getLastModifiedTime(JPath.of(outcome.runRoot, SparkGraphJob.SummaryFile)).toMillis
    LoadTarget.all.foreach { t =>
      val p = JPath.of(exportRoot, ExportJob.manifestPath(t))
      assert(Files.getLastModifiedTime(p).toMillis >= summaryTime, t.wire)
    }
    assertEquals(
      manifestOf(LoadTarget.S3Vectors).entries.map(_.s3Vectors.get.summaryKind.wire).sorted,
      Vector("COLLABORATION_PATH", "COMMUNITY", "RESEARCHER_PROFILE", "TOPIC", "WORK")
    )
    assert(manifestOf(LoadTarget.DynamoDb).entries.forall(_.dynamoDb.isDefined))
    // Phase 7 (carry-over m4): DynamoDB keys are loadable scalars; window-scoped tables use the
    // derived windowKey. Canonical researchers and works have no loadable attributes in core and
    // are not DynamoDB tables.
    assertEquals(
      manifestOf(LoadTarget.DynamoDb).entries.map(e => e.tableName -> e.dynamoDb.get).toMap,
      Map(
        "graph/coauthor-edges"       -> DynamoDbLoadSpec("coauthor-edges", "edgeId", None),
        "metrics/researcher-metrics" ->
          DynamoDbLoadSpec("researcher-metrics", "researcherId", Some("windowKey")),
        "components/components" -> DynamoDbLoadSpec("components", "componentId", Some("windowKey")),
        "communities/communities" ->
          DynamoDbLoadSpec("communities", "communityId", Some("windowKey")),
        "communities/membership" ->
          DynamoDbLoadSpec("community-membership", "researcherId", Some("windowKey")),
        "bridges/researcher-bridges" ->
          DynamoDbLoadSpec("researcher-bridges", "researcherId", Some("windowKey")),
        "paths/path-results" -> DynamoDbLoadSpec("path-results", "pathResultId", None),
        "paths/path-hops"    -> DynamoDbLoadSpec("path-hops", "pathResultId", Some("hopIndex"))
      )
    )
    manifestOf(LoadTarget.S3Vectors).entries.foreach { e =>
      assertEquals(
        e.s3Vectors.get.metadataFields,
        Vector(
          "summaryKind",
          "subjectIds",
          "windowKey",
          "windowStartYear",
          "windowEndYear",
          "templateVersion"
        ),
        e.tableName
      )
    }
  }

  test("job 11: loader-ready JSON Lines decode strictly with core and keep the S3 logical hash") {
    val s3      = manifestOf(LoadTarget.S3).entries.map(e => e.tableName -> e).toMap
    val dynamo  = manifestOf(LoadTarget.DynamoDb).entries
    val vectors = manifestOf(LoadTarget.S3Vectors).entries
    assertEquals((dynamo.size, vectors.size), (8, 5))
    (dynamo ++ vectors).foreach { e =>
      val expectedPath = e.dynamoDb.fold(
        s"load/s3-vectors/${e.s3Vectors.get.summaryKind.wire.toLowerCase.replace('_', '-')}/"
      )(d => s"load/dynamodb/${d.logicalTable}/")
      assertEquals(e.path, expectedPath, e.tableName)
      assertEquals(e.format, FileFormat.JsonLines, e.tableName)
      val parquet = s3(e.tableName)
      assertEquals(e.partitionColumns, parquet.partitionColumns, e.tableName)
      // Every line decodes strictly (core ReadWriter, unknown keys rejected) and validates.
      val decode = ContractRows.jsonLineByFamily(e.recordKind)
      val lines  = partFiles(e.path)
        .sortBy(_.toString)
        .flatMap(p => Files.readAllLines(p, java.nio.charset.StandardCharsets.UTF_8).asScala)
      val decoded = lines.map(l => decode(l).fold(m => fail(s"${e.tableName}: $m: $l"), identity))
      decoded.foreach((_, errors) => assertEquals(errors, Vector.empty, e.tableName))
      assertEquals(decoded.size.toLong, e.rowCount, e.tableName)
      assertEquals(e.rowCount, parquet.rowCount, e.tableName)
      assert(lines.forall(!_.contains("\"windowName\"")), e.tableName)
      // The same rows as the Parquet table: one logical hash in both manifests, and core's
      // reference hash of the decoded lines equals it.
      assertEquals(e.logicalContentHash, parquet.logicalContentHash, e.tableName)
      assertEquals(LogicalTableHash.compute(decoded.map(_._1)), e.logicalContentHash, e.tableName)
    }
    assert(dynamo.forall(_.rowCount > 0), dynamo.map(e => e.tableName -> e.rowCount).toString)
    // A None field is an explicit null, and the decoding is strict: an extra key (windowName) or a
    // missing field fails.
    val metrics = dynamo.find(_.tableName == "metrics/researcher-metrics").get
    val frank   = partFiles(metrics.path)
      .flatMap(p => Files.readAllLines(p).asScala)
      .map(ujson.read(_))
      .find(j => j("researcherId").str == ids("Frank") && j("window")("startYear").num == 1900)
      .get
    assertEquals(frank("bridge"), ujson.Null)
    val decode = ContractRows.jsonLineByFamily(metrics.recordKind)
    assert(decode(ujson.write(frank)).isRight)
    val extra = ujson.copy(frank)
    extra("windowName") = "all-years"
    assert(decode(ujson.write(extra)).isLeft)
    val missing = ujson.copy(frank)
    val _       = missing.obj.remove("bridge")
    assert(decode(ujson.write(missing)).isLeft)
    // The job's own checks found nothing.
    outcome
      .summary("export")("loadReadyJsonLines")("tables")
      .obj
      .foreach((n, v) =>
        assertEquals((v("errors").num, v("rows").num), (0.0, v("parquetRows").num), n)
      )
  }

  /** Core decoding of every exported contract record family (by column name, into core records). */
  private val decoders: Map[String, Row => Product] = Map(
    RecordKind.CanonicalResearcher.family -> ContractRows.researcher,
    RecordKind.CanonicalWork.family       -> ContractRows.canonicalWork,
    RecordKind.Venue.family               -> ContractRows.venue,
    RecordKind.Institution.family         -> ContractRows.institution,
    RecordKind.Topic.family               -> ContractRows.topic,
    RecordKind.GraphNode.family           -> ContractRows.graphNode,
    RecordKind.GraphEdge.family           -> ContractRows.graphEdge,
    RecordKind.CoauthorEdge.family        -> ContractRows.edge,
    RecordKind.ResearcherMetrics.family   -> ContractRows.metrics,
    RecordKind.Community.family           -> ContractRows.community,
    RecordKind.CommunityMembership.family -> ContractRows.membership,
    RecordKind.CrossCommunityEdge.family  -> ContractRows.crossEdge,
    RecordKind.Component.family           -> ContractRows.component,
    RecordKind.ResearcherBridge.family    -> ContractRows.bridge,
    RecordKind.PathResult.family          -> ContractRows.pathResult,
    RecordKind.PathHop.family             -> ContractRows.pathHop,
    RecordKind.SemanticSummary.family     -> ContractRows.summary
  )

  /** Part files of an exported table directory. */
  private def partFiles(relPath: String): Vector[JPath] =
    Files
      .walk(JPath.of(exportRoot, relPath))
      .iterator()
      .asScala
      .filter(p => Files.isRegularFile(p) && p.getFileName.toString.startsWith("part-"))
      .toVector

  /**
   * The core reference rows of a Neptune CSV table, read back from the CSV text: each header name
   * mapped to its cell, typed by the header's `:Type` suffix (system columns such as `:ID` are
   * strings); an empty unquoted cell is null, a quoted empty cell the empty string.
   */
  private def neptuneRows(e: LoadManifestEntry): Vector[RowValue] =
    val files = partFiles(e.path)
    if files.isEmpty then Vector.empty
    else
      val header   = Files.readAllLines(files.head).asScala.head.split(",", -1).toVector
      val schema   = header.foldLeft(new StructType())((s, h) => s.add(h, DataTypes.StringType))
      val sentinel = "\u0000NULL\u0000" // never in sanitized text: unquoted empty cells map to it
      spark.read
        .option("header", "true")
        .option("quote", "\"")
        .option("escape", "\"")
        .option("nullValue", sentinel)
        .schema(schema)
        .csv(s"$exportRoot/${e.path}")
        .collect()
        .toVector
        .map { r =>
          RowValue.Obj(header.zipWithIndex.map { (h, i) =>
            val cell = Option(r.getString(i))
            val tpe  = if h.startsWith(":") then "String" else h.substring(h.lastIndexOf(':') + 1)
            h -> cell.fold(RowValue.Null: RowValue) { s =>
              tpe match
                case "Int" | "Long" => RowValue.Int64(s.toLong)
                case "Double"       => RowValue.Float64(s.toDouble)
                case "String"       => RowValue.Text(s)
                case other          => fail(s"${e.tableName}: unknown header type $other")
            }
          })
        }

  test("job 11: every exported table's logical hash equals the core reference hash") {
    // Parquet contract tables: every row decoded into its core record, hashed by core
    // (LogicalTableHash.compute) and compared with the Spark-computed manifest value.
    val s3 = manifestOf(LoadTarget.S3)
    s3.entries.foreach { e =>
      val records =
        if e.rowCount == 0 then Vector.empty
        else
          spark.read
            .parquet(s"$exportRoot/${e.path}")
            .collect()
            .toVector
            .map(decoders(e.recordKind))
      assertEquals(records.size.toLong, e.rowCount, e.tableName)
      assertEquals(e.logicalContentHash, LogicalTableHash.compute(records), e.tableName)
      assertEquals(e.logicalContentHash == LogicalTableHash.Empty, e.rowCount == 0, e.tableName)
    }
    // Neptune CSV tables: the core reference over the rows read back from the CSV text.
    val neptune = manifestOf(LoadTarget.Neptune)
    assertEquals(neptune.entries.size, 9)
    neptune.entries.foreach { e =>
      val rows = neptuneRows(e)
      assertEquals(rows.size.toLong, e.rowCount, e.tableName)
      assertEquals(e.logicalContentHash, LogicalTableHash.computeRows(rows), e.tableName)
    }
    // The DynamoDB and S3 Vectors entries reuse the S3 entries' hashes.
    val byName = s3.entries.map(e => e.tableName -> e.logicalContentHash).toMap
    (manifestOf(LoadTarget.DynamoDb).entries ++ manifestOf(LoadTarget.S3Vectors).entries)
      .foreach(e => assertEquals(e.logicalContentHash, byName(e.tableName), e.tableName))
    // A row's logical text is its canonical core JSON, keys in byte order, doubles in hex form.
    val comm = s3.entries.find(_.tableName == "communities/communities").get
    val one  = spark.read.parquet(s"$exportRoot/${comm.path}").collect().head
    val txt  = LogicalRow.text(LogicalRow.fromRecord(ContractRows.community(one)))
    assert(txt.startsWith("{\"algorithm\":\""), txt)
    assert(txt.contains("\"internalWeight\":0x"), txt)
  }

  test("a run into an existing run directory is refused and changes nothing (review m6)") {
    def fileHashes(dir: JPath): Map[String, String] =
      Files
        .walk(dir)
        .iterator()
        .asScala
        .filter(Files.isRegularFile(_))
        .map(p => dir.relativize(p).toString -> StableHash.contentHash(Files.readAllBytes(p)))
        .toMap
    // A completed run: the same spec again.
    val runDir = JPath.of(outcome.runRoot)
    val before = fileHashes(runDir)
    assert(before.contains(SparkGraphJob.SummaryFile))
    val completed = intercept[IllegalStateException](SparkGraphJob.run(spark, spec))
    assert(completed.getMessage.contains("already exists (a completed run)"), completed.getMessage)
    assert(completed.getMessage.contains("Use a new output root"), completed.getMessage)
    assertEquals(fileHashes(runDir), before)
    // An incomplete attempt (a run directory without a summary) is refused too, not replaced.
    val incomplete = root.resolve("incomplete")
    val stub       = incomplete.resolve(s"run_id=${outcome.runId}/canonical/researchers/part-x")
    Files.createDirectories(stub.getParent)
    Files.write(stub, "partial attempt".getBytes(java.nio.charset.StandardCharsets.UTF_8))
    val again = intercept[IllegalStateException](
      SparkGraphJob.run(spark, spec.copy(outputRoot = incomplete.toString))
    )
    assert(again.getMessage.contains("an incomplete attempt"), again.getMessage)
    assertEquals(
      fileHashes(incomplete),
      Map(
        s"run_id=${outcome.runId}/canonical/researchers/part-x" ->
          StableHash.contentHash(
            "partial attempt".getBytes(java.nio.charset.StandardCharsets.UTF_8)
          )
      )
    )
    // The overwrite flag cannot be set.
    val flagged = intercept[IllegalArgumentException](
      SparkGraphJob.run(spark, spec.copy(overwrite = true))
    )
    assert(flagged.getMessage.contains("overwrite must be false"), flagged.getMessage)
    assertEquals(fileHashes(runDir), before)
  }

  test("job 11: Neptune openCypher CSV headers and row counts") {
    val n       = manifestOf(LoadTarget.Neptune)
    val byLabel = n.entries.map(e => e.neptune.get.label -> e).toMap
    def header(e: scholarchain.core.LoadManifestEntry): Set[String] =
      Files
        .walk(JPath.of(exportRoot, e.path))
        .iterator()
        .asScala
        .filter(p => p.getFileName.toString.startsWith("part-"))
        .map(p => Files.readAllLines(p).asScala.head)
        .toSet
    assertEquals(
      header(byLabel("Researcher")),
      Set(":ID,:LABEL,name:String,normalizedName:String,mentionCount:Int")
    )
    assertEquals(
      header(byLabel("COAUTHORED_WITH")),
      Set(
        ":ID,:START_ID,:END_ID,:TYPE,window:String,startYear:Int,endYear:Int," +
          "jointPublicationCount:Long,weight:Double,firstYear:Int,lastYear:Int,coauthorEdgeId:String"
      )
    )
    assertEquals(byLabel("Researcher").rowCount, 17L)
    assertEquals(byLabel("Work").rowCount, 14L)
    assertEquals(byLabel("COAUTHORED_WITH").rowCount, table("graph/coauthor-edges").count())
    assertEquals(byLabel("AUTHORED").rowCount, exported("edges/authored").count())
    // AUTHORED is one edge per (researcher, canonical work): 28 AUTHORED rows, minus Alice's second
    // mention on conf/t/13, her second record of x7 (DBLP and OpenAlex), and Gina's second record of
    // x9 (conf/t/8 and W9): 25 edges.
    assertEquals(byLabel("AUTHORED").rowCount, 25L)
    assertEquals(byLabel("HAS_TOPIC").rowCount, 2L) // x9 (via conf/t/8) and x7; T999 is unknown
    // The hostile title is one CSV line.
    val works = Files
      .walk(JPath.of(exportRoot, byLabel("Work").path))
      .iterator()
      .asScala
      .filter(_.getFileName.toString.startsWith("part-"))
      .flatMap(p => Files.readAllLines(p).asScala.drop(1))
      .toVector
    assertEquals(works.size, 14)
    assert(works.exists(_.contains("Evil '%s' {{x}} Title of conf/t/7")), works.mkString("\n"))
  }

  test("operational evidence: stage DAGs per logical job, plans, and partition counts") {
    val dags =
      ujson.read(Files.readString(JPath.of(s"${outcome.runRoot}/${SparkGraphJob.StageDagFile}")))
    val jobs = dags("logicalJobs").obj
    (1 to 11).foreach { i =>
      val j = jobs(s"job$i")
      assert(j("sparkJobIds").arr.nonEmpty, s"job$i")
      val stages = j("sparkJobs").arr.flatMap(_("stages").arr)
      assert(stages.forall(s => s.obj.contains("parentIds") && s("name").str.nonEmpty), s"job$i")
    }
    val perJob = outcome.summary("sparkStatistics")("perLogicalJob").obj
    assert(perJob("job2")("shuffleWriteBytes").num > 0.0)
    Seq(
      "job2-coauthor-edges",
      "job4-components",
      "job6-community-membership",
      "job11-export-researcher-metrics"
    )
      .foreach { p =>
        val text = Files.readString(JPath.of(s"${outcome.runRoot}/${SparkGraphJob.PlanDir}/$p.txt"))
        assert(text.contains("Physical Plan"), p)
      }
    // Every non-empty export table has files; an empty partitioned table has none.
    assert(
      outcome
        .summary("export")("tables")
        .arr
        .forall(t => t("files").num >= 1.0 || t("rows").num == 0.0)
    )
  }

  // ---- Phase 11, work order 24 -----------------------------------------------------------------

  test("B03-1, B03b-2: a run that reaches the component cap writes its summary and no manifest") {
    val e = capped match
      case Left(n: SparkGraphJob.RunNotLoadable) => n
      case other                                 => fail(s"expected RunNotLoadable, got $other")
    val o = e.outcome
    assert(e.getMessage.contains("COMPONENTS_NOT_CONVERGED"), e.getMessage)
    assert(e.getMessage.contains("no load manifest was written"), e.getMessage)
    // The summary is on disk and says why the run is not loadable.
    val onDisk =
      ujson.read(Files.readString(JPath.of(o.runRoot, SparkGraphJob.SummaryFile)))
    assertEquals(onDisk("runId").str, o.runId)
    assertEquals(onDisk("invariantFailureCount"), o.summary("invariantFailureCount"))
    assert(onDisk("invariantFailureCount").num >= 1.0)
    assert(
      onDisk("invariantFailures").arr.exists(_("code").str == "COMPONENTS_NOT_CONVERGED"),
      ujson.write(onDisk("invariantFailures"))
    )
    assertEquals(onDisk("components")("converged").bool, false)
    assertEquals(onDisk("components")("iterations").num, 1.0)
    assertEquals(onDisk("load")("loadable").bool, false)
    assertEquals(onDisk("load")("manifests").arr.size, 0)
    // No load manifest of any target exists, while the write-once export tables stay.
    val manifestDir = JPath.of(o.runRoot, Export.ExportDir, ExportJob.ManifestDir)
    LoadTarget.all.foreach(t =>
      assert(
        !Files.exists(JPath.of(o.runRoot, Export.ExportDir, ExportJob.manifestPath(t))),
        t.wire
      )
    )
    assert(
      !Files.exists(manifestDir) || Files.list(manifestDir).iterator().asScala.isEmpty,
      manifestDir.toString
    )
    assert(Files.isDirectory(JPath.of(o.runRoot, Export.ExportDir, "parquet", "paths")))
    // Its checkpoint attempt directory is removed on the failure path too.
    val ck = onDisk("checkpoints")
    assert(ck("removed").bool, ujson.write(ck))
    assert(!Files.exists(JPath.of(java.net.URI.create(ck("attemptDir").str))), ck("attemptDir").str)
  }

  test("B03-12: the run removes its own checkpoint attempt directory and records it") {
    val ck = outcome.summary("checkpoints")
    assert(ck("removed").bool, ujson.write(ck))
    assertEquals(ck("error"), ujson.Null)
    val attempt = JPath.of(java.net.URI.create(ck("attemptDir").str))
    val runCkpt = JPath.of(spec.checkpointDir, outcome.runId)
    assertEquals(attempt.getParent, runCkpt)
    assert(!Files.exists(attempt), attempt.toString)
    // Write-once outputs are untouched: the run directory still has every table and the summary.
    assert(Files.exists(JPath.of(outcome.runRoot, SparkGraphJob.SummaryFile)))
    assert(Files.isDirectory(JPath.of(outcome.runRoot, "graph", "components")))
  }

  test(
    "B03b-3: job 10 has no unpartitioned window, and WORK and TOPIC pick the window form's rows"
  ) {
    import org.apache.spark.sql.execution.window.WindowExec
    import org.apache.spark.sql.expressions.Window
    val ctx = RunContext(
      outcome.runId,
      "fixture",
      outcome.summary("recordPolicyVersion").str,
      RunSpec.expanded(spec)
    )
    val (paths, hops) = Export.paths(table("paths/path-results"), table("paths/path-hops"), ctx)
    val built         = SemanticSummaries.build(
      SemanticSummaries.Inputs(
        table("metrics/researcher-metrics"),
        table("canonical/researchers"),
        table("canonical/works"),
        table("canonical/authored"),
        table("canonical/publication-teams"),
        table("communities/communities"),
        paths,
        hops,
        table("canonical/venues"),
        table("canonical/topics"),
        table("canonical/work-topics")
      ),
      spec.summaries,
      ctx
    )
    val windows = built.queryExecution.sparkPlan.collect { case w: WindowExec => w }
    assert(windows.nonEmpty) // the per-window rankings stay
    assert(windows.forall(_.partitionSpec.nonEmpty), windows.mkString("\n"))
    // The written WORK and TOPIC selections equal the replaced row_number form over the same rows.
    def reference(df: DataFrame, k: Int, order: Seq[org.apache.spark.sql.Column], id: String) =
      df.withColumn("__rank", F.row_number().over(Window.orderBy(order*)))
        .filter(F.col("__rank") <= k)
        .select(id)
        .collect()
        .map(_.getString(0))
        .toSet
    val workRef = reference(
      table("canonical/publication-teams")
        .select("workId", "teamSize")
        .join(table("canonical/works").select("workId", "year"), Seq("workId")),
      spec.summaries.workLimit,
      SemanticSummaries.WorkOrder,
      "workId"
    )
    val topicStats = table("canonical/work-topics")
      .select("workId", "topicId")
      .distinct()
      .groupBy("topicId")
      .agg(F.count_distinct(F.col("workId")).as("linkedWorks"))
      .join(table("canonical/topics").select("topicId"), Seq("topicId"))
    val topicRef =
      reference(topicStats, spec.summaries.topicLimit, SemanticSummaries.TopicOrder, "topicId")
    def subjects(kind: String): Set[String] =
      table("semantic/summaries")
        .filter(F.col("summaryKind") === kind)
        .select(F.col("subjectIds").getItem(0))
        .collect()
        .map(_.getString(0))
        .toSet
    assertEquals(subjects("WORK"), workRef)
    assertEquals(subjects("TOPIC"), topicRef)
    assertEquals(workRef.size, 3)
  }
