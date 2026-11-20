package scholarchain.services

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.{CompletableFuture, CountDownLatch, Executors, TimeUnit}
import java.util.concurrent.atomic.AtomicInteger
import scholarchain.core.config.AuthConfig
import scholarchain.rag.runtime.{ProcessSpendCap, Read, ServingRun}
import scholarchain.storage.*
import scholarchain.storage.fake.InMemoryKeyValueStore
import scholarchain.storage.local.LocalStandIn
import TestSupport.*

// Phase 11, work order 27 (human rulings 3, 4, 5, 6, 9, 10): one feature test per required item.
// Each drives the production composition, routes, stores, or startup, and fails on the code
// before the change.
class RulingsRoundTwoSuite extends munit.FunSuite:

  // ------------------------------------------------------------------ fixtures

  private val RunA = Fx.Run
  private val RunB = "run-" + "b" * 32

  // The storage active-run pointers and load states (work order 25) over the storage in-memory
  // key-value store: the production `ActiveRunPointers.agreedRun` and `served` logic.
  final class RunStores:
    private val names   = TableNames("svc-test-")
    private val schemas =
      LocalStandIn.runtimeSchemas(names).fold(e => throw AssertionError(e.message), identity)
    private val kv      = InMemoryKeyValueStore(schemas)
    private val retrier =
      Retrier(RetrySettings(1, 1L, 1L, 1000L), Clock.system, Sleeper.thread, java.util.Random(0L))
    private val table =
      names
        .physical(RuntimeTableSpecs.ArtifactRegistry.logical)
        .fold(e => throw AssertionError(e), identity)
    val pointers = ActiveRunPointers(kv, names, retrier, Clock.system)

    private def ok[A](e: Either[StorageError, A]): A = e.fold(x => fail(x.message), identity)

    def point(t: RunTarget, run: String): Unit =
      val a = ActiveRun(
        t,
        run,
        s"lm-$run",
        "lh",
        1L,
        PointerMove.Advance,
        "2026-11-20T00:00:00Z",
        None,
        None
      )
      ok(kv.put(table, pointers.toItem(a, pointers.Active), None))

    def complete(t: RunTarget, run: String): Unit =
      ok(pointers.states.begin(t, run, s"lm-$run", 10L))
      val _ = ok(pointers.states.finish(t, run, s"lm-$run", 10L, 10L, None))

    def loading(t: RunTarget, run: String): Unit =
      val _ = ok(pointers.states.begin(t, run, s"lm-$run", 10L))

    // Every store serves run `run`, COMPLETE.
    def allServe(run: String): Unit =
      Vector(RunTarget.Neptune, RunTarget.DynamoDb).foreach { t =>
        point(t, run)
        complete(t, run)
      }
      complete(RunTarget.VectorManifest, run)

    def agreed: () => Either[StorageError, String] = () => pointers.agreedRun(Vector.empty)

  // Fixture reads whose active run comes from the storage pointers (the rag local-runtime port
  // resolves its runs the same way: `scope` for the graph, `ServingRun.agreed` for a question).
  final class PointerReads(p: ActiveRunPointers) extends Fx.Reads:
    override def graphRunId: Read[String] = p.scope(RunTarget.Neptune).map(_.runId)
    override def servingRun: Read[String] = ServingRun.agreed(p)

  private def readyz(h: Harness): ApiResponse = h.app.handle(request("GET", "/readyz", key = None))

  // ------------------------------------------------------------------ ruling 3: readiness

  test("ruling 3: /readyz is 200 only when graph, DynamoDB, and vector manifest agree on a run") {
    val rs = RunStores()
    val h  = harness(activeRun = Some(rs.agreed))
    try
      // no run at all
      val none = readyz(h)
      assertEquals(none.status, 503, none.body)
      assertEquals(json(none)("checks")("run").str, "failing")
      rs.allServe(RunA)
      val ready = readyz(h)
      assertEquals(ready.status, 200, ready.body)
      assertEquals(json(ready)("checks")("run").str, "ok")
      // DynamoDB moves to another COMPLETE run: the stores disagree
      rs.point(RunTarget.DynamoDb, RunB)
      rs.complete(RunTarget.DynamoDb, RunB)
      val mismatch = readyz(h)
      assertEquals(mismatch.status, 503, mismatch.body)
      assertEquals(json(mismatch)("status").str, "not_ready")
      assertEquals(json(mismatch)("checks")("run").str, "failing")
      // a fixed check name only: no run ID, store, or configuration in the body
      Vector(RunA, RunB, "run-", "neptune", "dynamodb", "s3-vectors", "MISMATCH").foreach { s =>
        assert(!mismatch.body.contains(s), s"/readyz exposes '$s': ${mismatch.body}")
      }
    finally h.close()
  }

  test("ruling 3: /readyz is 503 while a store's load is in flight, and while vectors disagree") {
    val rs = RunStores()
    val h  = harness(activeRun = Some(rs.agreed))
    try
      rs.allServe(RunA)
      assertEquals(readyz(h).status, 200)
      // a load of run B begins on the graph: its rows may be partly rewritten
      rs.loading(RunTarget.Neptune, RunB)
      assertEquals(readyz(h).status, 503)
      rs.complete(RunTarget.Neptune, RunA)
      assertEquals(readyz(h).status, 200)
      // the vector manifest is COMPLETE for another run
      rs.complete(RunTarget.VectorManifest, RunB)
      val r = readyz(h)
      assertEquals(r.status, 503, r.body)
      assertEquals(json(r)("checks")("run").str, "failing")
    finally h.close()
  }

  // ------------------------------------------------------------------ ruling 4: fail closed

  test("ruling 4: a partially loaded run is 503 RUN_NOT_COMPLETE on query and graph routes") {
    val rs = RunStores()
    rs.allServe(RunA)
    val llm = Llm.adaProfile
    val h   = harness(
      workflowOf = r => Some(workflow(r, llm)),
      newReads = () => PointerReads(rs.pointers),
      activeRun = Some(rs.agreed)
    )
    try
      val before = h.app.handle(request("POST", "/v1/query", Some(queryBody())))
      assertEquals(before.status, 200, before.body)
      val calls = llm.requests.size
      // the graph load of run B starts and stops part-way (LOADING, then INCOMPLETE)
      rs.loading(RunTarget.Neptune, RunB)
      val _       = rs.pointers.states.finish(RunTarget.Neptune, RunB, s"lm-$RunB", 10L, 4L, None)
      val headers = Map("X-Request-Id" -> "req-partial")
      val q       = h.app.handle(request("POST", "/v1/query", Some(queryBody()), headers = headers))
      assertEquals((q.status, errorCode(q)), (503, "RUN_NOT_COMPLETE"), q.body)
      val err = json(q)("error")
      assertEquals(err("requestId").str, "req-partial")
      assert(err("traceId").str.nonEmpty)
      assertEquals(q.header("X-Request-Id"), Some("req-partial"))
      // never partial data: no answer, no evidence, no run ID, and no model call
      Vector("answer", "evidenceIds", RunA, RunB).foreach(s => assert(!q.body.contains(s), q.body))
      assertEquals(llm.requests.size, calls, "the model was called for a run that is not served")
      val g = h.app.handle(request("GET", s"/v1/graph/nodes/${Fx.Ada.id}/neighbors"))
      assertEquals((g.status, errorCode(g)), (503, "RUN_NOT_COMPLETE"), g.body)
      assert(!g.body.contains("items"), g.body)
      assertEquals(readyz(h).status, 503)
      // an async job of the partial run fails with the typed cause
      val a   = h.app.handle(request("POST", "/v1/query", Some(queryBody("async"))))
      val job = json(a)("jobId").str
      assert(eventually(5000)(h.stores.jobs.get(job).toOption.flatten.exists(_.state.finished)))
      val res = h.app.handle(request("GET", s"/v1/jobs/$job/result"))
      assertEquals(errorCode(res), "JOB_FAILED")
      assertEquals(json(res)("error")("details")("cause").str, "RUN_NOT_COMPLETE")
    finally h.close()
  }

  test("ruling 4: NO_ACTIVE_RUN and RUN_MISMATCH are 503 with their codes; other errors are not") {
    val cases = Vector(
      StorageError.NoActiveRun("neptune") -> "NO_ACTIVE_RUN",
      StorageError.RunNotComplete("dynamodb", Some(RunA), Some(RunB), Some("LOADING")) ->
        "RUN_NOT_COMPLETE",
      StorageError.RunMismatch(s"neptune serves $RunA, dynamodb serves $RunB") -> "RUN_MISMATCH"
    )
    cases.foreach { (e, code) =>
      val h = harness()
      try
        h.reads.fault = n => Option.when(n == "graphRunId")(e)
        val q = h.app.handle(request("POST", "/v1/query", Some(queryBody())))
        assertEquals((q.status, errorCode(q)), (503, code), q.body)
        val g = h.app.handle(request("GET", s"/v1/graph/nodes/${Fx.Ada.id}/neighbors"))
        assertEquals((g.status, errorCode(g)), (503, code), g.body)
        assert(!q.body.contains(RunA) && !g.body.contains(RunB), g.body)
      finally h.close()
    }
    val other = DownstreamError.of("graph", StorageError.Invalid("bad")).apiError
    assertEquals((other.code, other.code.status), (ErrorCode.DownstreamFailure, 502))
  }

  // ------------------------------------------------------------------ ruling 6: spend cap

  test("ruling 6: every query of the composition draws on the one process cap it was given") {
    val cap = ProcessSpendCap.of(ragCfg.llm, _ => ())
    val h   = harness(workflowOf = r => Some(workflow(r, Llm.adaProfile, cap = cap)))
    try
      val a = h.app.handle(request("POST", "/v1/query", Some(queryBody())))
      assertEquals(a.status, 200, a.body)
      val one = cap.spentUsd
      assert(one > 0, "the query's model calls were not charged to the cap")
      val b = h.app.handle(
        request("POST", "/v1/query", Some(queryBody(extra = """, "sessionId": "s-other"""")))
      )
      assertEquals(b.status, 200, b.body)
      assertEquals(cap.spentUsd, one * 2, "the second query did not draw on the same cap")
      assertEquals(cap.reservedUsd, BigDecimal(0))
    finally h.close()
  }

  test(
    "ruling 6: an exhausted cap is 503 LLM_BUDGET_EXHAUSTED with IDs, no model call, key freed"
  ) {
    val lines = scala.collection.mutable.ArrayBuffer.empty[String]
    val cap   = ProcessSpendCap(BigDecimal("0.000001"), l => lines.synchronized(lines += l))
    val llm   = Llm.adaProfile
    val h     = harness(workflowOf = r => Some(workflow(r, llm, cap = cap)))
    try
      val headers = Map("X-Request-Id" -> "req-cap", "Idempotency-Key" -> "cap-key")
      val q       = h.app.handle(request("POST", "/v1/query", Some(queryBody()), headers = headers))
      assertEquals((q.status, errorCode(q)), (503, "LLM_BUDGET_EXHAUSTED"), q.body)
      assertEquals(json(q)("error")("requestId").str, "req-cap")
      assert(json(q)("error")("traceId").str.nonEmpty)
      assert(!q.body.contains("answer"), q.body)
      assertEquals(q.header("Retry-After"), None, "waiting does not refill the cap")
      assertEquals(llm.requests.size, 0, "a model call was made past the cap")
      assert(lines.exists(_.contains("LLM_BUDGET_EXHAUSTED")), lines)
      assert(!lines.exists(_.contains("Ada")), "the cap log line holds question text")
      // the 503 is not stored for replay: the same key runs again (and is refused again)
      val again = h.app.handle(request("POST", "/v1/query", Some(queryBody()), headers = headers))
      assertEquals((again.status, errorCode(again)), (503, "LLM_BUDGET_EXHAUSTED"))
      assertEquals(again.header("Idempotent-Replayed"), None)
      // readiness stays ready: a replaced task would start with a fresh cap
      assertEquals(readyz(h).status, 200)
    finally h.close()
  }

  // ------------------------------------------------------------------ ruling 10

  test("ruling 10b: each in-memory store holds services.query.max-records records") {
    val rc    = config()
    val small = rc.copy(services = rc.services.copy(query = rc.services.query.copy(maxRecords = 3)))
    val clock = TestClock(1_000_000L)
    val st    = Stores.inMemory(small, clock)
    def job(id: String) =
      JobRecord(id, "q", "s", "async", JobState.Queued, "queued", "t", None, None, None, 2_000_000L)
    (1 to 3).foreach(i => assertEquals(st.jobs.create(job(s"j$i")), Right(())))
    assertEquals(st.jobs.create(job("j4")), Left(DownstreamError.Full("store")))
    (1 to 3).foreach(i =>
      assertEquals(st.idempotency.reserve(s"k$i", "h"), Right(Reservation.Reserved))
    )
    assertEquals(st.idempotency.reserve("k4", "h"), Left(DownstreamError.Full("store")))
    // the packaged default is 100
    assertEquals(baseConfig.services.query.maxRecords, 100)
    val dflt = Stores.inMemory(baseConfig, clock)
    (1 to 100).foreach(i => assertEquals(dflt.jobs.create(job(s"d$i")), Right(())))
    assertEquals(dflt.jobs.create(job("d101")), Left(DownstreamError.Full("store")))
  }

  test("ruling 10: startup fails fast unless storage plus LLM timeouts fit the workflow bound") {
    assertEquals(Main.fitCheck(baseConfig, ragCfg), Right(()))
    val rc  = baseConfig
    val big =
      rc.copy(storage = rc.storage.copy(aws = rc.storage.aws.copy(apiCallTimeoutMs = 40000L)))
    val err = Main.fitCheck(big, ragCfg)
    assert(err.left.exists(_.contains("request-timeout-ms")), err)
    // through the production start: the configuration file sets a storage call timeout that is
    // valid on its own (<= the workflow bound) but leaves no room for the LLM call
    val f = Files.createTempFile("scholarchain-wo27-fit", ".conf")
    Files.writeString(f, "storage.aws.api-call-timeout-ms = 40000\n", StandardCharsets.UTF_8)
    f.toFile.deleteOnExit()
    val env = required ++ Map(
      "SCHOLARCHAIN_CONFIG_FILE"    -> f.toString,
      "SCHOLARCHAIN_HTTP_BIND_HOST" -> "127.0.0.1",
      "SCHOLARCHAIN_API_KEY_ENV"    -> "WO27_FIT_KEY",
      "WO27_FIT_KEY"                -> ApiKeyValue
    )
    Main.start(Vector.empty, env, _ => None, CapturingSink()) match
      case Left(msg) =>
        assert(msg.contains("scholarchain-rag.runtime.llm.request-timeout-ms"), msg)
        assert(msg.contains("40000") && !msg.contains(ApiKeyValue), msg)
      case Right((server, c)) =>
        server.stop()
        c.close()
        fail("the services started with a storage plus LLM timeout beyond the workflow bound")
  }

  // ------------------------------------------------------------------ ruling 9

  private val Arn = "arn:aws:secretsmanager:us-east-2:000000000000:secret:services-key-AbCdEf"

  test("ruling 9b: wire logging refuses a Secrets Manager key source before any fetch") {
    val auth  = AuthConfig("X-Api-Key", "SCHOLARCHAIN_API_KEY", Some(Arn), 300000L)
    val calls = AtomicInteger(0)
    def fetch: String => Either[String, String] =
      calls.incrementAndGet()
      _ => Right(ApiKeyValue)
    val cases = Vector[(String => Option[String], String => Option[String], String)](
      (_ => None, Map("javax.net.debug" -> "all").get, "javax.net.debug"),
      (
        _ => None,
        Map("org.slf4j.simpleLogger.log.software.amazon.awssdk.request" -> "debug").get,
        "software.amazon.awssdk.request"
      ),
      (Map("JAVA_TOOL_OPTIONS" -> "-Djavax.net.debug=all").get, _ => None, "JAVA_TOOL_OPTIONS")
    )
    cases.foreach { (env, props, named) =>
      val r = ApiKeySources.guarded(auth, env, props, fetch, TestClock(1L))
      assert(r.left.exists(_.contains(named)), r)
      assert(!r.left.exists(_.contains("=all")), "the property value was echoed")
    }
    assertEquals(calls.get(), 0, "the Secrets Manager client was built or called")
    // with no wire logging the source loads; the environment source is never refused
    assert(ApiKeySources.guarded(auth, _ => None, _ => None, fetch, TestClock(1L)).isRight)
    val envAuth = auth.copy(apiKeySecretArn = None)
    val envKey  = Map("SCHOLARCHAIN_API_KEY" -> ApiKeyValue).get
    assert(
      ApiKeySources
        .guarded(envAuth, envKey, Map("javax.net.debug" -> "all").get, fetch, TestClock(1L))
        .isRight
    )
  }

  // ------------------------------------------------------------------ B16a-3

  test("B16a-3: eight concurrent probes during a slow check all answer 200 (one evaluation)") {
    val h    = harness()
    val pool = Executors.newFixedThreadPool(8)
    try
      assertEquals(readyz(h).status, 200)
      h.reads.delayMillis = 400L
      val before = h.reads.calls("graphRunId")
      val gate   = CountDownLatch(1)
      val probes = (1 to 8).map { _ =>
        CompletableFuture.supplyAsync(
          () => {
            val _ = gate.await(5, TimeUnit.SECONDS)
            readyz(h)
          },
          pool
        )
      }
      gate.countDown()
      val out = probes.map(_.get(10, TimeUnit.SECONDS))
      val bad = out.filter(_.status != 200).map(r => s"${r.status} ${r.body}")
      assertEquals(bad, Vector.empty[String], "a concurrent probe got a spurious 503")
      val evaluations = h.reads.calls("graphRunId") - before
      assert(evaluations < 8, s"$evaluations evaluations for 8 concurrent probes")
    finally
      pool.shutdownNow()
      h.close()
  }
