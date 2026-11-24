package scholarchain.storage.aws

import scala.util.control.NonFatal
import scholarchain.core.config.ScholarChainRuntimeConfig
import scholarchain.storage.*

/**
 * Settings of the hybrid AWS reads. `storage.retry` and `storage.aws` are the request-path bounds.
 */
final case class AwsReadSettings(
    storage: StorageSettings,
    neptuneEndpoint: String,
    neptunePort: Int,
    queryTimeoutMillis: Int,
    graphLimit: Int,
    maxPathDepth: Int,
    vectors: S3VectorsSettings,
    reads: RuntimeReadSettings
)

object AwsReadSettings:
  /** From the core runtime configuration; needs no Neptune loader role. */
  def from(c: ScholarChainRuntimeConfig): Either[Vector[String], AwsReadSettings] =
    for
      st <- StoreSettings.storage(c)
      v  <- StoreSettings.vectors(c)
      s = AwsReadSettings(
        st.copy(
          aws = StoreSettings.requestClient(c, st.aws),
          retry = StoreSettings.requestRetry(c)
        ),
        c.core.neptune.endpoint,
        c.core.neptune.port,
        c.core.neptune.queryTimeoutMs,
        c.core.retrieval.graphLimit,
        c.core.retrieval.maxPathDepth,
        v,
        RuntimeReadSettings(
          c.reads.maxPathResults,
          c.reads.analyticsMaxQueryPages,
          c.reads.maxWindowsPerResearcher,
          c.reads.maxLookupsPerCall,
          c.reads.maxRankResults
        )
      )
      out <- errors(s) match
        case es if es.isEmpty => Right(s)
        case es               => Left(es)
    yield out

  def errors(s: AwsReadSettings): Vector[String] =
    StorageSettings.errors(s.storage) ++ GraphVectorSettings.s3VectorsErrors(s.vectors) ++
      RuntimeReadSettings.errors(s.reads, s.graphLimit) ++ Vector(
        Option.when(s.neptuneEndpoint == null || s.neptuneEndpoint.trim.isEmpty)(
          "neptune.endpoint must not be blank"
        ),
        Option.when(s.neptunePort < 1 || s.neptunePort > 65535)(
          "neptune.port must be in [1, 65535]"
        ),
        Option.when(s.queryTimeoutMillis < 1)("neptune.query-timeout-ms must be >= 1"),
        Option.when(s.graphLimit < 1 || s.graphLimit > GraphVectorSettings.MaxGraphLimit)(
          s"retrieval.graph-limit must be in [1, ${GraphVectorSettings.MaxGraphLimit}]"
        ),
        Option.when(s.maxPathDepth < 1 || s.maxPathDepth > GraphVectorSettings.MaxPathDepthLimit)(
          s"retrieval.max-path-depth must be in [1, ${GraphVectorSettings.MaxPathDepthLimit}]"
        )
      ).flatten

/**
 * The hybrid AWS read surface (Phase 15, prep-interfaces section 4): the graph from Neptune, vector
 * search and stored vectors from S3 Vectors, and semantic-context documents from S3. Analytics,
 * identity, and audit stay with the baked run. The pointers and load states come from the DynamoDB
 * artifact registry, and '''every''' read requires the store to serve exactly `runId`, the baked
 * run, in a COMPLETE load (`NoActiveRun`, `RunNotComplete`, or `RunMismatch` otherwise).
 *
 * Only port and reader types are reachable. Every store is wrapped read-only, and no loader,
 * writer, or bulk-load client exists behind this class.
 */
final class AwsReads private (
    val runId: String,
    val graph: GraphReader,
    val vectorSearch: VectorSearch,
    val storedVectors: StoredVectors,
    val semanticContext: SemanticContextStore,
    val pointers: ActiveRunPointers,
    reads: RuntimeReadSettings,
    graphLimit: Int,
    indexNames: Vector[String],
    closing: Vector[AutoCloseable]
) extends AutoCloseable:

  /**
   * Composed reads over the Neptune graph and the baked `analytics`. Each call agrees on one run:
   * the graph's (these pointers, only [[runId]]) and the analytics reads' own.
   */
  def collaboration(analytics: AnalyticsReads): CollaborationReads =
    CollaborationReads(graph, analytics, reads, graphLimit)

  /** Every store still serves [[runId]] (for readiness), or the fail-closed error. */
  def ready(): Either[StorageError, Unit] = AwsReads.served(pointers, indexNames)

  def close(): Unit = AwsReads.closeAll(closing)

object AwsReads:
  /**
   * Open over the AWS adapters with the default credentials chain. `bakedRunId` is the run of the
   * verified baked data. Fails closed, opening nothing, when a pointer is missing, a load is not
   * COMPLETE, or a store serves another run. Reads only.
   */
  def open(
      settings: AwsReadSettings,
      bakedRunId: String,
      clock: Clock = Clock.system,
      sleeper: Sleeper = Sleeper.thread
  ): Either[StorageError, AwsReads] =
    val errs = AwsReadSettings.errors(settings)
    if errs.nonEmpty then Left(StorageError.Invalid(errs.mkString("; ")))
    else
      var opened                             = Vector.empty[AutoCloseable]
      def track[A <: AutoCloseable](a: A): A =
        opened :+= a
        a
      try
        val credentials = AwsClients.defaultCredentials()
        val aws         = settings.storage.aws
        val dynamo      = track(AwsClients.dynamoDb(aws, credentials))
        val s3          = track(AwsClients.s3(aws, credentials))
        val vectors     = track(AwsClients.s3Vectors(aws, credentials))
        val neptune     = track(
          AwsClients.neptuneData(
            // the query timeout is the request bound of a graph read (N5)
            aws.copy(
              apiCallTimeoutMillis = settings.queryTimeoutMillis.toLong,
              apiCallAttemptTimeoutMillis = settings.queryTimeoutMillis.toLong,
              socketTimeoutMillis = settings.queryTimeoutMillis.toLong
            ),
            settings.neptuneEndpoint,
            settings.neptunePort,
            credentials
          )
        )
        val out = over(
          settings,
          bakedRunId,
          DynamoDbKeyValueStore(dynamo),
          S3ObjectStore(s3),
          S3VectorsStore(vectors),
          NeptuneOpenCypherPort(neptune, settings.queryTimeoutMillis),
          clock,
          sleeper,
          opened
        )
        if out.isLeft then closeAll(opened)
        out
      catch
        case NonFatal(e) =>
          closeAll(opened)
          Left(StorageError.Unavailable("the AWS reads", e.getClass.getSimpleName))

  /** The same composition over any ports (tests use the fakes). */
  private[storage] def over(
      settings: AwsReadSettings,
      bakedRunId: String,
      keyValues: KeyValueStore,
      objects: ObjectStore,
      vectors: VectorReader,
      openCypher: OpenCypherPort,
      clock: Clock,
      sleeper: Sleeper,
      closing: Vector[AutoCloseable]
  ): Either[StorageError, AwsReads] =
    val st       = settings.storage
    val retrier  = Retrier(st.retry, clock, sleeper, java.util.Random())
    val names    = TableNames(st.dynamoDb.tablePrefix)
    val kv       = ReadOnlyKeyValueStore(keyValues)
    val pointers = ActiveRunPointers(kv, names, retrier, clock, Some(bakedRunId))
    val indexes  = VectorIndexSpecs.all(settings.vectors).map(_.indexName)
    for
      _ <- scholarchain.core.RunId.validate(bakedRunId).left.map(StorageError.Invalid(_))
      _ <- served(pointers, indexes)
    yield new AwsReads(
      bakedRunId,
      GraphReader(
        openCypher,
        CypherQueries(settings.graphLimit, settings.maxPathDepth),
        pointers,
        retrier
      ),
      VectorSearch(vectors, settings.vectors, pointers, retrier),
      StoredVectors(vectors, settings.vectors, pointers, retrier),
      SemanticContextStore(WriteOnceObjects(ReadOnlyObjects(objects), st.s3, retrier), st.s3),
      pointers,
      settings.reads,
      settings.graphLimit,
      indexes,
      closing
    )

  /** The graph, the vector manifest, and every index serve the expected run. */
  private def served(p: ActiveRunPointers, indexes: Vector[String]): Either[StorageError, Unit] =
    (Vector(RunTarget.Neptune, RunTarget.VectorManifest) ++ indexes.map(RunTarget.vectorIndex))
      .foldLeft[Either[StorageError, Unit]](Right(()))((acc, t) =>
        acc.flatMap(_ => p.served(t).map(_ => ()))
      )

  private def closeAll(cs: Vector[AutoCloseable]): Unit =
    cs.foreach(c =>
      try c.close()
      catch case NonFatal(_) => ()
    )

/**
 * The request-record store over DynamoDB (Phase 15, prep-interfaces section 3), with the
 * request-path retry and timeout bounds. Opening makes no call.
 */
final class AwsRequestRecords private (val store: RequestRecordStore, client: AutoCloseable)
    extends AutoCloseable:
  def close(): Unit = client.close()

object AwsRequestRecords:
  def open(
      c: ScholarChainRuntimeConfig,
      ttlSeconds: Long,
      clock: Clock = Clock.system,
      sleeper: Sleeper = Sleeper.thread
  ): Either[StorageError, AwsRequestRecords] =
    val settings = RequestRecordSettings(
      ttlSeconds,
      math.min(c.dynamoDb.maxItemBytes, RequestRecordSettings.MaxItemBytesLimit)
    )
    val retry = StoreSettings.requestRetry(c)
    val errs  = RequestRecordSettings.errors(settings) ++
      RetrySettings.errors(retry, "services.resilience")
    for
      _  <- Either.cond(errs.isEmpty, (), StorageError.Invalid(errs.mkString("; ")))
      st <- StoreSettings
        .storage(c)
        .left
        .map(es => StorageError.Invalid(es.mkString("; ")))
      out <-
        try
          val client = AwsClients.dynamoDb(
            StoreSettings.requestClient(c, st.aws),
            AwsClients.defaultCredentials()
          )
          Right(
            new AwsRequestRecords(
              RequestRecordStore(
                DynamoDbKeyValueStore(client),
                TableNames(st.dynamoDb.tablePrefix),
                settings,
                clock,
                Retrier(retry, clock, sleeper, java.util.Random())
              ),
              client
            )
          )
        catch
          case NonFatal(e) =>
            Left(StorageError.Unavailable("the request records", e.getClass.getSimpleName))
    yield out
