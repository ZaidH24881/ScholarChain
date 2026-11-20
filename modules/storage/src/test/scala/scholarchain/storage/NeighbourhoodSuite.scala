package scholarchain.storage

import java.nio.charset.StandardCharsets
import scholarchain.core.*
import scholarchain.storage.fake.{InMemoryExportFiles, InMemoryNeighbourhoods, InMemoryObjectStore}
import scholarchain.storage.local.LocalNeptuneGraph
import Fixtures.*

/**
 * The bounded neighbourhood read (Phase 10, work order 05) on a small known graph:
 *
 * {{{
 *   R1 -1.5- R2      R1-R2 ge:12, R1-R3 ge:13, R2-R3 ge:23 (a triangle), R3-R4 ge:34,
 *    \      /        R4-R5 ge:45 (no evidence record), R1-R2 ge:12old (another window),
 *    1.0  0.8        R1-R6 ge:16 (R6 and the edge belong to another run)
 *      \  /          R1 authored Work1 (2020) and W2 (2016); R2 authored W2; R1 authored W4
 *       R3 -0.5- R4 -0.4- R5      (2010, outside the window)
 * }}}
 */
class NeighbourhoodSuite extends munit.FunSuite:
  private val R4  = "openalex:A4"
  private val R5  = "openalex:A5"
  private val R6  = "openalex:A6"
  private val W2  = "dblp:conf/x/W2"
  private val W4  = "dblp:conf/x/W4"
  private val Old = YearWindow(2000, 2009)

  private def ce(a: String, b: String, w: YearWindow = Window) =
    right(CoauthorEdgeId.derive(a, b, w, Policy))

  private def rec(a: String, b: String, jpc: Long, weight: Double) =
    EdgeRec.copy(
      edgeId = ce(a, b),
      researcherA = a,
      researcherB = b,
      jointPublicationCount = jpc,
      weight = weight,
      provenance = prov("coauthor-edge-v1", s"pairs/$a-$b")
    )

  private val records =
    Vector(EdgeRec, rec(R1, R3, 1, 1.0), rec(R2, R3, 1, 0.8), rec(R3, R4, 1, 0.5))

  private val settings = RuntimeReadSettings(
    maxPathResults = 2,
    maxQueryPages = 3,
    maxWindowsPerResearcher = 2,
    maxLookupsPerCall = 20,
    maxRankResults = 3
  )

  private val edges =
    table(RecordKind.CoauthorEdge, "coauthor-edges", "edgeId", None, records)

  // the graph is loaded under the DynamoDB manifest's run (Phase 11, ruling 3: one agreed run)
  private val Run = RunId.derive(runManifest)

  private def coauthor(id: String, a: String, b: String, jpc: Int, w: String, run: String = Run) =
    s"$id,$a,$b,COAUTHORED_WITH,$WindowNm,2015,2026,$jpc,$w,2016,2020,${ce(a, b)},$run"

  private val graphCsv = Vector(
    "staged/n/part-0.csv" ->
      s"""|:ID,:LABEL,name:String,normalizedName:String,mentionCount:Int,runId:String
          |$R1,Researcher,Ada,ada,3,$Run
          |$R2,Researcher,Grace,grace,3,$Run
          |$R3,Researcher,Alan,alan,3,$Run
          |$R4,Researcher,Barbara,barbara,3,$Run
          |$R5,Researcher,Edsger,edsger,3,$Run
          |$R6,Researcher,Other,other,3,$RunA
          |""".stripMargin,
    "staged/n/part-1.csv" ->
      s"""|:ID,:LABEL,name:String,year:Int,doi:String,runId:String
          |$Work1,Work,First,2020,10.1/x,$Run
          |$W2,Work,Second,2016,,$Run
          |$W4,Work,Too old,2010,,$Run
          |""".stripMargin,
    "staged/e/part-0.csv" ->
      (Vector(
        ":ID,:START_ID,:END_ID,:TYPE,window:String,startYear:Int,endYear:Int,jointPublicationCount:Long,weight:Double,firstYear:Int,lastYear:Int,coauthorEdgeId:String,runId:String",
        coauthor("ge:12", R1, R2, 2, "1.5"),
        coauthor("ge:13", R1, R3, 1, "1.0"),
        coauthor("ge:23", R2, R3, 1, "0.8"),
        coauthor("ge:34", R3, R4, 1, "0.5"),
        coauthor("ge:45", R4, R5, 1, "0.4"),
        coauthor("ge:16", R1, R6, 9, "9.0", RunA),
        s"ge:12old,$R1,$R2,COAUTHORED_WITH,2000-2009,2000,2009,1,1.0,2001,2001,${ce(R1, R2, Old)},$Run"
      ) :+ "").mkString("\n"),
    "staged/e/part-1.csv" ->
      (Vector(
        ":ID,:START_ID,:END_ID,:TYPE,mentionCount:Int,runId:String",
        s"au:1,$R1,$Work1,AUTHORED,1,$Run",
        s"au:2,$R1,$W2,AUTHORED,1,$Run",
        s"au:3,$R2,$W2,AUTHORED,1,$Run",
        s"au:4,$R1,$W4,AUTHORED,1,$Run"
      ) :+ "").mkString("\n")
  )

  private final class Env:
    val time           = FakeTime(0)
    val r              = retrier(time)
    val store          = Fixtures.store(edges)
    val ptrs           = pointers(store, time)
    private val m      = manifest(Vector(entry(edges)))
    private val loaded = DynamoDbManifestLoader(
      store,
      ArtifactRegistry(store, names, r),
      ptrs,
      names,
      dynamo(),
      r,
      time
    ).load(m, InMemoryExportFiles(edges.files.toMap)).fold(e => fail(e.message), identity)
    assert(loaded.pointer.isInstanceOf[PointerOutcome.Advanced], loaded.toString)
    private val objects = InMemoryObjectStore(Set("graph-b"))
    graphCsv.foreach((k, v) =>
      assert(
        objects.putIfAbsent("graph-b", k, v.getBytes(StandardCharsets.UTF_8), Map.empty).isRight
      )
    )
    val graph = LocalNeptuneGraph(objects, 10, 1000, () => 0L)
    Vector("staged/n/", "staged/e/").foreach(p =>
      assert(graph.loadSource(s"s3://graph-b/$p").isRight)
    )
    private val a = ActiveRun(
      RunTarget.Neptune,
      Run,
      "lm:graph",
      StableHash.contentHash("g"),
      1L,
      PointerMove.Advance,
      "2026-11-18T00:00:00Z",
      None,
      None
    )
    assert(store.put(physical("artifact-registry"), ptrs.toItem(a, ptrs.Active), None).isRight)
    putState(store, ptrs, completeState(RunTarget.Neptune, Run, "lm:graph"))
    val analytics = AnalyticsReads(
      AnalyticsReader(store, names, ptrs, r, settings.maxQueryPages),
      settings,
      indexNames
    )
    val graphRead = GraphReader(graph, CypherQueries(10, 4), ptrs, r)
    val collab    = CollaborationReads(graphRead, analytics, settings, graphLimit = 10)

  private val Both = Set(EdgeType.CoauthoredWith, EdgeType.Authored)

  private def req(
      depth: Int = 2,
      types: Set[EdgeType] = Both,
      fanout: Int = 10,
      results: Int = 10,
      lookups: Int = 20,
      node: String = R1
  ) = NeighbourhoodRequest(node, Window, depth, types, fanout, results, lookups)

  private def ok(e: Either[StorageError, Option[Neighbourhood]]): Neighbourhood =
    e.fold(x => fail(x.message), _.getOrElse(fail("expected a neighbourhood")))

  /** (depth, from, edge type, to, graph edge ID or "-") of every item. */
  private def shape(n: Neighbourhood): Vector[(Int, String, String, String, String)] =
    n.items.map {
      case c: NeighbourhoodItem.Coauthor =>
        (c.depth, c.fromId, c.edgeType.wire, c.toId, c.link.graphEdgeId)
      case w: NeighbourhoodItem.Authored => (w.depth, w.fromId, w.edgeType.wire, w.toId, "-")
    }

  private val Co = "COAUTHORED_WITH"
  private val Au = "AUTHORED"

  test("depth 1: the start node's coauthor edges, then its works, each in ID order") {
    val n = ok(Env().collab.neighbourhood(req(depth = 1)))
    assertEquals(
      shape(n),
      Vector(
        (1, R1, Co, R2, "ge:12"),
        (1, R1, Co, R3, "ge:13"),
        (1, R1, Au, Work1, "-"),
        (1, R1, Au, W2, "-")
      )
    )
    // another window's edge, another run's edge and node, and a work outside the window are absent
    assertEquals((n.truncated, n.lookups), (false, 3))
    assertEquals(n.nodeIds, Vector(R2, R3, Work1, W2))
    // the fields services shows: label, years, weight, count, edge IDs, and the evidence record
    val first = n.items.head.asInstanceOf[NeighbourhoodItem.Coauthor]
    assertEquals(
      first.link,
      CoauthorLink(R2, Some("Grace"), "ge:12", WindowNm, Window, 2, 1.5, 2016, 2020, Edge12)
    )
    assertEquals(first.evidence, EdgeRec)
    assertEquals(
      n.items(2),
      NeighbourhoodItem.Authored(1, R1, WorkNode(Work1, Some("First"), Some(2020), Some("10.1/x")))
    )
  }

  test("depth 2: by depth, then source; each undirected edge once across paths; deterministic") {
    val env = Env()
    val n   = ok(env.collab.neighbourhood(req()))
    assertEquals(
      shape(n),
      Vector(
        (1, R1, Co, R2, "ge:12"),
        (1, R1, Co, R3, "ge:13"),
        (1, R1, Au, Work1, "-"),
        (1, R1, Au, W2, "-"),
        // R2 sees ge:12 again (seen) and ge:23 (fresh); R3 then sees ge:13 and ge:23 (both seen)
        (2, R2, Co, R3, "ge:23"),
        (2, R2, Au, W2, "-"),
        (2, R3, Co, R4, "ge:34")
      )
    )
    assertEquals((n.truncated, n.lookups), (false, 7))
    // the same input gives the same output, on the same and on a fresh graph
    assertEquals(env.collab.neighbourhood(req()), Right(Some(n)))
    assertEquals(Env().collab.neighbourhood(req()), Right(Some(n)))
    // every hop was one parameterized bounded-neighbourhood query: no ID or run in the text
    val hops = env.graph.queries.filter(_.template == CypherTemplate.BoundedNeighbourhood)
    assertEquals(hops.map(_.parameters("researcherId").str), Vector(R1, R2, R3, R1, R2, R3))
    assert(hops.forall(q => !q.text.contains(R1) && !q.text.contains(Run)))
    assert(hops.forall(_.parameters("runId").str == Run))
  }

  test("an edge-type filter follows only the selected types and spends one lookup per type") {
    val env = Env()
    val co  = ok(env.collab.neighbourhood(req(types = Set(EdgeType.CoauthoredWith))))
    assertEquals(
      shape(co),
      Vector(
        (1, R1, Co, R2, "ge:12"),
        (1, R1, Co, R3, "ge:13"),
        (2, R2, Co, R3, "ge:23"),
        (2, R3, Co, R4, "ge:34")
      )
    )
    assertEquals((co.truncated, co.lookups), (false, 4))
    // works are leaves: with AUTHORED only, depth 2 finds nothing beyond the start node's works
    val au = ok(env.collab.neighbourhood(req(types = Set(EdgeType.Authored))))
    assertEquals(shape(au), Vector((1, R1, Au, Work1, "-"), (1, R1, Au, W2, "-")))
    assertEquals((au.truncated, au.lookups), (false, 2))
    assertEquals(
      env.graph.queries.last.parameters("edgeTypes"),
      ujson.Arr("AUTHORED")
    )
  }

  test("the result cap cuts the deterministic order and sets truncated") {
    val n = ok(Env().collab.neighbourhood(req(results = 3)))
    assertEquals(
      shape(n),
      Vector((1, R1, Co, R2, "ge:12"), (1, R1, Co, R3, "ge:13"), (1, R1, Au, Work1, "-"))
    )
    assert(n.truncated)
    // exactly at the cap with nothing left to visit is not truncated
    val exact = ok(Env().collab.neighbourhood(req(depth = 1, results = 4)))
    assertEquals((exact.items.size, exact.truncated), (4, false))
  }

  test("the lookup budget stops the walk, sets truncated, and is never exceeded") {
    val env = Env()
    // 1 (start) + 2 (R1, both types) = 3: level 2 is not visited
    val three = ok(env.collab.neighbourhood(req(lookups = 3)))
    assertEquals(shape(three).map(_._1).distinct, Vector(1))
    assertEquals((three.truncated, three.lookups), (true, 3))
    // a budget of 4 cannot pay for R2's two lookups: R2 is not read (expand would have spent 5)
    val before = env.graph.queries.size
    val four   = ok(env.collab.neighbourhood(req(lookups = 4)))
    assertEquals((four.items.size, four.truncated, four.lookups), (4, true, 3))
    assertEquals(
      env.graph.queries.drop(before).map(_.template),
      Vector(CypherTemplate.ResearcherById, CypherTemplate.BoundedNeighbourhood)
    )
    // a budget of 1 pays only for the start node
    val one = ok(env.collab.neighbourhood(req(lookups = 1)))
    assertEquals((one.items, one.truncated, one.lookups), (Vector.empty, true, 1))
  }

  test("the per-node fanout keeps the strongest links and newest works, and sets truncated") {
    val n = ok(Env().collab.neighbourhood(req(depth = 1, fanout = 1)))
    assertEquals(shape(n), Vector((1, R1, Co, R2, "ge:12"), (1, R1, Au, Work1, "-")))
    assert(n.truncated)
    // a node that fills the fanout exactly is reported as possibly cut (more may exist)
    assert(ok(Env().collab.neighbourhood(req(depth = 1, fanout = 2))).truncated)
  }

  test("an unknown node, or a node of another run, is None and sends no hop query") {
    val env = Env()
    assertEquals(env.collab.neighbourhood(req(node = "openalex:A99")), Right(None))
    assertEquals(env.collab.neighbourhood(req(node = R6)), Right(None))
    assert(!env.graph.queries.exists(_.template == CypherTemplate.BoundedNeighbourhood))
  }

  test("a link without an agreeing evidence record fails the read") {
    // R4-R5 (ge:45) has no coauthor-edge record; R4 is visited at depth 3
    Env().collab.neighbourhood(req(depth = 3)) match
      case Left(StorageError.Invalid(m)) => assert(m.contains("ge:45"), m)
      case other                         => fail(s"expected a missing-evidence failure, was $other")
  }

  test("bounds outside the configured range are refused with OutOfBounds before any read") {
    val env                                                      = Env()
    def bounds(r: NeighbourhoodRequest, parameter: String): Unit =
      env.collab.neighbourhood(r) match
        case Left(StorageError.OutOfBounds(p, _)) => assertEquals(p, parameter)
        case other => fail(s"$parameter: expected OutOfBounds, was $other")
    assertEquals(
      env.collab.neighbourhoodLimits,
      NeighbourhoodLimits(maxDepth = 4, maxFanout = 10, maxResults = 10, maxLookups = 20)
    )
    bounds(req(depth = 0), "depth")
    bounds(req(depth = 5), "depth")
    bounds(req(types = Set.empty), "edgeTypes")
    bounds(req(types = Set(EdgeType.ResolvesTo)), "edgeTypes")
    bounds(req(types = Set(EdgeType.CoauthoredWith, EdgeType.PublishedIn)), "edgeTypes")
    bounds(req(fanout = 0), "fanout")
    bounds(req(fanout = 11), "fanout")
    bounds(req(results = 0), "resultLimit")
    bounds(req(results = 11), "resultLimit")
    bounds(req(lookups = 0), "lookupLimit")
    bounds(req(lookups = 21), "lookupLimit")
    assert(env.collab.neighbourhood(req(node = "x' OR 1=1")).left.exists {
      case StorageError.Invalid(m) => m.startsWith("nodeId")
      case _                       => false
    })
    assert(
      env.collab
        .neighbourhood(req().copy(window = YearWindow(2026, 2015)))
        .left
        .exists(_.isInstanceOf[StorageError.Invalid])
    )
    assertEquals(
      env.collab.neighbourhood(null),
      Left(StorageError.Invalid("a neighbourhood request is required"))
    )
    // the upper bounds themselves are accepted
    assert(env.collab.neighbourhood(req(fanout = 10, results = 10, lookups = 20)).isRight)
    assert(env.collab.neighbourhood(req(depth = 4, types = Set(EdgeType.Authored))).isRight)
  }

  test("refused requests send no query at all") {
    val env = Env()
    Vector(req(depth = 9), req(fanout = 0), req(types = Set.empty), req(node = "bad"))
      .foreach(r => assert(env.collab.neighbourhood(r).isLeft))
    assertEquals(env.graph.queries, Vector.empty)
  }

  test("the in-memory fake gives the real read's answer on the same graph") {
    val env  = Env()
    val ids  = Vector(R1, R2, R3, R4)
    val hops = ids.map { id =>
      val (links, works) =
        env.graphRead.neighbourhoodHop(id, Window, Both, 10).fold(e => fail(e.message), identity)
      val recs = env.analytics
        .coauthorEdges(links.map(_.coauthorEdgeId))
        .fold(e => fail(e.message), identity)
      id -> NeighbourhoodHop(
        links.flatMap(l => recs.get(l.coauthorEdgeId).map(EvidencedLink(l, _))),
        works
      )
    }.toMap
    val fake = InMemoryNeighbourhoods(Set(R1, R2, R3, R4), hops, env.collab.neighbourhoodLimits)
    Vector(
      req(),
      req(depth = 1),
      req(types = Set(EdgeType.CoauthoredWith)),
      req(types = Set(EdgeType.Authored)),
      req(results = 3),
      req(lookups = 4),
      req(depth = 1, fanout = 1),
      req(node = "openalex:A99"),
      req(depth = 0)
    ).foreach(r => assertEquals(fake.neighbourhood(r), env.collab.neighbourhood(r), r.toString))
    assertEquals(fake.requests.size, 9)
    fake.faults.inject("neighbourhood", StorageError.Timeout(Service.Neptune, "slow"))
    assertEquals(fake.neighbourhood(req()), Left(StorageError.Timeout(Service.Neptune, "slow")))
  }
