package scholarchain.storage

import scholarchain.core.config.{ScholarChainConfig, VectorIndexes}

/**
 * Neptune bulk-loader `parallelism` (N2). openCypher loads can fail with `LOAD_DATA_DEADLOCK`,
 * which a lower value fixes (N2), so the value is configured, never hardcoded.
 */
enum LoadParallelism(val wire: String):
  case Low           extends LoadParallelism("LOW")
  case Medium        extends LoadParallelism("MEDIUM")
  case High          extends LoadParallelism("HIGH")
  case Oversubscribe extends LoadParallelism("OVERSUBSCRIBE")

object LoadParallelism:
  def fromWire(s: String): Either[String, LoadParallelism] =
    values
      .find(_.wire == s)
      .toRight(s"parallelism must be one of ${values.map(_.wire).mkString(", ")}, was '$s'")

/** Vector index distance metric (S5). */
enum DistanceMetric(val wire: String):
  case Cosine    extends DistanceMetric("cosine")
  case Euclidean extends DistanceMetric("euclidean")

object DistanceMetric:
  def fromWire(s: String): Either[String, DistanceMetric] =
    values.find(_.wire == s).toRight(s"distance metric must be cosine or euclidean (S5), was '$s'")

/**
 * Neptune settings. Endpoint, port, and query timeout come from core `neptune`; Region from core
 * `aws.region`; graph bounds from core `retrieval`; everything else from the keys in
 * [[GraphVectorSettings.MissingCoreKeys]].
 *
 * @param loaderRoleArn
 *   `iamRoleArn` of the bulk-load request: the role Neptune assumes to read the export (N2)
 * @param failOnError
 *   `failOnError` of the request (N2 default `"TRUE"`)
 * @param queueRequest
 *   `queueRequest` (N2); must be true when an edge load depends on node loads of the same manifest
 * @param maxQueuedJobs
 *   bound on the jobs one manifest submits, at most 64 (N2 load queue)
 * @param maxRejects
 *   validation stops collecting after this many rejects; any reject refuses the whole load
 * @param statusPollIntervalMillis
 *   wait between `GetLoaderJobStatus` calls of one job
 * @param maxStatusPolls
 *   status calls per job before the load is reported as not finished
 * @param graphLimit
 *   upper bound on the rows of one runtime query (core `retrieval.graph-limit`)
 * @param maxPathDepth
 *   upper bound on path query depth (core `retrieval.max-path-depth`)
 */
final case class NeptuneSettings(
    endpoint: String,
    port: Int,
    queryTimeoutMillis: Int,
    region: String,
    loaderRoleArn: String,
    failOnError: Boolean,
    parallelism: LoadParallelism,
    queueRequest: Boolean,
    maxQueuedJobs: Int,
    maxRejects: Int,
    statusPollIntervalMillis: Long,
    maxStatusPolls: Int,
    graphLimit: Int,
    maxPathDepth: Int
)

/**
 * S3 Vectors settings. Bucket and index names come from core `s3-vectors`; the embedding model ID
 * from core `models.embedding-model-id`; vector search bound from core `retrieval.vector-limit`;
 * the rest from [[GraphVectorSettings.MissingCoreKeys]].
 *
 * @param dimension
 *   vector dimension of every index, in `[1, 4096]` (S1); immutable after creation (S6)
 * @param putBatchSize
 *   vectors per `PutVectors`, in `[1, 500]` (S1, S3)
 * @param maxRequestBytes
 *   estimated request bound, at most 20 MiB (S1)
 * @param getBatchSize
 *   keys per `GetVectors`, in `[1, 100]` (S1)
 * @param minPutIntervalMillis
 *   pacing: at least this long between two `PutVectors` calls to one index, so that one loader
 *   stays within 1,000 requests and 2,500 vectors per second per index (S1). Validated against the
 *   batch size.
 * @param maxFilterableMetadataBytes
 *   bound on the encoded filterable metadata of one vector, at most 2 KB (S1)
 * @param maxInValues
 *   bound on the values of one `$in` or `$or` list in a compiled filter
 * @param maxFilterConstraints
 *   bound on the constraints of one filter, at most 100 (S1, S2)
 * @param maxTopK
 *   upper bound on `topK` (core `retrieval.vector-limit`), at most 100, the S1 results-per-page
 *   limit, so one call returns every requested result
 * @param maxRejects
 *   an index load fails once it has more rejects than this
 * @param embeddingModelVersion
 *   version of the embedding model; with `embeddingModelId` it is stored on every vector
 * @param embeddingProvider
 *   the embedding provider (for example `voyage`; Phase 8), part of the cache key and the metadata
 * @param maxMetadataListValues
 *   bound on the values of one list in the filterable metadata (`subjectIds`, `researcherIds`,
 *   `topicIds`, `institutionIds`); a vector with a longer list is rejected, never truncated. Must
 *   be at least the Spark `summaries.list-limit`, which bounds the evidence lists the lists come
 *   from. Keeps the worst-case filterable metadata under S1's 2 KB.
 */
final case class S3VectorsSettings(
    vectorBucket: String,
    indexes: VectorIndexes,
    dimension: Int,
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
    embeddingModelId: String,
    embeddingModelVersion: String,
    embeddingProvider: String,
    maxMetadataListValues: Int
):
  /** The embedding model every vector of these indexes comes from (output dimension = index). */
  def embeddingModel: EmbeddingModel =
    EmbeddingModel(embeddingProvider, embeddingModelId, embeddingModelVersion, dimension)

/**
 * The work order 05 keys that core `ScholarChainConfig` does not have yet (see
 * [[GraphVectorSettings.MissingCoreKeys]]).
 */
final case class GraphVectorExtraKeys(
    neptuneLoaderRoleArn: String,
    neptuneFailOnError: Boolean,
    neptuneParallelism: LoadParallelism,
    neptuneQueueRequest: Boolean,
    neptuneMaxQueuedJobs: Int,
    neptuneMaxRejects: Int,
    neptuneStatusPollIntervalMillis: Long,
    neptuneMaxStatusPolls: Int,
    vectorDimension: Int,
    vectorDistanceMetric: DistanceMetric,
    vectorPutBatchSize: Int,
    vectorMaxRequestBytes: Long,
    vectorGetBatchSize: Int,
    vectorMinPutIntervalMillis: Long,
    vectorMaxFilterableMetadataBytes: Int,
    vectorMaxInValues: Int,
    vectorMaxFilterConstraints: Int,
    vectorMaxRejects: Int,
    embeddingModelVersion: String,
    embeddingProvider: String,
    vectorMaxMetadataListValues: Int
)

object GraphVectorSettings:

  /**
   * Proposed core keys for every [[GraphVectorExtraKeys]] field, in field order (domain-engineer).
   */
  val MissingCoreKeys: Vector[(String, String)] = Vector(
    "neptuneLoaderRoleArn"             -> "neptune.loader.iam-role-arn",
    "neptuneFailOnError"               -> "neptune.loader.fail-on-error",
    "neptuneParallelism"               -> "neptune.loader.parallelism",
    "neptuneQueueRequest"              -> "neptune.loader.queue-request",
    "neptuneMaxQueuedJobs"             -> "neptune.loader.max-queued-jobs",
    "neptuneMaxRejects"                -> "neptune.loader.max-rejects",
    "neptuneStatusPollIntervalMillis"  -> "neptune.loader.status-poll-interval-ms",
    "neptuneMaxStatusPolls"            -> "neptune.loader.max-status-polls",
    "vectorDimension"                  -> "s3-vectors.dimension",
    "vectorDistanceMetric"             -> "s3-vectors.distance-metric",
    "vectorPutBatchSize"               -> "s3-vectors.put-batch-size",
    "vectorMaxRequestBytes"            -> "s3-vectors.max-request-bytes",
    "vectorGetBatchSize"               -> "s3-vectors.get-batch-size",
    "vectorMinPutIntervalMillis"       -> "s3-vectors.min-put-interval-ms",
    "vectorMaxFilterableMetadataBytes" -> "s3-vectors.max-filterable-metadata-bytes",
    "vectorMaxInValues"                -> "s3-vectors.max-in-values",
    "vectorMaxFilterConstraints"       -> "s3-vectors.max-filter-constraints",
    "vectorMaxRejects"                 -> "s3-vectors.max-rejects",
    "embeddingModelVersion"            -> "models.embedding-model-version",
    "embeddingProvider"                -> "models.embedding-provider",
    "vectorMaxMetadataListValues"      -> "s3-vectors.max-metadata-list-values"
  )

  /** Contract sanity bound on the runtime graph limit, so a typo cannot configure a huge result. */
  val MaxGraphLimit: Int = 10000

  /**
   * Contract sanity bound on path depth (variable-length patterns grow exponentially with depth).
   */
  val MaxPathDepthLimit: Int = 10

  def neptune(
      core: ScholarChainConfig,
      extra: GraphVectorExtraKeys
  ): Either[Vector[String], NeptuneSettings] =
    val s = NeptuneSettings(
      endpoint = core.neptune.endpoint,
      port = core.neptune.port,
      queryTimeoutMillis = core.neptune.queryTimeoutMs,
      region = core.aws.region,
      loaderRoleArn = extra.neptuneLoaderRoleArn,
      failOnError = extra.neptuneFailOnError,
      parallelism = extra.neptuneParallelism,
      queueRequest = extra.neptuneQueueRequest,
      maxQueuedJobs = extra.neptuneMaxQueuedJobs,
      maxRejects = extra.neptuneMaxRejects,
      statusPollIntervalMillis = extra.neptuneStatusPollIntervalMillis,
      maxStatusPolls = extra.neptuneMaxStatusPolls,
      graphLimit = core.retrieval.graphLimit,
      maxPathDepth = core.retrieval.maxPathDepth
    )
    val errs = neptuneErrors(s)
    if errs.isEmpty then Right(s) else Left(errs)

  def s3Vectors(
      core: ScholarChainConfig,
      extra: GraphVectorExtraKeys
  ): Either[Vector[String], S3VectorsSettings] =
    val s = S3VectorsSettings(
      vectorBucket = core.s3Vectors.vectorBucket,
      indexes = core.s3Vectors.indexes,
      dimension = extra.vectorDimension,
      distanceMetric = extra.vectorDistanceMetric,
      putBatchSize = extra.vectorPutBatchSize,
      maxRequestBytes = extra.vectorMaxRequestBytes,
      getBatchSize = extra.vectorGetBatchSize,
      minPutIntervalMillis = extra.vectorMinPutIntervalMillis,
      maxFilterableMetadataBytes = extra.vectorMaxFilterableMetadataBytes,
      maxInValues = extra.vectorMaxInValues,
      maxFilterConstraints = extra.vectorMaxFilterConstraints,
      maxTopK = core.retrieval.vectorLimit,
      maxRejects = extra.vectorMaxRejects,
      embeddingModelId = core.models.embeddingModelId,
      embeddingModelVersion = extra.embeddingModelVersion,
      embeddingProvider = extra.embeddingProvider,
      maxMetadataListValues = extra.vectorMaxMetadataListValues
    )
    val errs = s3VectorsErrors(s)
    if errs.isEmpty then Right(s) else Left(errs)

  private def blank(s: String): Boolean = s == null || s.trim.isEmpty

  def neptuneErrors(s: NeptuneSettings): Vector[String] =
    Vector(
      Option.when(blank(s.endpoint))("neptune.endpoint must not be blank"),
      Option.when(s.endpoint != null && (s.endpoint.contains("/") || s.endpoint.contains(":")))(
        "neptune.endpoint is a host name, without scheme, port, or path"
      ),
      Option.when(s.port < 1 || s.port > 65535)("neptune.port must be in [1, 65535]"),
      Option.when(s.queryTimeoutMillis < 1)("neptune.query-timeout-ms must be >= 1"),
      Option.when(blank(s.region))("aws.region must not be blank"),
      Option.when(blank(s.loaderRoleArn) || !s.loaderRoleArn.startsWith("arn:"))(
        "neptune.loader.iam-role-arn must be an IAM role ARN"
      ),
      Option.when(s.maxQueuedJobs < 1 || s.maxQueuedJobs > ServiceLimits.NeptuneMaxQueuedLoads)(
        s"neptune.loader.max-queued-jobs must be in [1, ${ServiceLimits.NeptuneMaxQueuedLoads}] (N2)"
      ),
      Option.when(s.maxRejects < 1)("neptune.loader.max-rejects must be >= 1"),
      Option.when(s.statusPollIntervalMillis < 0)(
        "neptune.loader.status-poll-interval-ms must be >= 0"
      ),
      Option.when(s.maxStatusPolls < 1)("neptune.loader.max-status-polls must be >= 1"),
      Option.when(s.graphLimit < 1 || s.graphLimit > MaxGraphLimit)(
        s"retrieval.graph-limit must be in [1, $MaxGraphLimit]"
      ),
      Option.when(s.maxPathDepth < 1 || s.maxPathDepth > MaxPathDepthLimit)(
        s"retrieval.max-path-depth must be in [1, $MaxPathDepthLimit]"
      )
    ).flatten

  def s3VectorsErrors(s: S3VectorsSettings): Vector[String] =
    import ServiceLimits.*
    val pacingFloor = math.ceil(s.putBatchSize.toDouble * 1000.0 / VectorsWrittenPerSecond).toLong
    VectorIndexSpecs.bucketNameErrors(s.vectorBucket) ++ Vector(
      Option.when(s.dimension < 1 || s.dimension > VectorMaxDimension)(
        s"s3-vectors.dimension must be in [1, $VectorMaxDimension] (S1)"
      ),
      Option.when(s.putBatchSize < 1 || s.putBatchSize > VectorPutMaxVectors)(
        s"s3-vectors.put-batch-size must be in [1, $VectorPutMaxVectors] (S1)"
      ),
      Option.when(s.maxRequestBytes < 1 || s.maxRequestBytes > VectorMaxRequestBytes)(
        s"s3-vectors.max-request-bytes must be in [1, $VectorMaxRequestBytes] (S1)"
      ),
      Option.when(s.getBatchSize < 1 || s.getBatchSize > VectorGetMaxVectors)(
        s"s3-vectors.get-batch-size must be in [1, $VectorGetMaxVectors] (S1)"
      ),
      Option.when(s.minPutIntervalMillis < math.max(1L, pacingFloor))(
        s"s3-vectors.min-put-interval-ms must be >= ${math.max(1L, pacingFloor)} for batches of " +
          s"${s.putBatchSize} (S1: at most $VectorsWrittenPerSecond vectors and " +
          s"$VectorWriteRequestsPerSecond requests per second per index)"
      ),
      Option.when(
        s.maxFilterableMetadataBytes < 1 ||
          s.maxFilterableMetadataBytes > VectorMaxFilterableMetadataBytes
      )(
        s"s3-vectors.max-filterable-metadata-bytes must be in [1, $VectorMaxFilterableMetadataBytes] (S1)"
      ),
      Option.when(s.maxInValues < 1 || s.maxInValues > VectorMaxFilterConstraints)(
        s"s3-vectors.max-in-values must be in [1, $VectorMaxFilterConstraints]"
      ),
      Option.when(
        s.maxFilterConstraints < 1 || s.maxFilterConstraints > VectorMaxFilterConstraints
      )(
        s"s3-vectors.max-filter-constraints must be in [1, $VectorMaxFilterConstraints] (S1, S2)"
      ),
      Option.when(s.maxTopK < 1 || s.maxTopK > VectorQueryResultsPerPage)(
        s"retrieval.vector-limit must be in [1, $VectorQueryResultsPerPage] (S1 results per page)"
      ),
      Option.when(s.maxRejects < 0)("s3-vectors.max-rejects must be >= 0"),
      Option.when(blank(s.embeddingModelId))("models.embedding-model-id must not be blank"),
      Option.when(blank(s.embeddingModelVersion))(
        "models.embedding-model-version must not be blank"
      ),
      Option.when(s.maxMetadataListValues < 1 || s.maxMetadataListValues > VectorMaxMetadataKeys)(
        s"s3-vectors.max-metadata-list-values must be in [1, $VectorMaxMetadataKeys]"
      )
    ).flatten ++ EmbeddingModel.errors(s.embeddingModel, "models.embedding") ++
      VectorIndexSpecs.indexNameErrors(s.indexes)
