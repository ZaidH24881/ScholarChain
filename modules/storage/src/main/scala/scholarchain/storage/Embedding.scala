package scholarchain.storage

import java.nio.{ByteBuffer, ByteOrder}
import java.nio.charset.StandardCharsets
import scholarchain.core.StableHash

// ---------------------------------------------------------------------------------------------
// Embedding ports (Phase 8, work order 03). Provider adapters (Voyage over java.net.http, Bedrock
// Titan) are rag-engineer's; they implement [[EmbeddingPort]] and [[TokenEstimator]] and know
// nothing about queues, caches, or S3. Facts cited as V1 to V9 and T1 to T5 are the rows of
// `docs/agent-runs/phase-08/embedding-provider-facts.md`.
// ---------------------------------------------------------------------------------------------

/** The `input_type` of an embedding request (V2): corpus texts are documents, questions queries. */
enum EmbeddingInputType(val wire: String):
  case Document extends EmbeddingInputType("document")
  case Query    extends EmbeddingInputType("query")

object EmbeddingInputType:
  def fromWire(s: String): Either[String, EmbeddingInputType] =
    values.find(_.wire == s).toRight(s"embedding input type must be document or query, was '$s'")

/**
 * Identity of one embedding configuration: who embeds (`provider`, for example `voyage` or
 * `bedrock-titan`), with which model (`modelId`, for example `voyage-4-lite`), at which model
 * version (rag-engineer's embedding model versioning), and at which output dimension. Every field
 * is part of the cache key and of the vector metadata, so vectors of different models or dimensions
 * are never mixed (facts file, closing note).
 */
final case class EmbeddingModel(
    provider: String,
    modelId: String,
    modelVersion: String,
    outputDimension: Int
):
  /** Compact form for messages and comparisons: `provider/modelId@modelVersion/dimension`. */
  def label: String = s"$provider/$modelId@$modelVersion/$outputDimension"

object EmbeddingModel:
  private val Provider = "^[a-z0-9][a-z0-9-]{0,62}$".r

  def errors(m: EmbeddingModel, path: String): Vector[String] =
    def blank(s: String) = s == null || s.trim.isEmpty
    Vector(
      Option.when(m.provider == null || !Provider.matches(m.provider))(
        s"$path provider must be 1 to 63 of a-z 0-9 -, was '${m.provider}'"
      ),
      Option.when(blank(m.modelId))(s"$path model ID must not be blank"),
      Option.when(blank(m.modelVersion))(s"$path model version must not be blank"),
      Option.when(m.outputDimension < 1 || m.outputDimension > ServiceLimits.VectorMaxDimension)(
        s"$path output dimension must be in [1, ${ServiceLimits.VectorMaxDimension}] (S1)"
      )
    ).flatten

/**
 * One batch result: one vector per input text, in input order (V5 `index`), and the token count the
 * provider reported for the request when it reports one (V5 `usage.total_tokens`).
 */
final case class EmbeddingResult(vectors: Vector[Vector[Float]], reportedTokens: Option[Long])

/**
 * The embedding port. An adapter embeds an ordered batch of texts with the model it reports in
 * [[model]], and returns exactly one vector per text in input order, or one typed failure for the
 * whole batch. It never truncates a text (V2 `truncation=false`): an over-long text is a provider
 * error for the batch. Errors are mapped into [[StorageError]] with service [[Service.Embedding]],
 * preferably through [[ErrorClassifier.embedding]] (V6), so 429 and 5xx are retried by the caller's
 * [[Retrier]] and everything else is final. Single attempt per call; never throws.
 *
 * The caller ([[EmbeddingWorkRunner]]) validates every returned vector ([[EmbeddingChecks]]); the
 * adapter need not.
 */
trait EmbeddingPort:
  def model: EmbeddingModel

  /** Embed `texts` (1 to the configured batch bound) as `inputType`. */
  def embedBatch(
      texts: Vector[String],
      inputType: EmbeddingInputType
  ): Either[StorageError, EmbeddingResult]

  /**
   * The retrieval path: one query text, one validated vector (count, dimension, finite, not all
   * zero). Single attempt; wrap it in a [[Retrier]].
   */
  final def embedQuery(text: String): Either[StorageError, Vector[Float]] =
    embedBatch(Vector(text), EmbeddingInputType.Query).flatMap { r =>
      EmbeddingChecks
        .resultErrors(r, 1, model.outputDimension)
        .left
        .map(msg => StorageError.Invalid(s"query embedding: $msg"))
        .flatMap {
          case Vector(None)      => Right(r.vectors.head)
          case Vector(Some(msg)) => Left(StorageError.Invalid(s"query embedding: $msg"))
          case other => Left(StorageError.Invalid(s"query embedding: ${other.size} checks"))
        }
    }

/**
 * Token estimate of one text, implemented by the provider adapter (rag-engineer). The estimate
 * bounds batches (V3) and texts (V4) and feeds the dry-run token count; `estimatorId` names the
 * estimator and its version, and is part of the work manifest, because it decides the batching.
 * Must be deterministic and pure.
 */
trait TokenEstimator:
  def estimatorId: String
  def estimateTokens(text: String): Int

/** Checks of returned vectors: count (whole batch), dimension, finite values, not all zero. */
object EmbeddingChecks:
  def vectorError(v: Vector[Float], dimension: Int): Option[String] =
    if v == null then Some("no vector")
    else if v.size != dimension then
      Some(s"vector has ${v.size} values; the configured dimension is $dimension")
    else if v.exists(f => f.isNaN || f.isInfinite) then Some("vector holds NaN or Infinity (S4)")
    else if v.forall(_ == 0f) then Some("vector is all zero (S4 for cosine)")
    else None

  /**
   * `Left` when the count is wrong (the whole batch is unusable: positions cannot be trusted);
   * otherwise one optional problem per vector, in input order. A per-vector problem invalidates
   * only that text: the provider returned positional vectors (V5 `index`), and the others are
   * individually checked.
   */
  def resultErrors(
      r: EmbeddingResult,
      expected: Int,
      dimension: Int
  ): Either[String, Vector[Option[String]]] =
    if r == null || r.vectors == null then Left("the provider returned no vectors")
    else if r.vectors.size != expected then
      Left(s"the provider returned ${r.vectors.size} vectors for $expected texts")
    else Right(r.vectors.map(vectorError(_, dimension)))

// ---------------------------------------------------------------------------------------------
// Cache key and embedding cache
// ---------------------------------------------------------------------------------------------

/**
 * Cache key of one embedding: the text's content hash, the model identity (provider, model ID,
 * model version, output dimension), and the input type. Format `embedding-cache-key-v1`:
 * {{{
 *   canonical = StableHash.encode("scholarchain/embedding-cache-key/v1", contentHash, provider,
 *                                 modelId, modelVersion, <dimension>, inputType)
 *   id        = "sha256:" + hex(SHA-256(canonical))
 * }}}
 * The work order names (content hash, provider, model ID, output dimension, input type); the model
 * version is included as well, because the phase prompt asks to skip by "content hash and embedding
 * model version": a new model version re-embeds.
 */
final case class EmbeddingCacheKey(
    contentHash: String,
    model: EmbeddingModel,
    inputType: EmbeddingInputType
):
  val id: String = StableHash.ContentHashPrefix + StableHash.sha256Hex(
    StableHash.encode(
      Seq(
        EmbeddingCacheKey.Domain,
        contentHash,
        model.provider,
        model.modelId,
        model.modelVersion,
        model.outputDimension.toString,
        inputType.wire
      )
    )
  )
  def hex: String = id.stripPrefix(StableHash.ContentHashPrefix)

object EmbeddingCacheKey:
  val Domain: String = "scholarchain/embedding-cache-key/v1"

/**
 * Embeddings by cache key, shared by every run (the skip rule holds across runs). Single attempt
 * semantics are the implementation's; [[ObjectStoreEmbeddingCache]] retries under its [[Retrier]].
 * An entry is written once: the first writer of a key wins, and a later put of the same key keeps
 * the stored vector.
 */
trait EmbeddingCache:
  def get(key: EmbeddingCacheKey): Either[StorageError, Option[Vector[Float]]]
  def put(key: EmbeddingCacheKey, vector: Vector[Float]): Either[StorageError, Unit]

/** `float32` vectors as base64 of their little-endian IEEE 754 bytes (exact round trip). */
object FloatCodec:
  def encode(v: Vector[Float]): String =
    val buf = ByteBuffer.allocate(4 * v.size).order(ByteOrder.LITTLE_ENDIAN)
    v.foreach(buf.putFloat)
    java.util.Base64.getEncoder.encodeToString(buf.array())

  def decode(s: String): Either[String, Vector[Float]] =
    scala.util
      .Try(java.util.Base64.getDecoder.decode(s))
      .toEither
      .left
      .map(_ => "vector is not base64")
      .flatMap { bytes =>
        if bytes.length % 4 != 0 then Left("vector byte length is not a multiple of 4")
        else
          val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
          Right(Vector.fill(bytes.length / 4)(buf.getFloat))
      }

/**
 * The embedding cache in ordinary S3 (or any [[ObjectStore]]: the in-memory fake, or the local
 * stand-in). One object per cache key, format `embedding-cache-entry-v1`, at
 * `<location.prefix>embedding-cache/v1/<cache key hex>.json`, written with `If-None-Match: *` (G1).
 * The key is cross-run on purpose (the skip rule spans runs), so it does not follow the run-scoped
 * [[ObjectKey]] grammar; the body names its key fields, the model, and a SHA-256 of the vector, and
 * a read checks all of them. On a 412 the stored entry is read and verified; it is kept (first
 * writer wins), never overwritten.
 */
final class ObjectStoreEmbeddingCache(store: ObjectStore, location: S3Location, retrier: Retrier)
    extends EmbeddingCache:
  val Format: String = "embedding-cache-entry-v1"

  def objectKey(k: EmbeddingCacheKey): String =
    s"${location.prefix}embedding-cache/v1/${k.hex}.json"

  def body(k: EmbeddingCacheKey, v: Vector[Float]): Array[Byte] =
    val data = FloatCodec.encode(v)
    ujson
      .write(
        ujson.Obj(
          "format"          -> Format,
          "cacheKey"        -> k.id,
          "contentHash"     -> k.contentHash,
          "provider"        -> k.model.provider,
          "modelId"         -> k.model.modelId,
          "modelVersion"    -> k.model.modelVersion,
          "outputDimension" -> k.model.outputDimension.toDouble,
          "inputType"       -> k.inputType.wire,
          "vectorSha256"    -> StableHash.contentHash(data),
          "vector"          -> data
        )
      )
      .getBytes(StandardCharsets.UTF_8)

  private def decode(k: EmbeddingCacheKey, bytes: Array[Byte]): Either[String, Vector[Float]] =
    for
      js <- scala.util.Try(ujson.read(bytes)).toEither.left.map(_ => "not JSON")
      o  <- js.objOpt.toRight("not an object")
      str = (n: String) => o.get(n).flatMap(_.strOpt).toRight(s"'$n' is missing")
      _ <- str("format").filterOrElse(_ == Format, "unknown format")
      _ <- str("cacheKey").filterOrElse(_ == k.id, "names another cache key")
      _ <- str("contentHash").filterOrElse(_ == k.contentHash, "names another content hash")
      _ <- str("provider").filterOrElse(_ == k.model.provider, "names another provider")
      _ <- str("modelId").filterOrElse(_ == k.model.modelId, "names another model")
      _ <- str("modelVersion").filterOrElse(_ == k.model.modelVersion, "names another version")
      _ <- str("inputType").filterOrElse(_ == k.inputType.wire, "names another input type")
      _ <- o
        .get("outputDimension")
        .flatMap(_.numOpt)
        .filter(_ == k.model.outputDimension.toDouble)
        .toRight("names another dimension")
      data <- str("vector")
      _    <- str("vectorSha256").filterOrElse(_ == StableHash.contentHash(data), "vector hash")
      v    <- FloatCodec.decode(data)
      _    <- EmbeddingChecks.vectorError(v, k.model.outputDimension).toLeft(())
    yield v

  def get(key: EmbeddingCacheKey): Either[StorageError, Option[Vector[Float]]] =
    val ok = objectKey(key)
    retrier.run(store.get(location.bucket, ok)).flatMap {
      case None    => Right(None)
      case Some(o) =>
        decode(key, o.bytes)
          .map(Some(_))
          .left
          .map(m => StorageError.Invalid(s"embedding cache entry s3://${location.bucket}/$ok: $m"))
    }

  def put(key: EmbeddingCacheKey, vector: Vector[Float]): Either[StorageError, Unit] =
    EmbeddingChecks.vectorError(vector, key.model.outputDimension) match
      case Some(msg) => Left(StorageError.Invalid(s"refusing to cache an invalid vector: $msg"))
      case None      =>
        val ok = objectKey(key)
        retrier.run(
          store.putIfAbsent(location.bucket, ok, body(key, vector), Map("sc-format" -> Format))
        ) match
          case Right(())                                => Right(())
          case Left(_: StorageError.PreconditionFailed) =>
            get(key).flatMap {
              case Some(_) => Right(()) // first writer wins; the stored entry is valid
              case None    =>
                Left(StorageError.Conflict(s"s3://${location.bucket}/$ok", "412 but no entry"))
            }
          case Left(e) => Left(e)

// ---------------------------------------------------------------------------------------------
// Settings
// ---------------------------------------------------------------------------------------------

/**
 * Embedding work settings. Every value comes from configuration; there are no literal defaults in
 * main code. The model identity is the one of [[S3VectorsSettings.embeddingModel]].
 *
 * @param maxTextsPerBatch
 *   texts per provider request, in `[1, 1000]` (V2: at most 1,000 inputs; Titan takes one, T5)
 * @param maxTokensPerBatch
 *   estimated tokens per request, in `[1, 1,000,000]` (V3)
 * @param maxTokensPerText
 *   estimated tokens per text, in `[1, 32,000]` (V4; Titan 8,192, T2). A text over it is rejected,
 *   never truncated (V2 `truncation=false`)
 * @param maxCallsPerRun
 *   hard limit on provider requests (retries included) over the whole embedding run (one run ID,
 *   across resumes); to continue a run stopped by it, raise the value and rerun the same run
 * @param tokenBudgetPerRun
 *   bound on estimated tokens sent over the whole embedding run
 * @param minCallIntervalMillis
 *   pacing: at least this long between two provider requests (V7: rate limits without a payment
 *   method are not stated, so pacing is configured)
 */
final case class EmbeddingSettings(
    model: EmbeddingModel,
    maxTextsPerBatch: Int,
    maxTokensPerBatch: Long,
    maxTokensPerText: Int,
    maxCallsPerRun: Int,
    tokenBudgetPerRun: Long,
    minCallIntervalMillis: Long
)

/** The embedding keys core `ScholarChainConfig` does not have yet (see [[EmbeddingSettings]]). */
final case class EmbeddingExtraKeys(
    maxTextsPerBatch: Int,
    maxTokensPerBatch: Long,
    maxTokensPerText: Int,
    maxCallsPerRun: Int,
    tokenBudgetPerRun: Long,
    minCallIntervalMillis: Long
)

object EmbeddingSettings:
  /** V2: at most 1,000 inputs per request. */
  val MaxTextsPerRequest: Int = 1000

  /** V3: at most 1M total tokens per request (`voyage-4-lite`). */
  val MaxTokensPerRequest: Long = 1000000L

  /** V4: context length 32,000 tokens. */
  val MaxTokensPerText: Int = 32000

  /**
   * Proposed core keys for every [[EmbeddingExtraKeys]] field, in field order (domain-engineer).
   */
  val MissingCoreKeys: Vector[(String, String)] = Vector(
    "maxTextsPerBatch"      -> "embedding.max-texts-per-batch",
    "maxTokensPerBatch"     -> "embedding.max-tokens-per-batch",
    "maxTokensPerText"      -> "embedding.max-tokens-per-text",
    "maxCallsPerRun"        -> "embedding.max-calls-per-run",
    "tokenBudgetPerRun"     -> "embedding.token-budget-per-run",
    "minCallIntervalMillis" -> "embedding.min-call-interval-ms"
  )

  def from(
      vectors: S3VectorsSettings,
      extra: EmbeddingExtraKeys
  ): Either[Vector[String], EmbeddingSettings] =
    val s = EmbeddingSettings(
      vectors.embeddingModel,
      extra.maxTextsPerBatch,
      extra.maxTokensPerBatch,
      extra.maxTokensPerText,
      extra.maxCallsPerRun,
      extra.tokenBudgetPerRun,
      extra.minCallIntervalMillis
    )
    val errs = errors(s)
    if errs.isEmpty then Right(s) else Left(errs)

  def errors(s: EmbeddingSettings): Vector[String] =
    EmbeddingModel.errors(s.model, "embedding model") ++ Vector(
      Option.when(s.maxTextsPerBatch < 1 || s.maxTextsPerBatch > MaxTextsPerRequest)(
        s"embedding.max-texts-per-batch must be in [1, $MaxTextsPerRequest] (V2)"
      ),
      Option.when(s.maxTokensPerBatch < 1 || s.maxTokensPerBatch > MaxTokensPerRequest)(
        s"embedding.max-tokens-per-batch must be in [1, $MaxTokensPerRequest] (V3)"
      ),
      Option.when(s.maxTokensPerText < 1 || s.maxTokensPerText > MaxTokensPerText)(
        s"embedding.max-tokens-per-text must be in [1, $MaxTokensPerText] (V4)"
      ),
      Option.when(s.maxTokensPerText.toLong > s.maxTokensPerBatch)(
        "embedding.max-tokens-per-text must not exceed embedding.max-tokens-per-batch"
      ),
      Option.when(s.maxCallsPerRun < 1)("embedding.max-calls-per-run must be >= 1"),
      Option.when(s.tokenBudgetPerRun < 1)("embedding.token-budget-per-run must be >= 1"),
      Option.when(s.minCallIntervalMillis < 0)("embedding.min-call-interval-ms must be >= 0")
    ).flatten
