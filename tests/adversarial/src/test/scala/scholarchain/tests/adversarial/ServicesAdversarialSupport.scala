package scholarchain.tests.adversarial

import java.io.{ByteArrayOutputStream, IOException, InputStream, OutputStream}
import java.net.{InetSocketAddress, Socket, SocketTimeoutException}
import java.nio.charset.StandardCharsets
import java.util.concurrent.{ConcurrentHashMap, CountDownLatch, TimeUnit}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger, AtomicLong}
import scholarchain.core.{AnswerResponse, EvidenceBundle, QueryPlan}
import scholarchain.core.config.{ConfigLoader, ScholarChainRuntimeConfig, ServiceRole}
import scholarchain.rag.runtime.{
  AuditSink,
  LlmFailure,
  LlmReply,
  LlmRequest,
  MessagesTransport,
  ProcessSpendCap,
  QueryVectorSource,
  Read,
  RuntimeReads,
  WorkflowResult
}
import scholarchain.services.*
import scholarchain.storage.{Clock, DistanceMetric, NeighbourhoodReads, Sleeper, StorageError}

/**
 * Fixtures for the services adversarial suites (work order 08, categories 18 to 21). Module test
 * helpers are not on this classpath, so everything is built from main classes only: the production
 * `Composition.build` over the production rag `RagWorkflow`, wired to the rag fixture graph of
 * [[RagAdv]] and a fake Messages transport (no network, no paid API, no AWS). Loopback HTTP servers
 * bind 127.0.0.1 on an ephemeral port and are stopped by each test.
 */
object SvcAdv:
  val ApiKeyValue = "sk-adv-7d41c0ffee0123456789-SECRET"
  val KeyHeader   = "X-Api-Key"

  /** Required runtime keys, with the home region us-east-2 (R3). */
  val required: Map[String, String] = Map(
    "SCHOLARCHAIN_ENVIRONMENT"             -> "dev",
    "SCHOLARCHAIN_AWS_REGION"              -> "us-east-2",
    "SCHOLARCHAIN_AWS_ACCOUNT_ID"          -> "000000000000",
    "SCHOLARCHAIN_RAW_BUCKET"              -> "example-raw",
    "SCHOLARCHAIN_CURATED_BUCKET"          -> "example-curated",
    "SCHOLARCHAIN_GRAPH_BUCKET"            -> "example-graph",
    "SCHOLARCHAIN_RAG_BUCKET"              -> "example-rag",
    "SCHOLARCHAIN_NEPTUNE_ENDPOINT"        -> "neptune.example.invalid",
    "SCHOLARCHAIN_DYNAMODB_TABLE_PREFIX"   -> "example-",
    "SCHOLARCHAIN_VECTOR_BUCKET"           -> "example-vectors",
    "SCHOLARCHAIN_EMBEDDING_MODEL_ID"      -> "example-embedding-model",
    "SCHOLARCHAIN_SYNTHESIS_MODEL_ID"      -> "example-synthesis-model",
    "SCHOLARCHAIN_VERIFICATION_MODEL_ID"   -> "example-verification-model",
    "SCHOLARCHAIN_REPORTS_BUCKET"          -> "example-reports",
    "SCHOLARCHAIN_LOGS_BUCKET"             -> "example-logs",
    "SCHOLARCHAIN_EMBEDDING_MODEL_VERSION" -> "example-embedding-v1",
    "SCHOLARCHAIN_EMBEDDING_PROVIDER"      -> "example-provider"
  )

  lazy val baseConfig: ScholarChainRuntimeConfig =
    ConfigLoader.loadRuntime(required).fold(e => throw AssertionError(e.toString), identity)

  /** The packaged configuration with test-sized deadlines, queue, and breaker. */
  def config(
      deadlineMs: Int = 3000,
      downstreamTimeoutMs: Int = 1000,
      workers: Int = 2,
      role: ServiceRole = ServiceRole.All
  ): ScholarChainRuntimeConfig =
    val b   = baseConfig
    val s   = b.services
    val ops =
      b.core.operations.copy(
        synchronousDeadlineMs = deadlineMs,
        downstreamTimeoutMs = downstreamTimeoutMs,
        // The workflow call bound is deadline x (retries + 1): one retry keeps a held run alive past
        // the synchronous deadline, so a 504 is never raced by the call timeout.
        maxWorkflowRetries = 1
      )
    b.copy(
      core = b.core.copy(operations = ops),
      services = s.copy(
        role = role,
        query = s.query.copy(asyncQueueCapacity = 16, asyncWorkers = workers),
        resilience = s.resilience.copy(
          retryMaxAttempts = 2,
          retryBaseDelayMs = 1L,
          retryMaxDelayMs = 2L,
          circuitBreakerFailureThreshold = 50,
          circuitBreakerOpenMs = 1000L,
          circuitBreakerHalfOpenCalls = 1
        )
      )
    )

  // ------------------------------------------------------------------ small fakes

  final class CapturingLog extends LogSink:
    private var ls                                = Vector.empty[String]
    def lines: Vector[String]                     = synchronized(ls)
    def emit(level: LogLevel, line: String): Unit = synchronized { ls :+= line }

  /** A settable clock; each read may also advance it by `step` milliseconds. */
  final class StepClock(start: Long, step: Long = 0L) extends Clock:
    private val now             = AtomicLong(start)
    def nowMillis(): Long       = now.getAndAdd(step)
    def advance(ms: Long): Unit = { val _ = now.addAndGet(ms) }

  /** Counter IDs as hex. With `failJobIds` set, every 16-byte ID request throws. */
  final class AdvIds extends IdSource:
    private val n               = AtomicLong(0)
    val failJobIds              = AtomicBoolean(false)
    def hex(bytes: Int): String =
      if bytes == 16 && failJobIds.get() then throw IllegalStateException("id source failed")
      String.format(s"%0${bytes * 2}x", java.lang.Long.valueOf(n.incrementAndGet()))

  def envKey(key: String = ApiKeyValue): ApiKeySource =
    EnvKeySource
      .load("ADV_KEY", Map("ADV_KEY" -> key).get)
      .fold(e => throw AssertionError(e), identity)

  /** An audit sink that keeps every audit record it was given. */
  final class CapturingAudit extends AuditSink:
    private var as             = Vector.empty[String]
    def audits: Vector[String] = synchronized(as)
    def recordPlan(sessionId: String, plan: QueryPlan, at: String): Read[Unit]           = Right(())
    def recordAnswer(sessionId: String, answer: AnswerResponse): Read[Unit]              = Right(())
    def putBundle(bundle: EvidenceBundle): Read[Unit]                                    = Right(())
    def writeAudit(snapshot: String, runId: String, queryId: String, bytes: Array[Byte]) =
      synchronized { as :+= new String(bytes, StandardCharsets.UTF_8) }
      AuditSink.key(snapshot, runId, bytes).map(k => s"memory://${k.relative}")

  // ------------------------------------------------------------------ fake model

  val AdaQuestion = "What is the collaboration profile of Ada Lovelace in 2015-2026?"

  def reply(text: String): Either[LlmFailure, LlmReply] = RagAdv.reply(text)

  /** A planner that answers the Ada profile plan and a synthesis of one correct claim. */
  def adaTransport(
      plannerReplies: Int => String = _ =>
        RagAdv.plan("RESEARCHER_PROFILE", Vector("Ada Lovelace")),
      extraClaims: Vector[ujson.Obj] = Vector.empty
  ): MessagesTransport =
    val planner = AtomicInteger(0)
    new MessagesTransport:
      val modelId: String                                   = "fake-llm-model"
      def send(r: LlmRequest): Either[LlmFailure, LlmReply] =
        if r.stage == "planner" then reply(plannerReplies(planner.getAndIncrement()))
        else
          val c1 = RagAdv.publicationClaim(r.user, "c1", RagAdv.Ada)
          reply(RagAdv.synthesis(c1 +: extraClaims))

  /**
   * A process LLM spend cap of the packaged value for one fixture only (work order 32, human ruling
   * 6): without it, every workflow of the test JVM would draw on rag's JVM-wide default cap and
   * could exhaust it across suites. `log` receives the cap's refusal lines.
   */
  def freshCap(log: String => Unit = _ => ()): ProcessSpendCap =
    ProcessSpendCap.of(RagAdv.cfg.llm, log)

  /** The production rag workflow port over the fixture graph and a fake transport. */
  def ragWorkflow(
      transport: MessagesTransport = adaTransport(),
      audit: AuditSink = CapturingAudit(),
      clock: Clock = Clock.system,
      cap: ProcessSpendCap = freshCap(),
      reads: RuntimeReads = RagAdv.Reads()
  ): RagWorkflow =
    RagWorkflow(
      RagAdv.cfg,
      RagAdv.prompts,
      reads,
      transport,
      QueryVectorSource.Disabled,
      k => k.wire.toLowerCase.replace('_', '-') + "-v1",
      DistanceMetric.Cosine,
      RagAdv.estimator,
      audit,
      RagAdv.blocks,
      clock,
      Sleeper.thread,
      "test",
      "rag-config-adv",
      cap
    )

  /**
   * A workflow port around the production one that counts runs per question and can hold the first
   * run of a question until `release`. `started` opens when a held run has begun.
   */
  final class GatedWorkflow(inner: WorkflowPort, holdQuestion: String => Boolean)
      extends WorkflowPort:
    private val counts                              = ConcurrentHashMap[String, AtomicInteger]()
    private val held                                = AtomicBoolean(false)
    val started                                     = CountDownLatch(1)
    private val gate                                = CountDownLatch(1)
    @volatile var failNext: Option[DownstreamError] = None

    def runs(question: String): Int = Option(counts.get(question)).fold(0)(_.get())
    def total: Int                  = counts.values().stream().mapToInt(_.get()).sum()
    def release(): Unit             = gate.countDown()

    def workflowVersion: String                                = inner.workflowVersion
    def windows                                                = inner.windows
    def queryIdOf(sessionId: String, question: String): String =
      inner.queryIdOf(sessionId, question)

    def run(
        question: String,
        sessionId: String,
        createdAt: String
    ): Either[DownstreamError, WorkflowResult] =
      counts.computeIfAbsent(question, _ => AtomicInteger(0)).incrementAndGet()
      if holdQuestion(question) && held.compareAndSet(false, true) then
        started.countDown()
        val _ = gate.await(5, TimeUnit.SECONDS)
      val f = synchronized {
        val x = failNext
        failNext = None
        x
      }
      f match
        case Some(e) => Left(e)
        case None    => inner.run(question, sessionId, createdAt)

  // ------------------------------------------------------------------ harness

  final case class Harness(
      composition: Composition,
      log: CapturingLog,
      stores: Stores,
      ids: AdvIds
  ):
    def app: ServiceApp = composition.app
    def close(): Unit   = composition.close()

  def harness(
      rc: ScholarChainRuntimeConfig = config(),
      workflow: Option[WorkflowPort] = Some(ragWorkflow()),
      keys: ApiKeySource = envKey(),
      clock: Clock = Clock.system,
      stores: Option[Stores] = None,
      reads: RuntimeReads = RagAdv.Reads(),
      activeRun: Option[() => Either[StorageError, String]] = None,
      hoods: Option[NeighbourhoodReads] = None
  ): Harness =
    val log   = CapturingLog()
    val ids   = AdvIds()
    val st    = stores.getOrElse(Stores.inMemory(rc, clock))
    val ports = RuntimePorts(
      workflow,
      Some(reads),
      hoods,
      RagAdv.cfg.windows.map(w => (w.name, w.window)),
      RagAdv.cfg.defaultWindow,
      activeRun
    )
    val c = Composition.build(rc, ports, keys, st, clock, Sleeper.thread, ids, log)
    Harness(c, log, st, ids)

  def using[A](h: Harness)(f: Harness => A): A =
    try f(h)
    finally h.close()

  def request(
      method: String,
      path: String,
      body: Option[String] = None,
      headers: Map[String, String] = Map.empty,
      key: Option[String] = Some(ApiKeyValue),
      contentType: Option[String] = Some("application/json")
  ): ApiRequest =
    val hs =
      headers ++ key.map(KeyHeader -> _) ++ body.flatMap(_ => contentType.map("Content-Type" -> _))
    ApiRequest(
      method,
      path,
      Map.empty,
      hs.map((k, v) => (k.toLowerCase(java.util.Locale.ROOT), v)),
      body.fold(RequestBody.Empty)(b => RequestBody.Bytes(b.getBytes(StandardCharsets.UTF_8)))
    )

  def post(
      body: String,
      idempotencyKey: Option[String] = None,
      headers: Map[String, String] = Map.empty
  ): ApiRequest =
    request("POST", "/v1/query", Some(body), headers ++ idempotencyKey.map("Idempotency-Key" -> _))

  def queryBody(
      mode: String = "sync",
      question: String = AdaQuestion,
      session: Option[String] = None,
      extra: String = ""
  ): String =
    val s = session.fold("")(x => s""", "sessionId": "$x"""")
    s"""{"question": ${ujson.write(ujson.Str(question))}, "mode": "$mode"$s$extra}"""

  def json(r: ApiResponse): ujson.Value = ujson.read(r.body)

  def errorCode(r: ApiResponse): String =
    json(r).objOpt.flatMap(_.get("error")).flatMap(_.objOpt).flatMap(_.get("code")) match
      case Some(ujson.Str(c)) => c
      case _                  => s"<no error code; status ${r.status}>"

  /** Runs `f` on a new thread; `join` waits for its result for at most `ms`. */
  final class Async[A](f: => A):
    @volatile private var out: Option[Either[Throwable, A]] = None
    private def body(): Unit                                =
      out =
        try Some(Right(f))
        catch case e: Throwable => Some(Left(e))
    private val t = Thread(() => body())
    t.setDaemon(true)
    t.start()
    def join(ms: Long): A =
      t.join(ms)
      out match
        case Some(Right(a)) => a
        case Some(Left(e))  => throw e
        case None           => throw AssertionError(s"the request did not finish within $ms ms")

  // ------------------------------------------------------------------ raw loopback HTTP

  final case class RawResponse(status: Option[Int], head: String, body: String, failure: String)

  /**
   * Sends `head` (and then `body`, which may be cut off by the server) to a loopback server and
   * reads until EOF or `readTimeoutMs`. A write or read failure is recorded, never thrown.
   */
  def raw(port: Int, head: String, body: Array[Byte], readTimeoutMs: Int): RawResponse =
    val s = Socket()
    try
      s.connect(InetSocketAddress("127.0.0.1", port), 2000)
      s.setSoTimeout(readTimeoutMs)
      val out: OutputStream = s.getOutputStream
      var failure           = ""
      try
        out.write(head.getBytes(StandardCharsets.ISO_8859_1))
        out.write(body)
        out.flush()
      catch case e: IOException => failure = s"write: ${e.getClass.getSimpleName}"
      val in: InputStream = s.getInputStream
      val acc             = ByteArrayOutputStream()
      val buf             = new Array[Byte](4096)
      try
        var n = in.read(buf)
        while n >= 0 do
          acc.write(buf, 0, n)
          n = if headComplete(acc) && bodyComplete(acc) then -1 else in.read(buf)
      catch
        case _: SocketTimeoutException => failure = (failure + " read: timeout").trim
        case e: IOException => failure = (failure + s" read: ${e.getClass.getSimpleName}").trim
      val text  = new String(acc.toByteArray, StandardCharsets.UTF_8)
      val split = text.indexOf("\r\n\r\n")
      val h     = if split >= 0 then text.substring(0, split) else text
      val b     = if split >= 0 then text.substring(split + 4) else ""
      val code  = h.linesIterator.nextOption().flatMap(_.split(' ').lift(1)).flatMap(_.toIntOption)
      RawResponse(code, h, b, failure)
    finally s.close()

  private def headComplete(acc: ByteArrayOutputStream): Boolean =
    new String(acc.toByteArray, StandardCharsets.ISO_8859_1).contains("\r\n\r\n")

  private def bodyComplete(acc: ByteArrayOutputStream): Boolean =
    val t     = new String(acc.toByteArray, StandardCharsets.ISO_8859_1)
    val split = t.indexOf("\r\n\r\n")
    val len   = t
      .substring(0, split)
      .linesIterator
      .map(_.toLowerCase(java.util.Locale.ROOT))
      .collectFirst { case l if l.startsWith("content-length:") => l.drop(15).trim.toIntOption }
      .flatten
    len.exists(n => t.length - split - 4 >= n)

  def withServer[A](
      app: ServiceApp,
      maxBodyBytes: Long,
      readTimeoutMs: Long = HttpServer.FallbackReadTimeoutMs
  )(f: Int => A): A =
    val server = HttpServer.start(app, "127.0.0.1", 0, 4, maxBodyBytes, readTimeoutMs)
    try f(server.port)
    finally server.stop()
