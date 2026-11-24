package scholarchain.services

import scholarchain.core.config.ServiceRole
import scholarchain.storage.StorageError
import TestSupport.*

// Operations endpoints, role selection, and request and trace IDs.
class OpsSuite extends munit.FunSuite:

  test("health and readiness distinction: /healthz has no dependencies; /readyz checks them") {
    val h = harness()
    try
      val health = h.app.handle(request("GET", "/healthz", key = None))
      assertEquals(health.status, 200)
      assertEquals(json(health), ujson.Obj("status" -> "ok"))
      val ready = h.app.handle(request("GET", "/readyz", key = None))
      assertEquals(ready.status, 200)
      assertEquals(json(ready)("status").str, "ready")
      // a dependency failure makes the task unready but still alive
      h.reads.fault = n => Option.when(n == "graphRunId")(StorageError.NoActiveRun("neptune"))
      val unready = h.app.handle(request("GET", "/readyz", key = None))
      assertEquals(unready.status, 503)
      assertEquals(json(unready)("checks")("run").str, "failing")
      assertEquals(json(unready)("checks")("runtime").str, "ok")
      assertEquals(h.app.handle(request("GET", "/healthz", key = None)).status, 200)
      // neither exposes configuration or secrets: only fixed check names and states
      assertEquals(
        json(unready)("checks").obj.keySet.toSet,
        Set("auth", "runtime", "run", "circuits")
      )
      assert(!unready.body.contains("neptune") && !unready.body.contains(ApiKeyValue))
    finally h.close()
  }

  test("readiness without a runtime composition: alive, unready, and query routes answer 503") {
    val h = harness(workflowOf = _ => None)
    try
      assertEquals(h.app.handle(request("GET", "/healthz", key = None)).status, 200)
      val ready = h.app.handle(request("GET", "/readyz", key = None))
      assertEquals(ready.status, 503)
      val q = h.app.handle(request("POST", "/v1/query", Some(queryBody())))
      assertEquals(q.status, 503)
      assertEquals(errorCode(q), "NOT_READY")
    finally h.close()
  }

  test("metrics: authenticated, JSON counters, and no configuration or secret") {
    val h = harness()
    try
      h.app.handle(request("POST", "/v1/query", Some(queryBody())))
      h.app.handle(request("GET", "/v1/jobs/x", key = None))
      assertEquals(h.app.handle(request("GET", "/metrics", key = None)).status, 401)
      val m = h.app.handle(request("GET", "/metrics"))
      assertEquals(m.status, 200)
      val c = json(m)("counters")
      assertEquals(c("http.query.200").num, 1.0)
      assertEquals(c("auth.denied").num, 2.0)
      assertEquals(c("jobs.succeeded").num, 1.0)
      assertEquals(json(m)("circuitBreakers")("workflow").str, "CLOSED")
      assert(!m.body.contains(ApiKeyValue) && !m.body.contains("example-"))
    finally h.close()
  }

  test("metrics disabled: /metrics is a typed 404") {
    val rc = config()
    val h  = harness(rc =
      rc.copy(services = rc.services.copy(metrics = rc.services.metrics.copy(enabled = false)))
    )
    try assertEquals(errorCode(h.app.handle(request("GET", "/metrics"))), "NOT_FOUND")
    finally h.close()
  }

  test("role selection: a role serves health, readiness, and only its own /v1 routes") {
    val graph = harness(rc = config(role = ServiceRole.Graph))
    try
      val node = graph.app.handle(request("GET", s"/v1/graph/nodes/${Fx.Ada.id}"))
      assertEquals(node.status, 200, node.body)
      val q = graph.app.handle(request("POST", "/v1/query", Some(queryBody())))
      assertEquals(q.status, 404)
      assertEquals(errorCode(q), "NOT_FOUND")
      assertEquals(graph.app.handle(request("GET", "/v1/evidence/ev:1")).status, 404)
      assertEquals(graph.app.handle(request("GET", "/healthz", key = None)).status, 200)
      assertEquals(graph.app.handle(request("GET", "/readyz", key = None)).status, 200)
    finally graph.close()
    val query = harness(rc = config(role = ServiceRole.Query))
    try
      assertEquals(query.app.handle(request("POST", "/v1/query", Some(queryBody()))).status, 200)
      assertEquals(query.app.handle(request("GET", s"/v1/graph/nodes/${Fx.Ada.id}")).status, 404)
      // Phase 15: the query role also serves the jobs routes (this job does not exist)
      assertEquals(
        errorCode(query.app.handle(request("GET", "/v1/jobs/job-1"))),
        "JOB_NOT_FOUND"
      )
    finally query.close()
    // the role-wide method check: a known path with the wrong method is 405 with Allow
    val all = harness()
    try
      val r = all.app.handle(request("GET", "/v1/query"))
      assertEquals(r.status, 405)
      assertEquals(r.header("Allow"), Some("POST"))
    finally all.close()
  }

  test("request and trace IDs: well-formed values are echoed; malformed ones are replaced") {
    val h = harness()
    try
      val tp = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01"
      val ok = h.app.handle(
        request(
          "GET",
          "/healthz",
          key = None,
          headers = Map("X-Request-Id" -> "abc.123", "traceparent" -> tp)
        )
      )
      assertEquals(ok.header("X-Request-Id"), Some("abc.123"))
      assertEquals(ok.header("X-Trace-Id"), Some("0af7651916cd43dd8448eb211c80319c"))
      val bad = Map(
        "X-Request-Id" -> "bad id\nInjected: 1",
        "traceparent"  -> ("00-" + "0" * 32 + "-b7ad6b7169203331-01")
      )
      val gen = h.app.handle(request("GET", "/healthz", key = None, headers = bad))
      assert(gen.header("X-Request-Id").exists(_.startsWith("req-")))
      assert(gen.header("X-Trace-Id").exists(t => t.matches("^[0-9a-f]{32}$") && t != "0" * 32))
      assert(gen.header("traceparent").exists(_.matches("^00-[0-9a-f]{32}-[0-9a-f]{16}-01$")))
      val err =
        h.app.handle(request("GET", "/v1/jobs/job-x", headers = Map("X-Request-Id" -> "r-1")))
      assertEquals(json(err)("error")("requestId").str, "r-1")
      assertEquals(json(err)("error")("traceId").str, err.header("X-Trace-Id").get)
      val unknown = h.app.handle(request("GET", "/nowhere", key = None))
      assertEquals(unknown.status, 404)
      assert(json(unknown)("error")("requestId").str.nonEmpty)
    finally h.close()
  }
