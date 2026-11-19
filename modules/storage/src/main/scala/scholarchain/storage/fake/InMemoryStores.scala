package scholarchain.storage.fake

import scala.collection.mutable
import scholarchain.storage.*

/**
 * In-memory fakes of the storage ports, in main scope so that `rag`, `services`, and the
 * cross-module tests can run fakes-only tests against the same semantics (those projects see
 * storage's main classes, not its test classes). They hold no SDK types and no credentials.
 *
 * Mutable state is deliberate and confined: each fake guards its maps with `synchronized`, and is
 * meant for one test at a time.
 *
 * Fault injection: `inject(op, errors*)` queues errors that the next calls of `op` return instead
 * of running, in order (for example throttling followed by success).
 */
final class Faults:
  private val queued = mutable.Map.empty[String, mutable.Queue[StorageError]]

  def inject(op: String, errors: StorageError*): Unit = synchronized {
    queued.getOrElseUpdate(op, mutable.Queue.empty) ++= errors
  }

  def next(op: String): Option[StorageError] = synchronized {
    queued.get(op).flatMap(q => if q.isEmpty then None else Some(q.dequeue()))
  }

/** Ordinary S3 with `If-None-Match: *` semantics (G1). */
final class InMemoryObjectStore(buckets: Set[String]) extends ObjectStore with ObjectCleanup:
  val faults          = Faults()
  private val objects = mutable.TreeMap.empty[(String, String), StoredObject]
  private val calls   = mutable.ArrayBuffer.empty[String]

  def callLog: Vector[String] = synchronized(calls.toVector)

  private def noBucket(b: String): Option[StorageError] =
    Option.when(!buckets.contains(b))(StorageError.NotFound(Service.S3, "NoSuchBucket", b))

  def putIfAbsent(
      bucket: String,
      key: String,
      bytes: Array[Byte],
      metadata: Map[String, String]
  ): Either[StorageError, Unit] =
    synchronized {
      calls += s"put $bucket/$key"
      faults.next("put").orElse(noBucket(bucket)) match
        case Some(e) => Left(e)
        case None    =>
          if objects.contains((bucket, key)) then Left(StorageError.PreconditionFailed(bucket, key))
          else
            objects((bucket, key)) =
              StoredObject(bytes.clone(), metadata.map((k, v) => k.toLowerCase -> v))
            Right(())
    }

  def get(bucket: String, key: String): Either[StorageError, Option[StoredObject]] = synchronized {
    calls += s"get $bucket/$key"
    faults
      .next("get")
      .orElse(noBucket(bucket))
      .toLeft(objects.get((bucket, key)).map(o => o.copy(bytes = o.bytes.clone())))
  }

  def list(
      bucket: String,
      prefix: String,
      continuation: Option[String],
      maxKeys: Int
  ): Either[StorageError, ListPage] =
    synchronized {
      faults.next("list").orElse(noBucket(bucket)) match
        case Some(e) => Left(e)
        case None    =>
          val keys = objects.keysIterator
            .collect { case (b, k) if b == bucket && k.startsWith(prefix) => k }
            .filter(k => continuation.forall(k > _))
            .toVector
          val page = keys.take(maxKeys)
          Right(ListPage(page, Option.when(keys.size > maxKeys)(page.last)))
    }

  def deleteObject(bucket: String, key: String): Either[StorageError, Unit] = synchronized {
    objects.remove((bucket, key)); Right(())
  }

  /** Test helper: replace an object as another writer (without a precondition) would. */
  def overwrite(bucket: String, key: String, obj: StoredObject): Unit = synchronized {
    objects((bucket, key)) = obj
  }

  def keys: Vector[(String, String)] = synchronized(objects.keys.toVector)

/**
 * DynamoDB with the semantics the loaders rely on (D1): key schema checks (present, typed,
 * non-empty strings, key byte limits), the 400 KB item limit, condition expressions and their
 * failure, `BatchWriteItem` of at most 25 distinct items and 16 MB with `UnprocessedItems`,
 * `BatchGetItem` of at most 100 distinct keys with `UnprocessedKeys` and projections, and `Query`
 * pages of at most 1 MB (or `limit` items) with `LastEvaluatedKey`. A page holds items while their
 * total size stays within the page bound, and always at least one.
 *
 * `leaveUnprocessed(n*)`: the next batch write calls each leave their last `n` items unprocessed;
 * `leaveUnprocessedKeys(n*)` does the same for batch gets.
 */
final class InMemoryKeyValueStore(
    schemas: Map[String, KeySchema],
    queryPageBytes: Long = ServiceLimits.DynamoDbQueryPageBytes,
    indexes: Map[String, Vector[SecondaryIndex]] = Map.empty
) extends KeyValueStore
    with ItemCleanup:
  val faults                  = Faults()
  private val tables          = mutable.Map.empty[String, mutable.Map[Item, Item]]
  private val unprocessed     = mutable.Queue.empty[Int]
  private val unprocessedKeys = mutable.Queue.empty[Int]
  private val writeSizes      = mutable.ArrayBuffer.empty[Int]
  private var putCount        = 0

  def leaveUnprocessed(counts: Int*): Unit     = synchronized(unprocessed ++= counts)
  def leaveUnprocessedKeys(counts: Int*): Unit = synchronized(unprocessedKeys ++= counts)

  /** Sizes of the batch write calls that ran (faulted calls are not counted). */
  def batchWriteSizes: Vector[Int]       = synchronized(writeSizes.toVector)
  def puts: Int                          = synchronized(putCount)
  def items(table: String): Vector[Item] = synchronized(
    tables.get(table).fold(Vector.empty)(_.values.toVector)
  )

  private def schemaOf(table: String): Either[StorageError, KeySchema] =
    schemas
      .get(table)
      .toRight(StorageError.NotFound(Service.DynamoDb, "ResourceNotFound", s"table $table"))

  private def data(table: String) = tables.getOrElseUpdate(table, mutable.Map.empty)

  private def checkKey(table: String, s: KeySchema, item: Item): Either[StorageError, Item] =
    s.keyErrors(item).headOption match
      case Some(msg) =>
        Left(StorageError.ValidationFailed(Service.DynamoDb, "Validation", s"$table: $msg"))
      case None => Right(s.keyOf(item))

  private def checkSize(table: String, item: Item): Either[StorageError, Unit] =
    val n = ItemSize.of(item)
    Either.cond(
      n <= ServiceLimits.DynamoDbMaxItemBytes,
      (),
      StorageError.ValidationFailed(
        Service.DynamoDb,
        "Validation",
        s"$table: item size $n exceeds 400 KB"
      )
    )

  def put(table: String, item: Item, condition: Option[Condition]): Either[StorageError, Unit] =
    synchronized {
      faults.next("put").toLeft(()).flatMap { _ =>
        for
          s   <- schemaOf(table)
          key <- checkKey(table, s, item)
          _   <- checkSize(table, item)
          _   <- Either.cond(
            condition.forall(c => Condition.holds(c, data(table).get(key))),
            (),
            StorageError.ConditionFailed(table, "The conditional request failed")
          )
        yield
          putCount += 1
          data(table)(key) = item
      }
    }

  def get(table: String, key: Item, consistent: Boolean): Either[StorageError, Option[Item]] =
    synchronized {
      faults
        .next("get")
        .toLeft(())
        .flatMap(_ =>
          schemaOf(table).flatMap(s => checkKey(table, s, key)).map(k => data(table).get(k))
        )
    }

  def batchWrite(table: String, items: Vector[Item]): Either[StorageError, Vector[Item]] =
    synchronized {
      faults.next("batchWrite").toLeft(()).flatMap { _ =>
        for
          s <- schemaOf(table)
          _ <- Either.cond(
            items.nonEmpty && items.size <= ServiceLimits.DynamoDbBatchWriteMaxItems,
            (),
            StorageError.ValidationFailed(
              Service.DynamoDb,
              "Validation",
              s"batch of ${items.size} items; 1 to 25 allowed"
            )
          )
          keys <- items.foldLeft[Either[StorageError, Vector[Item]]](Right(Vector.empty))(
            (acc, i) =>
              acc.flatMap(v =>
                checkKey(table, s, i).flatMap(k => checkSize(table, i).map(_ => v :+ k))
              )
          )
          _ <- Either.cond(
            keys.distinct.size == keys.size,
            (),
            StorageError
              .ValidationFailed(Service.DynamoDb, "Validation", "duplicate keys in one batch")
          )
          _ <- Either.cond(
            items.map(ItemSize.of).sum <= ServiceLimits.DynamoDbBatchWriteMaxBytes,
            (),
            StorageError.ValidationFailed(Service.DynamoDb, "Validation", "batch exceeds 16 MB")
          )
        yield
          writeSizes += items.size
          val leave = if unprocessed.isEmpty then 0 else math.min(unprocessed.dequeue(), items.size)
          val (done, left) = items.splitAt(items.size - leave)
          done.zip(keys).foreach((i, k) => data(table)(k) = i)
          left
      }
    }

  def batchGet(
      table: String,
      keys: Vector[Item],
      projection: Vector[String]
  ): Either[StorageError, BatchGetResult] =
    synchronized {
      faults.next("batchGet").toLeft(()).flatMap { _ =>
        for
          s <- schemaOf(table)
          _ <- Either.cond(
            keys.nonEmpty && keys.size <= ServiceLimits.DynamoDbBatchGetMaxItems,
            (),
            StorageError.ValidationFailed(
              Service.DynamoDb,
              "Validation",
              s"batch get of ${keys.size} keys; 1 to 100 allowed"
            )
          )
          ks <- keys.foldLeft[Either[StorageError, Vector[Item]]](Right(Vector.empty))((acc, k) =>
            acc.flatMap(v => checkKey(table, s, k).map(v :+ _))
          )
          _ <- Either.cond(
            ks.distinct.size == ks.size,
            (),
            StorageError
              .ValidationFailed(Service.DynamoDb, "Validation", "duplicate keys in one batch get")
          )
        yield
          val leave =
            if unprocessedKeys.isEmpty then 0 else math.min(unprocessedKeys.dequeue(), ks.size)
          val (done, left) = ks.splitAt(ks.size - leave)
          val found        = done
            .flatMap(k => data(table).get(k))
            .map(i =>
              if projection.isEmpty then i else i.view.filterKeys(projection.contains).toMap
            )
          BatchGetResult(found, left)
      }
    }

  def query(
      table: String,
      partition: (String, AttrValue),
      exclusiveStartKey: Option[Item],
      limit: Int,
      consistent: Boolean
  ): Either[StorageError, QueryPage] =
    synchronized {
      faults.next("query").toLeft(()).flatMap { _ =>
        schemaOf(table).flatMap { s =>
          if partition._1 != s.partitionKey then
            Left(
              StorageError.ValidationFailed(
                Service.DynamoDb,
                "Validation",
                s"${partition._1} is not the partition key"
              )
            )
          else if limit < 1 then
            Left(
              StorageError.ValidationFailed(Service.DynamoDb, "Validation", "limit must be >= 1")
            )
          else
            val ordering: Ordering[Item] =
              (a, b) => s.sortKey.fold(0)((n, _) => AttrOrder.compare(a(n), b(n)))
            val all = data(table).values
              .filter(_.get(partition._1).contains(partition._2))
              .toVector
              .sorted(using ordering)
            val start = exclusiveStartKey.fold(0)(k => all.indexWhere(i => s.keyOf(i) == k) + 1)
            val rest  = all.drop(start)
            var bytes = 0L
            val page  = rest.take(limit).takeWhile { i =>
              bytes += ItemSize.of(i)
              bytes <= queryPageBytes
            }
            val taken = if page.isEmpty && rest.nonEmpty then rest.take(1) else page
            Right(QueryPage(taken, Option.when(rest.size > taken.size)(s.keyOf(taken.last))))
        }
      }
    }

  /**
   * Index query with the DynamoDB semantics the readers rely on: an unknown index or a partition
   * attribute other than the index partition key is a validation error; only items holding both
   * index keys (of the declared types) are in the index; items are ordered by the index sort key
   * (then by table key, so equal sort keys still page deterministically), reversed when
   * `scanIndexForward` is false; a page returns the projected attributes (table keys, index keys,
   * `projected`) of at most `limit` items within the page byte bound, and `LastEvaluatedKey` holds
   * the table and index keys of its last item.
   */
  def queryIndex(table: String, q: IndexQuery): Either[StorageError, QueryPage] =
    synchronized {
      faults.next("queryIndex").toLeft(()).flatMap { _ =>
        def invalid(msg: String) =
          Left(StorageError.ValidationFailed(Service.DynamoDb, "Validation", msg))
        schemaOf(table).flatMap { s =>
          indexes.getOrElse(table, Vector.empty).find(_.indexName == q.indexName) match
            case None =>
              invalid(s"The table does not have the specified index: ${q.indexName}")
            case Some(ix) if q.partition._1 != ix.partitionKey._1 =>
              invalid(s"${q.partition._1} is not the partition key of index ${ix.indexName}")
            case Some(_) if q.limit < 1 => invalid("limit must be >= 1")
            case Some(ix)               =>
              def typed(v: Option[AttrValue], t: KeyType): Boolean = (v, t) match
                case (Some(_: AttrValue.S), KeyType.S) => true
                case (Some(_: AttrValue.N), KeyType.N) => true
                case _                                 => false
              val (sk, skType) = ix.sortKey
              val keyed        = (i: Item) => (s.keyOf(i) ++ ix.keyNames.map(n => n -> i(n))).toMap
              val ordering: Ordering[Item] = (a, b) =>
                val c = AttrOrder.compare(a(sk), b(sk))
                if c != 0 then c
                else
                  s.keyNames.iterator
                    .map(n => AttrOrder.compare(a(n), b(n)))
                    .find(_ != 0)
                    .getOrElse(0)
              val asc = data(table).values
                .filter(i =>
                  i.get(q.partition._1).contains(q.partition._2) &&
                    typed(i.get(ix.partitionKey._1), ix.partitionKey._2) &&
                    typed(i.get(sk), skType)
                )
                .toVector
                .sorted(using ordering)
              val all   = if q.scanIndexForward then asc else asc.reverse
              val start = q.exclusiveStartKey.fold(0)(k => all.indexWhere(i => keyed(i) == k) + 1)
              val rest  = all.drop(start)
              var bytes = 0L
              val page  = rest.take(q.limit).takeWhile { i =>
                bytes += ItemSize.of(i)
                bytes <= queryPageBytes
              }
              val taken = if page.isEmpty && rest.nonEmpty then rest.take(1) else page
              val keep  = (s.keyNames ++ ix.keyNames ++ ix.projected).toSet
              Right(
                QueryPage(
                  taken.map(_.view.filterKeys(keep).toMap),
                  Option.when(rest.size > taken.size)(keyed(taken.last))
                )
              )
        }
      }
    }

  def deleteItem(table: String, key: Item): Either[StorageError, Unit] = synchronized {
    schemaOf(table)
      .flatMap(s => checkKey(table, s, key))
      .map(k => data(table).remove(k))
      .map(_ => ())
  }

/** An export root held in memory: relative path to file content. */
final class InMemoryExportFiles(files: Map[String, String]) extends ExportFiles:
  def listFiles(relativePrefix: String): Either[StorageError, Vector[String]] =
    val p = ExportFiles.dirPrefix(relativePrefix)
    Right(files.keys.filter(_.startsWith(p)).toVector.sorted)

  def readLines(relativePath: String): Either[StorageError, Vector[String]] =
    files
      .get(relativePath)
      .map(ExportFiles.splitLines)
      .toRight(
        StorageError.NotFound(Service.S3, "NoSuchKey", relativePath)
      )
