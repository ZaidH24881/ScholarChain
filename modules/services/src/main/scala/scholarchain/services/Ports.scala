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
// configuration and a record capacity (`services.query.max-records`), and evicts expired records
// when a new key finds it full (unfinished records, such as in-progress reservations and running
// jobs, are never evicted).
//
// SINGLE-INSTANCE AND NON-DURABLE (Phase 11, human ruling 5, until Phase 14). The in-memory job,
// idempotency, query-record, and evidence stores live in one JVM:
//   - they are not shared between processes, so two tasks (or two ECS services of different
//     roles) each see only their own jobs and records: a job created by one task is unknown to
//     another, and an Idempotency-Key replays only on the task that first saw it;
//   - they are lost on every restart or redeploy: running jobs, replay protection, and finished
//     query records and evidence disappear.
// Deploy the services as one task until the DynamoDB stores replace them (owner storage-engineer
// for the adapters, service-engineer for the wiring; carry-forward of ruling 5).
//
// PHASE 14 DISCLOSURE (human rulings D5/D7 and E1 point 5, `docs/agent-runs/phase-14/
// human-rulings.md`). Phase 14 keeps these in-memory stores in the deployed service:
//   - the ECS query service runs one task (`query_max_count = 1`, T3), so within one task's
//     lifetime jobs, replays, explain records, and evidence lookups behave as specified;
//   - during a rolling deployment the old and the new task overlap briefly; a request routed to
//     the other task sees none of the first task's jobs, Idempotency-Key reservations, or evidence
//     (404, or a second paid workflow run for a replayed key), and every record is lost when the
//     old task stops. Run no smoke test during a deployment;
//   - capacity is bounded by `services.query.max-records` per store; when full of unexpired,
//     unfinished records, new jobs and reservations are refused with 503 until TTLs pass;
//   - the image-standin backend writes audit records (query sessions, evidence bundles, query
//     audits) under `services.runtime.image-standin.audit-root` (default `/tmp/scholarchain/audit`),
//     task-local storage that is lost when the task stops (E1 point 5: accepted and disclosed).
// PHASE 15: with `services.runtime.request-records = dynamodb` the evidence views and the latest
// explain record are also written to the `query-records` table (`SharedRecords.scala`), so the
// separate evidence service can serve them. Everything above still holds for jobs, job results, and
// idempotency.
// The table key schemas (PK/SK, the `expiresAt` TTL attribute, and the conditional-write rules of
// the `service-jobs`, `idempotency-keys`, and `query-records` tables) are specified in
// `modules/storage/docs/storage-contract.md`, section 3 (work order 25).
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

  // The latest finished record of a query ID (the explain route).
  def get(queryId: String): Either[DownstreamError, Option[QueryRecord]]

  // The record of one job (the job result): a later job with the same query ID never replaces it.
  def byJob(jobId: String): Either[DownstreamError, Option[QueryRecord]]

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

// A bounded map with per-entry expiry. A new key that finds the map full first drops the expired
// entries, then the evictable entry that expires first. An entry that is not `evictable` (an
// in-progress idempotency reservation, a queued or running job) is never dropped before it
// expires: when only such entries remain, the new key is refused (`false`, the caller's typed
// 503). The scan over the entries runs only when the map is full, never on an ordinary insert.
// Mutable state: a concurrent map plus this object's monitor for writes.
private[services] final class ExpiringMap[V](
    capacity: Int,
    clock: Clock,
    expiry: V => Long,
    evictable: V => Boolean = (_: V) => true
):
  private val map = ConcurrentHashMap[String, V]()

  // Makes room for one new key; false when every live entry is not evictable.
  private def room(): Boolean =
    if map.size() < capacity then true
    else
      val now = clock.nowMillis()
      map.entrySet().removeIf(e => expiry(e.getValue) <= now)
      while map.size() >= capacity && dropOne() do ()
      map.size() < capacity

  private def dropOne(): Boolean =
    val first = map.asScala.filter((_, v) => evictable(v)).minByOption((_, v) => expiry(v))
    first.foreach((k, _) => map.remove(k))
    first.isDefined

  // Stores `v` under `k`; false (nothing stored) when `k` is new and there is no room.
  def put(k: String, v: V): Boolean = synchronized {
    val ok = map.containsKey(k) || room()
    if ok then map.put(k, v)
    ok
  }

  // Right(Some(existing)) for a live key, Right(None) when `v` was stored, Left(()) when full.
  def putIfAbsent(k: String, v: V): Either[Unit, Option[V]] = synchronized {
    get(k) match
      case Some(existing) => Right(Some(existing))
      case None           =>
        map.remove(k)
        if room() then
          map.put(k, v)
          Right(None)
        else Left(())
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

// A store refusal when only unfinished records fill it (typed 503 QUEUE_FULL).
private def full(stored: Boolean): Either[DownstreamError, Unit] =
  Either.cond(stored, (), DownstreamError.Full("store"))

// Queued and running jobs are never evicted; only finished ones make room.
final class InMemoryJobStore(capacity: Int, clock: Clock) extends JobStore:
  private val jobs = ExpiringMap[JobRecord](capacity, clock, _.expiresAtMillis, _.state.finished)

  def create(job: JobRecord) = full(jobs.put(job.jobId, job))

  def update(jobId: String)(f: JobRecord => JobRecord) = Right(jobs.update(jobId)(f))

  def get(jobId: String) = Right(jobs.get(jobId))

// Records are keyed by job, so a job's result is its own even when a later job of the same session
// and question (the same query ID) finishes after it. `get(queryId)` is the latest finished record
// of that query ID (the explain route).
final class InMemoryQueryRecords(capacity: Int, clock: Clock) extends QueryRecordStore:
  private val records = ExpiringMap[QueryRecord](capacity, clock, _.expiresAtMillis)
  private val latest  = ExpiringMap[QueryRecord](capacity, clock, _.expiresAtMillis)

  def put(r: QueryRecord) =
    full(records.put(r.jobId, r) && latest.put(r.queryId, r))

  def get(queryId: String) = Right(latest.get(queryId))

  def byJob(jobId: String) = Right(records.get(jobId))

final class InMemoryEvidence(capacity: Int, clock: Clock) extends EvidenceStore:
  private val items = ExpiringMap[(EvidenceView, Long)](capacity, clock, _._2)

  def putAll(vs: Vector[EvidenceView], expiresAtMillis: Long) =
    full(vs.forall(v => items.put(v.evidenceId, (v, expiresAtMillis))))

  def get(evidenceId: String) = Right(items.get(evidenceId).map(_._1))

// An in-progress reservation is never evicted (a later key would otherwise free its key and let a
// duplicate POST run the workflow twice); only completed records make room. When every record is
// in progress, a new key is refused with the typed 503 QUEUE_FULL.
final class InMemoryIdempotency(capacity: Int, ttlMillis: Long, clock: Clock)
    extends IdempotencyStore:
  private final case class Entry(bodyHash: String, response: Option[StoredResponse], expires: Long)

  private val entries = ExpiringMap[Entry](capacity, clock, _.expires, _.response.isDefined)

  def reserve(key: String, bodyHash: String): Either[DownstreamError, Reservation] =
    val fresh = Entry(bodyHash, None, clock.nowMillis() + ttlMillis)
    entries.putIfAbsent(key, fresh) match
      case Left(())                                 => Left(DownstreamError.Full("store"))
      case Right(None)                              => Right(Reservation.Reserved)
      case Right(Some(e)) if e.bodyHash != bodyHash => Right(Reservation.Conflict)
      case Right(Some(Entry(_, Some(r), _)))        => Right(Reservation.Replay(r))
      case Right(Some(_))                           => Right(Reservation.InProgress)

  def complete(key: String, bodyHash: String, r: StoredResponse) =
    full(entries.put(key, Entry(bodyHash, Some(r), clock.nowMillis() + ttlMillis)))

  def release(key: String) = Right(entries.remove(key))
