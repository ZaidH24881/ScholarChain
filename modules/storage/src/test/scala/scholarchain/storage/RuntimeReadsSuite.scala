package scholarchain.storage

import java.nio.charset.StandardCharsets
import scholarchain.core.*
import scholarchain.storage.fake.{InMemoryExportFiles, InMemoryKeyValueStore, InMemoryObjectStore}
import scholarchain.storage.local.LocalNeptuneGraph
import Fixtures.*

/** The typed runtime reads of the Graph-RAG stages and their configured bounds (work order 02). */
class RuntimeReadsSuite extends munit.FunSuite:
  private val R4    = "openalex:A4"
  private val Old   = YearWindow(2000, 2009)
  private val OldNm = "2000-2009"

  private val Edge13    = right(CoauthorEdgeId.derive(R1, R3, Window, Policy))
  private val Edge34    = right(CoauthorEdgeId.derive(R3, R4, Window, Policy))
  private val Edge13Rec =
    EdgeRec.copy(
      edgeId = Edge13,
      researcherB = R3,
      provenance = prov("coauthor-edge-v1", "pairs/13")
    )
  private val MetricsOld =
    MetricsRec.copy(
      window = Old,
      publicationCount = 1,
      provenance = prov("researcher-metrics-v1", "metrics/old")
    )
  private val Community3 = CommunityMembership(
    "community-membership-v1",
    R3,
    Window,
    CommunityId.prefix + R3,
    1,
    prov("community-membership-v1", s"m/$R3")
  )
  private val CommunityRec3 = CommunityRec.copy(
    communityId = CommunityId.prefix + R3,
    communitySize = 1,
    internalEdges = 0,
    internalWeight = 0.0,
    degreeSum = 1,
    weightedDegreeSum = 1.0,
    provenance = prov("community-v1", "communities/3")
  )

  private val settings = RuntimeReadSettings(
    maxPathResults = 2,
    maxQueryPages = 3,
    maxWindowsPerResearcher = 2,
    maxLookupsPerCall = 4,
    maxRankResults = 3
  )

  private val edges =
    table(RecordKind.CoauthorEdge, "coauthor-edges", "edgeId", None, Vector(EdgeRec, Edge13Rec))
  private val metrics = table(
    RecordKind.ResearcherMetrics,
    "researcher-metrics",
    "researcherId",
    Some("windowKey"),
    Vector(MetricsRec, MetricsOld)
  )
  private val tables = Vector(
    edges,
    metrics,
    components(component(R1, 2)),
    table(
      RecordKind.Community,
      "communities",
      "communityId",
      Some("windowKey"),
      Vector(CommunityRec, CommunityRec3)
    ),
    memberships(membership(R1), membership(R2), Community3),
    table(
      RecordKind.ResearcherBridge,
      "researcher-bridges",
      "researcherId",
      Some("windowKey"),
      Vector(BridgeRec)
    ),
    table(RecordKind.PathResult, "path-results", "pathResultId", None, Vector(PathRec)),
    table(RecordKind.PathHop, "path-hops", "pathResultId", Some("hopIndex"), Vector(HopRec))
  )

  /** Export files: the metrics table spans two window partitions; every other table one. */
  private def files: Map[String, String] =
    val metricFiles = Map(
      s"${metrics.dir}/windowName=$WindowNm/part-00000-c000.json" -> (Json.encode(
        MetricsRec
      ) + "\n"),
      s"${metrics.dir}/windowName=$OldNm/part-00000-c000.json" -> (Json.encode(MetricsOld) + "\n")
    )
    tables.filterNot(_ eq metrics).flatMap(_.files).toMap ++ metricFiles

  // the run of the DynamoDB manifest; the graph is loaded under the same run (ruling 3: one run)
  private val Run = RunId.derive(runManifest)

  private def graphCsv(run: String) = Vector(
    s"staged-$run/n/part-0.csv" ->
      s"""|:ID,:LABEL,name:String,normalizedName:String,mentionCount:Int,runId:String
          |$R1,Researcher,Ada,ada,3,$run
          |$R2,Researcher,Grace,grace,3,$run
          |$R3,Researcher,Alan,alan,3,$run
          |$R4,Researcher,Barbara,barbara,3,$run
          |""".stripMargin,
    s"staged-$run/e/part-0.csv" ->
      (Vector(
        ":ID,:START_ID,:END_ID,:TYPE,window:String,startYear:Int,endYear:Int,jointPublicationCount:Long,weight:Double,firstYear:Int,lastYear:Int,coauthorEdgeId:String,runId:String",
        s"ge:12,$R1,$R2,COAUTHORED_WITH,$WindowNm,2015,2026,2,1.5,2016,2020,$Edge12,$run",
        s"ge:13,$R1,$R3,COAUTHORED_WITH,$WindowNm,2015,2026,2,1.0,2016,2020,$Edge13,$run",
        s"ge:34,$R3,$R4,COAUTHORED_WITH,$WindowNm,2015,2026,1,0.5,2017,2017,$Edge34,$run"
      ) :+ "").mkString("\n")
  )

  /** A graph port that runs `hook` once, before the next query (to move a pointer mid-call). */
  private final class HookedGraph(inner: OpenCypherPort) extends OpenCypherPort:
    var hook: Option[() => Unit]    = None
    var count                       = 0
    def execute(query: CypherQuery) =
      count += 1
      val h = hook
      hook = None
      h.foreach(_())
      inner.execute(query)

  private final class Env(graphRun: String = Run):
    val time      = FakeTime(0)
    val r         = retrier(time)
    val store     = Fixtures.store(tables*)
    val ptrs      = pointers(store, time)
    private val m = manifest(tables.map(entry(_)))
      .copy(windows = Vector(NamedYearWindow(WindowNm, Window), NamedYearWindow(OldNm, Old)))
    private val loaded = DynamoDbManifestLoader(
      store,
      ArtifactRegistry(store, names, r),
      ptrs,
      names,
      dynamo(),
      r,
      time
    ).load(m, InMemoryExportFiles(files)).fold(e => fail(e.message), identity)
    assert(loaded.pointer.isInstanceOf[PointerOutcome.Advanced], loaded.toString)
    // the graph: its pointer and COMPLETE load state are written directly, as only a test may
    private val objects = InMemoryObjectStore(Set("graph-b"))
    val graph           = LocalNeptuneGraph(objects, 10, 1000, () => 0L)

    /** Load the graph under `run` and point the `neptune` pointer at it (COMPLETE). */
    def graphAt(run: String, revision: Long): Unit =
      graphCsv(run).foreach((k, v) =>
        assert(
          objects.putIfAbsent("graph-b", k, v.getBytes(StandardCharsets.UTF_8), Map.empty).isRight
        )
      )
      Vector("n/", "e/").foreach(p =>
        assert(graph.loadSource(s"s3://graph-b/staged-$run/$p").isRight)
      )
      val a = ActiveRun(
        RunTarget.Neptune,
        run,
        "lm:graph",
        StableHash.contentHash("g"),
        revision,
        PointerMove.Advance,
        "2026-11-18T00:00:00Z",
        None,
        None
      )
      assert(store.put(physical("artifact-registry"), ptrs.toItem(a, ptrs.Active), None).isRight)
      putState(
        store,
        ptrs,
        completeState(RunTarget.Neptune, run, "lm:graph").copy(revision = revision)
      )

    graphAt(graphRun, 1L)
    val reader    = AnalyticsReader(store, names, ptrs, r, settings.maxQueryPages)
    val analytics = AnalyticsReads(reader, settings, indexNames)
    val port      = HookedGraph(graph)
    val graphRead = GraphReader(port, CypherQueries(10, 4), ptrs, r)
    val collab    = CollaborationReads(graphRead, analytics, settings, graphLimit = 10)

  private def ok[A](e: Either[StorageError, A]): A         = e.fold(x => fail(x.message), identity)
  private def refused[A](e: Either[StorageError, A]): Unit =
    assert(e.left.exists(_.isInstanceOf[StorageError.Invalid]), e.toString)

  test("metrics per window with version and run; temporal comparison; rows across windows") {
    val env = Env()
    val m   = ok(env.analytics.metrics(R1, Window)).get
    assertEquals(m, MetricsRec)
    assertEquals(
      (m.schemaVersion, m.provenance.policyVersion, m.provenance.runId),
      ("researcher-metrics-v1", Some(Policy), RunA)
    )
    assertEquals(ok(env.analytics.metrics(R2, Window)), None)
    assertEquals(
      ok(env.analytics.compareWindows(R1, Old, Window)),
      TemporalComparison(R1, Old, Window, Some(MetricsOld), Some(MetricsRec))
    )
    // windowKey order: 2000-2009 before 2015-2026; bounded by max-windows-per-researcher
    assertEquals(ok(env.analytics.metricsAcrossWindows(R1, 2)), Vector(MetricsOld, MetricsRec))
    assertEquals(ok(env.analytics.metricsAcrossWindows(R1, 1)), Vector(MetricsOld))
    refused(env.analytics.metricsAcrossWindows(R1, 3))
    refused(env.analytics.metricsAcrossWindows(R1, 0))
  }

  test("community, component, bridge, coauthor edge, and precomputed path records") {
    val env = Env()
    assertEquals(ok(env.analytics.membership(R1, Window)), Some(membership(R1)))
    assertEquals(ok(env.analytics.community(CommunityId.prefix + R1, Window)), Some(CommunityRec))
    assertEquals(
      ok(env.analytics.component(ComponentId.prefix + R1, Window)).map(_.componentSize),
      Some(2L)
    )
    assertEquals(ok(env.analytics.bridge(R1, Window)), Some(BridgeRec))
    assertEquals(
      ok(env.analytics.coauthorEdge(Edge12)).map(_.representativeWorkIds),
      Some(Vector(Work1))
    )
    assertEquals(
      ok(env.analytics.coauthorEdges(Vector(Edge12, Edge13, Edge34))).keySet,
      Set(Edge12, Edge13)
    )
    refused(env.analytics.coauthorEdges(Vector.tabulate(5)(i => s"$Edge12$i")))
    assertEquals(ok(env.analytics.pathResult(PathId)), Some(PathRec))
    assertEquals(ok(env.analytics.pathHops(PathId, 4)), Vector(HopRec))
    refused(env.analytics.pathHops(PathId, 5))
    assertEquals(
      ok(env.collab.componentOf(R1, Window)).map(_._2.map(_.componentSize)),
      Some(Some(2L))
    )
    assertEquals(ok(env.collab.componentOf(R4, Window)), None)
  }

  test("shortest paths carry each hop's weight, years, and supporting publications; bounds hold") {
    val env   = Env()
    val paths = ok(env.collab.shortestPaths(R2, R3, Window, 2, 2))
    assertEquals(paths.map(_.path.researcherIds), Vector(Vector(R2, R1, R3)))
    val p = paths.head
    assertEquals(
      p.path.hops.map(h => (h.weight, h.firstCollaborationYear, h.lastCollaborationYear)),
      Vector((1.5, 2016, 2020), (1.0, 2016, 2020))
    )
    assertEquals(p.hopEvidence, Vector(EdgeRec, Edge13Rec))
    assertEquals(p.hopEvidence.map(_.representativeWorkIds), Vector(Vector(Work1), Vector(Work1)))
    // depth x limit evidence reads must fit max-lookups-per-call (4); limit fits max-path-results (2)
    refused(env.collab.shortestPaths(R2, R3, Window, 3, 2))
    refused(env.collab.shortestPaths(R2, R3, Window, 1, 3))
    assertEquals(ok(env.collab.shortestPaths(R2, R4, Window, 2, 2)), Vector.empty) // needs 3 hops
    // a hop without a coauthor-edge record fails the call: R3-R4 has none
    refused(env.collab.shortestPaths(R1, R4, Window, 2, 1))
  }

  test("direct coauthors with evidence; a link without an evidence record fails") {
    val env   = Env()
    val links = ok(env.collab.directCoauthors(R1, Window, 4))
    assertEquals(
      links.map(l => (l.link.researcherId, l.evidence.edgeId)),
      Vector(R2 -> Edge12, R3 -> Edge13)
    )
    refused(env.collab.directCoauthors(R1, Window, 5))
    refused(env.collab.directCoauthors(R3, Window, 4))
  }

  test("cross-community links and neighbouring communities, bounded by lookups") {
    val env  = Env()
    val view = ok(env.collab.crossCommunityLinks(R1, Window, 3))
    assertEquals(view.own.map(_.communityId), Some(CommunityId.prefix + R1))
    assertEquals(view.links.map(_.link.researcherId), Vector(R3))
    assertEquals((view.coauthorsExamined, view.complete), (2, true))
    refused(env.collab.crossCommunityLinks(R1, Window, 4))
    val (v3, ns) = ok(env.collab.neighbourCommunities(R3, Window, 1))
    assertEquals(v3.complete, false) // R3 has two coauthors; one was examined
    assertEquals(
      ns.map(n => (n.communityId, n.links.size, n.record)),
      Vector((CommunityId.prefix + R1, 1, Some(CommunityRec)))
    )
    refused(env.collab.neighbourCommunities(R3, Window, 2))
  }

  test("read settings are validated against their bounds") {
    assertEquals(RuntimeReadSettings.errors(settings, 10), Vector.empty)
    assertEquals(RuntimeReadSettings.errors(settings.copy(maxPathResults = 11), 10).size, 1)
    assertEquals(RuntimeReadSettings.errors(RuntimeReadSettings(0, 0, 0, 1, 101), 10).size, 5)
    assertEquals(
      RuntimeReadSettings.ConfigKeys.map(_._1),
      Vector(
        "maxPathResults",
        "maxQueryPages",
        "maxWindowsPerResearcher",
        "maxLookupsPerCall",
        "maxRankResults"
      )
    )
  }

  test("ruling 3 (B03-2): graph and DynamoDB serving different runs, no composed read mixes them") {
    val env      = Env(graphRun = RunB)
    val mismatch = (e: Either[StorageError, Any]) =>
      assert(
        e.left.exists(x =>
          x.isInstanceOf[StorageError.RunMismatch] && x.message.contains(
            s"neptune serves run $RunB"
          )
        ),
        e.toString
      )
    mismatch(env.collab.shortestPaths(R2, R3, Window, 2, 2))
    mismatch(env.collab.directCoauthors(R1, Window, 4))
    mismatch(env.collab.crossCommunityLinks(R1, Window, 3))
    mismatch(env.collab.neighbourCommunities(R3, Window, 1))
    mismatch(
      env.collab.neighbourhood(
        NeighbourhoodRequest(R1, Window, 1, Set(EdgeType.CoauthoredWith), 2, 10, 4)
      )
    )
    assertEquals(env.port.count, 0) // refused before any graph query
    // the single-store reads still serve their own COMPLETE run
    assertEquals(ok(env.analytics.metrics(R1, Window)), Some(MetricsRec))
    assertEquals(ok(env.collab.componentOf(R1, Window)).map(_._1), Some(MetricsRec))
    // the stores agree again once the graph serves the DynamoDB run
    env.graphAt(Run, 2L)
    assertEquals(
      ok(env.collab.directCoauthors(R1, Window, 4)).map(_.link.researcherId),
      Vector(R2, R3)
    )
  }

  test("ruling 3: a pointer or load state that moves during a composed read fails the call") {
    val env = Env()
    // between the graph query and the evidence reads, the graph moves to run B
    env.port.hook = Some(() => env.graphAt(RunB, 2L))
    val moved = env.collab.directCoauthors(R1, Window, 4)
    assert(moved.left.exists(_.isInstanceOf[StorageError.RunMismatch]), moved.toString)
    // a DynamoDB load of another run that begins mid-call: the call fails closed
    val env2 = Env()
    env2.port.hook =
      Some(() => assert(env2.ptrs.states.begin(RunTarget.DynamoDb, RunB, "lm:b", 1L).isRight))
    assertEquals(
      env2.collab.shortestPaths(R2, R3, Window, 2, 2),
      Left(StorageError.RunNotComplete("dynamodb", Some(Run), Some(RunB), Some("LOADING")))
    )
    // withAgreedRun hands the caller the readers pinned to the agreed run, and the run itself
    val env3  = Env()
    val calls =
      env3.collab.withAgreedRun((_, a, run) =>
        a.coauthorEdges(Vector(Edge12, Edge13)).map(_ -> run)
      )
    assertEquals(calls.map(_._2), Right(Run))
    assertEquals(calls.map(_._1.keySet), Right(Set(Edge12, Edge13)))
  }

  test("ruling 4: a graph whose load is in flight fails every graph read closed") {
    val env = Env()
    assert(env.ptrs.states.begin(RunTarget.Neptune, RunB, "lm:b", 1L).isRight)
    val closed =
      Left(StorageError.RunNotComplete("neptune", Some(Run), Some(RunB), Some("LOADING")))
    assertEquals(env.graphRead.researcher(R1), closed)
    assertEquals(env.collab.directCoauthors(R1, Window, 4), closed)
  }

  test("with no dynamodb pointer every analytics read fails closed") {
    val store = InMemoryKeyValueStore(runtimeSchemas)
    val reads = AnalyticsReads(
      AnalyticsReader(store, names, pointers(store, FakeTime(0)), retrier(FakeTime(0)), 3),
      settings,
      indexNames
    )
    assertEquals(reads.metrics(R1, Window), Left(StorageError.NoActiveRun("dynamodb")))
    assertEquals(reads.coauthorEdge(Edge12), Left(StorageError.NoActiveRun("dynamodb")))
  }
