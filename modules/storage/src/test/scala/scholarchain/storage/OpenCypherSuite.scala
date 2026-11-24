package scholarchain.storage

import scholarchain.core.*
import scholarchain.storage.fake.{InMemoryKeyValueStore, RecordingCypherPort}
import Fixtures.*

object Golden:
  /** A test resource as text, without its final newline. */
  def text(path: String): String =
    val src = scala.io.Source.fromResource(path)(using scala.io.Codec.UTF8)
    try src.mkString.stripSuffix("\n")
    finally src.close()

class OpenCypherSuite extends munit.FunSuite:
  private val q     = CypherQueries(graphLimit = 100, maxPathDepth = 6)
  private val scope = scopeOf(RunTarget.Neptune, RunA)
  private def ok(e: Either[String, CypherQuery]): CypherQuery = e.fold(m => fail(m), identity)

  private val samples: Vector[(String, CypherQuery)] = Vector(
    "researcher-by-id"      -> ok(q.researcherById(scope, R1)),
    "researchers-by-name"   -> ok(q.researchersByName(scope, "ada lovelace", 10)),
    "coauthors-in-window"   -> ok(q.coauthorsInWindow(scope, R1, Window, 25)),
    "coauthor-edge-of-pair" -> ok(q.coauthorEdgeOfPair(scope, R2, R1, Window)),
    "works-of-researcher"   -> ok(q.worksOfResearcher(scope, R1, Window, 20)),
    "bounded-path"          -> ok(q.boundedPath(scope, R1, R3, Window, 3, 1)),
    "bounded-neighbourhood" -> ok(
      q.boundedNeighbourhood(
        scope,
        R1,
        Window,
        Set(EdgeType.CoauthoredWith, EdgeType.Authored),
        10
      )
    ),
    "count-nodes" -> ok(q.countNodes(scope)),
    "count-edges" -> ok(q.countEdges(scope))
  )

  test("every template matches its golden query text and parameters") {
    assertEquals(samples.map(_._2.template).toSet, CypherTemplate.values.toSet)
    samples.foreach { (name, query) =>
      assertEquals(query.template.name, name)
      assertEquals(query.text, Golden.text(s"opencypher/$name.cypher"), name)
      assertEquals(query.parametersJson, Golden.text(s"opencypher/$name.parameters.json"), name)
    }
  }

  test("every template scopes every matched node and relationship to the $runId parameter") {
    // the variables each template binds; each must carry `<v>.runId = $runId`
    val variables = Map(
      "researcher-by-id"      -> Vector("r"),
      "researchers-by-name"   -> Vector("r"),
      "coauthors-in-window"   -> Vector("r", "e", "c"),
      "coauthor-edge-of-pair" -> Vector("a", "e", "b"),
      "works-of-researcher"   -> Vector("r", "au", "w"),
      "bounded-path"          -> Vector("e", "n"),
      "bounded-neighbourhood" -> Vector("r", "e", "n", "au"),
      "count-nodes"           -> Vector("n"),
      "count-edges"           -> Vector("e")
    )
    samples.foreach { (name, query) =>
      assertEquals(query.parameters("runId").str, RunA, name)
      variables(name).foreach(v => assert(query.text.contains(s"$v.runId = $$runId"), s"$name $v"))
    }
    // no variable-length or anonymous pattern escapes the scope
    samples.foreach((name, query) => assert(!query.text.contains("-[:"), name))
  }

  test("the run parameter cannot be omitted, injected, or taken from another target") {
    // omitted: a missing scope is refused before any query exists
    assert(q.researcherById(null, R1).isLeft)
    // injected: a scope whose run is not a core run ID is refused, and a valid one never reaches
    // the query text
    val evil = scopeOf(RunTarget.Neptune, "run-x' OR 1=1 //")
    assert(q.researcherById(evil, R1).isLeft)
    assert(q.coauthorsInWindow(evil, R1, Window, 5).isLeft)
    assert(q.boundedPath(evil, R1, R2, Window, 2, 1).isLeft)
    samples.foreach((name, query) => assert(!query.text.contains(RunA), name))
    // another target: a vector-index or DynamoDB scope cannot scope a graph read
    assert(q.researcherById(scopeOf(RunTarget.DynamoDb, RunA), R1).isLeft)
    assert(q.worksOfResearcher(scopeOf(RunTarget.vectorIndex("x-v1"), RunA), R1, Window, 5).isLeft)
  }

  test("a malicious input reaches only the parameters, never the query text") {
    val evil  = "x' OR 1=1 //"
    val query = ok(q.researchersByName(scope, evil, 5))
    assert(!query.text.contains(evil))
    assert(!query.text.contains("1=1"))
    assertEquals(query.parameters("normalizedName").str, evil)
    assertEquals(query.text, samples.find(_._1 == "researchers-by-name").get._2.text)
    // an identifier that is not a researcher ID is refused before any query exists
    assert(q.researcherById(scope, evil).isLeft)
    assert(q.coauthorsInWindow(scope, s"openalex:A1}) DETACH DELETE r //", Window, 5).isLeft)
  }

  test("no template contains a write clause, and the check finds each one") {
    samples.foreach((name, query) => assert(q.isReadOnly(query.text), name))
    Vector(
      "MATCH (n) DETACH DELETE n",
      "CREATE (n:Researcher)",
      "MATCH (n) SET n.x = 1",
      "merge (n:X)",
      "MATCH (n) REMOVE n.x",
      "LOAD  CSV FROM 'x' AS row",
      "CALL db.labels()"
    ).foreach(t => assert(!q.isReadOnly(t), t))
    // property names that merely contain a clause word are not clauses
    assert(q.isReadOnly("MATCH (n) RETURN n.settings AS createdAt"))
  }

  test("limits and depth are bounded by configuration") {
    assert(q.coauthorsInWindow(scope, R1, Window, 0).isLeft)
    assert(q.coauthorsInWindow(scope, R1, Window, 101).isLeft)
    assert(q.coauthorsInWindow(scope, R1, Window, 100).isRight)
    assert(q.boundedPath(scope, R1, R2, Window, 7, 1).isLeft)
    assert(q.boundedPath(scope, R1, R2, Window, 0, 1).isLeft)
    assert(ok(q.boundedPath(scope, R1, R2, Window, 6, 1)).text.contains("*1..6]"))
    assert(q.boundedPath(scope, R1, R1, Window, 2, 1).isLeft)
    assert(q.coauthorEdgeOfPair(scope, R1, R1, Window).isLeft)
    assert(q.coauthorsInWindow(scope, R1, YearWindow(2026, 2015), 5).isLeft)
    assert(q.researchersByName(scope, "x" * 257, 5).isLeft)
  }

  test("bounded-neighbourhood: one constant text; edge types, limit, and window are parameters") {
    val both  = Set(EdgeType.CoauthoredWith, EdgeType.Authored)
    val coOne = ok(q.boundedNeighbourhood(scope, R1, Window, Set(EdgeType.CoauthoredWith), 3))
    val full  = samples.find(_._1 == "bounded-neighbourhood").get._2
    // the edge-type selection never changes the text: it travels as an allowlisted list
    assertEquals(coOne.text, full.text)
    assertEquals(coOne.parameters("edgeTypes"), ujson.Arr("COAUTHORED_WITH"))
    assertEquals(coOne.parameters("limit").num, 3.0)
    // edge types outside the allowlist, an empty set, and a missing set are refused
    assert(q.boundedNeighbourhood(scope, R1, Window, Set(EdgeType.ResolvesTo), 3).isLeft)
    assert(q.boundedNeighbourhood(scope, R1, Window, Set.empty, 3).isLeft)
    assert(q.boundedNeighbourhood(scope, R1, Window, null, 3).isLeft)
    // the limit is bounded by retrieval.graph-limit; the window and the ID are validated
    assert(q.boundedNeighbourhood(scope, R1, Window, both, 0).isLeft)
    assert(q.boundedNeighbourhood(scope, R1, Window, both, 101).isLeft)
    assert(q.boundedNeighbourhood(scope, R1, YearWindow(2026, 2015), both, 3).isLeft)
    val evil = s"openalex:A1}) DETACH DELETE r //"
    assert(q.boundedNeighbourhood(scope, evil, Window, both, 3).isLeft)
    assert(q.boundedNeighbourhood(scopeOf(RunTarget.DynamoDb, RunA), R1, Window, both, 3).isLeft)
  }

  /** Pointers whose `neptune` target is active on `RunA`. */
  private def activePointers(): ActiveRunPointers =
    val time  = FakeTime(0)
    val store = InMemoryKeyValueStore(runtimeSchemas)
    val p     = pointers(store, time)
    // the pointer item, written directly as only a test may (loaders go through `advance`)
    val a = ActiveRun(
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
    putState(store, p, completeState(RunTarget.Neptune, a.runId, "lm:test"))
    p

  test("the reader decodes rows under the prompt's names and fails on a bad row or a port error") {
    val row = ujson.Obj(
      "researcherId"           -> R2,
      "name"                   -> "Grace",
      "graphEdgeId"            -> "ge:1",
      "windowName"             -> WindowNm,
      "windowStartYear"        -> 2015,
      "windowEndYear"          -> 2026,
      "jointPublicationCount"  -> 2,
      "weight"                 -> 1.5,
      "firstCollaborationYear" -> 2016,
      "lastCollaborationYear"  -> 2020,
      "coauthorEdgeId"         -> Edge12
    )
    val ptrs   = activePointers()
    val port   = RecordingCypherPort(Map(CypherTemplate.CoauthorsInWindow -> Vector(row)))
    val reader = GraphReader(port, q, ptrs, retrier(FakeTime(0)))
    val links  = reader.coauthors(R1, Window, 10).fold(e => fail(e.message), identity)
    assertEquals(
      links,
      Vector(CoauthorLink(R2, Some("Grace"), "ge:1", WindowNm, Window, 2, 1.5, 2016, 2020, Edge12))
    )
    val bad = RecordingCypherPort(
      Map(CypherTemplate.CoauthorsInWindow -> Vector(ujson.Obj("researcherId" -> 1)))
    )
    assert(GraphReader(bad, q, ptrs, retrier(FakeTime(0))).coauthors(R1, Window, 10).isLeft)
    // a response that failed after the status line (N4) arrives as a final error: no partial rows
    port.faults.inject(
      "execute",
      StorageError.Unexpected(Service.Neptune, 0, "SdkClientException", "stream reset")
    )
    assert(reader.coauthors(R1, Window, 10).isLeft)
    // the query that reached the port carried the input and the run only in its parameters
    assert(port.queries.forall(x => !x.text.contains(R1) && !x.text.contains(RunA)))
    assert(port.queries.forall(_.parameters("runId").str == RunA))
  }
