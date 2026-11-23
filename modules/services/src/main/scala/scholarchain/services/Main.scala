package scholarchain.services

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import scala.util.control.NonFatal
import scholarchain.core.{Json, LoadManifest}
import scholarchain.core.config.{
  ConfigLoader,
  RuntimeConfigValidation,
  ScholarChainRuntimeConfig,
  ServingConfig
}
import scholarchain.rag.config.RagConfig
import scholarchain.rag.context.{SemanticContextBuilder, SemanticContextLimits}
import scholarchain.rag.embedding.{
  ApiKey,
  EmbeddingModelSpec,
  JdkHttpTransport,
  Utf8UpperBoundEstimator,
  WireLogGuard
}
import scholarchain.rag.ingest.LocalSettings
import scholarchain.rag.runtime.*
import scholarchain.storage.{Clock, Sleeper, VectorIndexSpecs}
import scholarchain.storage.local.LocalRuntime

// ---------------------------------------------------------------------------------------------
// The services entry point (`scholarchain.services.Main`, the image's `java -jar` main class).
//
//   java -jar scholarchain-services-assembly.jar
//        [--run-root <spark run root> --store <vector store dir> --audit <audit dir>
//         [--er-decisions <ER decision dir>] [--rag-config <hocon file>] [--prompts-dir <dir>]]
//
// It loads `ConfigLoader.loadRuntime` (environment and `SCHOLARCHAIN_CONFIG_FILE`) and the rag
// runtime configuration (`--rag-config`, else the packaged one), refuses to start unless one
// storage call plus one LLM call fit inside the per-query workflow bound (ruling 10), creates the
// one process-wide LLM spend cap (ruling 6) before any LLM client exists, loads the API key source
// (fail closed: no source, no start; a Secrets Manager source is refused while wire logging could
// be on), binds the routes of `services.role` on `services.http.bind-host`:`services.http.port`
// over an unready composition, and then, on one background thread, selects and opens the
// Graph-RAG runtime over the local runtime stand-in (`ServingRuntime`: the CLI paths when given,
// else `services.runtime.serving-backend`; for `image-standin` only after the baked data root
// passes its data-index verification) and installs the ready composition (`LateRuntime`). While
// the open runs, and for the life of the task when no runtime is selected or opening it fails
// (including the `aws` backend, not implemented until Track 2), the process serves /healthz (200),
// /readyz (503), and /metrics, so the orchestrator sees a live but unready task.
// ---------------------------------------------------------------------------------------------
object Main:
  private val Options =
    Set("run-root", "store", "audit", "er-decisions", "rag-config", "prompts-dir")

  final case class RuntimePaths(
      runRoot: Path,
      store: Path,
      audit: Path,
      erDecisions: Option[Path],
      ragConfig: Option[Path],
      promptsDir: Path
  )

  def main(args: Array[String]): Unit =
    val env = sys.env
    start(args.toVector, env, k => sys.props.get(k), Slf4jSink) match
      case Left(e) =>
        System.err.println(s"services refused to start: $e")
        sys.exit(1)
      case Right((server, composition)) =>
        Runtime.getRuntime.addShutdownHook(Thread(() => {
          server.stop()
          composition.close()
        }))

  private def joined(e: Vector[String]): String = e.mkString("; ")

  def options(args: Vector[String]): Either[String, Map[String, String]] =
    @scala.annotation.tailrec
    def go(rest: Vector[String], acc: Map[String, String]): Either[String, Map[String, String]] =
      rest match
        case k +: v +: tail if k.startsWith("--") && Options(k.drop(2)) && !v.startsWith("--") =>
          go(tail, acc + (k.drop(2) -> v))
        case k +: _ => Left(s"unknown or incomplete option ${k.take(64)}")
        case _      => Right(acc)
    go(args, Map.empty)

  // The CLI runtime paths (local runs); `prompts` is the resolved prompts directory
  // (`ServingRuntime.promptsDir`: the flag, else `services.runtime.prompts-dir`).
  def runtimePaths(o: Map[String, String], prompts: Path): Either[String, Option[RuntimePaths]] =
    val needed = Vector("run-root", "store", "audit")
    if needed.forall(k => !o.contains(k)) then Right(None)
    else
      needed.find(k => !o.contains(k)) match
        case Some(k) => Left(s"--$k is required with the other runtime paths")
        case None    =>
          Right(
            Some(
              RuntimePaths(
                Paths.get(o("run-root")),
                Paths.get(o("store")),
                Paths.get(o("audit")),
                o.get("er-decisions").map(Paths.get(_)),
                o.get("rag-config").map(Paths.get(_)),
                prompts
              )
            )
          )

  /**
   * A configured process whose runtime is not yet decided (P14-1-1). `runtime` is what the HTTP
   * listener serves: the unready composition until [[openRuntime]] installs the ready one.
   * Configuration, the rag configuration, the fit check, the spend cap, and the key source are
   * already checked; a failure there refuses the start (exit 1) as before.
   */
  final class Prepared private[Main] (
      val rc: ScholarChainRuntimeConfig,
      val runtime: LateRuntime,
      val keyKind: String,
      startedNanos: Long,
      decide: () => Either[RuntimeUnavailable, (SelectedRuntime, RuntimePorts)],
      build: RuntimePorts => Composition,
      log: ServiceLog
  ):
    /**
     * Verifies and opens the runtime on the calling thread, then installs the ready composition or
     * records the failure, and logs `services.started` (with `startupMs`, the time from the start
     * of configuration to this decision). On a failure it first logs the one `runtime.unavailable`
     * line. The [[LateRuntime]] state leaves `Pending` at most once, so only the first decision of
     * a process takes effect; a later call changes nothing.
     *
     * Any throwable from the verification, the open, or the composition (P14-2-1), including a
     * `LinkageError` or a `VirtualMachineError`, is a failed decision: the state leaves `Pending`
     * first, then one `runtime.unavailable` line naming only the throwable's class (no message, no
     * stack, no file content) and `services.started` with `ready` false are logged. A
     * `VirtualMachineError` is then rethrown.
     */
    def openRuntime(port: Option[Int]): Unit =
      def millis: Long = (System.nanoTime() - startedNanos) / 1000000L
      try
        decide() match
          case Right((s, ports)) =>
            val ms = millis
            if runtime.install(build(ports), s, ms) then logStarted(port, Right(s), ms)
          case Left(u) =>
            val ms = millis
            logUnavailable(log, u)
            if runtime.fail(u, ms) then logStarted(port, Left(u), ms)
      catch
        case t: Throwable =>
          val ms = millis
          val u  = RuntimeUnavailable.OpenFailed(
            "unknown",
            "",
            s"the runtime open failed: ${t.getClass.getName}"
          )
          val failed = runtime.fail(u, ms)
          if failed then
            logUnavailable(log, u)
            logStarted(port, Left(u), ms)
          t match
            case v: VirtualMachineError => throw v
            case _                      => ()

    /** [[openRuntime]] on one new daemon thread, started after the listener is bound. */
    def openInBackground(port: Option[Int]): Thread =
      val t = Thread(() => openRuntime(port), "runtime-open")
      t.setDaemon(true)
      t.start()
      t

    // The startup line: role, port, key source, readiness, the runtime source, the startup time,
    // and for image-standin the verified run ID and data-index SHA-256 (P14-1-2).
    private def logStarted(
        port: Option[Int],
        r: Either[RuntimeUnavailable, SelectedRuntime],
        millis: Long
    ): Unit =
      val verified = r.toOption.map(_.source).collect { case RuntimeSource.ImageStandin(v) => v }
      val fields   = Vector[(String, ujson.Value)](
        "role"          -> rc.services.role.wire,
        "keySource"     -> keyKind,
        "ready"         -> r.isRight,
        "runtimeSource" -> r.fold(_.backend, _.source.wire),
        "startupMs"     -> millis.toDouble
      ) ++ port.map(p => "port" -> ujson.Num(p.toDouble)) ++
        verified.toVector.flatMap(v =>
          Vector[(String, ujson.Value)](
            "runId"           -> v.runId,
            "dataIndexSha256" -> v.dataIndexSha256
          )
        )
      log.info("services.started", None, fields*)

  def start(
      args: Vector[String],
      env: Map[String, String],
      props: String => Option[String],
      sink: LogSink
  ): Either[String, (RunningServer, LateRuntime)] =
    startWith(args, env, props, sink, StartupDeps.production(env, props))

  // The startup order (P14-1-1, orchestrator option (a)): configuration, then the HTTP listener,
  // then the data-index verification and the runtime open on one background thread. `/healthz`
  // answers 200 as soon as the listener is up; `/readyz` answers 503 (and the v1 routes 503
  // NOT_READY) until the runtime is installed, and for the life of the task when it fails.
  def startWith(
      args: Vector[String],
      env: Map[String, String],
      props: String => Option[String],
      sink: LogSink,
      deps: StartupDeps
  ): Either[String, (RunningServer, LateRuntime)] =
    val log = ServiceLog(sink)
    for
      p      <- prepare(args, env, props, sink, deps)
      server <- serve(p.rc, p.runtime)
    yield
      log.info(
        "services.listening",
        None,
        "role"      -> p.rc.services.role.wire,
        "port"      -> server.port.toDouble,
        "keySource" -> p.keyKind
      )
      val _ = p.openInBackground(Some(server.port))
      (server, p.runtime)

  // Configuration and the unready composition; nothing is verified or opened (see [[Prepared]]).
  def prepare(
      args: Vector[String],
      env: Map[String, String],
      props: String => Option[String],
      sink: LogSink,
      deps: StartupDeps,
      clk: Clock = Clock.system,
      ids: IdSource = IdSource.secure
  ): Either[String, Prepared] =
    val log     = ServiceLog(sink)
    val started = System.nanoTime()
    for
      opts    <- options(args)
      rc      <- loadConfig(env)
      serving <- loadServing(env)
      prompts   = ServingRuntime.promptsDir(opts, serving)
      ragConfig = opts.get("rag-config").map(Paths.get(_))
      paths <- runtimePaths(opts, prompts)
      // D11: the core synthesis model ID (`SCHOLARCHAIN_SYNTHESIS_MODEL_ID`) selects the model
      rag <- RuntimeConfig
        .load(ragConfig, Some(rc.core.models.synthesisModelId))
        .left
        .map(joined)
      _   <- fitCheck(rc, rag)
      cap <- ProcessSpendCap.processWide(rag.llm, line => sink.emit(LogLevel.Warn, line))
      key <- keySource(rc, env, props)
    yield
      // one set of request-state stores, shared by the unready and the ready composition
      val stores                                  = Stores.inMemory(rc, clk)
      def build(ports: RuntimePorts): Composition =
        Composition.build(rc, ports, key, stores, clk, Sleeper.thread, ids, sink)
      val decide = () =>
        ServingRuntime
          .select(paths, serving, deps.verify, ragConfig, prompts)
          .flatMap(s => ServingRuntime.open(s, rag, cap, deps).map(p => (s, p)))
      Prepared(rc, LateRuntime(build(RagRuntime.unready)), key.kind, started, decide, build, log)

  /** A process whose runtime was decided on the calling thread (tests and tools). */
  final case class Composed(
      rc: ScholarChainRuntimeConfig,
      app: LateRuntime,
      runtime: Either[RuntimeUnavailable, SelectedRuntime],
      keyKind: String,
      startupMillis: Long
  ):
    def ready: Boolean = runtime.isRight
    def close(): Unit  = app.close()

  // [[prepare]], then [[Prepared.openRuntime]] on the calling thread (no listener).
  def compose(
      args: Vector[String],
      env: Map[String, String],
      props: String => Option[String],
      sink: LogSink,
      deps: StartupDeps,
      clk: Clock = Clock.system,
      ids: IdSource = IdSource.secure
  ): Either[String, Composed] =
    prepare(args, env, props, sink, deps, clk, ids).map { p =>
      p.openRuntime(None)
      val (r, ms) = p.runtime.decision.getOrElse(
        (Left(RuntimeUnavailable.OpenFailed("unknown", "", "the runtime was not decided")), 0L)
      )
      Composed(p.rc, p.runtime, r, p.keyKind, ms)
    }

  // One log line per unready start: the backend, the failing path, and the bounded reason.
  private def logUnavailable(log: ServiceLog, u: RuntimeUnavailable): Unit =
    log.warn(
      "runtime.unavailable",
      None,
      "backend" -> u.backend,
      "path"    -> u.path,
      "reason"  -> u.reason
    )

  private def loadConfig(env: Map[String, String]): Either[String, ScholarChainRuntimeConfig] =
    ConfigLoader.loadRuntime(env).left.map(_.map(e => s"${e.path}: ${e.message}").mkString("; "))

  private def loadServing(env: Map[String, String]): Either[String, ServingConfig] =
    ConfigLoader.loadServing(env).left.map(_.map(e => s"${e.path}: ${e.message}").mkString("; "))

  // Phase 11, ruling 10 (`rulings-interpretation-01.md` I-1): one storage call plus one LLM call
  // must fit inside the per-query workflow bound. Checked at startup with the rag runtime LLM
  // request timeout (the services are the only component that loads both configurations); a
  // misfit refuses the start and names the keys and values, no secret.
  def fitCheck(rc: ScholarChainRuntimeConfig, rag: RuntimeConfig): Either[String, Unit] =
    val errs = RuntimeConfigValidation.requestPathFitErrors(
      rc,
      rag.llm.requestTimeoutMillis,
      RuntimeConfig.RequestTimeoutKey
    )
    Either.cond(errs.isEmpty, (), errs.map(e => s"${e.path}: ${e.message}").mkString("; "))

  private def keySource(
      rc: ScholarChainRuntimeConfig,
      env: Map[String, String],
      props: String => Option[String]
  ) =
    val aws   = rc.storage.aws
    val fetch =
      SecretsManagerFetch.sdk(rc.core.aws.region, aws.connectionTimeoutMs, aws.apiCallTimeoutMs)
    val backoff = Some(RetryPolicy.of(rc.services.resilience))
    ApiKeySources.guarded(rc.services.auth, env.get, props, fetch, Clock.system, backoff)

  private def serve(rc: ScholarChainRuntimeConfig, c: LateRuntime): Either[String, RunningServer] =
    val h = rc.services.http
    try
      Right(
        HttpServer
          .start(c, h.bindHost, h.port, h.workerThreads, h.maxBodyBytes, h.readTimeoutMs)
      )
    catch
      case NonFatal(e) =>
        c.close()
        Left(s"cannot bind the HTTP listener: ${e.getClass.getSimpleName}")

// Opens rag `collab-workflow-v1` over the storage local runtime stand-in (the only runtime read
// adapter rag provides; AWS-backed reads are D1 Track 2, Phase 15). Query embeddings are not wired
// (rag's provider factory is package-private), so semantic retrieval is skipped
// (`QueryVectorSource.Disabled`); graph-fact answers are unaffected.
object RagRuntime:
  private def joined(e: Vector[String]): String = e.mkString("; ")

  // The ports of a process without a runtime: not ready; windows from the packaged rag config.
  def unready: RuntimePorts =
    RuntimeConfig.load(None) match
      case Right(c) =>
        RuntimePorts(None, None, None, c.windows.map(w => (w.name, w.window)), c.defaultWindow)
      case Left(_) => RuntimePorts(None, None, None, Vector.empty, "")

  private def snapshotOf(runRoot: Path): Either[String, String] =
    val p = runRoot.resolve("export").resolve(LocalRuntime.DynamoDbManifest)
    try
      val text = new String(Files.readAllBytes(p), StandardCharsets.UTF_8)
      Json.decode[LoadManifest](text).map(_.provenance.snapshot).left.map(m => s"$p: $m")
    catch case NonFatal(e) => Left(s"cannot read $p: ${e.getClass.getSimpleName}")

  // The LLM transport of the configured provider. Refused when wire logging could print the key.
  def transportOf(
      cfg: RuntimeConfig,
      env: Map[String, String],
      props: String => Option[String]
  ): Either[String, MessagesTransport] =
    val l    = cfg.llm
    val wire = WireLogGuard.problems(env.get, props)
    if wire.nonEmpty then Left(s"wire logging could expose the model key: ${wire.mkString("; ")}")
    else
      l.provider match
        case LlmProviderKind.Anthropic =>
          ApiKey.fromEnv(l.anthropic.apiKeyEnv, env.get).map { key =>
            val http = JdkHttpTransport(l.connectTimeoutMillis)
            AnthropicMessages(l.anthropic, l.effectiveModelId, key, http, l.requestTimeoutMillis)
          }
        case LlmProviderKind.Bedrock =>
          l.bedrock.region.toRight("runtime.llm.bedrock.region is not set").map { region =>
            val invoker = SdkBedrockInvoker(region, l.connectTimeoutMillis, l.requestTimeoutMillis)
            BedrockMessages(l.effectiveModelId, l.bedrock.anthropicVersion, invoker)
          }

  // `cfg` is the rag runtime configuration `Main` loaded (and fit-checked) from the same
  // `--rag-config`; `cap` is the process-wide LLM spend cap created once at startup.
  def ports(
      paths: Option[Main.RuntimePaths],
      cfg: RuntimeConfig,
      cap: ProcessSpendCap,
      env: Map[String, String],
      props: String => Option[String],
      clock: Clock,
      sleeper: Sleeper
  ): Either[String, RuntimePorts] =
    paths.toRight("no runtime paths were given").flatMap { p =>
      for
        rag       <- RagConfig.load(p.ragConfig).left.map(joined)
        prompts   <- PromptSet.load(p.promptsDir, cfg.prompts)
        model     <- EmbeddingModelSpec.of(rag)
        vset      <- LocalSettings.vectors(rag.vectors, model).left.map(joined)
        settings  <- LocalRuntimeSetup.settings(rag, cfg, model).left.map(joined)
        snapshot  <- snapshotOf(p.runRoot)
        transport <- transportOf(cfg, env, props)
        rt        <- LocalRuntime
          .open(p.runRoot, p.store, p.audit, settings, clock, sleeper, p.erDecisions)
          .left
          .map(_.message)
      yield
        val reads     = LocalRuntimeReads(rt, snapshot)
        val estimator = Utf8UpperBoundEstimator(rag.embedding.perTextOverheadTokens)
        val sc        = rag.semanticContext
        val limits    = SemanticContextLimits(
          sc.maxHits,
          sc.tokenBudget,
          sc.maxTextCodePointsPerHit,
          sc.minTextCodePoints
        )
        val blocks = SemanticContextBuilder(
          limits,
          vset.distanceMetric,
          estimator,
          prompts.semanticBlockSchema
        )
        val wf = RagWorkflow(
          cfg,
          prompts,
          reads,
          transport,
          QueryVectorSource.Disabled,
          k => VectorIndexSpecs.forKind(vset, k).indexName,
          vset.distanceMetric,
          estimator,
          LocalRuntimeAudit(rt),
          blocks,
          clock,
          sleeper,
          "execute",
          s"rag-config-${rag.configVersion}",
          cap
        )
        // Readiness (ruling 3): the graph, DynamoDB, and the vector manifest must serve one
        // COMPLETE run. The vector manifest's load state is COMPLETE only when every index of
        // the run's manifest loaded, so no index is listed separately; a vector search re-checks
        // its own index (`VectorSearch.searchInRun`).
        val activeRun = () => rt.pointers.agreedRun(Vector.empty)
        // the bounded neighbourhood read of the graph routes (storage `NeighbourhoodReads`)
        RuntimePorts(
          Some(wf),
          Some(reads),
          Some(rt.collaboration),
          wf.windows,
          cfg.defaultWindow,
          Some(activeRun)
        )
    }
