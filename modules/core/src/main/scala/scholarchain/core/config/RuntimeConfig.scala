package scholarchain.core.config

import scholarchain.core.EdgeType

/**
 * Typed runtime configuration of the storage loaders and adapters, the runtime reads, and the
 * services HTTP runtime (Phase 10, work order 01). Loaded only by `ConfigLoader.loadRuntime`.
 *
 * Every key here is additive in `config-version = 1` (the Phase 4 and Phase 5 precedent): no
 * existing key changed name, meaning, or shape. The existing records, including
 * [[ScholarChainConfig]], keep their shape, so positional callers in other modules stay
 * source-compatible; [[ScholarChainRuntimeConfig]] carries the loaded [[ScholarChainConfig]]
 * unchanged next to the new sections.
 *
 * No field has a Scala default and no field holds a secret value: `AuthConfig.apiKeyEnv` is the
 * name of an environment variable and `AuthConfig.apiKeySecretArn` is a Secrets Manager ARN.
 * Neither the loader nor these records read the key itself.
 *
 * @param core
 *   the configuration that `ConfigLoader.load` returns for the same inputs
 * @param storage
 *   S3 areas, S3 bounds, SDK client timeouts, and the storage retry policy (`storage.*`)
 * @param dynamoDb
 *   DynamoDB batch, item, reject, and TTL bounds (`dynamodb.*`)
 * @param neptuneLoader
 *   Neptune bulk-loader request settings and bounds (`neptune.loader.*`)
 * @param s3Vectors
 *   S3 Vectors index, batch, pacing, and filter bounds (`s3-vectors.*`)
 * @param embedding
 *   embedding model provider and version (`models.embedding-provider`,
 *   `models.embedding-model-version`)
 * @param reads
 *   bounds of the runtime reads (`retrieval.max-path-results` and the other read keys)
 * @param services
 *   the services HTTP runtime (`services.*`)
 */
final case class ScholarChainRuntimeConfig(
    core: ScholarChainConfig,
    storage: StorageRuntimeConfig,
    dynamoDb: DynamoDbRuntimeConfig,
    neptuneLoader: NeptuneLoaderConfig,
    s3Vectors: S3VectorsRuntimeConfig,
    embedding: EmbeddingModelConfig,
    reads: RuntimeReadLimits,
    services: ServicesConfig
)

/**
 * Storage keys beyond core `storage` (keys `storage.semantic-context-prefix`, `storage.reports-*`,
 * `storage.logs-*`, `storage.s3.*`, `storage.aws.*`, `storage.retry.*`).
 *
 * Prefixes of the new areas follow the storage semantics: empty, or ending in `/` without a leading
 * `/` and without spaces. The semantic-context area lives in core `storage.rag-bucket`.
 */
final case class StorageRuntimeConfig(
    semanticContextPrefix: String,
    reportsBucket: String,
    reportsPrefix: String,
    logsBucket: String,
    logsPrefix: String,
    s3: S3ClientConfig,
    aws: AwsClientConfig,
    retry: StorageRetryConfig
)

/**
 * @param maxMetadataBytes
 *   bound on the user-defined metadata of one object (`storage.s3.max-metadata-bytes`)
 * @param listPageSize
 *   keys per list call (`storage.s3.list-page-size`)
 */
final case class S3ClientConfig(maxMetadataBytes: Int, listPageSize: Int)

/**
 * SDK client settings (`storage.aws.*`). The Region is core `aws.region`.
 *
 * Phase 11 (work order 23, ruling 10a, B02b-10): every timeout has an upper bound, so a typo cannot
 * configure a storage call that hangs for days.
 *
 * @param endpointOverride
 *   OPTIONAL endpoint URI (`http://` or `https://`) for a local stand-in; no default
 * @param apiCallTimeoutMs
 *   whole-call bound of one storage SDK call, retries included, in `[1, min(ClientTimeoutMsLimit,
 *   OperationsConfig.workflowBoundMs)]`: a storage call on the request path never outlives the
 *   per-query workflow bound
 * @param apiCallAttemptTimeoutMs
 *   bound of one attempt, in `[1, apiCallTimeoutMs]`
 * @param connectionTimeoutMs
 *   TCP connect bound, in `[1, StorageRuntimeConfig.ClientTimeoutMsLimit]`
 * @param socketTimeoutMs
 *   socket read bound, in `[1, StorageRuntimeConfig.ClientTimeoutMsLimit]`
 */
final case class AwsClientConfig(
    endpointOverride: Option[String],
    apiCallTimeoutMs: Long,
    apiCallAttemptTimeoutMs: Long,
    connectionTimeoutMs: Long,
    socketTimeoutMs: Long
)

/**
 * The storage `Retrier` policy (`storage.retry.*`).
 *
 * @param maxDelayMs
 *   backoff cap, in `[baseDelayMs, StorageRuntimeConfig.RetryMaxDelayMsLimit]`
 * @param totalDeadlineMs
 *   deadline of one loader batch, all retries included, in `[1,
 *   StorageRuntimeConfig.RetryTotalDeadlineMsLimit]`. Loaders only; it is not on the request path,
 *   so it has an upper bound but no fit check against the request timeout.
 */
final case class StorageRetryConfig(
    maxAttempts: Int,
    baseDelayMs: Long,
    maxDelayMs: Long,
    totalDeadlineMs: Long
)

object StorageRuntimeConfig:
  /** S3 user-defined metadata: at most 2 KB per object. */
  val MaxMetadataBytesLimit: Int = 2048

  /** S3 list calls return at most 1,000 keys per page. */
  val ListPageSizeLimit: Int = 1000

  /** Same contract limit as the storage `RetrySettings.MaxAttemptsLimit`. */
  val RetryMaxAttemptsLimit: Int = 20

  /**
   * Phase 11 (ruling 10a, B02b-10): upper bound of `storage.aws.api-call-timeout-ms`,
   * `connection-timeout-ms`, and `socket-timeout-ms`: 5 minutes.
   */
  val ClientTimeoutMsLimit: Long = 5L * 60L * 1000L

  /** Phase 11 (ruling 10a): upper bound of `storage.retry.max-delay-ms`: 1 minute. */
  val RetryMaxDelayMsLimit: Long = 60L * 1000L

  /** Phase 11 (ruling 10a): upper bound of `storage.retry.total-deadline-ms`: 1 hour. */
  val RetryTotalDeadlineMsLimit: Long = 60L * 60L * 1000L

/**
 * DynamoDB bounds beyond core `dynamodb.table-prefix` (`dynamodb.*`).
 *
 * @param indexPrefix
 *   `dynamodb.index-prefix` (Phase 15, G6): physical secondary index name = `indexPrefix + logical
 *   index name`. Default empty; the characters DynamoDB allows in names only (`A-Z a-z 0-9 _ - .`).
 */
final case class DynamoDbRuntimeConfig(
    batchWriteSize: Int,
    batchGetSize: Int,
    maxItemBytes: Long,
    maxRejectsPerTable: Int,
    querySessionTtlSeconds: Long,
    entityLinkCacheTtlSeconds: Long,
    indexPrefix: String
)

object DynamoDbRuntimeConfig:
  /** D1 limits: 25 items per `BatchWriteItem`, 100 per `BatchGetItem`, 400 KB per item. */
  val BatchWriteSizeLimit: Int = 25
  val BatchGetSizeLimit: Int   = 100
  val MaxItemBytesLimit: Long  = 400L * 1024L

  /** Contract sanity limit on item lifetimes: one year. */
  val TtlSecondsLimit: Long = 365L * 24L * 3600L

/**
 * Neptune bulk-loader settings (`neptune.loader.*`).
 *
 * @param iamRoleArn
 *   OPTIONAL IAM role ARN that Neptune assumes to read the export; no default. Runtime services
 *   need none; the bulk loader requires it (storage checks that at load time).
 * @param parallelism
 *   one of [[NeptuneLoaderConfig.ParallelismValues]]
 */
final case class NeptuneLoaderConfig(
    iamRoleArn: Option[String],
    failOnError: Boolean,
    parallelism: String,
    queueRequest: Boolean,
    maxQueuedJobs: Int,
    maxRejects: Int,
    statusPollIntervalMs: Long,
    maxStatusPolls: Int
)

object NeptuneLoaderConfig:
  /** Accepted values of `neptune.loader.parallelism` (N2). */
  val ParallelismValues: Vector[String] = Vector("LOW", "MEDIUM", "HIGH", "OVERSUBSCRIBE")

  /** N2 load queue: at most 64 queued jobs. */
  val MaxQueuedJobsLimit: Int = 64

  /** Contract sanity limit on status calls per job. */
  val MaxStatusPollsLimit: Int = 10000

/**
 * S3 Vectors bounds beyond core `s3-vectors.vector-bucket` and `s3-vectors.indexes`.
 *
 * @param distanceMetric
 *   one of [[S3VectorsRuntimeConfig.DistanceMetrics]]
 * @param minPutIntervalMs
 *   pacing between two `PutVectors` calls to one index; at least
 *   `ceil(putBatchSize * 1000 / VectorsWrittenPerSecond)` and at least 1
 */
final case class S3VectorsRuntimeConfig(
    dimension: Int,
    distanceMetric: String,
    putBatchSize: Int,
    maxRequestBytes: Long,
    getBatchSize: Int,
    minPutIntervalMs: Long,
    maxFilterableMetadataBytes: Int,
    maxInValues: Int,
    maxFilterConstraints: Int,
    maxRejects: Int,
    maxMetadataListValues: Int
)

object S3VectorsRuntimeConfig:
  /** Accepted values of `s3-vectors.distance-metric` (S5). */
  val DistanceMetrics: Vector[String] = Vector("cosine", "euclidean")

  /** S3 Vectors service limits (S1), used as inclusive upper bounds. */
  val MaxDimensionLimit: Int               = 4096
  val PutBatchSizeLimit: Int               = 500
  val MaxRequestBytesLimit: Long           = 20L * 1024L * 1024L
  val GetBatchSizeLimit: Int               = 100
  val VectorsWrittenPerSecond: Int         = 2500
  val MaxFilterableMetadataBytesLimit: Int = 2048
  val MaxFilterConstraintsLimit: Int       = 100
  val MaxMetadataListValuesLimit: Int      = 50

/**
 * The embedding model identity stored with every vector. Both keys are REQUIRED and have no
 * packaged default, like `models.embedding-model-id`.
 *
 * @param provider
 *   `models.embedding-provider`, a lower-case name such as the rag provider names
 * @param modelVersion
 *   `models.embedding-model-version`
 */
final case class EmbeddingModelConfig(provider: String, modelVersion: String)

/**
 * Bounds of the runtime reads (`retrieval.*` read keys).
 *
 * @param maxPathResults
 *   paths one shortest-path read returns, in `[1, retrieval.graph-limit]`
 * @param analyticsMaxQueryPages
 *   pages one run-scoped DynamoDB query may read before it fails
 * @param maxWindowsPerResearcher
 *   metric rows of one researcher read across windows
 * @param maxLookupsPerCall
 *   point reads one composed call may make, in `[2, MaxLookupsLimit]`
 * @param maxRankResults
 *   rows one ranking read returns, in `[1, MaxRankResultsLimit]`
 */
final case class RuntimeReadLimits(
    maxPathResults: Int,
    analyticsMaxQueryPages: Int,
    maxWindowsPerResearcher: Int,
    maxLookupsPerCall: Int,
    maxRankResults: Int
)

object RuntimeReadLimits:
  val MaxQueryPagesLimit: Int  = 1000
  val MaxWindowsLimit: Int     = 1000
  val MaxLookupsLimit: Int     = 1000
  val MaxRankResultsLimit: Int = 100

/** Which service one process serves (`services.role`). `All` serves every service. */
enum ServiceRole(val wire: String):
  case Query    extends ServiceRole("query")
  case Jobs     extends ServiceRole("jobs")
  case Evidence extends ServiceRole("evidence")
  case Graph    extends ServiceRole("graph")
  case Explain  extends ServiceRole("explain")
  case All      extends ServiceRole("all")

object ServiceRole:
  /** Accepted values of `services.role`, in documentation order. */
  val WireValues: Vector[String] = values.toVector.map(_.wire)

  def fromWire(s: String): Either[String, ServiceRole] =
    values.find(_.wire == s).toRight(s"must be one of ${WireValues.mkString(", ")}, was '$s'")

/**
 * The services HTTP runtime (`services.*`). The synchronous request deadline and the downstream
 * call timeout are core `operations.synchronous-deadline-ms` and
 * `operations.downstream-timeout-ms`; they are not repeated here.
 */
final case class ServicesConfig(
    role: ServiceRole,
    http: HttpConfig,
    auth: AuthConfig,
    query: QueryServiceConfig,
    graph: GraphServiceConfig,
    resilience: ResilienceConfig,
    metrics: MetricsConfig
)

object ServicesConfig:
  /**
   * Contract sanity limits (inclusive), so a typo fails loading instead of configuring an unbounded
   * server. They are validation limits, not operating values.
   */
  val MaxBodyBytesLimit: Long      = 10L * 1024L * 1024L
  val WorkerThreadsLimit: Int      = 256
  val MaxQuestionCharsLimit: Int   = 100000
  val AsyncQueueCapacityLimit: Int = 10000
  val AsyncWorkersLimit: Int       = 64
  val TtlSecondsLimit: Long        = 7L * 24L * 3600L
  val SecretCacheTtlMsLimit: Long  = 24L * 3600L * 1000L
  val RetryMaxAttemptsLimit: Int   = 10
  val FailureThresholdLimit: Int   = 1000
  val CircuitOpenMsLimit: Long     = 3600L * 1000L
  val HalfOpenCallsLimit: Int      = 100

  /** Phase 11 (ruling 10b, R5-7): hard ceiling of `services.query.max-records`. */
  val MaxRecordsLimit: Int = 1000

  /** UTF-8 bytes per code point, worst case: a body must hold the longest question. */
  val MaxUtf8BytesPerChar: Int = 4

/**
 * `services.http.*`.
 *
 * @param readTimeoutMs
 *   Phase 11 (ruling 10c, C02-3, B16a-4), `services.http.read-timeout-ms`: the longest time the
 *   server waits for the next bytes of a request (headers or body) on one connection before it
 *   closes the connection. It bounds a connection that sits reading a request body, including an
 *   unterminated chunked upload. In `[1, operations.synchronous-deadline-ms]`.
 */
final case class HttpConfig(
    bindHost: String,
    port: Int,
    maxBodyBytes: Long,
    workerThreads: Int,
    readTimeoutMs: Long
)

/**
 * `services.auth.*`. No field holds the API key.
 *
 * @param headerName
 *   request header that carries the API key
 * @param apiKeyEnv
 *   the NAME of the environment variable that holds the key locally, never the key
 * @param apiKeySecretArn
 *   OPTIONAL Secrets Manager ARN; when set, the services read the key from Secrets Manager
 * @param secretCacheTtlMs
 *   how long a key read from Secrets Manager is cached
 */
final case class AuthConfig(
    headerName: String,
    apiKeyEnv: String,
    apiKeySecretArn: Option[String],
    secretCacheTtlMs: Long
)

/**
 * `services.query.*`.
 *
 * @param maxRecords
 *   Phase 11 (ruling 10b, R5-7), `services.query.max-records`: the capacity, in records, of each
 *   in-memory service store (jobs, query records, idempotency entries), so memory stays bounded
 *   between TTL evictions. Default 100, in `[1, ServicesConfig.MaxRecordsLimit]` (1000).
 */
final case class QueryServiceConfig(
    maxQuestionChars: Int,
    asyncQueueCapacity: Int,
    asyncWorkers: Int,
    jobTtlSeconds: Long,
    idempotencyTtlSeconds: Long,
    maxRecords: Int
)

/**
 * `services.graph.*`.
 *
 * @param maxDepth
 *   path depth bound, in `[1, retrieval.max-path-depth]`
 * @param maxPageSize
 *   in `[default-page-size, retrieval.graph-limit]`
 * @param timeoutMs
 *   graph route timeout, in `[1, operations.synchronous-deadline-ms]`
 * @param allowedEdgeTypes
 *   non-empty, distinct subset of core [[EdgeType]]
 */
final case class GraphServiceConfig(
    maxDepth: Int,
    defaultPageSize: Int,
    maxPageSize: Int,
    timeoutMs: Long,
    allowedEdgeTypes: Vector[EdgeType]
)

/** `services.resilience.*`: bounded retries with backoff, and a circuit breaker. */
final case class ResilienceConfig(
    retryMaxAttempts: Int,
    retryBaseDelayMs: Long,
    retryMaxDelayMs: Long,
    circuitBreakerFailureThreshold: Int,
    circuitBreakerOpenMs: Long,
    circuitBreakerHalfOpenCalls: Int
)

/** `services.metrics.*`. */
final case class MetricsConfig(enabled: Boolean)
