package scholarchain.services

import java.security.SecureRandom
import scholarchain.storage.Clock

// ---------------------------------------------------------------------------------------------
// The transport-neutral HTTP model of the services (Phase 10, work order 03). The Cask adapter
// (`Server.scala`) turns an Undertow exchange into an [[ApiRequest]] and an [[ApiResponse]] back
// into bytes; everything between is a pure function that tests call without a socket.
// ---------------------------------------------------------------------------------------------

// The request body as the adapter read it: bounded by `services.http.max-body-bytes`.
enum RequestBody:
  case Empty
  case Bytes(bytes: Array[Byte])
  case TooLarge(limit: Long)

  // The body did not arrive within `services.http.read-timeout-ms` (Phase 11, ruling 10c): the
  // client stalled or trickled it. The connection is closed after the response.
  case TimedOut(timeoutMillis: Long)

  // Not read yet: the socket adapter reads the body only when a handler asks for it, which is
  // after authentication, so an unauthenticated caller is refused without the body being read.
  // `read` is bounded like the other cases and returns one of them (never `Deferred`).
  case Deferred(read: () => RequestBody)

// One request. `headers` keys are lower case (first value only); `path` is the decoded path.
final case class ApiRequest(
    method: String,
    path: String,
    query: Map[String, Vector[String]],
    headers: Map[String, String],
    body: RequestBody
):
  def header(name: String): Option[String] = headers.get(name.toLowerCase(java.util.Locale.ROOT))

  def param(name: String): Option[String] = query.get(name).flatMap(_.headOption)

final case class ApiResponse(status: Int, headers: Vector[(String, String)], body: String):
  def header(name: String): Option[String] =
    headers.find(_._1.equalsIgnoreCase(name)).map(_._2)

  def withHeaders(hs: Vector[(String, String)]): ApiResponse =
    val names = hs.map(_._1.toLowerCase(java.util.Locale.ROOT)).toSet
    copy(headers = headers.filterNot(h => names(h._1.toLowerCase(java.util.Locale.ROOT))) ++ hs)

object ApiResponse:
  val JsonType: (String, String) = "Content-Type" -> "application/json; charset=utf-8"

  def json(status: Int, v: ujson.Value, headers: Vector[(String, String)] = Vector.empty) =
    ApiResponse(status, JsonType +: headers, ujson.write(v))

// The one typed error model: `{"error": {code, message, requestId, traceId, details?}}`. Each
// code has exactly one HTTP status; this enum is the documented status-code mapping.
enum ErrorCode(val wire: String, val status: Int):
  case InvalidJson           extends ErrorCode("INVALID_JSON", 400)
  case InvalidRequest        extends ErrorCode("INVALID_REQUEST", 400)
  case InvalidParameter      extends ErrorCode("INVALID_PARAMETER", 400)
  case InvalidCursor         extends ErrorCode("INVALID_CURSOR", 400)
  case BoundExceeded         extends ErrorCode("BOUND_EXCEEDED", 400)
  case InvalidIdempotencyKey extends ErrorCode("INVALID_IDEMPOTENCY_KEY", 400)
  case Unauthorized          extends ErrorCode("UNAUTHORIZED", 401)
  case NotFound              extends ErrorCode("NOT_FOUND", 404)
  case JobNotFound           extends ErrorCode("JOB_NOT_FOUND", 404)
  case EvidenceNotFound      extends ErrorCode("EVIDENCE_NOT_FOUND", 404)
  case QueryNotFound         extends ErrorCode("QUERY_NOT_FOUND", 404)
  case NodeNotFound          extends ErrorCode("NODE_NOT_FOUND", 404)
  case MethodNotAllowed      extends ErrorCode("METHOD_NOT_ALLOWED", 405)
  case RequestTimeout        extends ErrorCode("REQUEST_TIMEOUT", 408)
  case IdempotencyConflict   extends ErrorCode("IDEMPOTENCY_CONFLICT", 409)
  case IdempotencyInProgress extends ErrorCode("IDEMPOTENCY_IN_PROGRESS", 409)
  case JobNotComplete        extends ErrorCode("JOB_NOT_COMPLETE", 409)
  case JobFailed             extends ErrorCode("JOB_FAILED", 409)
  case PayloadTooLarge       extends ErrorCode("PAYLOAD_TOO_LARGE", 413)
  case UnsupportedMediaType  extends ErrorCode("UNSUPPORTED_MEDIA_TYPE", 415)
  case UnsupportedConstraint extends ErrorCode("UNSUPPORTED_CONSTRAINT", 422)
  case Internal              extends ErrorCode("INTERNAL_ERROR", 500)
  case DownstreamFailure     extends ErrorCode("DOWNSTREAM_FAILURE", 502)
  case QueueFull             extends ErrorCode("QUEUE_FULL", 503)
  case CircuitOpen           extends ErrorCode("CIRCUIT_OPEN", 503)
  case NotReady              extends ErrorCode("NOT_READY", 503)
  // Phase 11 rulings 3 and 4: the stores do not serve one agreed COMPLETE run (storage
  // `StorageError.failClosedCode`). No partial data is ever returned.
  case NoActiveRun    extends ErrorCode("NO_ACTIVE_RUN", 503)
  case RunNotComplete extends ErrorCode("RUN_NOT_COMPLETE", 503)
  case RunMismatch    extends ErrorCode("RUN_MISMATCH", 503)
  // Phase 11 ruling 6: the process-wide LLM spend cap
  // (`scholarchain-rag.runtime.llm.max-total-usd-per-process`) is reached; no model call was made.
  // A 503, not a 200 abstention: see `RagWorkflow` for the reasons.
  case LlmBudgetExhausted extends ErrorCode("LLM_BUDGET_EXHAUSTED", 503)
  case DownstreamTimeout  extends ErrorCode("DOWNSTREAM_TIMEOUT", 504)
  case DeadlineExceeded   extends ErrorCode("DEADLINE_EXCEEDED", 504)

// A typed error. `message` is a fixed, non-secret text; `details` holds only identifiers,
// parameter names, and bounds, never a credential, a question, or a stack trace.
final case class ApiError(
    code: ErrorCode,
    message: String,
    details: Option[ujson.Obj] = None,
    retryAfterSeconds: Option[Long] = None,
    extraHeaders: Vector[(String, String)] = Vector.empty
):
  def response(ctx: RequestContext): ApiResponse =
    val base = ujson.Obj(
      "code"      -> code.wire,
      "message"   -> message,
      "requestId" -> ctx.requestId,
      "traceId"   -> ctx.traceId
    )
    details.foreach(d => base("details") = d)
    val retry = retryAfterSeconds.toVector.map(s => "Retry-After" -> s.toString)
    ApiResponse.json(code.status, ujson.Obj("error" -> base), retry ++ extraHeaders)

// Request and trace identity of one request, echoed in every response header and error body.
final case class RequestContext(
    requestId: String,
    traceId: String,
    spanId: String,
    receivedAtMillis: Long
)

// Random identifiers. Tests inject a deterministic source.
trait IdSource:
  // `bytes` random bytes as lower-case hex.
  def hex(bytes: Int): String

object IdSource:
  val secure: IdSource = new IdSource:
    private val random = SecureRandom()

    def hex(bytes: Int): String =
      val b = new Array[Byte](bytes)
      random.synchronized(random.nextBytes(b))
      b.map(x => f"${x & 0xff}%02x").mkString

object RequestIds:
  // A caller request ID is accepted only in this shape; anything else is replaced.
  val RequestIdPattern = "^[A-Za-z0-9._:-]{1,128}$".r

  // W3C Trace Context `traceparent`, version 00; an all-zero trace or span ID is invalid.
  val TraceParentPattern = "^00-([0-9a-f]{32})-([0-9a-f]{16})-([0-9a-f]{2})$".r

  private val ZeroTrace = "0" * 32
  private val ZeroSpan  = "0" * 16

  def traceIdOf(traceparent: Option[String]): Option[String] =
    traceparent.map(_.trim).collect {
      case TraceParentPattern(t, s, _) if t != ZeroTrace && s != ZeroSpan => t
    }

  def context(r: ApiRequest, ids: IdSource, clock: Clock): RequestContext =
    val requestId = r.header("X-Request-Id").map(_.trim).filter(RequestIdPattern.matches)
    val traceId   = traceIdOf(r.header("traceparent"))
    RequestContext(
      requestId.getOrElse("req-" + ids.hex(16)),
      traceId.getOrElse(ids.hex(16)),
      ids.hex(8),
      clock.nowMillis()
    )

  // Headers added to every response.
  def headers(ctx: RequestContext): Vector[(String, String)] = Vector(
    "X-Request-Id" -> ctx.requestId,
    "X-Trace-Id"   -> ctx.traceId,
    "traceparent"  -> s"00-${ctx.traceId}-${ctx.spanId}-01"
  )
