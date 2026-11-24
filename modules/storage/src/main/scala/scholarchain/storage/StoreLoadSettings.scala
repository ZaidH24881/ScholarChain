package scholarchain.storage

import com.typesafe.config.{Config, ConfigException, ConfigFactory, ConfigParseOptions}
import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import scholarchain.core.config.ScholarChainRuntimeConfig

/** Operating values of `load-stores` and `verify-stores` (`scholarchain-store-load.conf`). */
final case class StoreLoadLimits(
    retry: RetrySettings,
    writeUnitsPerSecond: Int,
    readUnitsPerSecond: Int,
    neptuneMaxWaitMillis: Long,
    storeMaxMillis: Long,
    minPollIntervalMillis: Long,
    verifyResearcherId: String,
    verifyTopK: Int,
    verifyQueryTimeoutMillis: Int
)

object StoreLoadLimits:
  val Resource: String = "scholarchain-store-load.conf"

  /** Environment variable to key. A blank value counts as unset. */
  val EnvBindings: Vector[(String, String)] = Vector(
    "SCHOLARCHAIN_LOAD_WRITE_UNITS_PER_SECOND" -> "store-load.write-units-per-second",
    "SCHOLARCHAIN_LOAD_READ_UNITS_PER_SECOND"  -> "store-load.read-units-per-second",
    "SCHOLARCHAIN_LOAD_NEPTUNE_MAX_WAIT_MS"    -> "store-load.neptune-max-wait-ms",
    "SCHOLARCHAIN_LOAD_STORE_MAX_MS"           -> "store-load.store-max-ms",
    "SCHOLARCHAIN_VERIFY_RESEARCHER_ID"        -> "store-load.verify.researcher-id"
  )

  /** Contract sanity bounds, so a typo cannot configure an unbounded load. */
  val MaxUnitsPerSecond: Int      = 4000
  val MaxNeptuneWaitMillis: Long  = 4L * 3600L * 1000L
  val MaxStoreMillis: Long        = 12L * 3600L * 1000L
  val MaxPollIntervalMillis: Long = 60000L
  val MaxVerifyQueryMillis: Int   = 120000

  def load(env: Map[String, String]): Either[Vector[String], StoreLoadLimits] =
    try
      val overrides =
        EnvBindings.flatMap((n, p) => env.get(n).map(_.trim).filter(_.nonEmpty).map(p -> _)).toMap
      val strict = ConfigParseOptions.defaults().setAllowMissing(false)
      val c      = ConfigFactory
        .parseMap(overrides.asJava, "environment variables")
        .withFallback(ConfigFactory.parseResources(getClass.getClassLoader, Resource, strict))
        .resolve()
        .getConfig("store-load")
      val limits = read(c)
      val errs   = errors(limits)
      if errs.isEmpty then Right(limits) else Left(errs)
    catch case e: ConfigException => Left(Vector(s"$Resource: ${e.getMessage}"))

  private def read(c: Config): StoreLoadLimits = StoreLoadLimits(
    RetrySettings(
      c.getInt("retry.max-attempts"),
      c.getLong("retry.base-delay-ms"),
      c.getLong("retry.max-delay-ms"),
      c.getLong("retry.total-deadline-ms")
    ),
    c.getInt("write-units-per-second"),
    c.getInt("read-units-per-second"),
    c.getLong("neptune-max-wait-ms"),
    c.getLong("store-max-ms"),
    c.getLong("min-poll-interval-ms"),
    c.getString("verify.researcher-id").trim,
    c.getInt("verify.top-k"),
    c.getInt("verify.query-timeout-ms")
  )

  def errors(l: StoreLoadLimits): Vector[String] =
    def in(name: String, v: Long, lo: Long, hi: Long): Option[String] =
      Option.when(v < lo || v > hi)(s"store-load.$name must be in [$lo, $hi], was $v")
    RetrySettings.errors(l.retry, "store-load.retry") ++ Vector(
      in("write-units-per-second", l.writeUnitsPerSecond.toLong, 1, MaxUnitsPerSecond.toLong),
      in("read-units-per-second", l.readUnitsPerSecond.toLong, 1, MaxUnitsPerSecond.toLong),
      in("neptune-max-wait-ms", l.neptuneMaxWaitMillis, 1000, MaxNeptuneWaitMillis),
      in("store-max-ms", l.storeMaxMillis, 1000, MaxStoreMillis),
      in("min-poll-interval-ms", l.minPollIntervalMillis, 1, MaxPollIntervalMillis),
      in("verify.top-k", l.verifyTopK.toLong, 1, ServiceLimits.VectorQueryResultsPerPage.toLong),
      in(
        "verify.query-timeout-ms",
        l.verifyQueryTimeoutMillis.toLong,
        1000,
        MaxVerifyQueryMillis.toLong
      ),
      scholarchain.core.ResearcherId
        .validate(l.verifyResearcherId)
        .left
        .toOption
        .map(m => s"store-load.verify.researcher-id: $m")
    ).flatten

/** Storage settings built from the typed core runtime configuration (Phase 15). */
object StoreSettings:
  def storage(c: ScholarChainRuntimeConfig): Either[Vector[String], StorageSettings] =
    val s = c.storage
    StorageSettings.from(
      c.core,
      StorageExtraKeys(
        semanticContextPrefix = s.semanticContextPrefix,
        reportsBucket = s.reportsBucket,
        reportsPrefix = s.reportsPrefix,
        logsBucket = s.logsBucket,
        logsPrefix = s.logsPrefix,
        maxMetadataBytes = s.s3.maxMetadataBytes,
        listPageSize = s.s3.listPageSize,
        endpointOverride = s.aws.endpointOverride,
        apiCallTimeoutMillis = s.aws.apiCallTimeoutMs,
        apiCallAttemptTimeoutMillis = s.aws.apiCallAttemptTimeoutMs,
        connectionTimeoutMillis = s.aws.connectionTimeoutMs,
        socketTimeoutMillis = s.aws.socketTimeoutMs,
        retry = RetrySettings(
          s.retry.maxAttempts,
          s.retry.baseDelayMs,
          s.retry.maxDelayMs,
          s.retry.totalDeadlineMs
        ),
        batchWriteSize = c.dynamoDb.batchWriteSize,
        batchGetSize = c.dynamoDb.batchGetSize,
        maxItemBytes = c.dynamoDb.maxItemBytes,
        maxRejectsPerTable = c.dynamoDb.maxRejectsPerTable,
        querySessionTtlSeconds = c.dynamoDb.querySessionTtlSeconds,
        entityLinkCacheTtlSeconds = c.dynamoDb.entityLinkCacheTtlSeconds
      )
    )

  private def extra(
      c: ScholarChainRuntimeConfig
  ): Either[Vector[String], GraphVectorExtraKeys] =
    val l = c.neptuneLoader
    val v = c.s3Vectors
    (LoadParallelism.fromWire(l.parallelism), DistanceMetric.fromWire(v.distanceMetric)) match
      case (Right(p), Right(m)) =>
        Right(
          GraphVectorExtraKeys(
            neptuneLoaderRoleArn = l.iamRoleArn.getOrElse(""),
            neptuneFailOnError = l.failOnError,
            neptuneParallelism = p,
            neptuneQueueRequest = l.queueRequest,
            neptuneMaxQueuedJobs = l.maxQueuedJobs,
            neptuneMaxRejects = l.maxRejects,
            neptuneStatusPollIntervalMillis = l.statusPollIntervalMs,
            neptuneMaxStatusPolls = l.maxStatusPolls,
            vectorDimension = v.dimension,
            vectorDistanceMetric = m,
            vectorPutBatchSize = v.putBatchSize,
            vectorMaxRequestBytes = v.maxRequestBytes,
            vectorGetBatchSize = v.getBatchSize,
            vectorMinPutIntervalMillis = v.minPutIntervalMs,
            vectorMaxFilterableMetadataBytes = v.maxFilterableMetadataBytes,
            vectorMaxInValues = v.maxInValues,
            vectorMaxFilterConstraints = v.maxFilterConstraints,
            vectorMaxRejects = v.maxRejects,
            embeddingModelVersion = c.embedding.modelVersion,
            embeddingProvider = c.embedding.provider,
            vectorMaxMetadataListValues = v.maxMetadataListValues
          )
        )
      case (a, b) => Left(Vector(a, b).flatMap(_.left.toOption))

  /** Requires `neptune.loader.iam-role-arn` (the bulk loader only). */
  def neptune(c: ScholarChainRuntimeConfig): Either[Vector[String], NeptuneSettings] =
    extra(c).flatMap(GraphVectorSettings.neptune(c.core, _))

  def vectors(c: ScholarChainRuntimeConfig): Either[Vector[String], S3VectorsSettings] =
    extra(c).flatMap(GraphVectorSettings.s3Vectors(c.core, _))

  /**
   * The request-path retry policy: `services.resilience.*` within `operations.downstream-timeout-
   * ms` (never the loaders' `storage.retry.*`, whose deadline may be an hour).
   */
  def requestRetry(c: ScholarChainRuntimeConfig): RetrySettings = RetrySettings(
    c.services.resilience.retryMaxAttempts,
    c.services.resilience.retryBaseDelayMs,
    c.services.resilience.retryMaxDelayMs,
    c.core.operations.downstreamTimeoutMs.toLong
  )

  /** Client timeouts of the request path: the configured ones, at most the downstream timeout. */
  def requestClient(c: ScholarChainRuntimeConfig, s: AwsClientSettings): AwsClientSettings =
    val cap = c.core.operations.downstreamTimeoutMs.toLong
    s.copy(
      apiCallTimeoutMillis = math.min(cap, s.apiCallTimeoutMillis),
      apiCallAttemptTimeoutMillis = math.min(cap, s.apiCallAttemptTimeoutMillis),
      connectionTimeoutMillis = math.min(cap, s.connectionTimeoutMillis),
      socketTimeoutMillis = math.min(cap, s.socketTimeoutMillis)
    )

/**
 * Client-side pacing of one DynamoDB load, so the on-demand ceiling of a table (Terraform, 200
 * request units per second) throttles rarely and never long enough to exhaust the retries. Each
 * table has its own read and write budget. A call waits until the units of the table's earlier
 * calls are paid at the configured rate, then runs; its own units delay the next call. Units are
 * estimated as DynamoDB charges them: a write is `ceil(item bytes / 1 KB)`, a strongly consistent
 * read is 1 per key (4 KB; a missing key is charged too; larger items are under-counted, and the
 * retry policy absorbs the difference). Secondary indexes have their own ceilings.
 *
 * Batch calls started after `maxMillis` from construction fail with a final error, which bounds the
 * whole load; the small registry reads and writes are always allowed, so the load can still record
 * its end state. One loader thread uses an instance; the state is `synchronized` anyway.
 */
final class PacedKeyValueStore(
    inner: KeyValueStore,
    readUnitsPerSecond: Int,
    writeUnitsPerSecond: Int,
    maxMillis: Long,
    clock: Clock,
    sleeper: Sleeper
) extends KeyValueStore:
  private val deadline = clock.nowMillis() + maxMillis
  private val readyAt  = mutable.Map.empty[(String, Boolean), Double]

  private def pace(table: String, write: Boolean, units: Long): Unit = synchronized {
    val k    = (table, write)
    val wait = math.ceil(readyAt.getOrElse(k, 0.0) - clock.nowMillis().toDouble).toLong
    if wait > 0 then sleeper.sleep(wait)
    val rate  = if write then writeUnitsPerSecond else readUnitsPerSecond
    val start = math.max(readyAt.getOrElse(k, 0.0), clock.nowMillis().toDouble)
    readyAt(k) = start + units * 1000.0 / rate
  }

  private def bounded[A](f: => Either[StorageError, A]): Either[StorageError, A] =
    if clock.nowMillis() >= deadline then
      Left(
        StorageError
          .Unavailable("the DynamoDB load", s"not finished within $maxMillis ms; rerun it")
      )
    else f

  private def writeUnits(i: Item): Long = math.max(1L, (ItemSize.of(i) + 1023L) / 1024L)

  def queryIndex(table: String, q: IndexQuery): Either[StorageError, QueryPage] =
    inner.queryIndex(table, q)

  def put(table: String, item: Item, condition: Option[Condition]): Either[StorageError, Unit] =
    pace(table, true, writeUnits(item))
    inner.put(table, item, condition)

  def get(table: String, key: Item, consistent: Boolean): Either[StorageError, Option[Item]] =
    pace(table, false, 1L)
    inner.get(table, key, consistent)

  def batchWrite(table: String, items: Vector[Item]): Either[StorageError, Vector[Item]] =
    bounded {
      pace(table, true, items.map(writeUnits).sum)
      inner.batchWrite(table, items)
    }

  def batchGet(
      table: String,
      keys: Vector[Item],
      projection: Vector[String]
  ): Either[StorageError, BatchGetResult] =
    bounded {
      pace(table, false, keys.size.toLong)
      inner.batchGet(table, keys, projection)
    }

  def query(
      table: String,
      partition: (String, AttrValue),
      exclusiveStartKey: Option[Item],
      limit: Int,
      consistent: Boolean
  ): Either[StorageError, QueryPage] =
    inner.query(table, partition, exclusiveStartKey, limit, consistent)

/**
 * A total bound on the bulk load of one graph (the configured poll interval has no upper bound of
 * its own). The clock starts with the first submitted job; a status call after `maxWaitMillis`
 * fails with a final error, and no wait between polls runs past the bound.
 */
final class BoundedNeptuneLoad(
    inner: NeptuneBulkLoadPort,
    maxWaitMillis: Long,
    clock: Clock,
    innerSleeper: Sleeper
) extends NeptuneBulkLoadPort:
  private var started = Option.empty[Long]

  private def remaining: Long =
    started.fold(maxWaitMillis)(s => math.max(0L, s + maxWaitMillis - clock.nowMillis()))

  /** The poll sleeper: each wait is cut at the bound. */
  val sleeper: Sleeper = millis => innerSleeper.sleep(math.min(millis, remaining))

  private def late = Left(
    StorageError.Unavailable("the Neptune bulk load", s"not finished within $maxWaitMillis ms")
  )

  def startLoad(request: NeptuneLoadRequest): Either[StorageError, String] =
    if started.isEmpty then started = Some(clock.nowMillis())
    if remaining == 0L then late else inner.startLoad(request)

  def loadStatus(loadId: String): Either[StorageError, LoaderJobState] =
    if remaining == 0L then late else inner.loadStatus(loadId)
