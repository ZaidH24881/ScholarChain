package scholarchain.storage

/**
 * Storage ports. `rag` and `services` depend on these traits only, never on SDK types. Every port
 * call is a single attempt that never throws; retries belong to the caller's [[Retrier]], so one
 * logical operation is bounded once.
 */

/** One stored object with its user-defined metadata (names in lower case, as S3 returns them). */
final case class StoredObject(bytes: Array[Byte], metadata: Map[String, String])

/** One page of object keys in key order; `next` continues the listing. */
final case class ListPage(keys: Vector[String], next: Option[String])

/** Ordinary S3 (general purpose buckets). */
trait ObjectStore:
  /**
   * Write `bytes` under `key` only when no current object exists (`If-None-Match: *`, G1). An
   * existing object gives `Left(StorageError.PreconditionFailed)`.
   */
  def putIfAbsent(
      bucket: String,
      key: String,
      bytes: Array[Byte],
      metadata: Map[String, String]
  ): Either[StorageError, Unit]

  /** The current object, or `None` when the key does not exist. */
  def get(bucket: String, key: String): Either[StorageError, Option[StoredObject]]

  /** Keys under `prefix` in key order, at most `maxKeys` per page. */
  def list(
      bucket: String,
      prefix: String,
      continuation: Option[String],
      maxKeys: Int
  ): Either[StorageError, ListPage]

/** The stored items found by a batch get, and the keys the service left unprocessed. */
final case class BatchGetResult(items: Vector[Item], unprocessedKeys: Vector[Item])

/** One query page; `lastEvaluatedKey` continues the query (D1: at most 1 MB per call). */
final case class QueryPage(items: Vector[Item], lastEvaluatedKey: Option[Item])

/**
 * A global secondary index of a table (Phase 9, work order 03): its name, key attributes, and the
 * non-key attributes it projects (`ProjectionType INCLUDE`; the table keys and the index keys are
 * always projected). An item that lacks either index key attribute is not in the index (a sparse
 * index), as in DynamoDB.
 */
final case class SecondaryIndex(
    indexName: String,
    partitionKey: (String, KeyType),
    sortKey: (String, KeyType),
    projected: Vector[String]
):
  def keyNames: Vector[String] = Vector(partitionKey._1, sortKey._1)

/**
 * One `Query` of a secondary index, in the shape DynamoDB takes it: `IndexName`,
 * `KeyConditionExpression #pk = :pk`, `ScanIndexForward`, `Limit`, and `ExclusiveStartKey` (the
 * `LastEvaluatedKey` of the previous page: table keys plus index keys). A secondary index read is
 * eventually consistent (DynamoDB has no strongly consistent read on a global secondary index).
 */
final case class IndexQuery(
    indexName: String,
    partition: (String, AttrValue),
    scanIndexForward: Boolean,
    limit: Int,
    exclusiveStartKey: Option[Item]
)

/** A DynamoDB-like key-value table store. */
trait KeyValueStore:
  /**
   * One page of an index query: the projected attributes of at most `q.limit` items with the index
   * partition key, in index sort key order (descending when `scanIndexForward` is false).
   */
  def queryIndex(table: String, q: IndexQuery): Either[StorageError, QueryPage]

  /** Put the whole item, when `condition` holds for the stored item (else `ConditionFailed`). */
  def put(table: String, item: Item, condition: Option[Condition]): Either[StorageError, Unit]

  /** The item with key `key`; `consistent` asks for a strongly consistent read. */
  def get(table: String, key: Item, consistent: Boolean): Either[StorageError, Option[Item]]

  /**
   * Unconditional puts of at most 25 distinct items (D1). Returns the unprocessed items, which the
   * caller retries.
   */
  def batchWrite(table: String, items: Vector[Item]): Either[StorageError, Vector[Item]]

  /** At most 100 distinct keys (D1), returning only the `projection` attributes when non-empty. */
  def batchGet(
      table: String,
      keys: Vector[Item],
      projection: Vector[String]
  ): Either[StorageError, BatchGetResult]

  /** Items with partition key `partition`, in sort key order, at most `limit` per page. */
  def query(
      table: String,
      partition: (String, AttrValue),
      exclusiveStartKey: Option[Item],
      limit: Int,
      consistent: Boolean
  ): Either[StorageError, QueryPage]

/**
 * Deletion, used only by the bounded `AwsLive` tests to remove exactly the objects they wrote.
 * Runtime components never delete: deleting data is a human-gated action.
 */
trait ObjectCleanup:
  def deleteObject(bucket: String, key: String): Either[StorageError, Unit]

/** Deletion of single items, used only by the bounded `AwsLive` tests (see [[ObjectCleanup]]). */
trait ItemCleanup:
  def deleteItem(table: String, key: Item): Either[StorageError, Unit]
