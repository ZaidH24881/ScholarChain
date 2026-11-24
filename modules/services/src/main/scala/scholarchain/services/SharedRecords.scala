package scholarchain.services

import java.util.concurrent.{
  ExecutionException,
  ExecutorService,
  RejectedExecutionException,
  TimeUnit,
  TimeoutException
}
import scala.util.control.NonFatal
import scholarchain.storage.{Clock, RequestRecord, RequestRecordStore, StorageError}

// ---------------------------------------------------------------------------------------------
// The shared request records (Phase 15, prep-interfaces section 3): `services.runtime
// .request-records = dynamodb`. The query service writes the evidence views and the explain record
// of each finished query through to the `query-records` table; the evidence service reads them.
// Jobs, job results, and idempotency stay in the query task's memory, and the query task's own
// memory copies still serve whatever happens to a write.
// ---------------------------------------------------------------------------------------------

/**
 * Evidence and explain views over storage's [[RequestRecordStore]]. A stored document is exactly
 * the JSON body the GET route returns. `closer` releases the DynamoDB client.
 */
final class SharedRecords(store: RequestRecordStore, closer: () => Unit = () => ()):
  import SharedRecords.*

  def putEvidence(v: EvidenceView, finishedAtMillis: Long): Either[StorageError, Unit] =
    store
      .putEvidence(v.evidenceId, EvidenceSchema, ujson.write(v.json), finishedAtMillis)
      .map(_ => ())

  def putExplain(
      queryId: String,
      explain: ujson.Obj,
      finishedAtMillis: Long
  ): Either[StorageError, Unit] =
    store.putExplain(queryId, ExplainSchema, ujson.write(explain), finishedAtMillis).map(_ => ())

  def evidence(id: String): Either[DownstreamError, Option[ujson.Obj]] =
    view(store.evidence(id, EvidenceSchema))

  def explain(queryId: String): Either[DownstreamError, Option[ujson.Obj]] =
    view(store.explain(queryId, ExplainSchema))

  def close(): Unit = closer()

  private def view(
      r: Either[StorageError, Option[RequestRecord]]
  ): Either[DownstreamError, Option[ujson.Obj]] =
    r.left.map(DownstreamError.of(Port, _)).flatMap {
      case None      => Right(None)
      case Some(rec) =>
        val parsed =
          try ujson.read(rec.recordJson).objOpt.map(ujson.Obj.from(_))
          catch case NonFatal(_) => None
        parsed
          .toRight(DownstreamError.Final(Port, "a stored record is not a JSON object"))
          .map(Some(_))
    }

object SharedRecords:
  val Port: String = "records"

  /** Schema versions of the stored documents. */
  val EvidenceSchema: String = "evidence-view-v1"
  val ExplainSchema: String  = "explain-view-v1"

/**
 * Writes one finished query through to the shared records. A failure is logged and counted
 * (`records.written`, `records.write_failed`) and never reaches the answer.
 *
 * The writes of one query run on the bounded `executor`, one after another: the evidence views,
 * then the explain record, so a reader that finds the explain record can read its evidence. The job
 * waits for them at most `maxWait` (and at most `boundMillis`); slower writes go on in the
 * background. After `boundMillis` no further write starts. An item that storage refuses as too
 * large is skipped; any other failure stops the remaining writes of that query, because the next
 * call would most likely fail the same way after the same retries.
 */
final class RecordPublisher(
    shared: SharedRecords,
    executor: ExecutorService,
    boundMillis: Long,
    clock: Clock,
    log: ServiceLog,
    metrics: Metrics
):
  def publish(
      queryId: String,
      evidence: Vector[EvidenceView],
      explain: ujson.Obj,
      finishedAtMillis: Long,
      maxWaitMillis: Long
  ): Unit =
    try
      val f =
        executor.submit((() => writeAll(queryId, evidence, explain, finishedAtMillis)): Runnable)
      try f.get(math.max(0L, math.min(boundMillis, maxWaitMillis)), TimeUnit.MILLISECONDS)
      catch
        case _: TimeoutException =>
          metrics.inc("records.write_pending")
          log.warn("records.write_pending", None, "queryId" -> queryId)
        case _: ExecutionException =>
          failed(queryId, "unexpected", evidence.size + 1)
        case _: InterruptedException => Thread.currentThread().interrupt()
    catch case _: RejectedExecutionException => failed(queryId, "saturated", evidence.size + 1)

  private def failed(queryId: String, reason: String, items: Int): Unit =
    metrics.inc("records.write_failed", items.toLong)
    log.warn(
      "records.write_failed",
      None,
      "queryId" -> queryId,
      "reason"  -> reason,
      "items"   -> items.toDouble
    )

  private def writeAll(
      queryId: String,
      evidence: Vector[EvidenceView],
      explain: ujson.Obj,
      finishedAtMillis: Long
  ): Unit =
    val deadline                                         = clock.nowMillis() + boundMillis
    val writes: Vector[() => Either[StorageError, Unit]] =
      evidence.map(v => () => shared.putEvidence(v, finishedAtMillis)) :+
        (() => shared.putExplain(queryId, explain, finishedAtMillis))

    @scala.annotation.tailrec
    def go(rest: Vector[() => Either[StorageError, Unit]]): Unit = rest match
      case w +: tail =>
        if clock.nowMillis() >= deadline then failed(queryId, "deadline", rest.size)
        else
          val out =
            try w()
            catch case NonFatal(e) => Left(StorageError.Invalid(e.getClass.getSimpleName))
          out match
            case Right(()) =>
              metrics.inc("records.written")
              go(tail)
            case Left(e: StorageError.ItemTooLarge) =>
              failed(queryId, e.productPrefix, 1)
              go(tail)
            case Left(e) => failed(queryId, e.productPrefix, rest.size)
      case _ => ()
    go(writes)
