package scholarchain.services

import java.util.concurrent.{
  ExecutorService,
  RejectedExecutionException,
  TimeUnit,
  TimeoutException,
  ExecutionException
}
import scala.util.control.NonFatal
import scholarchain.core.config.ResilienceConfig
import scholarchain.storage.{Clock, Sleeper, StorageError}

// ---------------------------------------------------------------------------------------------
// Timeouts, bounded retries, and a circuit breaker around each downstream port. Values come from
// `services.resilience.*`, `operations.downstream-timeout-ms`, and `services.graph.timeout-ms`.
// ---------------------------------------------------------------------------------------------

// A failure of a downstream port, as the services see it. Details hold no credential or text.
enum DownstreamError:
  // Throttling, 5xx, transient I/O: retried within the bound.
  case Retryable(port: String, detail: String)

  // Every other failure: never retried.
  case Final(port: String, detail: String)

  // The call did not finish within its timeout. Not retried: the call may still be running, and a
  // retry would spend the same budget again.
  case TimedOut(port: String, afterMillis: Long)

  // The port's circuit breaker is open; no call was made.
  case CircuitOpen(port: String, retryAfterMillis: Long)

  // The bounded executor for downstream calls is saturated; no call was made.
  case Busy(port: String)

  // A bounded store holds only unfinished records (in-progress reservations, running jobs), which
  // are never evicted; the new record was refused. The dependency is healthy.
  case Full(port: String)

  // Phase 11 rulings 3 and 4: the stores do not serve one agreed COMPLETE run. `code` is the
  // storage fail-closed code (`NO_ACTIVE_RUN`, `RUN_NOT_COMPLETE`, `RUN_MISMATCH`); the storage
  // message (which names run IDs) is not kept. Not retried, and not a breaker failure: the
  // dependency answered, it only refuses to serve a partial run.
  case NotServed(port: String, code: String)

  // Phase 11 ruling 6: the process-wide LLM spend cap refused the model call. Not retried.
  case BudgetExhausted(port: String)

  def portName: String = this match
    case Retryable(p, _)    => p
    case Final(p, _)        => p
    case TimedOut(p, _)     => p
    case CircuitOpen(p, _)  => p
    case Busy(p)            => p
    case Full(p)            => p
    case NotServed(p, _)    => p
    case BudgetExhausted(p) => p

  def retryable: Boolean = this match
    case Retryable(_, _) => true
    case _               => false

  // Whether this failure says the dependency is unhealthy (it counts against the breaker).
  def unhealthy: Boolean = this match
    case Retryable(_, _) | TimedOut(_, _) => true
    case _                                => false

  // The typed HTTP error of this failure.
  def apiError: ApiError = this match
    case Retryable(p, _) =>
      ApiError(ErrorCode.DownstreamFailure, "a downstream dependency failed", Some(portOf(p)))
    case Final(p, _) =>
      ApiError(ErrorCode.DownstreamFailure, "a downstream dependency failed", Some(portOf(p)))
    case TimedOut(p, ms) =>
      val d = ujson.Obj("port" -> p, "timeoutMs" -> ms.toDouble)
      ApiError(ErrorCode.DownstreamTimeout, "a downstream dependency timed out", Some(d))
    case CircuitOpen(p, ms) =>
      val secs = math.max(1L, (ms + 999L) / 1000L)
      val msg  = "a downstream dependency is unavailable"
      ApiError(ErrorCode.CircuitOpen, msg, Some(portOf(p)), Some(secs))
    case Busy(p) =>
      ApiError(ErrorCode.CircuitOpen, "the service is saturated", Some(portOf(p)), Some(1L))
    case Full(p) =>
      ApiError(ErrorCode.QueueFull, "too many requests are in progress", Some(portOf(p)), Some(1L))
    case NotServed(p, c) =>
      val code = DownstreamError.servingCode(c)
      val msg  = "the stores do not serve one complete run; no partial data is returned"
      ApiError(code, msg, Some(portOf(p)))
    case BudgetExhausted(p) =>
      val msg = "the process-wide language-model spend cap is reached; no model call was made"
      ApiError(ErrorCode.LlmBudgetExhausted, msg, Some(portOf(p)))

  private def portOf(p: String): ujson.Obj = ujson.Obj("port" -> p)

object DownstreamError:
  // A fail-closed serving error (`StorageError.failClosedCode` defined) is `NotServed`, 503 with
  // its code; every other storage error is retryable or final as classified by storage.
  def of(port: String, e: StorageError): DownstreamError =
    e.failClosedCode match
      case Some(code)          => NotServed(port, code)
      case None if e.retryable => Retryable(port, e.message)
      case None                => Final(port, e.message)

  // The typed code of a storage fail-closed code; an unknown code is the mismatch (fail closed).
  def servingCode(code: String): ErrorCode = code match
    case StorageError.NoActiveRunCode    => ErrorCode.NoActiveRun
    case StorageError.RunNotCompleteCode => ErrorCode.RunNotComplete
    case _                               => ErrorCode.RunMismatch

// The circuit-breaker states.
enum BreakerState(val wire: String):
  case Closed   extends BreakerState("CLOSED")
  case Open     extends BreakerState("OPEN")
  case HalfOpen extends BreakerState("HALF_OPEN")

// A consecutive-failure circuit breaker. CLOSED: `failureThreshold` consecutive unhealthy
// failures open it. OPEN: every call is refused until `openMillis` have passed. HALF_OPEN: at most
// `halfOpenCalls` trial calls run at a time; `halfOpenCalls` successes close it, one failure
// reopens it. Mutable state under this object's monitor (one breaker per port, shared by the
// request threads of the process).
final class CircuitBreaker(
    val name: String,
    failureThreshold: Int,
    openMillis: Long,
    halfOpenCalls: Int,
    clock: Clock
):
  private var st        = BreakerState.Closed
  private var failures  = 0
  private var openUntil = 0L
  private var trials    = 0
  private var successes = 0

  def state: BreakerState = synchronized {
    if st == BreakerState.Open && clock.nowMillis() >= openUntil then BreakerState.HalfOpen
    else st
  }

  // Right(()) admits one call; Left(ms) refuses it, with the time until the breaker may admit.
  def acquire(): Either[Long, Unit] = synchronized {
    val now = clock.nowMillis()
    if st == BreakerState.Open && now >= openUntil then
      st = BreakerState.HalfOpen
      trials = 0
      successes = 0
    st match
      case BreakerState.Closed   => Right(())
      case BreakerState.Open     => Left(openUntil - now)
      case BreakerState.HalfOpen =>
        if trials < halfOpenCalls then
          trials += 1
          Right(())
        else Left(1L)
  }

  def onSuccess(): Unit = synchronized {
    st match
      case BreakerState.HalfOpen =>
        successes += 1
        trials = math.max(0, trials - 1)
        if successes >= halfOpenCalls then
          st = BreakerState.Closed
          failures = 0
      case _ => failures = 0
  }

  // A call that was admitted but never reached the dependency (the executor was saturated).
  def release(): Unit = synchronized {
    if st == BreakerState.HalfOpen then trials = math.max(0, trials - 1)
  }

  def onFailure(): Unit = synchronized {
    st match
      case BreakerState.HalfOpen => open()
      case BreakerState.Closed   =>
        failures += 1
        if failures >= failureThreshold then open()
      case BreakerState.Open => ()
  }

  private def open(): Unit =
    st = BreakerState.Open
    openUntil = clock.nowMillis() + openMillis
    failures = 0
    trials = 0
    successes = 0

// Exponential backoff without jitter (deterministic): attempt n (1-based) waits
// `min(maxDelay, baseDelay * 2^(n-1))` before attempt n + 1.
final case class RetryPolicy(maxAttempts: Int, baseDelayMillis: Long, maxDelayMillis: Long):
  def delay(attempt: Int): Long =
    val shift = math.min(attempt - 1, 30)
    math.min(maxDelayMillis, baseDelayMillis * (1L << shift))

object RetryPolicy:
  def of(r: ResilienceConfig): RetryPolicy =
    RetryPolicy(r.retryMaxAttempts, r.retryBaseDelayMs, r.retryMaxDelayMs)

  // No retry: for the Graph-RAG workflow, whose LLM client already retries transport errors
  // (rag `BudgetedLlm`), so a service-level retry would rerun every stage and spend the model
  // budget again.
  val Once: RetryPolicy = RetryPolicy(1, 0L, 0L)

// One downstream port behind a timeout, a bounded retry, and a circuit breaker. Each attempt runs
// on the bounded `executor` and is abandoned (interrupted) after `timeoutMillis`.
final class Guard(
    val port: String,
    val breaker: CircuitBreaker,
    retry: RetryPolicy,
    timeoutMillis: Long,
    executor: ExecutorService,
    sleeper: Sleeper,
    metrics: Metrics
):
  private def attempt[A](f: () => Either[DownstreamError, A]): Either[DownstreamError, A] =
    val task: java.util.concurrent.Callable[Either[DownstreamError, A]] = () =>
      try f()
      catch case NonFatal(e) => Left(DownstreamError.Final(port, e.getClass.getSimpleName))
    try
      val fut = executor.submit(task)
      try fut.get(timeoutMillis, TimeUnit.MILLISECONDS)
      catch
        case _: TimeoutException =>
          fut.cancel(true)
          metrics.inc(s"downstream.$port.timeouts")
          Left(DownstreamError.TimedOut(port, timeoutMillis))
        case e: ExecutionException =>
          Left(DownstreamError.Final(port, e.getCause.getClass.getSimpleName))
        case _: InterruptedException =>
          fut.cancel(true)
          Thread.currentThread().interrupt()
          Left(DownstreamError.Final(port, "interrupted"))
    catch case _: RejectedExecutionException => Left(DownstreamError.Busy(port))

  def call[A](f: () => Either[DownstreamError, A]): Either[DownstreamError, A] =
    @scala.annotation.tailrec
    def go(n: Int): Either[DownstreamError, A] =
      breaker.acquire() match
        case Left(ms) =>
          metrics.inc(s"circuit.$port.rejected")
          Left(DownstreamError.CircuitOpen(port, ms))
        case Right(()) =>
          val out = attempt(f)
          out match
            case Left(DownstreamError.Busy(_)) => breaker.release()
            case Left(e) if e.unhealthy        => breaker.onFailure()
            case _                             => breaker.onSuccess()
          out match
            case Left(e) if e.retryable && n < retry.maxAttempts =>
              metrics.inc(s"downstream.$port.retries")
              sleeper.sleep(retry.delay(n))
              go(n + 1)
            case other => other
    go(1)
