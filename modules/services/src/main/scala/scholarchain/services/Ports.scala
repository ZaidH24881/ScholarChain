package scholarchain.services

import java.util.concurrent.ConcurrentHashMap
import scala.jdk.CollectionConverters.*
import scholarchain.core.{AnswerResponse, YearWindow}
import scholarchain.rag.runtime.WorkflowResult
import scholarchain.storage.Clock

// ---------------------------------------------------------------------------------------------
// The ports of the services runtime. Retrieval, ranking, analytics, synthesis, and verification
// live behind [[WorkflowPort]] (rag `collab-workflow-v1`) and the rag `RuntimeReads` port; the
// services keep only the request state below: jobs, idempotency records, finished query records,
// and the evidence index of finished queries.
//
// In-memory implementations serve local runs and tests. Each is bounded by a TTL from
// configuration and a record capacity, and evicts expired records on every write.
//
// DynamoDB mapping for Phase 14 (the storage `QuerySession` table, key `sessionId` + `queryId`,
// TTL attribute `expiresAt`): a job is the item of its (sessionId, queryId) with the extra
// attributes `jobId`, `jobState`, `stage`, `startedAt`, `finishedAt`, `errorCode`; the answer is
// the existing `answerJson`; an idempotency record is an item with `sessionId = "idem#" + key` and
// `queryId = "-"`, attributes `bodyHash`, `status`, `responseJson`, `expiresAt`, written with a
// `NotExists` condition; lookups by `jobId` and by `evidenceId` need a secondary index or the
// storage `EvidenceBundles` table read by `queryId` (gaps reported to storage-engineer).
// ---------------------------------------------------------------------------------------------

// The Graph-RAG workflow, reached only through the rag public API.
trait WorkflowPort:
  def workflowVersion: String
  def windows: Vector[(String, YearWindow)]
  def queryIdOf(sessionId: String, question: String): String
  def run(
      question: String,
      sessionId: String,
      createdAt: String
  ): Either[DownstreamError, WorkflowResult]

enum JobState(val wire: String):
  case Queued    extends JobState("QUEUED")
  case Running   extends JobState("RUNNING")
  case Succeeded extends JobState("SUCCEEDED")
  case Failed    extends JobState("FAILED")

  def finished: Boolean = this == Succeeded || this == Failed

final case class JobError(code: String, message: String, retryAfterSeconds: Option[Long])

final case class JobRecord(
    jobId: String,
    queryId: String,
    sessionId: String,
    mode: String,
    state: JobState,
    stage: String,
    createdAt: String,
    startedAt: Option[String],
    finishedAt: Option[String],
    error: Option[JobError],
    expiresAtMillis: Long
)

trait JobStore:
  def create(job: JobRecord): Either[DownstreamError, Unit]
  def update(jobId: String)(f: JobRecord => JobRecord): Either[DownstreamError, Option[JobRecord]]
  def get(jobId: String): Either[DownstreamError, Option[JobRecord]]

// One piece of evidence of a finished query, as the evidence route returns it.
final case class EvidenceView(
    evidenceId: String,
    queryId: String,
    json: ujson.Obj
)

// A finished query: its answer, the explain record, and its evidence IDs.
final case class QueryRecord(
    queryId: String,
    jobId: String,
    answer: AnswerResponse,
    result: ujson.Obj,
    explain: ujson.Obj,
    expiresAtMillis: Long
)

trait QueryRecordStore:
  def put(r: QueryRecord): Either[DownstreamError, Unit]
  def get(queryId: String): Either[DownstreamError, Option[QueryRecord]]

trait EvidenceStore:
  def putAll(items: Vector[EvidenceView], expiresAtMillis: Long): Either[DownstreamError, Unit]
  def get(evidenceId: String): Either[DownstreamError, Option[EvidenceView]]

// A stored POST response, replayed for the same key and body.
final case class StoredResponse(status: Int, body: String, headers: Vector[(String, String)])

enum Reservation:
  // The key is new: the caller runs the request and then completes or releases the key.
  case Reserved

  // The same key and body finished before: replay this response; nothing runs again.
  case Replay(response: StoredResponse)

  // The same key with a different body.
  case Conflict

  // The same key and body is still running.
  case InProgress

trait IdempotencyStore:
  def reserve(key: String, bodyHash: String): Either[DownstreamError, Reservation]
  def complete(key: String, bodyHash: String, r: StoredResponse): Either[DownstreamError, Unit]
  def release(key: String): Either[DownstreamError, Unit]

// A bounded map with per-entry expiry. When full after evicting expired entries, the entry that
// expires first is dropped. Mutable state: a concurrent map plus this object's monitor for writes.
private[services] final class ExpiringMap[V](capacity: Int, clock: Clock, expiry: V => Long):
  private val map = ConcurrentHashMap[String, V]()

  private def evict(): Unit =
    val now = clock.nowMillis()
    map.entrySet().removeIf(e => expiry(e.getValue) <= now)
    while map.size() >= capacity do
      val first = map.asScala.minByOption((_, v) => expiry(v))
      first.foreach((k, _) => map.remove(k))

  def put(k: String, v: V): Unit = synchronized {
    if !map.containsKey(k) then evict()
    map.put(k, v)
  }

  def putIfAbsent(k: String, v: V): Option[V] = synchronized {
    get(k) match
      case Some(existing) => Some(existing)
      case None           =>
        evict()
        map.put(k, v)
        None
  }

  def update(k: String)(f: V => V): Option[V] = synchronized {
    get(k).map { v =>
      val n = f(v)
      map.put(k, n)
      n
    }
  }

  def remove(k: String): Unit = synchronized(map.remove(k))

  def get(k: String): Option[V] =
    Option(map.get(k)).filter(v => expiry(v) > clock.nowMillis())

  def size: Int = map.size()

final class InMemoryJobStore(capacity: Int, clock: Clock) extends JobStore:
  private val jobs = ExpiringMap[JobRecord](capacity, clock, _.expiresAtMillis)

  def create(job: JobRecord) = Right(jobs.put(job.jobId, job))

  def update(jobId: String)(f: JobRecord => JobRecord) = Right(jobs.update(jobId)(f))

  def get(jobId: String) = Right(jobs.get(jobId))

final class InMemoryQueryRecords(capacity: Int, clock: Clock) extends QueryRecordStore:
  private val records = ExpiringMap[QueryRecord](capacity, clock, _.expiresAtMillis)

  def put(r: QueryRecord) = Right(records.put(r.queryId, r))

  def get(queryId: String) = Right(records.get(queryId))

final class InMemoryEvidence(capacity: Int, clock: Clock) extends EvidenceStore:
  private val items = ExpiringMap[(EvidenceView, Long)](capacity, clock, _._2)

  def putAll(vs: Vector[EvidenceView], expiresAtMillis: Long) =
    Right(vs.foreach(v => items.put(v.evidenceId, (v, expiresAtMillis))))

  def get(evidenceId: String) = Right(items.get(evidenceId).map(_._1))

final class InMemoryIdempotency(capacity: Int, ttlMillis: Long, clock: Clock)
    extends IdempotencyStore:
  private final case class Entry(bodyHash: String, response: Option[StoredResponse], expires: Long)

  private val entries = ExpiringMap[Entry](capacity, clock, _.expires)

  def reserve(key: String, bodyHash: String): Either[DownstreamError, Reservation] =
    val fresh = Entry(bodyHash, None, clock.nowMillis() + ttlMillis)
    val out   = entries.putIfAbsent(key, fresh) match
      case None                              => Reservation.Reserved
      case Some(e) if e.bodyHash != bodyHash => Reservation.Conflict
      case Some(Entry(_, Some(r), _))        => Reservation.Replay(r)
      case Some(_)                           => Reservation.InProgress
    Right(out)

  def complete(key: String, bodyHash: String, r: StoredResponse) =
    Right(entries.put(key, Entry(bodyHash, Some(r), clock.nowMillis() + ttlMillis)))

  def release(key: String) = Right(entries.remove(key))

// Stopgap capacities of the in-memory stores (records per store). They bound memory between TTL
// evictions; a configuration key is proposed to domain-engineer (`services.query.max-records`).
object InMemoryLimits:
  val MaxRecords: Int = 10000
