package scholarchain.rag.config

import com.typesafe.config.{Config, ConfigException, ConfigFactory}
import java.nio.file.{Files, Path}
import scala.collection.mutable.ArrayBuffer
import scholarchain.core.config.VectorIndexes
import scholarchain.storage.{DistanceMetric, RetrySettings}

// ---------------------------------------------------------------------------------------------
// The rag configuration of Phase 8 (work order 05). Every value comes from HOCON: the packaged
// `scholarchain-rag.conf`, overridden by an optional file. No case class field has a default and
// no main code holds a literal default. Facts V1 to V9 and T1 to T5 are rows of
// `docs/agent-runs/phase-08/embedding-provider-facts.md`.
// ---------------------------------------------------------------------------------------------

/** Voyage adapter settings (`embedding.voyage`). */
final case class VoyageConfig(
    endpoint: String,
    modelId: String,
    outputDimension: Int,
    outputDtype: String,
    truncation: Boolean,
    documentInputType: String,
    queryInputType: String,
    apiKeyEnv: String,
    connectTimeoutMillis: Long,
    requestTimeoutMillis: Long,
    maxTextsPerCall: Int,
    maxTokensPerCall: Long,
    maxTokensPerText: Int
)

/**
 * Bedrock Titan V2 adapter settings (`embedding.bedrock-titan`); `region` has no packaged value.
 */
final case class TitanConfig(
    region: Option[String],
    modelId: String,
    outputDimension: Int,
    outputDtype: String,
    normalize: Boolean,
    documentInputType: String,
    queryInputType: String,
    truncation: Boolean,
    connectTimeoutMillis: Long,
    requestTimeoutMillis: Long,
    maxTextsPerCall: Int,
    maxTokensPerCall: Long,
    maxTokensPerText: Int
)

/** Run bounds of one embedding run (`embedding.*`), handed to storage `EmbeddingExtraKeys`. */
final case class EmbeddingRunConfig(
    provider: String,
    maxTextsPerBatch: Int,
    maxTokensPerBatch: Long,
    maxTokensPerText: Int,
    maxCallsPerRun: Int,
    tokenBudgetPerRun: Long,
    minCallIntervalMillis: Long,
    perTextOverheadTokens: Int
)

/** Price inputs (`embedding.cost`), V8. */
final case class CostConfig(usdPerMillionTokens: BigDecimal, freeAllowanceTokens: Long)

/** Chunking bounds (`chunking`). */
final case class ChunkingConfig(
    policyVersion: String,
    maxTokensPerChunk: Int,
    overlapTokens: Int,
    maxChunksPerUnit: Int
)

/** The local S3 Vectors stand-in's settings (`s3-vectors`). */
final case class VectorConfig(
    vectorBucket: String,
    indexes: VectorIndexes,
    distanceMetric: DistanceMetric,
    putBatchSize: Int,
    maxRequestBytes: Long,
    getBatchSize: Int,
    minPutIntervalMillis: Long,
    maxFilterableMetadataBytes: Int,
    maxInValues: Int,
    maxFilterConstraints: Int,
    maxTopK: Int,
    maxRejects: Int,
    maxMetadataListValues: Int
)

/** One bucket and prefix per ordinary S3 area of the local stand-in. */
final case class AreaConfig(bucket: String, prefix: String)

/** The local stand-in's object areas, table prefix, and retry policy (`local-store`). */
final case class LocalStoreConfig(
    raw: AreaConfig,
    curated: AreaConfig,
    graph: AreaConfig,
    semanticContext: AreaConfig,
    reports: AreaConfig,
    logs: AreaConfig,
    tablePrefix: String,
    maxMetadataBytes: Int,
    listPageSize: Int,
    retry: RetrySettings,
    jitterSeed: Long
)

/** Bounds of the compact semantic-context block (`semantic-context`). */
final case class SemanticContextConfig(
    maxHits: Int,
    tokenBudget: Int,
    maxTextCodePointsPerHit: Int,
    minTextCodePoints: Int
)

final case class RagConfig(
    configVersion: Int,
    embedding: EmbeddingRunConfig,
    cost: CostConfig,
    voyage: VoyageConfig,
    titan: TitanConfig,
    chunking: ChunkingConfig,
    vectors: VectorConfig,
    store: LocalStoreConfig,
    semanticContext: SemanticContextConfig
)

object RagConfig:
  val Root: String     = "scholarchain-rag"
  val Resource: String = "scholarchain-rag.conf"

  /** Provider names (`embedding.provider`); also the storage `EmbeddingModel.provider` values. */
  val Voyage: String       = "voyage"
  val BedrockTitan: String = "bedrock-titan"

  /**
   * Proposed core configuration keys for domain-engineer (rag key -> proposed core key). Until they
   * exist in `ScholarChainConfig`, rag reads them from its own file.
   */
  val ProposedCoreKeys: Vector[(String, String)] = Vector(
    "embedding.provider"                   -> "models.embedding-provider",
    "embedding.voyage.model-id"            -> "models.embedding-model-id",
    "embedding.voyage.output-dimension"    -> "models.embedding.output-dimension",
    "embedding.voyage.output-dtype"        -> "models.embedding.output-dtype",
    "embedding.voyage.truncation"          -> "models.embedding.truncation",
    "embedding.voyage.document-input-type" -> "models.embedding.document-input-type",
    "embedding.voyage.query-input-type"    -> "models.embedding.query-input-type",
    "embedding.voyage.endpoint"            -> "models.embedding.voyage.endpoint",
    "embedding.voyage.api-key-env"         -> "models.embedding.voyage.api-key-env",
    "embedding.voyage.connect-timeout-ms"  -> "models.embedding.voyage.connect-timeout-ms",
    "embedding.voyage.request-timeout-ms"  -> "models.embedding.voyage.request-timeout-ms",
    "embedding.voyage.max-texts-per-call"  -> "models.embedding.voyage.max-texts-per-call",
    "embedding.voyage.max-tokens-per-call" -> "models.embedding.voyage.max-tokens-per-call",
    "embedding.voyage.max-tokens-per-text" -> "models.embedding.voyage.max-tokens-per-text",
    "embedding.bedrock-titan.*"            -> "models.embedding.bedrock-titan.*",
    "embedding.max-texts-per-batch"        -> "embedding.max-texts-per-batch",
    "embedding.max-tokens-per-batch"       -> "embedding.max-tokens-per-batch",
    "embedding.max-tokens-per-text"        -> "embedding.max-tokens-per-text",
    "embedding.max-calls-per-run"          -> "embedding.max-calls-per-run",
    "embedding.token-budget-per-run"       -> "embedding.token-budget-per-run",
    "embedding.min-call-interval-ms"       -> "embedding.min-call-interval-ms",
    "embedding.token-estimator.per-text-overhead-tokens" ->
      "embedding.token-estimator.per-text-overhead-tokens",
    "embedding.cost.usd-per-million-tokens"         -> "embedding.cost.usd-per-million-tokens",
    "embedding.cost.free-allowance-tokens"          -> "embedding.cost.free-allowance-tokens",
    "chunking.*"                                    -> "retrieval.chunking.*",
    "s3-vectors.max-metadata-list-values"           -> "s3-vectors.max-metadata-list-values",
    "semantic-context.max-hits"                     -> "retrieval.semantic-context.max-hits",
    "semantic-context.token-budget"                 -> "retrieval.semantic-context.token-budget",
    "semantic-context.max-text-code-points-per-hit" ->
      "retrieval.semantic-context.max-text-code-points-per-hit",
    "semantic-context.min-text-code-points" -> "retrieval.semantic-context.min-text-code-points"
  )

  /** The packaged file, overridden by `overrideFile` when given. */
  def load(overrideFile: Option[Path]): Either[Vector[String], RagConfig] =
    val packaged =
      try Right(ConfigFactory.parseResources(getClass.getClassLoader, Resource))
      catch case e: ConfigException => Left(Vector(s"$Resource: ${e.getMessage}"))
    val withFile = packaged.flatMap { base =>
      overrideFile match
        case None    => Right(base)
        case Some(f) =>
          if !Files.isRegularFile(f) then Left(Vector(s"configuration file $f does not exist"))
          else
            try Right(ConfigFactory.parseFile(f.toFile).withFallback(base))
            catch case e: ConfigException => Left(Vector(s"$f: ${e.getMessage}"))
    }
    withFile.flatMap(c => fromConfig(c.resolve()))

  /** Read every key under [[Root]]; a missing or mistyped key is reported with its path. */
  def fromConfig(all: Config): Either[Vector[String], RagConfig] =
    if !all.hasPath(Root) then Left(Vector(s"configuration has no '$Root' section"))
    else
      val r   = Reader(all.getConfig(Root))
      val cfg = RagConfig(
        configVersion = r.int("config-version"),
        embedding = EmbeddingRunConfig(
          provider = r.str("embedding.provider"),
          maxTextsPerBatch = r.int("embedding.max-texts-per-batch"),
          maxTokensPerBatch = r.long("embedding.max-tokens-per-batch"),
          maxTokensPerText = r.int("embedding.max-tokens-per-text"),
          maxCallsPerRun = r.int("embedding.max-calls-per-run"),
          tokenBudgetPerRun = r.long("embedding.token-budget-per-run"),
          minCallIntervalMillis = r.long("embedding.min-call-interval-ms"),
          perTextOverheadTokens = r.int("embedding.token-estimator.per-text-overhead-tokens")
        ),
        cost = CostConfig(
          r.decimal("embedding.cost.usd-per-million-tokens"),
          r.long("embedding.cost.free-allowance-tokens")
        ),
        voyage = VoyageConfig(
          endpoint = r.str("embedding.voyage.endpoint"),
          modelId = r.str("embedding.voyage.model-id"),
          outputDimension = r.int("embedding.voyage.output-dimension"),
          outputDtype = r.str("embedding.voyage.output-dtype"),
          truncation = r.bool("embedding.voyage.truncation"),
          documentInputType = r.str("embedding.voyage.document-input-type"),
          queryInputType = r.str("embedding.voyage.query-input-type"),
          apiKeyEnv = r.str("embedding.voyage.api-key-env"),
          connectTimeoutMillis = r.long("embedding.voyage.connect-timeout-ms"),
          requestTimeoutMillis = r.long("embedding.voyage.request-timeout-ms"),
          maxTextsPerCall = r.int("embedding.voyage.max-texts-per-call"),
          maxTokensPerCall = r.long("embedding.voyage.max-tokens-per-call"),
          maxTokensPerText = r.int("embedding.voyage.max-tokens-per-text")
        ),
        titan = TitanConfig(
          region = r.optStr("embedding.bedrock-titan.region"),
          modelId = r.str("embedding.bedrock-titan.model-id"),
          outputDimension = r.int("embedding.bedrock-titan.output-dimension"),
          outputDtype = r.str("embedding.bedrock-titan.output-dtype"),
          normalize = r.bool("embedding.bedrock-titan.normalize"),
          documentInputType = r.str("embedding.bedrock-titan.document-input-type"),
          queryInputType = r.str("embedding.bedrock-titan.query-input-type"),
          truncation = r.bool("embedding.bedrock-titan.truncation"),
          connectTimeoutMillis = r.long("embedding.bedrock-titan.connect-timeout-ms"),
          requestTimeoutMillis = r.long("embedding.bedrock-titan.request-timeout-ms"),
          maxTextsPerCall = r.int("embedding.bedrock-titan.max-texts-per-call"),
          maxTokensPerCall = r.long("embedding.bedrock-titan.max-tokens-per-call"),
          maxTokensPerText = r.int("embedding.bedrock-titan.max-tokens-per-text")
        ),
        chunking = ChunkingConfig(
          r.str("chunking.policy-version"),
          r.int("chunking.max-tokens-per-chunk"),
          r.int("chunking.overlap-tokens"),
          r.int("chunking.max-chunks-per-unit")
        ),
        vectors = VectorConfig(
          vectorBucket = r.str("s3-vectors.vector-bucket"),
          indexes = VectorIndexes(
            r.str("s3-vectors.indexes.researchers"),
            r.str("s3-vectors.indexes.communities"),
            r.str("s3-vectors.indexes.abstracts"),
            r.str("s3-vectors.indexes.paths"),
            r.str("s3-vectors.indexes.topic-institutions")
          ),
          distanceMetric = r.metric("s3-vectors.distance-metric"),
          putBatchSize = r.int("s3-vectors.put-batch-size"),
          maxRequestBytes = r.long("s3-vectors.max-request-bytes"),
          getBatchSize = r.int("s3-vectors.get-batch-size"),
          minPutIntervalMillis = r.long("s3-vectors.min-put-interval-ms"),
          maxFilterableMetadataBytes = r.int("s3-vectors.max-filterable-metadata-bytes"),
          maxInValues = r.int("s3-vectors.max-in-values"),
          maxFilterConstraints = r.int("s3-vectors.max-filter-constraints"),
          maxTopK = r.int("s3-vectors.max-top-k"),
          maxRejects = r.int("s3-vectors.max-rejects"),
          maxMetadataListValues = r.int("s3-vectors.max-metadata-list-values")
        ),
        store = LocalStoreConfig(
          raw = r.area("raw"),
          curated = r.area("curated"),
          graph = r.area("graph"),
          semanticContext = r.area("semantic-context"),
          reports = r.area("reports"),
          logs = r.area("logs"),
          tablePrefix = r.str("local-store.table-prefix"),
          maxMetadataBytes = r.int("local-store.max-metadata-bytes"),
          listPageSize = r.int("local-store.list-page-size"),
          retry = RetrySettings(
            r.int("local-store.retry.max-attempts"),
            r.long("local-store.retry.base-delay-ms"),
            r.long("local-store.retry.max-delay-ms"),
            r.long("local-store.retry.total-deadline-ms")
          ),
          jitterSeed = r.long("local-store.jitter-seed")
        ),
        semanticContext = SemanticContextConfig(
          r.int("semantic-context.max-hits"),
          r.int("semantic-context.token-budget"),
          r.int("semantic-context.max-text-code-points-per-hit"),
          r.int("semantic-context.min-text-code-points")
        )
      )
      val errs = r.errors ++ (if r.errors.isEmpty then errors(cfg) else Vector.empty)
      if errs.isEmpty then Right(cfg) else Left(errs)

  /** Range rules that do not belong to storage's own settings checks. */
  def errors(c: RagConfig): Vector[String] =
    val e = c.embedding
    Vector(
      Option.when(c.configVersion != 1)(s"config-version ${c.configVersion} is not supported"),
      Option.when(e.provider != Voyage && e.provider != BedrockTitan)(
        s"embedding.provider must be $Voyage or $BedrockTitan, was '${e.provider}'"
      ),
      Option.when(e.perTextOverheadTokens < 0)(
        "embedding.token-estimator.per-text-overhead-tokens must be >= 0"
      ),
      Option.when(c.cost.usdPerMillionTokens < 0)(
        "embedding.cost.usd-per-million-tokens must be >= 0"
      ),
      Option.when(c.cost.freeAllowanceTokens < 0)(
        "embedding.cost.free-allowance-tokens must be >= 0"
      ),
      Option.when(c.voyage.maxTextsPerCall < 1 || c.voyage.maxTextsPerCall > 1000)(
        "embedding.voyage.max-texts-per-call must be in [1, 1000] (V2)"
      ),
      Option.when(c.voyage.maxTokensPerCall < 1 || c.voyage.maxTokensPerCall > 1000000L)(
        "embedding.voyage.max-tokens-per-call must be in [1, 1000000] (V3)"
      ),
      Option.when(c.voyage.maxTokensPerText < 1 || c.voyage.maxTokensPerText > 32000)(
        "embedding.voyage.max-tokens-per-text must be in [1, 32000] (V4)"
      ),
      Option.when(c.titan.maxTextsPerCall != 1)(
        "embedding.bedrock-titan.max-texts-per-call must be 1 (T5)"
      ),
      Option.when(c.titan.maxTokensPerText < 1 || c.titan.maxTokensPerText > 8192)(
        "embedding.bedrock-titan.max-tokens-per-text must be in [1, 8192] (T2)"
      ),
      Option.when(
        c.voyage.connectTimeoutMillis < 1 || c.voyage.requestTimeoutMillis < 1 ||
          c.titan.connectTimeoutMillis < 1 || c.titan.requestTimeoutMillis < 1
      )("every connect-timeout-ms and request-timeout-ms must be >= 1"),
      Option.when(c.chunking.policyVersion.trim.isEmpty)("chunking.policy-version must be set"),
      Option.when(c.chunking.maxTokensPerChunk < 1)("chunking.max-tokens-per-chunk must be >= 1"),
      Option.when(
        c.chunking.overlapTokens < 0 || c.chunking.overlapTokens >= c.chunking.maxTokensPerChunk
      )("chunking.overlap-tokens must be in [0, max-tokens-per-chunk)"),
      Option.when(c.chunking.maxChunksPerUnit < 1)("chunking.max-chunks-per-unit must be >= 1"),
      Option.when(c.semanticContext.maxHits < 1 || c.semanticContext.maxHits > 100)(
        "semantic-context.max-hits must be in [1, 100]"
      ),
      Option.when(c.semanticContext.tokenBudget < 1)("semantic-context.token-budget must be >= 1"),
      Option.when(
        c.semanticContext.maxTextCodePointsPerHit < 1 ||
          c.semanticContext.maxTextCodePointsPerHit > 4096
      )("semantic-context.max-text-code-points-per-hit must be in [1, 4096]"),
      Option.when(
        c.semanticContext.minTextCodePoints < 1 ||
          c.semanticContext.minTextCodePoints > c.semanticContext.maxTextCodePointsPerHit
      )("semantic-context.min-text-code-points must be in [1, max-text-code-points-per-hit]")
    ).flatten

  /** Collects every missing or mistyped key instead of stopping at the first. */
  private final class Reader(c: Config):
    private val errs                                      = ArrayBuffer.empty[String]
    def errors: Vector[String]                            = errs.toVector
    private def get[A](path: String, zero: A)(f: => A): A =
      try f
      catch
        case e: ConfigException =>
          errs += s"$Root.$path: ${e.getMessage}"
          zero
    def str(p: String): String            = get(p, "")(c.getString(p))
    def int(p: String): Int               = get(p, 0)(c.getInt(p))
    def long(p: String): Long             = get(p, 0L)(c.getLong(p))
    def bool(p: String): Boolean          = get(p, false)(c.getBoolean(p))
    def optStr(p: String): Option[String] =
      if c.hasPath(p) then Some(str(p)).filter(_.trim.nonEmpty) else None
    def decimal(p: String): BigDecimal =
      val s = str(p)
      try BigDecimal(s)
      catch
        case _: NumberFormatException =>
          if s.nonEmpty then errs += s"$Root.$p: '$s' is not a decimal number"
          BigDecimal(0)
    def metric(p: String): DistanceMetric =
      val s = str(p)
      DistanceMetric.fromWire(s) match
        case Right(m)  => m
        case Left(msg) =>
          if s.nonEmpty then errs += s"$Root.$p: $msg"
          DistanceMetric.Cosine
    def area(name: String): AreaConfig =
      AreaConfig(str(s"local-store.buckets.$name"), str(s"local-store.prefixes.$name"))
