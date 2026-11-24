package scholarchain.services

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.time.Duration
import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}
import scala.jdk.CollectionConverters.*
import scholarchain.rag.runtime.RuntimeConfig
import scholarchain.storage.local.{DataIndex, DataIndexEntry}
import TestSupport.*

// Phase 14, work order 09: the serving backend selector and the image-standin startup
// (`docs/agent-runs/phase-14/prep-interfaces.md` sections 2, 4, and 5; human ruling E1 points 1c
// and 1d; D11). A baked data root is written as a small fixture tree with its `data-index.json`;
// startup runs through `Main.compose` with storage's real `DataIndexVerifier`. The runtime opener
// is the test double (it records what it was asked to open and returns the fixture graph with the
// stub LLM), except in the last test, which uses the production opener.
class ServingStartupSuite extends munit.FunSuite:
  private val dir = FunFixture[Path](
    _ => Files.createTempDirectory("scholarchain-wo09"),
    p =>
      val s = Files.walk(p)
      try s.iterator.asScala.toVector.reverse.foreach(Files.deleteIfExists)
      finally s.close()
  )

  // ---- the baked data root (the storage work order 08 golden tree) ----------------------------

  private val RunId = "run-6394382d0df697dbc0d0884225a702c1"

  private def manifest(target: String) =
    s"""{"target":"$target","provenance":{"runId":"$RunId"}}""" + "\n"

  private val files: Vector[(String, String)] = Vector(
    "er/_decision-manifest.json"               -> "{\"decisions\":1}\n",
    "er/researcher-decisions/part-00000.jsonl" -> "{}\n",
    "run/_run-manifest.json"                   ->
      ("""{"manifest":{"schemaVersion":"run-manifest-v1","jobName":"spark-graph",""" +
        """"codeVersion":"abc123","configVersion":1,"inputs":["in"],"parameters":{},""" +
        """"nonce":"nonce-1"}}""" + "\n"),
    "run/export/manifests/.neptune.json.crc"             -> "crc\n",
    "run/export/manifests/dynamodb.json"                 -> manifest("DYNAMODB"),
    "run/export/manifests/neptune.json"                  -> manifest("NEPTUNE"),
    "run/export/manifests/s3-vectors.json"               -> manifest("S3_VECTORS"),
    "run/export/neptune/nodes/researcher/_SUCCESS"       -> "",
    "run/export/neptune/nodes/researcher/part-00000.csv" -> "~id,name\nr1,Ada\n",
    "store/STANDIN.txt"                                  -> "standin\n"
  )

  // The dataIndexSha256 that storage's work order 08 report gives for this tree.
  private val GoldenIndexSha256 =
    "0f5938c1e1060f7ceb0b481bd2ff726d3aa16c027fd8c5bc7161081e725eac8b"

  private def write(root: Path, rel: String, text: String): Unit =
    val p = root.resolve(rel)
    Files.createDirectories(p.getParent)
    Files.write(p, text.getBytes(StandardCharsets.UTF_8))

  /** Writes the baked tree and its canonical index under `root/data`; returns the data root. */
  private def baked(root: Path): Path =
    val data = root.resolve("data")
    files.foreach((p, t) => write(data, p, t))
    val entries = files.sortBy(_._1).map { (p, t) =>
      val b = t.getBytes(StandardCharsets.UTF_8)
      DataIndexEntry(p, b.length.toLong, DataIndex.sha256Hex(b))
    }
    val ix = DataIndex(RunId, DataIndex.loadManifestSha256(entries), entries)
    write(data, DataIndex.FileName, DataIndex.render(ix))
    data

  private def tree(root: Path): Vector[(String, String)] =
    val s = Files.walk(root)
    try
      s.iterator.asScala
        .filter(Files.isRegularFile(_))
        .map(p => (root.relativize(p).toString, DataIndex.sha256Hex(Files.readAllBytes(p))))
        .toVector
        .sorted
    finally s.close()

  // ---- startup ------------------------------------------------------------------------------

  private def env(root: Path, backend: String = "image-standin"): Map[String, String] =
    required ++ Map(
      "SCHOLARCHAIN_HTTP_BIND_HOST"  -> "127.0.0.1",
      "SCHOLARCHAIN_API_KEY_ENV"     -> "WO09_KEY",
      "WO09_KEY"                     -> ApiKeyValue,
      "SCHOLARCHAIN_SERVING_BACKEND" -> backend,
      "SCHOLARCHAIN_DATA_ROOT"       -> root.resolve("data").toString,
      "SCHOLARCHAIN_AUDIT_ROOT"      -> root.resolve("audit").toString,
      "SCHOLARCHAIN_PROMPTS_DIR"     -> repoRoot.resolve("prompts").toString
    )

  // The opener double: records every open and serves the fixture graph with the stub LLM.
  private final class Opener:
    val calls  = AtomicInteger(0)
    val opened = AtomicReference[Option[(Main.RuntimePaths, RuntimeConfig)]](None)
    val reads  = Fx.Reads()

    def apply(r: OpenRequest): Either[OpenFailure, RuntimePorts] =
      calls.incrementAndGet()
      opened.set(Some((r.selected.paths, r.rag)))
      Right(
        RuntimePorts(
          Some(workflow(reads, Llm.adaProfile)),
          Some(reads),
          Some(Fx.Hoods(reads, Fx.limitsOf(baseConfig))),
          ragCfg.windows.map(w => (w.name, w.window)),
          ragCfg.defaultWindow,
          Some(() => Right(Fx.Run))
        )
      )

  private def compose(
      e: Map[String, String],
      opener: Opener,
      sink: CapturingSink,
      args: Vector[String] = Vector.empty,
      verifyCalls: AtomicInteger = AtomicInteger(0)
  ): Main.Composed =
    val prod = StartupDeps.production(e, _ => None)
    val deps = StartupDeps(
      root =>
        verifyCalls.incrementAndGet()
        prod.verify(root)
      ,
      opener.apply
    )
    Main.compose(args, e, _ => None, sink, deps).fold(m => fail(s"startup refused: $m"), identity)

  private def unavailableLines(sink: CapturingSink): Vector[String] =
    sink.lines.filter(_.contains("runtime.unavailable"))

  private def events(sink: CapturingSink, name: String): Vector[ujson.Value] =
    sink.lines
      .flatMap(l => scala.util.Try(ujson.read(l)).toOption)
      .filter(v => v.objOpt.exists(_.get("event").exists(_.strOpt.contains(name))))

  private def startedLines(sink: CapturingSink): Vector[ujson.Value] =
    events(sink, "services.started")

  private def assertUnready(c: Main.Composed): Unit =
    val app = c.app
    assertEquals(app.handle(request("GET", "/healthz", key = None)).status, 200)
    val ready = app.handle(request("GET", "/readyz", key = None))
    assertEquals(ready.status, 503, ready.body)
    assertEquals(json(ready)("status").str, "not_ready")
    assert(ready.header("X-Request-Id").exists(_.nonEmpty), ready.headers)
    val q = app.handle(request("POST", "/v1/query", Some(queryBody())))
    assertEquals(q.status, 503, q.body)
    assertEquals(errorCode(q), "NOT_READY")
    assert(json(q)("error")("requestId").str.nonEmpty && json(q)("error")("traceId").str.nonEmpty)

  // ---- a correct baked root: ready, and the full query-to-evidence path ------------------------

  private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()

  private def send(b: HttpRequest.Builder): HttpResponse[String] =
    client.send(b.timeout(Duration.ofSeconds(20)).build(), HttpResponse.BodyHandlers.ofString())

  private def get(base: String, path: String, key: Boolean = true) =
    val b = HttpRequest.newBuilder(URI.create(base + path)).GET()
    send(if key then b.header(KeyHeader, ApiKeyValue) else b)

  dir.test("image-standin: a verified baked root is opened and serves evidence-backed answers") {
    root =>
      val data   = baked(root)
      val before = tree(data)
      val opener = Opener()
      val sink   = CapturingSink()
      val c      = compose(env(root), opener, sink)
      val server =
        HttpServer.start(
          c.app,
          "127.0.0.1",
          0,
          4,
          baseConfig.services.http.maxBodyBytes
        )
      try
        // the opener got exactly the verified subtrees, the ER decisions, the audit root, and the
        // configured prompts directory
        assertEquals(opener.calls.get(), 1)
        val (p, cfg) = opener.opened.get().get
        val real     = data.toRealPath()
        assertEquals(p.runRoot, real.resolve("run"))
        assertEquals(p.store, real.resolve("store"))
        assertEquals(p.erDecisions, Some(real.resolve("er")))
        assertEquals(p.audit, root.resolve("audit"))
        assertEquals(p.promptsDir, repoRoot.resolve("prompts"))
        // D11: the core synthesis model ID (SCHOLARCHAIN_SYNTHESIS_MODEL_ID) selects the model
        assertEquals(cfg.llm.modelId, "example-synthesis-model")
        c.runtime match
          case Right(SelectedRuntime(RuntimeSource.ImageStandin(v), _)) =>
            assertEquals(v.runId, RunId)
            assertEquals(v.dataIndexSha256, GoldenIndexSha256)
            assertEquals(v.fileCount, files.size)
          case other => fail(s"expected the image-standin runtime, got $other")
        assert(c.ready)
        assertEquals(unavailableLines(sink), Vector.empty)
        // P14-1-2: the startup line names the verified run and the data-index SHA-256
        val started = startedLines(sink)
        assertEquals(started.size, 1, sink.lines)
        assertEquals(started.head("ready").bool, true)
        assertEquals(started.head("runtimeSource").str, "image-standin")
        assertEquals(started.head("runId").str, RunId)
        assertEquals(started.head("dataIndexSha256").str, GoldenIndexSha256)
        assert(started.head("startupMs").num >= 0)
        // startup measured on the fixture (verification plus the open double)
        assert(c.startupMillis < 300000L, c.startupMillis)
        println(s"WO09 fixture startup: ${c.startupMillis} ms")

        val base = s"http://127.0.0.1:${server.port}"
        assertEquals(get(base, "/healthz", key = false).statusCode(), 200)
        val ready = get(base, "/readyz", key = false)
        assertEquals(ready.statusCode(), 200, ready.body())
        assertEquals(ujson.read(ready.body())("status").str, "ready")
        val post = send(
          HttpRequest
            .newBuilder(URI.create(base + "/v1/query"))
            .header(KeyHeader, ApiKeyValue)
            .header("Content-Type", "application/json")
            .header("Idempotency-Key", "wo09-1")
            .POST(HttpRequest.BodyPublishers.ofString(queryBody("sync")))
        )
        assertEquals(post.statusCode(), 200, post.body())
        val answer = ujson.read(post.body())
        assertEquals(answer("verificationStatus").str, "VERIFIED")
        val ids   = answer("evidenceIds").arr.map(_.str).toVector
        val cited = answer("answer")("claims").arr.flatMap(_("evidenceIds").arr.map(_.str)).toSet
        assert(ids.nonEmpty && cited.nonEmpty && cited.subsetOf(ids.toSet), (cited, ids))
        ids.foreach { id =>
          val e = get(base, s"/v1/evidence/$id")
          assertEquals(e.statusCode(), 200, e.body())
          assertEquals(ujson.read(e.body())("evidenceId").str, id)
          assertEquals(ujson.read(e.body())("queryId").str, answer("queryId").str)
        }
        // the baked tree is never written
        assertEquals(tree(data), before)
      finally
        server.stop()
        c.close()
  }

  // ---- P14-1-1: the listener is bound before verification and open ---------------------------

  private def freePort(): Int =
    val s = java.net.ServerSocket(0)
    try s.getLocalPort
    finally s.close()

  // `Main.startWith` (the production start order) on a free loopback port.
  private def started(
      e: Map[String, String],
      deps: StartupDeps,
      sink: CapturingSink
  ): (RunningServer, LateRuntime, String) =
    val port = freePort()
    Main.startWith(
      Vector.empty,
      e + ("SCHOLARCHAIN_HTTP_PORT" -> port.toString),
      _ => None,
      sink,
      deps
    ) match
      case Right((server, rt)) => (server, rt, s"http://127.0.0.1:${server.port}")
      case Left(m)             => fail(s"startup refused: $m")

  private def postQuery(base: String): HttpResponse[String] =
    send(
      HttpRequest
        .newBuilder(URI.create(base + "/v1/query"))
        .header(KeyHeader, ApiKeyValue)
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(queryBody("sync")))
    )

  dir.test("P14-1-1: /healthz 200 and /readyz 503 while the open runs; /readyz 200 once ready") {
    root =>
      baked(root)
      val opener  = Opener()
      val entered = java.util.concurrent.CountDownLatch(1)
      val release = java.util.concurrent.CountDownLatch(1)
      val blocking: OpenRequest => Either[OpenFailure, RuntimePorts] = r =>
        entered.countDown()
        if !release.await(20, java.util.concurrent.TimeUnit.SECONDS) then
          Left(OpenFailure("never released"))
        else opener(r)
      val sink               = CapturingSink()
      val e                  = env(root)
      val prod               = StartupDeps.production(e, _ => None)
      val (server, rt, base) = started(e, StartupDeps(prod.verify, blocking), sink)
      try
        // verification has passed and the open is blocked: live, not ready
        assert(entered.await(10, java.util.concurrent.TimeUnit.SECONDS), "the open never began")
        assert(!rt.ready && rt.decision.isEmpty)
        assertEquals(get(base, "/healthz", key = false).statusCode(), 200)
        val r1 = get(base, "/readyz", key = false)
        assertEquals(r1.statusCode(), 503, r1.body())
        assertEquals(ujson.read(r1.body())("status").str, "not_ready")
        val q1 = postQuery(base)
        assertEquals(q1.statusCode(), 503, q1.body())
        assertEquals(ujson.read(q1.body())("error")("code").str, "NOT_READY")
        assertEquals(events(sink, "services.listening").size, 1, sink.lines)
        assertEquals(startedLines(sink), Vector.empty, "services.started before the decision")
        // the open finishes: the runtime is installed once and /readyz follows the checks
        release.countDown()
        assert(rt.awaitDecided(10000L), "the runtime was not decided")
        assert(rt.ready)
        val r2 = get(base, "/readyz", key = false)
        assertEquals(r2.statusCode(), 200, r2.body())
        val q2 = postQuery(base)
        assertEquals(q2.statusCode(), 200, q2.body())
        val ids = ujson.read(q2.body())("evidenceIds").arr.map(_.str).toVector
        assert(ids.nonEmpty)
        ids.foreach(id => assertEquals(get(base, s"/v1/evidence/$id").statusCode(), 200))
        val s = startedLines(sink)
        assertEquals(s.size, 1, sink.lines)
        assertEquals(s.head("ready").bool, true)
        assertEquals(s.head("port").num, server.port.toDouble)
        assertEquals(s.head("runId").str, RunId)
        assertEquals(s.head("dataIndexSha256").str, GoldenIndexSha256)
        assertEquals(opener.calls.get(), 1)
      finally
        release.countDown()
        server.stop()
        rt.close()
  }

  dir.test("P14-1-1: a failed verification stays unready for the life of the process") { root =>
    val data = baked(root)
    write(data, "store/STANDIN.txt", "standiX\n")
    val opener             = Opener()
    val sink               = CapturingSink()
    val e                  = env(root)
    val prod               = StartupDeps.production(e, _ => None)
    val (server, rt, base) = started(e, StartupDeps(prod.verify, opener.apply), sink)
    try
      assert(rt.awaitDecided(10000L), "the runtime was not decided")
      assertEquals(get(base, "/healthz", key = false).statusCode(), 200)
      (1 to 3).foreach { _ =>
        assertEquals(get(base, "/readyz", key = false).statusCode(), 503)
        assertEquals(postQuery(base).statusCode(), 503)
      }
      assert(!rt.ready)
      assertEquals(opener.calls.get(), 0)
      assertEquals(unavailableLines(sink).size, 1, sink.lines)
      val s = startedLines(sink)
      assertEquals(s.size, 1, sink.lines)
      assertEquals(s.head("ready").bool, false)
      assertEquals(s.head("runtimeSource").str, "image-standin")
      assert(!s.head.obj.contains("runId"), s.head)
    finally
      server.stop()
      rt.close()
  }

  // ---- P14-2-1: a throwable from the open is a failed decision -------------------------------

  dir.test("P14-2-1: an opener that throws LinkageError leaves the process live and unready") {
    root =>
      baked(root)
      val sink  = CapturingSink()
      val e     = env(root)
      val prod  = StartupDeps.production(e, _ => None)
      val calls = AtomicInteger(0)
      val deps  = StartupDeps(
        prod.verify,
        _ =>
          calls.incrementAndGet()
          throw LinkageError("secret-detail-7c1e in /opt/scholarchain/data/run")
      )
      val c = Main.compose(Vector.empty, e, _ => None, sink, deps).fold(m => fail(m), identity)
      try
        assertEquals(calls.get(), 1)
        assert(!c.ready)
        assert(c.app.decision.exists(_._1.isLeft), c.app.decision)
        assertUnready(c)
        val lines = unavailableLines(sink)
        assertEquals(lines.size, 1, sink.lines)
        assert(lines.head.contains("java.lang.LinkageError"), lines.head)
        // the class name only: no message, no stack
        assert(!lines.head.contains("secret-detail-7c1e"), lines.head)
        assert(!lines.head.contains("\tat "), lines.head)
        val s = startedLines(sink)
        assertEquals(s.size, 1, sink.lines)
        assertEquals(s.head("ready").bool, false)
        assert(!sink.lines.exists(_.contains("secret-detail-7c1e")), sink.lines)
      finally c.close()
  }

  // ---- P14-2-2: LateRuntime state changes ----------------------------------------------------

  // A composition over the fixture ports; its /readyz is 200 until it is closed (a closed
  // composition's readiness pool refuses every check, so /readyz turns 503).
  private def fixtureComposition(): Composition = harness().composition

  private def readyz(c: Composition): Int =
    c.app.handle(request("GET", "/readyz", key = None)).status

  private def readyz(rt: LateRuntime): Int =
    rt.handle(request("GET", "/readyz", key = None)).status

  private def unreadyComposition(): Composition =
    Composition.build(
      baseConfig,
      RagRuntime.unready,
      keySource(),
      Stores.inMemory(baseConfig, scholarchain.storage.Clock.system),
      scholarchain.storage.Clock.system,
      scholarchain.storage.Sleeper.thread,
      CountingIds(),
      CapturingSink()
    )

  private val awsRefused = RuntimeUnavailable.AwsRefused("RUN_MISMATCH", "/r", "another run")

  private val cliSelection = SelectedRuntime(
    RuntimeSource.Cli,
    Main.RuntimePaths(
      java.nio.file.Paths.get("/r"),
      java.nio.file.Paths.get("/s"),
      java.nio.file.Paths.get("/a"),
      None,
      None,
      java.nio.file.Paths.get("/p")
    )
  )

  test("P14-2-2: close then install: install returns false, closes its composition, stays Closed") {
    val rt = LateRuntime(unreadyComposition())
    val c  = fixtureComposition()
    assertEquals(readyz(c), 200)
    rt.close()
    assert(rt.awaitDecided(0L))
    assertEquals(rt.install(c, cliSelection, 1L), false)
    assertEquals(readyz(c), 503, "the late composition was not closed")
    assert(!rt.ready)
    assertEquals(rt.decision, None)
    assertEquals(rt.fail(awsRefused, 2L), false)
    assertEquals(rt.decision, None)
  }

  test("P14-2-2: install then close: the ready composition serves, then is closed") {
    val rt = LateRuntime(unreadyComposition())
    val c  = fixtureComposition()
    assertEquals(readyz(rt), 503)
    assert(rt.install(c, cliSelection, 5L))
    assert(rt.ready && rt.awaitDecided(0L))
    assertEquals(rt.decision, Some((Right(cliSelection), 5L)))
    assertEquals(readyz(rt), 200)
    rt.close()
    assertEquals(readyz(c), 503, "the ready composition was not closed")
    assertEquals(rt.decision, Some((Right(cliSelection), 5L)))
  }

  test("P14-2-2: install twice: only the first wins; the second composition is closed") {
    val rt     = LateRuntime(unreadyComposition())
    val first  = fixtureComposition()
    val second = fixtureComposition()
    try
      assert(rt.install(first, cliSelection, 1L))
      assertEquals(rt.install(second, cliSelection, 2L), false)
      assertEquals(rt.decision, Some((Right(cliSelection), 1L)))
      assertEquals(readyz(second), 503, "the losing composition was not closed")
      assertEquals(readyz(first), 200)
      assertEquals(readyz(rt), 200)
    finally rt.close()
  }

  test("P14-2-2: fail then install: the state stays Failed and the composition is closed") {
    val rt = LateRuntime(unreadyComposition())
    val c  = fixtureComposition()
    try
      assert(rt.fail(awsRefused, 3L))
      assert(rt.awaitDecided(0L))
      assertEquals(rt.install(c, cliSelection, 4L), false)
      assertEquals(rt.decision, Some((Left(awsRefused), 3L)))
      assert(!rt.ready)
      assertEquals(readyz(rt), 503)
      assertEquals(readyz(c), 503, "the late composition was not closed")
      assertEquals(rt.fail(awsRefused, 5L), false)
    finally rt.close()
  }

  // ---- P14-1-7: the configured bounds reach the verifier -------------------------------------

  dir.test("P14-1-7: services.runtime.image-standin.max-files = 1 refuses the 10-file tree") {
    root =>
      baked(root)
      val e = env(root) + ("SCHOLARCHAIN_DATA_MAX_FILES" -> "1")
      refused(root, e, "OUT_OF_BOUNDS", "more than the bound 1")
  }

  dir.test("P14-1-7: services.runtime.image-standin.max-total-bytes = 100 refuses the tree") {
    root =>
      baked(root)
      val e = env(root) + ("SCHOLARCHAIN_DATA_MAX_TOTAL_BYTES" -> "100")
      refused(root, e, "OUT_OF_BOUNDS", "bound of 100 bytes")
  }

  // ---- refusals: unready, nothing opened, one log line with the path and the reason ----------

  private def refused(root: Path, e: Map[String, String], mustContain: String*): Unit =
    val opener      = Opener()
    val sink        = CapturingSink()
    val verifyCalls = AtomicInteger(0)
    val c           = compose(e, opener, sink, verifyCalls = verifyCalls)
    try
      assertEquals(opener.calls.get(), 0, "a runtime was opened")
      assert(!c.ready)
      assertUnready(c)
      val lines = unavailableLines(sink)
      assertEquals(lines.size, 1, sink.lines)
      mustContain.foreach(s => assert(lines.head.contains(s), (s, lines.head)))
      assert(!lines.head.contains(ApiKeyValue), lines.head)
      assert(!Files.exists(root.resolve("audit")), "the audit root was created")
    finally c.close()

  dir.test("image-standin: a tampered file is refused before any open (SHA256_MISMATCH)") { root =>
    val data = baked(root)
    write(data, "store/STANDIN.txt", "standiX\n") // same size, other bytes
    refused(root, env(root), "store/STANDIN.txt", "SHA256_MISMATCH", "image-standin")
  }

  dir.test("image-standin: an extra file is refused before any open (EXTRA_FILE)") { root =>
    val data = baked(root)
    write(data, "store/extra.txt", "x\n")
    refused(root, env(root), "store/extra.txt", "EXTRA_FILE")
  }

  dir.test("image-standin: a missing data index is refused before any open") { root =>
    val data = baked(root)
    Files.delete(data.resolve(DataIndex.FileName))
    refused(root, env(root), DataIndex.FileName, data.toString)
  }

  // ---- Phase 15 (work order 09, item 3): the aws hybrid ----------------------------------------

  dir.test("aws: the verified baked root is opened as the hybrid; the startup line says so") {
    root =>
      val data   = baked(root)
      val opener = Opener()
      val sink   = CapturingSink()
      val c      = compose(env(root, "aws"), opener, sink)
      try
        assertEquals(opener.calls.get(), 1)
        assertEquals(opener.opened.get().get._1.runRoot, data.toRealPath().resolve("run"))
        c.runtime match
          case Right(SelectedRuntime(RuntimeSource.AwsHybrid(v), _)) => assertEquals(v.runId, RunId)
          case other => fail(s"expected the hybrid, got $other")
        assertEquals(c.app.handle(request("GET", "/readyz", key = None)).status, 200)
        val s = startedLines(sink)
        assertEquals(s.size, 1, sink.lines)
        assertEquals(s.head("runtimeSource").str, "aws-hybrid")
        assertEquals(s.head("runId").str, RunId)
        assertEquals(
          s.head("serving").str,
          "backend=aws-hybrid graph=neptune vectors=s3-vectors analytics=image"
        )
      finally c.close()
  }

  dir.test("image-standin: the startup line claims no AWS store") { root =>
    baked(root)
    val sink = CapturingSink()
    val c    = compose(env(root), Opener(), sink)
    try
      assert(!startedLines(sink).head.obj.contains("serving"), sink.lines)
      assertEquals(startedLines(sink).head("requestRecords").str, "memory")
      assertEquals(startedLines(sink).head("semanticQueryVectors").str, "disabled")
    finally c.close()
  }

  dir.test("aws: a run mismatch of the AWS stores leaves the task unready with the typed reason") {
    root =>
      baked(root)
      val sink = CapturingSink()
      val e    = env(root, "aws")
      val deps = StartupDeps(
        StartupDeps.production(e, _ => None).verify,
        _ => Left(OpenFailure("neptune serves run x", Some("RUN_MISMATCH")))
      )
      val c = Main.compose(Vector.empty, e, _ => None, sink, deps).fold(m => fail(m), identity)
      try
        c.runtime match
          case Left(u: RuntimeUnavailable.AwsRefused) => assertEquals(u.code, "RUN_MISMATCH")
          case other                                  => fail(s"expected AwsRefused, got $other")
        assertUnready(c)
        val lines = unavailableLines(sink)
        assertEquals(lines.size, 1, sink.lines)
        assert(lines.head.contains("RUN_MISMATCH") && lines.head.contains("\"aws\""), lines.head)
        assert(!startedLines(sink).head.obj.contains("serving"), sink.lines)
      finally c.close()
  }

  dir.test("aws: a tampered baked root is refused before any open") { root =>
    val data = baked(root)
    write(data, "store/STANDIN.txt", "standiX\n")
    refused(root, env(root, "aws"), "SHA256_MISMATCH", "\"aws\"")
  }

  // ---- Phase 15 (work order 09, item 2): the shared request records are opened by configuration --

  // The records opener double: counts the opens and the closes.
  private def recordsDeps(opens: AtomicInteger, closes: AtomicInteger): StartupDeps =
    StartupDeps(
      _ => Left(scholarchain.storage.StorageError.Invalid("not verified in this test")),
      _ => Left(OpenFailure("not opened in this test")),
      _ =>
        opens.incrementAndGet()
        Right(
          SharedRecords(RecordsFx.store(RecordsFx.kv()), () => { closes.incrementAndGet(); () })
        )
    )

  private def recordOpens(root: Path, vars: (String, String)*): (Int, Int) =
    val (opens, closes) = (AtomicInteger(0), AtomicInteger(0))
    val e               = env(root) ++ vars
    Main
      .compose(Vector.empty, e, _ => None, CapturingSink(), recordsDeps(opens, closes))
      .fold(m => fail(m), identity)
      .close()
    (opens.get(), closes.get())

  dir.test("request-records: memory opens nothing; dynamodb opens once per role that uses it") {
    root =>
      val dynamo          = "SCHOLARCHAIN_REQUEST_RECORDS" -> "dynamodb"
      def role(r: String) = "SCHOLARCHAIN_SERVICE_ROLE"    -> r
      assertEquals(recordOpens(root), (0, 0))
      assertEquals(recordOpens(root, dynamo, role("query")), (1, 1))
      assertEquals(recordOpens(root, dynamo, role("evidence")), (1, 1))
      assertEquals(recordOpens(root, dynamo, role("graph")), (0, 0))
  }

  dir.test("request-records: dynamodb settings that cannot be used refuse the start") { root =>
    val deps = recordsDeps(AtomicInteger(0), AtomicInteger(0))
      .copy(records = _ => Left("the request records: bad settings"))
    val e = env(root) + ("SCHOLARCHAIN_REQUEST_RECORDS" -> "dynamodb")
    assertEquals(
      Main.compose(Vector.empty, e, _ => None, CapturingSink(), deps).left.toOption,
      Some("the request records: bad settings")
    )
  }

  // ---- CLI precedence and configuration -------------------------------------------------------

  dir.test("CLI runtime paths take precedence over the backend and skip the data index") { root =>
    val opener      = Opener()
    val verifyCalls = AtomicInteger(0)
    val args        = Vector(
      "--run-root",
      root.resolve("r").toString,
      "--store",
      root.resolve("s").toString,
      "--audit",
      root.resolve("a").toString,
      "--prompts-dir",
      root.resolve("p").toString
    )
    val c = compose(env(root, "aws"), opener, CapturingSink(), args, verifyCalls)
    try
      assertEquals((opener.calls.get(), verifyCalls.get()), (1, 0))
      val (p, _) = opener.opened.get().get
      assertEquals(
        (p.runRoot, p.store, p.audit, p.erDecisions, p.promptsDir),
        (root.resolve("r"), root.resolve("s"), root.resolve("a"), None, root.resolve("p"))
      )
      assertEquals(c.runtime.map(_.source), Right(RuntimeSource.Cli))
      assertEquals(c.app.handle(request("GET", "/readyz", key = None)).status, 200)
    finally c.close()
  }

  test("prompts directory: the flag, else services.runtime.prompts-dir (local default 'prompts')") {
    val local = scholarchain.core.config.ConfigLoader.loadServing(Map.empty).toOption.get
    assertEquals(ServingRuntime.promptsDir(Map.empty, local), java.nio.file.Paths.get("prompts"))
    val image = scholarchain.core.config.ConfigLoader
      .loadServing(Map("SCHOLARCHAIN_PROMPTS_DIR" -> "/opt/scholarchain/prompts"))
      .toOption
      .get
    assertEquals(
      ServingRuntime.promptsDir(Map.empty, image),
      java.nio.file.Paths.get("/opt/scholarchain/prompts")
    )
    assertEquals(
      ServingRuntime.promptsDir(Map("prompts-dir" -> "/x/p"), image),
      java.nio.file.Paths.get("/x/p")
    )
  }

  dir.test("D11: an invalid synthesis model ID refuses the start and names the key") { root =>
    val e = env(root) + ("SCHOLARCHAIN_SYNTHESIS_MODEL_ID" -> ("m" * 201))
    val r = Main.compose(
      Vector.empty,
      e,
      _ => None,
      CapturingSink(),
      StartupDeps.production(e, _ => None)
    )
    r match
      case Left(msg) => assert(msg.contains("models.synthesis-model-id"), msg)
      case Right(c)  =>
        c.close()
        fail("a 201-character synthesis model ID was accepted")
  }

  // ---- the production opener on a verified root that is not a full Spark run ----------------

  dir.test("production deps: a verified root whose open fails stays unready with one log line") {
    root =>
      val data   = baked(root)
      val before = tree(data)
      val sink   = CapturingSink()
      val e      = env(root)
      val c      = Main
        .compose(Vector.empty, e, _ => None, sink, StartupDeps.production(e, _ => None))
        .fold(m => fail(m), identity)
      try
        c.runtime match
          case Left(u: RuntimeUnavailable.OpenFailed) =>
            assertEquals(u.backend, "image-standin")
            assertEquals(u.path, data.toRealPath().resolve("run").toString)
          case other => fail(s"expected an open failure, got $other")
        assertUnready(c)
        val lines = unavailableLines(sink)
        assertEquals(lines.size, 1, sink.lines)
        assert(lines.head.contains("image-standin"), lines.head)
        assertEquals(tree(data), before)
      finally c.close()
  }
