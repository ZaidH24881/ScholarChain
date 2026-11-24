package scholarchain.services

import java.nio.file.{Path, Paths}
import java.util.concurrent.{CountDownLatch, TimeUnit}
import java.util.concurrent.atomic.AtomicReference
import scholarchain.core.config.{
  ImageStandinConfig,
  ScholarChainRuntimeConfig,
  ServingBackend,
  ServingConfig
}
import scholarchain.rag.runtime.{ProcessSpendCap, RuntimeConfig, RuntimeReadPorts, RuntimeReads}
import scholarchain.storage.{Clock, Sleeper, StorageError}
import scholarchain.storage.aws.{AwsReadSettings, AwsReads, AwsRequestRecords}
import scholarchain.storage.local.{DataIndexVerifier, VerifiedDataRoot}

// ---------------------------------------------------------------------------------------------
// Runtime selection at startup (Phase 14, work order 09; `docs/agent-runs/phase-14/
// prep-interfaces.md` sections 2, 4, and 5; human ruling E1 points 1c and 1d).
//
// Precedence:
//   1. the CLI runtime paths (`--run-root --store --audit`, with the optional `--er-decisions`),
//      when given, for local runs; no data index is involved;
//   2. otherwise `services.runtime.serving-backend`:
//      - `image-standin`: the baked data root (`services.runtime.image-standin.data-root`) is
//        verified against its `data-index.json` by storage's `DataIndexVerifier`, within
//        `services.runtime.image-standin.max-files` and `max-total-bytes`; only a verified root is
//        opened, from its `run/`, `store/`, and `er/` subtrees, with the audit root
//        `services.runtime.image-standin.audit-root`;
//      - `aws` (Phase 15, prep-interfaces section 4): the hybrid. The baked data root is verified and
//        opened exactly as for `image-standin`; then graph reads come from Neptune, vector search and
//        stored vectors from S3 Vectors, and semantic-context documents from S3. It is refused
//        ([[RuntimeUnavailable.AwsRefused]]) unless those stores serve the baked run, COMPLETE.
// The prompts directory is `--prompts-dir` when given, else `services.runtime.prompts-dir`
// (`prompts` locally; the image sets `/opt/scholarchain/prompts`).
//
// Selection and open run on one background thread after the HTTP listener is bound (`Main`,
// `LateRuntime`; P14-1-1): until they finish the process is live but unready. Every refusal leaves
// it unready for the life of the task (`/healthz` 200, `/readyz` 503, the v1 routes 503 NOT_READY) and is
// logged once with the failing path and the reason, never file content.
// ---------------------------------------------------------------------------------------------

/** Why no runtime was opened. `path` names the failing path (not secret); `reason` is bounded. */
enum RuntimeUnavailable(val backend: String, val path: String, val reason: String):
  /**
   * The `aws` hybrid was refused. `code` is the storage fail-closed code (`NO_ACTIVE_RUN`,
   * `RUN_NOT_COMPLETE`, `RUN_MISMATCH`), `AWS_CONFIG`, or `AWS_OPEN_FAILED`.
   */
  case AwsRefused(code: String, runRoot: String, message: String)
      extends RuntimeUnavailable(ServingBackend.Aws.wire, runRoot, s"$code: $message")

  /** The data-index verification refused the baked data root (storage `e.message` only). */
  case DataRootRefused(
      dataRoot: String,
      message: String,
      source: String = ServingBackend.ImageStandin.wire
  ) extends RuntimeUnavailable(source, dataRoot, message)

  /** The runtime paths were selected but opening them failed. */
  case OpenFailed(source: String, runRoot: String, message: String)
      extends RuntimeUnavailable(source, runRoot, message)

/** Where the selected runtime paths came from. */
enum RuntimeSource(val wire: String):
  case Cli                                      extends RuntimeSource("cli")
  case ImageStandin(verified: VerifiedDataRoot) extends RuntimeSource("image-standin")
  case AwsHybrid(verified: VerifiedDataRoot)    extends RuntimeSource("aws-hybrid")

  /** The verified baked data root, when the source has one. */
  def verifiedRoot: Option[VerifiedDataRoot] = this match
    case RuntimeSource.Cli             => None
    case RuntimeSource.ImageStandin(v) => Some(v)
    case RuntimeSource.AwsHybrid(v)    => Some(v)

object RuntimeSource:
  /** Which store answers what in the hybrid, as the startup line reports it. */
  val HybridServing: String =
    "backend=aws-hybrid graph=neptune vectors=s3-vectors analytics=image"

final case class SelectedRuntime(source: RuntimeSource, paths: Main.RuntimePaths)

/**
 * The startup dependencies that tests replace: the data-index verifier and the runtime opener.
 * Production verifies with storage's `DataIndexVerifier`, bounded by the configured
 * `services.runtime.image-standin.max-files` and `max-total-bytes` (P14-1-7), and opens with
 * `RagRuntime.ports`. `records` opens the shared request records (it makes no call).
 */
final case class StartupDeps(
    verify: ImageStandinConfig => Either[StorageError, VerifiedDataRoot],
    open: OpenRequest => Either[OpenFailure, RuntimePorts],
    records: ScholarChainRuntimeConfig => Either[String, SharedRecords] = StartupDeps.dynamoRecords
)

/** What the opener needs: the selected paths, the configurations, and the process spend cap. */
final case class OpenRequest(
    selected: SelectedRuntime,
    rc: ScholarChainRuntimeConfig,
    serving: ServingConfig,
    rag: RuntimeConfig,
    cap: ProcessSpendCap
)

/** Why an open failed. `awsCode` is set when the AWS side of the hybrid refused. */
final case class OpenFailure(message: String, awsCode: Option[String] = None)

object StartupDeps:
  /** The verification of the configured data root within the configured bounds. */
  def verifyConfigured(s: ImageStandinConfig): Either[StorageError, VerifiedDataRoot] =
    DataIndexVerifier(s.maxFiles, s.maxTotalBytes).verify(Paths.get(s.dataRoot))

  def production(env: Map[String, String], props: String => Option[String]): StartupDeps =
    StartupDeps(
      verifyConfigured,
      RagRuntime.ports(
        _,
        env,
        props,
        scholarchain.storage.Clock.system,
        scholarchain.storage.Sleeper.thread
      )
    )

  // The DynamoDB request records, living as long as the memory records (`job-ttl-seconds`).
  def dynamoRecords(rc: ScholarChainRuntimeConfig): Either[String, SharedRecords] =
    AwsRequestRecords
      .open(rc, rc.services.query.jobTtlSeconds)
      .map(r => SharedRecords(r.store, () => r.close()))
      .left
      .map(e => s"the request records: ${e.message}")

/**
 * The request handler of a live process whose runtime is opened after the listener is bound
 * (P14-1-1). Until the runtime is decided, and for the life of the task when it fails, requests go
 * to the unready composition (`/healthz` 200, `/readyz` 503, the v1 routes 503 NOT_READY); once the
 * ready composition is installed, every request goes to it. Both compositions share one set of
 * request-state stores; the counters of `/metrics` are those of the composition that serves.
 */
final class LateRuntime private[services] (unready: Composition, onClose: () => Unit = () => ())
    extends RequestHandler:
  import LateRuntime.State

  // SHARED MUTABLE STATE, JUSTIFIED (CLAUDE.md determinism invariant). The one background
  // `runtime-open` thread decides the runtime while the HTTP worker threads already serve; this
  // single atomic reference is how the decision is published to them. It leaves `Pending` at most
  // once, by compare-and-set (`install`, `fail`, or `close`), and is never written again, so every
  // reader sees either `Pending` or the one final state, and no lock or second write is needed. A
  // `close` that wins against a later `install` makes the installer close its own composition.
  private val state   = AtomicReference[State](State.Pending)
  private val decided = CountDownLatch(1)

  def handle(r: ApiRequest): ApiResponse = state.get() match
    case State.Ready(c, _, _) => c.app.handle(r)
    case _                    => unready.app.handle(r)

  /** Whether the ready composition is installed. */
  def ready: Boolean = state.get().isInstanceOf[State.Ready]

  /** The decision and the startup milliseconds, once decided; `None` while pending or closed. */
  def decision: Option[(Either[RuntimeUnavailable, SelectedRuntime], Long)] = state.get() match
    case State.Ready(_, s, ms) => Some((Right(s), ms))
    case State.Failed(u, ms)   => Some((Left(u), ms))
    case _                     => None

  /** Waits up to `millis` for the decision; true when the runtime was decided or closed. */
  def awaitDecided(millis: Long): Boolean = decided.await(millis, TimeUnit.MILLISECONDS)

  private[services] def install(c: Composition, s: SelectedRuntime, millis: Long): Boolean =
    val ok = state.compareAndSet(State.Pending, State.Ready(c, s, millis))
    if !ok then c.close()
    decided.countDown()
    ok

  private[services] def fail(u: RuntimeUnavailable, millis: Long): Boolean =
    val ok = state.compareAndSet(State.Pending, State.Failed(u, millis))
    decided.countDown()
    ok

  def close(): Unit =
    val _ = state.compareAndSet(State.Pending, State.Closed)
    decided.countDown()
    state.get() match
      case State.Ready(c, _, _) => c.close()
      case _                    => ()
    unready.close()
    onClose()

object LateRuntime:
  enum State:
    case Pending
    case Ready(composition: Composition, selected: SelectedRuntime, startupMillis: Long)
    case Failed(reason: RuntimeUnavailable, startupMillis: Long)
    case Closed

object ServingRuntime:
  /** The prompts directory: the flag when given, else the configured one. */
  def promptsDir(opts: Map[String, String], serving: ServingConfig): Path =
    Paths.get(opts.getOrElse("prompts-dir", serving.promptsDir))

  /**
   * Selects the runtime paths (see the header). `cli` is the result of `Main.runtimePaths`. The
   * verifier runs only for `image-standin` without CLI paths; nothing is opened here.
   */
  def select(
      cli: Option[Main.RuntimePaths],
      serving: ServingConfig,
      verify: ImageStandinConfig => Either[StorageError, VerifiedDataRoot],
      ragConfig: Option[Path],
      prompts: Path
  ): Either[RuntimeUnavailable, SelectedRuntime] =
    cli match
      case Some(p) => Right(SelectedRuntime(RuntimeSource.Cli, p))
      case None    =>
        val s = serving.imageStandin
        verify(s) match
          case Left(e) =>
            Left(RuntimeUnavailable.DataRootRefused(s.dataRoot, e.message, serving.backend.wire))
          case Right(v) =>
            val paths = Main.RuntimePaths(
              v.runRoot,
              v.storeRoot,
              Paths.get(s.auditRoot),
              Some(v.erRoot),
              ragConfig,
              prompts
            )
            val source = serving.backend match
              case ServingBackend.Aws          => RuntimeSource.AwsHybrid(v)
              case ServingBackend.ImageStandin => RuntimeSource.ImageStandin(v)
            Right(SelectedRuntime(source, paths))

  /** Opens the selected runtime; an open failure is typed with the run root and the reason. */
  def open(
      request: OpenRequest,
      deps: StartupDeps
  ): Either[RuntimeUnavailable, RuntimePorts] =
    val runRoot = request.selected.paths.runRoot.toString
    deps
      .open(request)
      .left
      .map(f =>
        f.awsCode match
          case Some(code) => RuntimeUnavailable.AwsRefused(code, runRoot, f.message)
          case None       =>
            RuntimeUnavailable.OpenFailed(request.selected.source.wire, runRoot, f.message)
      )

// The `aws` hybrid over a baked runtime (Phase 15, prep-interfaces section 4).
object AwsHybrid:
  val ConfigCode: String = "AWS_CONFIG"
  val OpenCode: String   = "AWS_OPEN_FAILED"

  type Opener = (AwsReadSettings, String) => Either[StorageError, AwsReads]

  def opener(clock: Clock, sleeper: Sleeper): Opener = AwsReads.open(_, _, clock, sleeper)

  /**
   * Opens the AWS reads of the baked run, or the typed refusal. Nothing stays open on a refusal.
   */
  def open(
      rc: ScholarChainRuntimeConfig,
      bakedRunId: String,
      opener: Opener
  ): Either[OpenFailure, (AwsReadSettings, AwsReads)] =
    for
      settings <- AwsReadSettings
        .from(rc)
        .left
        .map(es => OpenFailure(es.mkString("; "), Some(ConfigCode)))
      reads <- opener(settings, bakedRunId).left
        .map(e => OpenFailure(e.message, Some(e.failClosedCode.getOrElse(OpenCode))))
    yield (settings, reads)

  /** The baked ports with the graph, vector, and document reads (and their pointers) replaced. */
  def over(baked: RuntimeReadPorts, aws: AwsReads): RuntimeReadPorts =
    baked.copy(
      graph = aws.graph,
      collaboration = aws.collaboration(baked.analytics),
      vectorSearch = aws.vectorSearch,
      semanticContext = aws.semanticContext,
      graphPointers = aws.pointers
    )

  /** Readiness: every AWS store and the baked analytics still serve the baked run. */
  def activeRun(aws: AwsReads, reads: RuntimeReads): Either[StorageError, String] =
    aws.ready().flatMap(_ => reads.servingRun)
