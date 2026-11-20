package scholarchain.tests.adversarial

import java.io.{ByteArrayOutputStream, IOException}
import java.net.{InetSocketAddress, Socket, SocketTimeoutException}
import java.nio.charset.StandardCharsets
import java.util.concurrent.{ConcurrentLinkedQueue, CountDownLatch, Executors, TimeUnit}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger}
import scala.jdk.CollectionConverters.*
import scholarchain.core.{CollaborationMetric, SummaryKind, YearWindow}
import scholarchain.rag.runtime.{
  LlmFailure,
  LlmPrices,
  LlmReply,
  LlmRequest,
  LlmTokens,
  LlmUsage,
  MessagesTransport,
  ProcessSpendCap,
  Read,
  RuntimeReads,
  ServingRun
}
import scholarchain.services.ApiResponse
import scholarchain.storage.{
  ActiveRun,
  ActiveRunPointers,
  Clock,
  PointerMove,
  Retrier,
  RetrySettings,
  RunTarget,
  RuntimeTableSpecs,
  Sleeper,
  StorageError,
  TableNames,
  VectorFilter
}
import scholarchain.storage.fake.InMemoryKeyValueStore
import SvcAdv.*

/**
 * Rag reads whose served run comes from the storage active-run pointers and load states, as the
 * production local-runtime port resolves it (`scope` for the graph, `ServingRun.agreed` for a
 * question). The data reads are the fixture's and keep answering whatever the pointers say, so any
 * fail-closed outcome below comes from the workflow and service checks, never from the fake.
 */
final class RunGatedReads(p: ActiveRunPointers, inner: RuntimeReads = RagAdv.Reads())
    extends RuntimeReads:
  def graphRunId: Read[String]                 = p.scope(RunTarget.Neptune).map(_.runId)
  override def servingRun: Read[String]        = ServingRun.agreed(p)
  def snapshot: String                         = inner.snapshot
  def researcher(id: String)                   = inner.researcher(id)
  def researchersByName(n: String, limit: Int) = inner.researchersByName(n, limit)
  def directCoauthors(id: String, w: YearWindow, limit: Int) = inner.directCoauthors(id, w, limit)
  def pairEdge(a: String, b: String, w: YearWindow)          = inner.pairEdge(a, b, w)
  def works(id: String, w: YearWindow, limit: Int)           = inner.works(id, w, limit)
  def shortestPaths(a: String, b: String, w: YearWindow, depth: Int, limit: Int) =
    inner.shortestPaths(a, b, w, depth, limit)
  def metrics(id: String, w: YearWindow)                       = inner.metrics(id, w)
  def compareWindows(id: String, a: YearWindow, b: YearWindow) = inner.compareWindows(id, a, b)
  def rankResearchers(m: CollaborationMetric, w: YearWindow, limit: Int) =
    inner.rankResearchers(m, w, limit)
  def rankBridges(w: YearWindow, limit: Int)                      = inner.rankBridges(w, limit)
  def membership(id: String, w: YearWindow)                       = inner.membership(id, w)
  def bridge(id: String, w: YearWindow)                           = inner.bridge(id, w)
  def component(cid: String, w: YearWindow)                       = inner.component(cid, w)
  def community(cid: String, w: YearWindow)                       = inner.community(cid, w)
  def neighbourCommunities(id: String, w: YearWindow, limit: Int) =
    inner.neighbourCommunities(id, w, limit)
  def decisionsFor(id: String, limit: Int) = inner.decisionsFor(id, limit)
  def searchVectors(k: SummaryKind, v: Vector[Float], topK: Int, f: Option[VectorFilter]) =
    inner.searchVectors(k, v, topK, f)
  def readContext(textRef: String) = inner.readContext(textRef)

/**
 * Phase 11 work order 32: adversarial cases for human rulings 3 (one agreed COMPLETE run, readiness
 * on mismatch), 4 (fail closed on a partial load, through the route), 6 (the process-wide LLM spend
 * cap under concurrent queries), and 10c (the server read/idle timeout against unauthenticated,
 * unterminated chunked uploads). Everything goes through the production `Composition`, routes, rag
 * `RagWorkflow`, storage `ActiveRunPointers`/`LoadStates`, and the Undertow `HttpServer`, over the
 * storage in-memory key-value store and a fake Messages transport: no network beyond loopback, no
 * AWS, no paid API.
 */
class ServingRunAdversarialSuite extends munit.FunSuite:

  private val RunA = RagAdv.Run // the run every fixture fact belongs to
  private val RunB = "run-" + "e" * 32
  private val RunC = "run-" + "f" * 32

  /** The storage pointers and load states of one test, over the in-memory key-value store. */
  final class RunStores:
    private val names                   = TableNames("adv-svc-")
    private def phys(l: String): String =
      names.physical(l).fold(e => throw AssertionError(e), identity)
    private val kv =
      InMemoryKeyValueStore(RuntimeTableSpecs.all.map(t => phys(t.logical) -> t.keySchema).toMap)
    private val retrier =
      Retrier(RetrySettings(1, 1L, 1L, 1000L), Clock.system, Sleeper.thread, java.util.Random(0L))
    val pointers = ActiveRunPointers(kv, names, retrier, Clock.system)

    private def ok[A](e: Either[StorageError, A]): A = e.fold(x => fail(x.message), identity)

    /** The pointer item written directly, as only a test may (a loader moves it by `advance`). */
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
      ok(
        kv.put(
          phys(RuntimeTableSpecs.ArtifactRegistry.logical),
          pointers.toItem(a, pointers.Active),
          None
        )
      )

    /** LOADING then COMPLETE at the expected count, as a loader records a clean load. */
    def complete(t: RunTarget, run: String): Unit =
      val _ = ok(pointers.states.begin(t, run, s"lm-$run", 10L))
      val s = ok(pointers.states.finish(t, run, s"lm-$run", 10L, 10L, None))
      assertEquals(s.status.wire, "COMPLETE")

    /** LOADING: a loader of `run` has started writing to the store. */
    def loading(t: RunTarget, run: String): Unit =
      val _ = ok(pointers.states.begin(t, run, s"lm-$run", 10L))

    /** The load of `run` ended short of its expected count (4 of 10). */
    def short(t: RunTarget, run: String): Unit =
      val s = ok(pointers.states.finish(t, run, s"lm-$run", 10L, 4L, None))
      assertEquals(s.status.wire, "INCOMPLETE")

    def serve(t: RunTarget, run: String): Unit =
      if t != RunTarget.VectorManifest then point(t, run)
      complete(t, run)

    def allServe(run: String): Unit =
      Vector(RunTarget.Neptune, RunTarget.DynamoDb, RunTarget.VectorManifest).foreach(serve(_, run))

    /** The readiness view `Main` wires: `ActiveRunPointers.agreedRun`. */
    def agreed: () => Either[StorageError, String] = () => pointers.agreedRun(Vector.empty)

  private def readyz(h: Harness): ApiResponse = h.app.handle(request("GET", "/readyz", key = None))

  private def runCheck(r: ApiResponse): String = json(r)("checks")("run").str

  /** A transport that counts calls and may run `hook` on each request before answering. */
  final class CountingTransport(
      inner: MessagesTransport = adaTransport(),
      hook: LlmRequest => Unit = _ => ()
  ) extends MessagesTransport:
    val calls                                             = AtomicInteger(0)
    val modelId: String                                   = inner.modelId
    def send(r: LlmRequest): Either[LlmFailure, LlmReply] =
      calls.incrementAndGet()
      hook(r)
      inner.send(r)

  private def leaks(body: String, needles: Vector[String]): Vector[String] =
    needles.filter(body.contains)

  // ------------------------------------------------------------------ ruling 3: readiness

  test(
    "R3. /readyz is 503 whenever graph, DynamoDB, and the vector manifest serve different runs"
  ) {
    val targets = Vector(RunTarget.Neptune, RunTarget.DynamoDb, RunTarget.VectorManifest)
    val wrong   = targets.flatMap { odd =>
      val rs = RunStores()
      using(harness(activeRun = Some(rs.agreed))) { h =>
        rs.allServe(RunA)
        val ok = readyz(h)
        assertEquals((ok.status, runCheck(ok)), (200, "ok"), ok.body)
        // one store moves to another COMPLETE run: each store is COMPLETE, but they disagree
        rs.serve(odd, RunB)
        val r   = readyz(h)
        val bad =
          Option.when(r.status != 503 || runCheck(r) != "failing")(
            s"${odd.id}: ${r.status} ${r.body}"
          )
        // the body names the check only, never a run or a store
        val exposed = leaks(r.body, Vector(RunA, RunB, "run-", "neptune", "dynamodb", "s3-vectors"))
        // agreement again: ready again
        rs.serve(odd, RunA)
        val back = readyz(h)
        assertEquals(back.status, 200, back.body)
        bad.toVector ++ exposed.map(x => s"${odd.id}: /readyz exposes '$x'")
      }
    }
    assertEquals(wrong, Vector.empty[String])
    // three stores, three runs
    val rs = RunStores()
    using(harness(activeRun = Some(rs.agreed))) { h =>
      rs.serve(RunTarget.Neptune, RunA)
      rs.serve(RunTarget.DynamoDb, RunB)
      rs.serve(RunTarget.VectorManifest, RunC)
      val r = readyz(h)
      assertEquals((r.status, runCheck(r)), (503, "failing"), r.body)
    }
  }

  test(
    "R3. /readyz is 503 for agreeing pointers without COMPLETE load states, and for a short load"
  ) {
    val rs = RunStores()
    using(harness(activeRun = Some(rs.agreed))) { h =>
      // pointers of one run on graph and DynamoDB, as before Phase 11, but no load state recorded
      rs.point(RunTarget.Neptune, RunA)
      rs.point(RunTarget.DynamoDb, RunA)
      rs.complete(RunTarget.VectorManifest, RunA)
      assertEquals(readyz(h).status, 503, "a pointer without a load state was served")
      rs.complete(RunTarget.Neptune, RunA)
      rs.complete(RunTarget.DynamoDb, RunA)
      assertEquals(readyz(h).status, 200)
      // the vector load of the same run is recounted short of its expected count
      rs.short(RunTarget.VectorManifest, RunA)
      val r = readyz(h)
      assertEquals((r.status, runCheck(r)), (503, "failing"), r.body)
    }
  }

  // ------------------------------------------------------------------ ruling 4: fail closed

  private final case class Served(
      rs: RunStores,
      transport: CountingTransport,
      wf: scholarchain.services.RagWorkflow,
      h: Harness
  )

  private def served(hook: (RunStores, LlmRequest) => Unit = (_, _) => ()): Served =
    val rs = RunStores()
    rs.allServe(RunA)
    val transport = CountingTransport(hook = r => hook(rs, r))
    val reads     = RunGatedReads(rs.pointers)
    val wf        = ragWorkflow(transport, reads = reads)
    Served(
      rs,
      transport,
      wf,
      harness(workflow = Some(wf), reads = reads, activeRun = Some(rs.agreed))
    )

  /** No answer content of the fixture question in a refused response. */
  private val answerNeedles =
    Vector("\"summary\"", "\"claims\"", "evidenceIds", "publications", RunA, RunB)

  test("R4. a partial load (in flight, then short) is a typed 503 on the query route, never data") {
    val s = served()
    using(s.h) { h =>
      val before = h.app.handle(post(queryBody(session = Some("sess-r4-ok"))))
      assertEquals(before.status, 200, before.body)
      assert(before.body.contains("publications"), before.body) // the control answer has content
      val calls = s.transport.calls.get()
      // a load of run B starts on DynamoDB: its rows may be partly rewritten
      s.rs.loading(RunTarget.DynamoDb, RunB)
      val during = h.app.handle(post(queryBody(session = Some("sess-r4-during"))))
      assertEquals((during.status, errorCode(during)), (503, "RUN_NOT_COMPLETE"), during.body)
      assertEquals(leaks(during.body, answerNeedles), Vector.empty[String])
      // the load stops at 4 of its 10 rows
      s.rs.short(RunTarget.DynamoDb, RunB)
      val after = h.app.handle(post(queryBody(session = Some("sess-r4-after"))))
      assertEquals((after.status, errorCode(after)), (503, "RUN_NOT_COMPLETE"), after.body)
      assertEquals(leaks(after.body, answerNeedles), Vector.empty[String])
      assertEquals(
        s.transport.calls.get(),
        calls,
        "the model was called for a run that is not served"
      )
      assertEquals(readyz(h).status, 503)
      // the async route gives the same typed cause and no result
      val a = h.app.handle(post(queryBody("async", session = Some("sess-r4-async"))))
      assertEquals(a.status, 202, a.body)
      val job      = json(a)("jobId").str
      val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
      while !h.stores.jobs.get(job).toOption.flatten.exists(_.state.finished) &&
        System.nanoTime() < deadline
      do Thread.sleep(10)
      val res = h.app.handle(request("GET", s"/v1/jobs/$job/result"))
      assertNotEquals(res.status, 200, res.body)
      assertEquals(leaks(res.body, answerNeedles), Vector.empty[String])
    }
  }

  test("R4. a load that starts while a question is being answered fails the question closed") {
    val fired = AtomicBoolean(false)
    val s     = served { (rs, r) =>
      if r.stage != "planner" && fired.compareAndSet(false, true) then
        rs.loading(RunTarget.DynamoDb, RunB)
    }
    using(s.h) { h =>
      val session = "sess-r4-mid"
      val q       = h.app.handle(post(queryBody(session = Some(session))))
      assert(fired.get(), "the fixture never reached the synthesis call")
      assertEquals((q.status, errorCode(q)), (503, "RUN_NOT_COMPLETE"), q.body)
      assertEquals(leaks(q.body, answerNeedles), Vector.empty[String])
      // nothing of the refused question is stored or explained
      val queryId = s.wf.queryIdOf(session, AdaQuestion)
      val explain = h.app.handle(request("GET", s"/v1/explain/$queryId"))
      assertEquals(explain.status, 404, explain.body)
      assertEquals(leaks(explain.body, answerNeedles), Vector.empty[String])
    }
  }

  test(
    "R4. a consistent rollover of every store to another run while a question runs is not served"
  ) {
    val fired = AtomicBoolean(false)
    val s     = served { (rs, r) =>
      if r.stage != "planner" && fired.compareAndSet(false, true) then rs.allServe(RunB)
    }
    using(s.h) { h =>
      val q = h.app.handle(post(queryBody(session = Some("sess-r4-roll"))))
      assert(fired.get(), "the fixture never reached the synthesis call")
      // every fact of the answer belongs to run A, which is no longer the active run
      assertEquals(q.status, 503, s"an answer of the replaced run was served: ${q.body}")
      assert(
        Set("RUN_MISMATCH", "RUN_NOT_COMPLETE", "NO_ACTIVE_RUN").contains(errorCode(q)),
        q.body
      )
      assertEquals(leaks(q.body, answerNeedles), Vector.empty[String])
    }
  }

  // ------------------------------------------------------------------ ruling 6: the spend cap

  /**
   * A transport whose reported usage is exactly each call's worst case (the costliest honest case).
   */
  final class WorstCaseTransport(inner: MessagesTransport, cap: () => ProcessSpendCap)
      extends MessagesTransport:
    val seen                                              = ConcurrentLinkedQueue[LlmRequest]()
    val overCommitted                                     = ConcurrentLinkedQueue[String]()
    val modelId: String                                   = inner.modelId
    def send(r: LlmRequest): Either[LlmFailure, LlmReply] =
      seen.add(r)
      val c = cap()
      // this call's reservation is open now, so committed includes it: it must be within the cap
      if c.committedUsd > c.capUsd then overCommitted.add(s"${c.committedUsd} > ${c.capUsd}")
      inner
        .send(r)
        .map(
          _.copy(usage = Some(LlmUsage(LlmTokens.input(r, RagAdv.estimator), r.maxTokens.toLong)))
        )

  private val prices = LlmPrices(RagAdv.cfg.llm.inputUsdPerMtok, RagAdv.cfg.llm.outputUsdPerMtok)

  private def worstOf(r: LlmRequest): BigDecimal =
    prices.usd(LlmTokens.input(r, RagAdv.estimator), r.maxTokens.toLong)

  test(
    "R6. concurrent queries never commit past the process cap; spend overshoots by less than one call"
  ) {
    // calibration: the cost of one answered question with worst-case usage, on its own cap
    val calib = freshCap()
    val ct    = WorstCaseTransport(adaTransport(), () => calib)
    using(harness(workflow = Some(ragWorkflow(ct, cap = calib)))) { h =>
      val r = h.app.handle(post(queryBody(session = Some("sess-cal"))))
      assertEquals(r.status, 200, r.body)
    }
    val perQuery = calib.spentUsd
    assert(perQuery > 0, "calibration made no charged call")
    val lines = ConcurrentLinkedQueue[String]()
    val cap   = ProcessSpendCap(perQuery * BigDecimal("3.5"), l => { val _ = lines.add(l) })
    val t     = WorstCaseTransport(adaTransport(), () => cap)
    val (threads, each) = (4, 4)
    val pool            = Executors.newFixedThreadPool(threads)
    val outs            = ConcurrentLinkedQueue[ApiResponse]()
    using(harness(config(workers = threads), workflow = Some(ragWorkflow(t, cap = cap)))) { h =>
      val gate = CountDownLatch(1)
      (0 until threads).foreach { i =>
        pool.execute(() =>
          val _ = gate.await(5, TimeUnit.SECONDS)
          (0 until each).foreach(j =>
            val _ = outs.add(h.app.handle(post(queryBody(session = Some(s"sess-cc-$i-$j")))))
          )
        )
      }
      gate.countDown()
      pool.shutdown()
      assert(pool.awaitTermination(30, TimeUnit.SECONDS), "the concurrent queries did not finish")
      val rs = outs.asScala.toVector
      assertEquals(rs.size, threads * each)
      val odd = rs.filterNot(r =>
        r.status == 200 || (r.status == 503 && errorCode(r) == ProcessSpendCap.Code)
      )
      assertEquals(odd.map(r => s"${r.status} ${r.body}"), Vector.empty[String])
      val answered = rs.count(_.status == 200)
      val refused  = rs.filter(_.status == 503)
      assert(answered >= 1 && refused.nonEmpty, s"answered $answered, refused ${refused.size}")
      assert(answered <= 3, s"$answered questions answered under a cap of 3.5 questions")
      assertEquals(refused.flatMap(_.header("Retry-After")), Vector.empty[String])
      // the accounting: the cap's settled spend is exactly the cost of the calls the model saw
      val sent  = t.seen.asScala.toVector
      val costs = sent.map(worstOf)
      assertEquals(cap.spentUsd, costs.sum)
      assertEquals(cap.reservedUsd, BigDecimal(0))
      assertEquals(t.overCommitted.asScala.toVector, Vector.empty[String])
      assert(
        cap.spentUsd <= cap.capUsd + costs.max,
        s"spent ${cap.spentUsd} exceeds the cap ${cap.capUsd} by more than one call (${costs.max})"
      )
      // at the cap: no model call is made, and the refusal is typed
      val seenBefore = sent.size
      val more       = h.app.handle(post(queryBody(session = Some("sess-cc-after"))))
      assertEquals((more.status, errorCode(more)), (503, ProcessSpendCap.Code), more.body)
      assertEquals(t.seen.size, seenBefore, "a model call was made at the cap")
      assertEquals(lines.size.toLong, cap.refusals)
    }
  }

  test("R6. at the cap no model call is made and no secret or question text is logged") {
    val secret  = "sk-adv-cap-0f1e2d3c4b5a-SECRET"
    val qtoken  = "QTOKEN-cap-6e2b"
    val lines   = ConcurrentLinkedQueue[String]()
    val cap     = ProcessSpendCap(BigDecimal("0.000001"), l => { val _ = lines.add(l) })
    val counted = CountingTransport()
    using(harness(workflow = Some(ragWorkflow(counted, cap = cap)))) { h =>
      val question =
        s"What is the collaboration profile of Ada Lovelace in 2015-2026? $secret $qtoken"
      val q = h.app.handle(post(queryBody(question = question)))
      assertEquals((q.status, errorCode(q)), (503, ProcessSpendCap.Code), q.body)
      assertEquals(q.header("Retry-After"), None)
      assertEquals(counted.calls.get(), 0, "a model call was made past the cap")
      val capLines = lines.asScala.toVector
      assertEquals(capLines.size, 1, capLines)
      val line = ujson.read(capLines.head).obj
      assertEquals(
        line.keySet.toSet,
        Set("event", "code", "stage", "capUsd", "committedUsd", "worstCaseUsd")
      )
      assertEquals(line("code").str, ProcessSpendCap.Code)
      val text = (capLines ++ h.log.lines :+ q.body).mkString("\n")
      assertEquals(leaks(text, Vector(secret, qtoken, ApiKeyValue, "Ada Lovelace")), Vector.empty)
    }
  }

  // ------------------------------------------------------------------ ruling 10c: read timeout

  private final case class Held(status: Option[Int], end: String, millis: Long)

  /**
   * Sends `head` and then, every `trickleMs` (0: never), one more chunk of an unterminated chunked
   * body, and reads until the server closes the connection or `waitMs` passes.
   */
  private def unterminated(port: Int, head: String, trickleMs: Long, waitMs: Int): Held =
    val s = Socket()
    try
      s.connect(InetSocketAddress("127.0.0.1", port), 2000)
      s.setSoTimeout(waitMs)
      val out = s.getOutputStream
      val t0  = System.nanoTime()
      out.write(head.getBytes(StandardCharsets.ISO_8859_1))
      out.flush()
      val stop   = AtomicBoolean(false)
      val writer = Thread(() =>
        try
          while trickleMs > 0 && !stop.get() do
            Thread.sleep(trickleMs)
            out.write("1\r\nx\r\n".getBytes(StandardCharsets.ISO_8859_1))
            out.flush()
        catch case _: IOException | _: InterruptedException => ()
      )
      writer.setDaemon(true)
      writer.start()
      val acc = ByteArrayOutputStream()
      val buf = new Array[Byte](4096)
      val end =
        try
          var n = s.getInputStream.read(buf)
          while n >= 0 do
            acc.write(buf, 0, n)
            n = s.getInputStream.read(buf)
          "closed"
        catch
          case _: SocketTimeoutException => "held open"
          case _: IOException            => "reset"
      stop.set(true)
      val ms   = (System.nanoTime() - t0) / 1000000L
      val text = new String(acc.toByteArray, StandardCharsets.ISO_8859_1)
      val code =
        text.linesIterator.nextOption().flatMap(_.split(' ').lift(1)).flatMap(_.toIntOption)
      Held(code, end, ms)
    finally s.close()

  private val ReadTimeoutMs = 300L
  private val SlackMs       = 2500L

  test("R10c. an unauthenticated, unterminated chunked upload is cut off within the read timeout") {
    val head =
      "POST /v1/query HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: application/json\r\n" +
        "Transfer-Encoding: chunked\r\n\r\n5\r\n{\"que\r\n"
    using(harness()) { h =>
      withServer(h.app, 65536L, ReadTimeoutMs) { port =>
        // stalled after the first chunk, and trickling one chunk every 50 ms (never idle)
        val cases = Vector("stalled" -> 0L, "trickling" -> 50L).map { (name, every) =>
          name -> unterminated(port, head, every, 5000)
        }
        val held = cases.collect {
          case (name, r) if r.end == "held open" || r.millis > ReadTimeoutMs + SlackMs =>
            s"$name: ${r.end} after ${r.millis} ms"
        }
        assertEquals(held, Vector.empty[String])
        cases.foreach((name, r) => assertEquals(r.status, Some(401), s"$name: $r"))
      }
    }
  }

  test("R10c. an unterminated request head (no blank line) is cut off within the read timeout") {
    val head = "POST /v1/query HTTP/1.1\r\nHost: 127.0.0.1\r\nTransfer-Encoding: chunked\r\nX-Adv: "
    using(harness()) { h =>
      withServer(h.app, 65536L, ReadTimeoutMs) { port =>
        val r = unterminated(port, head, 0L, 5000)
        assert(
          r.end != "held open" && r.millis <= ReadTimeoutMs + SlackMs,
          s"a half-sent request head held the connection: $r"
        )
      }
    }
  }
