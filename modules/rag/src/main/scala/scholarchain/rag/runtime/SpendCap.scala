package scholarchain.rag.runtime

import java.util.concurrent.atomic.AtomicBoolean

// ---------------------------------------------------------------------------------------------
// The process-wide cumulative LLM spend cap (Phase 11, human ruling 6, finding B04-2). The
// per-query `BudgetedLlm` budget bounds one query; this cap bounds the whole process, so a client
// that loops queries cannot spend without limit. Key: `scholarchain-rag.runtime.llm.
// max-total-usd-per-process` (packaged default 2.00 USD). A time-window cap is not required.
//
// Rule: before every attempt the caller reserves the attempt's worst case (estimated input tokens
// plus the output cap, at the configured prices). The reservation succeeds only when the settled
// spend plus every open reservation plus this worst case stays within the cap; the check and the
// reservation are one step under this object's monitor, so concurrent callers can never both pass
// on the same headroom. After the attempt the reservation is settled with the actual cost. Hence
// the committed amount (settled plus reserved) never exceeds the cap; the settled spend exceeds it
// only if an attempt's actual cost exceeds its own worst case, so by less than one call's maximum
// cost. Mutable state: three counters under this object's monitor (justified: one process-wide
// instance shared by concurrent queries is the point of the cap).
//
// A refused reservation writes exactly one log line: a JSON object with the event name, the error
// code, the stage name (only `[a-z-]`, from code, never from a model), and the USD amounts. It
// never holds a credential, prompt text, question text, or model text.
// ---------------------------------------------------------------------------------------------

// One open reservation: the worst case of one attempt. Settled at most once.
final class SpendReservation private[runtime] (val amountUsd: BigDecimal):
  private[runtime] val open: AtomicBoolean = AtomicBoolean(true)

final class ProcessSpendCap(val capUsd: BigDecimal, log: String => Unit):
  require(capUsd > 0, "the process LLM spend cap must be > 0")

  private var settled  = BigDecimal(0)
  private var reserved = BigDecimal(0)
  private var refused  = 0L

  // Actual cost of every settled attempt.
  def spentUsd: BigDecimal = synchronized(settled)

  // Worst cases of the attempts in flight.
  def reservedUsd: BigDecimal = synchronized(reserved)

  // Settled plus reserved: what the cap is checked against.
  def committedUsd: BigDecimal = synchronized(settled + reserved)

  // Reservations refused since the process started.
  def refusals: Long = synchronized(refused)

  // Reserve `worstUsd` for one attempt of `stage`, or refuse with `LlmFailure.ProcessBudget`.
  def reserve(stage: String, worstUsd: BigDecimal): Either[LlmFailure, SpendReservation] =
    val worst   = worstUsd.max(BigDecimal(0))
    val outcome = synchronized {
      val committed = settled + reserved
      if committed + worst > capUsd then
        refused += 1
        Left(LlmFailure.ProcessBudget(committed, worst, capUsd))
      else
        reserved += worst
        Right(SpendReservation(worst))
    }
    outcome.left.foreach(f => log(ProcessSpendCap.logLine(stage, f)))
    outcome

  // Replace a reservation by the attempt's actual cost. A second settle of the same reservation is
  // ignored, so a `finally` may settle defensively.
  def settle(held: SpendReservation, actualUsd: BigDecimal): Unit =
    if held.open.compareAndSet(true, false) then
      synchronized {
        reserved -= held.amountUsd
        settled += actualUsd.max(BigDecimal(0))
      }

object ProcessSpendCap:
  // The configuration key and the abstention code of a refused reservation.
  val Key: String  = "scholarchain-rag.runtime.llm.max-total-usd-per-process"
  val Code: String = "LLM_BUDGET_EXHAUSTED"

  // The upper bound validation accepts for the cap (the project's $25 cap, as for the per-run
  // budget).
  val MaxCapUsd: BigDecimal = BigDecimal(25)

  // The default log sink: standard error, one line per refusal.
  val StdErr: String => Unit = line => System.err.println(line)

  private val StagePattern = "^[a-z][a-z-]{0,31}$".r

  private def usd(b: BigDecimal): String = b.bigDecimal.stripTrailingZeros.toPlainString

  // The refusal's log line. `stage` is written only when it is a short code name.
  def logLine(stage: String, f: LlmFailure): String =
    val (committed, worst, cap) = f match
      case LlmFailure.ProcessBudget(c, w, k) => (c, w, k)
      case _                                 => (BigDecimal(0), BigDecimal(0), BigDecimal(0))
    val safeStage = Option(stage).filter(StagePattern.matches).getOrElse("other")
    ujson.write(
      ujson.Obj(
        "event"        -> "llm_budget_exhausted",
        "code"         -> Code,
        "stage"        -> safeStage,
        "capUsd"       -> usd(cap),
        "committedUsd" -> usd(committed),
        "worstCaseUsd" -> usd(worst)
      )
    )

  // A new, unshared cap from the configured value (tests and single-run tools).
  def of(l: LlmSettings, log: String => Unit): ProcessSpendCap =
    ProcessSpendCap(l.maxTotalUsdPerProcess, log)

  private var shared: Option[ProcessSpendCap] = None

  // THE process-wide instance. The first call creates it from `l`; every later call returns the
  // same instance, so every query of the process draws on one cap. A later call that names a
  // different cap is refused (fail fast at startup), never silently ignored.
  def processWide(
      l: LlmSettings,
      log: String => Unit = StdErr
  ): Either[String, ProcessSpendCap] = synchronized {
    shared match
      case Some(c) if c.capUsd == l.maxTotalUsdPerProcess => Right(c)
      case Some(c)                                        =>
        Left(
          s"$Key: the process-wide cap is already ${usd(c.capUsd)} USD; " +
            s"a different value (${usd(l.maxTotalUsdPerProcess)} USD) is refused"
        )
      case None =>
        val c = of(l, log)
        shared = Some(c)
        Right(c)
  }

  // The cap of a `BudgetedLlm` built without one: the process-wide instance, created from the
  // packaged configuration when no caller has created it yet.
  def processDefault: ProcessSpendCap = synchronized {
    shared.getOrElse {
      val packaged = RuntimeConfig
        .load(None)
        .fold(e => throw IllegalStateException(e.take(3).mkString("; ")), identity)
      processWide(packaged.llm).fold(e => throw IllegalStateException(e), identity)
    }
  }
