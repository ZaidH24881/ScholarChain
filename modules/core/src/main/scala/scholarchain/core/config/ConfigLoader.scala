package scholarchain.core.config

import com.typesafe.config.{
  Config,
  ConfigException,
  ConfigFactory,
  ConfigParseOptions,
  ConfigRenderOptions,
  ConfigResolveOptions,
  ConfigValueType
}
import java.io.File
import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal
import scholarchain.core.{EdgeType, YearWindow}

/**
 * Layers ScholarChain configuration. Precedence, highest first:
 *
 *   1. explicit environment variables listed in [[ConfigLoader.EnvBindings]];
 *   2. the optional external HOCON file whose path is in `SCHOLARCHAIN_CONFIG_FILE`;
 *   3. the packaged, versioned defaults `scholarchain-reference.conf` (`config-version = 1`).
 *
 * The environment is injected as a `Map[String, String]`; the loader never reads the process
 * environment or JVM system properties itself (HOCON substitutions resolve with `noSystem`), so
 * tests are hermetic. A blank environment value counts as unset. The literal placeholder
 * `CHANGE_ME` counts as missing for required keys; on an optional key that is present it is
 * rejected as an invalid placeholder value. Every integer key is read strictly: a value must be
 * written as a decimal integer literal (`1.5`, `1.0`, and `1e3` are rejected, never truncated), and
 * a whole number that does not fit the key's type is a range error. Decimal cost keys are read as
 * strictly: a plain decimal literal (`3`, `0.25`), never an exponent, sign prefix `+`, `NaN`, or
 * infinity. The loader never reads secret values: `entity-resolution.anthropic.api-key-env` holds
 * the name of an environment variable, and the loader never looks that variable up.
 */
object ConfigLoader:

  val DefaultsResource: String = "scholarchain-reference.conf"
  val ConfigFileEnv: String    = "SCHOLARCHAIN_CONFIG_FILE"
  val Placeholder: String      = "CHANGE_ME"

  /** Config versions this loader understands. A new version needs a loader change and a test. */
  val SupportedConfigVersions: Set[Int] = Set(1)

  /** Environment variable to HOCON path. Lists (graph windows) are configured by file only. */
  val EnvBindings: Vector[(String, String)] = Vector(
    "SCHOLARCHAIN_ENVIRONMENT"                     -> "application.environment",
    "SCHOLARCHAIN_AWS_REGION"                      -> "aws.region",
    "SCHOLARCHAIN_AWS_ACCOUNT_ID"                  -> "aws.account-id",
    "SCHOLARCHAIN_RAW_BUCKET"                      -> "storage.raw-bucket",
    "SCHOLARCHAIN_CURATED_BUCKET"                  -> "storage.curated-bucket",
    "SCHOLARCHAIN_GRAPH_BUCKET"                    -> "storage.graph-bucket",
    "SCHOLARCHAIN_RAG_BUCKET"                      -> "storage.rag-bucket",
    "SCHOLARCHAIN_RAW_PREFIX"                      -> "storage.raw-prefix",
    "SCHOLARCHAIN_CURATED_PREFIX"                  -> "storage.curated-prefix",
    "SCHOLARCHAIN_GRAPH_PREFIX"                    -> "storage.graph-prefix",
    "SCHOLARCHAIN_RAG_PREFIX"                      -> "storage.rag-prefix",
    "SCHOLARCHAIN_NEPTUNE_ENDPOINT"                -> "neptune.endpoint",
    "SCHOLARCHAIN_NEPTUNE_PORT"                    -> "neptune.port",
    "SCHOLARCHAIN_NEPTUNE_QUERY_TIMEOUT_MS"        -> "neptune.query-timeout-ms",
    "SCHOLARCHAIN_DYNAMODB_TABLE_PREFIX"           -> "dynamodb.table-prefix",
    "SCHOLARCHAIN_VECTOR_BUCKET"                   -> "s3-vectors.vector-bucket",
    "SCHOLARCHAIN_VECTOR_INDEX_RESEARCHERS"        -> "s3-vectors.indexes.researchers",
    "SCHOLARCHAIN_VECTOR_INDEX_COMMUNITIES"        -> "s3-vectors.indexes.communities",
    "SCHOLARCHAIN_VECTOR_INDEX_ABSTRACTS"          -> "s3-vectors.indexes.abstracts",
    "SCHOLARCHAIN_VECTOR_INDEX_PATHS"              -> "s3-vectors.indexes.paths",
    "SCHOLARCHAIN_VECTOR_INDEX_TOPIC_INSTITUTIONS" -> "s3-vectors.indexes.topic-institutions",
    "SCHOLARCHAIN_OPENSEARCH_ENABLED"              -> "opensearch.enabled",
    "SCHOLARCHAIN_OPENSEARCH_ENDPOINT"             -> "opensearch.endpoint",
    "SCHOLARCHAIN_EMBEDDING_MODEL_ID"              -> "models.embedding-model-id",
    "SCHOLARCHAIN_SYNTHESIS_MODEL_ID"              -> "models.synthesis-model-id",
    "SCHOLARCHAIN_VERIFICATION_MODEL_ID"           -> "models.verification-model-id",
    "SCHOLARCHAIN_EXTERNAL_API_KEY_SECRET_ARN"     -> "secrets.external-api-key-secret-arn",
    "SCHOLARCHAIN_ER_POLICY_VERSION"               -> "entity-resolution.policy-version",
    "SCHOLARCHAIN_ER_ACCEPT_THRESHOLD"             -> "entity-resolution.accept-threshold",
    "SCHOLARCHAIN_ER_REJECT_THRESHOLD"             -> "entity-resolution.reject-threshold",
    "SCHOLARCHAIN_ER_LLM_BAND_MIN"                 -> "entity-resolution.llm-band-min",
    "SCHOLARCHAIN_ER_LLM_BAND_MAX"                 -> "entity-resolution.llm-band-max",
    "SCHOLARCHAIN_ER_LLM_MAX_CALLS"                -> "entity-resolution.llm-max-calls",
    "SCHOLARCHAIN_ER_ADJUDICATION_MODEL_ID"        -> "entity-resolution.adjudication-model-id",
    "SCHOLARCHAIN_ER_ADJUDICATION_PROVIDER"        -> "entity-resolution.adjudication-provider",
    "SCHOLARCHAIN_ER_ANTHROPIC_API_KEY_ENV"        -> "entity-resolution.anthropic.api-key-env",
    "SCHOLARCHAIN_ER_BEDROCK_REGION"               -> "entity-resolution.bedrock.region",
    "SCHOLARCHAIN_ER_COST_INPUT_USD_PER_MTOK"      -> "entity-resolution.cost.input-usd-per-mtok",
    "SCHOLARCHAIN_ER_COST_OUTPUT_USD_PER_MTOK"     -> "entity-resolution.cost.output-usd-per-mtok",
    "SCHOLARCHAIN_ER_COST_MAX_RUN_USD"             -> "entity-resolution.cost.max-run-usd",
    "SCHOLARCHAIN_ER_COST_MAX_OUTPUT_TOKENS"       -> "entity-resolution.cost.max-output-tokens",
    "SCHOLARCHAIN_GRAPH_POLICY_VERSION"            -> "graph.policy-version",
    "SCHOLARCHAIN_GRAPH_DEFAULT_WINDOW"            -> "graph.default-window",
    "SCHOLARCHAIN_BRIDGE_ALGORITHM"                -> "graph.bridge.algorithm",
    "SCHOLARCHAIN_BRIDGE_SAMPLE_SIZE"              -> "graph.bridge.sample-size",
    "SCHOLARCHAIN_BRIDGE_RANDOM_SEED"              -> "graph.bridge.random-seed",
    "SCHOLARCHAIN_COMMUNITY_ALGORITHM"             -> "graph.community.algorithm",
    "SCHOLARCHAIN_COMMUNITY_MAX_ITERATIONS"        -> "graph.community.max-iterations",
    "SCHOLARCHAIN_GRAPH_LIMIT"                     -> "retrieval.graph-limit",
    "SCHOLARCHAIN_VECTOR_LIMIT"                    -> "retrieval.vector-limit",
    "SCHOLARCHAIN_MAX_PATH_DEPTH"                  -> "retrieval.max-path-depth",
    "SCHOLARCHAIN_CONTEXT_TOKEN_BUDGET"            -> "retrieval.context-token-budget",
    "SCHOLARCHAIN_FUSION_POLICY_VERSION"           -> "retrieval.fusion-policy-version",
    "SCHOLARCHAIN_SYNC_DEADLINE_MS"                -> "operations.synchronous-deadline-ms",
    "SCHOLARCHAIN_DOWNSTREAM_TIMEOUT_MS"           -> "operations.downstream-timeout-ms",
    "SCHOLARCHAIN_MAX_WORKFLOW_RETRIES"            -> "operations.max-workflow-retries",
    "SCHOLARCHAIN_MAX_CONCURRENT_LLM_CALLS"        -> "operations.max-concurrent-llm-calls",
    "SCHOLARCHAIN_HADOOP_POLICY_VERSION"           -> "hadoop.policy-version",
    "SCHOLARCHAIN_HADOOP_MAX_BLOCK_SIZE"           -> "hadoop.blocking.max-block-size",
    "SCHOLARCHAIN_HADOOP_OVERSIZE_BLOCK_POLICY"    -> "hadoop.blocking.oversize-policy",
    "SCHOLARCHAIN_HADOOP_OVERSIZE_TEAM_THRESHOLD"  -> "hadoop.teams.oversize-team-threshold",
    "SCHOLARCHAIN_HADOOP_DEFAULT_REDUCERS"         -> "hadoop.reducers.default",
    "SCHOLARCHAIN_HADOOP_INTERMEDIATE_CODEC"       -> "hadoop.intermediate-compression-codec",
    "SCHOLARCHAIN_HADOOP_REJECT_MAX_EXCERPT_CHARS" -> "hadoop.rejects.max-excerpt-chars",
    // Phase 10 (additive in config-version 1): read only by loadRuntime.
    "SCHOLARCHAIN_SEMANTIC_CONTEXT_PREFIX" -> "storage.semantic-context-prefix",
    "SCHOLARCHAIN_REPORTS_BUCKET"          -> "storage.reports-bucket",
    "SCHOLARCHAIN_REPORTS_PREFIX"          -> "storage.reports-prefix",
    "SCHOLARCHAIN_LOGS_BUCKET"             -> "storage.logs-bucket",
    "SCHOLARCHAIN_LOGS_PREFIX"             -> "storage.logs-prefix",
    "SCHOLARCHAIN_AWS_ENDPOINT_OVERRIDE"   -> "storage.aws.endpoint-override",
    "SCHOLARCHAIN_NEPTUNE_LOADER_ROLE_ARN" -> "neptune.loader.iam-role-arn",
    "SCHOLARCHAIN_VECTOR_DIMENSION"        -> "s3-vectors.dimension",
    "SCHOLARCHAIN_EMBEDDING_MODEL_VERSION" -> "models.embedding-model-version",
    "SCHOLARCHAIN_EMBEDDING_PROVIDER"      -> "models.embedding-provider",
    "SCHOLARCHAIN_MAX_PATH_RESULTS"        -> "retrieval.max-path-results",
    "SCHOLARCHAIN_SERVICE_ROLE"            -> "services.role",
    "SCHOLARCHAIN_HTTP_BIND_HOST"          -> "services.http.bind-host",
    "SCHOLARCHAIN_HTTP_PORT"               -> "services.http.port",
    "SCHOLARCHAIN_API_KEY_ENV"             -> "services.auth.api-key-env",
    "SCHOLARCHAIN_API_KEY_SECRET_ARN"      -> "services.auth.api-key-secret-arn",
    "SCHOLARCHAIN_METRICS_ENABLED"         -> "services.metrics.enabled",
    // Phase 14 work order 05 (additive in config-version 1): the serving section, read by
    // loadServing and validated by loadRuntime.
    "SCHOLARCHAIN_SERVING_BACKEND" -> "services.runtime.serving-backend",
    "SCHOLARCHAIN_DATA_ROOT"       -> "services.runtime.image-standin.data-root",
    "SCHOLARCHAIN_AUDIT_ROOT"      -> "services.runtime.image-standin.audit-root",
    "SCHOLARCHAIN_PROMPTS_DIR"     -> "services.runtime.prompts-dir",
    // Phase 14 repair round 1 (finding P14-1-7): bounds of the baked data tree.
    "SCHOLARCHAIN_DATA_MAX_FILES"       -> "services.runtime.image-standin.max-files",
    "SCHOLARCHAIN_DATA_MAX_TOTAL_BYTES" -> "services.runtime.image-standin.max-total-bytes",
    // Phase 15 work order 06 (additive in config-version 1). The two loader poll keys existed as
    // file-only keys; a loader task gets its settings from environment overrides.
    "SCHOLARCHAIN_REQUEST_RECORDS"                 -> "services.runtime.request-records",
    "SCHOLARCHAIN_SEMANTIC_QUERY_VECTORS"          -> "services.runtime.semantic-query-vectors",
    "SCHOLARCHAIN_DYNAMODB_INDEX_PREFIX"           -> "dynamodb.index-prefix",
    "SCHOLARCHAIN_NEPTUNE_LOADER_POLL_INTERVAL_MS" -> "neptune.loader.status-poll-interval-ms",
    "SCHOLARCHAIN_NEPTUNE_LOADER_MAX_STATUS_POLLS" -> "neptune.loader.max-status-polls"
  )

  /**
   * The serving keys: Phase 14 (work order 05; `docs/agent-runs/phase-14/prep-interfaces.md`
   * section 4) plus the two Phase 15 keys (work order 06). Each has a packaged default; all are
   * additive in `config-version = 1`. They are not in [[RuntimeKeys]], whose count is frozen by the
   * Phase 10 and 11 tests.
   */
  val ServingKeys: Vector[String] = Vector(
    ServingConfigValidation.BackendPath,
    ServingConfigValidation.DataRootPath,
    ServingConfigValidation.AuditRootPath,
    ServingConfigValidation.PromptsDirPath,
    ServingConfigValidation.MaxFilesPath,
    ServingConfigValidation.MaxTotalBytesPath,
    ServingConfigValidation.RequestRecordsPath,
    ServingConfigValidation.SemanticQueryVectorsPath
  )

  /**
   * Keys that [[loadRuntime]] requires in addition to [[RequiredKeys]]; they have no packaged
   * default. [[load]] does not read them.
   */
  val RuntimeRequiredKeys: Vector[String] = Vector(
    "storage.reports-bucket",
    "storage.logs-bucket",
    "models.embedding-model-version",
    "models.embedding-provider"
  )

  /**
   * Every key added in Phase 10 (work order 01), all additive in `config-version = 1` and read only
   * by [[loadRuntime]]: the Phase 7 storage carry-over (work orders 04 and 05), the Phase 8 keys
   * that storage's stopgap also lists, the Phase 9 read keys, and the `services` section. Phase 11
   * (work order 23) adds `services.query.max-records` and `services.http.read-timeout-ms`, also
   * additive in `config-version = 1` and read only by [[loadRuntime]].
   */
  val RuntimeKeys: Vector[String] = Vector(
    // Phase 7 work order 04 (22 keys).
    "storage.semantic-context-prefix",
    "storage.reports-bucket",
    "storage.reports-prefix",
    "storage.logs-bucket",
    "storage.logs-prefix",
    "storage.s3.max-metadata-bytes",
    "storage.s3.list-page-size",
    "storage.aws.endpoint-override",
    "storage.aws.api-call-timeout-ms",
    "storage.aws.api-call-attempt-timeout-ms",
    "storage.aws.connection-timeout-ms",
    "storage.aws.socket-timeout-ms",
    "storage.retry.max-attempts",
    "storage.retry.base-delay-ms",
    "storage.retry.max-delay-ms",
    "storage.retry.total-deadline-ms",
    "dynamodb.batch-write-size",
    "dynamodb.batch-get-size",
    "dynamodb.max-item-bytes",
    "dynamodb.max-rejects-per-table",
    "dynamodb.query-session-ttl-seconds",
    "dynamodb.entity-link-cache-ttl-seconds",
    // Phase 7 work order 05 (19 keys).
    "neptune.loader.iam-role-arn",
    "neptune.loader.fail-on-error",
    "neptune.loader.parallelism",
    "neptune.loader.queue-request",
    "neptune.loader.max-queued-jobs",
    "neptune.loader.max-rejects",
    "neptune.loader.status-poll-interval-ms",
    "neptune.loader.max-status-polls",
    "s3-vectors.dimension",
    "s3-vectors.distance-metric",
    "s3-vectors.put-batch-size",
    "s3-vectors.max-request-bytes",
    "s3-vectors.get-batch-size",
    "s3-vectors.min-put-interval-ms",
    "s3-vectors.max-filterable-metadata-bytes",
    "s3-vectors.max-in-values",
    "s3-vectors.max-filter-constraints",
    "s3-vectors.max-rejects",
    "models.embedding-model-version",
    // Phase 8, listed by storage GraphVectorSettings.MissingCoreKeys (2 keys).
    "models.embedding-provider",
    "s3-vectors.max-metadata-list-values",
    // Phase 9 work order 02 (4 keys), plus the fifth storage RuntimeReadSettings key (1 key).
    "retrieval.max-path-results",
    "retrieval.analytics-max-query-pages",
    "retrieval.max-windows-per-researcher",
    "retrieval.max-lookups-per-call",
    "retrieval.max-rank-results",
    // Phase 10 services section (26 keys).
    "services.role",
    "services.http.bind-host",
    "services.http.port",
    "services.http.max-body-bytes",
    "services.http.worker-threads",
    "services.auth.header-name",
    "services.auth.api-key-env",
    "services.auth.api-key-secret-arn",
    "services.auth.secret-cache-ttl-ms",
    "services.query.max-question-chars",
    "services.query.async-queue-capacity",
    "services.query.async-workers",
    "services.query.job-ttl-seconds",
    "services.query.idempotency-ttl-seconds",
    "services.graph.max-depth",
    "services.graph.default-page-size",
    "services.graph.max-page-size",
    "services.graph.timeout-ms",
    "services.graph.allowed-edge-types",
    "services.resilience.retry-max-attempts",
    "services.resilience.retry-base-delay-ms",
    "services.resilience.retry-max-delay-ms",
    "services.resilience.circuit-breaker-failure-threshold",
    "services.resilience.circuit-breaker-open-ms",
    "services.resilience.circuit-breaker-half-open-calls",
    "services.metrics.enabled",
    // Phase 11 work order 23 (human ruling 10b and 10c, 2 keys).
    "services.query.max-records",
    "services.http.read-timeout-ms",
    // Phase 15 work order 06 (G6, 1 key).
    "dynamodb.index-prefix"
  )

  /** Keys with no packaged default; loading fails until they are supplied. */
  val RequiredKeys: Vector[String] = Vector(
    "application.environment",
    "aws.region",
    "aws.account-id",
    "storage.raw-bucket",
    "storage.curated-bucket",
    "storage.graph-bucket",
    "storage.rag-bucket",
    "neptune.endpoint",
    "dynamodb.table-prefix",
    "s3-vectors.vector-bucket",
    "models.embedding-model-id",
    "models.synthesis-model-id",
    "models.verification-model-id"
  )

  private val envFor: Map[String, String] = EnvBindings.map((e, p) => p -> e).toMap

  /** Convenience for entry points: load from the real process environment. */
  def loadFromProcessEnvironment(): Either[Vector[ConfigError], ScholarChainConfig] =
    load(sys.env)

  def load(env: Map[String, String]): Either[Vector[ConfigError], ScholarChainConfig] =
    load(env, DefaultsResource)

  def load(
      env: Map[String, String],
      defaultsResource: String
  ): Either[Vector[ConfigError], ScholarChainConfig] =
    layered(env, defaultsResource).flatMap(read)

  /**
   * Load only `config-version` and the `hadoop` section, with the same layering as [[load]]. This
   * is the only entry point that reads the `hadoop` section, and it requires that section: a
   * missing or malformed `hadoop` key fails here. [[load]] never reads the section, so services and
   * rag load without it and are not affected by `SCHOLARCHAIN_HADOOP_*` variables
   * (`docs/agent-runs/phase-04/rulings-04.md` item 3). A Hadoop job needs no bucket, endpoint,
   * Region, account, or model value to read its own bounds, so this does not require the keys in
   * [[RequiredKeys]].
   */
  def loadHadoop(env: Map[String, String]): Either[Vector[ConfigError], HadoopConfig] =
    loadHadoop(env, DefaultsResource)

  def loadHadoop(
      env: Map[String, String],
      defaultsResource: String
  ): Either[Vector[ConfigError], HadoopConfig] =
    layered(env, defaultsResource).flatMap { c =>
      val r = Reader(c)
      checkVersion(r, r.wholeInt("config-version"))
      val hadoop = readHadoop(r)
      val errs   = r.errors.distinct.toVector
      hadoop match
        case Some(h) if errs.isEmpty =>
          val rangeErrors = ConfigValidation.hadoopErrors(h)
          if rangeErrors.isEmpty then Right(h) else Left(rangeErrors)
        case _ => Left(errs)
    }

  /**
   * Load only `config-version` and the `entity-resolution` section, with the same layering as
   * [[load]]. It requires none of the keys in [[RequiredKeys]] (no bucket, endpoint, Region,
   * account, or cloud model value), so local queue generation and evaluation can run. It applies
   * the same read and validation rules to the keys it reads as [[load]] does
   * ([[ConfigValidation.entityResolutionErrors]]), so both loaders accept and reject the same
   * `entity-resolution` values. [[load]] is unchanged and still requires every cloud key.
   */
  def loadEntityResolution(
      env: Map[String, String]
  ): Either[Vector[ConfigError], EntityResolutionConfig] =
    loadEntityResolution(env, DefaultsResource)

  def loadEntityResolution(
      env: Map[String, String],
      defaultsResource: String
  ): Either[Vector[ConfigError], EntityResolutionConfig] =
    layered(env, defaultsResource).flatMap { c =>
      val r = Reader(c)
      checkVersion(r, r.wholeInt("config-version"))
      val er   = readEntityResolution(r)
      val errs = r.errors.distinct.toVector
      er match
        case Some(e) if errs.isEmpty =>
          val rangeErrors = ConfigValidation.entityResolutionErrors(e)
          if rangeErrors.isEmpty then Right(e) else Left(rangeErrors)
        case _ => Left(errs)
    }

  /**
   * Load everything [[load]] loads, plus the Phase 10 keys in [[RuntimeKeys]]: storage areas and
   * client bounds, DynamoDB and Neptune loader bounds, S3 Vectors bounds, the embedding model
   * identity, the runtime read bounds, and the `services` section. Same layering and strict reading
   * as [[load]]. It requires [[RequiredKeys]] and [[RuntimeRequiredKeys]]. The `core` field equals
   * what [[load]] returns for the same inputs. [[load]] itself is unchanged and never reads these
   * keys, so existing callers are not affected by them.
   *
   * No secret value is read: `services.auth.api-key-env` names an environment variable that this
   * loader never looks up, and `services.auth.api-key-secret-arn` is only checked for ARN shape.
   */
  def loadRuntime(
      env: Map[String, String]
  ): Either[Vector[ConfigError], ScholarChainRuntimeConfig] =
    loadRuntime(env, DefaultsResource)

  def loadRuntime(
      env: Map[String, String],
      defaultsResource: String
  ): Either[Vector[ConfigError], ScholarChainRuntimeConfig] =
    layered(env, defaultsResource).flatMap { c =>
      val coreResult = read(c)
      val r          = Reader(c)
      val sections   = readRuntimeSections(r)
      val readErrors = r.errors.distinct.toVector
      // Phase 14: the serving section is validated here too, so a bad serving value fails
      // startup; the return type is unchanged (use loadServing for the typed section).
      val servingErrors = servingSection(env, c).left.getOrElse(Vector.empty)
      (coreResult, sections) match
        case (Right(core), Some(build)) if readErrors.isEmpty =>
          val cfg         = build(core)
          val rangeErrors = RuntimeConfigValidation.errors(cfg) ++ servingErrors
          if rangeErrors.isEmpty then Right(cfg) else Left(rangeErrors)
        case (Left(coreErrors), _) => Left(coreErrors ++ readErrors ++ servingErrors)
        case _                     => Left(readErrors ++ servingErrors)
    }

  /**
   * Load only `config-version` and the serving section `services.runtime.*` (Phase 14, work order
   * 05), with the same layering and strict reading as [[load]]. It requires none of the keys in
   * [[RequiredKeys]]: every serving key has a packaged default. Rules:
   * [[ServingConfigValidation.errors]]; `services.runtime.serving-backend` accepts only
   * `image-standin` or `aws`.
   */
  def loadServing(env: Map[String, String]): Either[Vector[ConfigError], ServingConfig] =
    loadServing(env, DefaultsResource)

  def loadServing(
      env: Map[String, String],
      defaultsResource: String
  ): Either[Vector[ConfigError], ServingConfig] =
    layered(env, defaultsResource).flatMap { c =>
      val r = Reader(c)
      checkVersion(r, r.wholeInt("config-version"))
      val versionErrors = r.errors.distinct.toVector
      servingSection(env, c) match
        case Right(s) if versionErrors.isEmpty => Right(s)
        case Right(_)                          => Left(versionErrors)
        case Left(errs)                        => Left(versionErrors ++ errs)
    }

  private def servingSection(
      env: Map[String, String],
      c: Config
  ): Either[Vector[ConfigError], ServingConfig] =
    val r       = Reader(c)
    val serving = readServing(r)
    val errs    = r.errors.distinct.toVector
    serving match
      case Some(s) if errs.isEmpty =>
        val fromEnv     = ServingKeys.filter(k => envFor.get(k).exists(e => set(env, e).isDefined))
        val rangeErrors = ServingConfigValidation.errors(s, fromEnv.toSet)
        if rangeErrors.isEmpty then Right(s) else Left(rangeErrors)
      case _ => Left(errs)

  private def readServing(r: Reader): Option[ServingConfig] =
    import ServingConfigValidation.*
    def wire[A](path: String)(parse: String => Either[String, A]): Option[A] =
      r.str(path).flatMap { s =>
        parse(s) match
          case Right(v)  => Some(v)
          case Left(msg) =>
            r.fail(path, s"'$path' $msg: set environment variable ${envFor(path)}")
            None
      }
    val backend   = wire(BackendPath)(ServingBackend.fromWire)
    val records   = wire(RequestRecordsPath)(RequestRecords.fromWire)
    val vectors   = wire(SemanticQueryVectorsPath)(SemanticQueryVectors.fromWire)
    val dataRoot  = r.str(DataRootPath)
    val auditRoot = r.str(AuditRootPath)
    val prompts   = r.str(PromptsDirPath)
    val maxFiles  = r.wholeInt(MaxFilesPath)
    val maxBytes  = r.wholeLong(MaxTotalBytesPath)
    for
      b  <- backend; d   <- dataRoot; a <- auditRoot; p <- prompts; mf <- maxFiles
      mb <- maxBytes; rr <- records; qv <- vectors
    yield ServingConfig(b, ImageStandinConfig(d, a, mf, mb), p, rr, qv)

  private def checkVersion(r: Reader, version: Option[Int]): Unit =
    version.foreach { v =>
      if !SupportedConfigVersions.contains(v) then
        r.fail(
          "config-version",
          s"Unsupported config-version $v; this loader supports ${SupportedConfigVersions.toSeq.sorted.mkString(", ")}"
        )
    }

  private def set(env: Map[String, String], name: String): Option[String] =
    env.get(name).map(_.trim).filter(_.nonEmpty)

  private def layered(
      env: Map[String, String],
      resource: String
  ): Either[Vector[ConfigError], Config] =
    try
      val strict   = ConfigParseOptions.defaults().setAllowMissing(false)
      val defaults = ConfigFactory.parseResources(getClass.getClassLoader, resource, strict)
      val file     = set(env, ConfigFileEnv) match
        case None       => Right(ConfigFactory.empty())
        case Some(path) =>
          val f = new File(path)
          if !f.isFile || !f.canRead then
            Left(
              Vector(
                ConfigError(
                  ConfigFileEnv,
                  s"$ConfigFileEnv names '$path', which is not a readable file; fix the path or unset it"
                )
              )
            )
          else Right(ConfigFactory.parseFile(f, strict))
      file.map { fileConf =>
        val overrides = EnvBindings.flatMap((name, path) => set(env, name).map(path -> _)).toMap
        ConfigFactory
          .parseMap(overrides.asJava, "environment variables")
          .withFallback(fileConf)
          .withFallback(defaults)
          .resolve(ConfigResolveOptions.noSystem())
      }
    catch case e: ConfigException => Left(Vector(ConfigError("(parse)", e.getMessage)))

  /** An optional minus sign followed by decimal digits only: no point, exponent, or plus sign. */
  private val IntegerLiteral = "^-?[0-9]+$".r

  /** An optional minus sign, digits, and an optional fraction: no exponent or plus sign. */
  private val DecimalLiteral = "^-?[0-9]+(\\.[0-9]+)?$".r

  // Accumulates every problem of one load call. The buffer is local to a single `read` invocation
  // and never shared between threads.
  private final class Reader(c: Config):
    val errors = scala.collection.mutable.ArrayBuffer.empty[ConfigError]

    private def hint(path: String): String =
      envFor.get(path) match
        case Some(e) =>
          s"set environment variable $e or define '$path' in the file named by $ConfigFileEnv"
        case None => s"define '$path' in the file named by $ConfigFileEnv"

    def fail(path: String, msg: String): Unit = errors += ConfigError(path, msg)

    def has(path: String): Boolean = c.hasPath(path)

    private def attempt[A](path: String)(f: => A): Option[A] =
      try Some(f)
      catch
        case _: ConfigException.Missing | _: ConfigException.Null =>
          fail(path, s"Missing required configuration '$path': ${hint(path)}")
          None
        case e: ConfigException.WrongType =>
          fail(path, s"Configuration '$path' has the wrong type: ${e.getMessage}")
          None
        case NonFatal(e) =>
          fail(path, s"Configuration '$path' is invalid: ${e.getMessage}")
          None

    def str(path: String): Option[String] =
      attempt(path)(c.getString(path)).flatMap { s =>
        if s.trim.isEmpty || s.trim == Placeholder then
          fail(
            path,
            s"Missing required configuration '$path' (blank or $Placeholder): ${hint(path)}"
          )
          None
        else Some(s.trim)
      }

    /**
     * An optional key. Absent (or `null`) is `Some(None)`. A key that is present but blank or set
     * to the placeholder `CHANGE_ME` is rejected as an invalid placeholder value, never silently
     * treated as absent, so a template value left in a file is caught. The message does not call
     * the key required, because it may be optional in the current configuration (for example
     * `entity-resolution.adjudication-model-id` while `llm-max-calls = 0`).
     */
    def optStr(path: String): Option[Option[String]] =
      if !c.hasPath(path) then Some(None)
      else
        attempt(path)(c.getString(path)).flatMap { s =>
          if s.trim.isEmpty || s.trim == Placeholder then
            failPlaceholder(path)
            None
          else Some(Some(s.trim))
        }

    /**
     * A required S3 key prefix that may be empty (the storage semantics of the Phase 10 area
     * prefixes). The placeholder `CHANGE_ME` is rejected; the shape is checked by
     * [[RuntimeConfigValidation]].
     */
    def prefixStr(path: String): Option[String] =
      attempt(path)(c.getString(path)).flatMap { s =>
        if s.trim == Placeholder then
          failPlaceholder(path)
          None
        else Some(s)
      }

    private def failPlaceholder(path: String): Unit =
      fail(
        path,
        s"Configuration '$path' is set to a blank value or the placeholder $Placeholder, " +
          s"which is not a valid value: remove '$path' to leave it unset where it is " +
          s"optional, or ${hint(path)} with a real value"
      )

    /** Report a key that is missing although `reason` makes it required. */
    def failRequired(path: String, reason: String): Unit =
      fail(path, s"Missing required configuration '$path' because $reason: ${hint(path)}")

    /**
     * An optional key read with `read` when present. Absent (or `null`) is `Some(None)`. A present
     * string value that is blank or the placeholder `CHANGE_ME` is rejected as in [[optStr]].
     */
    private def optional[A](path: String)(read: => Option[A]): Option[Option[A]] =
      if !c.hasPath(path) then Some(None)
      else if placeholderString(path) then
        failPlaceholder(path)
        None
      else read.map(Some(_))

    private def placeholderString(path: String): Boolean =
      if c.getValue(path).valueType != ConfigValueType.STRING then false
      else
        val s = c.getString(path).trim
        s.isEmpty || s == Placeholder

    /** Optional counterpart of [[wholeInt]]. */
    def optWholeInt(path: String): Option[Option[Int]] = optional(path)(wholeInt(path))

    /**
     * Strict decimal reader. A NUMBER or STRING value must be written as a plain decimal literal
     * (an optional minus sign, digits, and an optional fraction): exponents, a leading `+`, `NaN`,
     * infinities, booleans, lists, and objects are rejected. The original text is used for the same
     * reason as in [[wholeNumber]], so no precision is lost. Ranges are checked by
     * [[ConfigValidation]].
     */
    def decimal(path: String): Option[BigDecimal] =
      attempt(path)(c.getValue(path)).flatMap { v =>
        val text: Option[String] = v.valueType match
          case ConfigValueType.NUMBER | ConfigValueType.STRING => Some(c.getString(path).trim)
          case _                                               => None
        text.filter(DecimalLiteral.matches) match
          case Some(digits) => Some(BigDecimal(digits))
          case None         =>
            val shown = text.getOrElse(v.render(ConfigRenderOptions.concise()))
            fail(
              path,
              s"Configuration '$path' must be a decimal number such as 3 or 0.25 (no exponent), " +
                s"was '$shown'"
            )
            None
      }

    /** Optional counterpart of [[decimal]]. */
    def optDecimal(path: String): Option[Option[BigDecimal]] = optional(path)(decimal(path))

    /**
     * The integer text of a NUMBER or STRING value at `key` of `conf`, reported as `path`. It
     * rejects every value that is not written as a decimal integer literal (`1.5`, `1.0`, `1e3`,
     * `+1`, booleans, lists, objects, and non-integer strings) instead of truncating it as
     * `Config.getInt` and `Config.getLong` do.
     *
     * The check is on the value's text, not its unwrapped type: Typesafe Config parses a file
     * literal whose value is whole, such as `1.0` or `1e3`, into an integer value
     * (`ConfigNumber.newNumber` collapses a double equal to its long value) and keeps only the
     * original text, so `unwrapped` (and `render`, which prints `unwrapped`) would show `1.0` as
     * `1`. `Config.getString` on a number returns that original text, so it is used here.
     * Environment values arrive as strings and use the same rule.
     */
    private def wholeNumber(conf: Config, key: String, path: String): Option[BigInt] =
      attempt(path)(conf.getValue(key)).flatMap { v =>
        val text: Option[String] = v.valueType match
          case ConfigValueType.NUMBER | ConfigValueType.STRING => Some(conf.getString(key).trim)
          case _                                               => None
        text.filter(IntegerLiteral.matches) match
          case Some(digits) => Some(BigInt(digits))
          case None         =>
            val shown = text.getOrElse(v.render(ConfigRenderOptions.concise()))
            fail(
              path,
              s"Configuration '$path' must be a whole number (an integer literal without a " +
                s"decimal point or exponent), was '$shown'"
            )
            None
      }

    /** A whole number that does not fit the target type is a range error, not a format error. */
    private def fitting(path: String, n: BigInt, min: BigInt, max: BigInt): Option[BigInt] =
      if n >= min && n <= max then Some(n)
      else
        fail(path, s"Configuration '$path' is out of range: must be in [$min, $max], was $n")
        None

    private def strictInt(conf: Config, key: String, path: String): Option[Int] =
      wholeNumber(conf, key, path)
        .flatMap(fitting(path, _, BigInt(Int.MinValue), BigInt(Int.MaxValue)))
        .map(_.toInt)

    private def strictLong(conf: Config, key: String, path: String): Option[Long] =
      wholeNumber(conf, key, path)
        .flatMap(fitting(path, _, BigInt(Long.MinValue), BigInt(Long.MaxValue)))
        .map(_.toLong)

    /**
     * Strict Int reader used for every integer key. Key-specific range rules are applied later by
     * [[ConfigValidation]].
     */
    def wholeInt(path: String): Option[Int] = strictInt(c, path, path)

    /** Strict Long counterpart of [[wholeInt]]. */
    def wholeLong(path: String): Option[Long] = strictLong(c, path, path)

    def double(path: String): Option[Double] = attempt(path)(c.getDouble(path))
    def bool(path: String): Option[Boolean]  = attempt(path)(c.getBoolean(path))

    def strList(path: String): Option[Vector[String]] =
      attempt(path)(c.getStringList(path).asScala.toVector.map(_.trim))

    /**
     * An object whose values are all integers, for example `hadoop.reducers`. Each value is read
     * with the same strict rule as [[wholeInt]].
     */
    def intMap(path: String): Option[Map[String, Int]] =
      attempt(path)(c.getConfig(path)).flatMap { sub =>
        val keys    = sub.root().keySet().asScala.toVector.sorted
        val entries = keys.map { k =>
          // Quote the key so a job name containing '.' stays one path element.
          val quoted = com.typesafe.config.ConfigUtil.joinPath(k)
          strictInt(sub, quoted, s"$path.$k").map(k -> _)
        }
        if entries.forall(_.isDefined) then Some(entries.flatten.toMap) else None
      }

    def windows(path: String): Option[Vector[NamedWindow]] =
      attempt(path)(c.getConfigList(path).asScala.toVector).map { list =>
        list.zipWithIndex.flatMap { (w, i) =>
          val sub = Reader(w)
          val nw  = for
            name  <- sub.str("name")
            start <- sub.wholeInt("start-year")
            end   <- sub.wholeInt("end-year")
          yield NamedWindow(name, YearWindow(start, end))
          sub.errors.foreach(e => fail(s"$path[$i].${e.path}", e.message))
          nw
        }
      }

  private def read(c: Config): Either[Vector[ConfigError], ScholarChainConfig] =
    val r       = Reader(c)
    val version = r.wholeInt("config-version")
    checkVersion(r, version)
    // Every section is read before combining, so all missing keys are reported at once.
    val environmentO = r.str("application.environment")
    val regionO      = r.str("aws.region")
    val accountIdO   = r.str("aws.account-id")
    val storageO     = readStorage(r)
    val neptuneO     = readNeptune(r)
    val tablePrefixO = r.str("dynamodb.table-prefix")
    val vectorsO     = readVectors(r)
    val openSearchO  = readOpenSearch(r)
    val modelsO      = readModels(r)
    val secretArnO   = r.optStr("secrets.external-api-key-secret-arn")
    val erO          = readEntityResolution(r)
    val graphO       = readGraph(r)
    val retrievalO   = readRetrieval(r)
    val operationsO  = readOperations(r)
    val built        = for
      v           <- version
      environment <- environmentO
      region      <- regionO
      accountId   <- accountIdO
      storage     <- storageO
      neptune     <- neptuneO
      tablePrefix <- tablePrefixO
      vectors     <- vectorsO
      openSearch  <- openSearchO
      models      <- modelsO
      secretArn   <- secretArnO
      er          <- erO
      graph       <- graphO
      retrieval   <- retrievalO
      operations  <- operationsO
    yield ScholarChainConfig(
      v,
      ApplicationConfig(environment),
      AwsConfig(region, accountId),
      storage,
      neptune,
      DynamoDbConfig(tablePrefix),
      vectors,
      openSearch,
      models,
      SecretsConfig(secretArn),
      er,
      graph,
      retrieval,
      operations
    )
    val readErrors = r.errors.distinct.toVector
    built match
      case Some(cfg) if readErrors.isEmpty =>
        val rangeErrors = ConfigValidation.errors(cfg)
        if rangeErrors.isEmpty then Right(cfg) else Left(rangeErrors)
      case _ => Left(readErrors)

  // Each section reader evaluates every key before combining, so one load reports every problem.

  private def readStorage(r: Reader): Option[StorageConfig] =
    val raw      = r.str("storage.raw-bucket")
    val curated  = r.str("storage.curated-bucket")
    val graph    = r.str("storage.graph-bucket")
    val rag      = r.str("storage.rag-bucket")
    val rawP     = r.str("storage.raw-prefix")
    val curatedP = r.str("storage.curated-prefix")
    val graphP   = r.str("storage.graph-prefix")
    val ragP     = r.str("storage.rag-prefix")
    for
      a <- raw; b  <- curated; c  <- graph; d  <- rag
      e <- rawP; f <- curatedP; g <- graphP; h <- ragP
    yield StorageConfig(a, b, c, d, e, f, g, h)

  private def readNeptune(r: Reader): Option[NeptuneConfig] =
    val endpoint = r.str("neptune.endpoint")
    val port     = r.wholeInt("neptune.port")
    val timeout  = r.wholeInt("neptune.query-timeout-ms")
    for e <- endpoint; p <- port; t <- timeout yield NeptuneConfig(e, p, t)

  private def readVectors(r: Reader): Option[S3VectorsConfig] =
    val bucket      = r.str("s3-vectors.vector-bucket")
    val researchers = r.str("s3-vectors.indexes.researchers")
    val communities = r.str("s3-vectors.indexes.communities")
    val abstracts   = r.str("s3-vectors.indexes.abstracts")
    val paths       = r.str("s3-vectors.indexes.paths")
    val topicInst   = r.str("s3-vectors.indexes.topic-institutions")
    for b <- bucket; re <- researchers; c <- communities; a <- abstracts; p <- paths; t <- topicInst
    yield S3VectorsConfig(b, VectorIndexes(re, c, a, p, t))

  private def readOpenSearch(r: Reader): Option[OpenSearchConfig] =
    val enabled  = r.bool("opensearch.enabled")
    val endpoint = r.optStr("opensearch.endpoint")
    for e <- enabled; p <- endpoint yield OpenSearchConfig(e, p)

  private def readModels(r: Reader): Option[ModelsConfig] =
    val embedding    = r.str("models.embedding-model-id")
    val synthesis    = r.str("models.synthesis-model-id")
    val verification = r.str("models.verification-model-id")
    for e <- embedding; s <- synthesis; v <- verification yield ModelsConfig(e, s, v)

  private def readEntityResolution(r: Reader): Option[EntityResolutionConfig] =
    val policy   = r.str("entity-resolution.policy-version")
    val accept   = r.double("entity-resolution.accept-threshold")
    val reject   = r.double("entity-resolution.reject-threshold")
    val bandMin  = r.double("entity-resolution.llm-band-min")
    val bandMax  = r.double("entity-resolution.llm-band-max")
    val calls    = r.wholeInt("entity-resolution.llm-max-calls")
    val model    = r.optStr("entity-resolution.adjudication-model-id")
    val provider = readAdjudicationProvider(r)
    val budget   = readAdjudicationBudget(r)
    for
      p  <- policy
      a  <- accept
      rj <- reject
      lo <- bandMin
      hi <- bandMax
      n  <- calls
      m  <- model
      pr <- provider
      bu <- budget
    yield EntityResolutionConfig(p, a, rj, lo, hi, n, m, AdjudicationConfig(pr, bu))

  private val ProviderPath  = "entity-resolution.adjudication-provider"
  private val RegionPath    = "entity-resolution.bedrock.region"
  private val ApiKeyEnvPath = "entity-resolution.anthropic.api-key-env"

  private val InputPricePath     = "entity-resolution.cost.input-usd-per-mtok"
  private val OutputPricePath    = "entity-resolution.cost.output-usd-per-mtok"
  private val MaxRunUsdPath      = "entity-resolution.cost.max-run-usd"
  private val MaxOutputTokenPath = "entity-resolution.cost.max-output-tokens"

  /** Cost-estimate keys, set together; see [[AdjudicationBudget]]. */
  val AdjudicationBudgetKeys: Vector[String] =
    Vector(InputPricePath, OutputPricePath, MaxRunUsdPath, MaxOutputTokenPath)

  private val PartialBudgetReason =
    "the cost-estimate keys are set together and another of them is set"

  /**
   * The provider and only its own keys. `bedrock` requires `bedrock.region`; `anthropic` requires
   * `anthropic.api-key-env` (packaged default `ANTHROPIC_API_KEY`). The api-key-env value is a
   * variable name; it is never looked up here.
   */
  private def readAdjudicationProvider(r: Reader): Option[AdjudicationProvider] =
    r.str(ProviderPath).flatMap {
      case AdjudicationProvider.NoneWire    => Some(AdjudicationProvider.Disabled)
      case AdjudicationProvider.BedrockWire =>
        r.optStr(RegionPath).flatMap {
          case Some(region) => Some(AdjudicationProvider.Bedrock(region))
          case None         =>
            r.failRequired(RegionPath, s"$ProviderPath = ${AdjudicationProvider.BedrockWire}")
            None
        }
      case AdjudicationProvider.AnthropicWire =>
        r.str(ApiKeyEnvPath).map(AdjudicationProvider.Anthropic(_))
      case other =>
        r.fail(
          ProviderPath,
          s"'$ProviderPath' must be one of ${AdjudicationProvider.WireValues.mkString(", ")}, " +
            s"was '$other'"
        )
        None
    }

  /**
   * The four cost-estimate keys. Whether a budget is required at all is checked by
   * [[ConfigValidation.entityResolutionErrors]].
   */
  private def readAdjudicationBudget(r: Reader): Option[Option[AdjudicationBudget]] =
    val in  = r.optDecimal(InputPricePath)
    val out = r.optDecimal(OutputPricePath)
    val max = r.optDecimal(MaxRunUsdPath)
    val tok = r.optWholeInt(MaxOutputTokenPath)
    for
      i <- in
      o <- out
      m <- max
      t <- tok
      b <- completeBudget(r, i, o, m, t)
    yield b

  /** None set is `Some(None)`, all set is a budget, a partial set fails per missing key. */
  private def completeBudget(
      r: Reader,
      in: Option[BigDecimal],
      out: Option[BigDecimal],
      max: Option[BigDecimal],
      tok: Option[Int]
  ): Option[Option[AdjudicationBudget]] =
    (in, out, max, tok) match
      case (Some(i), Some(o), Some(m), Some(t)) => Some(Some(AdjudicationBudget(i, o, m, t)))
      case (None, None, None, None)             => Some(None)
      case _                                    =>
        val present = Vector(in, out, max, tok).map(_.isDefined)
        val missing = AdjudicationBudgetKeys.zip(present).filterNot(_._2).map(_._1)
        missing.foreach(k => r.failRequired(k, PartialBudgetReason))
        None

  private def readGraph(r: Reader): Option[GraphConfig] =
    val policy     = r.str("graph.policy-version")
    val windows    = r.windows("graph.windows")
    val default    = r.str("graph.default-window")
    val bAlgorithm = r.str("graph.bridge.algorithm")
    val bSample    = r.wholeInt("graph.bridge.sample-size")
    val bSeed      = r.wholeLong("graph.bridge.random-seed")
    val cAlgorithm = r.str("graph.community.algorithm")
    val cMaxIter   = r.wholeInt("graph.community.max-iterations")
    for
      p  <- policy; w      <- windows; d <- default; ba <- bAlgorithm; bs <- bSample; bseed <- bSeed
      ca <- cAlgorithm; ci <- cMaxIter
    yield GraphConfig(p, w, d, BridgeConfig(ba, bs, bseed), CommunityConfig(ca, ci))

  private def readRetrieval(r: Reader): Option[RetrievalConfig] =
    val graphLimit  = r.wholeInt("retrieval.graph-limit")
    val vectorLimit = r.wholeInt("retrieval.vector-limit")
    val depth       = r.wholeInt("retrieval.max-path-depth")
    val tokens      = r.wholeInt("retrieval.context-token-budget")
    val fusion      = r.str("retrieval.fusion-policy-version")
    for g <- graphLimit; v <- vectorLimit; d <- depth; t <- tokens; f <- fusion
    yield RetrievalConfig(g, v, d, t, f)

  private def readOperations(r: Reader): Option[OperationsConfig] =
    val deadline    = r.wholeInt("operations.synchronous-deadline-ms")
    val timeout     = r.wholeInt("operations.downstream-timeout-ms")
    val retries     = r.wholeInt("operations.max-workflow-retries")
    val concurrency = r.wholeInt("operations.max-concurrent-llm-calls")
    for d <- deadline; t <- timeout; rt <- retries; c <- concurrency
    yield OperationsConfig(d, t, rt, c)

  // Phase 10 runtime sections. Every key is read before combining, so one load reports every
  // problem; the result is completed with the loaded core configuration.
  private def readRuntimeSections(
      r: Reader
  ): Option[ScholarChainConfig => ScholarChainRuntimeConfig] =
    val storage    = readStorageRuntime(r)
    val dynamo     = readDynamoDbRuntime(r)
    val loader     = readNeptuneLoader(r)
    val vectors    = readVectorsRuntime(r)
    val embedding  = readEmbeddingModel(r)
    val readLimits = readRuntimeReads(r)
    val services   = readServices(r)
    for
      st <- storage; d <- dynamo; l <- loader; v <- vectors; e <- embedding; rl <- readLimits
      sv <- services
    yield (core: ScholarChainConfig) => ScholarChainRuntimeConfig(core, st, d, l, v, e, rl, sv)

  private def readStorageRuntime(r: Reader): Option[StorageRuntimeConfig] =
    val semantic    = r.prefixStr("storage.semantic-context-prefix")
    val reportsB    = r.str("storage.reports-bucket")
    val reportsP    = r.prefixStr("storage.reports-prefix")
    val logsB       = r.str("storage.logs-bucket")
    val logsP       = r.prefixStr("storage.logs-prefix")
    val metadata    = r.wholeInt("storage.s3.max-metadata-bytes")
    val listPage    = r.wholeInt("storage.s3.list-page-size")
    val endpoint    = r.optStr("storage.aws.endpoint-override")
    val callTimeout = r.wholeLong("storage.aws.api-call-timeout-ms")
    val attempt     = r.wholeLong("storage.aws.api-call-attempt-timeout-ms")
    val connection  = r.wholeLong("storage.aws.connection-timeout-ms")
    val socket      = r.wholeLong("storage.aws.socket-timeout-ms")
    val maxAttempts = r.wholeInt("storage.retry.max-attempts")
    val baseDelay   = r.wholeLong("storage.retry.base-delay-ms")
    val maxDelay    = r.wholeLong("storage.retry.max-delay-ms")
    val deadline    = r.wholeLong("storage.retry.total-deadline-ms")
    for
      sc <- semantic; rb    <- reportsB; rp    <- reportsP; lb <- logsB; lp      <- logsP
      md <- metadata; lps   <- listPage
      ep <- endpoint; ct    <- callTimeout; at <- attempt; cn  <- connection; so <- socket
      ma <- maxAttempts; bd <- baseDelay; xd   <- maxDelay; td <- deadline
    yield StorageRuntimeConfig(
      sc,
      rb,
      rp,
      lb,
      lp,
      S3ClientConfig(md, lps),
      AwsClientConfig(ep, ct, at, cn, so),
      StorageRetryConfig(ma, bd, xd, td)
    )

  private def readDynamoDbRuntime(r: Reader): Option[DynamoDbRuntimeConfig] =
    val write   = r.wholeInt("dynamodb.batch-write-size")
    val get     = r.wholeInt("dynamodb.batch-get-size")
    val item    = r.wholeLong("dynamodb.max-item-bytes")
    val rejects = r.wholeInt("dynamodb.max-rejects-per-table")
    val session = r.wholeLong("dynamodb.query-session-ttl-seconds")
    val link    = r.wholeLong("dynamodb.entity-link-cache-ttl-seconds")
    val index   = r.prefixStr("dynamodb.index-prefix")
    for w <- write; g <- get; i <- item; rj <- rejects; s <- session; l <- link; ix <- index
    yield DynamoDbRuntimeConfig(w, g, i, rj, s, l, ix)

  private def readNeptuneLoader(r: Reader): Option[NeptuneLoaderConfig] =
    val role        = r.optStr("neptune.loader.iam-role-arn")
    val failOnError = r.bool("neptune.loader.fail-on-error")
    val parallelism = r.str("neptune.loader.parallelism")
    val queue       = r.bool("neptune.loader.queue-request")
    val queued      = r.wholeInt("neptune.loader.max-queued-jobs")
    val rejects     = r.wholeInt("neptune.loader.max-rejects")
    val interval    = r.wholeLong("neptune.loader.status-poll-interval-ms")
    val polls       = r.wholeInt("neptune.loader.max-status-polls")
    for
      ro <- role; f      <- failOnError; p <- parallelism; q <- queue; mq <- queued; rj <- rejects
      i  <- interval; po <- polls
    yield NeptuneLoaderConfig(ro, f, p, q, mq, rj, i, po)

  private def readVectorsRuntime(r: Reader): Option[S3VectorsRuntimeConfig] =
    val dimension   = r.wholeInt("s3-vectors.dimension")
    val metric      = r.str("s3-vectors.distance-metric")
    val putBatch    = r.wholeInt("s3-vectors.put-batch-size")
    val request     = r.wholeLong("s3-vectors.max-request-bytes")
    val getBatch    = r.wholeInt("s3-vectors.get-batch-size")
    val interval    = r.wholeLong("s3-vectors.min-put-interval-ms")
    val filterable  = r.wholeInt("s3-vectors.max-filterable-metadata-bytes")
    val inValues    = r.wholeInt("s3-vectors.max-in-values")
    val constraints = r.wholeInt("s3-vectors.max-filter-constraints")
    val rejects     = r.wholeInt("s3-vectors.max-rejects")
    val listValues  = r.wholeInt("s3-vectors.max-metadata-list-values")
    for
      d <- dimension; m <- metric; pb <- putBatch; rq <- request; gb <- getBatch; i <- interval
      fm <- filterable; iv <- inValues; fc <- constraints; rj <- rejects; lv <- listValues
    yield S3VectorsRuntimeConfig(d, m, pb, rq, gb, i, fm, iv, fc, rj, lv)

  private def readEmbeddingModel(r: Reader): Option[EmbeddingModelConfig] =
    val provider = r.str("models.embedding-provider")
    val version  = r.str("models.embedding-model-version")
    for p <- provider; v <- version yield EmbeddingModelConfig(p, v)

  private def readRuntimeReads(r: Reader): Option[RuntimeReadLimits] =
    val paths   = r.wholeInt("retrieval.max-path-results")
    val pages   = r.wholeInt("retrieval.analytics-max-query-pages")
    val windows = r.wholeInt("retrieval.max-windows-per-researcher")
    val lookups = r.wholeInt("retrieval.max-lookups-per-call")
    val rank    = r.wholeInt("retrieval.max-rank-results")
    for p <- paths; pg <- pages; w <- windows; l <- lookups; rk <- rank
    yield RuntimeReadLimits(p, pg, w, l, rk)

  private val RolePath      = "services.role"
  private val EdgeTypesPath = "services.graph.allowed-edge-types"

  private def readServices(r: Reader): Option[ServicesConfig] =
    val role = r.str(RolePath).flatMap { s =>
      ServiceRole.fromWire(s) match
        case Right(v)  => Some(v)
        case Left(msg) =>
          r.fail(RolePath, s"'$RolePath' $msg: set environment variable SCHOLARCHAIN_SERVICE_ROLE")
          None
    }
    val bindHost      = r.str("services.http.bind-host")
    val port          = r.wholeInt("services.http.port")
    val maxBody       = r.wholeLong("services.http.max-body-bytes")
    val workers       = r.wholeInt("services.http.worker-threads")
    val readTimeout   = r.wholeLong("services.http.read-timeout-ms")
    val header        = r.str("services.auth.header-name")
    val apiKeyEnv     = r.str("services.auth.api-key-env")
    val secretArn     = r.optStr("services.auth.api-key-secret-arn")
    val secretTtl     = r.wholeLong("services.auth.secret-cache-ttl-ms")
    val questionChars = r.wholeInt("services.query.max-question-chars")
    val queueCapacity = r.wholeInt("services.query.async-queue-capacity")
    val asyncWorkers  = r.wholeInt("services.query.async-workers")
    val jobTtl        = r.wholeLong("services.query.job-ttl-seconds")
    val idemTtl       = r.wholeLong("services.query.idempotency-ttl-seconds")
    val maxRecords    = r.wholeInt("services.query.max-records")
    val maxDepth      = r.wholeInt("services.graph.max-depth")
    val defaultPage   = r.wholeInt("services.graph.default-page-size")
    val maxPage       = r.wholeInt("services.graph.max-page-size")
    val graphTimeout  = r.wholeLong("services.graph.timeout-ms")
    val edgeTypes     = r.strList(EdgeTypesPath).flatMap { names =>
      val parsed = names.map(n => n -> EdgeType.fromWire(n))
      val bad    = parsed.collect { case (n, Left(_)) => n }
      if bad.isEmpty then Some(parsed.collect { case (_, Right(t)) => t })
      else
        r.fail(
          EdgeTypesPath,
          s"'$EdgeTypesPath' holds unknown edge types ${bad.mkString(", ")}; expected core " +
            s"EdgeType values: ${EdgeType.all.map(_.wire).mkString(", ")}"
        )
        None
    }
    val retryAttempts = r.wholeInt("services.resilience.retry-max-attempts")
    val retryBase     = r.wholeLong("services.resilience.retry-base-delay-ms")
    val retryMax      = r.wholeLong("services.resilience.retry-max-delay-ms")
    val failures      = r.wholeInt("services.resilience.circuit-breaker-failure-threshold")
    val openMs        = r.wholeLong("services.resilience.circuit-breaker-open-ms")
    val halfOpen      = r.wholeInt("services.resilience.circuit-breaker-half-open-calls")
    val metrics       = r.bool("services.metrics.enabled")
    for
      ro <- role; bh           <- bindHost; p       <- port; mb         <- maxBody; wt <- workers
      hn <- header; ak         <- apiKeyEnv; sa     <- secretArn; st    <- secretTtl
      qc <- questionChars; cap <- queueCapacity; aw <- asyncWorkers; jt <- jobTtl; it  <- idemTtl
      md <- maxDepth; dp      <- defaultPage; mp <- maxPage; gt     <- graphTimeout; et <- edgeTypes
      ra <- retryAttempts; rb <- retryBase; rm   <- retryMax; ft    <- failures; om     <- openMs
      ho <- halfOpen; me      <- metrics; rt     <- readTimeout; mr <- maxRecords
    yield ServicesConfig(
      ro,
      HttpConfig(bh, p, mb, wt, rt),
      AuthConfig(hn, ak, sa, st),
      QueryServiceConfig(qc, cap, aw, jt, it, mr),
      GraphServiceConfig(md, dp, mp, gt, et),
      ResilienceConfig(ra, rb, rm, ft, om, ho),
      MetricsConfig(me)
    )

  private def readHadoop(r: Reader): Option[HadoopConfig] =
    val policy       = r.str("hadoop.policy-version")
    val recordTypes  = r.strList("hadoop.dblp.record-types")
    val maxBlock     = r.wholeInt("hadoop.blocking.max-block-size")
    val blockPolicyS = r.str("hadoop.blocking.oversize-policy")
    val blockPolicy  = blockPolicyS.flatMap { s =>
      OversizeBlockPolicy.fromWire(s) match
        case Right(p)  => Some(p)
        case Left(msg) =>
          r.fail("hadoop.blocking.oversize-policy", s"'hadoop.blocking.oversize-policy' $msg")
          None
    }
    val oversizeTeam = r.wholeInt("hadoop.teams.oversize-team-threshold")
    TeamConfig.RemovedKeys.filter(r.has).foreach { k =>
      r.fail(
        k,
        s"'$k' was removed: every team of two or more authors is expanded into all " +
          "n(n-1)/2 pairs; 'hadoop.teams.oversize-team-threshold' only counts and reports " +
          "large teams. Delete the key."
      )
    }
    val reducers = r.intMap("hadoop.reducers")
    val codec    = r.str("hadoop.intermediate-compression-codec")
    val excerpt  = r.wholeInt("hadoop.rejects.max-excerpt-chars")
    for
      p  <- policy; rt   <- recordTypes; mb <- maxBlock; bp <- blockPolicy; ot <- oversizeTeam
      rd <- reducers; cd <- codec; ex       <- excerpt
    yield HadoopConfig(p, rt, BlockingConfig(mb, bp), TeamConfig(ot), rd, cd, RejectConfig(ex))

/** Range, format, and ordering rules for a loaded configuration. */
object ConfigValidation:
  // Shared with RuntimeConfigValidation (Phase 10), hence package-private.
  private[config] val Bucket    = "^[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]$".r
  private val Region            = "^[a-z]{2}(-[a-z]+)+-[0-9]+$".r
  private val AccountId         = "^[0-9]{12}$".r
  private val Environment       = "^[a-z][a-z0-9-]*$".r
  private val IndexName         = "^[a-z0-9][a-z0-9-]*$".r
  private[config] val NoSpace   = "^\\S+$".r
  private[config] val SecretArn =
    "^arn:aws[a-z-]*:secretsmanager:[a-z0-9-]+:[0-9]{12}:secret:\\S+$".r
  private[config] val EnvVarName = "^[A-Z_][A-Z0-9_]*$".r

  def errors(c: ScholarChainConfig): Vector[ConfigError] =
    val b                                                      = Vector.newBuilder[ConfigError]
    def req(cond: Boolean, path: String, msg: => String): Unit =
      if !cond then b += ConfigError(path, msg)
    def matches(re: scala.util.matching.Regex, value: String, path: String, what: String): Unit =
      req(re.matches(value), path, s"'$path' must be $what, was '$value'")
    def atLeast(n: Long, min: Long, path: String): Unit =
      req(n >= min, path, s"'$path' must be >= $min, was $n")
    def prefix(p: String, path: String): Unit =
      req(
        !p.startsWith("/") && p.endsWith("/") && NoSpace.matches(p),
        path,
        s"'$path' must end with '/', not start with '/', and contain no spaces, was '$p'"
      )

    matches(
      Environment,
      c.application.environment,
      "application.environment",
      "lower-case [a-z0-9-]"
    )
    matches(Region, c.aws.region, "aws.region", "an AWS Region code such as xx-region-1")
    matches(AccountId, c.aws.accountId, "aws.account-id", "a 12-digit AWS account ID")

    val s = c.storage
    Seq(
      "storage.raw-bucket"       -> s.rawBucket,
      "storage.curated-bucket"   -> s.curatedBucket,
      "storage.graph-bucket"     -> s.graphBucket,
      "storage.rag-bucket"       -> s.ragBucket,
      "s3-vectors.vector-bucket" -> c.s3Vectors.vectorBucket
    ).foreach((p, v) => matches(Bucket, v, p, "a valid S3 bucket name"))
    prefix(s.rawPrefix, "storage.raw-prefix")
    prefix(s.curatedPrefix, "storage.curated-prefix")
    prefix(s.graphPrefix, "storage.graph-prefix")
    prefix(s.ragPrefix, "storage.rag-prefix")

    matches(NoSpace, c.neptune.endpoint, "neptune.endpoint", "a host name without spaces")
    req(
      c.neptune.port >= 1 && c.neptune.port <= 65535,
      "neptune.port",
      s"'neptune.port' must be in [1, 65535], was ${c.neptune.port}"
    )
    atLeast(c.neptune.queryTimeoutMs, 1, "neptune.query-timeout-ms")
    matches(NoSpace, c.dynamoDb.tablePrefix, "dynamodb.table-prefix", "a name without spaces")

    val ix = c.s3Vectors.indexes
    Seq(
      "s3-vectors.indexes.researchers"        -> ix.researchers,
      "s3-vectors.indexes.communities"        -> ix.communities,
      "s3-vectors.indexes.abstracts"          -> ix.abstracts,
      "s3-vectors.indexes.paths"              -> ix.paths,
      "s3-vectors.indexes.topic-institutions" -> ix.topicInstitutions
    ).foreach((p, v) => matches(IndexName, v, p, "a lower-case index name"))

    req(
      !c.openSearch.enabled || c.openSearch.endpoint.nonEmpty,
      "opensearch.endpoint",
      "Missing required configuration 'opensearch.endpoint' because opensearch.enabled = true: " +
        "set environment variable SCHOLARCHAIN_OPENSEARCH_ENDPOINT"
    )
    c.openSearch.endpoint.foreach(e =>
      matches(NoSpace, e, "opensearch.endpoint", "a host name without spaces")
    )
    // The value is never echoed: a mistakenly pasted secret must not reach logs.
    c.secrets.externalApiKeySecretArn.foreach(a =>
      req(
        SecretArn.matches(a),
        "secrets.external-api-key-secret-arn",
        "'secrets.external-api-key-secret-arn' must be a Secrets Manager secret ARN " +
          "(arn:aws:secretsmanager:<region>:<account>:secret:<name>); the value is not shown"
      )
    )

    b ++= entityResolutionErrors(c.entityResolution)

    val g = c.graph
    req(g.windows.nonEmpty, "graph.windows", "'graph.windows' must define at least one window")
    g.windows.zipWithIndex.foreach { (w, i) =>
      req(
        w.window.startYear <= w.window.endYear,
        s"graph.windows[$i]",
        s"window '${w.name}' start year ${w.window.startYear} exceeds end year ${w.window.endYear}"
      )
    }
    req(
      g.windows.map(_.name).distinct.size == g.windows.size,
      "graph.windows",
      "graph window names must be unique"
    )
    req(
      g.window(g.defaultWindow).nonEmpty,
      "graph.default-window",
      s"'graph.default-window' '${g.defaultWindow}' does not name a window in graph.windows"
    )
    atLeast(g.bridge.sampleSize, 1, "graph.bridge.sample-size")
    atLeast(g.community.maxIterations, 1, "graph.community.max-iterations")

    val rt = c.retrieval
    atLeast(rt.graphLimit, 1, "retrieval.graph-limit")
    atLeast(rt.vectorLimit, 1, "retrieval.vector-limit")
    atLeast(rt.maxPathDepth, 1, "retrieval.max-path-depth")
    atLeast(rt.contextTokenBudget, 1, "retrieval.context-token-budget")

    val o = c.operations
    atLeast(o.synchronousDeadlineMs, 1, "operations.synchronous-deadline-ms")
    atLeast(o.downstreamTimeoutMs, 1, "operations.downstream-timeout-ms")
    atLeast(o.maxWorkflowRetries, 0, "operations.max-workflow-retries")
    atLeast(o.maxConcurrentLlmCalls, 1, "operations.max-concurrent-llm-calls")
    b.result()

  /**
   * Range and ordering rules for the `entity-resolution` section, shared by `ConfigLoader.load` and
   * `ConfigLoader.loadEntityResolution`. Enforced ordering:
   * `0 <= reject-threshold < llm-band-min <= llm-band-max <= accept-threshold <= 1`. Also
   * `llm-max-calls` in `[0, EntityResolutionConfig.MaxLlmCallsLimit]`, and `adjudication-model-id`
   * required when `llm-max-calls > 0`. The adjudication provider and budget rules are listed at
   * `adjudicationErrors`.
   */
  def entityResolutionErrors(er: EntityResolutionConfig): Vector[ConfigError] =
    val b                                                      = Vector.newBuilder[ConfigError]
    def req(cond: Boolean, path: String, msg: => String): Unit =
      if !cond then b += ConfigError(path, msg)
    def unit(d: Double, path: String): Unit = unitInterval(d, path, b)

    unit(er.acceptThreshold, "entity-resolution.accept-threshold")
    unit(er.rejectThreshold, "entity-resolution.reject-threshold")
    unit(er.llmBandMin, "entity-resolution.llm-band-min")
    unit(er.llmBandMax, "entity-resolution.llm-band-max")
    req(
      er.rejectThreshold < er.acceptThreshold,
      "entity-resolution",
      s"reject-threshold ${er.rejectThreshold} must be below accept-threshold ${er.acceptThreshold}"
    )
    req(
      er.rejectThreshold < er.llmBandMin && er.llmBandMin <= er.llmBandMax &&
        er.llmBandMax <= er.acceptThreshold,
      "entity-resolution",
      "thresholds must satisfy reject-threshold < llm-band-min <= llm-band-max <= accept-threshold"
    )
    req(
      er.llmMaxCalls >= 0 && er.llmMaxCalls <= EntityResolutionConfig.MaxLlmCallsLimit,
      "entity-resolution.llm-max-calls",
      s"'entity-resolution.llm-max-calls' must be in [0, ${EntityResolutionConfig.MaxLlmCallsLimit}], " +
        s"was ${er.llmMaxCalls}"
    )
    er.adjudicationModelId.foreach(m =>
      matches(
        NoSpace,
        m,
        "entity-resolution.adjudication-model-id",
        "a model ID without spaces",
        b
      )
    )
    req(
      er.llmMaxCalls == 0 || er.adjudicationModelId.nonEmpty,
      "entity-resolution.adjudication-model-id",
      "Missing required configuration 'entity-resolution.adjudication-model-id' because " +
        s"entity-resolution.llm-max-calls = ${er.llmMaxCalls} > 0: set environment variable " +
        "SCHOLARCHAIN_ER_ADJUDICATION_MODEL_ID, or set llm-max-calls = 0 to disable LLM calls"
    )
    adjudicationErrors(er, b)
    b.result()

  /**
   * Adjudication provider and budget rules:
   *
   *   - `llm-max-calls > 0` requires a provider other than `none` (equivalently, `none` requires
   *     `llm-max-calls = 0`). A provider with `llm-max-calls = 0` is allowed and makes no call.
   *   - `bedrock.region` must look like an AWS Region code.
   *   - `anthropic.api-key-env` must look like an environment-variable name (`[A-Z_][A-Z0-9_]*`).
   *     The rejected value is never echoed, in case a key value was pasted in place of a name.
   *   - `llm-max-calls > 0` requires every cost-estimate key.
   *   - prices in `[0, MaxUsdPerMtokLimit]`, `max-run-usd` in `(0, MaxRunUsdLimit]`,
   *     `cost.max-output-tokens` in `[1, MaxOutputTokensLimit]`.
   *   - `llm-max-calls > 0` also requires both prices to be strictly greater than 0.
   *   - With `llm-max-calls = 0`, a complete set with a price of 0 is still accepted.
   */
  private def adjudicationErrors(
      er: EntityResolutionConfig,
      b: scala.collection.mutable.Builder[ConfigError, Vector[ConfigError]]
  ): Unit =
    def req(cond: Boolean, path: String, msg: => String): Unit =
      if !cond then b += ConfigError(path, msg)
    val providerPath = "entity-resolution.adjudication-provider"
    val callsText    = s"entity-resolution.llm-max-calls = ${er.llmMaxCalls} > 0"
    val adj          = er.adjudication
    req(
      er.llmMaxCalls <= 0 || adj.provider != AdjudicationProvider.Disabled,
      providerPath,
      s"'$providerPath' must be bedrock or anthropic because $callsText: " +
        "set environment variable SCHOLARCHAIN_ER_ADJUDICATION_PROVIDER, " +
        "or set llm-max-calls = 0 to disable LLM calls"
    )
    adj.provider match
      case AdjudicationProvider.Bedrock(region) =>
        matches(
          Region,
          region,
          "entity-resolution.bedrock.region",
          "an AWS Region code such as xx-region-1",
          b
        )
      case AdjudicationProvider.Anthropic(name) =>
        req(
          EnvVarName.matches(name),
          "entity-resolution.anthropic.api-key-env",
          "'entity-resolution.anthropic.api-key-env' must be the name of an " +
            "environment variable (upper-case letters, digits, and '_', not starting " +
            "with a digit), not a key value; the value is not shown"
        )
      case AdjudicationProvider.Disabled => ()
    adj.budget match
      case None =>
        if er.llmMaxCalls > 0 then
          ConfigLoader.AdjudicationBudgetKeys.foreach(k => b += missingBudgetKey(k, callsText))
      case Some(bu) =>
        b ++= budgetErrors(bu)
        if er.llmMaxCalls > 0 then b ++= zeroPriceErrors(bu, callsText)

  /**
   * With `llm-max-calls > 0`, a price of exactly 0 makes every worst-case cost 0, so the budget
   * would never limit a call. Negative and over-limit prices are reported by [[budgetErrors]]
   * instead, so a key gets one error. A price is not secret; the message names only the key.
   */
  private def zeroPriceErrors(bu: AdjudicationBudget, callsText: String): Vector[ConfigError] =
    Vector(
      "entity-resolution.cost.input-usd-per-mtok"  -> bu.inputUsdPerMtok,
      "entity-resolution.cost.output-usd-per-mtok" -> bu.outputUsdPerMtok
    ).collect {
      case (path, v) if v == 0 =>
        val env = ConfigLoader.EnvBindings.collectFirst { case (e, p) if p == path => e }
        ConfigError(
          path,
          s"'$path' must be greater than 0 because $callsText: a price of 0 makes the " +
            "worst-case cost 0, so the run budget would not limit any call. Enter the price " +
            "from the provider's published price list (environment variable " +
            s"${env.getOrElse("none")}), or set llm-max-calls = 0 to disable LLM calls"
        )
    }

  private def missingBudgetKey(path: String, callsText: String): ConfigError =
    val env = ConfigLoader.EnvBindings.collectFirst { case (e, p) if p == path => e }
    ConfigError(
      path,
      s"Missing required configuration '$path' because $callsText: every cost-estimate " +
        s"key (${ConfigLoader.AdjudicationBudgetKeys.mkString(", ")}) is needed for a " +
        "worst-case cost estimate before any call. Enter prices from the provider's " +
        s"published price list (environment variable ${env.getOrElse("none")}), " +
        "or set llm-max-calls = 0 to disable LLM calls"
    )

  private def budgetErrors(bu: AdjudicationBudget): Vector[ConfigError] =
    val b                                                      = Vector.newBuilder[ConfigError]
    def req(cond: Boolean, path: String, msg: => String): Unit =
      if !cond then b += ConfigError(path, msg)
    def price(v: BigDecimal, path: String): Unit =
      val max = AdjudicationBudget.MaxUsdPerMtokLimit
      req(v >= 0 && v <= max, path, s"'$path' must be in [0, $max], was $v")
    price(bu.inputUsdPerMtok, "entity-resolution.cost.input-usd-per-mtok")
    price(bu.outputUsdPerMtok, "entity-resolution.cost.output-usd-per-mtok")
    val maxRun    = AdjudicationBudget.MaxRunUsdLimit
    val maxTokens = AdjudicationBudget.MaxOutputTokensLimit
    req(
      bu.maxRunUsd > 0 && bu.maxRunUsd <= maxRun,
      "entity-resolution.cost.max-run-usd",
      s"'entity-resolution.cost.max-run-usd' must be > 0 and at most $maxRun " +
        s"(the project cost cap), was ${bu.maxRunUsd}"
    )
    req(
      bu.maxOutputTokens >= 1 && bu.maxOutputTokens <= maxTokens,
      "entity-resolution.cost.max-output-tokens",
      s"'entity-resolution.cost.max-output-tokens' must be in [1, $maxTokens], " +
        s"was ${bu.maxOutputTokens}"
    )
    b.result()

  /** The single [0, 1] rule for threshold values; NaN is rejected. */
  private def unitInterval(
      d: Double,
      path: String,
      b: scala.collection.mutable.Builder[ConfigError, Vector[ConfigError]]
  ): Unit =
    if d.isNaN || d < 0.0 || d > 1.0 then
      b += ConfigError(path, s"'$path' must be in [0, 1], was $d")

  private def matches(
      re: scala.util.matching.Regex,
      value: String,
      path: String,
      what: String,
      b: scala.collection.mutable.Builder[ConfigError, Vector[ConfigError]]
  ): Unit =
    if !re.matches(value) then b += ConfigError(path, s"'$path' must be $what, was '$value'")

  /**
   * Range and consistency rules for the `hadoop` section. Every numeric key has a lower bound and
   * an inclusive upper bound from [[HadoopConfig]] (`MaxBlockSizeLimit` and the others).
   */
  def hadoopErrors(h: HadoopConfig): Vector[ConfigError] =
    val b                                                      = Vector.newBuilder[ConfigError]
    def req(cond: Boolean, path: String, msg: => String): Unit =
      if !cond then b += ConfigError(path, msg)
    def within(n: Long, min: Long, max: Long, path: String): Unit =
      req(n >= min && n <= max, path, s"'$path' must be in [$min, $max], was $n")

    req(
      h.dblpRecordTypes.nonEmpty,
      "hadoop.dblp.record-types",
      "'hadoop.dblp.record-types' must select at least one DBLP record type"
    )
    req(
      h.dblpRecordTypes.distinct.size == h.dblpRecordTypes.size,
      "hadoop.dblp.record-types",
      "'hadoop.dblp.record-types' must not repeat a record type"
    )
    h.dblpRecordTypes.filterNot(HadoopConfig.KnownDblpRecordTypes.contains).foreach { t =>
      b += ConfigError(
        "hadoop.dblp.record-types",
        s"unknown DBLP record type '$t'; expected one of " +
          HadoopConfig.KnownDblpRecordTypes.toSeq.sorted.mkString(", ")
      )
    }
    within(
      h.blocking.maxBlockSize,
      2,
      HadoopConfig.MaxBlockSizeLimit,
      "hadoop.blocking.max-block-size"
    )
    within(
      h.teams.oversizeTeamThreshold,
      2,
      HadoopConfig.OversizeTeamThresholdLimit,
      "hadoop.teams.oversize-team-threshold"
    )
    req(
      h.reducers.contains(HadoopConfig.DefaultReducerKey),
      "hadoop.reducers.default",
      "Missing required configuration 'hadoop.reducers.default'"
    )
    h.reducers.toSeq
      .sortBy(_._1)
      .foreach((k, n) => within(n, 1, HadoopConfig.ReducersLimit, s"hadoop.reducers.$k"))
    req(
      HadoopConfig.CompressionCodecs.contains(h.intermediateCompressionCodec),
      "hadoop.intermediate-compression-codec",
      s"'hadoop.intermediate-compression-codec' must be one of " +
        s"${HadoopConfig.CompressionCodecs.toSeq.sorted.mkString(", ")}, " +
        s"was '${h.intermediateCompressionCodec}'"
    )
    within(
      h.rejects.maxExcerptChars,
      1,
      HadoopConfig.MaxExcerptCharsLimit,
      "hadoop.rejects.max-excerpt-chars"
    )
    b.result()
