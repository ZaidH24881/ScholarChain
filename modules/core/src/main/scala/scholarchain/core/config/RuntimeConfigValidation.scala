package scholarchain.core.config

/**
 * Range, format, and ordering rules for the Phase 10 keys (`ConfigLoader.loadRuntime`). The core
 * part of [[ScholarChainRuntimeConfig]] is validated by [[ConfigValidation.errors]] first; the
 * rules here may refer to it (for example `services.graph.max-page-size <= retrieval.graph-limit`).
 *
 * Every message names the key and the accepted range. Secret ARNs and environment-variable names
 * are never echoed, in case a secret value was pasted in their place.
 */
object RuntimeConfigValidation:
  private val Prefix       = "^([^/\\s][^\\s]*/)?$".r
  private val EndpointUri  = "^https?://\\S+$".r
  private val RoleArn      = "^arn:aws[a-z-]*:iam::[0-9]{12}:role/\\S+$".r
  private val Provider     = "^[a-z][a-z0-9-]*$".r
  private val HeaderToken  = "^[A-Za-z0-9-]+$".r
  private val DynamoDbName = "^[A-Za-z0-9_.-]*$".r

  def errors(c: ScholarChainRuntimeConfig): Vector[ConfigError] =
    val b                                                      = Vector.newBuilder[ConfigError]
    def req(cond: Boolean, path: String, msg: => String): Unit =
      if !cond then b += ConfigError(path, msg)
    def within(n: Long, min: Long, max: Long, path: String): Unit =
      req(n >= min && n <= max, path, s"'$path' must be in [$min, $max], was $n")
    def atLeast(n: Long, min: Long, path: String): Unit =
      req(n >= min, path, s"'$path' must be >= $min, was $n")
    def bucket(v: String, path: String): Unit =
      req(
        ConfigValidation.Bucket.matches(v),
        path,
        s"'$path' must be a valid S3 bucket name, was '$v'"
      )
    def prefix(v: String, path: String): Unit =
      req(
        Prefix.matches(v),
        path,
        s"'$path' must be empty or end with '/', not start with '/', and contain no spaces, was '$v'"
      )

    val core = c.core

    // storage
    val st = c.storage
    prefix(st.semanticContextPrefix, "storage.semantic-context-prefix")
    bucket(st.reportsBucket, "storage.reports-bucket")
    prefix(st.reportsPrefix, "storage.reports-prefix")
    bucket(st.logsBucket, "storage.logs-bucket")
    prefix(st.logsPrefix, "storage.logs-prefix")
    within(
      st.s3.maxMetadataBytes,
      1,
      StorageRuntimeConfig.MaxMetadataBytesLimit,
      "storage.s3.max-metadata-bytes"
    )
    within(
      st.s3.listPageSize,
      1,
      StorageRuntimeConfig.ListPageSizeLimit,
      "storage.s3.list-page-size"
    )
    st.aws.endpointOverride.foreach(e =>
      req(
        EndpointUri.matches(e),
        "storage.aws.endpoint-override",
        s"'storage.aws.endpoint-override' must be an http:// or https:// URI without spaces, was '$e'"
      )
    )
    // Phase 11 (ruling 10a, B02b-10): every storage timeout has an upper bound, and the whole-call
    // bound fits inside the per-query workflow bound (rulings-interpretation-01.md, I-1).
    import StorageRuntimeConfig.{
      ClientTimeoutMsLimit,
      RetryMaxDelayMsLimit,
      RetryTotalDeadlineMsLimit
    }
    val workflowBound = core.operations.workflowBoundMs
    val callMax       = math.min(ClientTimeoutMsLimit, workflowBound)
    req(
      st.aws.apiCallTimeoutMs >= 1 && st.aws.apiCallTimeoutMs <= callMax,
      "storage.aws.api-call-timeout-ms",
      s"'storage.aws.api-call-timeout-ms' must be in [1, $callMax] (at most $ClientTimeoutMsLimit, " +
        "and at most the per-query workflow bound operations.synchronous-deadline-ms x " +
        s"(operations.max-workflow-retries + 1) = $workflowBound), was ${st.aws.apiCallTimeoutMs}"
    )
    within(
      st.aws.apiCallAttemptTimeoutMs,
      1,
      math.max(1L, st.aws.apiCallTimeoutMs),
      "storage.aws.api-call-attempt-timeout-ms"
    )
    within(st.aws.connectionTimeoutMs, 1, ClientTimeoutMsLimit, "storage.aws.connection-timeout-ms")
    within(st.aws.socketTimeoutMs, 1, ClientTimeoutMsLimit, "storage.aws.socket-timeout-ms")
    within(
      st.retry.maxAttempts,
      1,
      StorageRuntimeConfig.RetryMaxAttemptsLimit,
      "storage.retry.max-attempts"
    )
    atLeast(st.retry.baseDelayMs, 0, "storage.retry.base-delay-ms")
    req(
      st.retry.maxDelayMs >= st.retry.baseDelayMs && st.retry.maxDelayMs <= RetryMaxDelayMsLimit,
      "storage.retry.max-delay-ms",
      s"'storage.retry.max-delay-ms' must be >= storage.retry.base-delay-ms " +
        s"(${st.retry.baseDelayMs}) and <= $RetryMaxDelayMsLimit, was ${st.retry.maxDelayMs}"
    )
    within(
      st.retry.totalDeadlineMs,
      1,
      RetryTotalDeadlineMsLimit,
      "storage.retry.total-deadline-ms"
    )

    // dynamodb
    val d = c.dynamoDb
    within(
      d.batchWriteSize,
      1,
      DynamoDbRuntimeConfig.BatchWriteSizeLimit,
      "dynamodb.batch-write-size"
    )
    within(d.batchGetSize, 1, DynamoDbRuntimeConfig.BatchGetSizeLimit, "dynamodb.batch-get-size")
    within(d.maxItemBytes, 1, DynamoDbRuntimeConfig.MaxItemBytesLimit, "dynamodb.max-item-bytes")
    atLeast(d.maxRejectsPerTable, 0, "dynamodb.max-rejects-per-table")
    within(
      d.querySessionTtlSeconds,
      1,
      DynamoDbRuntimeConfig.TtlSecondsLimit,
      "dynamodb.query-session-ttl-seconds"
    )
    within(
      d.entityLinkCacheTtlSeconds,
      1,
      DynamoDbRuntimeConfig.TtlSecondsLimit,
      "dynamodb.entity-link-cache-ttl-seconds"
    )
    // Phase 15 work order 06 (G6): the storage rule for table names; empty is allowed.
    req(
      DynamoDbName.matches(d.indexPrefix),
      "dynamodb.index-prefix",
      "'dynamodb.index-prefix' may hold only A-Z a-z 0-9 _ - . (or be empty), was " +
        s"'${d.indexPrefix}'"
    )

    // neptune.loader
    val l = c.neptuneLoader
    l.iamRoleArn.foreach(a =>
      req(
        RoleArn.matches(a),
        "neptune.loader.iam-role-arn",
        "'neptune.loader.iam-role-arn' must be an IAM role ARN " +
          "(arn:aws:iam::<account>:role/<name>); the value is not shown"
      )
    )
    req(
      NeptuneLoaderConfig.ParallelismValues.contains(l.parallelism),
      "neptune.loader.parallelism",
      s"'neptune.loader.parallelism' must be one of " +
        s"${NeptuneLoaderConfig.ParallelismValues.mkString(", ")}, was '${l.parallelism}'"
    )
    within(
      l.maxQueuedJobs,
      1,
      NeptuneLoaderConfig.MaxQueuedJobsLimit,
      "neptune.loader.max-queued-jobs"
    )
    atLeast(l.maxRejects, 1, "neptune.loader.max-rejects")
    atLeast(l.statusPollIntervalMs, 0, "neptune.loader.status-poll-interval-ms")
    within(
      l.maxStatusPolls,
      1,
      NeptuneLoaderConfig.MaxStatusPollsLimit,
      "neptune.loader.max-status-polls"
    )

    // s3-vectors
    val v = c.s3Vectors
    import S3VectorsRuntimeConfig.*
    within(v.dimension, 1, MaxDimensionLimit, "s3-vectors.dimension")
    req(
      DistanceMetrics.contains(v.distanceMetric),
      "s3-vectors.distance-metric",
      s"'s3-vectors.distance-metric' must be one of ${DistanceMetrics.mkString(", ")}, " +
        s"was '${v.distanceMetric}'"
    )
    within(v.putBatchSize, 1, PutBatchSizeLimit, "s3-vectors.put-batch-size")
    within(v.maxRequestBytes, 1, MaxRequestBytesLimit, "s3-vectors.max-request-bytes")
    within(v.getBatchSize, 1, GetBatchSizeLimit, "s3-vectors.get-batch-size")
    val pacingFloor =
      math.max(1L, math.ceil(v.putBatchSize.toDouble * 1000.0 / VectorsWrittenPerSecond).toLong)
    req(
      v.minPutIntervalMs >= pacingFloor,
      "s3-vectors.min-put-interval-ms",
      s"'s3-vectors.min-put-interval-ms' must be >= $pacingFloor for batches of " +
        s"${v.putBatchSize} (at most $VectorsWrittenPerSecond vectors per second per index), " +
        s"was ${v.minPutIntervalMs}"
    )
    within(
      v.maxFilterableMetadataBytes,
      1,
      MaxFilterableMetadataBytesLimit,
      "s3-vectors.max-filterable-metadata-bytes"
    )
    within(v.maxInValues, 1, MaxFilterConstraintsLimit, "s3-vectors.max-in-values")
    within(
      v.maxFilterConstraints,
      1,
      MaxFilterConstraintsLimit,
      "s3-vectors.max-filter-constraints"
    )
    atLeast(v.maxRejects, 0, "s3-vectors.max-rejects")
    within(
      v.maxMetadataListValues,
      1,
      MaxMetadataListValuesLimit,
      "s3-vectors.max-metadata-list-values"
    )

    // models
    req(
      Provider.matches(c.embedding.provider),
      "models.embedding-provider",
      s"'models.embedding-provider' must be lower-case [a-z0-9-], was '${c.embedding.provider}'"
    )
    req(
      ConfigValidation.NoSpace.matches(c.embedding.modelVersion),
      "models.embedding-model-version",
      s"'models.embedding-model-version' must have no spaces, was '${c.embedding.modelVersion}'"
    )

    // retrieval reads
    val rd = c.reads
    within(rd.maxPathResults, 1, core.retrieval.graphLimit, "retrieval.max-path-results")
    within(
      rd.analyticsMaxQueryPages,
      1,
      RuntimeReadLimits.MaxQueryPagesLimit,
      "retrieval.analytics-max-query-pages"
    )
    within(
      rd.maxWindowsPerResearcher,
      1,
      RuntimeReadLimits.MaxWindowsLimit,
      "retrieval.max-windows-per-researcher"
    )
    within(
      rd.maxLookupsPerCall,
      2,
      RuntimeReadLimits.MaxLookupsLimit,
      "retrieval.max-lookups-per-call"
    )
    within(
      rd.maxRankResults,
      1,
      RuntimeReadLimits.MaxRankResultsLimit,
      "retrieval.max-rank-results"
    )

    b ++= servicesErrors(c.services, core)
    b.result()

  /** Rules for the `services` section; cross-checks refer to core `retrieval` and `operations`. */
  def servicesErrors(s: ServicesConfig, core: ScholarChainConfig): Vector[ConfigError] =
    val b                                                      = Vector.newBuilder[ConfigError]
    def req(cond: Boolean, path: String, msg: => String): Unit =
      if !cond then b += ConfigError(path, msg)
    def within(n: Long, min: Long, max: Long, path: String): Unit =
      req(n >= min && n <= max, path, s"'$path' must be in [$min, $max], was $n")
    import ServicesConfig.*

    val h = s.http
    req(
      ConfigValidation.NoSpace.matches(h.bindHost),
      "services.http.bind-host",
      s"'services.http.bind-host' must be a host or address without spaces, was '${h.bindHost}'"
    )
    within(h.port, 1, 65535, "services.http.port")
    val minBody = s.query.maxQuestionChars.toLong * MaxUtf8BytesPerChar
    req(
      h.maxBodyBytes >= minBody && h.maxBodyBytes <= MaxBodyBytesLimit,
      "services.http.max-body-bytes",
      s"'services.http.max-body-bytes' must be in [$minBody, $MaxBodyBytesLimit] " +
        s"($MaxUtf8BytesPerChar x services.query.max-question-chars, so the longest question " +
        s"fits), was ${h.maxBodyBytes}"
    )
    within(h.workerThreads, 1, WorkerThreadsLimit, "services.http.worker-threads")
    // Phase 11 (ruling 10c): a connection may not sit reading a request longer than the request
    // deadline.
    req(
      h.readTimeoutMs >= 1 && h.readTimeoutMs <= core.operations.synchronousDeadlineMs,
      "services.http.read-timeout-ms",
      s"'services.http.read-timeout-ms' must be in [1, operations.synchronous-deadline-ms " +
        s"(${core.operations.synchronousDeadlineMs})], was ${h.readTimeoutMs}"
    )

    val a = s.auth
    req(
      HeaderToken.matches(a.headerName),
      "services.auth.header-name",
      s"'services.auth.header-name' must be an HTTP header name of [A-Za-z0-9-], " +
        s"was '${a.headerName}'"
    )
    // Neither value is echoed: a key pasted in place of the name or ARN must not reach logs.
    req(
      ConfigValidation.EnvVarName.matches(a.apiKeyEnv),
      "services.auth.api-key-env",
      "'services.auth.api-key-env' must be the name of an environment variable (upper-case " +
        "letters, digits, and '_', not starting with a digit), not a key value; the value is " +
        "not shown"
    )
    a.apiKeySecretArn.foreach(arn =>
      req(
        ConfigValidation.SecretArn.matches(arn),
        "services.auth.api-key-secret-arn",
        "'services.auth.api-key-secret-arn' must be a Secrets Manager secret ARN " +
          "(arn:aws:secretsmanager:<region>:<account>:secret:<name>): set environment variable " +
          "SCHOLARCHAIN_API_KEY_SECRET_ARN or leave it unset; the value is not shown"
      )
    )
    within(a.secretCacheTtlMs, 1, SecretCacheTtlMsLimit, "services.auth.secret-cache-ttl-ms")

    val q = s.query
    within(q.maxQuestionChars, 1, MaxQuestionCharsLimit, "services.query.max-question-chars")
    within(q.asyncQueueCapacity, 1, AsyncQueueCapacityLimit, "services.query.async-queue-capacity")
    val maxWorkers = math.min(AsyncWorkersLimit, core.operations.maxConcurrentLlmCalls)
    req(
      q.asyncWorkers >= 1 && q.asyncWorkers <= maxWorkers,
      "services.query.async-workers",
      s"'services.query.async-workers' must be in [1, $maxWorkers] (at most $AsyncWorkersLimit " +
        "and at most operations.max-concurrent-llm-calls " +
        s"${core.operations.maxConcurrentLlmCalls}), was ${q.asyncWorkers}"
    )
    within(q.jobTtlSeconds, 1, TtlSecondsLimit, "services.query.job-ttl-seconds")
    req(
      q.idempotencyTtlSeconds >= q.jobTtlSeconds && q.idempotencyTtlSeconds <= TtlSecondsLimit,
      "services.query.idempotency-ttl-seconds",
      s"'services.query.idempotency-ttl-seconds' must be in [services.query.job-ttl-seconds " +
        s"(${q.jobTtlSeconds}), $TtlSecondsLimit], so a replayed key still finds its job, was " +
        s"${q.idempotencyTtlSeconds}"
    )
    // Phase 11 (ruling 10b): a hard ceiling on the in-memory store capacity.
    within(q.maxRecords, 1, MaxRecordsLimit, "services.query.max-records")

    val g = s.graph
    val r = core.retrieval
    within(g.maxDepth, 1, r.maxPathDepth, "services.graph.max-depth")
    req(
      g.defaultPageSize >= 1 && g.defaultPageSize <= g.maxPageSize,
      "services.graph.default-page-size",
      s"'services.graph.default-page-size' must be in [1, services.graph.max-page-size " +
        s"(${g.maxPageSize})], was ${g.defaultPageSize}"
    )
    within(g.maxPageSize, 1, r.graphLimit, "services.graph.max-page-size")
    within(
      g.timeoutMs,
      1,
      core.operations.synchronousDeadlineMs,
      "services.graph.timeout-ms"
    )
    req(
      g.allowedEdgeTypes.nonEmpty,
      "services.graph.allowed-edge-types",
      "'services.graph.allowed-edge-types' must name at least one core EdgeType"
    )
    req(
      g.allowedEdgeTypes.distinct.size == g.allowedEdgeTypes.size,
      "services.graph.allowed-edge-types",
      "'services.graph.allowed-edge-types' must not repeat an edge type"
    )

    val rs = s.resilience
    within(rs.retryMaxAttempts, 1, RetryMaxAttemptsLimit, "services.resilience.retry-max-attempts")
    req(
      rs.retryBaseDelayMs >= 0,
      "services.resilience.retry-base-delay-ms",
      s"'services.resilience.retry-base-delay-ms' must be >= 0, was ${rs.retryBaseDelayMs}"
    )
    req(
      rs.retryMaxDelayMs >= rs.retryBaseDelayMs &&
        rs.retryMaxDelayMs <= core.operations.synchronousDeadlineMs,
      "services.resilience.retry-max-delay-ms",
      s"'services.resilience.retry-max-delay-ms' must be in [services.resilience." +
        s"retry-base-delay-ms (${rs.retryBaseDelayMs}), operations.synchronous-deadline-ms " +
        s"(${core.operations.synchronousDeadlineMs})], was ${rs.retryMaxDelayMs}"
    )
    within(
      rs.circuitBreakerFailureThreshold,
      1,
      FailureThresholdLimit,
      "services.resilience.circuit-breaker-failure-threshold"
    )
    within(
      rs.circuitBreakerOpenMs,
      1,
      CircuitOpenMsLimit,
      "services.resilience.circuit-breaker-open-ms"
    )
    within(
      rs.circuitBreakerHalfOpenCalls,
      1,
      HalfOpenCallsLimit,
      "services.resilience.circuit-breaker-half-open-calls"
    )
    b.result()

  /**
   * Phase 11 (ruling 10, `rulings-interpretation-01.md` I-1): the startup check that one storage
   * call plus one LLM call fit inside the per-query workflow bound,
   * `storage.aws.api-call-timeout-ms + llmRequestTimeoutMs <= operations.synchronous-deadline-ms x
   * (operations.max-workflow-retries + 1)`. Core does not load the LLM timeout (it is rag
   * configuration), so the services call this at startup with the loaded value and its key name;
   * `loadRuntime` does not run it. An error is reported on `llmKey` and names every value.
   *
   * @param llmRequestTimeoutMs
   *   the runtime LLM request timeout, in milliseconds
   * @param llmKey
   *   the configuration key of that timeout, for the message (for example
   *   `scholarchain-rag.runtime.llm.request-timeout-ms`)
   */
  def requestPathFitErrors(
      c: ScholarChainRuntimeConfig,
      llmRequestTimeoutMs: Long,
      llmKey: String
  ): Vector[ConfigError] =
    val storageMs = c.storage.aws.apiCallTimeoutMs
    val bound     = c.core.operations.workflowBoundMs
    val total     = BigInt(storageMs) + BigInt(llmRequestTimeoutMs)
    if llmRequestTimeoutMs >= 1 && total <= BigInt(bound) then Vector.empty
    else
      Vector(
        ConfigError(
          llmKey,
          s"'$llmKey' ($llmRequestTimeoutMs) must be >= 1, and storage.aws.api-call-timeout-ms " +
            s"($storageMs) + '$llmKey' must be <= the per-query workflow bound " +
            "operations.synchronous-deadline-ms x (operations.max-workflow-retries + 1) " +
            s"($bound), was $total"
        )
      )
