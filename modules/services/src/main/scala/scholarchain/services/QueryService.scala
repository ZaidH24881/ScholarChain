package scholarchain.services

import java.time.Instant
import java.util.concurrent.{
  ArrayBlockingQueue,
  ExecutionException,
  Future,
  RejectedExecutionException,
  ThreadPoolExecutor,
  TimeUnit,
  TimeoutException
}
import scala.util.control.NonFatal
import scholarchain.core.{QueryOperation, StableHash}
import scholarchain.storage.Clock

// ---------------------------------------------------------------------------------------------
// POST /v1/query and the jobs it creates. The request is validated, an idempotency record is
// reserved, a job is created, and `collab-workflow-v1` runs on the bounded workflow executor
// (`services.query.async-workers` threads, a queue of `async-queue-capacity`; a full queue is a
// typed 503 with Retry-After). `mode: "sync"` waits for the job within
// `operations.synchronous-deadline-ms`; `mode: "async"` returns 202 with the job reference.
// ---------------------------------------------------------------------------------------------

enum QueryMode(val wire: String):
  case Sync  extends QueryMode("sync")
  case Async extends QueryMode("async")

final case class QueryRequest(
    question: String,
    mode: QueryMode,
    sessionId: Option[String],
    constraints: Constraints
)

// Validation of the request body. Top-level keys: question, mode, sessionId, constraints.
// Constraint keys allowed by the rag plan allowlist: `windowName` (a configured window) and
// `operation` (a core QueryOperation). Every other constraint, including the institution, venue,
// and topic filters that the run cannot apply, is a typed 422 UNSUPPORTED_CONSTRAINT before any
// workflow stage runs; it is never turned into an abstention.
final class QueryRequestParser(maxQuestionChars: Int, windowNames: Set[String]):
  private val TopKeys       = Set("question", "mode", "sessionId", "constraints")
  private val SessionIdForm = "^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$".r

  private def invalid(msg: String, field: String): ApiError =
    ApiError(ErrorCode.InvalidRequest, msg, Some(ujson.Obj("field" -> field)))

  private def unsupported(name: String, why: String): ApiError =
    val d = ujson.Obj("constraint" -> name, "reason" -> why)
    ApiError(ErrorCode.UnsupportedConstraint, "the query constraint is not supported", Some(d))

  def parseJson(bytes: Array[Byte]): Either[ApiError, ujson.Obj] =
    val parsed =
      try Right(ujson.read(bytes))
      catch case NonFatal(_) => Left(ApiError(ErrorCode.InvalidJson, "the body is not valid JSON"))
    parsed.flatMap(
      _.objOpt.map(ujson.Obj.from(_)).toRight(invalid("the body must be a JSON object", ""))
    )

  private def question(o: ujson.Obj): Either[ApiError, String] =
    o.value.get("question").flatMap(_.strOpt).map(_.trim) match
      case None                 => Left(invalid("question must be a string", "question"))
      case Some(q) if q.isEmpty => Left(invalid("question must not be empty", "question"))
      case Some(q)              =>
        val n = q.codePointCount(0, q.length)
        val d = ujson.Obj("field" -> "question", "maxChars" -> maxQuestionChars.toDouble)
        val e = ApiError(ErrorCode.InvalidRequest, "question is too long", Some(d))
        Either.cond(n <= maxQuestionChars, q, e)

  private def mode(o: ujson.Obj): Either[ApiError, QueryMode] =
    o.value.get("mode") match
      case None | Some(ujson.Null) => Right(QueryMode.Sync)
      case Some(v)                 =>
        val m = v.strOpt.flatMap(s => QueryMode.values.find(_.wire == s))
        m.toRight(invalid("mode must be \"sync\" or \"async\"", "mode"))

  private def session(o: ujson.Obj): Either[ApiError, Option[String]] =
    o.value.get("sessionId") match
      case None | Some(ujson.Null) => Right(None)
      case Some(v)                 =>
        v.strOpt
          .filter(SessionIdForm.matches)
          .map(Some(_))
          .toRight(invalid("malformed sessionId", "sessionId"))

  private def constraint(
      acc: Either[ApiError, Constraints],
      kv: (String, ujson.Value)
  ): Either[ApiError, Constraints] =
    acc.flatMap { c =>
      kv match
        case ("windowName", v) =>
          v.strOpt.filter(windowNames) match
            case Some(w) => Right(c.copy(windowName = Some(w)))
            case None    => Left(unsupported("windowName", "not a configured window"))
        case ("operation", v) =>
          v.strOpt.flatMap(s => QueryOperation.fromWire(s).toOption) match
            case Some(op) => Right(c.copy(operation = Some(op)))
            case None     => Left(unsupported("operation", "not an allowlisted operation"))
        case (k, _) => Left(unsupported(k.take(64), "not in the plan allowlist"))
    }

  private def constraints(o: ujson.Obj): Either[ApiError, Constraints] =
    o.value.get("constraints") match
      case None | Some(ujson.Null) => Right(Constraints.Empty)
      case Some(ujson.Obj(kvs))    => kvs.toVector.foldLeft(Right(Constraints.Empty))(constraint)
      case Some(_)                 => Left(invalid("constraints must be an object", "constraints"))

  def parse(bytes: Array[Byte]): Either[ApiError, QueryRequest] =
    for
      o <- parseJson(bytes)
      unknown = o.value.keys.filterNot(TopKeys).toVector.sorted
      _ <- Either.cond(
        unknown.isEmpty,
        (),
        invalid("unknown field", unknown.headOption.getOrElse("").take(64))
      )
      q <- question(o)
      m <- mode(o)
      s <- session(o)
      c <- constraints(o)
    yield QueryRequest(q, m, s, c)

// The settings of the query service, from configuration.
final case class QuerySettings(
    maxQuestionChars: Int,
    asyncQueueCapacity: Int,
    asyncWorkers: Int,
    jobTtlMillis: Long,
    synchronousDeadlineMillis: Long
)

// The outcome of a POST: the response status, the body, and extra headers (Location).
final case class QueryOutcome(status: Int, body: ujson.Obj, headers: Vector[(String, String)])

final class QueryService(
    settings: QuerySettings,
    workflow: WorkflowPort,
    workflowGuard: Guard,
    storeGuard: Guard,
    jobs: JobStore,
    records: QueryRecordStore,
    evidence: EvidenceStore,
    idempotency: IdempotencyStore,
    clock: Clock,
    ids: IdSource,
    log: ServiceLog,
    metrics: Metrics,
    publisher: Option[RecordPublisher] = None
):
  val parser = QueryRequestParser(settings.maxQuestionChars, workflow.windows.map(_._1).toSet)

  // The workflow executor: fixed workers, a bounded queue, and rejection (never caller-runs).
  private val executor = ThreadPoolExecutor(
    settings.asyncWorkers,
    settings.asyncWorkers,
    0L,
    TimeUnit.MILLISECONDS,
    ArrayBlockingQueue[Runnable](settings.asyncQueueCapacity),
    ThreadPoolExecutor.AbortPolicy()
  )

  def queueDepth: Int = executor.getQueue.size()

  def close(): Unit = executor.shutdownNow()

  private val IdempotencyKeyForm = "^[\\x21-\\x7e]{1,255}$".r

  private def now: String = Instant.ofEpochMilli(clock.nowMillis()).toString

  private def store[A](f: => Either[DownstreamError, A]): Either[ApiError, A] =
    storeGuard.call(() => f).left.map(_.apiError)

  private def retryAfterSeconds: Long =
    math.max(1L, (settings.synchronousDeadlineMillis + 999L) / 1000L)

  private def jobJson(j: JobRecord): ujson.Obj = JobViews.json(j)

  // Runs the workflow for one job and records the outcome. Never throws.
  private def execute(job: JobRecord, req: QueryRequest): Unit =
    val _ = jobs.update(job.jobId)(
      _.copy(state = JobState.Running, stage = workflow.workflowVersion, startedAt = Some(now))
    )
    val out =
      try workflowGuard.call(() => workflow.run(req.question, job.sessionId, job.createdAt))
      catch case NonFatal(e) => Left(DownstreamError.Final("workflow", e.getClass.getSimpleName))
    val expires = clock.nowMillis() + settings.jobTtlMillis
    out match
      case Right(r) =>
        val result  = QueryViews.result(r, job.jobId, req.constraints, workflow.windows)
        val explain = QueryViews.explain(r, workflow.workflowVersion)
        val rec     = QueryRecord(r.queryId, job.jobId, r.answer, result, explain, expires)
        val views   = QueryViews.evidence(r)
        val saved   = for
          _ <- records.put(rec)
          _ <- evidence.putAll(views, expires)
        yield ()
        saved match
          case Right(()) =>
            // written through before the job is reported finished, so that a caller who reads the
            // evidence service right after the answer finds it; never past the caller's deadline
            publisher.foreach(
              _.publish(r.queryId, views, explain, clock.nowMillis(), publishWait(job))
            )
            metrics.inc("jobs.succeeded")
            val _ = jobs.update(job.jobId)(
              _.copy(
                state = JobState.Succeeded,
                stage = "completed",
                finishedAt = Some(now),
                expiresAtMillis = expires
              )
            )
            log.info(
              "query.finished",
              None,
              "jobId"       -> job.jobId,
              "queryId"     -> r.queryId,
              "abstention"  -> r.abstention.fold[ujson.Value](ujson.Null)(a => ujson.Str(a.code)),
              "evidence"    -> r.answer.evidenceIds.size.toDouble,
              "auditErrors" -> r.auditErrors.size.toDouble
            )
          case Left(e) => fail(job, e, expires)
      case Left(e) => fail(job, e, expires)

  // How long a finished job may wait for its shared-record writes: what is left of a synchronous
  // caller's deadline, less a margin to answer in. An asynchronous job has no waiting caller, so the
  // publisher's own bound applies.
  private def publishWait(job: JobRecord): Long =
    if job.mode != QueryMode.Sync.wire then Long.MaxValue
    else
      val age = clock.nowMillis() - Instant.parse(job.createdAt).toEpochMilli
      math.max(
        0L,
        settings.synchronousDeadlineMillis - age - QueryService.AnswerMarginMillis
      )

  private def fail(job: JobRecord, e: DownstreamError, expires: Long): Unit =
    metrics.inc("jobs.failed")
    val err = e.apiError
    val je  = JobError(err.code.wire, err.message, err.retryAfterSeconds)
    val _   = jobs.update(job.jobId)(
      _.copy(
        state = JobState.Failed,
        stage = "failed",
        finishedAt = Some(now),
        error = Some(je),
        expiresAtMillis = expires
      )
    )
    log.warn(
      "query.failed",
      None,
      "jobId" -> job.jobId,
      "code"  -> err.code.wire,
      "port"  -> e.portName
    )

  private def accepted(job: JobRecord): QueryOutcome =
    QueryOutcome(202, jobJson(job), Vector("Location" -> Links.job(job.jobId)))

  private def waitFor(
      job: JobRecord,
      f: Future[?],
      ctx: RequestContext
  ): Either[ApiError, QueryOutcome] =
    val left = settings.synchronousDeadlineMillis - (clock.nowMillis() - ctx.receivedAtMillis)
    val done =
      try
        f.get(math.max(1L, left), TimeUnit.MILLISECONDS)
        true
      catch
        case _: TimeoutException     => false
        case _: ExecutionException   => true
        case _: InterruptedException =>
          Thread.currentThread().interrupt()
          false
    if done then
      finished(job.jobId).left.map {
        case e if e.code == ErrorCode.JobFailed => failure(job.jobId).getOrElse(e)
        case e                                  => e
      }
    else
      metrics.inc("query.deadline_exceeded")
      val d = ujson.Obj(
        "jobId"      -> job.jobId,
        "queryId"    -> job.queryId,
        "location"   -> Links.job(job.jobId),
        "deadlineMs" -> settings.synchronousDeadlineMillis.toDouble
      )
      val e = ApiError(
        ErrorCode.DeadlineExceeded,
        "the synchronous deadline passed; the job continues",
        Some(d),
        extraHeaders = Vector("Location" -> Links.job(job.jobId))
      )
      Left(e)

  // The typed error a failed job recorded (the synchronous response of a failed job).
  private def failure(jobId: String): Option[ApiError] =
    for
      j  <- jobs.get(jobId).toOption.flatten
      je <- j.error
      c  <- ErrorCode.values.find(_.wire == je.code)
    yield
      val d = ujson.Obj("jobId" -> j.jobId, "location" -> Links.job(j.jobId))
      ApiError(c, je.message, Some(d), je.retryAfterSeconds)

  // The outcome of a finished job: its result, or its typed failure.
  def finished(jobId: String): Either[ApiError, QueryOutcome] =
    for
      j <- store(jobs.get(jobId)).flatMap(_.toRight(ApiError(ErrorCode.JobNotFound, "no such job")))
      out <- j.state match
        case JobState.Succeeded =>
          store(records.byJob(j.jobId)).flatMap {
            case Some(r) => Right(QueryOutcome(200, r.result, Vector.empty))
            case None    => Left(ApiError(ErrorCode.QueryNotFound, "the job result has expired"))
          }
        case JobState.Failed =>
          val code = j.error.map(_.code).getOrElse(ErrorCode.Internal.wire)
          val d    = ujson.Obj("jobId" -> j.jobId, "cause" -> code)
          Left(ApiError(ErrorCode.JobFailed, "the job failed", Some(d)))
        case s =>
          val d = ujson.Obj("jobId" -> j.jobId, "state" -> s.wire)
          Left(ApiError(ErrorCode.JobNotComplete, "the job has not finished", Some(d)))
    yield out

  // Creates the job and hands it to the executor; a full queue fails the job and is a 503.
  private def start(
      req: QueryRequest,
      ctx: RequestContext
  ): Either[ApiError, (JobRecord, Future[?])] =
    val sessionId = req.sessionId.getOrElse("s-" + ids.hex(16))
    val created   = now
    val job       = JobRecord(
      "job-" + ids.hex(16),
      workflow.queryIdOf(sessionId, req.question),
      sessionId,
      req.mode.wire,
      JobState.Queued,
      "queued",
      created,
      None,
      None,
      None,
      clock.nowMillis() + settings.jobTtlMillis
    )
    store(jobs.create(job)).flatMap { _ =>
      try
        val f = executor.submit((() => execute(job, req)): Runnable)
        metrics.inc(s"query.${req.mode.wire}")
        Right((job, f))
      catch
        case _: RejectedExecutionException =>
          metrics.inc("query.queue_full")
          val je =
            JobError(ErrorCode.QueueFull.wire, "the query queue is full", Some(retryAfterSeconds))
          val _ = jobs.update(job.jobId)(
            _.copy(state = JobState.Failed, stage = "rejected", error = Some(je))
          )
          Left(
            ApiError(ErrorCode.QueueFull, "the query queue is full", None, Some(retryAfterSeconds))
          )
    }

  private def run(req: QueryRequest, ctx: RequestContext): Either[ApiError, QueryOutcome] =
    log.info(
      "query.received",
      Some(ctx),
      "mode"           -> req.mode.wire,
      "questionChars"  -> req.question.codePointCount(0, req.question.length).toDouble,
      "questionHash"   -> StableHash.contentHash(req.question),
      "constraintKeys" -> ujson.Arr.from(req.constraints.json.value.keys.map(ujson.Str(_)))
    )
    start(req, ctx).flatMap { (job, f) =>
      req.mode match
        case QueryMode.Async => Right(accepted(job))
        case QueryMode.Sync  => waitFor(job, f, ctx)
    }

  // Responses that created a job are stored for replay: 200, 202, and the 504 deadline response
  // (which names the job). Anything else releases the key, so a retry may run.
  private def storable(r: Either[ApiError, QueryOutcome]): Boolean = r match
    case Right(_)                                        => true
    case Left(e) if e.code == ErrorCode.DeadlineExceeded => true
    case _                                               => false

  // The full POST: body validation, idempotency, then the run. `respond` renders an outcome.
  def submit(
      body: Array[Byte],
      idempotencyKey: Option[String],
      ctx: RequestContext,
      respond: Either[ApiError, QueryOutcome] => ApiResponse
  ): ApiResponse =
    parser.parse(body) match
      case Left(e)    => respond(Left(e))
      case Right(req) =>
        idempotencyKey match
          case None      => respond(run(req, ctx))
          case Some(key) =>
            if !IdempotencyKeyForm.matches(key) then
              respond(Left(ApiError(ErrorCode.InvalidIdempotencyKey, "malformed Idempotency-Key")))
            else idempotent(key, StableHash.contentHash(body), req, ctx, respond)

  private def idempotent(
      key: String,
      hash: String,
      req: QueryRequest,
      ctx: RequestContext,
      respond: Either[ApiError, QueryOutcome] => ApiResponse
  ): ApiResponse =
    store(idempotency.reserve(key, hash)) match
      case Left(e)                     => respond(Left(e))
      case Right(Reservation.Conflict) =>
        metrics.inc("idempotency.conflict")
        val msg = "the Idempotency-Key was used with a different body"
        respond(Left(ApiError(ErrorCode.IdempotencyConflict, msg)))
      case Right(Reservation.InProgress) =>
        val msg = "a request with this Idempotency-Key is still running"
        respond(Left(ApiError(ErrorCode.IdempotencyInProgress, msg, None, Some(1L))))
      case Right(Reservation.Replay(stored)) =>
        metrics.inc("idempotency.replayed")
        val body = IdempotentReplay.rebind(stored.status, stored.body, ctx)
        ApiResponse(stored.status, stored.headers :+ ("Idempotent-Replayed" -> "true"), body)
      case Right(Reservation.Reserved) =>
        // The reservation is settled (completed or released) on every path: an exception in the
        // run or in rendering releases it, so a retry is not refused as in progress until the TTL.
        var settled                                           = false
        def settle(done: Either[DownstreamError, Unit]): Unit =
          settled = true
          done.left.foreach(e =>
            log.warn("idempotency.store_failed", Some(ctx), "port" -> e.portName)
          )
        try
          val out  = run(req, ctx)
          val resp = respond(out)
          val kept = resp.headers.filter(h => Replayed.contains(h._1))
          settle(
            if storable(out) then
              idempotency.complete(key, hash, StoredResponse(resp.status, resp.body, kept))
            else idempotency.release(key)
          )
          resp
        finally if !settled then settle(idempotency.release(key))

  // Headers kept in an idempotency record (request and trace IDs are the replaying request's).
  private val Replayed = Set("Location", "Retry-After", ApiResponse.JsonType._1)

object QueryService:
  // Kept back from a synchronous deadline when waiting for shared-record writes.
  val AnswerMarginMillis: Long = 500L

// A replayed error body (the stored 504 DEADLINE_EXCEEDED) names the replaying request: its
// `error.requestId` and `error.traceId` are replaced, so they match the response headers. Success
// bodies hold no request IDs and are replayed byte for byte.
object IdempotentReplay:
  def rebind(status: Int, body: String, ctx: RequestContext): String =
    if status < 400 then body
    else
      val parsed =
        try Some(ujson.read(body))
        catch case NonFatal(_) => None
      val rebound = for
        root <- parsed
        obj  <- root.objOpt
        err  <- obj.get("error").flatMap(_.objOpt)
      yield
        err("requestId") = ctx.requestId
        err("traceId") = ctx.traceId
        ujson.write(root)
      rebound.getOrElse(body)
object JobViews:
  private def opt(s: Option[String]): ujson.Value = s.fold[ujson.Value](ujson.Null)(ujson.Str(_))

  def json(j: JobRecord): ujson.Obj =
    val links = ujson.Obj("self" -> Links.job(j.jobId), "explain" -> Links.explain(j.queryId))
    if j.state == JobState.Succeeded then links("result") = Links.jobResult(j.jobId)
    ujson.Obj(
      "apiVersion" -> "v1",
      "jobId"      -> j.jobId,
      "queryId"    -> j.queryId,
      "mode"       -> j.mode,
      "state"      -> j.state.wire,
      "stage"      -> j.stage,
      "createdAt"  -> j.createdAt,
      "startedAt"  -> opt(j.startedAt),
      "finishedAt" -> opt(j.finishedAt),
      "error"      -> j.error.fold[ujson.Value](ujson.Null)(e =>
        ujson.Obj("code" -> e.code, "message" -> e.message)
      ),
      "links" -> links
    )
