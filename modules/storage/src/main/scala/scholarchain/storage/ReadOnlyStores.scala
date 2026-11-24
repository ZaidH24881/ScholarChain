package scholarchain.storage

import scholarchain.core.*

// ---------------------------------------------------------------------------------------------
// Read-only views of the write-capable ports (Phase 15). The hybrid AWS reads and `verify-stores`
// are built only over these, so no write path is reachable from them.
// ---------------------------------------------------------------------------------------------

/** A key-value store that refuses every write before any call. */
private[storage] final class ReadOnlyKeyValueStore(inner: KeyValueStore) extends KeyValueStore:
  private def refused(table: String) =
    Left(StorageError.Invalid(s"this store is read only; refused a write to $table"))
  def queryIndex(table: String, q: IndexQuery): Either[StorageError, QueryPage] =
    inner.queryIndex(table, q)
  def put(table: String, item: Item, condition: Option[Condition]): Either[StorageError, Unit] =
    refused(table)
  def get(table: String, key: Item, consistent: Boolean): Either[StorageError, Option[Item]] =
    inner.get(table, key, consistent)
  def batchWrite(table: String, items: Vector[Item]): Either[StorageError, Vector[Item]] =
    refused(table)
  def batchGet(
      table: String,
      keys: Vector[Item],
      projection: Vector[String]
  ): Either[StorageError, BatchGetResult] = inner.batchGet(table, keys, projection)
  def query(
      table: String,
      partition: (String, AttrValue),
      exclusiveStartKey: Option[Item],
      limit: Int,
      consistent: Boolean
  ): Either[StorageError, QueryPage] =
    inner.query(table, partition, exclusiveStartKey, limit, consistent)

/** An object store that refuses every write before any call. */
private[storage] final class ReadOnlyObjects(inner: ObjectStore) extends ObjectStore:
  def putIfAbsent(
      bucket: String,
      key: String,
      bytes: Array[Byte],
      metadata: Map[String, String]
  ): Either[StorageError, Unit] =
    Left(StorageError.Invalid(s"this store is read only; refused a write to s3://$bucket/$key"))
  def get(bucket: String, key: String): Either[StorageError, Option[StoredObject]] =
    inner.get(bucket, key)
  def list(
      bucket: String,
      prefix: String,
      continuation: Option[String],
      maxKeys: Int
  ): Either[StorageError, ListPage] = inner.list(bucket, prefix, continuation, maxKeys)

/**
 * The stored vector of one summary of the served run (Phase 15, `stored-document` query vectors:
 * the subject's own stored vector is the query vector, so no embedding call is made). `key` is the
 * summary ID, `SemanticSummaryId.derive(kind, subjectIds, window, templateVersion)`. One
 * `GetVectors` call (`s3vectors:GetVectors`); `None` when the key is not stored. Fails closed like
 * [[VectorSearch]]: the index must serve one COMPLETE run before and after the read, and a stored
 * vector of another run or of another embedding model than the configured one is refused.
 */
final class StoredVectors(
    reader: VectorReader,
    settings: S3VectorsSettings,
    pointers: ActiveRunPointers,
    retrier: Retrier
):
  def vectorOf(kind: SummaryKind, key: String): Either[StorageError, Option[Vector[Float]]] =
    val spec   = VectorIndexSpecs.forKind(settings, kind)
    val target = RunTarget.vectorIndex(spec.indexName)
    for
      k <- Either.cond(
        key != null && key.trim.nonEmpty && key.length <= ServiceLimits.VectorMaxKeyChars,
        key,
        StorageError.Invalid(
          s"a vector key must be 1 to ${ServiceLimits.VectorMaxKeyChars} characters"
        )
      )
      out <- pointers.readServed(target) { scope =>
        for
          run <- scope.runFor(target)
          got <- retrier.run(
            reader.getVectors(settings.vectorBucket, spec.indexName, Vector(k), true, true)
          )
          v <- got.find(_.key == k) match
            case None    => Right(None)
            case Some(s) => checked(run, spec, s).map(Some(_))
        yield v
      }
    yield out

  private def checked(
      run: String,
      spec: VectorIndexSpec,
      s: StoredVector
  ): Either[StorageError, Vector[Float]] =
    def invalid(msg: String) = StorageError.Invalid(s"vector ${s.key}: $msg")
    val expected             = settings.embeddingModel
    for
      md <- s.metadata
        .toRight("no metadata returned")
        .flatMap(VectorMetadata.fromMap)
        .left
        .map(invalid)
      _ <- Either.cond(md.runId == run, (), invalid(s"belongs to run ${md.runId}, not $run"))
      found = EmbeddingModel(
        md.embeddingProvider,
        md.embeddingModelId,
        md.embeddingModelVersion,
        md.embeddingDimension
      )
      _ <- Either.cond(
        found == expected,
        (),
        StorageError.EmbeddingModelMismatch(s"vector ${s.key}", expected.label, found.label)
      )
      d <- s.data.toRight(invalid("no data returned"))
      _ <- VectorChecks.errors(d, spec.dimension, spec.distanceMetric).map(invalid).toLeft(())
    yield d
