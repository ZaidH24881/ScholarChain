package scholarchain.storage

/** Wall-clock milliseconds; injected so tests control time. */
trait Clock:
  def nowMillis(): Long

object Clock:
  val system: Clock = () => System.currentTimeMillis()

/** Blocking wait; injected so tests take no wall-clock time. */
trait Sleeper:
  def sleep(millis: Long): Unit

object Sleeper:
  val thread: Sleeper = millis => if millis > 0 then Thread.sleep(millis)

/**
 * The one bounded retry policy of every storage component (values from configuration, never
 * literals in main code).
 *
 * @param maxAttempts
 *   calls per logical operation, including the first (in `[1, MaxAttemptsLimit]`)
 * @param baseDelayMillis
 *   backoff base: attempt `n` (1-based) waits a uniformly random time in `[0, min(maxDelayMillis,
 *   baseDelayMillis * 2^(n-1))]` before attempt `n + 1` (exponential backoff with full jitter)
 * @param maxDelayMillis
 *   upper bound of one wait (`>= baseDelayMillis`)
 * @param totalDeadlineMillis
 *   no further attempt starts when the elapsed time plus the next wait would exceed this bound
 */
final case class RetrySettings(
    maxAttempts: Int,
    baseDelayMillis: Long,
    maxDelayMillis: Long,
    totalDeadlineMillis: Long
)

object RetrySettings:
  /** Contract sanity limit on `maxAttempts`, so a typo cannot configure an unbounded retry. */
  val MaxAttemptsLimit: Int = 20

  def errors(r: RetrySettings, path: String): Vector[String] =
    Vector(
      Option.when(r.maxAttempts < 1 || r.maxAttempts > MaxAttemptsLimit)(
        s"$path.max-attempts must be in [1, $MaxAttemptsLimit], was ${r.maxAttempts}"
      ),
      Option.when(r.baseDelayMillis < 0)(
        s"$path.base-delay-ms must be >= 0, was ${r.baseDelayMillis}"
      ),
      Option.when(r.maxDelayMillis < r.baseDelayMillis)(
        s"$path.max-delay-ms must be >= base-delay-ms, was ${r.maxDelayMillis}"
      ),
      Option.when(r.totalDeadlineMillis < 1)(
        s"$path.total-deadline-ms must be >= 1, was ${r.totalDeadlineMillis}"
      )
    ).flatten

/** One step of a retried operation. */
enum Step[+S, +A]:
  /** Finished with a result. */
  case Done(value: A)

  /** Partly done: retry with the remaining state (for example unprocessed batch items). */
  case Continue(remaining: S, cause: StorageError)

/**
 * Applies [[RetrySettings]]. Ports are single-attempt; every component wraps its port calls here,
 * so one logical operation makes at most `maxAttempts` calls. A non-retryable error ends the
 * operation at once. `random` draws the jitter; tests pass a seeded instance. The instance is not
 * shared across threads by the storage components; `java.util.Random` is thread-safe if it is.
 */
final class Retrier(
    val settings: RetrySettings,
    clock: Clock,
    sleeper: Sleeper,
    random: java.util.Random
):
  /** The jitter cap of the wait after attempt `attempt` (1-based). */
  def backoffCap(attempt: Int): Long =
    val base = settings.baseDelayMillis
    val exp  = math.max(0, math.min(attempt - 1, 62))
    val raw  =
      if base == 0 then 0L
      else
        val shifted = base << exp
        // overflow guard: the shift must be reversible and stay positive
        if shifted <= 0 || (shifted >> exp) != base then Long.MaxValue else shifted
    math.min(settings.maxDelayMillis, raw)

  /** A full-jitter wait in `[0, backoffCap(attempt)]`. */
  def delayFor(attempt: Int): Long =
    val cap = backoffCap(attempt)
    if cap <= 0 then 0L else random.nextLong(cap + 1)

  /** Run a single-shot operation. */
  def run[A](op: => Either[StorageError, A]): Either[StorageError, A] =
    loop[Unit, A](())(_ => op.map(Step.Done(_)))

  /** Run an operation that can finish partly; each call, failed or partial, is one attempt. */
  def loop[S, A](initial: S)(step: S => Either[StorageError, Step[S, A]]): Either[StorageError, A] =
    val start                                   = clock.nowMillis()
    var attempt                                 = 1
    var state                                   = initial
    var result: Option[Either[StorageError, A]] = None
    while result.isEmpty do
      val cause: Option[StorageError] = step(state) match
        case Right(Step.Done(a))          => result = Some(Right(a)); None
        case Right(Step.Continue(s, why)) => state = s; Some(why)
        case Left(e) if !e.retryable      => result = Some(Left(e)); None
        case Left(e)                      => Some(e)
      cause.foreach { why =>
        if attempt >= settings.maxAttempts then
          result = Some(Left(StorageError.RetriesExhausted(why, attempt, "max attempts")))
        else
          val delay   = delayFor(attempt)
          val elapsed = clock.nowMillis() - start
          if elapsed + delay > settings.totalDeadlineMillis then
            result = Some(Left(StorageError.RetriesExhausted(why, attempt, "deadline")))
          else
            sleeper.sleep(delay)
            attempt += 1
      }
    result.get
