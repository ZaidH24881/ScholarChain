package scholarchain.tests.adversarial

import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import scholarchain.core.config.{AuthConfig, ServiceRole}
import scholarchain.services.*
import scholarchain.storage.NeighbourhoodReads
import SvcAdv.*

/**
 * Work order 08, category 19: API authentication, authorization (the role filter), malformed
 * bodies, oversized bodies, wrong content types, and deadline and downstream timeouts. Findings
 * B04-5 and B04-6 (`work-order-04-report.md`), C02-2 (`repair-log.md`), and the "body read before
 * authentication" note of `dependency-review.md` are asserted where they are observable.
 */
class ServiceAuthAdversarialSuite extends munit.FunSuite:

  private val Arn = "arn:aws:secretsmanager:us-east-2:000000000000:secret:adv-api-key-AbCdEf"

  /** The error body without the per-request IDs, for comparing two refusals. */
  private def shape(r: ApiResponse): (Int, ujson.Value) =
    val e = json(r)("error").obj.clone()
    e.remove("requestId")
    e.remove("traceId")
    (r.status, ujson.Obj.from(e))

  private def gated() = GatedWorkflow(ragWorkflow(), _ => false)

  private def secrets(fetch: String => Either[String, String], ttlMs: Long, clock: StepClock) =
    SecretsManagerKeySource(Arn, ttlMs, fetch, clock)

  // ------------------------------------------------------------------ authentication

  test("19. a missing, wrong, longer, shorter, or empty key is one identical 401 with no hint") {
    using(harness()) { h =>
      val keys = Vector(
        None,
        Some("wrong"),
        Some(ApiKeyValue + "x"),
        Some(ApiKeyValue.dropRight(1)),
        Some(""),
        Some(ApiKeyValue.toUpperCase)
      )
      val outs = keys.map(k => h.app.handle(request("GET", "/v1/jobs/job-x", key = k)))
      outs.foreach(o => assertEquals(o.status, 401, o.body))
      assertEquals(outs.map(shape).distinct.size, 1, outs.map(_.body).mkString("\n"))
      outs.foreach(o => assert(!o.body.contains(ApiKeyValue.take(10)), o.body))
      assertEquals(h.app.handle(request("GET", "/v1/jobs/job-x")).status, 404)
    }
  }

  test("19. B04-6: a Secrets Manager secret that is a placeholder is refused at startup") {
    val auth                 = AuthConfig("X-Api-Key", "SCHOLARCHAIN_API_KEY", Some(Arn), 300000L)
    val refusedAsPlaceholder = Vector("CHANGE_ME", "changeme", "...", "\"real-looking\"").filter {
      v =>
        ApiKeySources.fromConfig(auth, _ => None, _ => Right(v), StepClock(1L)).isRight
    }
    assertEquals(
      refusedAsPlaceholder,
      Vector.empty[String],
      "these placeholder secrets were accepted as the live API key (EnvKeySource refuses them)"
    )
  }

  test("19. B04-6: a placeholder secret never authenticates a request that presents it") {
    val src = secrets(_ => Right("CHANGE_ME"), 300000L, StepClock(1L))
    using(harness(keys = src)) { h =>
      val r = h.app.handle(request("GET", "/v1/jobs/job-x", key = Some("CHANGE_ME")))
      assert(
        r.status == 401 || r.status == 503,
        s"a request presenting CHANGE_ME was authenticated: ${r.status} ${r.body}"
      )
      val ready = h.app.handle(request("GET", "/readyz", key = None))
      assertEquals(ready.status, 503, ready.body)
    }
  }

  test(
    "19. Secrets Manager down before the first read: 503 NOT_READY with Retry-After, never 200"
  ) {
    val calls = AtomicInteger(0)
    val src   = secrets(
      _ => {
        calls.incrementAndGet()
        Left("ThrottlingException")
      },
      300000L,
      StepClock(1L)
    )
    using(harness(keys = src)) { h =>
      val r = h.app.handle(request("GET", "/v1/jobs/job-x"))
      assertEquals(r.status, 503, r.body)
      assertEquals(errorCode(r), "NOT_READY")
      assertEquals(r.header("Retry-After"), Some("1"))
      val anon = h.app.handle(request("GET", "/v1/jobs/job-x", key = None))
      assertEquals(anon.status, 503, anon.body)
      assertEquals(h.app.handle(request("GET", "/readyz", key = None)).status, 503)
      assert(calls.get() >= 1)
    }
  }

  test("19. B04-5: after the cache TTL, a failing refresh is not retried by every request") {
    val calls = AtomicInteger(0)
    val clock = StepClock(1_790_000_000_000L)
    val src   = secrets(
      _ => if calls.incrementAndGet() == 1 then Right(ApiKeyValue) else Left("ThrottlingException"),
      1000L,
      clock
    )
    using(harness(keys = src, clock = clock)) { h =>
      assertEquals(h.app.handle(request("GET", "/v1/jobs/job-x")).status, 404)
      clock.advance(2000L)
      val outs = (1 to 5).map(_ => h.app.handle(request("GET", "/v1/jobs/job-x")))
      // The last good key keeps working while the refresh fails (documented behaviour).
      outs.foreach(o => assertEquals(o.status, 404, o.body))
      assert(
        calls.get() <= 2,
        s"${calls.get()} Secrets Manager calls for 6 requests at one instant: every request " +
          "retried the failed refresh inside the authenticator's lock"
      )
    }
  }

  // ------------------------------------------------------------------ authorization (roles)

  // Every /v1 route: its name, method, a path that binds it, and the error code that only its
  // handler gives for the request (Phase 15, prep-interfaces section 2).
  private val v1Routes = Vector(
    ("query", "POST", "/v1/query", "INVALID_REQUEST"),
    ("job", "GET", "/v1/jobs/job-x", "JOB_NOT_FOUND"),
    ("job-result", "GET", "/v1/jobs/job-x/result", "JOB_NOT_FOUND"),
    ("evidence", "GET", "/v1/evidence/ev-x", "EVIDENCE_NOT_FOUND"),
    ("graph-node", "GET", "/v1/graph/nodes/openalex:X9", "NODE_NOT_FOUND"),
    ("graph-neighbors", "GET", "/v1/graph/nodes/openalex:X9/neighbors", "NODE_NOT_FOUND"),
    ("explain", "GET", "/v1/explain/q-x", "QUERY_NOT_FOUND")
  )

  // The routes of each deployed role. Literals, so a wider `RouteTable.serves` fails here.
  private val deployed = Vector(
    ServiceRole.Query    -> Set("query", "job", "job-result"),
    ServiceRole.Graph    -> Set("graph-node", "graph-neighbors"),
    ServiceRole.Evidence -> Set("evidence", "explain")
  )

  private val methods = Vector("GET", "POST", "PUT", "DELETE", "HEAD")

  private def call(method: String, path: String, key: Option[String] = Some(ApiKeyValue)) =
    request(method, path, Option.when(method == "POST" || method == "PUT")("{}"), key = key)

  /** A refusal with its header names, so a header such as Allow cannot tell two refusals apart. */
  private def refusal(r: ApiResponse): (Int, ujson.Value, Vector[String]) =
    val (status, error) = shape(r)
    (status, error, r.headers.map(_._1.toLowerCase(java.util.Locale.ROOT)).sorted)

  test("19. another role's route is the same typed 404 as a path that does not exist") {
    assertEquals(
      v1Routes.map(_._1).toSet,
      RouteTable.all.filter(_.path.startsWith("/v1")).map(_.name).toSet,
      "a /v1 route is missing from this suite"
    )
    // A graph with no nodes: the graph routes are composed, so they reach their own 404.
    val noNodes: NeighbourhoodReads = _ => Right(None)
    deployed.foreach { (role, own) =>
      using(harness(config(role = role), hoods = Some(noNodes))) { h =>
        val unknown = methods.map(m => m -> h.app.handle(call(m, "/v1/no-such-route"))).toMap
        unknown.values.foreach { u =>
          assertEquals((u.status, errorCode(u)), (404, "NOT_FOUND"), u.body)
        }
        assertEquals(unknown.values.map(refusal).toSet.size, 1)
        v1Routes.foreach { (name, method, path, code) =>
          val clue = s"${role.wire} $name"
          if own(name) then
            // The role's own routes still answer, and only with their own method.
            assertEquals(errorCode(h.app.handle(call(method, path))), code, clue)
            methods.filterNot(_ == method).foreach { m =>
              val wrong = h.app.handle(call(m, path))
              assertEquals(wrong.status, 405, s"$clue $m ${wrong.body}")
              assertEquals(wrong.header("Allow"), Some(method), s"$clue $m")
            }
          else
            methods.foreach { m =>
              val r = h.app.handle(call(m, path))
              assertEquals(refusal(r), refusal(unknown(m)), s"$clue $m ${r.body}")
            }
        }
        if role == ServiceRole.Query then
          assertEquals(h.app.handle(post(queryBody("async"))).status, 202)
        else
          val r = h.app.handle(post(queryBody("async")))
          assertEquals(refusal(r), refusal(unknown("POST")), s"${role.wire} ${r.body}")
      }
    }
  }

  test("19. an unauthenticated caller learns nothing about which routes exist") {
    deployed.foreach { (role, _) =>
      using(harness(config(role = role))) { h =>
        Vector(None, Some("wrong")).foreach { key =>
          val paths = v1Routes.map(_._3) :+ "/v1/no-such-route"
          val reqs  = (for
            p <- paths
            m <- methods
          yield call(m, p, key)) ++ Vector(
            request("POST", "/v1/query", Some(queryBody()), key = key),
            request("GET", "/metrics", key = key)
          )
          val outs = reqs.map(r => r -> h.app.handle(r))
          outs.foreach { (r, o) =>
            assertEquals(o.status, 401, s"${role.wire} ${r.method} ${r.path} ${o.body}")
          }
          assertEquals(outs.map((_, o) => refusal(o)).distinct.size, 1, role.wire)
        }
        assertEquals(h.app.handle(request("GET", "/healthz", key = None)).status, 200)
      }
    }
  }

  test("19. the query role's jobs routes need the key even for a job that exists and finished") {
    using(harness(config(role = ServiceRole.Query))) { h =>
      val accepted = h.app.handle(post(queryBody("async")))
      assertEquals(accepted.status, 202, accepted.body)
      val jobId = json(accepted)("jobId").str
      val path  = s"/v1/jobs/$jobId"
      val end   = System.currentTimeMillis() + 3000
      var state = ""
      while state != "SUCCEEDED" && System.currentTimeMillis() < end do
        state = json(h.app.handle(request("GET", path)))("state").str
        if state != "SUCCEEDED" then Thread.sleep(20)
      assertEquals(state, "SUCCEEDED")
      assertEquals(h.app.handle(request("GET", s"$path/result")).status, 200)
      val unknown = h.app.handle(request("GET", "/v1/no-such-route", key = None))
      for
        p   <- Vector(path, s"$path/result")
        key <- Vector(None, Some("wrong"), Some(""), Some(ApiKeyValue + "x"))
      do
        val r = h.app.handle(request("GET", p, key = key))
        assertEquals(r.status, 401, s"$p ${r.body}")
        assertEquals(refusal(r), refusal(unknown), s"$p ${r.body}")
        assert(!r.body.contains(jobId), r.body)
    }
  }

  // ------------------------------------------------------------------ malformed bodies

  test("19. malformed JSON bodies are typed 400 or 422 errors and never start a workflow") {
    val wf = gated()
    using(harness(workflow = Some(wf))) { h =>
      def bytes(b: Array[Byte]): ApiResponse =
        h.app.handle(
          ApiRequest(
            "POST",
            "/v1/query",
            Map.empty,
            Map("x-api-key" -> ApiKeyValue, "content-type" -> "application/json"),
            if b.isEmpty then RequestBody.Empty else RequestBody.Bytes(b)
          )
        )
      def text(s: String): ApiResponse = bytes(s.getBytes(StandardCharsets.UTF_8))
      val cases                        = Vector(
        "{"                                                            -> "INVALID_JSON",
        ""                                                             -> "INVALID_JSON",
        """{"question": "q",}"""                                       -> "INVALID_JSON",
        "[]"                                                           -> "INVALID_REQUEST",
        "null"                                                         -> "INVALID_REQUEST",
        "\"What is Ada's profile?\""                                   -> "INVALID_REQUEST",
        """{"question": 5}"""                                          -> "INVALID_REQUEST",
        """{"question": "   "}"""                                      -> "INVALID_REQUEST",
        """{"question": "q", "mode": "SYNC"}"""                        -> "INVALID_REQUEST",
        """{"question": "q", "debug": true}"""                         -> "INVALID_REQUEST",
        """{"question": "q", "sessionId": "../../etc/passwd"}"""       -> "INVALID_REQUEST",
        """{"question": "q", "constraints": []}"""                     -> "INVALID_REQUEST",
        """{"question": "q", "constraints": {"institution": "x"}}"""   -> "UNSUPPORTED_CONSTRAINT",
        """{"question": "q", "constraints": {"windowName": "1066"}}""" -> "UNSUPPORTED_CONSTRAINT",
        s"""{"question": "${"q" * 1001}"}"""                           -> "INVALID_REQUEST"
      )
      val wrong = cases.flatMap { (body, code) =>
        val r = text(body)
        Option.when(errorCode(r) != code)(s"${body.take(40)} -> ${r.status} ${errorCode(r)}")
      }
      assertEquals(wrong, Vector.empty[String])
      val invalidUtf8 = bytes(Array(0xff.toByte, 0xfe.toByte, '{'.toByte))
      assertEquals(errorCode(invalidUtf8), "INVALID_JSON")
      val nested = bytes(("[" * 20000 + "]" * 20000).getBytes(StandardCharsets.US_ASCII))
      assertEquals(nested.status, 400, nested.body)
      assertEquals(wf.total, 0)
    }
  }

  test("19. a wrong or missing Content-Type is 415 before the body is parsed, and runs nothing") {
    val wf = gated()
    using(harness(workflow = Some(wf))) { h =>
      val types = Vector(
        Some("text/plain"),
        Some("application/jsonx"),
        Some("application/x-www-form-urlencoded"),
        Some("application/json-seq"),
        Some("multipart/form-data; boundary=x"),
        None
      )
      types.foreach { ct =>
        val r =
          h.app.handle(request("POST", "/v1/query", Some("{not json"), contentType = ct))
        assertEquals((r.status, errorCode(r)), (415, "UNSUPPORTED_MEDIA_TYPE"), s"$ct ${r.body}")
      }
      val ok = h.app.handle(
        request(
          "POST",
          "/v1/query",
          Some(queryBody("async")),
          contentType = Some("Application/JSON; charset=utf-8")
        )
      )
      assertEquals(ok.status, 202, ok.body)
      assert(wf.total <= 1)
    }
  }

  // ------------------------------------------------------------------ oversized bodies (socket)

  private val Limit = 4096L

  private def head(extra: String, key: Boolean = true): String =
    val k = if key then s"$KeyHeader: $ApiKeyValue\r\n" else ""
    s"POST /v1/query HTTP/1.1\r\nHost: 127.0.0.1\r\n${k}Content-Type: application/json\r\n$extra\r\n"

  test("19. an oversized Content-Length body is a typed 413 that closes the connection") {
    using(harness()) { h =>
      withServer(h.app, Limit) { port =>
        val body = Array.fill[Byte](10000)('a'.toByte)
        val r    = raw(port, head("Content-Length: 10000\r\n"), body, 3000)
        assertEquals(r.status, Some(413), s"${r.head} ${r.failure}")
        assert(r.body.contains("PAYLOAD_TOO_LARGE"), r.body)
        assert(r.head.toLowerCase.contains("connection: close"), r.head)
      }
    }
  }

  test("19. C02-2: an oversized chunked body is a typed 413 PAYLOAD_TOO_LARGE") {
    using(harness()) { h =>
      withServer(h.app, Limit) { port =>
        val chunk = "400\r\n" + ("a" * 1024) + "\r\n"
        val body  = (chunk * 8 + "0\r\n\r\n").getBytes(StandardCharsets.US_ASCII)
        val r     = raw(port, head("Transfer-Encoding: chunked\r\n"), body, 3000)
        assertEquals(r.status, Some(413), s"no typed 413; head='${r.head}' failure='${r.failure}'")
        assert(r.body.contains("PAYLOAD_TOO_LARGE"), r.body)
      }
    }
  }

  test("19. an unauthenticated POST is refused without waiting for its body") {
    using(harness()) { h =>
      withServer(h.app, Limit) { port =>
        val started = System.nanoTime()
        val partial = Array.fill[Byte](10)('{'.toByte)
        val r       = raw(port, head("Content-Length: 1000\r\n", key = false), partial, 1500)
        val ms      = (System.nanoTime() - started) / 1000000L
        assertEquals(
          r.status,
          Some(401),
          s"no 401 within $ms ms without the body (the body is read before authentication); " +
            s"failure='${r.failure}'"
        )
      }
    }
  }

  // ------------------------------------------------------------------ deadlines and timeouts

  test("19. a sync query past the deadline is 504 DEADLINE_EXCEEDED, and its job still finishes") {
    val wf = GatedWorkflow(ragWorkflow(), _ == AdaQuestion)
    using(harness(config(deadlineMs = 300), workflow = Some(wf))) { h =>
      val r = h.app.handle(post(queryBody()))
      assertEquals(r.status, 504, r.body)
      assertEquals(errorCode(r), "DEADLINE_EXCEEDED")
      val d     = json(r)("error")("details")
      val jobId = d("jobId").str
      assertEquals(r.header("Location"), Some(s"/v1/jobs/$jobId"))
      assertEquals(d("deadlineMs").num, 300.0)
      wf.release()
      val end   = System.currentTimeMillis() + 3000
      var state = ""
      while state != "SUCCEEDED" && System.currentTimeMillis() < end do
        state = json(h.app.handle(request("GET", s"/v1/jobs/$jobId")))("state").str
        if state != "SUCCEEDED" then Thread.sleep(20)
      assertEquals(state, "SUCCEEDED")
      assertEquals(h.app.handle(request("GET", s"/v1/jobs/$jobId/result")).status, 200)
    }
  }

  test("19. a job-store read that hangs past the downstream timeout is 504 DOWNSTREAM_TIMEOUT") {
    val rc      = config(downstreamTimeoutMs = 100)
    val hanging = new JobStore:
      private val inner          = InMemoryJobStore(100, scholarchain.storage.Clock.system)
      def create(job: JobRecord) = inner.create(job)
      def update(jobId: String)(f: JobRecord => JobRecord)               = inner.update(jobId)(f)
      def get(jobId: String): Either[DownstreamError, Option[JobRecord]] =
        Thread.sleep(2000)
        inner.get(jobId)
    val base   = Stores.inMemory(rc, scholarchain.storage.Clock.system)
    val stores = base.copy(jobs = hanging)
    using(harness(rc, stores = Some(stores))) { h =>
      val t0 = System.nanoTime()
      val r  = h.app.handle(request("GET", "/v1/jobs/job-x"))
      val ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)
      assertEquals(r.status, 504, r.body)
      assertEquals(errorCode(r), "DOWNSTREAM_TIMEOUT")
      assertEquals(json(r)("error")("details")("port").str, "store")
      assert(ms < 1500, s"took $ms ms")
    }
  }
