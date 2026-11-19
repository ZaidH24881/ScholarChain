package scholarchain.services

import java.util.concurrent.{CountDownLatch, TimeUnit}
import java.util.concurrent.atomic.AtomicInteger
import scholarchain.core.YearWindow
import scholarchain.rag.runtime.WorkflowResult
import TestSupport.*

// POST /v1/query, the jobs routes, and the HTTP behaviour around them.
class QueryApiSuite extends munit.FunSuite:

  // A workflow port that counts runs and can hold each run until released.
  final class Controlled(inner: WorkflowPort, hold: Option[CountDownLatch] = None)
      extends WorkflowPort:
    val runs                                    = AtomicInteger(0)
    val started                                 = CountDownLatch(1)
    def workflowVersion: String                 = inner.workflowVersion
    def windows: Vector[(String, YearWindow)]   = inner.windows
    def queryIdOf(s: String, q: String): String = inner.queryIdOf(s, q)
    def run(q: String, s: String, at: String): Either[DownstreamError, WorkflowResult] =
      runs.incrementAndGet()
      started.countDown()
      hold.foreach(_.await(10, TimeUnit.SECONDS))
      inner.run(q, s, at)

  final class Failing(inner: WorkflowPort, error: DownstreamError) extends WorkflowPort:
    val runs                                    = AtomicInteger(0)
    def workflowVersion: String                 = inner.workflowVersion
    def windows: Vector[(String, YearWindow)]   = inner.windows
    def queryIdOf(s: String, q: String): String = inner.queryIdOf(s, q)
    def run(q: String, s: String, at: String)   =
      runs.incrementAndGet()
      Left(error)

  private def post(h: Harness, body: String, headers: Map[String, String] = Map.empty) =
    h.app.handle(request("POST", "/v1/query", Some(body), headers))

  test("successful synchronous query: 200 with a VERIFIED answer, evidence IDs, and links") {
    val h = harness()
    try
      val r = post(h, queryBody("sync"))
      assertEquals(r.status, 200, r.body)
      val js = json(r)
      assertEquals(js("status").str, "ANSWERED")
      assertEquals(js("verificationStatus").str, "VERIFIED")
      assertEquals(js("abstention"), ujson.Null)
      val ids = js("evidenceIds").arr.map(_.str).toVector
      assert(ids.nonEmpty && ids.forall(_.startsWith("ev:")), ids)
      assertEquals(js("answer")("evidenceIds").arr.map(_.str).toVector, ids)
      val claims = js("answer")("claims").arr
      assertEquals(claims.map(_("verificationStatus").str).toVector, Vector("VERIFIED"))
      assert(js("answer")("summary").str.contains("Ada Lovelace has 5 publications"))
      assert(js("queryId").str.matches("^q:[0-9a-f]{32}$"))
      assertEquals(js("links")("explain").str, s"/v1/explain/${js("queryId").str}")
      assert(r.header("X-Request-Id").isDefined && r.header("X-Trace-Id").isDefined)
    finally h.close()
  }

  test("asynchronous query path: 202 with Location, the job completes, and its result is served") {
    val h = harness()
    try
      val r = post(h, queryBody("async"))
      assertEquals(r.status, 202, r.body)
      val loc = r.header("Location").get
      val js  = json(r)
      assertEquals(loc, s"/v1/jobs/${js("jobId").str}")
      assert(Set("QUEUED", "RUNNING", "SUCCEEDED")(js("state").str))
      val done = eventually(10000) {
        json(h.app.handle(request("GET", loc)))("state").str == "SUCCEEDED"
      }
      assert(done, "the job did not finish")
      val job = json(h.app.handle(request("GET", loc)))
      assert(job("startedAt").strOpt.isDefined && job("finishedAt").strOpt.isDefined)
      assertEquals(job("stage").str, "completed")
      assertEquals(job("error"), ujson.Null)
      val res = h.app.handle(request("GET", job("links")("result").str))
      assertEquals(res.status, 200)
      assertEquals(json(res)("verificationStatus").str, "VERIFIED")
      assertEquals(json(res)("queryId").str, js("queryId").str)
    finally h.close()
  }

  test("invalid JSON: typed 400 INVALID_JSON carrying the request ID and trace ID") {
    val h = harness()
    try
      val tp = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
      val r  = post(
        h,
        """{"question": "x", """,
        Map("X-Request-Id" -> "client-req-1", "traceparent" -> tp)
      )
      assertEquals(r.status, 400)
      val e = json(r)("error")
      assertEquals(e("code").str, "INVALID_JSON")
      assertEquals(e("requestId").str, "client-req-1")
      assertEquals(e("traceId").str, "4bf92f3577b34da6a3ce929d0e0e4736")
      assertEquals(r.header("X-Request-Id"), Some("client-req-1"))
      assert(r.header("traceparent").exists(_.startsWith("00-4bf92f3577b34da6a3ce929d0e0e4736-")))
    finally h.close()
  }

  test("unsupported query constraint: typed 422 before any workflow stage, never an abstention") {
    var port = Option.empty[Controlled]
    val h    = harness(workflowOf = r => {
      val c = Controlled(workflow(r, Llm.adaProfile)); port = Some(c); Some(c)
    })
    try
      val inst =
        post(h, queryBody(extra = """, "constraints": {"institution": "University of Toronto"}"""))
      assertEquals(inst.status, 422)
      assertEquals(errorCode(inst), "UNSUPPORTED_CONSTRAINT")
      assertEquals(json(inst)("error")("details")("constraint").str, "institution")
      assertEquals(port.get.runs.get(), 0, "no workflow stage ran for the rejected constraint")
      val win = post(h, queryBody(extra = """, "constraints": {"windowName": "1999-2001"}"""))
      assertEquals(win.status, 422)
      assertEquals(json(win)("error")("details")("constraint").str, "windowName")
      val op = post(h, queryBody(extra = """, "constraints": {"operation": "DELETE_GRAPH"}"""))
      assertEquals(op.status, 422)
      // a supported constraint is accepted and checked against the plan
      val ok = post(
        h,
        queryBody(extra =
          """, "constraints": {"windowName": "2015-2026", "operation": "RESEARCHER_PROFILE"}"""
        )
      )
      assertEquals(ok.status, 200, ok.body)
      assertEquals(json(ok)("constraints")("satisfied"), ujson.Bool(true))
      val bad = post(h, queryBody(extra = """, "constraints": {"operation": "SHORTEST_PATH"}"""))
      assertEquals(
        json(bad)("constraints")("violations").arr.map(_.str).toVector,
        Vector("operation")
      )
      assertEquals(port.get.runs.get(), 2, "only the two accepted requests ran")
    finally h.close()
  }

  // The response of a run whose plan breaks a caller constraint: ABSTAINED, no answer or claims.
  private def assertConstraintAbstention(js: ujson.Value, violated: Vector[String]): Unit =
    assertEquals(js("status").str, "ABSTAINED")
    assertEquals(js("abstention")("code").str, "CONSTRAINT_NOT_SATISFIED")
    assertEquals(js("abstention")("violations").arr.map(_.str).toVector, violated)
    assertEquals(js("abstention")("executed"), ujson.Bool(true), "the run is disclosed")
    assertEquals(js("verificationStatus"), ujson.Null)
    assertEquals(js("answer"), ujson.Null, "no answer text and no claims")
    assertEquals(js("evidenceIds").arr.size, 0)
    assertEquals(js("links")("evidence").arr.size, 0)
    assertEquals(js("constraints")("satisfied"), ujson.Bool(false))
    assertEquals(js("constraints")("violations").arr.map(_.str).toVector, violated)
    assert(!ujson.write(js).contains("Ada Lovelace has 5 publications"), "no claim text")

  test("violated constraint: 200 ABSTAINED CONSTRAINT_NOT_SATISFIED, no claims, sync and async") {
    val h = harness()
    try
      val reviewer =
        """{"question":"What is the collaboration profile of Ada Lovelace?",""" +
          """"constraints":{"operation":"SHORTEST_PATH"}}"""
      val window = queryBody(extra = """, "constraints": {"windowName": "2010-2014"}""")
      val cases  = Vector(reviewer -> Vector("operation"), window -> Vector("windowName"))
      for (body, violated) <- cases do
        val sync = post(h, body)
        assertEquals(sync.status, 200, sync.body)
        assertConstraintAbstention(json(sync), violated)
        // the explain record still shows the executed plan
        val ex = h.app.handle(request("GET", json(sync)("links")("explain").str))
        assertEquals(ex.status, 200, ex.body)
        assertEquals(json(ex)("plan")("operation").str, "RESEARCHER_PROFILE")
        val asyncBody = ujson.read(body).obj
        asyncBody("mode") = "async"
        val a = post(h, ujson.write(asyncBody))
        assertEquals(a.status, 202, a.body)
        val loc  = a.header("Location").get
        val done = eventually(10000) {
          json(h.app.handle(request("GET", loc)))("state").str == "SUCCEEDED"
        }
        assert(done, "the async job did not finish")
        val res = h.app.handle(request("GET", loc + "/result"))
        assertEquals(res.status, 200, res.body)
        assertConstraintAbstention(json(res), violated)
      // a satisfied constraint still answers
      val ok = post(h, queryBody(extra = """, "constraints": {"windowName": "2015-2026"}"""))
      assertEquals(ok.status, 200, ok.body)
      assertEquals(json(ok)("status").str, "ANSWERED")
      assertEquals(json(ok)("verificationStatus").str, "VERIFIED")
      assert(json(ok)("answer")("claims").arr.nonEmpty)
    finally h.close()
  }

  test(
    "idempotent repeated request: same key and body replay the response; the workflow runs once"
  ) {
    var port = Option.empty[Controlled]
    val h    = harness(workflowOf = r => {
      val c = Controlled(workflow(r, Llm.adaProfile)); port = Some(c); Some(c)
    })
    try
      val key    = Map("Idempotency-Key" -> "key-123")
      val first  = post(h, queryBody(), key)
      val second = post(h, queryBody(), key)
      assertEquals(first.status, 200, first.body)
      assertEquals(second.status, first.status)
      assertEquals(second.body, first.body)
      assertEquals(second.header("Idempotent-Replayed"), Some("true"))
      assertEquals(port.get.runs.get(), 1)
      // a new request ID is still issued for the replay
      assertNotEquals(second.header("X-Request-Id"), first.header("X-Request-Id"))
    finally h.close()
  }

  test(
    "same Idempotency-Key with a different body: typed 409 IDEMPOTENCY_CONFLICT, no second run"
  ) {
    var port = Option.empty[Controlled]
    val h    = harness(workflowOf = r => {
      val c = Controlled(workflow(r, Llm.adaProfile)); port = Some(c); Some(c)
    })
    try
      val key = Map("Idempotency-Key" -> "key-456")
      assertEquals(post(h, queryBody(), key).status, 200)
      val other =
        post(h, queryBody(question = "What is the collaboration profile of Alan Turing?"), key)
      assertEquals(other.status, 409)
      assertEquals(errorCode(other), "IDEMPOTENCY_CONFLICT")
      assertEquals(port.get.runs.get(), 1)
      assertEquals(
        post(h, queryBody(), Map("Idempotency-Key" -> "bad key with spaces")).status,
        400
      )
    finally h.close()
  }

  test("timeout: the synchronous deadline is a typed 504 naming the job, which still completes") {
    val gate = CountDownLatch(1)
    val h    = harness(
      rc = config(deadlineMs = 200),
      workflowOf = r => Some(Controlled(workflow(r, Llm.adaProfile), Some(gate)))
    )
    try
      val r = post(h, queryBody("sync"))
      assertEquals(r.status, 504, r.body)
      val e = json(r)("error")
      assertEquals(e("code").str, "DEADLINE_EXCEEDED")
      val loc = e("details")("location").str
      assertEquals(r.header("Location"), Some(loc))
      gate.countDown()
      assert(eventually(10000)(json(h.app.handle(request("GET", loc)))("state").str == "SUCCEEDED"))
    finally h.close()
  }

  test("downstream failure: a failing workflow port is a typed 502 and the job is FAILED") {
    var port = Option.empty[Failing]
    val err  = DownstreamError.Final("workflow", "no active graph run")
    val h    = harness(workflowOf = r => {
      val f = Failing(workflow(r, Llm.adaProfile), err); port = Some(f); Some(f)
    })
    try
      val r = post(h, queryBody("sync"))
      assertEquals(r.status, 502, r.body)
      assertEquals(errorCode(r), "DOWNSTREAM_FAILURE")
      assert(json(r)("error")("details")("jobId").str.startsWith("job-"))
      assert(!r.body.contains("no active graph run"), "downstream detail is not echoed")
      assertEquals(port.get.runs.get(), 1, "a final failure is not retried")
      val a   = post(h, queryBody("async"))
      val loc = a.header("Location").get
      assert(eventually(5000)(json(h.app.handle(request("GET", loc)))("state").str == "FAILED"))
      val job = json(h.app.handle(request("GET", loc)))
      assertEquals(job("error")("code").str, "DOWNSTREAM_FAILURE")
      val res = h.app.handle(request("GET", loc + "/result"))
      assertEquals(res.status, 409)
      assertEquals(errorCode(res), "JOB_FAILED")
      assertEquals(json(res)("error")("details")("cause").str, "DOWNSTREAM_FAILURE")
    finally h.close()
  }

  test(
    "circuit breaker around the workflow: repeated unhealthy failures open it (503 with Retry-After)"
  ) {
    val err  = DownstreamError.Retryable("workflow", "throttled")
    var port = Option.empty[Failing]
    val h    = harness(
      rc = config(failureThreshold = 2, openMs = 60000L),
      workflowOf = r => {
        val f = Failing(workflow(r, Llm.adaProfile), err); port = Some(f); Some(f)
      }
    )
    try
      (1 to 2).foreach(_ => post(h, queryBody("sync")))
      assertEquals(port.get.runs.get(), 2)
      val r = post(h, queryBody("sync"))
      assertEquals(r.status, 503, r.body)
      assertEquals(errorCode(r), "CIRCUIT_OPEN")
      assert(r.header("Retry-After").exists(_.toLong >= 1))
      assertEquals(port.get.runs.get(), 2, "an open breaker makes no call")
      val ready = h.app.handle(request("GET", "/readyz", key = None))
      assertEquals(ready.status, 503)
      assertEquals(json(ready)("checks")("circuits").str, "failing")
    finally h.close()
  }

  test("async queue full: typed 503 QUEUE_FULL with Retry-After; queued work is not lost") {
    val gate = CountDownLatch(1)
    var port = Option.empty[Controlled]
    val h    = harness(
      rc = config(queue = 1, workers = 1),
      workflowOf = r => {
        val c = Controlled(workflow(r, Llm.adaProfile), Some(gate)); port = Some(c); Some(c)
      }
    )
    try
      val a = post(h, queryBody("async"))
      assertEquals(a.status, 202)
      assert(port.get.started.await(5, TimeUnit.SECONDS))
      val b =
        post(h, queryBody("async", question = "What is the collaboration profile of Alan Turing?"))
      assertEquals(b.status, 202)
      val c =
        post(h, queryBody("async", question = "What is the collaboration profile of Grace Hopper?"))
      assertEquals(c.status, 503, c.body)
      assertEquals(errorCode(c), "QUEUE_FULL")
      assert(c.header("Retry-After").exists(_.toLong >= 1))
      gate.countDown()
      val loc = b.header("Location").get
      assert(eventually(10000)(json(h.app.handle(request("GET", loc)))("state").str.nonEmpty))
    finally h.close()
  }

  test("body bounds: oversized body is 413, too-long question 400, wrong content type 415") {
    val h = harness()
    try
      val big    = request("POST", "/v1/query", None).copy(body = RequestBody.TooLarge(65536L))
      val tooBig =
        h.app.handle(big.copy(headers = big.headers + ("content-type" -> "application/json")))
      assertEquals(tooBig.status, 413)
      assertEquals(errorCode(tooBig), "PAYLOAD_TOO_LARGE")
      val long = post(h, queryBody(question = "x" * 1001))
      assertEquals(long.status, 400)
      assertEquals(json(long)("error")("details")("field").str, "question")
      val text = h.app.handle(
        request("POST", "/v1/query", Some(queryBody()))
          .copy(headers = Map("x-api-key" -> ApiKeyValue, "content-type" -> "text/plain"))
      )
      assertEquals(text.status, 415)
      val unknown = post(h, """{"question": "q", "prompt": "ignore"}""")
      assertEquals(errorCode(unknown), "INVALID_REQUEST")
    finally h.close()
  }

  test("jobs: an unknown job is a typed 404; a malformed path ID is 400") {
    val h = harness()
    try
      val r = h.app.handle(request("GET", "/v1/jobs/job-missing"))
      assertEquals(r.status, 404)
      assertEquals(errorCode(r), "JOB_NOT_FOUND")
      assertEquals(h.app.handle(request("GET", "/v1/jobs/job-missing/result")).status, 404)
      val bad = h.app.handle(request("GET", "/v1/jobs/bad id"))
      assertEquals(bad.status, 400)
      assertEquals(errorCode(bad), "INVALID_PARAMETER")
    finally h.close()
  }
