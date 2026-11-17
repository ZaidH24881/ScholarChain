package scholarchain.entityresolution.adjudication

import scholarchain.core.StableHash
import scholarchain.core.config.EntityResolutionConfig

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
 */
final case class AdjudicationCache(entries: Map[String, String]):
  def get(key: AdjudicationCacheKey): Option[String]                 = entries.get(key.render)
  def put(key: AdjudicationCacheKey, raw: String): AdjudicationCache =
    AdjudicationCache(entries.updated(key.render, raw))
  def size: Int = entries.size

object AdjudicationCache:
  val Empty: AdjudicationCache = AdjudicationCache(Map.empty)

/** An LLM adjudicator: returns the model's raw reply text, or an error, for one request. */
trait Adjudicator:
  def modelId: String
  def complete(request: AdjudicationRequest, prompt: RenderedPrompt): Either[String, String]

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

/** One Amazon Bedrock `InvokeModel` call: model ID, content types, and JSON body. */
final case class BedrockInvokeRequest(
    modelId: String,
    contentType: String,
    accept: String,
    body: String
)

/**
 * Transport for a Bedrock `InvokeModel` call. No implementation ships in this module: a real one
 * needs the AWS SDK for Bedrock Runtime, which is a `build-engineer` dependency and a human
 * decision. Tests use an in-memory transport.
 */
trait BedrockTransport:
  def invoke(request: BedrockInvokeRequest): Either[String, String]

/**
 * Pure Amazon Bedrock request construction and response parsing for Anthropic messages models. No
 * credentials are read and no network call is made here.
 */
object BedrockAdjudication:
  val AnthropicVersion: String = "bedrock-2023-05-31"
  val ContentType: String      = "application/json"

  /** The `InvokeModel` body: system text, one user message, temperature 0, bounded output. */
  def requestBody(prompt: RenderedPrompt): String =
    ujson.write(
      ujson.Obj(
        "anthropic_version" -> AnthropicVersion,
        "max_tokens"        -> AdjudicationPrompt.MaxOutputTokens,
        "temperature"       -> 0,
        "system"            -> prompt.system,
        "messages"          -> ujson.Arr(
          ujson.Obj(
            "role"    -> "user",
            "content" -> ujson.Arr(ujson.Obj("type" -> "text", "text" -> prompt.user))
          )
        )
      )
    )

  /** The request for `prompt`, with the model ID from configuration (required). */
  def invokeRequest(
      cfg: EntityResolutionConfig,
      prompt: RenderedPrompt
  ): Either[String, BedrockInvokeRequest] =
    cfg.adjudicationModelId
      .toRight("entity-resolution.adjudication-model-id is not configured")
      .map(m => BedrockInvokeRequest(m, ContentType, ContentType, requestBody(prompt)))

  /** The concatenated text blocks of an Anthropic messages response body. */
  def parseResponseBody(body: String): Either[String, String] =
    try
      ujson.read(body) match
        case obj: ujson.Obj =>
          obj.value.get("content") match
            case Some(ujson.Arr(blocks)) =>
              val texts = blocks.toVector.collect {
                case b: ujson.Obj if b.value.get("type").contains(ujson.Str("text")) =>
                  b.value.get("text").collect { case ujson.Str(t) => t }.getOrElse("")
              }
              if texts.isEmpty then Left("response body has no text content")
              else Right(texts.mkString)
            case _ => Left("response body has no content array")
        case _ => Left("response body is not a JSON object")
    catch
      case scala.util.control.NonFatal(e) =>
        Left(s"unreadable response body: ${e.getClass.getSimpleName}")

/** Adjudicator over a [[BedrockTransport]], with the model ID from configuration. */
final class BedrockAdjudicator(cfg: EntityResolutionConfig, transport: BedrockTransport)
    extends Adjudicator:
  def modelId: String = cfg.adjudicationModelId.getOrElse("")
  def complete(request: AdjudicationRequest, prompt: RenderedPrompt): Either[String, String] =
    for
      req  <- BedrockAdjudication.invokeRequest(cfg, prompt)
      body <- transport.invoke(req)
      text <- BedrockAdjudication.parseResponseBody(body)
    yield text
