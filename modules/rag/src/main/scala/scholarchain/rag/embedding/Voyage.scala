package scholarchain.rag.embedding

import java.io.IOException
import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse, HttpTimeoutException}
import java.nio.charset.StandardCharsets
import java.time.Duration
import scala.collection.mutable.ArrayBuffer
import scala.util.control.NonFatal
import scholarchain.rag.config.VoyageConfig
import scholarchain.storage.*

// ---------------------------------------------------------------------------------------------
// Voyage AI embeddings over java.net.http (Phase 8, work order 05). Facts V1 to V9 are rows of
// `docs/agent-runs/phase-08/embedding-provider-facts.md`.
// ---------------------------------------------------------------------------------------------

/** One HTTP reply: status and body. */
final case class HttpReply(status: Int, body: String)

/** A transport failure before any HTTP status. Details never carry headers. */
enum TransportFailure:
  case TimedOut(detail: String)
  case Io(detail: String)
  case Interrupted

/** A JSON POST; single attempt. Implemented by [[JdkHttpTransport]] and by test stubs. */
trait HttpTransport:
  def postJson(
      uri: URI,
      headers: Vector[(String, String)],
      body: String,
      timeoutMillis: Long
  ): Either[TransportFailure, HttpReply]

/**
 * The JDK `HttpClient` (no library). The client is built on first use, so constructing this class
 * makes no connection. Redirects are never followed (a redirect would resend the key). Failure
 * details carry only the exception class, never a URI with query text or a header.
 */
final class JdkHttpTransport(connectTimeoutMillis: Long) extends HttpTransport:
  private lazy val client: HttpClient =
    HttpClient
      .newBuilder()
      .connectTimeout(Duration.ofMillis(connectTimeoutMillis))
      .followRedirects(HttpClient.Redirect.NEVER)
      .build()

  def postJson(
      uri: URI,
      headers: Vector[(String, String)],
      body: String,
      timeoutMillis: Long
  ): Either[TransportFailure, HttpReply] =
    try
      val b = HttpRequest
        .newBuilder(uri)
        .timeout(Duration.ofMillis(timeoutMillis))
        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
      headers.foreach((k, v) => b.header(k, v))
      val r = client.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
      Right(HttpReply(r.statusCode(), r.body()))
    catch
      case e: HttpTimeoutException => Left(TransportFailure.TimedOut(e.getClass.getSimpleName))
      case e: IOException          => Left(TransportFailure.Io(e.getClass.getSimpleName))
      case _: InterruptedException =>
        Thread.currentThread().interrupt()
        Left(TransportFailure.Interrupted)

/** Request and response codecs of the Voyage embeddings API (V2, V5, V6). */
object VoyageCodec:

  /**
   * `{"input":[...],"model":..,"input_type":..,"truncation":..,"output_dimension":..,"output_dtype":..}`
   */
  def request(texts: Vector[String], inputType: String, spec: EmbeddingModelSpec): String =
    ujson.write(
      ujson.Obj(
        "input"            -> ujson.Arr.from(texts.map(ujson.Str(_))),
        "model"            -> spec.modelId,
        "input_type"       -> inputType,
        "truncation"       -> spec.truncation,
        "output_dimension" -> spec.outputDimension.toDouble,
        "output_dtype"     -> spec.outputDtype
      )
    )

  /**
   * The vectors of a 2xx response, mapped back to input order by `index` (V5), with
   * `usage.total_tokens`. Refused: not JSON, no `data` array, a count other than `expected`, an
   * `index` set other than `0..expected-1`, a vector whose length is not `dimension` (the provider
   * ignored `output_dimension`: a configuration mismatch, never a per-text defect), a non-numeric
   * value, or a response `model` other than the requested one.
   */
  def response(
      body: String,
      expected: Int,
      dimension: Int,
      modelId: String
  ): Either[String, EmbeddingResult] =
    def parse: Either[String, ujson.Value] =
      try Right(ujson.read(body))
      catch case NonFatal(_) => Left("the response is not JSON")
    for
      js   <- parse
      obj  <- js.objOpt.toRight("the response is not a JSON object")
      data <- obj.get("data").flatMap(_.arrOpt).toRight("the response has no 'data' array")
      _    <- Either.cond(
        data.size == expected,
        (),
        s"the response holds ${data.size} embeddings for $expected texts"
      )
      _ <- obj.get("model").flatMap(_.strOpt) match
        case Some(m) if m != modelId => Left(s"the response names model '$m', not '$modelId'")
        case _                       => Right(())
      pairs <- data.toVector.zipWithIndex.foldLeft[Either[String, Vector[(Int, Vector[Float])]]](
        Right(Vector.empty)
      ) { case (acc, (item, pos)) =>
        acc.flatMap { v =>
          for
            o   <- item.objOpt.toRight(s"data[$pos] is not an object")
            idx <- o
              .get("index")
              .flatMap(_.numOpt)
              .filter(d => d.isWhole && d >= 0 && d < expected)
              .map(_.toInt)
              .toRight(s"data[$pos].index is missing or out of range")
            arr <- o.get("embedding").flatMap(_.arrOpt).toRight(s"data[$pos].embedding is missing")
            vec <- arr.toVector.foldLeft[Either[String, Vector[Float]]](Right(Vector.empty)) {
              (a, x) =>
                a.flatMap(xs =>
                  x.numOpt
                    .toRight(s"data[$pos].embedding holds a non-number")
                    .map(d => xs :+ d.toFloat)
                )
            }
            _ <- Either.cond(
              vec.size == dimension,
              (),
              s"data[$pos].embedding has ${vec.size} values; output_dimension is $dimension"
            )
          yield v :+ (idx -> vec)
        }
      }
      _ <- Either.cond(
        pairs.map(_._1).distinct.size == expected,
        (),
        "the response repeats an index, so some texts have no embedding"
      )
      tokens = obj
        .get("usage")
        .flatMap(_.objOpt)
        .flatMap(_.get("total_tokens"))
        .flatMap(_.numOpt)
        .map(_.toLong)
    yield EmbeddingResult(pairs.sortBy(_._1).map(_._2), tokens)

  /** The `detail` of a 4XX or 5XX body (V6), or a size note when the body is not that shape. */
  def errorDetail(body: String): String =
    val parsed =
      try Some(ujson.read(body))
      catch case NonFatal(_) => None
    parsed.flatMap(_.objOpt).flatMap(_.get("detail")).flatMap(_.strOpt) match
      case Some(d) => d.take(VoyageCodec.MaxDetailChars)
      case None    => s"error body of ${Option(body).fold(0)(_.length)} characters without 'detail'"

  val MaxDetailChars: Int = 500

/** One provider request as the adapter saw it (no text, no key). */
final case class CallRecord(
    texts: Int,
    inputType: String,
    status: Int,
    reportedTokens: Option[Long],
    latencyMillis: Long,
    outcome: String
)

/**
 * The Voyage [[EmbeddingPort]]: one POST per batch to `embedding.voyage.endpoint` (V1), at most
 * `max-texts-per-call` texts (V2) and `max-tokens-per-call` estimated tokens (V3); larger batches
 * are refused before sending. Errors map through [[ErrorClassifier.embedding]] (V6: 429 and 5xx
 * retryable, 4XX with `detail` final); transport timeouts and I/O failures are retryable timeouts.
 * Every error text passes through [[ApiKey.redact]]. Every request is recorded in [[calls]] with
 * its `usage.total_tokens`. Single attempt per call; never throws.
 */
final class VoyageEmbedder private[embedding] (
    spec: EmbeddingModelSpec,
    cfg: VoyageConfig,
    key: ApiKey,
    transport: HttpTransport,
    estimator: TokenEstimator,
    clock: Clock
) extends EmbeddingPort:
  val model: EmbeddingModel = spec.storageModel
  private val uri           = URI.create(cfg.endpoint)
  private val log           = ArrayBuffer.empty[CallRecord]

  def calls: Vector[CallRecord] = synchronized(log.toVector)

  private def fail(msg: String): StorageError =
    StorageError.ValidationFailed(Service.Embedding, "RefusedBeforeSending", key.redact(msg))

  def embedBatch(
      texts: Vector[String],
      inputType: EmbeddingInputType
  ): Either[StorageError, EmbeddingResult] =
    val estimated = texts.map(t => estimator.estimateTokens(t).toLong).sum
    if texts.isEmpty || texts.size > cfg.maxTextsPerCall then
      Left(fail(s"${texts.size} texts; 1 to ${cfg.maxTextsPerCall} per request (V2)"))
    else if estimated > cfg.maxTokensPerCall then
      Left(fail(s"$estimated estimated tokens exceed ${cfg.maxTokensPerCall} per request (V3)"))
    else
      val wire  = spec.wireInputType(inputType)
      val body  = VoyageCodec.request(texts, wire, spec)
      val start = clock.nowMillis()
      val reply = transport.postJson(
        uri,
        Vector(
          "Authorization" -> key.bearer,
          "Content-Type"  -> "application/json",
          "Accept"        -> "application/json"
        ),
        body,
        cfg.requestTimeoutMillis
      )
      val took                                       = clock.nowMillis() - start
      val out: Either[StorageError, EmbeddingResult] = reply match
        case Left(TransportFailure.TimedOut(d)) =>
          Left(StorageError.Timeout(Service.Embedding, key.redact(s"request timed out ($d)")))
        case Left(TransportFailure.Io(d)) =>
          Left(StorageError.Timeout(Service.Embedding, key.redact(s"I/O failure ($d)")))
        case Left(TransportFailure.Interrupted) =>
          Left(
            StorageError.Unexpected(Service.Embedding, 0, "Interrupted", "the call was interrupted")
          )
        case Right(HttpReply(s, b)) if s >= 200 && s < 300 =>
          VoyageCodec
            .response(b, texts.size, spec.outputDimension, spec.modelId)
            .left
            .map(m =>
              StorageError.Unexpected(Service.Embedding, s, "MalformedResponse", key.redact(m))
            )
        case Right(HttpReply(s, b)) =>
          Left(ErrorClassifier.embedding(s, s"http-$s", key.redact(VoyageCodec.errorDetail(b))))
      val status = reply.fold(_ => 0, _.status)
      synchronized {
        log += CallRecord(
          texts.size,
          wire,
          status,
          out.toOption.flatMap(_.reportedTokens),
          took,
          out.fold(e => key.redact(e.message), _ => "ok")
        )
      }
      out

object VoyageEmbedder:
  /**
   * The adapter, or a refusal when the key variable (`embedding.voyage.api-key-env`) is unset or
   * blank. `transport` is by name: on a refusal no client is built.
   */
  def create(
      spec: EmbeddingModelSpec,
      cfg: VoyageConfig,
      env: String => Option[String],
      estimator: TokenEstimator,
      clock: Clock,
      transport: => HttpTransport
  ): Either[String, VoyageEmbedder] =
    for
      _ <- EmbeddingModelSpec.errors(spec) match
        case errs if errs.isEmpty => Right(())
        case errs                 => Left(errs.mkString("; "))
      k <- ApiKey.fromEnv(cfg.apiKeyEnv, env)
    yield new VoyageEmbedder(spec, cfg, k, transport, estimator, clock)
