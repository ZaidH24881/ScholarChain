package scholarchain.storage

import java.nio.charset.StandardCharsets
import scholarchain.core.*
import scholarchain.storage.fake.{InMemoryKeyValueStore, InMemoryObjectStore}
import scholarchain.storage.local.LocalNeptuneGraph
import Fixtures.*

/**
 * Golden equivalence of the in-memory graph with the openCypher text of every allowlisted template,
 * on a small known graph (Phase 9, work order 02, item 2), and its per-query timeout (item 4).
 */
class LocalGraphSuite extends munit.FunSuite:
  private val R4  = "openalex:A4"
  private val R5  = "openalex:A5"
  private val R6  = "openalex:A6"
  private val W2  = "dblp:conf/x/W2"
  private val W3  = "dblp:conf/x/W3"
  private val W4  = "dblp:conf/x/W4"
  private val Old = YearWindow(2000, 2009)

  private def ce(a: String, b: String, w: YearWindow = Window) =
    right(CoauthorEdgeId.derive(a, b, w, Policy))

  private val nodesCsv =
    """:ID,:LABEL,name:String,normalizedName:String,mentionCount:Int,runId:String
      |openalex:A1,Researcher,Ada,ada,5,RA
      |openalex:A2,Researcher,Grace,grace,3,RA
      |openalex:A3,Researcher,Alan,alan,3,RA
      |openalex:A4,Researcher,Ada B,ada,,RA
      |openalex:A5,Researcher,Ada C,ada,5,RA
      |openalex:A6,Researcher,Ada Old,ada,9,RB
      |""".stripMargin.replace("RA", RunA).replace("RB", RunB)

  private val worksCsv =
    s""":ID,:LABEL,name:String,year:Int,doi:String,venueId:String,runId:String
       |$Work1,Work,First,2020,10.1/x,,$RunA
       |$W2,Work,Second,2016,,,$RunA
       |$W3,Work,No year,,,,$RunA
       |$W4,Work,Too old,2010,,,$RunA
       |""".stripMargin

  private def coauthor(id: String, a: String, b: String, w: String, jpc: Int, run: String = RunA) =
    s"$id,$a,$b,COAUTHORED_WITH,$WindowNm,2015,2026,$jpc,$w,2016,2020,${ce(a, b)},$run"

  private val coauthorCsv =
    (Vector(
      ":ID,:START_ID,:END_ID,:TYPE,window:String,startYear:Int,endYear:Int,jointPublicationCount:Long,weight:Double,firstYear:Int,lastYear:Int,coauthorEdgeId:String,runId:String",
      coauthor("ge:12", R1, R2, "2.0", 2),
      coauthor("ge:13", R1, R3, "2.0", 3),
      coauthor("ge:14", R1, R4, "", 1),
      coauthor("ge:23", R2, R3, "1.0", 1),
      coauthor("ge:35", R3, R5, "1.0", 1),
      coauthor("ge:25", R2, R5, "1.0", 1),
      coauthor("ge:16", R1, R6, "9.0", 9, RunB),
      s"ge:12old,$R1,$R2,COAUTHORED_WITH,2000-2009,2000,2009,1,1.0,2001,2001,${ce(R1, R2, Old)},$RunA"
    ) :+ "").mkString("\n")

  private val authoredCsv =
    (Vector(
      ":ID,:START_ID,:END_ID,:TYPE,mentionCount:Int,runId:String",
      s"au:1,$R1,$Work1,AUTHORED,1,$RunA",
      s"au:2,$R1,$W2,AUTHORED,1,$RunA",
      s"au:3,$R1,$W3,AUTHORED,1,$RunA",
      s"au:4,$R1,$W4,AUTHORED,1,$RunA"
    ) :+ "").mkString("\n")

  /** A clock that advances `step` milliseconds on every reading. */
  private final class Ticking(step: Long) extends Clock:
    private var now       = 0L
    def nowMillis(): Long =
      now += step
      now

  private def loaded(clock: Clock = () => 0L, timeout: Int = 1000): LocalNeptuneGraph =
    val objects = InMemoryObjectStore(Set("graph-b"))
    val files   = Vector(
      "staged/n/part-0.csv" -> nodesCsv,
      "staged/n/part-1.csv" -> worksCsv,
      "staged/e/part-0.csv" -> coauthorCsv,
      "staged/e/part-1.csv" -> authoredCsv
    )
    files.foreach((k, v) =>
      assert(
        objects.putIfAbsent("graph-b", k, v.getBytes(StandardCharsets.UTF_8), Map.empty).isRight
      )
    )
    val g                   = LocalNeptuneGraph(objects, 1, timeout, clock)
    def req(prefix: String) = NeptuneLoadRequest(
      s"s3://graph-b/$prefix",
      "arn:aws:iam::123456789012:role/x",
      "us-east-2",
      true,
      LoadParallelism.Medium,
      true,
      true,
      Vector.empty
    )
    assertEquals(g.startLoad(req("staged/n/")), Right("load-1"))
    assertEquals(g.startLoad(req("staged/e/")), Right("load-2"))
    assertEquals(g.loadStatus("load-2"), Right(LoaderJobState.Completed))
    g

  private def activePointers(): ActiveRunPointers =
    val time  = FakeTime(0)
    val store = InMemoryKeyValueStore(runtimeSchemas)
    val p     = pointers(store, time)
    val a     = ActiveRun(
      RunTarget.Neptune,
      RunA,
      "lm:test",
      StableHash.contentHash("x"),
      1L,
      PointerMove.Advance,
      "2026-11-18T00:00:00Z",
      None,
      None
    )
    assert(store.put(physical("artifact-registry"), p.toItem(a, p.Active), None).isRight)
    putState(store, p, completeState(RunTarget.Neptune, RunA, "lm:test"))
    p

  private val q                            = CypherQueries(graphLimit = 10, maxPathDepth = 4)
  private def reader(g: LocalNeptuneGraph) =
    GraphReader(g, q, activePointers(), retrier(FakeTime(0)))
  private def ok[A](e: Either[StorageError, A]): A = e.fold(x => fail(x.message), identity)

  test("the graph loads every label of the staged files") {
    assertEquals(
      loaded().counts,
      Map("Researcher" -> 6, "Work" -> 4, "COAUTHORED_WITH" -> 8, "AUTHORED" -> 4)
    )
  }

  test(
    "researcher-by-id: the node of the run, or nothing; a node of another run is never returned"
  ) {
    val r = reader(loaded())
    assertEquals(ok(r.researcher(R4)), Some(ResearcherNode(R4, Some("Ada B"), Some("ada"), None)))
    assertEquals(ok(r.researcher(R6)), None)
    assertEquals(ok(r.researcher("openalex:A99")), None)
  }

  test("researchers-by-name: mentionCount DESC with null first, then ID ASC, then LIMIT") {
    val r = reader(loaded())
    // openCypher sorts null after every value ascending, so first descending; A6 is another run
    assertEquals(ok(r.researchersByName("ada", 10)).map(_.researcherId), Vector(R4, R1, R5))
    assertEquals(ok(r.researchersByName("ada", 2)).map(_.researcherId), Vector(R4, R1))
    assertEquals(ok(r.researchersByName("Ada", 10)), Vector.empty) // exact match on normalizedName
  }

  test(
    "coauthors-in-window: window bounds, run scope, weight DESC (null first), count DESC, ID ASC"
  ) {
    val g            = loaded()
    val scope        = scopeOf(RunTarget.Neptune, RunA)
    def rows(n: Int) =
      ok(g.execute(q.coauthorsInWindow(scope, R1, Window, n).fold(m => fail(m), identity)))
    // the null weight of R1-R4 sorts first (descending), then weight ties by count DESC
    assertEquals(rows(10).map(_("researcherId").str), Vector(R4, R3, R2))
    assertEquals(rows(10).head("weight"), ujson.Null)
    assertEquals(rows(1).map(_("graphEdgeId").str), Vector("ge:14"))
    // the reader refuses a row it cannot decode (a null weight is never guessed)
    val r = reader(g)
    assert(r.coauthors(R1, Window, 10).left.exists(_.message.contains("'weight'")))
    assertEquals(
      ok(r.coauthors(R2, Window, 10)).map(_.researcherId),
      Vector(R1, R3, R5)
    )
    assertEquals(
      ok(r.coauthors(R2, Window, 10)).head,
      CoauthorLink(R1, Some("Ada"), "ge:12", WindowNm, Window, 2, 2.0, 2016, 2020, ce(R1, R2))
    )
    assertEquals(ok(r.coauthors(R1, Old, 10)).map(_.graphEdgeId), Vector("ge:12old"))
    assertEquals(ok(r.coauthors(R1, YearWindow(2015, 2025), 10)), Vector.empty)
  }

  test("coauthor-edge-of-pair: either direction, one window, or nothing") {
    val r = reader(loaded())
    assertEquals(ok(r.coauthorEdge(R2, R1, Window)).map(_.graphEdgeId), Some("ge:12"))
    assertEquals(ok(r.coauthorEdge(R1, R2, Old)).map(_.graphEdgeId), Some("ge:12old"))
    assertEquals(ok(r.coauthorEdge(R1, R6, Window)), None) // another run
    assertEquals(ok(r.coauthorEdge(R1, R5, Window)), None)
  }

  test("works-of-researcher: year inside the window (null year excluded), year DESC, ID ASC") {
    val r = reader(loaded())
    assertEquals(
      ok(r.works(R1, Window, 10)),
      Vector(
        WorkNode(Work1, Some("First"), Some(2020), Some("10.1/x")),
        WorkNode(W2, Some("Second"), Some(2016), None)
      )
    )
    assertEquals(ok(r.works(R1, YearWindow(2000, 2015), 10)).map(_.workId), Vector(W4))
    assertEquals(ok(r.works(R1, Window, 1)).map(_.workId), Vector(Work1))
  }

  test("bounded-path: simple paths only, shortest first, ties in step order, depth and limit") {
    val r     = reader(loaded())
    val paths = ok(r.shortestPaths(R1, R5, Window, 3, 10))
    assertEquals(
      paths.map(_.researcherIds),
      Vector(
        Vector(R1, R2, R5),
        Vector(R1, R3, R5),
        Vector(R1, R2, R3, R5),
        Vector(R1, R3, R2, R5)
      )
    )
    assertEquals(
      paths.head.hops.head,
      GraphHop(R1, R2, "ge:12", ce(R1, R2), 2.0, 2L, 2016, 2020)
    )
    assertEquals(paths.head.coauthorEdgeIds, Vector(ce(R1, R2), ce(R2, R5)))
    // LIMIT keeps the shortest
    assertEquals(ok(r.shortestPaths(R1, R5, Window, 3, 2)).map(_.pathLength), Vector(2, 2))
    assertEquals(
      ok(r.boundedPath(R1, R5, Window, 3)).map(_.researcherIds),
      Some(Vector(R1, R2, R5))
    )
    // depth bounds the hops
    assertEquals(ok(r.shortestPaths(R1, R5, Window, 1, 10)), Vector.empty)
    // R1 to R3: three simple paths; a trail that revisits a node (R1-R3-R5-R2-R3) is never returned
    assertEquals(
      ok(r.shortestPaths(R1, R3, Window, 4, 10)).map(_.researcherIds),
      Vector(Vector(R1, R3), Vector(R1, R2, R3), Vector(R1, R2, R5, R3))
    )
    // another run's edge (R1-R6) and another window's edge are not paths
    assertEquals(ok(r.shortestPaths(R1, R6, Window, 4, 10)), Vector.empty)
    assertEquals(ok(r.shortestPaths(R1, R3, Old, 4, 10)), Vector.empty)
  }

  test("bounded-path limits are bounded by configuration") {
    val r = reader(loaded())
    assert(r.shortestPaths(R1, R5, Window, 4, 10).isRight) // at both bounds
    assert(r.shortestPaths(R1, R5, Window, 4, 11).isLeft)
    assert(r.shortestPaths(R1, R5, Window, 5, 1).isLeft)
  }

  test("the per-query timeout fails the query with the final Neptune time-limit error") {
    // every clock reading advances 10 ms; 50 ms is exceeded during the path search
    val g = loaded(Ticking(10), timeout = 50)
    val r = reader(g)
    r.shortestPaths(R1, R5, Window, 4, 10) match
      case Left(StorageError.Unexpected(Service.Neptune, 500, code, _)) =>
        assert(code.contains("TimeLimitExceeded"), code)
      case other => fail(s"expected a time-limit error, was $other")
    // final, never retried: the query reached the graph once
    assertEquals(g.queries.size, 1)
    // a query within the bound succeeds (a clock that does not move)
    assert(reader(loaded(() => 0L, timeout = 1)).shortestPaths(R1, R5, Window, 4, 10).isRight)
  }
