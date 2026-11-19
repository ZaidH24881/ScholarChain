package scholarchain.services

import java.util.concurrent.atomic.AtomicInteger
import scholarchain.core.EdgeType
import scholarchain.storage.{NeighbourhoodLimits, Service, StorageError}
import scholarchain.storage.fake.InMemoryNeighbourhoods
import TestSupport.*

// GET /v1/graph/nodes/{nodeId} and /neighbors: bounds, cursor pagination, timeouts, retries.
class GraphApiSuite extends munit.FunSuite:
  private val W = Map("window" -> "2015-2026")

  private def neighbors(h: Harness, q: Map[String, String], node: String = Fx.Ada.id) =
    h.app.handle(request("GET", s"/v1/graph/nodes/$node/neighbors", query = W ++ q))

  test("node lookup: a known researcher node, and a typed 404 for an unknown one") {
    val h = harness()
    try
      val r = h.app.handle(request("GET", s"/v1/graph/nodes/${Fx.Ada.id}"))
      assertEquals(r.status, 200)
      assertEquals(json(r)("label").str, "Ada Lovelace")
      assertEquals(json(r)("nodeType").str, "RESEARCHER")
      val missing = h.app.handle(request("GET", "/v1/graph/nodes/openalex:A999"))
      assertEquals(missing.status, 404)
      assertEquals(errorCode(missing), "NODE_NOT_FOUND")
      assertEquals(errorCode(neighbors(h, Map.empty, "openalex:A999")), "NODE_NOT_FOUND")
    finally h.close()
  }

  test("neighborhood: depth 1 and depth 2 over COAUTHORED_WITH, each undirected edge once") {
    val h = harness()
    try
      val one = json(neighbors(h, Map("edgeTypes" -> "COAUTHORED_WITH")))
      assertEquals(one("items").arr.map(_("toId").str).toVector, Vector(Fx.Alan.id, Fx.Barbara.id))
      val two   = json(neighbors(h, Map("edgeTypes" -> "COAUTHORED_WITH", "depth" -> "2")))
      val pairs =
        two("items").arr.map(i => (i("depth").num.toInt, i("fromId").str, i("toId").str)).toVector
      assertEquals(
        pairs,
        Vector(
          (1, Fx.Ada.id, Fx.Alan.id),
          (1, Fx.Ada.id, Fx.Barbara.id),
          (2, Fx.Alan.id, Fx.Grace.id)
        )
      )
      assertEquals(two("page")("truncated"), ujson.Bool(false))
    finally h.close()
  }

  test("cursor round-trip: pages of one item cover the whole neighborhood exactly once, in order") {
    val h = harness()
    try
      val q    = Map("depth" -> "2", "edgeTypes" -> "COAUTHORED_WITH,AUTHORED")
      val full = json(neighbors(h, q + ("pageSize" -> "100")))("items").arr.toVector
      assert(full.size > 3, full.size)
      @scala.annotation.tailrec
      def pages(cursor: Option[String], acc: Vector[ujson.Value]): Vector[ujson.Value] =
        val r = neighbors(h, q ++ Map("pageSize" -> "1") ++ cursor.map("cursor" -> _))
        assertEquals(r.status, 200, r.body)
        val js = json(r)
        assertEquals(js("items").arr.size, 1)
        js("page")("nextCursor").strOpt match
          case Some(c) => pages(Some(c), acc ++ js("items").arr)
          case None    => acc ++ js("items").arr
      val paged = pages(None, Vector.empty)
      assertEquals(paged, full)
      assertEquals(paged.distinct.size, paged.size)
    finally h.close()
  }

  test("bounds rejected: depth, page size, edge types, window, and foreign or malformed cursors") {
    val h = harness(rc = config(maxPageSize = 50))
    try
      val max = baseConfig.services.graph.maxDepth
      assertEquals(errorCode(neighbors(h, Map("depth" -> "0"))), "BOUND_EXCEEDED")
      val deep = neighbors(h, Map("depth" -> (max + 1).toString))
      assertEquals(deep.status, 400)
      assertEquals(json(deep)("error")("details")("max").num.toInt, max)
      assertEquals(errorCode(neighbors(h, Map("depth" -> "two"))), "INVALID_PARAMETER")
      assertEquals(errorCode(neighbors(h, Map("pageSize" -> "51"))), "BOUND_EXCEEDED")
      assertEquals(errorCode(neighbors(h, Map("edgeTypes" -> "HAS_TOPIC"))), "BOUND_EXCEEDED")
      assertEquals(errorCode(neighbors(h, Map("edgeTypes" -> "FRIEND_OF"))), "INVALID_PARAMETER")
      assertEquals(errorCode(neighbors(h, Map("window" -> "1999"))), "INVALID_PARAMETER")
      assertEquals(errorCode(neighbors(h, Map("cursor" -> "not-a-cursor"))), "INVALID_CURSOR")
      val first  = json(neighbors(h, Map("depth" -> "2", "pageSize" -> "1")))
      val cursor = first("page")("nextCursor").str
      val other  = neighbors(h, Map("depth" -> "1", "pageSize" -> "1", "cursor" -> cursor))
      assertEquals(other.status, 400)
      assertEquals(errorCode(other), "INVALID_CURSOR")
    finally h.close()
  }

  test("storage bounds: the configured bounds reach storage; a storage OutOfBounds is 400") {
    val rc    = config()
    val tight = NeighbourhoodLimits(4, 100, 1, 50) // a result cap below retrieval.graph-limit
    val hood  = InMemoryNeighbourhoods(Set(Fx.Ada.id), Map.empty, tight)
    val h     = harness(rc = rc, hoodsOf = Some(_ => hood))
    try
      val r = neighbors(h, Map("depth" -> "2", "edgeTypes" -> "COAUTHORED_WITH"))
      assertEquals(r.status, 400, r.body)
      assertEquals(errorCode(r), "BOUND_EXCEEDED")
      assertEquals(json(r)("error")("details")("parameter").str, "resultLimit")
      assert(json(r)("error")("requestId").strOpt.isDefined)
      assertEquals(hood.requests.size, 1, "an out-of-bounds refusal is not retried")
      val sent = hood.requests.head
      assertEquals(sent.nodeId, Fx.Ada.id)
      assertEquals(sent.depth, 2)
      assertEquals(sent.edgeTypes, Set(EdgeType.CoauthoredWith))
      assertEquals(sent.fanout, math.min(rc.core.retrieval.graphLimit, rc.reads.maxLookupsPerCall))
      assertEquals(sent.resultLimit, rc.core.retrieval.graphLimit)
      assertEquals(sent.lookupLimit, rc.reads.maxLookupsPerCall)
      val m = json(h.app.handle(request("GET", "/metrics")))("counters")
      assert(m.obj.get("downstream.graph.retries").forall(_.num == 0.0))
    finally h.close()
  }

  test("default configuration: a depth-1 neighbour request within storage's fanout is 200") {
    val rc = baseConfig
    val g  = rc.core.retrieval.graphLimit
    val l  = rc.reads.maxLookupsPerCall
    assert(l < g, s"the defaults make the fanout formula matter: lookups $l, graph-limit $g")
    val limits = Fx.limitsOf(rc)
    assertEquals(limits.maxFanout, math.min(g, l))
    val h = harness(rc = rc)
    try
      val r = neighbors(h, Map("depth" -> "1", "edgeTypes" -> "COAUTHORED_WITH"))
      assertEquals(r.status, 200, r.body)
      val ids = json(r)("items").arr.map(_("toId").str).toVector
      assertEquals(ids, Vector(Fx.Alan.id, Fx.Barbara.id))
    finally h.close()
  }

  test("timeout: a graph read slower than services.graph.timeout-ms is a typed 504") {
    val h = harness(rc = config(graphTimeoutMs = 100L))
    try
      h.reads.delayMillis = 400L
      val r = neighbors(h, Map.empty)
      assertEquals(r.status, 504, r.body)
      assertEquals(errorCode(r), "DOWNSTREAM_TIMEOUT")
      assertEquals(json(r)("error")("details")("port").str, "graph")
    finally h.close()
  }

  test("bounded retries: retryable read errors are retried; final ones are not, and become 502") {
    val h = harness(rc = config(retries = 3, failureThreshold = 10))
    try
      val left = AtomicInteger(2)
      h.reads.fault = n =>
        Option.when(n == "directCoauthors" && left.getAndDecrement() > 0)(
          StorageError.Throttled(Service.Neptune, "Throttling", "slow down")
        )
      val ok = neighbors(h, Map("edgeTypes" -> "COAUTHORED_WITH"))
      assertEquals(ok.status, 200, ok.body)
      val m = json(h.app.handle(request("GET", "/metrics")))("counters")
      assertEquals(m("downstream.graph.retries").num, 2.0)
      val before = h.reads.calls("directCoauthors")
      h.reads.fault = n =>
        Option.when(n == "directCoauthors")(
          StorageError.AccessDenied(Service.Neptune, "AccessDenied", "role")
        )
      val bad = neighbors(h, Map("edgeTypes" -> "COAUTHORED_WITH"))
      assertEquals(bad.status, 502)
      assertEquals(errorCode(bad), "DOWNSTREAM_FAILURE")
      assertEquals(h.reads.calls("directCoauthors") - before, 1, "a final error is not retried")
      assert(!bad.body.contains("role"), "the storage detail is not echoed")
    finally h.close()
  }
