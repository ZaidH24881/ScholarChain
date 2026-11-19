package scholarchain.services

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

  def serves(role: ServiceRole, r: Route): Boolean =
    role == ServiceRole.All || r.role.forall(_ == role)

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

// Readiness: named checks only; no value, configuration, or secret is shown.
final class Readiness(checks: Vector[(String, () => Boolean)]):
  def run(): Vector[(String, Boolean)] =
    checks.map { (n, f) =>
      val ok =
        try f()
        catch case NonFatal(_) => false
      (n, ok)
    }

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
    readiness: Readiness,
    breakers: Vector[CircuitBreaker],
    metrics: Metrics,
    log: ServiceLog,
    ids: IdSource,
    clock: Clock
)

final class ServiceApp(h: Handlers):
  private def ok(v: ujson.Obj): Either[ApiError, ApiResponse] = Right(ApiResponse.json(200, v))

  private val notReady = ApiError(ErrorCode.NotReady, "the runtime composition is not initialized")

  private def store[A](f: => Either[DownstreamError, A]): Either[ApiError, A] =
    h.storeGuard.call(() => f).left.map(_.apiError)

  private def bodyOf(r: ApiRequest): Either[ApiError, Array[Byte]] = r.body match
    case RequestBody.TooLarge(limit) =>
      val d = ujson.Obj("maxBytes" -> limit.toDouble)
      Left(ApiError(ErrorCode.PayloadTooLarge, "the body is too large", Some(d)))
    case RequestBody.Empty    => Right(Array.emptyByteArray)
    case RequestBody.Bytes(b) => Right(b)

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
    store(h.evidence.get(id)).flatMap(_.toRight(missing)).flatMap(v => ok(v.json))

  private def explain(id: String): Either[ApiError, ApiResponse] =
    val missing =
      ApiError(ErrorCode.QueryNotFound, "no such query", Some(ujson.Obj("queryId" -> id)))
    store(h.records.get(id)).flatMap(_.toRight(missing)).flatMap(q => ok(q.explain))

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
