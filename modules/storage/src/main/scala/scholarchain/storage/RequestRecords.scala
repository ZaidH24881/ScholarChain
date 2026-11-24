package scholarchain.storage

import scholarchain.core.StableHash

/**
 * @param ttlSeconds
 *   lifetime of a record: `expiresAt` = finish time + this
 * @param maxItemBytes
 *   item bound, at most [[RequestRecordSettings.MaxItemBytesLimit]]; a larger item is refused
 */
final case class RequestRecordSettings(ttlSeconds: Long, maxItemBytes: Long)

object RequestRecordSettings:
  /** Phase 15 interface bound (350 KB), below the DynamoDB item limit (D1, 400 KB). */
  val MaxItemBytesLimit: Long = 350L * 1024L

  /** Contract sanity limit on the lifetime: one year. */
  val MaxTtlSeconds: Long = 365L * 24L * 3600L

  def errors(s: RequestRecordSettings): Vector[String] =
    Vector(
      Option.when(s.ttlSeconds < 1 || s.ttlSeconds > MaxTtlSeconds)(
        s"the request record TTL must be in [1, $MaxTtlSeconds] seconds"
      ),
      Option.when(s.maxItemBytes < 1 || s.maxItemBytes > MaxItemBytesLimit)(
        s"the request record item bound must be in [1, $MaxItemBytesLimit] bytes"
      )
    ).flatten

/** One stored record, as read back and verified. */
final case class RequestRecord(
    key: String,
    schemaVersion: String,
    recordJson: String,
    recordHash: String,
    finishedAtMillis: Long,
    expiresAtSeconds: Long
)

enum RequestRecordOutcome:
  case Written

  /** The same record (same hash and finish time) is already stored: an idempotent replay. */
  case Unchanged

  /** A live record that finished at the same time or later is stored; it was kept. */
  case Superseded

/**
 * Finished query records in the existing `query-records` table (Phase 15, prep-interfaces section
 * 3), written by the query service and read by the evidence service. No table or index is added.
 *
 * '''Keys.''' Partition key `jobId` (S): `evidence/<evidenceId>` (one evidence view) or
 * `explain/<queryId>` (the latest explain record). '''Attributes:''' `recordJson` (S, the caller's
 * document), `recordHash` (S, its SHA-256), `schemaVersion` (S), `finishedAtMillis` (N, orders the
 * writers), `expiresAt` (N, epoch seconds, the table's TTL attribute), `itemFormat` (S). The items
 * hold no `queryId` and no `finishedAt` attribute, so they are never in the sparse `by-query`
 * index.
 *
 * '''Write rule:''' one conditional `PutItem`, last writer wins by finish time:
 * `attribute_not_exists(jobId) OR expiresAt <= now OR finishedAtMillis < :new`. A failed condition
 * is never overwritten: it is a replay ([[RequestRecordOutcome.Unchanged]]) or the stored record is
 * as new ([[RequestRecordOutcome.Superseded]]).
 *
 * '''Reads''' are strongly consistent `GetItem`s. An item whose TTL time passed reads as absent
 * (DynamoDB deletes expired items within a few days, never on time); a hash or schema mismatch is
 * an error, never a record. Every call runs under the caller's bounded [[Retrier]].
 */
final class RequestRecordStore(
    store: KeyValueStore,
    names: TableNames,
    settings: RequestRecordSettings,
    clock: Clock,
    retrier: Retrier
):
  import RequestRecordStore.*
  private val support = TableSupport(store, retrier)
  private def table   = support.physical(names, Spec)
  private def now     = clock.nowMillis() / 1000L

  def putEvidence(
      evidenceId: String,
      schemaVersion: String,
      recordJson: String,
      finishedAtMillis: Long
  ): Either[StorageError, RequestRecordOutcome] =
    put(EvidencePrefix, evidenceId, schemaVersion, recordJson, finishedAtMillis)

  def putExplain(
      queryId: String,
      schemaVersion: String,
      recordJson: String,
      finishedAtMillis: Long
  ): Either[StorageError, RequestRecordOutcome] =
    put(ExplainPrefix, queryId, schemaVersion, recordJson, finishedAtMillis)

  /** The live evidence record of `evidenceId`, which must have schema `schemaVersion`. */
  def evidence(
      evidenceId: String,
      schemaVersion: String
  ): Either[StorageError, Option[RequestRecord]] = get(EvidencePrefix, evidenceId, schemaVersion)

  /** The live explain record of `queryId`, which must have schema `schemaVersion`. */
  def explain(
      queryId: String,
      schemaVersion: String
  ): Either[StorageError, Option[RequestRecord]] = get(ExplainPrefix, queryId, schemaVersion)

  private def keyOf(prefix: String, id: String): Either[StorageError, Item] =
    for
      i <- Option(id)
        .filter(s => s.trim.nonEmpty && !s.exists(_.isControl))
        .toRight(StorageError.Invalid("a request record ID must not be blank"))
      key = Map(PartitionKey -> AttrValue.S(prefix + i))
      _ <- Spec.keySchema.keyErrors(key).headOption.map(StorageError.Invalid(_)).toLeft(())
    yield key

  private def put(
      prefix: String,
      id: String,
      schemaVersion: String,
      recordJson: String,
      finishedAtMillis: Long
  ): Either[StorageError, RequestRecordOutcome] =
    for
      t   <- table
      key <- keyOf(prefix, id)
      _   <- Either.cond(
        Option(schemaVersion).exists(_.trim.nonEmpty) && recordJson != null &&
          finishedAtMillis >= 0,
        (),
        StorageError.Invalid("a request record needs a schema version, a body, and a finish time")
      )
      hash = StableHash.contentHash(recordJson)
      item = key ++ Map(
        ItemAttributes.RecordJson -> AttrValue.S(recordJson),
        ItemAttributes.RecordHash -> AttrValue.S(hash),
        "schemaVersion"           -> AttrValue.S(schemaVersion),
        "finishedAtMillis"        -> AttrValue.integer(finishedAtMillis),
        "expiresAt" -> AttrValue.integer(finishedAtMillis / 1000L + settings.ttlSeconds),
        ItemAttributes.ItemFormat -> AttrValue.S(ItemAttributes.FormatV1)
      )
      size = ItemSize.of(item)
      _ <- Either.cond(
        size <= settings.maxItemBytes,
        (),
        StorageError.ItemTooLarge(t, size, settings.maxItemBytes)
      )
      cond = Condition.Or(
        Condition.NotExists(PartitionKey),
        Condition.Or(
          // expiresAt <= now, written as expiresAt < now + 1
          Condition.LessThan("expiresAt", AttrValue.integer(now + 1L)),
          Condition.LessThan("finishedAtMillis", AttrValue.integer(finishedAtMillis))
        )
      )
      out <- retrier.run(store.put(t, item, Some(cond))) match
        case Right(())                             => Right(RequestRecordOutcome.Written)
        case Left(_: StorageError.ConditionFailed) =>
          support.get(t, key).flatMap {
            case Some(s)
                if s.get(ItemAttributes.RecordHash).contains(AttrValue.S(hash)) &&
                  s.get("finishedAtMillis").contains(AttrValue.integer(finishedAtMillis)) =>
              Right(RequestRecordOutcome.Unchanged)
            case Some(_) => Right(RequestRecordOutcome.Superseded)
            case None    =>
              Left(
                StorageError.Conflict(s"request record $prefix$id", "condition failed but no item")
              )
          }
        case Left(e) => Left(e)
    yield out

  private def get(
      prefix: String,
      id: String,
      schemaVersion: String
  ): Either[StorageError, Option[RequestRecord]] =
    for
      t   <- table
      key <- keyOf(prefix, id)
      got <- support.get(t, key)
      out <- got match
        case None    => Right(None)
        case Some(i) =>
          decode(prefix + id, schemaVersion, i).left.map(m =>
            StorageError.Invalid(s"request record $prefix$id: $m")
          )
    yield out

  private def decode(
      key: String,
      schemaVersion: String,
      i: Item
  ): Either[String, Option[RequestRecord]] =
    import ItemAttributes.{number, text}
    number(i, "expiresAt").flatMap { exp =>
      if exp <= now then Right(None) // TTL passed: absent, whether or not DynamoDB deleted it
      else
        for
          json <- text(i, ItemAttributes.RecordJson)
          hash <- text(i, ItemAttributes.RecordHash)
          _    <- Either.cond(StableHash.contentHash(json) == hash, (), "recordHash mismatch")
          sv   <- text(i, "schemaVersion")
          _    <- Either.cond(sv == schemaVersion, (), s"schema version $sv is not $schemaVersion")
          fin  <- number(i, "finishedAtMillis")
        yield Some(RequestRecord(key, sv, json, hash, fin, exp))
    }

object RequestRecordStore:
  val PartitionKey: String   = "jobId"
  val EvidencePrefix: String = "evidence/"
  val ExplainPrefix: String  = "explain/"

  /** The existing table (storage-contract.md section 3.3); Terraform owns it and its GSI. */
  val Spec: TableSpec =
    TableSpec("query-records", KeySchema(PartitionKey, KeyType.S, None), Some("expiresAt"))
