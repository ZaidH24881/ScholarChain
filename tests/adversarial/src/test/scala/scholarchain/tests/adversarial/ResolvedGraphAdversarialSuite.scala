package scholarchain.tests.adversarial

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path as JPath}
import org.apache.spark.sql.{DataFrame, Row, functions as F}
import scholarchain.core.*
import scholarchain.hadoop.normalize.{AuthorInput, RecordBuilders}
import scholarchain.hadoop.teams.TeamExpansion
import scholarchain.spark.*
import scholarchain.tests.adversarial.Adv.{RunIdV, settings, tempDir}

/**
 * Phase 11 work order 01, categories 3, 6, 7, 8, and 9 across module boundaries: works and mentions
 * built by the production Hadoop `RecordBuilders`, author-paper rows and mention pairs from the
 * production J06 `TeamExpansion`, and entity-resolution decisions, all written as core JSON Lines
 * and read back by the Spark `InputTables`, then resolved and analysed by the production Spark jobs
 * 1 to 5 and 8 (`CanonicalBuilder`, `CoauthorGraph`, `CollaborationMetrics`, `ComponentAnalysis`,
 * `PathAnalysis`, `Coreness`).
 *
 * {{{
 *   work                 source records                 authors (mentions)
 *   doi:10.5555/g.1 2010 Crossref                       Ann, Bob
 *   doi:10.5555/g.2 2011 Crossref                       Ann, Bob, Cy
 *   doi:10.5555/g.3 2012 Crossref                       Bob, Ann              (reordered)
 *   doi:10.5555/g.dup    DBLP conf/g/d1 (2013, alpha)   Dee, Eli              (one DOI on two DBLP keys,
 *                        DBLP conf/g/d2 (2014, beta)    Fay                    conflicting title and year)
 *   doi:10.5555/g.solo   Crossref 2015                  Gus                   (solo, disconnected)
 *   doi:10.5555/g.4 2016 Crossref                       Hal, Ida              (separate component)
 * }}}
 *
 * Researcher decisions: Ann's three mentions and Bob's three mentions are chained by ACCEPTED
 * decisions; Hal-Ann is UNRESOLVED; Ida-Eli is a CONFLICT; Dee-Fay and Fay-Gus are ACCEPTED while
 * Dee-Gus is REJECTED (a cluster that contains a rejected pair); Ann-<unknown mention> is ACCEPTED
 * (unknown subject); Bob-Bob is a self pair. One mention pair names an unknown mention.
 */
class ResolvedGraphAdversarialSuite extends AdvSparkSuite:

  private val st = settings()
  private val b  = RecordBuilders(st)

  private def work(
      source: SourceType,
      rec: String,
      doi: String,
      title: String,
      year: Int,
      names: String*
  ): WorkRecord =
    b.work(
      source,
      rec,
      title,
      Some(year),
      None,
      Some(doi),
      None,
      names.toVector.map(n => AuthorInput(n, b.normalizedName(n), Vector.empty, Vector.empty)),
      None
    ).fold(f => throw new IllegalStateException(f.toString), identity)

  private def cr(doi: String, year: Int, names: String*): WorkRecord =
    work(SourceType.Crossref, doi, doi, s"Title of $doi", year, names*)

  private val w1 = cr("10.5555/g.1", 2010, "Ann Lee", "Bob Ray")
  private val w2 = cr("10.5555/g.2", 2011, "Ann Lee", "Bob Ray", "Cy Fox")
  private val w3 = cr("10.5555/g.3", 2012, "Bob Ray", "Ann Lee")
  private val d1 =
    work(SourceType.Dblp, "conf/g/d1", "10.5555/g.dup", "Dup alpha", 2013, "Dee Moe", "Eli Poe")
  private val d2   = work(SourceType.Dblp, "conf/g/d2", "10.5555/g.dup", "Dup beta", 2014, "Fay Wu")
  private val solo = cr("10.5555/g.solo", 2015, "Gus Solo")
  private val w4   = cr("10.5555/g.4", 2016, "Hal One", "Ida Two")
  private val all  = Vector(w1, w2, w3, d1, d2, solo, w4)

  private val ann            = Vector(w1.authors(0), w2.authors(0), w3.authors(1)).map(_.mentionId)
  private val bob            = Vector(w1.authors(1), w2.authors(1), w3.authors(0)).map(_.mentionId)
  private val cy             = w2.authors(2).mentionId
  private val dee            = d1.authors(0).mentionId
  private val eli            = d1.authors(1).mentionId
  private val fay            = d2.authors(0).mentionId
  private val gus            = solo.authors(0).mentionId
  private val hal            = w4.authors(0).mentionId
  private val ida            = w4.authors(1).mentionId
  private val unknownMention = AuthorMentionId.derive(SourceType.Dblp, "conf/g/unknown", 0)

  private def decision(s: String, t: String, outcome: MatchOutcome, conf: Double): MatchDecision =
    MatchDecision(
      RecordKind.MatchDecision.current,
      s,
      t,
      Map("policy.score" -> conf),
      Vector.empty,
      None,
      None,
      outcome,
      conf,
      Vector("MATCH_PATH_PROBABILISTIC"),
      "2026-11-20T00:00:00Z",
      Provenance(
        SourceType.ScholarChain,
        st.snapshotTag,
        "mc:" + StableHash.idHash("adv-resolved-graph", s, t),
        RunIdV,
        Some("er-v3"),
        None,
        RecordKind.MatchDecision.current
      )
    )

  import MatchOutcome.*
  private val researcherDecisions = Vector(
    decision(ann(0), ann(1), Accepted, 0.97),
    decision(ann(1), ann(2), Accepted, 0.95),
    decision(bob(0), bob(1), Accepted, 0.96),
    decision(bob(1), bob(2), Accepted, 0.94),
    decision(hal, ann(0), Unresolved, 0.0),
    decision(ida, eli, Conflict, 0.0),
    decision(dee, fay, Accepted, 0.99),
    decision(fay, gus, Accepted, 0.99),
    decision(dee, gus, Rejected, 0.98),
    decision(ann(0), unknownMention, Accepted, 0.99),
    decision(bob(0), bob(0), Accepted, 1.0)
  )
  private val workDecisions = Vector(decision(w1.workId, w2.workId, Rejected, 0.99))

  private def writeLines(dir: JPath, lines: Seq[String]): Unit =
    Files.createDirectories(dir)
    Files.writeString(
      dir.resolve("part-00000"),
      lines.map(_ + "\n").mkString,
      StandardCharsets.UTF_8
    )

  private lazy val inputs: InputTables =
    val root   = tempDir("resolved-graph")
    val hadoop = root.resolve("hadoop")
    val exp    = hadoop.resolve(InputTables.ExportDir)
    val pairs  = all.flatMap(w => TeamExpansion.pairs(w, st))
    val ghost  = pairs.head.copy(mentionB = unknownMention)
    writeLines(exp.resolve("author-mentions"), all.flatMap(_.authors).map(Json.encode(_)))
    writeLines(
      exp.resolve("author-papers"),
      all.flatMap(w => TeamExpansion.authorPapers(w, st)).map(Json.encode(_))
    )
    writeLines(exp.resolve("mention-pair-candidates"), (pairs :+ ghost).map(Json.encode(_)))
    writeLines(exp.resolve("works"), all.map(Json.encode(_)))
    Seq("venues", "institutions", "topics", "work-topic-links").foreach(t =>
      writeLines(exp.resolve(t), Nil)
    )
    val decisions = root.resolve("decisions")
    writeLines(decisions.resolve("researcher-decisions"), researcherDecisions.map(Json.encode(_)))
    writeLines(decisions.resolve("work-decisions"), workDecisions.map(Json.encode(_)))
    InputTables.read(spark, hadoop.toString, decisions.toString)

  private val spec = RunSpec(
    specVersion = RunSpec.SpecVersion,
    jobName = "scholarchain-adversarial-graph",
    nonce = "adv-1",
    hadoopRunRoot = "unused-hadoop-root",
    decisionRoot = "unused-decision-root",
    outputRoot = "unused-output-root",
    checkpointDir = "unused-checkpoint-dir",
    graphPolicyVersion = "graph-v1",
    windows = Vector(
      WindowSpec("all-years", 1900, 2100),
      WindowSpec("w2010-2012", 2010, 2012),
      WindowSpec("w2013", 2013, 2013)
    ),
    shufflePartitions = 2,
    outputPartitions = 1,
    adaptiveExecution = false,
    clusterMaxIterations = 30,
    componentMaxIterations = 30,
    checkpointInterval = 2,
    representativeWorkIdCap = 3,
    maximumTeamWorkIdCap = 5,
    validationSampleSize = 10,
    violationPolicy = "ISOLATE",
    overwrite = false,
    paths = PathSpec(4, 100L, "all-years", Vector.empty, 0, 0, 0, 7L, 10, 3, 1, 10),
    communities = CommunitySpec(20, 0.0, 7L),
    corenessMaxIterations = 20,
    listenerDrainTimeoutMs = 1000,
    temporal = TemporalSpec("all-years", 2016, 2016),
    summaries = SummarySpec(Vector("all-years"), 10, 5, 5, 3, 5, 2, 60, 40, 2000)
  )

  private lazy val ctx = RunContext(
    RunIdV,
    st.snapshotTag,
    SparkGraphVersions.recordPolicyVersion(spec.graphPolicyVersion, "er-v3"),
    RunSpec.expanded(spec)
  )

  private lazy val canonical: CanonicalBuilder.Output = CanonicalBuilder.build(inputs, ctx)
  private lazy val graph: CoauthorGraph.Output        =
    CoauthorGraph.build(
      spark,
      inputs.mentionPairs,
      canonical.mentionResolution,
      canonical.workResolution,
      canonical.works,
      canonical.teams,
      ctx
    )
  private lazy val metrics: DataFrame =
    CollaborationMetrics.build(spark, canonical.authored, canonical.teams, graph.edges, ctx).cache()
  private lazy val components: ComponentAnalysis.Output =
    ComponentAnalysis.build(metrics, graph.edges, ctx)

  /** mention ID -> (researcher ID, status, cluster size, isolated). */
  private lazy val resolution: Map[String, (String, String, Long, Boolean)] =
    canonical.mentionResolution
      .collect()
      .map(r =>
        r.getAs[String]("mentionId") -> (
          r.getAs[String]("researcherId"),
          r.getAs[String]("status"),
          r.getAs[Long]("clusterSize"),
          r.getAs[Boolean]("isolated")
        )
      )
      .toMap

  private def rid(m: String): String                       = resolution(m)._1
  private lazy val A                                       = rid(ann(0))
  private lazy val B                                       = rid(bob(0))
  private lazy val C                                       = rid(cy)
  private lazy val D                                       = rid(dee)
  private lazy val E                                       = rid(eli)
  private lazy val Fy                                      = rid(fay)
  private lazy val G                                       = rid(gus)
  private lazy val H                                       = rid(hal)
  private lazy val I                                       = rid(ida)
  private def pair(x: String, y: String): (String, String) = if x < y then (x, y) else (y, x)

  test("fixture: Hadoop-built records round-trip through the Spark input schemas") {
    assertEquals(inputs.works.count(), 7L)
    assertEquals(inputs.mentions.count(), 13L) // 2 + 3 + 2 + 2 + 1 + 1 + 2
    assertEquals(inputs.authorPapers.count(), 13L)
    assertEquals(
      inputs.mentionPairs.count(),
      8L
    ) // 1 + 3 + 1 + 1 + 0 + 0 + 1 Hadoop pairs, plus the ghost
    assertEquals(inputs.researcherDecisions.count(), researcherDecisions.size.toLong)
  }

  // ---- 6. unresolved and conflicting endpoints ---------------------------------------------------------

  test(
    "6. only ACCEPTED decisions merge; UNRESOLVED and CONFLICT endpoints stay separate researchers"
  ) {
    assert(canonical.researcherConverged)
    assertEquals(ann.map(rid).distinct, Vector(A))
    assertEquals(bob.map(rid).distinct, Vector(B))
    assertEquals(Set(A, B, C, D, E, Fy, G, H, I).size, 9)
    assertEquals(canonical.researchers.count(), 9L)
    assertEquals(resolution(ann(0))._2, "MERGED")
    assertEquals(resolution(ann(0))._3, 3L)
    assertEquals(resolution(hal)._2, "UNRESOLVED")
    assertEquals(resolution(ida)._2, "CONFLICT")
    assertEquals(resolution(eli)._2, "CONFLICT")
    assertEquals(resolution(cy)._2, "NEVER_COMPARED")
  }

  test(
    "6. a cluster joined by ACCEPTED links that contains a REJECTED pair is isolated and recorded, not merged"
  ) {
    Seq(dee, fay, gus).foreach { m =>
      val (_, status, size, isolated) = resolution(m)
      assertEquals((status, size, isolated), ("ISOLATED_BY_VIOLATION", 1L, true), m)
    }
    assertEquals(Set(D, Fy, G).size, 3)
    val v = rowsOf(
      canonical.violations.filter(F.col("entityType") === "AUTHOR_MENTION"),
      "violationType",
      "relatedIdA",
      "relatedIdB",
      "decision",
      "resolution"
    )
    assertEquals(
      v,
      Vector(
        Vector("CLUSTER_CONTAINS_REJECTED_PAIR", dee, gus, "REJECTED", "ISOLATED"),
        Vector("DECISION_SELF_PAIR", bob(0), bob(0), "ACCEPTED", "EXCLUDED"),
        Vector("DECISION_UNKNOWN_SUBJECT", ann(0), unknownMention, "ACCEPTED", "EXCLUDED")
      ).sortBy(_.mkString("\u0000"))
    )
  }

  test("6. a mention pair naming an unknown mention is excluded from the graph and recorded") {
    val s = graph.stats.collect().head
    assertEquals(
      (
        s.getAs[Long]("mentionPairRows"),
        s.getAs[Long]("unknownMentionPairs"),
        s.getAs[Long]("unknownWorkPairs")
      ),
      (8L, 1L, 0L)
    )
    assertEquals(
      (s.getAs[Long]("selfPairsDropped"), s.getAs[Long]("mappedNonSelfPairRows")),
      (0L, 7L)
    )
    assertEquals(
      rowsOf(graph.violations, "violationType", "relatedIdB", "resolution"),
      Vector(Vector("PAIR_UNKNOWN_MENTION", unknownMention, "EXCLUDED"))
    )
    val endpoints =
      graph.edges.select("researcherA").union(graph.edges.select("researcherB")).distinct()
    assertEquals(endpoints.filter(F.col("researcherA").isNull).count(), 0L)
  }

  // ---- 3. duplicate and conflicting DOI records ----------------------------------------------------------

  test(
    "3. one DOI on two DBLP keys with conflicting titles and years is one canonical work with its conflict flagged"
  ) {
    val dup = canonical.works.filter(F.col("workId") === "doi:10.5555/g.dup").collect()
    assertEquals(dup.length, 1)
    val w = dup.head
    assertEquals(w.getAs[Int]("sourceRecordCount"), 2)
    assertEquals(w.getAs[Int]("year"), 2013) // the earliest year of its source records
    assert(w.getAs[Boolean]("yearConflict"))
    assertEquals(w.getAs[String]("title"), "Dup alpha") // representative: smallest (source, record)
    assertEquals(canonical.works.count(), 6L)
    // The rejected work decision never merges two works.
    assertEquals(
      rowsOf(
        canonical.workResolution.filter(F.col("workId").isin(w1.workId, w2.workId)),
        "workId",
        "canonicalWorkId"
      ),
      Vector(Vector(w1.workId, w1.workId), Vector(w2.workId, w2.workId))
    )
  }

  test(
    "3. the merged DOI work's team spans both records, and the cross-record pairs are marked TEAM_EXPANSION"
  ) {
    assertEquals(
      rowsOf(
        canonical.teams.filter(F.col("workId") === "doi:10.5555/g.dup"),
        "teamSize",
        "researcherIds"
      ),
      Vector(Vector("3", Seq(D, E, Fy).sorted.mkString("[", ",", "]")))
    )
    val pw = graph.pairWorks
      .filter(F.col("workId") === "doi:10.5555/g.dup")
      .collect()
      .map(r =>
        (r.getAs[String]("researcherA"), r.getAs[String]("researcherB")) -> r
          .getAs[String]("pairSource")
      )
      .toMap
    assertEquals(
      pw,
      Map(
        pair(D, E)  -> CoauthorGraph.MentionPair,
        pair(D, Fy) -> CoauthorGraph.TeamExpansion,
        pair(E, Fy) -> CoauthorGraph.TeamExpansion
      )
    )
    assertEquals(graph.pairWorks.count(), 9L)
  }

  // ---- 8. distinct degree, weights, and the W = T invariant ------------------------------------------------

  private def metricRows(window: String): Map[String, Row] =
    metrics
      .filter(F.col("windowName") === window)
      .collect()
      .map(r => r.getAs[String]("researcherId") -> r)
      .toMap

  test(
    "8. distinct degree counts coauthors once however many works they share; weight counts the works"
  ) {
    val e = graph.edges
      .filter(F.col("windowName") === "all-years")
      .collect()
      .map(r =>
        (r.getAs[String]("researcherA"), r.getAs[String]("researcherB")) -> (
          r.getAs[Long]("jointPublicationCount"),
          r.getAs[Double]("weight"),
          r.getAs[scala.collection.Seq[String]]("representativeWorkIds").toVector
        )
      )
      .toMap
    assertEquals(e.size, 7)
    assertEquals(e(pair(A, B)), (3L, 3.0, Vector(w3.workId, w2.workId, w1.workId)))
    assertEquals(e(pair(A, C))._1, 1L)
    assertEquals(e(pair(H, I))._1, 1L)
    val m = metricRows("all-years")
    assertEquals(m.size, 9)
    def measures(r: String) =
      val x = m(r)
      (
        x.getAs[Long]("publicationCount"),
        x.getAs[Long]("distinctCoauthorCount"),
        x.getAs[Long]("totalCoauthorOccurrences"),
        x.getAs[Double]("weightedDegree"),
        x.getAs[Long]("maximumCoauthorsOnOnePaper")
      )
    // Ann: works g.1 (team 2), g.2 (3), g.3 (2): P 3, T = 1 + 2 + 1 = 4, C = |{Bob, Cy}| = 2, W = 3 + 1.
    assertEquals(measures(A), (3L, 2L, 4L, 4.0, 2L))
    assertEquals(measures(B), (3L, 2L, 4L, 4.0, 2L))
    assertEquals(measures(C), (1L, 2L, 2L, 2.0, 2L))
    assertEquals(measures(D), (1L, 2L, 2L, 2.0, 2L))
    assertEquals(measures(Fy), (1L, 2L, 2L, 2.0, 2L))
    assertEquals(measures(G), (1L, 0L, 0L, 0.0, 0L))
    assertEquals(measures(H), (1L, 1L, 1L, 1.0, 1L))
    assertEqualsDouble(m(A).getAs[Double]("averageCoauthorsPerPaper"), 4.0 / 3.0, 1e-12)
    assertEquals(
      m(A).getAs[scala.collection.Seq[String]]("maximumTeamWorkIds").toVector,
      Vector(w2.workId)
    )
    assertEquals(m(G).getAs[Long]("soloPublicationCount"), 1L)
    // The job's invariant W_r = T_r holds for every row in every window.
    assertEquals(
      metrics
        .filter(F.col("weightedDegree") =!= F.col("totalCoauthorOccurrences").cast("double"))
        .count(),
      0L
    )
  }

  test("8. windows: inclusive bounds, the merged work's earliest year, and the yearly snapshot") {
    val counts = graph.edges
      .groupBy("windowName")
      .count()
      .collect()
      .map(r => r.getString(0) -> r.getLong(1))
      .toMap
    assertEquals(
      counts,
      Map("all-years" -> 7L, "w2010-2012" -> 3L, "w2013" -> 3L, "year-2016" -> 1L)
    )
    assertEquals(metricRows("w2013").keySet, Set(D, E, Fy))
    assertEquals(metricRows("year-2016").keySet, Set(H, I))
  }

  // ---- 7. disconnected graph: components, k-core, and paths ---------------------------------------------

  test("7. components of the disconnected graph: four components, one singleton, exact summary") {
    assert(components.converged)
    val sizes = components.components
      .filter(F.col("windowName") === "all-years")
      .collect()
      .map(r =>
        r.getAs[String]("researcherId") -> (
          r.getAs[String]("componentId"),
          r.getAs[Long]("componentSize")
        )
      )
      .toMap
    def comp(ids: String*) = ComponentAnalysis.ComponentPrefix + ids.min
    Seq(A, B, C).foreach(r => assertEquals(sizes(r), (comp(A, B, C), 3L)))
    Seq(D, E, Fy).foreach(r => assertEquals(sizes(r), (comp(D, E, Fy), 3L)))
    Seq(H, I).foreach(r => assertEquals(sizes(r), (comp(H, I), 2L)))
    assertEquals(sizes(G), (comp(G), 1L))
    val s = components.summary.filter(F.col("windowName") === "all-years").collect().head
    assertEquals(
      (
        s.getAs[Long]("components"),
        s.getAs[Long]("researchers"),
        s.getAs[Long]("largestComponentSize"),
        s.getAs[Long]("singletons")
      ),
      (4L, 9L, 3L, 1L)
    )
    assertEqualsDouble(s.getAs[Double]("largestComponentFraction"), 1.0 / 3.0, 1e-12)
  }

  test("8. k-core of the resolved graph: both triangles 2, the pair 1, the solo author 0") {
    val r = Coreness.run(
      spark,
      metrics.select(F.col("windowName").as("grp"), F.col("researcherId").as("id")),
      graph.edges.select(
        F.col("windowName").as("grp"),
        F.col("researcherA").as("src"),
        F.col("researcherB").as("dst")
      ),
      spec.corenessMaxIterations
    )
    assert(r.converged)
    val got = r.coreness
      .filter(F.col("grp") === "all-years")
      .collect()
      .map(x => x.getAs[String]("id") -> x.getAs[Int]("coreness"))
      .toMap
    assertEquals(got, Map(A -> 2, B -> 2, C -> 2, D -> 2, E -> 2, Fy -> 2, H -> 1, I -> 1, G -> 0))
  }

  test(
    "8. shortest paths on the resolved graph cite the supporting edge and work; other components are exact"
  ) {
    val vertices = components.components.select("windowName", "researcherId", "componentId")
    val edges    = graph.edges.select(
      F.col("windowName"),
      F.col("researcherA"),
      F.col("researcherB"),
      F.col("edgeId"),
      F.col("jointPublicationCount"),
      F.col("representativeWorkIds"),
      F.col("weight"),
      F.col("provenance.sourceRecordId").as("pairWorkPointer")
    )
    val schema = new org.apache.spark.sql.types.StructType()
      .add("pairId", "string")
      .add("selectionReason", "string")
      .add("sourceResearcherId", "string")
      .add("targetResearcherId", "string")
    val ps = df(
      schema,
      Seq(
        Seq("p-ac", "CONFIGURED", A, C),
        Seq("p-ah", "CONFIGURED", A, H),
        Seq("p-gg", "CONFIGURED", G, G),
        Seq("p-ax", "CONFIGURED", A, "sc:r:v1:unknown")
      )
    )
    val windows = df(
      new org.apache.spark.sql.types.StructType().add("windowName", "string"),
      Seq(Seq("all-years"))
    )
    val r = PathAnalysis.shortestPaths(windows, vertices, edges, ps, 4, 100L, 1)
    assertEquals(
      rowsOf(r.results, "pairId", "status", "pathLength"),
      Vector(
        Vector("p-ac", PathAnalysis.Found, "1"),
        Vector("p-ah", PathAnalysis.DifferentComponent, "null"),
        Vector("p-ax", PathAnalysis.EndpointNotInWindow, "null"),
        Vector("p-gg", PathAnalysis.Found, "0")
      )
    )
    val (a, c) = pair(A, C)
    assertEquals(
      rowsOf(
        r.hops,
        "pairId",
        "hopIndex",
        "jointPublicationCount",
        "representativeWorkIds",
        "pairWorkPointer"
      ),
      Vector(
        Vector(
          "p-ac",
          "1",
          "1",
          s"[${w2.workId}]",
          s"coauthor-pair-works/researcherA=$a/researcherB=$c"
        )
      )
    )
  }
