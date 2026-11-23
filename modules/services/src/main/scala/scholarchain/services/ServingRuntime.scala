package scholarchain.services

import java.nio.file.{Path, Paths}
import java.util.concurrent.{CountDownLatch, TimeUnit}
import java.util.concurrent.atomic.AtomicReference
import scholarchain.core.config.{ImageStandinConfig, ServingBackend, ServingConfig}
import scholarchain.rag.runtime.{ProcessSpendCap, RuntimeConfig}
import scholarchain.storage.StorageError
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
//      - `aws`: the typed [[RuntimeUnavailable.AwsNotImplemented]] (D1 Track 2, Phase 15).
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
  case AwsNotImplemented
      extends RuntimeUnavailable(
        ServingBackend.Aws.wire,
        "",
        "serving backend 'aws' is not implemented until Track 2 (Phase 15)"
      )

  /** The data-index verification refused the baked data root (storage `e.message` only). */
  case DataRootRefused(dataRoot: String, message: String)
      extends RuntimeUnavailable(ServingBackend.ImageStandin.wire, dataRoot, message)

  /** The runtime paths were selected but opening them failed. */
  case OpenFailed(source: String, runRoot: String, message: String)
      extends RuntimeUnavailable(source, runRoot, message)

/** Where the selected runtime paths came from. */
enum RuntimeSource(val wire: String):
  case Cli                                      extends RuntimeSource("cli")
  case ImageStandin(verified: VerifiedDataRoot) extends RuntimeSource("image-standin")

final case class SelectedRuntime(source: RuntimeSource, paths: Main.RuntimePaths)

/**
 * The startup dependencies that tests replace: the data-index verifier and the runtime opener.
 * Production verifies with storage's `DataIndexVerifier`, bounded by the configured
 * `services.runtime.image-standin.max-files` and `max-total-bytes` (P14-1-7), and opens with
 * `RagRuntime.ports`.
 */
final case class StartupDeps(
    verify: ImageStandinConfig => Either[StorageError, VerifiedDataRoot],
    open: (Main.RuntimePaths, RuntimeConfig, ProcessSpendCap) => Either[String, RuntimePorts]
)

object StartupDeps:
  /** The verification of the configured data root within the configured bounds. */
  def verifyConfigured(s: ImageStandinConfig): Either[StorageError, VerifiedDataRoot] =
    DataIndexVerifier(s.maxFiles, s.maxTotalBytes).verify(Paths.get(s.dataRoot))

  def production(env: Map[String, String], props: String => Option[String]): StartupDeps =
    StartupDeps(
      verifyConfigured,
      (p, cfg, cap) =>
        RagRuntime.ports(
          Some(p),
          cfg,
          cap,
          env,
          props,
          scholarchain.storage.Clock.system,
          scholarchain.storage.Sleeper.thread
        )
    )

/**
 * The request handler of a live process whose runtime is opened after the listener is bound
 * (P14-1-1). Until the runtime is decided, and for the life of the task when it fails, requests go
 * to the unready composition (`/healthz` 200, `/readyz` 503, the v1 routes 503 NOT_READY); once the
 * ready composition is installed, every request goes to it. Both compositions share one set of
 * request-state stores; the counters of `/metrics` are those of the composition that serves.
 */
final class LateRuntime private[services] (unready: Composition) extends RequestHandler:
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
        serving.backend match
          case ServingBackend.Aws          => Left(RuntimeUnavailable.AwsNotImplemented)
          case ServingBackend.ImageStandin =>
            val s = serving.imageStandin
            verify(s) match
              case Left(e)  => Left(RuntimeUnavailable.DataRootRefused(s.dataRoot, e.message))
              case Right(v) =>
                val paths = Main.RuntimePaths(
                  v.runRoot,
                  v.storeRoot,
                  Paths.get(s.auditRoot),
                  Some(v.erRoot),
                  ragConfig,
                  prompts
                )
                Right(SelectedRuntime(RuntimeSource.ImageStandin(v), paths))

  /** Opens the selected runtime; an open failure is typed with the run root and the reason. */
  def open(
      selected: SelectedRuntime,
      rag: RuntimeConfig,
      cap: ProcessSpendCap,
      deps: StartupDeps
  ): Either[RuntimeUnavailable, RuntimePorts] =
    deps
      .open(selected.paths, rag, cap)
      .left
      .map(m =>
        RuntimeUnavailable.OpenFailed(selected.source.wire, selected.paths.runRoot.toString, m)
      )
