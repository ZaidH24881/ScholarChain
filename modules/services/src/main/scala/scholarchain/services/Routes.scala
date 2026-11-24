package scholarchain.services

import java.util.concurrent.{
  Callable,
  CompletableFuture,
  ExecutionException,
  ExecutorService,
  RejectedExecutionException,
  TimeUnit,
  TimeoutException
}
import scala.util.control.NonFatal
import scholarchain.core.config.ServiceRole
import scholarchain.storage.Clock

// ---------------------------------------------------------------------------------------------
// The route table and the request pipeline. Routes are thin: parse the path and parameters, call
// one application service or port, and map the result to JSON or a typed error.
//
// Pipeline of every request: request and trace IDs (accepted or generated); the route lookup;
// authentication for every `/v1` path and `/metrics` (before the role filter, so an unauthenticated
// caller learns nothing about which routes exist); the role filter (a route of another role is the
// typed 404); the handler; the ID headers on the response; one access log line and the counters.
// ---------------------------------------------------------------------------------------------

// One route: method, path template segments (`{x}` binds a segment), owning role, and whether it
// needs the API key.
final case class Route(
    method: String,
    template: Vector[String],
    role: Option[ServiceRole],
    authenticated: Boolean,
    name: String
):
  def bind(segments: Vector[String]): Option[Map[String, String]] =
    if segments.size != template.size then None
    else
      val pairs = template.zip(segments)
      val fixed = pairs.forall((t, s) => t.startsWith("{") || t == s)
      Option.when(fixed)(pairs.collect {
        case (t, s) if t.startsWith("{") => (t.drop(1).dropRight(1), s)
      }.toMap)

  def path: String = template.mkString("/", "/", "")

object RouteTable:
  private def segs(p: String): Vector[String] = p.split('/').toVector.filter(_.nonEmpty)

  private def r(m: String, p: String, role: Option[ServiceRole], auth: Boolean, name: String) =
    Route(m, segs(p), role, auth, name)

  import ServiceRole.*

  val all: Vector[Route] = Vector(
    r("GET", "/healthz", None, false, "healthz"),
    r("GET", "/readyz", None, false, "readyz"),
    r("GET", "/metrics", None, true, "metrics"),
    r("POST", "/v1/query", Some(Query), true, "query"),
    r("GET", "/v1/jobs/{jobId}", Some(Jobs), true, "job"),
    r("GET", "/v1/jobs/{jobId}/result", Some(Jobs), true, "job-result"),
    r("GET", "/v1/evidence/{evidenceId}", Some(Evidence), true, "evidence"),
    r("GET", "/v1/graph/nodes/{nodeId}", Some(Graph), true, "graph-node"),
    r("GET", "/v1/graph/nodes/{nodeId}/neighbors", Some(Graph), true, "graph-neighbors"),
    r("GET", "/v1/explain/{queryId}", Some(Explain), true, "explain")
  )

  def segments(path: String): Vector[String] = segs(path)

  // The route owners a role serves besides itself (Phase 15, prep-interfaces section 2): the
  // deployed `query` service also serves the jobs routes, whose state lives in its memory, and the
  // deployed `evidence` service also serves the explain route.
  private def alsoServes(role: ServiceRole): Set[ServiceRole] = role match
    case Query    => Set(Jobs)
    case Evidence => Set(Explain)
    case _        => Set.empty

  def serves(role: ServiceRole, r: Route): Boolean =
    role == ServiceRole.All || r.role.forall(o => o == role || alsoServes(role)(o))

  // Whether a role runs the workflow (and so needs the LLM client and its key). The graph, evidence,
  // and explain roles only read.
  def runsWorkflow(role: ServiceRole): Boolean = role match
    case All | Query | Jobs         => true
    case Graph | Evidence | Explain => false

  // Whether a role writes or reads the shared request records.
  def usesRecords(role: ServiceRole): Boolean = role match
    case All | Query | Evidence | Explain => true
    case Graph | Jobs                     => false

// Identifiers taken from the path: printable ASCII without spaces, bounded length.
object PathIds:
  private val Form = "^[\\x21-\\x7e]{1,512}$".r

  def check(name: String, v: String): Either[ApiError, String] =
    val d = ujson.Obj("parameter" -> name)
    Either.cond(
      Form.matches(v),
      v,
      ApiError(ErrorCode.InvalidParameter, s"malformed $name", Some(d))
    )

// Readiness: named checks only; no value, configuration, or secret is shown. The checks run on
// the bounded `executor` and all of them together get `timeoutMillis`
// (`operations.downstream-timeout-ms`): a check that has not answered by then, that throws, or
// that the saturated executor cannot start is failing, and the hung check is interrupted. So
// `/readyz` answers within the bound even when a check hangs (for example a Secrets Manager read).
//
// Concurrent probes share one evaluation (Phase 11, B16a-3): the first probe runs the checks, and
// every probe that arrives while that evaluation is in flight waits for its result instead of
// submitting the checks again. The executor (one thread and one queue slot per check) therefore
// never sees more than one evaluation's tasks plus the leftovers of an interrupted hung check, so
// any number of concurrent probes (ALB nodes in several zones plus the ECS health check) cannot
// saturate it and turn a healthy task into a spurious 503. A waiting probe waits at most the
// timeout plus `Readiness.WaiterSlackMillis`; if the shared result has not arrived by then, every
// check counts as failing. Mutable state: the in-flight evaluation, under this object's monitor.
final class Readiness(
    checks: Vector[(String, () => Boolean)],
    timeoutMillis: Long,
    executor: ExecutorService
):
  private var inFlight = Option.empty[CompletableFuture[Vector[(String, Boolean)]]]

  private def allFailing: Vector[(String, Boolean)] = checks.map((n, _) => (n, false))

  def run(): Vector[(String, Boolean)] =
    val (leader, shared) = synchronized {
      inFlight match
        case Some(f) => (false, f)
        case None    =>
          val f = CompletableFuture[Vector[(String, Boolean)]]()
          inFlight = Some(f)
          (true, f)
    }
    if leader then
      var out = allFailing
      try out = evaluate()
      finally
        synchronized { inFlight = None }
        val _ = shared.complete(out)
      out
    else
      try shared.get(timeoutMillis + Readiness.WaiterSlackMillis, TimeUnit.MILLISECONDS)
      catch
        case _: TimeoutException | _: ExecutionException => allFailing
        case _: InterruptedException                     =>
          Thread.currentThread().interrupt()
          allFailing

  private def evaluate(): Vector[(String, Boolean)] =
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
    val started  = checks.map { (n, f) =>
      val task: Callable[Boolean] = () =>
        try f()
        catch case NonFatal(_) => false
      val fut =
        try Some(executor.submit(task))
        catch case _: RejectedExecutionException => None
      (n, fut)
    }
    started.map { (n, fut) =>
      val ok = fut.exists { f =>
        val left = math.max(0L, deadline - System.nanoTime())
        try f.get(left, TimeUnit.NANOSECONDS)
        catch
          case _: TimeoutException =>
            f.cancel(true)
            false
          case _: ExecutionException   => false
          case _: InterruptedException =>
            f.cancel(true)
            Thread.currentThread().interrupt()
            false
      }
      (n, ok)
    }

object Readiness:
  // How much longer than the check timeout a probe waits for an evaluation already in flight.
  val WaiterSlackMillis: Long = 250L

// Everything the handlers call.
final case class Handlers(
    role: ServiceRole,
    metricsEnabled: Boolean,
    maxBodyBytes: Long,
    auth: Authenticator,
    query: Option[QueryService],
    graph: Option[GraphService],
    storeGuard: Guard,
    jobs: JobStore,
    records: QueryRecordStore,
    evidence: EvidenceStore,
    shared: Option[SharedRecords],
    recordsGuard: Guard,
    readiness: Readiness,
    breakers: Vector[CircuitBreaker],
    metrics: Metrics,
    log: ServiceLog,
    ids: IdSource,
    clock: Clock
)

// What the HTTP transport serves: one typed response per request. [[ServiceApp]] is the routes of
// one composition; `LateRuntime` (Main.scala) serves an unready composition until the runtime is
// installed.
trait RequestHandler:
  def handle(r: ApiRequest): ApiResponse

final class ServiceApp(h: Handlers) extends RequestHandler:
  private def ok(v: ujson.Obj): Either[ApiError, ApiResponse] = Right(ApiResponse.json(200, v))

  private val notReady = ApiError(ErrorCode.NotReady, "the runtime composition is not initialized")

  private def store[A](f: => Either[DownstreamError, A]): Either[ApiError, A] =
    h.storeGuard.call(() => f).left.map(_.apiError)

  private def bodyOf(r: ApiRequest): Either[ApiError, Array[Byte]] =
    val body = r.body match
      case RequestBody.Deferred(read) => read()
      case b                          => b
    body match
      case RequestBody.TooLarge(limit) =>
        val d = ujson.Obj("maxBytes" -> limit.toDouble)
        Left(ApiError(ErrorCode.PayloadTooLarge, "the body is too large", Some(d)))
      case RequestBody.TimedOut(ms) =>
        val d   = ujson.Obj("timeoutMs" -> ms.toDouble)
        val msg = "the request body did not arrive within the read timeout"
        Left(ApiError(ErrorCode.RequestTimeout, msg, Some(d)))
      case RequestBody.Bytes(b)                        => Right(b)
      case RequestBody.Empty | RequestBody.Deferred(_) => Right(Array.emptyByteArray)

  private def jsonType(r: ApiRequest): Either[ApiError, Unit] =
    val ct = r.header("Content-Type").map(_.toLowerCase(java.util.Locale.ROOT).trim)
    val ok = ct.exists(c => c == "application/json" || c.startsWith("application/json;"))
    Either.cond(
      ok,
      (),
      ApiError(ErrorCode.UnsupportedMediaType, "Content-Type must be application/json")
    )

  private def healthz: Either[ApiError, ApiResponse] = ok(ujson.Obj("status" -> "ok"))

  private def readyz: Either[ApiError, ApiResponse] =
    val results = h.readiness.run()
    val ready   = results.forall(_._2)
    val checks  =
      ujson.Obj.from(results.map((n, b) => (n, ujson.Str(if b then "ok" else "failing"))))
    val body = ujson.Obj("status" -> (if ready then "ready" else "not_ready"), "checks" -> checks)
    Right(ApiResponse.json(if ready then 200 else 503, body))

  private def metricsBody: Either[ApiError, ApiResponse] =
    val counters = ujson.Obj.from(h.metrics.snapshot.map((k, v) => (k, ujson.Num(v.toDouble))))
    val breakers = ujson.Obj.from(h.breakers.map(b => (b.name, ujson.Str(b.state.wire))))
    val depth    = h.query.fold(0)(_.queueDepth).toDouble
    ok(ujson.Obj("counters" -> counters, "circuitBreakers" -> breakers, "queueDepth" -> depth))

  private def query(r: ApiRequest, ctx: RequestContext): Either[ApiError, ApiResponse] =
    for
      svc  <- h.query.toRight(notReady)
      _    <- jsonType(r)
      body <- bodyOf(r)
    yield svc.submit(
      body,
      r.header("Idempotency-Key").map(_.trim),
      ctx,
      {
        case Right(o) => ApiResponse.json(o.status, o.body, o.headers)
        case Left(e)  => e.response(ctx)
      }
    )

  private def job(id: String): Either[ApiError, ApiResponse] =
    for
      j <- store(h.jobs.get(id)).flatMap(
        _.toRight(ApiError(ErrorCode.JobNotFound, "no such job", Some(ujson.Obj("jobId" -> id))))
      )
      r <- ok(JobViews.json(j))
    yield r

  private def jobResult(id: String): Either[ApiError, ApiResponse] =
    h.query
      .toRight(notReady)
      .flatMap(_.finished(id))
      .map(o => ApiResponse.json(o.status, o.body, o.headers))

  private def evidence(id: String): Either[ApiError, ApiResponse] =
    val missing =
      ApiError(ErrorCode.EvidenceNotFound, "no such evidence", Some(ujson.Obj("evidenceId" -> id)))
    store(h.evidence.get(id)).flatMap {
      case Some(v) => ok(v.json)
      case None    => sharedView(missing)(_.evidence(id))
    }

  private def explain(id: String): Either[ApiError, ApiResponse] =
    val missing =
      ApiError(ErrorCode.QueryNotFound, "no such query", Some(ujson.Obj("queryId" -> id)))
    store(h.records.get(id)).flatMap {
      case Some(q) => ok(q.explain)
      case None    => sharedView(missing)(_.explain(id))
    }

  // The shared record behind a view that this task's memory does not hold: absent is the typed 404;
  // a DynamoDB failure is the typed 503 (NOT_READY, or CIRCUIT_OPEN while the breaker is open).
  private def sharedView(missing: ApiError)(
      read: SharedRecords => Either[DownstreamError, Option[ujson.Obj]]
  ): Either[ApiError, ApiResponse] =
    h.shared match
      case None    => Left(missing)
      case Some(s) =>
        h.recordsGuard
          .call(() => read(s))
          .left
          .map {
            case e @ (DownstreamError.CircuitOpen(_, _) | DownstreamError.Busy(_)) => e.apiError
            case e                                                                 =>
              h.metrics.inc("records.read_failed")
              h.log.warn("records.read_failed", None, "reason" -> e.productPrefix)
              val d = ujson.Obj("port" -> e.portName)
              ApiError(ErrorCode.NotReady, "the request records are unavailable", Some(d), Some(1L))
          }
          .flatMap(_.toRight(missing))
          .flatMap(ok)

  private def graphNode(id: String): Either[ApiError, ApiResponse] =
    h.graph.toRight(notReady).flatMap(_.node(id)).flatMap(ok)

  private def graphNeighbors(id: String, r: ApiRequest): Either[ApiError, ApiResponse] =
    h.graph.toRight(notReady).flatMap(_.neighbors(id, r)).flatMap(ok)

  private def dispatch(route: Route, p: Map[String, String], r: ApiRequest, ctx: RequestContext) =
    def id(name: String)(f: String => Either[ApiError, ApiResponse]) =
      PathIds.check(name, p(name)).flatMap(f)
    route.name match
      case "healthz" => healthz
      case "readyz"  => readyz
      case "metrics" =>
        if h.metricsEnabled then metricsBody
        else Left(ApiError(ErrorCode.NotFound, "no such route"))
      case "query"           => query(r, ctx)
      case "job"             => id("jobId")(job)
      case "job-result"      => id("jobId")(jobResult)
      case "evidence"        => id("evidenceId")(evidence)
      case "graph-node"      => id("nodeId")(graphNode)
      case "graph-neighbors" => id("nodeId")(graphNeighbors(_, r))
      case "explain"         => id("queryId")(explain)
      case _                 => Left(ApiError(ErrorCode.NotFound, "no such route"))

  private def needsAuth(segments: Vector[String], route: Option[Route]): Boolean =
    route.fold(segments.headOption.contains("v1"))(_.authenticated)

  private def resolve(r: ApiRequest, ctx: RequestContext): (String, Either[ApiError, ApiResponse]) =
    val segments = RouteTable.segments(r.path)
    val matching = RouteTable.all.flatMap(rt => rt.bind(segments).map((rt, _)))
    val exact    = matching.find(_._1.method == r.method)
    val route    = exact.map(_._1).orElse(matching.headOption.map(_._1))
    val authed   = if needsAuth(segments, route) then authenticate(r) else Right(())
    val name     = route.fold("unmatched")(_.name)
    val out      = authed.flatMap { _ =>
      exact match
        case Some((rt, _)) if !RouteTable.serves(h.role, rt) =>
          Left(ApiError(ErrorCode.NotFound, "no such route"))
        case Some((rt, params)) => dispatch(rt, params, r, ctx)
        case None if matching.exists(m => RouteTable.serves(h.role, m._1)) =>
          val allow = matching.map(_._1.method).distinct.sorted.mkString(", ")
          Left(
            ApiError(
              ErrorCode.MethodNotAllowed,
              "method not allowed",
              extraHeaders = Vector("Allow" -> allow)
            )
          )
        case None => Left(ApiError(ErrorCode.NotFound, "no such route"))
    }
    (name, out)

  private def authenticate(r: ApiRequest): Either[ApiError, Unit] =
    h.auth.check(r) match
      case AuthOutcome.Allowed => Right(())
      case AuthOutcome.Denied  =>
        h.metrics.inc("auth.denied")
        Left(ApiError(ErrorCode.Unauthorized, "authentication required"))
      case AuthOutcome.Unavailable =>
        h.metrics.inc("auth.unavailable")
        Left(ApiError(ErrorCode.NotReady, "authentication is unavailable", None, Some(1L)))

  // The whole pipeline. Never throws: an unexpected failure is the typed 500.
  def handle(r: ApiRequest): ApiResponse =
    val ctx         = RequestIds.context(r, h.ids, h.clock)
    val (name, out) =
      try resolve(r, ctx)
      catch
        case NonFatal(e) =>
          h.log.warn("request.error", Some(ctx), "exception" -> e.getClass.getSimpleName)
          ("error", Left(ApiError(ErrorCode.Internal, "internal error")))
    val resp = out.fold(_.response(ctx), identity).withHeaders(RequestIds.headers(ctx))
    h.metrics.inc(s"http.$name.${resp.status}")
    h.log.info(
      "request",
      Some(ctx),
      "method"    -> r.method,
      "route"     -> name,
      "status"    -> resp.status.toDouble,
      "errorCode" -> out.left.toOption.fold[ujson.Value](ujson.Null)(e => ujson.Str(e.code.wire)),
      "latencyMs" -> (h.clock.nowMillis() - ctx.receivedAtMillis).toDouble
    )
    resp
