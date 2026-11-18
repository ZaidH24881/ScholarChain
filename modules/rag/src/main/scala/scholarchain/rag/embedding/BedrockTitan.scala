package scholarchain.rag.embedding

import java.time.Duration
import scala.util.control.NonFatal
import scholarchain.rag.config.TitanConfig
import scholarchain.storage.*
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
// Amazon Bedrock Titan Text Embeddings V2: the configured alternative provider (not run in Phase
// 8). Facts T1 to T5 are rows of `docs/agent-runs/phase-08/embedding-provider-facts.md`.
// ---------------------------------------------------------------------------------------------

/**
 * The request and response bodies of `InvokeModel` for Titan V2, isolated here.
 *
 * UNCONFIRMED (T5): the field names `inputText`, `dimensions`, `normalize` (request) and
 * `embedding`, `inputTextTokenCount` (response) are from prior knowledge; the fetched page did not
 * show them. Confirm against the Bedrock documentation before the first live run; only this object
 * changes if they differ.
 */
object TitanCodec:
  def request(text: String, dimensions: Int, normalize: Boolean): String =
    ujson.write(
      ujson.Obj(
        "inputText"  -> text,
        "dimensions" -> dimensions.toDouble,
        "normalize"  -> normalize
      )
    )

  def response(body: String, dimension: Int): Either[String, (Vector[Float], Option[Long])] =
    val parsed =
      try Right(ujson.read(body))
      catch case NonFatal(_) => Left("the Titan response is not JSON")
    for
      js  <- parsed
      o   <- js.objOpt.toRight("the Titan response is not an object")
      arr <- o.get("embedding").flatMap(_.arrOpt).toRight("the Titan response has no 'embedding'")
      vec <- arr.toVector.foldLeft[Either[String, Vector[Float]]](Right(Vector.empty))((a, x) =>
        a.flatMap(xs =>
          x.numOpt.toRight("'embedding' holds a non-number").map(d => xs :+ d.toFloat)
        )
      )
      _ <- Either.cond(
        vec.size == dimension,
        (),
        s"the Titan embedding has ${vec.size} values; dimensions is $dimension"
      )
    yield (vec, o.get("inputTextTokenCount").flatMap(_.numOpt).map(_.toLong))

/** One `InvokeModel` call; single attempt. Implemented by [[SdkTitanInvoker]] and test stubs. */
trait TitanInvoker:
  def invoke(modelId: String, body: String): Either[StorageError, String]

/**
 * The `bedrockruntime` synchronous client over `UrlConnectionHttpClient` (the only HTTP client on
 * the classpath, phase-08 work order 01), Region and timeouts from configuration, the SDK's own
 * retries off (the caller's `Retrier` is the one bound). Credentials come from the default AWS
 * chain at call time; none are configured. The client is built on first use.
 */
final class SdkTitanInvoker(region: String, connectTimeoutMillis: Long, requestTimeoutMillis: Long)
    extends TitanInvoker
    with AutoCloseable:
  private lazy val client: BedrockRuntimeClient =
    BedrockRuntimeClient
      .builder()
      .region(Region.of(region))
      .httpClient(
        UrlConnectionHttpClient
          .builder()
          .connectionTimeout(Duration.ofMillis(connectTimeoutMillis))
          .socketTimeout(Duration.ofMillis(requestTimeoutMillis))
          .build()
      )
      .overrideConfiguration(
        ClientOverrideConfiguration
          .builder()
          .apiCallTimeout(Duration.ofMillis(requestTimeoutMillis))
          .retryStrategy(AwsRetryStrategy.doNotRetry())
          .build()
      )
      .build()

  def invoke(modelId: String, body: String): Either[StorageError, String] =
    try
      val r = client.invokeModel(
        InvokeModelRequest
          .builder()
          .modelId(modelId)
          .contentType("application/json")
          .accept("application/json")
          .body(SdkBytes.fromUtf8String(body))
          .build()
      )
      Right(r.body().asUtf8String())
    catch
      case e: AwsServiceException =>
        val code = Option(e.awsErrorDetails()).flatMap(d => Option(d.errorCode())).getOrElse("")
        Left(ErrorClassifier.embedding(e.statusCode(), code, code))
      case e: SdkClientException =>
        Left(
          StorageError.Timeout(Service.Embedding, s"client failure (${e.getClass.getSimpleName})")
        )

  def close(): Unit = client.close()

/**
 * The Titan [[EmbeddingPort]]: exactly one text per call (T5), so a batch of any other size is
 * refused (configure `embedding.max-texts-per-batch = 1`); at most `max-tokens-per-text` estimated
 * tokens (T2). Errors map through [[ErrorClassifier.embedding]]. Never throws.
 */
final class TitanEmbedder(
    spec: EmbeddingModelSpec,
    cfg: TitanConfig,
    invoker: TitanInvoker,
    estimator: TokenEstimator
) extends EmbeddingPort:
  val model: EmbeddingModel = spec.storageModel

  def embedBatch(
      texts: Vector[String],
      inputType: EmbeddingInputType
  ): Either[StorageError, EmbeddingResult] =
    texts match
      case Vector(text) =>
        val est = estimator.estimateTokens(text)
        if est > cfg.maxTokensPerText then
          Left(
            StorageError.ValidationFailed(
              Service.Embedding,
              "RefusedBeforeSending",
              s"$est estimated tokens exceed ${cfg.maxTokensPerText} per text (T2)"
            )
          )
        else
          invoker
            .invoke(spec.modelId, TitanCodec.request(text, spec.outputDimension, cfg.normalize))
            .flatMap(body =>
              TitanCodec
                .response(body, spec.outputDimension)
                .left
                .map(m => StorageError.Unexpected(Service.Embedding, 200, "MalformedResponse", m))
            )
            .map((v, tokens) => EmbeddingResult(Vector(v), tokens))
      case other =>
        Left(
          StorageError.ValidationFailed(
            Service.Embedding,
            "RefusedBeforeSending",
            s"Titan takes one text per call (T5), got ${other.size}; set embedding.max-texts-per-batch = 1"
          )
        )

object TitanEmbedder:
  /** The adapter, or a refusal when `embedding.bedrock-titan.region` is not configured. */
  def create(
      spec: EmbeddingModelSpec,
      cfg: TitanConfig,
      estimator: TokenEstimator
  ): Either[String, (TitanEmbedder, SdkTitanInvoker)] =
    for
      _ <- EmbeddingModelSpec.errors(spec) match
        case errs if errs.isEmpty => Right(())
        case errs                 => Left(errs.mkString("; "))
      region <- cfg.region.toRight(
        "embedding.bedrock-titan.region is required when embedding.provider = bedrock-titan"
      )
      invoker = SdkTitanInvoker(region, cfg.connectTimeoutMillis, cfg.requestTimeoutMillis)
    yield (TitanEmbedder(spec, cfg, invoker, estimator), invoker)
