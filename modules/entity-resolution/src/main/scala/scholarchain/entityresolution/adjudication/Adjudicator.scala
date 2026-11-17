package scholarchain.entityresolution.adjudication

import scala.util.control.NonFatal
import scholarchain.core.StableHash
import scholarchain.core.config.AdjudicationBudget

/**
 * Cache key of one adjudication: the request's input hash, the prompt version, the model ID, and
 * the policy version. Changing any of them misses the cache.
 */
final case class AdjudicationCacheKey(
    inputHash: String,
    promptVersion: String,
    modelId: String,
    policyVersion: String
):
  def render: String =
    AdjudicationCacheKey.Prefix + StableHash.idHash(
      AdjudicationCacheKey.Domain,
      inputHash,
      promptVersion,
      modelId,
      policyVersion
    )

object AdjudicationCacheKey:
  val Prefix: String = "adj:"
  val Domain: String = "scholarchain/er/adjudication-cache/v1"

/**
 * Immutable adjudication cache: rendered key to the raw response text. `put` returns a new cache,
 * so no mutable state is shared. Raw text is cached, and it is validated again on every use, so a
 * schema change can never revive a stale accepted answer.
 *
 * Only schema-valid replies that ended normally are cached ([[Adjudication]] decides).
 *
 * Never cached: invalid JSON, schema failures, replies that stopped at `max_tokens` or for any
 * other non-normal stop reason, refusals, transport failures, and credentials. Such a pair is
 * called again on the next run.
 */
final case class AdjudicationCache(entries: Map[String, String]):
  def get(key: AdjudicationCacheKey): Option[String]                 = entries.get(key.render)
  def put(key: AdjudicationCacheKey, raw: String): AdjudicationCache =
    AdjudicationCache(entries.updated(key.render, raw))
  def size: Int = entries.size

  /** JSON form: an `entries` object of rendered key to raw text, keys sorted. */
  def toJson: String =
    val sorted = entries.toSeq.sortBy(_._1).map((k, v) => k -> ujson.Str(v))
    ujson.write(ujson.Obj("entries" -> ujson.Obj.from(sorted)), indent = 2) + "\n"

object AdjudicationCache:
  val Empty: AdjudicationCache = AdjudicationCache(Map.empty)

  /** Reads the output of [[AdjudicationCache.toJson]]. */
  def fromJson(text: String): Either[String, AdjudicationCache] =
    val parsed =
      try Right(ujson.read(text))
      catch case NonFatal(e) => Left(s"unreadable cache: ${e.getClass.getSimpleName}")
    parsed.flatMap { js =>
      js.objOpt.flatMap(_.get("entries")).flatMap(_.objOpt) match
        case None    => Left("cache has no entries object")
        case Some(e) =>
          val strings = e.toVector.collect { case (k, ujson.Str(v)) => k -> v }
          if strings.size == e.size then Right(AdjudicationCache(strings.toMap))
          else Left("every cache entry must be a string")
    }

/** Token counts of one model call, as reported by the provider's `usage`. */
final case class TokenUsage(inputTokens: Long, outputTokens: Long)

/**
 * Outcome of one adjudication call attempt.
 *
 * Only [[CallOutcome.Replied]] carries model text, and that text must still pass the schema.
 *
 * Every other case leaves the pair unresolved (abstain); none can become accept or reject.
 */
enum CallOutcome:
  /** The model replied and ended normally; `text` is the concatenated text content. */
  case Replied(text: String, usage: Option[TokenUsage])

  /**
   * The model stopped for a non-normal reason (for example `max_tokens`, or none reported). The
   * text is never used or cached; the attempt is billable.
   */
  case Incomplete(stopReason: String, usage: Option[TokenUsage])

  /** The model stopped with the refusal stop reason. */
  case Refused(usage: Option[TokenUsage])

  /** The call failed; `billable` says whether the provider may have billed the attempt. */
  case Failed(reason: String, usage: Option[TokenUsage], billable: Boolean)

  /** Not attempted: the per-run call limit `llm-max-calls` was reached. */
  case CallLimitReached

  /** Not attempted: the worst-case cost would take the run above `cost.max-run-usd`. */
  case CostBudgetReached

/** An LLM adjudicator: returns the model's raw reply text, or an error, for one request. */
trait Adjudicator:
  def modelId: String
  def complete(request: AdjudicationRequest, prompt: RenderedPrompt): Either[String, String]

  /** One call attempt with its usage. The default wraps [[complete]] and reports no usage. */
  def call(request: AdjudicationRequest, prompt: RenderedPrompt): CallOutcome =
    complete(request, prompt) match
      case Right(text) => CallOutcome.Replied(text, None)
      case Left(error) => CallOutcome.Failed(error, None, billable = true)

  /** Releases any client resources. The default holds none. */
  def close(): Unit = ()

/**
 * Deterministic test adjudicator. `respond` maps a request to the raw reply text; it is pure, so
 * the same request always gets the same reply. It is for tests only and never calls a model.
 */
final class StubAdjudicator(val modelId: String, respond: AdjudicationRequest => String)
    extends Adjudicator:
  def complete(request: AdjudicationRequest, prompt: RenderedPrompt): Either[String, String] =
    Right(respond(request))

object StubAdjudicator:
  /** A well-formed reply with the given outcome that cites the two record IDs. */
  def reply(request: AdjudicationRequest, outcome: AdjudicationOutcome): String =
    ujson.write(
      ujson.Obj(
        "schemaVersion" -> AdjudicationSchema.Version,
        "candidateId"   -> request.candidateId,
        "outcome"       -> outcome.wire,
        "citedIds"      -> ujson.Arr(request.left.id, request.right.id)
      )
    )

/** One Messages API call: model, output cap, system text, and user text. No credential. */
final case class ModelCall(modelId: String, maxTokens: Int, system: String, user: String)

/** A provider reply: its text blocks in order, its stop reason, and its token usage. */
final case class ModelReply(
    texts: Vector[String],
    stopReason: Option[String],
    usage: Option[TokenUsage]
)

/** A transport failure. `reason` never holds a credential or a response body. */
final case class TransportFailure(reason: String, billable: Boolean)

/** The seam beneath an adjudicator: one Messages API call. Tests use in-memory fakes. */
trait ModelTransport:
  def send(call: ModelCall): Either[TransportFailure, ModelReply]
  def close(): Unit = ()

/**
 * A transport built on its first `send`: a dry run never builds a client or reads a key.
 *
 * A failed build is not kept, and is reported as a non-billable failure.
 *
 * Mutable state: the built transport, written once under this object's monitor.
 */
final class LazyTransport(build: () => Either[TransportFailure, ModelTransport])
    extends ModelTransport:
  private var built: Option[ModelTransport] = None

  private def ready: Either[TransportFailure, ModelTransport] = synchronized {
    built match
      case Some(t) => Right(t)
      case None    =>
        val made =
          try build()
          catch case NonFatal(e) => Left(TransportFailure(setupFailed(e), billable = false))
        made.foreach(t => built = Some(t))
        made
  }

  private def setupFailed(e: Throwable): String =
    s"transport client setup failed: ${e.getClass.getSimpleName}"

  def send(call: ModelCall): Either[TransportFailure, ModelReply] = ready.flatMap(_.send(call))

  override def close(): Unit = synchronized(built.foreach(_.close()))

/**
 * Adjudicator over a [[ModelTransport]], with the model ID and output cap from configuration.
 *
 *   - The refusal stop reason gives [[CallOutcome.Refused]].
 *   - A transport failure or exception gives [[CallOutcome.Failed]], naming the class only.
 *   - The normal stop reason `end_turn` gives [[CallOutcome.Replied]], which must still pass the
 *     strict schema.
 *   - Any other stop reason, or none, gives [[CallOutcome.Incomplete]]. No stop sequence is ever
 *     sent, so `stop_sequence` is not normal either.
 */
final class ModelAdjudicator(val modelId: String, maxTokens: Int, transport: ModelTransport)
    extends Adjudicator:
  override def call(request: AdjudicationRequest, prompt: RenderedPrompt): CallOutcome =
    val sent =
      try transport.send(ModelCall(modelId, maxTokens, prompt.system, prompt.user))
      catch case NonFatal(e) => Left(TransportFailure(ModelAdjudicator.errorOf(e), true))
    sent match
      case Left(f)  => CallOutcome.Failed(f.reason, None, f.billable)
      case Right(r) => ModelAdjudicator.outcome(r)

  def complete(request: AdjudicationRequest, prompt: RenderedPrompt): Either[String, String] =
    ModelAdjudicator.text(call(request, prompt))

  override def close(): Unit = transport.close()

  override def toString: String = s"ModelAdjudicator($modelId, max-tokens=$maxTokens)"

object ModelAdjudicator:
  /** The Messages API stop reason of a refusal. */
  val RefusalStopReason: String = "refusal"

  /** The only stop reason of a complete reply. */
  val NormalStopReason: String = "end_turn"

  def outcome(r: ModelReply): CallOutcome =
    r.stopReason match
      case Some(RefusalStopReason) => CallOutcome.Refused(r.usage)
      case Some(NormalStopReason)  => CallOutcome.Replied(r.texts.mkString, r.usage)
      case other                   => CallOutcome.Incomplete(other.getOrElse("none"), r.usage)

  def errorOf(e: Throwable): String = s"transport error: ${e.getClass.getSimpleName}"

  def text(o: CallOutcome): Either[String, String] = o match
    case CallOutcome.Replied(t, _)     => Right(t)
    case CallOutcome.Incomplete(s, _)  => Left(s"incomplete reply, stop reason $s")
    case CallOutcome.Refused(_)        => Left("model refused")
    case CallOutcome.Failed(r, _, _)   => Left(r)
    case CallOutcome.CallLimitReached  => Left("call limit reached")
    case CallOutcome.CostBudgetReached => Left("cost budget reached")

/** Spend of one run so far: admitted calls, reported tokens, and US dollars. */
final case class Spend(
    calls: Int,
    inputTokens: Long,
    outputTokens: Long,
    usd: BigDecimal,
    worstCaseChargedCalls: Int
)

/**
 * The client-side hard limits of one run, checked before every call attempt.
 *
 *   - Call limit: after `maxCalls` admitted calls, every call returns `CallLimitReached`.
 *   - Cost budget: a call is admitted only if spend, reservations, and its worst case fit.
 *   - Actual cost comes from usage; a billable outcome without usage costs its worst case.
 *   - A call refused by a nested limit was never attempted, so its slot is released.
 *
 * Mutable state: per-run counters under this object's monitor; reservations keep limits exact.
 */
final class LimitedAdjudicator(
    underlying: Adjudicator,
    maxCalls: Int,
    budget: Option[AdjudicationBudget]
) extends Adjudicator:
  def modelId: String = underlying.modelId

  private var calls        = 0
  private var inputTokens  = 0L
  private var outputTokens = 0L
  private var spentUsd     = BigDecimal(0)
  private var reservedUsd  = BigDecimal(0)
  private var worstCharged = 0

  def spend: Spend = synchronized {
    Spend(calls, inputTokens, outputTokens, spentUsd, worstCharged)
  }

  /** The worst case of a call: zero without a budget, `None` if it cannot be computed. */
  private def worstCase(p: RenderedPrompt): Option[BigDecimal] =
    budget.fold(Option(BigDecimal(0)))(b => CostModel.worstCaseCallUsd(b, p).toOption)

  private def fits(w: BigDecimal): Boolean =
    budget.forall(b => spentUsd + reservedUsd + w <= b.maxRunUsd)

  /** Admits one call and reserves its worst case, or returns the refusal outcome. */
  private def admit(p: RenderedPrompt): Either[CallOutcome, BigDecimal] = synchronized {
    val worst = worstCase(p).filter(fits)
    if calls >= maxCalls then Left(CallOutcome.CallLimitReached)
    else if worst.isEmpty then Left(CallOutcome.CostBudgetReached)
    else
      calls += 1
      reservedUsd += worst.get
      Right(worst.get)
  }

  private def charge(usage: Option[TokenUsage], worst: BigDecimal, billable: Boolean): Unit =
    usage.foreach { u =>
      inputTokens += u.inputTokens
      outputTokens += u.outputTokens
    }
    val cost = usage match
      case Some(u) => budget.flatMap(_.callCostUsd(u.inputTokens, u.outputTokens).toOption)
      case None    => Option.when(billable)(worst)
    spentUsd += cost.getOrElse(BigDecimal(0))
    if usage.isEmpty && billable && budget.isDefined then worstCharged += 1

  /** Releases the reservation and records the outcome's actual cost. */
  private def settle(outcome: CallOutcome, worst: BigDecimal): Unit = synchronized {
    reservedUsd -= worst
    outcome match
      case CallOutcome.Replied(_, usage)    => charge(usage, worst, billable = true)
      case CallOutcome.Incomplete(_, usage) => charge(usage, worst, billable = true)
      case CallOutcome.Refused(usage)       => charge(usage, worst, billable = true)
      case CallOutcome.Failed(_, usage, b)  => charge(usage, worst, b)
      case _                                => calls -= 1
  }

  override def call(request: AdjudicationRequest, prompt: RenderedPrompt): CallOutcome =
    admit(prompt) match
      case Left(refused) => refused
      case Right(worst)  =>
        val out =
          try underlying.call(request, prompt)
          catch case NonFatal(e) => CallOutcome.Failed(ModelAdjudicator.errorOf(e), None, true)
        settle(out, worst)
        out

  def complete(request: AdjudicationRequest, prompt: RenderedPrompt): Either[String, String] =
    ModelAdjudicator.text(call(request, prompt))

  override def close(): Unit = underlying.close()

  override def toString: String = s"LimitedAdjudicator($modelId, max-calls=$maxCalls)"
