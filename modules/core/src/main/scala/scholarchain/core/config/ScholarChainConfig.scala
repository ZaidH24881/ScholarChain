package scholarchain.core.config

import scholarchain.core.{QueryBounds, YearWindow}

/**
 * Typed ScholarChain configuration. Values come only from `ConfigLoader` (environment variables, an
 * optional external HOCON file, and the packaged `scholarchain-reference.conf`). No field has a
 * Scala default. No field holds a secret value: `SecretsConfig` carries Secrets Manager ARNs only.
 */
final case class ScholarChainConfig(
    configVersion: Int,
    application: ApplicationConfig,
    aws: AwsConfig,
    storage: StorageConfig,
    neptune: NeptuneConfig,
    dynamoDb: DynamoDbConfig,
    s3Vectors: S3VectorsConfig,
    openSearch: OpenSearchConfig,
    models: ModelsConfig,
    secrets: SecretsConfig,
    entityResolution: EntityResolutionConfig,
    graph: GraphConfig,
    retrieval: RetrievalConfig,
    operations: OperationsConfig
)

final case class ApplicationConfig(environment: String)

final case class AwsConfig(region: String, accountId: String)

final case class StorageConfig(
    rawBucket: String,
    curatedBucket: String,
    graphBucket: String,
    ragBucket: String,
    rawPrefix: String,
    curatedPrefix: String,
    graphPrefix: String,
    ragPrefix: String
)

final case class NeptuneConfig(endpoint: String, port: Int, queryTimeoutMs: Int)

final case class DynamoDbConfig(tablePrefix: String)

final case class VectorIndexes(
    researchers: String,
    communities: String,
    abstracts: String,
    paths: String,
    topicInstitutions: String
)

final case class S3VectorsConfig(vectorBucket: String, indexes: VectorIndexes)

final case class OpenSearchConfig(enabled: Boolean, endpoint: Option[String])

final case class ModelsConfig(
    embeddingModelId: String,
    synthesisModelId: String,
    verificationModelId: String
)

/** Secrets Manager ARNs only; never secret values. */
final case class SecretsConfig(externalApiKeySecretArn: Option[String])

/**
 * Match-score bands: `score >= acceptThreshold` accepts, `score < rejectThreshold` rejects, and
 * `[llmBandMin, llmBandMax]` may go to bounded LLM adjudication. Ordering is validated:
 * `0 <= reject <= llmBandMin <= llmBandMax <= accept <= 1` and `reject < accept`.
 */
final case class EntityResolutionConfig(
    policyVersion: String,
    acceptThreshold: Double,
    rejectThreshold: Double,
    llmBandMin: Double,
    llmBandMax: Double
)

final case class NamedWindow(name: String, window: YearWindow)

final case class BridgeConfig(algorithm: String, sampleSize: Int, randomSeed: Long)

final case class CommunityConfig(algorithm: String, maxIterations: Int)

final case class GraphConfig(
    policyVersion: String,
    windows: Vector[NamedWindow],
    defaultWindow: String,
    bridge: BridgeConfig,
    community: CommunityConfig
):
  def window(name: String): Option[YearWindow] = windows.find(_.name == name).map(_.window)

/** Maximum runtime retrieval bounds; a plan may request less, never more. */
final case class RetrievalConfig(
    graphLimit: Int,
    vectorLimit: Int,
    maxPathDepth: Int,
    contextTokenBudget: Int,
    fusionPolicyVersion: String
):
  def maxBounds: QueryBounds = QueryBounds(graphLimit, vectorLimit, maxPathDepth)

final case class OperationsConfig(
    synchronousDeadlineMs: Int,
    downstreamTimeoutMs: Int,
    maxWorkflowRetries: Int,
    maxConcurrentLlmCalls: Int
)

/** One configuration problem, with the key path and an actionable message. */
final case class ConfigError(path: String, message: String)
