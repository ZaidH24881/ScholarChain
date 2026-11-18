package scholarchain.rag.embedding

import java.nio.charset.StandardCharsets
import java.text.Normalizer
import scholarchain.core.StableHash
import scholarchain.rag.config.{RagConfig, TitanConfig, VoyageConfig}
import scholarchain.storage.{EmbeddingInputType, EmbeddingModel, TokenEstimator}

/**
 * The embedding model specification, format `embedding-model-spec-v1`
 * (`prompts/embedding/embedding-model-spec-v1.md`). Every field comes from configuration.
 *
 * [[versionToken]] hashes every field, and is the storage [[EmbeddingModel.modelVersion]]: it is
 * part of the embedding cache key and of every vector's metadata, so a change to any field
 * re-embeds every text and never mixes models in one index.
 */
final case class EmbeddingModelSpec(
    provider: String,
    modelId: String,
    outputDimension: Int,
    outputDtype: String,
    documentInputType: String,
    queryInputType: String,
    truncation: Boolean,
    options: Map[String, String]
):
  def versionToken: String =
    val fields = Vector(
      EmbeddingModelSpec.Format,
      provider,
      modelId,
      outputDimension.toString,
      outputDtype,
      documentInputType,
      queryInputType,
      truncation.toString
    ) ++ options.toVector.sortBy(_._1).map((k, v) => s"$k=$v")
    EmbeddingModelSpec.TokenPrefix +
      StableHash.sha256Hex(StableHash.encode(fields)).take(EmbeddingModelSpec.TokenHexDigits)

  /** The storage identity: provider, model ID, version token, output dimension. */
  def storageModel: EmbeddingModel =
    EmbeddingModel(provider, modelId, versionToken, outputDimension)

  /** The provider's `input_type` value for a storage input type. */
  def wireInputType(t: EmbeddingInputType): String = t match
    case EmbeddingInputType.Document => documentInputType
    case EmbeddingInputType.Query    => queryInputType

object EmbeddingModelSpec:
  val Format: String      = "embedding-model-spec-v1"
  val TokenPrefix: String = "ems1-"
  val TokenHexDigits: Int = 16

  /** S3 Vectors stores `float32` only, so the provider must return float values (V2, S1). */
  val FloatDtype: String = "float"

  def voyage(c: VoyageConfig): EmbeddingModelSpec =
    EmbeddingModelSpec(
      RagConfig.Voyage,
      c.modelId,
      c.outputDimension,
      c.outputDtype,
      c.documentInputType,
      c.queryInputType,
      c.truncation,
      Map.empty
    )

  def titan(c: TitanConfig): EmbeddingModelSpec =
    EmbeddingModelSpec(
      RagConfig.BedrockTitan,
      c.modelId,
      c.outputDimension,
      c.outputDtype,
      c.documentInputType,
      c.queryInputType,
      c.truncation,
      Map("normalize" -> c.normalize.toString)
    )

  /** The spec of the configured provider. */
  def of(c: RagConfig): Either[String, EmbeddingModelSpec] =
    c.embedding.provider match
      case RagConfig.Voyage       => Right(voyage(c.voyage))
      case RagConfig.BedrockTitan => Right(titan(c.titan))
      case other                  => Left(s"unknown embedding provider '$other'")

  def errors(s: EmbeddingModelSpec): Vector[String] =
    def blank(x: String) = x == null || x.trim.isEmpty
    EmbeddingModel.errors(s.storageModel, "embedding model spec") ++ Vector(
      Option.when(s.outputDtype != FloatDtype)(
        s"output dtype must be '$FloatDtype' (S3 Vectors stores float32), was '${s.outputDtype}'"
      ),
      Option.when(blank(s.documentInputType) || blank(s.queryInputType))(
        "document and query input types must be set"
      ),
      Option.when(s.truncation)(
        "truncation must be false: an over-length text fails loudly, it is never cut (V2)"
      )
    ).flatten

/**
 * Upper-bound token estimate: `max(UTF-8 bytes, UTF-8 bytes of the NFKC form) + overhead`. A
 * byte-level tokenizer emits at most one content token per input byte; the overhead covers special
 * tokens and the retrieval prompt `input_type` prepends (V2). The bound is checked live against
 * `usage.total_tokens` (V5) by the run summary.
 */
final class Utf8UpperBoundEstimator(perTextOverheadTokens: Int) extends TokenEstimator:
  require(perTextOverheadTokens >= 0, "per-text overhead must be >= 0")
  val estimatorId: String = s"utf8-nfkc-bytes-plus-$perTextOverheadTokens-v1"

  def estimateTokens(text: String): Int =
    val raw  = text.getBytes(StandardCharsets.UTF_8).length
    val nfkc =
      Normalizer.normalize(text, Normalizer.Form.NFKC).getBytes(StandardCharsets.UTF_8).length
    math.max(raw, nfkc) + perTextOverheadTokens
