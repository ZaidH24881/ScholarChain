package scholarchain.storage.aws

import java.net.URI
import java.time.Duration
import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal
import scholarchain.storage.*
import software.amazon.awssdk.auth.credentials.{AwsCredentialsProvider, DefaultCredentialsProvider}
import software.amazon.awssdk.awscore.exception.AwsServiceException
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration
import software.amazon.awssdk.core.exception.{
  ApiCallAttemptTimeoutException,
  ApiCallTimeoutException,
  SdkClientException
}
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model as ddb
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model as s3m

/**
 * Builds the synchronous SDK clients. Every client uses `UrlConnectionHttpClient` (the only HTTP
 * client on the classpath, work order 01), the configured Region, timeouts and optional endpoint,
 * and the SDK's own retries switched off (`AwsRetryStrategy.doNotRetry()`), so [[Retrier]] is the
 * one retry bound. Credentials come from the provider the caller passes (the default chain at
 * runtime; a named profile only in the `AwsLive` tests); none are configured.
 */
object AwsClients:
  def defaultCredentials(): AwsCredentialsProvider = DefaultCredentialsProvider.builder().build()

  private def http(s: AwsClientSettings) =
    UrlConnectionHttpClient
      .builder()
      .connectionTimeout(Duration.ofMillis(s.connectionTimeoutMillis))
      .socketTimeout(Duration.ofMillis(s.socketTimeoutMillis))
      .build()

  private def overrides(s: AwsClientSettings) =
    ClientOverrideConfiguration
      .builder()
      .apiCallTimeout(Duration.ofMillis(s.apiCallTimeoutMillis))
      .apiCallAttemptTimeout(Duration.ofMillis(s.apiCallAttemptTimeoutMillis))
      .retryStrategy(AwsRetryStrategy.doNotRetry())
      .build()

  def s3(s: AwsClientSettings, credentials: AwsCredentialsProvider): S3Client =
    val b = S3Client
      .builder()
      .httpClient(http(s))
      .region(Region.of(s.region))
      .credentialsProvider(credentials)
      .overrideConfiguration(overrides(s))
    s.endpointOverride.foreach(e => b.endpointOverride(URI.create(e)))
    b.build()

  def dynamoDb(s: AwsClientSettings, credentials: AwsCredentialsProvider): DynamoDbClient =
    val b = DynamoDbClient
      .builder()
      .httpClient(http(s))
      .region(Region.of(s.region))
      .credentialsProvider(credentials)
      .overrideConfiguration(overrides(s))
    s.endpointOverride.foreach(e => b.endpointOverride(URI.create(e)))
    b.build()

  def s3Vectors(
      s: AwsClientSettings,
      credentials: AwsCredentialsProvider
  ): software.amazon.awssdk.services.s3vectors.S3VectorsClient =
    val b = software.amazon.awssdk.services.s3vectors.S3VectorsClient
      .builder()
      .httpClient(http(s))
      .region(Region.of(s.region))
      .credentialsProvider(credentials)
      .overrideConfiguration(overrides(s))
    s.endpointOverride.foreach(e => b.endpointOverride(URI.create(e)))
    b.build()

  /**
   * The Neptune data client of the cluster endpoint `https://<endpoint>:<port>` (N4, N5). Requests
   * are SigV4-signed by the SDK (IAM database authentication; unsigned requests get 403, N4). The
   * runtime uses it with read-only credentials for [[NeptuneOpenCypherPort]]; only the loader role
   * uses it for [[NeptuneBulkLoadAdapter]].
   */
  def neptuneData(
      s: AwsClientSettings,
      endpoint: String,
      port: Int,
      credentials: AwsCredentialsProvider
  ): software.amazon.awssdk.services.neptunedata.NeptunedataClient =
    software.amazon.awssdk.services.neptunedata.NeptunedataClient
      .builder()
      .httpClient(http(s))
      .region(Region.of(s.region))
      .credentialsProvider(credentials)
      .overrideConfiguration(overrides(s))
      .endpointOverride(URI.create(s"https://$endpoint:$port"))
      .build()

/** Translation of SDK exceptions into [[StorageError]] through [[ErrorClassifier]]. */
object AwsErrors:
  private def isTimeout(t: Throwable): Boolean =
    Iterator.iterate(t)(_.getCause).takeWhile(_ != null).exists {
      case _: java.net.SocketTimeoutException => true
      case _: java.io.IOException             => true
      case e                                  => e.getClass.getSimpleName.contains("Timeout")
    }

  private def code(e: AwsServiceException): String =
    Option(e.awsErrorDetails()).flatMap(d => Option(d.errorCode())).getOrElse("")

  private def detail(t: Throwable): String =
    Option(t.getMessage).getOrElse(t.getClass.getSimpleName)

  def s3(t: Throwable, bucket: String, key: String, isPut: Boolean): StorageError = t match
    case e: AwsServiceException =>
      ErrorClassifier.s3(e.statusCode(), code(e), detail(e), bucket, key, isPut)
    case e: SdkClientException if isTimeout(e) => StorageError.Timeout(Service.S3, detail(e))
    case e => StorageError.Unexpected(Service.S3, 0, e.getClass.getSimpleName, detail(e))

  def dynamoDb(t: Throwable, table: String): StorageError = t match
    case e: AwsServiceException =>
      ErrorClassifier.dynamoDb(e.statusCode(), code(e), detail(e), table)
    case e: SdkClientException if isTimeout(e) => StorageError.Timeout(Service.DynamoDb, detail(e))
    case e => StorageError.Unexpected(Service.DynamoDb, 0, e.getClass.getSimpleName, detail(e))

  def s3Vectors(t: Throwable): StorageError = t match
    case e: software.amazon.awssdk.services.s3vectors.model.ValidationException =>
      val fields =
        if e.hasFieldList then
          e.fieldList().asScala.map(f => s"${f.path()}: ${f.message()}").mkString("; ")
        else ""
      ErrorClassifier.s3Vectors(e.statusCode(), code(e), s"${detail(e)} [$fields]")
    case e: AwsServiceException => ErrorClassifier.s3Vectors(e.statusCode(), code(e), detail(e))
    case e: SdkClientException if isTimeout(e) => StorageError.Timeout(Service.S3Vectors, detail(e))
    case e => StorageError.Unexpected(Service.S3Vectors, 0, e.getClass.getSimpleName, detail(e))

  /**
   * True when the cause chain shows the connection was never established, so the request provably
   * never reached the server: connection refused (`ConnectException`), an unknown host, or no route
   * to the host. `UrlConnectionHttpClient` (the only HTTP client here) reports a connect timeout
   * and a read timeout as the same `SocketTimeoutException`, so a socket timeout is not in this
   * set: it may have been a request Neptune is still running. A reset or any other I/O error is not
   * either.
   */
  private def neverConnected(t: Throwable): Boolean =
    Iterator.iterate(t)(_.getCause).takeWhile(_ != null).exists {
      case _: java.net.ConnectException       => true
      case _: java.net.UnknownHostException   => true
      case _: java.net.NoRouteToHostException => true
      case _                                  => false
    }

  /**
   * Neptune (B03-9). The runtime bound of a query is one query timeout (the request's API call
   * timeout), so once a request may have reached Neptune a client-side failure is '''final''': an
   * `ApiCallTimeoutException` or `ApiCallAttemptTimeoutException` (the server may still be running
   * the query), a read timeout, and a response that fails after the status line (a reset or other
   * `IOException`, N4) are reported as [[StorageError.Unexpected]], never retried and never turned
   * into a partial result. Only a failure to connect ([[neverConnected]]), where the request
   * provably never reached Neptune, is a retryable [[StorageError.Timeout]].
   */
  def neptune(t: Throwable): StorageError = t match
    case e: AwsServiceException     => ErrorClassifier.neptune(e.statusCode(), code(e), detail(e))
    case e: ApiCallTimeoutException =>
      StorageError.Unexpected(Service.Neptune, 0, "ApiCallTimeout", detail(e))
    case e: ApiCallAttemptTimeoutException =>
      StorageError.Unexpected(Service.Neptune, 0, "ApiCallAttemptTimeout", detail(e))
    case e: SdkClientException if neverConnected(e) =>
      StorageError.Timeout(Service.Neptune, s"connection not established: ${detail(e)}")
    case e => StorageError.Unexpected(Service.Neptune, 0, e.getClass.getSimpleName, detail(e))

/** [[ObjectStore]] over the S3 sync client. Single attempt per call; never throws. */
final class S3ObjectStore(client: S3Client) extends ObjectStore with ObjectCleanup:

  def putIfAbsent(
      bucket: String,
      key: String,
      bytes: Array[Byte],
      metadata: Map[String, String]
  ): Either[StorageError, Unit] =
    try
      val req = s3m.PutObjectRequest
        .builder()
        .bucket(bucket)
        .key(key)
        .ifNoneMatch("*")
        .metadata(metadata.asJava)
        .checksumAlgorithm(s3m.ChecksumAlgorithm.SHA256)
        .build()
      client.putObject(req, RequestBody.fromBytes(bytes))
      Right(())
    catch case NonFatal(e) => Left(AwsErrors.s3(e, bucket, key, isPut = true))

  def get(bucket: String, key: String): Either[StorageError, Option[StoredObject]] =
    try
      val resp =
        client.getObjectAsBytes(s3m.GetObjectRequest.builder().bucket(bucket).key(key).build())
      val md = resp.response().metadata().asScala.toMap.map((k, v) => k.toLowerCase -> v)
      Right(Some(StoredObject(resp.asByteArray(), md)))
    catch
      case _: s3m.NoSuchKeyException => Right(None)
      case NonFatal(e)               =>
        AwsErrors.s3(e, bucket, key, isPut = false) match
          case StorageError.NotFound(_, "NoSuchKey", _) => Right(None)
          case other                                    => Left(other)

  def list(
      bucket: String,
      prefix: String,
      continuation: Option[String],
      maxKeys: Int
  ): Either[StorageError, ListPage] =
    try
      val b = s3m.ListObjectsV2Request.builder().bucket(bucket).prefix(prefix).maxKeys(maxKeys)
      continuation.foreach(b.continuationToken)
      val resp = client.listObjectsV2(b.build())
      Right(
        ListPage(
          resp.contents().asScala.map(_.key()).toVector,
          Option(resp.nextContinuationToken())
        )
      )
    catch case NonFatal(e) => Left(AwsErrors.s3(e, bucket, prefix, isPut = false))

  def deleteObject(bucket: String, key: String): Either[StorageError, Unit] =
    try
      client.deleteObject(s3m.DeleteObjectRequest.builder().bucket(bucket).key(key).build())
      Right(())
    catch case NonFatal(e) => Left(AwsErrors.s3(e, bucket, key, isPut = false))

/** Conversion between [[AttrValue]] and the SDK `AttributeValue`. */
object DynamoDbValues:
  def toSdk(v: AttrValue): ddb.AttributeValue = v match
    case AttrValue.S(s)    => ddb.AttributeValue.fromS(s)
    case AttrValue.N(n)    => ddb.AttributeValue.fromN(n)
    case AttrValue.Bool(b) => ddb.AttributeValue.fromBool(b)
    case AttrValue.Null    => ddb.AttributeValue.builder().nul(true).build()
    case AttrValue.L(vs)   => ddb.AttributeValue.fromL(vs.map(toSdk).asJava)
    case AttrValue.M(m)    => ddb.AttributeValue.fromM(m.map((k, x) => k -> toSdk(x)).asJava)

  def fromSdk(v: ddb.AttributeValue): Either[String, AttrValue] =
    v.`type`() match
      case ddb.AttributeValue.Type.S    => Right(AttrValue.S(v.s()))
      case ddb.AttributeValue.Type.N    => Right(AttrValue.N(v.n()))
      case ddb.AttributeValue.Type.BOOL => Right(AttrValue.Bool(v.bool()))
      case ddb.AttributeValue.Type.NUL  => Right(AttrValue.Null)
      case ddb.AttributeValue.Type.L    =>
        v.l()
          .asScala
          .toVector
          .foldLeft[Either[String, Vector[AttrValue]]](Right(Vector.empty))((acc, x) =>
            acc.flatMap(a => fromSdk(x).map(a :+ _))
          )
          .map(AttrValue.L(_))
      case ddb.AttributeValue.Type.M => itemFromSdk(v.m()).map(AttrValue.M(_))
      case other                     => Left(s"unsupported DynamoDB attribute type $other")

  def itemToSdk(i: Item): java.util.Map[String, ddb.AttributeValue] =
    i.map((k, v) => k -> toSdk(v)).asJava

  def itemFromSdk(m: java.util.Map[String, ddb.AttributeValue]): Either[String, Item] =
    m.asScala.toVector.foldLeft[Either[String, Item]](Right(Map.empty))((acc, kv) =>
      acc.flatMap(i => fromSdk(kv._2).map(x => i + (kv._1 -> x)))
    )

/** [[KeyValueStore]] over the DynamoDB sync client. Single attempt per call; never throws. */
final class DynamoDbKeyValueStore(client: DynamoDbClient) extends KeyValueStore with ItemCleanup:
  import DynamoDbValues.*

  private def attempt[A](table: String)(f: => Either[StorageError, A]): Either[StorageError, A] =
    try f
    catch case NonFatal(e) => Left(AwsErrors.dynamoDb(e, table))

  private def decode(
      table: String,
      m: java.util.Map[String, ddb.AttributeValue]
  ): Either[StorageError, Item] =
    itemFromSdk(m).left.map(msg => StorageError.Invalid(s"$table: $msg"))

  def put(table: String, item: Item, condition: Option[Condition]): Either[StorageError, Unit] =
    attempt(table) {
      val b = ddb.PutItemRequest.builder().tableName(table).item(itemToSdk(item))
      condition.map(Condition.render).foreach { r =>
        b.conditionExpression(r.expression).expressionAttributeNames(r.names.asJava)
        if r.values.nonEmpty then b.expressionAttributeValues(itemToSdk(r.values))
      }
      client.putItem(b.build())
      Right(())
    }

  def get(table: String, key: Item, consistent: Boolean): Either[StorageError, Option[Item]] =
    attempt(table) {
      val resp = client.getItem(
        ddb.GetItemRequest
          .builder()
          .tableName(table)
          .key(itemToSdk(key))
          .consistentRead(consistent)
          .build()
      )
      if resp.hasItem && !resp.item().isEmpty then decode(table, resp.item()).map(Some(_))
      else Right(None)
    }

  def batchWrite(table: String, items: Vector[Item]): Either[StorageError, Vector[Item]] =
    attempt(table) {
      val writes = items.map(i =>
        ddb.WriteRequest
          .builder()
          .putRequest(ddb.PutRequest.builder().item(itemToSdk(i)).build())
          .build()
      )
      val resp = client.batchWriteItem(
        ddb.BatchWriteItemRequest.builder().requestItems(Map(table -> writes.asJava).asJava).build()
      )
      val left = Option(resp.unprocessedItems())
        .flatMap(m => Option(m.get(table)))
        .map(_.asScala.toVector)
        .getOrElse(Vector.empty)
      left
        .flatMap(w => Option(w.putRequest()))
        .foldLeft[Either[StorageError, Vector[Item]]](Right(Vector.empty))((acc, p) =>
          acc.flatMap(v => decode(table, p.item()).map(v :+ _))
        )
    }

  def batchGet(
      table: String,
      keys: Vector[Item],
      projection: Vector[String]
  ): Either[StorageError, BatchGetResult] =
    attempt(table) {
      val ka = ddb.KeysAndAttributes.builder().keys(keys.map(itemToSdk).asJava).consistentRead(true)
      if projection.nonEmpty then
        val names = projection.zipWithIndex.map((n, i) => s"#p$i" -> n)
        ka.projectionExpression(names.map(_._1).mkString(", "))
          .expressionAttributeNames(names.toMap.asJava)
      val resp = client.batchGetItem(
        ddb.BatchGetItemRequest.builder().requestItems(Map(table -> ka.build()).asJava).build()
      )
      val found = Option(resp.responses())
        .flatMap(m => Option(m.get(table)))
        .map(_.asScala.toVector)
        .getOrElse(Vector.empty)
      val left = Option(resp.unprocessedKeys())
        .flatMap(m => Option(m.get(table)))
        .map(_.keys().asScala.toVector)
        .getOrElse(Vector.empty)
      for
        f <- found.foldLeft[Either[StorageError, Vector[Item]]](Right(Vector.empty))((acc, m) =>
          acc.flatMap(v => decode(table, m).map(v :+ _))
        )
        l <- left.foldLeft[Either[StorageError, Vector[Item]]](Right(Vector.empty))((acc, m) =>
          acc.flatMap(v => decode(table, m).map(v :+ _))
        )
      yield BatchGetResult(f, l)
    }

  def query(
      table: String,
      partition: (String, AttrValue),
      exclusiveStartKey: Option[Item],
      limit: Int,
      consistent: Boolean
  ): Either[StorageError, QueryPage] =
    attempt(table) {
      val b = ddb.QueryRequest
        .builder()
        .tableName(table)
        .keyConditionExpression("#pk = :pk")
        .expressionAttributeNames(Map("#pk" -> partition._1).asJava)
        .expressionAttributeValues(Map(":pk" -> toSdk(partition._2)).asJava)
        .limit(limit)
        .consistentRead(consistent)
      exclusiveStartKey.foreach(k => b.exclusiveStartKey(itemToSdk(k)))
      val resp = client.query(b.build())
      for
        items <- resp
          .items()
          .asScala
          .toVector
          .foldLeft[Either[StorageError, Vector[Item]]](Right(Vector.empty))((acc, m) =>
            acc.flatMap(v => decode(table, m).map(v :+ _))
          )
        last <-
          if resp.hasLastEvaluatedKey && !resp.lastEvaluatedKey().isEmpty then
            decode(table, resp.lastEvaluatedKey()).map(Some(_))
          else Right(None)
      yield QueryPage(items, last)
    }

  /**
   * `Query` with `IndexName` on a global secondary index: `#pk = :pk`, `ScanIndexForward`, `Limit`,
   * `ExclusiveStartKey`. No `ConsistentRead`: a global secondary index supports only eventually
   * consistent reads.
   */
  def queryIndex(table: String, q: IndexQuery): Either[StorageError, QueryPage] =
    attempt(table) {
      val b = ddb.QueryRequest
        .builder()
        .tableName(table)
        .indexName(q.indexName)
        .keyConditionExpression("#pk = :pk")
        .expressionAttributeNames(Map("#pk" -> q.partition._1).asJava)
        .expressionAttributeValues(Map(":pk" -> toSdk(q.partition._2)).asJava)
        .scanIndexForward(q.scanIndexForward)
        .limit(q.limit)
      q.exclusiveStartKey.foreach(k => b.exclusiveStartKey(itemToSdk(k)))
      val resp = client.query(b.build())
      for
        items <- resp
          .items()
          .asScala
          .toVector
          .foldLeft[Either[StorageError, Vector[Item]]](Right(Vector.empty))((acc, m) =>
            acc.flatMap(v => decode(table, m).map(v :+ _))
          )
        last <-
          if resp.hasLastEvaluatedKey && !resp.lastEvaluatedKey().isEmpty then
            decode(table, resp.lastEvaluatedKey()).map(Some(_))
          else Right(None)
      yield QueryPage(items, last)
    }

  def deleteItem(table: String, key: Item): Either[StorageError, Unit] = attempt(table) {
    client.deleteItem(ddb.DeleteItemRequest.builder().tableName(table).key(itemToSdk(key)).build())
    Right(())
  }
