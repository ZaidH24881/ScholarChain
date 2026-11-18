package scholarchain.storage

import scholarchain.core.*
import scholarchain.storage.fake.RecordingCypherPort
import Fixtures.*

object Golden:
  /** A test resource as text, without its final newline. */
  def text(path: String): String =
    val src = scala.io.Source.fromResource(path)(using scala.io.Codec.UTF8)
    try src.mkString.stripSuffix("\n")
    finally src.close()

class OpenCypherSuite extends munit.FunSuite:
  private val q = CypherQueries(graphLimit = 100, maxPathDepth = 6)
  private def ok(e: Either[String, CypherQuery]): CypherQuery = e.fold(m => fail(m), identity)

  private val samples: Vector[(String, CypherQuery)] = Vector(
    "researcher-by-id"      -> ok(q.researcherById(R1)),
    "researchers-by-name"   -> ok(q.researchersByName("ada lovelace", 10)),
    "coauthors-in-window"   -> ok(q.coauthorsInWindow(R1, Window, 25)),
    "coauthor-edge-of-pair" -> ok(q.coauthorEdgeOfPair(R2, R1, Window)),
    "works-of-researcher"   -> ok(q.worksOfResearcher(R1, Window, 20)),
    "bounded-path"          -> ok(q.boundedPath(R1, R3, Window, 3, 1))
  )

  test("every template matches its golden query text and parameters") {
    assertEquals(samples.map(_._2.template).toSet, CypherTemplate.values.toSet)
    samples.foreach { (name, query) =>
      assertEquals(query.template.name, name)
      assertEquals(query.text, Golden.text(s"opencypher/$name.cypher"), name)
      assertEquals(query.parametersJson, Golden.text(s"opencypher/$name.parameters.json"), name)
    }
  }

  test("a malicious input reaches only the parameters, never the query text") {
    val evil  = "x' OR 1=1 //"
    val query = ok(q.researchersByName(evil, 5))
    assert(!query.text.contains(evil))
    assert(!query.text.contains("1=1"))
    assertEquals(query.parameters("normalizedName").str, evil)
    assertEquals(query.text, samples.find(_._1 == "researchers-by-name").get._2.text)
    // an identifier that is not a researcher ID is refused before any query exists
    assert(q.researcherById(evil).isLeft)
    assert(q.coauthorsInWindow(s"openalex:A1}) DETACH DELETE r //", Window, 5).isLeft)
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
    assert(q.coauthorsInWindow(R1, Window, 0).isLeft)
    assert(q.coauthorsInWindow(R1, Window, 101).isLeft)
    assert(q.coauthorsInWindow(R1, Window, 100).isRight)
    assert(q.boundedPath(R1, R2, Window, 7, 1).isLeft)
    assert(q.boundedPath(R1, R2, Window, 0, 1).isLeft)
    assert(ok(q.boundedPath(R1, R2, Window, 6, 1)).text.contains("*1..6]"))
    assert(q.boundedPath(R1, R1, Window, 2, 1).isLeft)
    assert(q.coauthorEdgeOfPair(R1, R1, Window).isLeft)
    assert(q.coauthorsInWindow(R1, YearWindow(2026, 2015), 5).isLeft)
    assert(q.researchersByName("x" * 257, 5).isLeft)
  }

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
    val port   = RecordingCypherPort(Map(CypherTemplate.CoauthorsInWindow -> Vector(row)))
    val reader = GraphReader(port, q, retrier(FakeTime(0)))
    val links  = reader.coauthors(R1, Window, 10).fold(e => fail(e.message), identity)
    assertEquals(
      links,
      Vector(CoauthorLink(R2, Some("Grace"), "ge:1", WindowNm, Window, 2, 1.5, 2016, 2020, Edge12))
    )
    val bad = RecordingCypherPort(
      Map(CypherTemplate.CoauthorsInWindow -> Vector(ujson.Obj("researcherId" -> 1)))
    )
    assert(GraphReader(bad, q, retrier(FakeTime(0))).coauthors(R1, Window, 10).isLeft)
    // a response that failed after the status line (N4) arrives as a final error: no partial rows
    port.faults.inject(
      "execute",
      StorageError.Unexpected(Service.Neptune, 0, "SdkClientException", "stream reset")
    )
    assert(reader.coauthors(R1, Window, 10).isLeft)
    // the query that reached the port carried the input only in its parameters
    assert(port.queries.forall(x => !x.text.contains(R1)))
  }
