package scholarchain.services

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import scala.util.control.NonFatal
import scholarchain.core.{Json, LoadManifest}
import scholarchain.core.config.{ConfigLoader, RuntimeConfigValidation, ScholarChainRuntimeConfig}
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
// be on), opens the Graph-RAG runtime over the local
// runtime stand-in when the paths are given, builds the composition, and serves the routes of
// `services.role` on `services.http.bind-host`:`services.http.port`. Without the runtime paths, or
// when opening the runtime fails, the process still serves /healthz, /readyz (503), and /metrics,
// so the orchestrator sees a live but unready task.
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

  def runtimePaths(o: Map[String, String]): Either[String, Option[RuntimePaths]] =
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
                Paths.get(o.getOrElse("prompts-dir", "prompts"))
              )
            )
          )

  def start(
      args: Vector[String],
      env: Map[String, String],
      props: String => Option[String],
      sink: LogSink
  ): Either[String, (RunningServer, Composition)] =
    val log = ServiceLog(sink)
    val clk = Clock.system
    for
      opts  <- options(args)
      paths <- runtimePaths(opts)
      rc    <- loadConfig(env)
      rag   <- RuntimeConfig.load(paths.flatMap(_.ragConfig)).left.map(joined)
      _     <- fitCheck(rc, rag)
      cap   <- ProcessSpendCap.processWide(rag.llm, line => sink.emit(LogLevel.Warn, line))
      key   <- keySource(rc, env, props)
      ports       = portsOrUnready(paths, rag, cap, env, props, log)
      stores      = Stores.inMemory(rc, clk)
      composition = Composition.build(
        rc,
        ports,
        key,
        stores,
        clk,
        Sleeper.thread,
        IdSource.secure,
        sink
      )
      server <- serve(rc, composition)
    yield
      log.info(
        "services.started",
        None,
        "role"      -> rc.services.role.wire,
        "port"      -> server.port.toDouble,
        "keySource" -> key.kind,
        "ready"     -> ports.workflow.isDefined
      )
      (server, composition)

  private def loadConfig(env: Map[String, String]): Either[String, ScholarChainRuntimeConfig] =
    ConfigLoader.loadRuntime(env).left.map(_.map(e => s"${e.path}: ${e.message}").mkString("; "))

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

  private def portsOrUnready(
      paths: Option[RuntimePaths],
      rag: RuntimeConfig,
      cap: ProcessSpendCap,
      env: Map[String, String],
      props: String => Option[String],
      log: ServiceLog
  ): RuntimePorts =
    RagRuntime.ports(paths, rag, cap, env, props, Clock.system, Sleeper.thread) match
      case Right(p) => p
      case Left(e)  =>
        log.warn("runtime.unavailable", None, "reason" -> e)
        RagRuntime.unready

  private def serve(rc: ScholarChainRuntimeConfig, c: Composition): Either[String, RunningServer] =
    val h = rc.services.http
    try
      Right(
        HttpServer
          .start(c.app, h.bindHost, h.port, h.workerThreads, h.maxBodyBytes, h.readTimeoutMs)
      )
    catch
      case NonFatal(e) =>
        c.close()
        Left(s"cannot bind the HTTP listener: ${e.getClass.getSimpleName}")

// Opens rag `collab-workflow-v1` over the storage local runtime stand-in (the only runtime read
// adapter rag provides; AWS-backed reads arrive with Phase 14). Query embeddings are not wired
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
