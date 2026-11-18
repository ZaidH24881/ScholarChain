package scholarchain.storage

import scholarchain.core.config.ScholarChainConfig

/** A bucket and a key prefix (empty, or ending in `/` without a leading `/`). */
final case class S3Location(bucket: String, prefix: String)

/** The six ordinary S3 areas (prompt item 1). */
enum S3Area(val wire: String):
  case Raw             extends S3Area("raw")
  case Curated         extends S3Area("curated")
  case Graph           extends S3Area("graph")
  case SemanticContext extends S3Area("semantic-context")
  case Reports         extends S3Area("reports")
  case Logs            extends S3Area("logs")

/**
 * @param maxMetadataBytes
 *   bound on the user-defined metadata of one object (key and value bytes). The S3 metadata size
 *   limit is not in `service-limits.md`, so the bound is configured and must be confirmed against
 *   the documentation before it is relied on.
 */
final case class S3Settings(
    raw: S3Location,
    curated: S3Location,
    graph: S3Location,
    semanticContext: S3Location,
    reports: S3Location,
    logs: S3Location,
    maxMetadataBytes: Int,
    listPageSize: Int
):
  def location(area: S3Area): S3Location = area match
    case S3Area.Raw             => raw
    case S3Area.Curated         => curated
    case S3Area.Graph           => graph
    case S3Area.SemanticContext => semanticContext
    case S3Area.Reports         => reports
    case S3Area.Logs            => logs

/**
 * DynamoDB settings.
 *
 * @param tablePrefix
 *   physical table name = `tablePrefix + logical name` ([[TableNames]])
 * @param batchWriteSize
 *   items per `BatchWriteItem`, in `[1, 25]` (D1)
 * @param batchGetSize
 *   keys per `BatchGetItem`, in `[1, 100]` (D1)
 * @param maxItemBytes
 *   item bound, at most 400 KB (D1); items above it are rejected, never written
 * @param maxRejectsPerTable
 *   a table load fails once it has more rejects than this
 * @param querySessionTtlSeconds
 *   lifetime of a `QuerySession` item (TTL attribute `expiresAt`)
 * @param entityLinkCacheTtlSeconds
 *   lifetime of an `EntityLinkCache` item (TTL attribute `expiresAt`)
 */
final case class DynamoDbSettings(
    tablePrefix: String,
    batchWriteSize: Int,
    batchGetSize: Int,
    maxItemBytes: Long,
    maxRejectsPerTable: Int,
    querySessionTtlSeconds: Long,
    entityLinkCacheTtlSeconds: Long
)

/** SDK client settings: Region from core `aws.region`; the rest from storage configuration. */
final case class AwsClientSettings(
    region: String,
    endpointOverride: Option[String],
    apiCallTimeoutMillis: Long,
    apiCallAttemptTimeoutMillis: Long,
    connectionTimeoutMillis: Long,
    socketTimeoutMillis: Long
)

/** Every storage setting. No field has a default; values come from configuration only. */
final case class StorageSettings(
    aws: AwsClientSettings,
    s3: S3Settings,
    dynamoDb: DynamoDbSettings,
    retry: RetrySettings
)

/**
 * The storage keys that the core configuration contract (`ScholarChainConfig`) does not have yet.
 * The caller supplies them until domain-engineer adds them to core; [[StorageSettings.from]] joins
 * them with the core values. HOCON names are listed in [[StorageSettings.MissingCoreKeys]].
 */
final case class StorageExtraKeys(
    semanticContextPrefix: String,
    reportsBucket: String,
    reportsPrefix: String,
    logsBucket: String,
    logsPrefix: String,
    maxMetadataBytes: Int,
    listPageSize: Int,
    endpointOverride: Option[String],
    apiCallTimeoutMillis: Long,
    apiCallAttemptTimeoutMillis: Long,
    connectionTimeoutMillis: Long,
    socketTimeoutMillis: Long,
    retry: RetrySettings,
    batchWriteSize: Int,
    batchGetSize: Int,
    maxItemBytes: Long,
    maxRejectsPerTable: Int,
    querySessionTtlSeconds: Long,
    entityLinkCacheTtlSeconds: Long
)

object StorageSettings:

  /**
   * Proposed core configuration keys for every [[StorageExtraKeys]] field, in field order, for a
   * domain-engineer change to `ScholarChainConfig` and `scholarchain-reference.conf`.
   */
  val MissingCoreKeys: Vector[(String, String)] = Vector(
    "semanticContextPrefix"       -> "storage.semantic-context-prefix",
    "reportsBucket"               -> "storage.reports-bucket",
    "reportsPrefix"               -> "storage.reports-prefix",
    "logsBucket"                  -> "storage.logs-bucket",
    "logsPrefix"                  -> "storage.logs-prefix",
    "maxMetadataBytes"            -> "storage.s3.max-metadata-bytes",
    "listPageSize"                -> "storage.s3.list-page-size",
    "endpointOverride"            -> "storage.aws.endpoint-override",
    "apiCallTimeoutMillis"        -> "storage.aws.api-call-timeout-ms",
    "apiCallAttemptTimeoutMillis" -> "storage.aws.api-call-attempt-timeout-ms",
    "connectionTimeoutMillis"     -> "storage.aws.connection-timeout-ms",
    "socketTimeoutMillis"         -> "storage.aws.socket-timeout-ms",
    "retry"          -> "storage.retry.{max-attempts,base-delay-ms,max-delay-ms,total-deadline-ms}",
    "batchWriteSize" -> "dynamodb.batch-write-size",
    "batchGetSize"   -> "dynamodb.batch-get-size",
    "maxItemBytes"   -> "dynamodb.max-item-bytes",
    "maxRejectsPerTable"        -> "dynamodb.max-rejects-per-table",
    "querySessionTtlSeconds"    -> "dynamodb.query-session-ttl-seconds",
    "entityLinkCacheTtlSeconds" -> "dynamodb.entity-link-cache-ttl-seconds"
  )

  /**
   * Join the core configuration with the missing keys. Raw, curated, and graph locations come from
   * core `storage`; the semantic-context area uses core `storage.rag-bucket` with its own prefix.
   */
  def from(
      core: ScholarChainConfig,
      extra: StorageExtraKeys
  ): Either[Vector[String], StorageSettings] =
    val st       = core.storage
    val settings = StorageSettings(
      aws = AwsClientSettings(
        region = core.aws.region,
        endpointOverride = extra.endpointOverride,
        apiCallTimeoutMillis = extra.apiCallTimeoutMillis,
        apiCallAttemptTimeoutMillis = extra.apiCallAttemptTimeoutMillis,
        connectionTimeoutMillis = extra.connectionTimeoutMillis,
        socketTimeoutMillis = extra.socketTimeoutMillis
      ),
      s3 = S3Settings(
        raw = S3Location(st.rawBucket, st.rawPrefix),
        curated = S3Location(st.curatedBucket, st.curatedPrefix),
        graph = S3Location(st.graphBucket, st.graphPrefix),
        semanticContext = S3Location(st.ragBucket, extra.semanticContextPrefix),
        reports = S3Location(extra.reportsBucket, extra.reportsPrefix),
        logs = S3Location(extra.logsBucket, extra.logsPrefix),
        maxMetadataBytes = extra.maxMetadataBytes,
        listPageSize = extra.listPageSize
      ),
      dynamoDb = DynamoDbSettings(
        tablePrefix = core.dynamoDb.tablePrefix,
        batchWriteSize = extra.batchWriteSize,
        batchGetSize = extra.batchGetSize,
        maxItemBytes = extra.maxItemBytes,
        maxRejectsPerTable = extra.maxRejectsPerTable,
        querySessionTtlSeconds = extra.querySessionTtlSeconds,
        entityLinkCacheTtlSeconds = extra.entityLinkCacheTtlSeconds
      ),
      retry = extra.retry
    )
    val errs = errors(settings)
    if errs.isEmpty then Right(settings) else Left(errs)

  private val PrefixPattern      = "^([^/\\s][^\\s]*/)?$".r
  private val TablePrefixPattern = "^[A-Za-z0-9_.-]*$".r

  def errors(s: StorageSettings): Vector[String] =
    def location(name: String, l: S3Location): Vector[String] =
      Vector(
        Option.when(l.bucket == null || l.bucket.trim.isEmpty)(s"$name bucket must not be blank"),
        Option.when(l.prefix == null || !PrefixPattern.matches(l.prefix))(
          s"$name prefix must be empty or end in '/' without a leading '/', was '${l.prefix}'"
        )
      ).flatten
    val d = s.dynamoDb
    val a = s.aws
    S3Area.values.toVector.flatMap(ar => location(s"storage.${ar.wire}", s.s3.location(ar))) ++
      Vector(
        Option.when(s.s3.maxMetadataBytes < 1)("storage.s3.max-metadata-bytes must be >= 1"),
        Option.when(s.s3.listPageSize < 1)("storage.s3.list-page-size must be >= 1"),
        Option.when(a.region == null || a.region.trim.isEmpty)("aws.region must not be blank"),
        Option.when(a.endpointOverride.exists(_.trim.isEmpty))(
          "storage.aws.endpoint-override must not be blank when set"
        ),
        Option.when(a.apiCallTimeoutMillis < 1)("storage.aws.api-call-timeout-ms must be >= 1"),
        Option.when(
          a.apiCallAttemptTimeoutMillis < 1 || a.apiCallAttemptTimeoutMillis > a.apiCallTimeoutMillis
        )("storage.aws.api-call-attempt-timeout-ms must be in [1, api-call-timeout-ms]"),
        Option.when(a.connectionTimeoutMillis < 1)(
          "storage.aws.connection-timeout-ms must be >= 1"
        ),
        Option.when(a.socketTimeoutMillis < 1)("storage.aws.socket-timeout-ms must be >= 1"),
        Option.when(d.tablePrefix == null || !TablePrefixPattern.matches(d.tablePrefix))(
          s"dynamodb.table-prefix may hold only A-Z a-z 0-9 _ - . (D1), was '${d.tablePrefix}'"
        ),
        Option.when(
          d.batchWriteSize < 1 || d.batchWriteSize > ServiceLimits.DynamoDbBatchWriteMaxItems
        )(
          s"dynamodb.batch-write-size must be in [1, ${ServiceLimits.DynamoDbBatchWriteMaxItems}] (D1)"
        ),
        Option.when(d.batchGetSize < 1 || d.batchGetSize > ServiceLimits.DynamoDbBatchGetMaxItems)(
          s"dynamodb.batch-get-size must be in [1, ${ServiceLimits.DynamoDbBatchGetMaxItems}] (D1)"
        ),
        Option.when(d.maxItemBytes < 1 || d.maxItemBytes > ServiceLimits.DynamoDbMaxItemBytes)(
          s"dynamodb.max-item-bytes must be in [1, ${ServiceLimits.DynamoDbMaxItemBytes}] (D1)"
        ),
        Option.when(d.maxRejectsPerTable < 0)("dynamodb.max-rejects-per-table must be >= 0"),
        Option.when(d.querySessionTtlSeconds < 1)(
          "dynamodb.query-session-ttl-seconds must be >= 1"
        ),
        Option.when(d.entityLinkCacheTtlSeconds < 1)(
          "dynamodb.entity-link-cache-ttl-seconds must be >= 1"
        )
      ).flatten ++ RetrySettings.errors(s.retry, "storage.retry")

/**
 * Physical DynamoDB table names: `tablePrefix + logical name`, as the core `DynamoDbLoadSpec`
 * documents ("configuration maps it to the physical table, for example through
 * dynamodb.table-prefix"). Logical names are code contracts (runtime tables) or manifest values
 * (Spark tables); the prefix, and so every physical name, comes from configuration.
 */
final class TableNames(prefix: String):
  private val Pattern = ServiceLimits.DynamoDbTableNamePattern.r

  def physical(logical: String): Either[String, String] =
    val name = prefix + logical
    if Pattern.matches(name) then Right(name)
    else
      Left(
        s"physical table name '$name' violates the D1 table name rules (3 to 255 of A-Z a-z 0-9 _ - .)"
      )
