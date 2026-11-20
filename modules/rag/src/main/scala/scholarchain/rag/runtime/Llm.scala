package scholarchain.rag.runtime

import java.net.URI
import java.time.Duration
import scala.collection.mutable.ArrayBuffer
import scala.util.control.NonFatal
import scholarchain.rag.embedding.{ApiKey, HttpReply, HttpTransport, TransportFailure}
import scholarchain.storage.{Clock, Sleeper, TokenEstimator}
import software.amazon.awssdk.awscore.exception.AwsServiceException
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy
import software.amazon.awssdk.core.SdkBytes
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration
import software.amazon.awssdk.core.exception.SdkClientException
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient
import software.amazon.awssdk.services.bedrockruntime.model.InvokeModelRequest

// ---------------------------------------------------------------------------------------------
// The runtime LLM client (rulings-01 item 2), following the Phase 5 design of
// `modules/entity-resolution/.../adjudication/` without importing it: the Anthropic Messages API
// over java.net.http (the rag `HttpTransport`), or Bedrock `InvokeModel` over the `bedrockruntime`
// dependency; model ID and prices from configuration; typed failures (429 and 5xx retryable with
// backoff, other 4xx final); token counts per call; a hard call limit and a cost budget per run,
// cumulative across retries; a worst-case estimate before each call. The key is read from the
// environment only for an executing run and never appears in an error, a record, or a log line.
// Only QueryPlannerAgent and AnswerSynthesisAgent call it.
// ---------------------------------------------------------------------------------------------

// One model request: the stage, the system and user texts, and the output cap.
final case class LlmRequest(stage: String, system: String, user: String, maxTokens: Int)

final case class LlmUsage(inputTokens: Long, outputTokens: Long)

final case class LlmReply(text: String, stopReason: Option[String], usage: Option[LlmUsage])

// A typed failure. `detail` never holds a credential or a response body beyond an error type.
enum LlmFailure:
  // 429, 5xx, 529, timeouts, and I/O failures: retried with backoff within the call limit.
  case Retryable(status: Int, detail: String)

  // Every other 4xx, and malformed provider responses: never retried.
  case Final(status: Int, detail: String)

  // The model stopped with `refusal`.
  case Refused

  // The model stopped for a reason other than `end_turn` (for example `max_tokens`).
  case Incomplete(stopReason: String)

  // Not attempted: the run's call limit is reached.
  case CallLimit(limit: Int)

  // Not attempted: the worst case of the call would exceed the run's budget.
  case Budget(spentUsd: BigDecimal, worstCaseUsd: BigDecimal, budgetUsd: BigDecimal)

  // Not attempted: the worst case of the call would take the process-wide cumulative spend
  // (`runtime.llm.max-total-usd-per-process`, Phase 11 ruling 6) past its cap. `committedUsd` is
  // the settled spend plus the reservations of calls still in flight.
  case ProcessBudget(committedUsd: BigDecimal, worstCaseUsd: BigDecimal, capUsd: BigDecimal)

  // A rejected credential (HTTP 401 or 403): every later call of the run would be rejected too.
  def isAuthentication: Boolean = this match
    case Final(s, _) => s == 401 || s == 403
    case _           => false

  def message: String = this match
    case Retryable(s, d)          => s"retryable provider error $s: $d"
    case Final(s, d)              => s"provider error $s: $d"
    case Refused                  => "the model refused"
    case Incomplete(r)            => s"incomplete reply (stop reason $r)"
    case CallLimit(l)             => s"call limit $l reached; no further model call"
    case Budget(s, w, b)          => s"budget: spent $s USD + worst case $w USD would exceed $b USD"
    case ProcessBudget(c, w, cap) =>
      s"process LLM spend cap: committed $c USD + worst case $w USD would exceed $cap USD"

// One Messages API call. Single attempt; never throws.
trait MessagesTransport:
  def modelId: String
  def send(req: LlmRequest): Either[LlmFailure, LlmReply]
  def close(): Unit = ()

// Request and response bodies of the Messages API (shared by the HTTP and Bedrock routes).
object MessagesCodec:
  val NormalStop: String    = "end_turn"
  val RefusalStop: String   = "refusal"
  val MaxTokensStop: String = "max_tokens"

  // Extended thinking is turned off explicitly (Phase 9 work order 16, item 1(a)). Without a
  // `thinking` field Claude Haiku 5.5 runs adaptive thinking, whose tokens count against
  // `max_tokens`; in the second --execute run it consumed the synthesis cap before the JSON answer
  // was complete (docs/agent-runs/phase-09/execute-02-diagnosis.md). `disabled` is accepted at the
  // default effort, and no effort setting is sent. Thinking text is never requested or stored.
  def thinkingDisabled: ujson.Obj = ujson.Obj("type" -> "disabled")

  private def messages(req: LlmRequest): ujson.Arr =
    ujson.Arr(ujson.Obj("role" -> "user", "content" -> req.user))

  // The Anthropic API body: exactly `model`, `max_tokens`, `system`, `messages`, and `thinking`
  // (disabled). No temperature, top_p, top_k (non-default values are refused with HTTP 400 by
  // Haiku 5.5), effort, tools, or stop sequences are sent.
  def anthropicBody(modelId: String, req: LlmRequest): String =
    ujson.write(
      ujson.Obj(
        "model"      -> modelId,
        "max_tokens" -> req.maxTokens.toDouble,
        "system"     -> req.system,
        "messages"   -> messages(req),
        "thinking"   -> thinkingDisabled
      )
    )

  // The Bedrock `InvokeModel` body for an Anthropic model: the same keys, with
  // `anthropic_version` in place of `model`.
  def bedrockBody(anthropicVersion: String, req: LlmRequest): String =
    ujson.write(
      ujson.Obj(
        "anthropic_version" -> anthropicVersion,
        "max_tokens"        -> req.maxTokens.toDouble,
        "system"            -> req.system,
        "messages"          -> messages(req),
        "thinking"          -> thinkingDisabled
      )
    )

  private def textOf(block: ujson.Value): Option[String] =
    block.objOpt
      .filter(_.get("type").flatMap(_.strOpt).contains("text"))
      .flatMap(_.get("text").flatMap(_.strOpt))

  private def usageOf(o: ujson.Obj): Option[LlmUsage] =
    for
      u   <- o.value.get("usage").flatMap(_.objOpt)
      in  <- u.get("input_tokens").flatMap(_.numOpt)
      out <- u.get("output_tokens").flatMap(_.numOpt)
    yield LlmUsage(in.toLong, out.toLong)

  // Text blocks, stop reason, and usage of a 2xx body.
  def reply(body: String): Either[LlmFailure, LlmReply] =
    val parsed =
      try Some(ujson.read(body))
      catch case NonFatal(_) => None
    parsed.flatMap(_.objOpt).map(ujson.Obj.from(_)) match
      case None    => Left(LlmFailure.Final(200, "the response is not a JSON object"))
      case Some(o) =>
        val texts = o.value.get("content").flatMap(_.arrOpt).toVector.flatten.flatMap(textOf)
        val stop  = o.value.get("stop_reason").flatMap(_.strOpt)
        Right(LlmReply(texts.mkString, stop, usageOf(o)))

  // The error type of an error body (`{"type":"error","error":{"type":...}}`), never its text.
  def errorType(body: String): String =
    val parsed =
      try Some(ujson.read(body))
      catch case NonFatal(_) => None
    val tpe = parsed
      .flatMap(_.objOpt)
      .flatMap(_.get("error"))
      .flatMap(_.objOpt)
      .flatMap(_.get("type"))
      .flatMap(_.strOpt)
    tpe.map(_.take(64)).getOrElse(s"error body of ${Option(body).fold(0)(_.length)} characters")

  // 429, 5xx (including 529 overloaded), and 408 are retryable; every other status is final.
  def classify(status: Int, detail: String): LlmFailure =
    if status == 429 || status == 408 || status >= 500 then LlmFailure.Retryable(status, detail)
    else LlmFailure.Final(status, detail)

// The Anthropic Messages API over the rag [[HttpTransport]] (`java.net.http`, redirects never
// followed). Headers: `x-api-key`, `anthropic-version`, `content-type`. Every failure text passes
// through [[ApiKey.redact]].
final class AnthropicMessages(
    settings: AnthropicSettings,
    val modelId: String,
    key: ApiKey,
    http: HttpTransport,
    requestTimeoutMillis: Long
) extends MessagesTransport:
  private val uri = URI.create(settings.endpoint)

  private def headers: Vector[(String, String)] = Vector(
    "x-api-key"         -> key.headerValue,
    "anthropic-version" -> settings.apiVersion,
    "content-type"      -> "application/json",
    "accept"            -> "application/json"
  )

  private def post(req: LlmRequest): Either[TransportFailure, HttpReply] =
    val body = MessagesCodec.anthropicBody(modelId, req)
    try http.postJson(uri, headers, body, requestTimeoutMillis)
    catch case NonFatal(e) => Left(TransportFailure.Io(e.getClass.getSimpleName))

  private def transportFailure(f: TransportFailure): LlmFailure = f match
    case TransportFailure.TimedOut(d) => LlmFailure.Retryable(0, s"timeout ($d)")
    case TransportFailure.Io(d)       => LlmFailure.Retryable(0, s"I/O ($d)")
    case TransportFailure.Interrupted => LlmFailure.Final(0, "interrupted")

  private def replyOf(r: HttpReply): Either[LlmFailure, LlmReply] =
    if r.status >= 200 && r.status < 300 then MessagesCodec.reply(r.body)
    else Left(MessagesCodec.classify(r.status, MessagesCodec.errorType(r.body)))

  private def redacted(f: LlmFailure): LlmFailure = f match
    case LlmFailure.Final(s, d)     => LlmFailure.Final(s, key.redact(d))
    case LlmFailure.Retryable(s, d) => LlmFailure.Retryable(s, key.redact(d))
    case other                      => other

  def send(req: LlmRequest): Either[LlmFailure, LlmReply] =
    post(req).left.map(transportFailure).flatMap(replyOf).left.map(redacted)

// One Bedrock `InvokeModel`; single attempt. Implemented by [[SdkBedrockInvoker]] and stubs.
trait BedrockInvoker:
  def invoke(modelId: String, body: String): Either[LlmFailure, String]
  def close(): Unit = ()

// The `bedrockruntime` client over `UrlConnectionHttpClient`, SDK retries off (the
// [[BudgetedLlm]] bound is the only retry), credentials from the default AWS chain at call time.
// Built on first use.
final class SdkBedrockInvoker(region: String, connectMillis: Long, requestMillis: Long)
    extends BedrockInvoker:
  private lazy val client: BedrockRuntimeClient =
    BedrockRuntimeClient
      .builder()
      .region(Region.of(region))
      .httpClient(
        UrlConnectionHttpClient
          .builder()
          .connectionTimeout(Duration.ofMillis(connectMillis))
          .socketTimeout(Duration.ofMillis(requestMillis))
          .build()
      )
      .overrideConfiguration(
        ClientOverrideConfiguration
          .builder()
          .apiCallTimeout(Duration.ofMillis(requestMillis))
          .retryStrategy(AwsRetryStrategy.doNotRetry())
          .build()
      )
      .build()

  def invoke(modelId: String, body: String): Either[LlmFailure, String] =
    val request = InvokeModelRequest
      .builder()
      .modelId(modelId)
      .contentType("application/json")
      .accept("application/json")
      .body(SdkBytes.fromUtf8String(body))
      .build()
    try Right(client.invokeModel(request).body().asUtf8String())
    catch
      case e: AwsServiceException =>
        val code = Option(e.awsErrorDetails()).flatMap(d => Option(d.errorCode())).getOrElse("")
        Left(MessagesCodec.classify(e.statusCode(), code.take(64)))
      case e: SdkClientException => Left(LlmFailure.Retryable(0, e.getClass.getSimpleName))

  override def close(): Unit = client.close()

final class BedrockMessages(val modelId: String, anthropicVersion: String, invoker: BedrockInvoker)
    extends MessagesTransport:
  def send(req: LlmRequest): Either[LlmFailure, LlmReply] =
    val body = MessagesCodec.bedrockBody(anthropicVersion, req)
    invoker.invoke(modelId, body).flatMap(MessagesCodec.reply)

  override def close(): Unit = invoker.close()

// Prices per million tokens (configuration; Phase 5 rulings-17).
final case class LlmPrices(inputUsdPerMtok: BigDecimal, outputUsdPerMtok: BigDecimal):
  def usd(input: Long, output: Long): BigDecimal =
    val in  = BigDecimal(input) * inputUsdPerMtok
    val out = BigDecimal(output) * outputUsdPerMtok
    (in + out) / BigDecimal(1000000)

// One attempted call as the client saw it: no text, no key.
final case class LlmCallRecord(
    stage: String,
    attempt: Int,
    outcome: String,
    inputTokens: Option[Long],
    outputTokens: Option[Long],
    estimatedInputTokens: Long,
    worstCaseUsd: BigDecimal,
    costUsd: BigDecimal,
    latencyMillis: Long
)

object LlmTokens:
  // Estimated input tokens of a request: its system and user texts.
  def input(r: LlmRequest, e: TokenEstimator): Long =
    e.estimateTokens(r.system).toLong + e.estimateTokens(r.user).toLong

// The run-level client: a hard call limit and a USD budget, both cumulative across stages and
// retries, checked before every attempt with the call's worst case (estimated input tokens of the
// system and user texts plus `maxTokens` output). Retryable failures are retried up to
// `maxTransportAttempts` with exponential backoff (`backoffBase * 2^(n-1)`, capped at
// `backoffMax`); each attempt is one call. Actual cost comes from `usage`; an attempt without
// usage that may have been billed is charged its worst case. Mutable state: the run counters and
// the call log, under this object's monitor.
//
// Phase 11 ruling 6 (B04-2): every attempt also reserves its worst case against `processCap`, the
// process-wide cumulative cap shared by every client of the process, before the transport is
// called, and the reservation is settled with the attempt's actual cost afterwards. A refused
// reservation makes no call and returns `LlmFailure.ProcessBudget` (abstention
// `LLM_BUDGET_EXHAUSTED`). `processCap` defaults to [[ProcessSpendCap.processDefault]], the one
// process-wide instance, so a client built without naming a cap is still capped; services pass
// [[ProcessSpendCap.processWide]] explicitly (work order 27). Lock order: this monitor, then the cap.
final class BudgetedLlm(
    transport: MessagesTransport,
    prices: LlmPrices,
    maxCalls: Int,
    budgetUsd: BigDecimal,
    estimator: TokenEstimator,
    maxTransportAttempts: Int,
    backoffBaseMillis: Long,
    backoffMaxMillis: Long,
    clock: Clock,
    sleeper: Sleeper,
    processCap: ProcessSpendCap = ProcessSpendCap.processDefault
):
  def modelId: String = transport.modelId

  private var calls    = 0
  private var spent    = BigDecimal(0)
  private val log      = ArrayBuffer.empty[LlmCallRecord]
  private var authFail = Option.empty[LlmFailure]

  def records: Vector[LlmCallRecord] = synchronized(log.toVector)
  def callsUsed: Int                 = synchronized(calls)
  def spentUsd: BigDecimal           = synchronized(spent)

  // The first HTTP 401 or 403 of the run, if any (work order 16, item 3(a)). Observation only:
  // this client does not change behaviour on it; the benchmark run stops on it.
  def authenticationFailure: Option[LlmFailure] = synchronized(authFail)

  def worstCaseUsd(req: LlmRequest): BigDecimal =
    prices.usd(LlmTokens.input(req, estimator), req.maxTokens.toLong)

  // The per-run limits first, then the process-wide reservation; a call counts only when both admit.
  private def admit(req: LlmRequest): Either[LlmFailure, (BigDecimal, SpendReservation)] =
    synchronized {
      val worst = worstCaseUsd(req)
      if calls >= maxCalls then Left(LlmFailure.CallLimit(maxCalls))
      else if spent + worst > budgetUsd then Left(LlmFailure.Budget(spent, worst, budgetUsd))
      else
        processCap.reserve(req.stage, worst).map { held =>
          calls += 1
          (worst, held)
        }
    }

  // A 4xx other than a timeout, and a 429, are not billed; every other attempt may be.
  private def billable(out: Either[LlmFailure, LlmReply]): Boolean = out match
    case Left(LlmFailure.Final(s, _))     => s < 400 || s >= 500
    case Left(LlmFailure.Retryable(s, _)) => s != 429
    case _                                => true

  private def settle(
      req: LlmRequest,
      attempt: Int,
      worst: BigDecimal,
      held: SpendReservation,
      raw: Either[LlmFailure, LlmReply],
      out: Either[LlmFailure, LlmReply],
      took: Long
  ): Unit = synchronized {
    val usage = raw.toOption.flatMap(_.usage)
    val cost  = usage match
      case Some(u) => prices.usd(u.inputTokens, u.outputTokens)
      case None    => if billable(out) then worst else BigDecimal(0)
    spent += cost
    processCap.settle(held, cost)
    if authFail.isEmpty then authFail = out.left.toOption.filter(_.isAuthentication)
    log += LlmCallRecord(
      req.stage,
      attempt,
      out.fold(_.message, r => r.stopReason.getOrElse("no-stop-reason")),
      usage.map(_.inputTokens),
      usage.map(_.outputTokens),
      LlmTokens.input(req, estimator),
      worst,
      cost,
      took
    )
  }

  private def checked(raw: Either[LlmFailure, LlmReply]): Either[LlmFailure, LlmReply] =
    raw.flatMap { r =>
      val stop = r.stopReason.getOrElse("none")
      if stop == MessagesCodec.NormalStop then Right(r)
      else if stop == MessagesCodec.RefusalStop then Left(LlmFailure.Refused)
      else Left(LlmFailure.Incomplete(stop))
    }

  private def attempt(req: LlmRequest): Either[LlmFailure, LlmReply] =
    try transport.send(req)
    catch case NonFatal(e) => Left(LlmFailure.Retryable(0, e.getClass.getSimpleName))

  // One admitted attempt. The reservation is settled with the actual cost; if the attempt ends
  // abnormally (a fatal throwable), it is settled at its worst case (settling is idempotent).
  private def once(req: LlmRequest, n: Int, worst: BigDecimal, held: SpendReservation) =
    try
      val t0  = clock.nowMillis()
      val raw = attempt(req)
      val out = checked(raw)
      settle(req, n, worst, held, raw, out, clock.nowMillis() - t0)
      out
    finally processCap.settle(held, worst)

  // One logical call: attempts until success, a final failure, or a limit.
  def complete(req: LlmRequest): Either[LlmFailure, LlmReply] =
    @scala.annotation.tailrec
    def go(n: Int): Either[LlmFailure, LlmReply] =
      admit(req) match
        case Left(stop)           => Left(stop)
        case Right((worst, held)) =>
          once(req, n, worst, held) match
            case Left(LlmFailure.Retryable(_, _)) if n < maxTransportAttempts =>
              sleeper.sleep(math.min(backoffMaxMillis, backoffBaseMillis * (1L << (n - 1))))
              go(n + 1)
            case other => other
    go(1)

  def close(): Unit = transport.close()

// A worst-case cost plan of a benchmark run, computed without any provider call.
final case class DryRunCost(
    plannedCalls: Int,
    worstCaseCalls: Int,
    worstCaseInputTokens: Long,
    worstCaseOutputTokens: Long,
    worstCaseUsd: BigDecimal,
    callLimit: Int,
    budgetUsd: BigDecimal
)

object DryRunCost:
  // `requests` are the first attempt of every planned call. The worst case repeats each one up to
  // `outputAttempts * transportAttempts` times, takes the most expensive calls first, stops at
  // the call limit, and never exceeds the budget (the client refuses any call that would).
  def of(requests: Vector[LlmRequest], llm: LlmSettings, estimator: TokenEstimator): DryRunCost =
    val prices  = LlmPrices(llm.inputUsdPerMtok, llm.outputUsdPerMtok)
    val repeats = llm.maxOutputAttempts * llm.maxTransportAttempts
    val each    = requests.map(r => (LlmTokens.input(r, estimator), r.maxTokens.toLong))
    val all     = each.flatMap(e => Vector.fill(repeats)(e))
    val costed  = all.map((in, out) => (in, out, prices.usd(in, out)))
    val worst   = costed.sortBy(e => -e._3).take(llm.maxCallsPerRun)
    DryRunCost(
      requests.size,
      worst.size,
      worst.map(_._1).sum,
      worst.map(_._2).sum,
      worst.map(_._3).sum.min(llm.budgetUsdPerRun),
      llm.maxCallsPerRun,
      llm.budgetUsdPerRun
    )
