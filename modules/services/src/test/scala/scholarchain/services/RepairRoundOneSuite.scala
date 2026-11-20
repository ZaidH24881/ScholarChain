package scholarchain.services

import java.util.concurrent.{CountDownLatch, Executors, TimeUnit}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger, AtomicLong}
import scholarchain.core.config.AuthConfig
import scholarchain.core.YearWindow
import scholarchain.rag.runtime.WorkflowResult
import scholarchain.storage.{Clock, Sleeper}
import TestSupport.*

// Phase 11, work order 14 (repair loop, round 1): one feature test per repaired finding. Each test
// drives the production code (the composition and routes where the behaviour is observable there)
// and fails on the code before the repair.
class RepairRoundOneSuite extends munit.FunSuite:

  // ------------------------------------------------------------------ fixtures

  // Counter IDs; with `failJobIds` set, every 16-byte ID (job and session IDs) throws.
  final class FailingIds extends IdSource:
    private val n               = AtomicLong(0)
    val failJobIds              = AtomicBoolean(false)
    def hex(bytes: Int): String =
      if bytes == 16 && failJobIds.get() then throw IllegalStateException("id source failed")
      String.format(s"%0${bytes * 2}x", java.lang.Long.valueOf(n.incrementAndGet()))

  // A workflow port that holds the first run of `hold` questions until `release`.
  final class Gated(inner: WorkflowPort, hold: String => Boolean) extends WorkflowPort:
    private val counts  = AtomicInteger(0)
    private val claimed = AtomicBoolean(false)
    private val gate    = CountDownLatch(1)
    val started         = CountDownLatch(1)

    def runs: Int       = counts.get()
    def release(): Unit = gate.countDown()

    def workflowVersion: String                 = inner.workflowVersion
    def windows: Vector[(String, YearWindow)]   = inner.windows
    def queryIdOf(s: String, q: String): String = inner.queryIdOf(s, q)
    def run(q: String, s: String, at: String): Either[DownstreamError, WorkflowResult] =
      counts.incrementAndGet()
      if hold(q) && claimed.compareAndSet(false, true) then
        started.countDown()
        val _ = gate.await(10, TimeUnit.SECONDS)
      inner.run(q, s, at)

  // The production composition with injectable IDs, stores, and workflow.
  private def compose(
      rc: scholarchain.core.config.ScholarChainRuntimeConfig = config(),
      ids: IdSource = CountingIds(),
      stores: Option[Stores] = None,
      gate: Fx.Reads => WorkflowPort = r => workflow(r, Llm.adaProfile)
  ): (Composition, Stores) =
    val reads = Fx.Reads()
    val st    = stores.getOrElse(Stores.inMemory(rc, Clock.system))
    val ports = RuntimePorts(
      Some(gate(reads)),
      Some(reads),
      Some(Fx.Hoods(reads, Fx.limitsOf(rc))),
      ragCfg.windows.map(w => (w.name, w.window)),
      ragCfg.defaultWindow
    )
    val c = Composition.build(
      rc,
      ports,
      keySource(),
      st,
      Clock.system,
      Sleeper.thread,
      ids,
      CapturingSink()
    )
    (c, st)

  private def post(body: String, key: Option[String], headers: Map[String, String] = Map.empty) =
    request("POST", "/v1/query", Some(body), headers ++ key.map("Idempotency-Key" -> _))

  private val Trace = "0123456789abcdef0123456789abcdef"

  private def traced(requestId: String, trace: String = Trace): Map[String, String] =
    Map("X-Request-Id" -> requestId, "traceparent" -> s"00-$trace-0123456789abcdef-01")

  // ------------------------------------------------------------------ R5-4

  test("R5-4: an exception inside the run releases the idempotency reservation") {
    val ids    = FailingIds()
    val (c, _) = compose(ids = ids)
    try
      val body = queryBody(extra = """, "sessionId": "sess-r54"""")
      ids.failJobIds.set(true)
      val a = c.app.handle(post(body, Some("r54-key"), traced("req-r54")))
      ids.failJobIds.set(false)
      assertEquals((a.status, errorCode(a)), (500, "INTERNAL_ERROR"), a.body)
      val b = c.app.handle(post(body, Some("r54-key"), traced("req-r54")))
      assertEquals(b.status, 200, s"the key stayed reserved after the 500: ${b.body}")
      assertEquals(b.header("Idempotent-Replayed"), None)
    finally c.close()
  }

  // ------------------------------------------------------------------ R5-2

  test("R5-2: an in-progress reservation is never evicted; only completed records make room") {
    val clock = TestClock(1_000_000L)
    val store = InMemoryIdempotency(2, 60000L, clock)
    val done  = StoredResponse(200, "{}", Vector.empty)
    assertEquals(store.reserve("k1", "h1"), Right(Reservation.Reserved))
    assertEquals(store.reserve("k2", "h2"), Right(Reservation.Reserved))
    assertEquals(store.complete("k2", "h2", done), Right(()))
    clock.advance(10L)
    // full: the completed k2 is evicted, never the in-progress k1 (which expires first)
    assertEquals(store.reserve("k3", "h3"), Right(Reservation.Reserved))
    assertEquals(store.reserve("k1", "h1"), Right(Reservation.InProgress))
    // full of in-progress records: a new key is refused, nothing is evicted
    val refused = store.reserve("k4", "h4")
    assertEquals(refused, Left(DownstreamError.Full("store")))
    val err = refused.left.toOption.get.apiError
    assertEquals(
      (err.code, err.code.status, err.retryAfterSeconds),
      (ErrorCode.QueueFull, 503, Some(1L))
    )
    assertEquals(store.reserve("k1", "h1"), Right(Reservation.InProgress))
    assertEquals(store.reserve("k3", "h3"), Right(Reservation.InProgress))
    // an expired in-progress record does make room
    clock.advance(60000L)
    assertEquals(store.reserve("k4", "h4"), Right(Reservation.Reserved))
  }

  test("R5-2: queued and running jobs are never evicted; a store full of them refuses with 503") {
    val clock                                           = TestClock(1_000_000L)
    val jobs                                            = InMemoryJobStore(2, clock)
    def job(id: String, state: JobState, expires: Long) =
      JobRecord(id, "q", "s", "sync", state, "x", "t", None, None, None, expires)
    assertEquals(jobs.create(job("running", JobState.Running, 1_000_100L)), Right(()))
    assertEquals(jobs.create(job("done", JobState.Succeeded, 1_000_500L)), Right(()))
    assertEquals(jobs.create(job("new", JobState.Queued, 1_000_900L)), Right(()))
    assert(jobs.get("running").toOption.flatten.isDefined, "the running job was evicted")
    assertEquals(jobs.get("done"), Right(None))
    assertEquals(
      jobs.create(job("more", JobState.Queued, 1_000_900L)),
      Left(DownstreamError.Full("store"))
    )
  }

  test(
    "R5-2: a POST whose new key finds only in-progress reservations is the typed 503 QUEUE_FULL"
  ) {
    val rc     = config()
    val clock  = Clock.system
    val stores =
      Stores.inMemory(rc, clock).copy(idempotency = InMemoryIdempotency(1, 60000L, clock))
    var wf     = Option.empty[Gated]
    val (c, _) = compose(
      rc,
      stores = Some(stores),
      gate = r => { val g = Gated(workflow(r, Llm.adaProfile), _ == AdaQuestion); wf = Some(g); g }
    )
    try
      val first = java.util.concurrent.CompletableFuture.supplyAsync(() =>
        c.app.handle(post(queryBody(), Some("busy-1")))
      )
      assert(wf.get.started.await(5, TimeUnit.SECONDS), "the workflow never started")
      val other = c.app.handle(post(queryBody("async"), Some("busy-2")))
      wf.get.release()
      assertEquals((other.status, errorCode(other)), (503, "QUEUE_FULL"), other.body)
      assertEquals(other.header("Retry-After"), Some("1"))
      assert(json(other)("error")("requestId").str.nonEmpty)
      assertEquals(first.get(10, TimeUnit.SECONDS).status, 200)
      assertEquals(wf.get.runs, 1)
    finally c.close()
  }

  // ------------------------------------------------------------------ R5-3

  test("R5-3: query records are keyed by job; the explain record is the latest of the query") {
    val clock   = TestClock(1_000_000L)
    val records = InMemoryQueryRecords(10, clock)
    val (c, st) = compose()
    val real    =
      try
        val answered = c.app.handle(post(queryBody(), None))
        assertEquals(answered.status, 200, answered.body)
        st.records.byJob(json(answered)("jobId").str).toOption.flatten.get
      finally c.close()
    val base = real.copy(queryId = "q1", jobId = "job-a", expiresAtMillis = 2_000_000L)
    val b    = base.copy(jobId = "job-b")
    assertEquals(records.put(base), Right(()))
    assertEquals(records.put(b), Right(()))
    assertEquals(records.byJob("job-a").map(_.map(_.jobId)), Right(Some("job-a")))
    assertEquals(records.byJob("job-b").map(_.map(_.jobId)), Right(Some("job-b")))
    assertEquals(records.get("q1").map(_.map(_.jobId)), Right(Some("job-b")))
  }

  test("R5-3: a job's result stays its own after a later job of the same session and question") {
    val (c, _) = compose()
    try
      val session = """, "sessionId": "sess-r53""""
      val other   = ragCfg.windows.map(_.name).find(_ != "2015-2026").get
      val a       = c.app.handle(post(queryBody(extra = session), None))
      val b       = c.app.handle(
        post(queryBody(extra = session + s""", "constraints": {"windowName": "$other"}"""), None)
      )
      assertEquals((a.status, b.status), (200, 200), b.body)
      val jobA = json(a)("jobId").str
      assertNotEquals(jobA, json(b)("jobId").str)
      assertEquals(json(a)("queryId").str, json(b)("queryId").str, "same session and question")
      val again = c.app.handle(request("GET", s"/v1/jobs/$jobA/result"))
      assertEquals(again.status, 200, again.body)
      assertEquals(json(again)("jobId").str, jobA, again.body)
      assertEquals(json(again)("status").str, json(a)("status").str)
      assertEquals(again.body, a.body)
    finally c.close()
  }

  // ------------------------------------------------------------------ R5-6

  test("R5-6: a replayed 504 names the replaying request's requestId and traceId") {
    var wf     = Option.empty[Gated]
    val (c, _) = compose(
      config(deadlineMs = 300),
      gate = r => { val g = Gated(workflow(r, Llm.adaProfile), _ == AdaQuestion); wf = Some(g); g }
    )
    try
      val first = c.app.handle(post(queryBody(), Some("r56-key"), traced("req-first")))
      assertEquals((first.status, errorCode(first)), (504, "DEADLINE_EXCEEDED"), first.body)
      assertEquals(json(first)("error")("requestId").str, "req-first")
      val trace = "fedcba9876543210fedcba9876543210"
      val again = c.app.handle(post(queryBody(), Some("r56-key"), traced("req-second", trace)))
      wf.get.release()
      assertEquals(again.status, 504, again.body)
      assertEquals(again.header("Idempotent-Replayed"), Some("true"))
      assertEquals(again.header("Location"), first.header("Location"))
      val err = json(again)("error")
      assertEquals((err("requestId").str, err("traceId").str), ("req-second", trace))
      assertEquals(again.header("X-Request-Id"), Some("req-second"))
      assertEquals(err("details"), json(first)("error")("details"), "everything else is replayed")
      assertEquals(wf.get.runs, 1)
    finally c.close()
  }

  test("R5-6: IdempotentReplay.rebind rewrites only an error body's IDs") {
    val ctx = RequestContext("req-new", "t" * 32, "s" * 16, 0L)
    val ok  = """{"jobId":"job-1","requestId":"req-old"}"""
    assertEquals(IdempotentReplay.rebind(200, ok, ctx), ok)
    val err  = """{"error":{"code":"DEADLINE_EXCEEDED","requestId":"req-old","traceId":"x"}}"""
    val back = ujson.read(IdempotentReplay.rebind(504, err, ctx))
    assertEquals(back("error")("requestId").str, "req-new")
    assertEquals(back("error")("traceId").str, "t" * 32)
    assertEquals(back("error")("code").str, "DEADLINE_EXCEEDED")
  }

  // ------------------------------------------------------------------ B04-6

  private val Arn = "arn:aws:secretsmanager:us-east-2:000000000000:secret:services-key-AbCdEf"

  test("B04-6: a placeholder Secrets Manager secret is refused at startup, like EnvKeySource") {
    val auth = AuthConfig("X-Api-Key", "SCHOLARCHAIN_API_KEY", Some(Arn), 300000L)
    Vector("CHANGE_ME", "changeme", "...", "\"real-looking\"", "'quoted'", "   ").foreach { v =>
      val src = ApiKeySources.fromConfig(auth, _ => None, _ => Right(v), TestClock(1L))
      assert(src.isLeft, s"the placeholder secret '$v' was accepted")
    }
    assert(
      ApiKeySources.fromConfig(auth, _ => None, _ => Right(ApiKeyValue), TestClock(1L)).isRight
    )
  }

  test("B04-6: a placeholder never authenticates, at first read or on refresh") {
    val req   = request("GET", "/v1/jobs/j", key = Some("CHANGE_ME"))
    val first = SecretsManagerKeySource(Arn, 1000L, _ => Right("CHANGE_ME"), TestClock(1L))
    assertEquals(Authenticator(KeyHeader, first).check(req), AuthOutcome.Unavailable)
    assertEquals(Authenticator(KeyHeader, first).ready, false)
    val clock = TestClock(1L)
    var value = ApiKeyValue
    val src   = SecretsManagerKeySource(Arn, 1000L, _ => Right(value), clock)
    val auth  = Authenticator(KeyHeader, src)
    assertEquals(auth.check(request("GET", "/v1/jobs/j")), AuthOutcome.Allowed)
    value = "CHANGE_ME"
    clock.advance(2000L)
    assertEquals(auth.check(req), AuthOutcome.Denied, "the placeholder replaced the key on refresh")
    assertEquals(auth.check(request("GET", "/v1/jobs/j")), AuthOutcome.Allowed, "last good key")
  }

  // ------------------------------------------------------------------ B04-5 and R5-1

  test("B04-5: after the TTL a failing refresh backs off instead of being retried per request") {
    val calls = AtomicInteger(0)
    val clock = TestClock(1_000_000L)
    val src   = SecretsManagerKeySource(
      Arn,
      1000L,
      _ => if calls.incrementAndGet() == 1 then Right(ApiKeyValue) else Left("ThrottlingException"),
      clock,
      Some(RetryPolicy(3, 100L, 400L))
    )
    val auth = Authenticator(KeyHeader, src)
    val req  = request("GET", "/v1/jobs/j")
    assertEquals(auth.check(req), AuthOutcome.Allowed)
    clock.advance(2000L)
    (1 to 5).foreach(_ => assertEquals(auth.check(req), AuthOutcome.Allowed, "last good key"))
    assertEquals(calls.get(), 2, "one refresh attempt for five requests at one instant")
    clock.advance(99L)
    assertEquals(auth.check(req), AuthOutcome.Allowed)
    assertEquals(calls.get(), 2, "still inside the first backoff (100 ms)")
    clock.advance(1L)
    assertEquals(auth.check(req), AuthOutcome.Allowed)
    assertEquals(calls.get(), 3, "retried after the backoff")
    clock.advance(199L)
    assertEquals(auth.check(req), AuthOutcome.Allowed)
    assertEquals(calls.get(), 3, "the second backoff doubles (200 ms)")
  }

  test("R5-1: the Secrets Manager read runs outside the lock; other requests keep the last key") {
    val clock                                   = TestClock(1_000_000L)
    val calls                                   = AtomicInteger(0)
    val inFetch                                 = CountDownLatch(1)
    val unblock                                 = CountDownLatch(1)
    val fetch: String => Either[String, String] = _ =>
      if calls.incrementAndGet() == 1 then Right(ApiKeyValue)
      else
        inFetch.countDown()
        val _ = unblock.await(10, TimeUnit.SECONDS)
        Right(ApiKeyValue)
    val src  = SecretsManagerKeySource(Arn, 1000L, fetch, clock)
    val auth = Authenticator(KeyHeader, src)
    val req  = request("GET", "/v1/jobs/j")
    assertEquals(auth.check(req), AuthOutcome.Allowed)
    clock.advance(2000L)
    val pool = Executors.newSingleThreadExecutor()
    try
      val task: java.util.concurrent.Callable[AuthOutcome] = () => auth.check(req)
      val slow                                             = pool.submit(task)
      assert(inFetch.await(5, TimeUnit.SECONDS), "the refresh never started")
      val t0 = System.nanoTime()
      assertEquals(auth.check(req), AuthOutcome.Allowed)
      val ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)
      assert(ms < 1000, s"a request waited $ms ms behind the slow refresh")
      assertEquals(calls.get(), 2, "one refresh in flight at a time")
      unblock.countDown()
      assertEquals(slow.get(5, TimeUnit.SECONDS), AuthOutcome.Allowed)
    finally
      unblock.countDown()
      pool.shutdownNow()
  }

  // ------------------------------------------------------------------ R5-5

  test("R5-5: readiness answers within its timeout when a check hangs") {
    val pool    = Executors.newFixedThreadPool(2)
    val release = CountDownLatch(1)
    try
      val readiness = Readiness(
        Vector(
          "hangs" -> (() => { val _ = release.await(30, TimeUnit.SECONDS); true }),
          "fine"  -> (() => true)
        ),
        200L,
        pool
      )
      val t0  = System.nanoTime()
      val out = readiness.run()
      val ms  = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)
      assertEquals(out, Vector("hangs" -> false, "fine" -> true))
      assert(ms < 2000, s"readiness took $ms ms")
    finally
      release.countDown()
      pool.shutdownNow()
  }

  test("R5-5: /readyz is 503 within the downstream timeout when the key source hangs") {
    val release = CountDownLatch(1)
    val hanging = new ApiKeySource:
      val kind                                 = "hanging"
      def current(): Either[String, KeyDigest] =
        val _ = release.await(30, TimeUnit.SECONDS)
        Right(KeyDigest.of(ApiKeyValue))
    val h = harness(config(), keys = hanging)
    try
      val t0 = System.nanoTime()
      val r  = h.app.handle(request("GET", "/readyz", key = None))
      val ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)
      assertEquals(r.status, 503, r.body)
      assertEquals(json(r)("checks")("auth").str, "failing")
      val bound = baseConfig.core.operations.downstreamTimeoutMs
      assert(ms < bound + 1500, s"/readyz took $ms ms (bound $bound ms)")
    finally
      release.countDown()
      h.close()
  }
