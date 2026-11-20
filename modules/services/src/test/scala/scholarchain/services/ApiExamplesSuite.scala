package scholarchain.services

import java.nio.file.Files
import scala.jdk.CollectionConverters.*
import TestSupport.*

// Frozen API examples and their contract tests (Phase 10, gate item 4: "Request and response
// examples match contract tests"). The examples live in `src/test/resources/api-examples/`;
// `index.json` records, for each example, the route, method, path, query parameters, request
// body, and status. Two directions:
//   (a) decode: the examples for which the services hold a production parser or renderer go
//       through it and come back unchanged (`QueryRequestParser.parse`, `JobViews.json`,
//       `ApiError(...).response` with `ErrorCode`, `Cursor.decode`);
//   (b) match: every live response, from the fakes through the real routes, equals its frozen
//       example as a whole JSON value (keys, nesting, JSON types, array order) after a narrow,
//       type-preserving normalization of the listed paths only.
object ApiExamples:
  val Dir            = repoRoot.resolve("modules/services/src/test/resources/api-examples")
  val IndexFile      = "index.json"
  val JobIdText      = "<jobId>"
  val TimestampText  = "<timestamp>"
  val AuditRefText   = "<auditRef>"
  val RequestIdText  = "<requestId>"
  val TraceIdText    = "<traceId>"
  val FixedMillis    = 1763510400000L
  val FixedLatencyMs = 0.0

  type Kvs  = Vector[(String, ujson.Value)]
  type Muts = Vector[(String, ujson.Value)]

  // One normalization. Each one rewrites only a value of the stated JSON type at the stated path
  // (`a.b`, `*` for every array element); any other type, or a missing path, is left unchanged, so
  // a retyped, removed, or renamed field still differs from the example.
  enum Norm:
    // A string at `path` becomes `placeholder`.
    case Text(path: String, placeholder: String)
    // A number at `path` becomes `placeholder`.
    case Number(path: String, placeholder: Double)
    // In the string at `path`, the response's own top-level `jobId` value becomes `<jobId>`.
    case JobLink(path: String)

  import Norm.*

  // The object `kvs` with the value of key `k` replaced by `x` (key order kept).
  def replaced(kvs: Kvs, k: String, x: ujson.Value): ujson.Obj =
    ujson.Obj.from(kvs.map((kk, vv) => (kk, if kk == k then x else vv)))

  private def at(v: ujson.Value, path: List[String])(f: ujson.Value => ujson.Value): ujson.Value =
    (path, v) match
      case (Nil, x)                                => f(x)
      case ("*" :: t, ujson.Arr(a))                => ujson.Arr.from(a.map(at(_, t)(f)))
      case (k :: t, ujson.Obj(o)) if o.contains(k) => replaced(o.toVector, k, at(o(k), t)(f))
      case (_, x)                                  => x

  def normalize(v: ujson.Value, norms: Vector[Norm]): ujson.Value =
    val jobId = v.objOpt.flatMap(_.get("jobId")).flatMap(_.strOpt)
    norms.foldLeft(v) { (acc, n) =>
      n match
        case Text(p, ph) =>
          at(acc, p.split('.').toList) {
            case ujson.Str(_) => ujson.Str(ph)
            case other        => other
          }
        case Number(p, ph) =>
          at(acc, p.split('.').toList) {
            case ujson.Num(_) => ujson.Num(ph)
            case other        => other
          }
        case JobLink(p) =>
          at(acc, p.split('.').toList) {
            case ujson.Str(s) => ujson.Str(jobId.fold(s)(j => s.replace(j, JobIdText)))
            case other        => other
          }
    }

  private val jobFields = Vector(
    Text("jobId", JobIdText),
    JobLink("links.self"),
    JobLink("links.result"),
    Text("createdAt", TimestampText),
    Text("startedAt", TimestampText),
    Text("finishedAt", TimestampText)
  )

  private val resultFields = Vector(Text("jobId", JobIdText), JobLink("links.job"))

  private val explainFields =
    Vector(Number("stages.*.latencyMs", FixedLatencyMs), Text("auditRef", AuditRefText))

  private val errorFields =
    Vector(Text("error.requestId", RequestIdText), Text("error.traceId", TraceIdText))

  // One example: its name in the index, the route name in `RouteTable`, the request and response
  // files, and the normalized paths of its live response.
  final case class Ex(
      name: String,
      route: String,
      request: Option[String],
      response: String,
      norms: Vector[Norm]
  )

  private def get(name: String, route: String, norms: Vector[Norm] = Vector.empty): Ex =
    Ex(name, route, None, s"$name-response.json", norms)

  val Examples: Vector[Ex] = Vector(
    Ex(
      "query-sync",
      "query",
      Some("query-request-sync.json"),
      "query-response-sync.json",
      resultFields
    ),
    Ex(
      "query-async",
      "query",
      Some("query-request-async.json"),
      "query-response-async.json",
      jobFields
    ),
    get("job", "job", jobFields),
    get("job-result", "job-result", resultFields),
    get("evidence", "evidence"),
    get("explain", "explain", explainFields),
    get("graph-node", "graph-node"),
    get("graph-neighbors", "graph-neighbors"),
    get("healthz", "healthz"),
    get("readyz", "readyz"),
    get("error-invalid-json", "query", errorFields),
    get("metrics", "metrics")
  )

  def readText(file: String): String = Files.readString(Dir.resolve(file))

  def readJson(file: String): ujson.Value = ujson.read(readText(file))

  // One entry of `index.json`.
  final case class Entry(
      name: String,
      route: String,
      method: String,
      path: String,
      query: Map[String, String],
      authenticated: Boolean,
      request: Option[String],
      body: Option[String],
      response: String,
      status: Int
  )

  final case class Index(entries: Vector[Entry], bindings: Map[String, (String, String)])

  private def entryOf(e: ujson.Value): Entry =
    val o = e.obj
    Entry(
      e("name").str,
      e("route").str,
      e("method").str,
      e("path").str,
      o.get("query").fold(Map.empty[String, String])(_.obj.toMap.map((k, v) => (k, v.str))),
      e("authenticated").bool,
      o.get("request").map(_.str),
      o.get("body").map(_.str),
      e("response").str,
      e("status").num.toInt
    )

  lazy val index: Index =
    val js = readJson(IndexFile)
    val bs = js("bindings").obj.toMap.map((k, v) => (k, (v("example").str, v("path").str)))
    Index(js("examples").arr.toVector.map(entryOf), bs)

  // The value at a dotted path (`evidenceIds.0`): object keys, or array indexes.
  def valueAt(v: ujson.Value, path: String): ujson.Value =
    path.split('.').foldLeft(v)((acc, k) => if acc.arrOpt.isDefined then acc(k.toInt) else acc(k))

  // Every renamed, removed, retyped, and added field of a JSON value, at every depth, each as the
  // whole mutated value.
  def mutations(v: ujson.Value, path: String = "$"): Muts = v match
    case ujson.Obj(o) => objectMutations(o.toVector, path)
    case ujson.Arr(a) => arrayMutations(a.toVector, path)
    case _            => Vector.empty

  private def renamed(kvs: Kvs, k: String): ujson.Obj =
    ujson.Obj.from(kvs.map((kk, vv) => (if kk == k then k + "Renamed" else kk, vv)))

  private def removed(kvs: Kvs, k: String): ujson.Obj = ujson.Obj.from(kvs.filter(_._1 != k))

  private def objectMutations(kvs: Kvs, path: String): Muts =
    val own = kvs.flatMap { (k, x) =>
      Vector(
        s"$path.$k renamed" -> renamed(kvs, k),
        s"$path.$k removed" -> removed(kvs, k),
        s"$path.$k retyped" -> replaced(kvs, k, retype(x))
      )
    }
    val add = s"$path added" -> ujson.Obj.from(kvs :+ ("addedField" -> ujson.Null))
    val sub = kvs.flatMap { (k, x) =>
      mutations(x, s"$path.$k").map((w, m) => (w, replaced(kvs, k, m)))
    }
    (own :+ add) ++ sub

  private def arrayMutations(xs: Vector[ujson.Value], path: String): Muts =
    xs.zipWithIndex.flatMap { (x, i) =>
      mutations(x, s"$path[$i]").map((w, m) => (w, ujson.Arr.from(xs.updated(i, m))))
    }

  def retype(v: ujson.Value): ujson.Value = v match
    case ujson.Str(_)  => ujson.Num(1)
    case ujson.Num(n)  => ujson.Str(n.toString)
    case ujson.Bool(b) => ujson.Str(b.toString)
    case ujson.Null    => ujson.Num(0)
    case ujson.Obj(_)  => ujson.Arr()
    case ujson.Arr(_)  => ujson.Obj()

class ApiExamplesSuite extends munit.FunSuite:
  import ApiExamples.*

  private var opened: Option[Harness] = None

  override def afterAll(): Unit = opened.foreach(_.close())

  // The path of an index entry with each `{name}` bound from an earlier live response.
  private def bind(path: String, done: Map[String, ApiResponse]): String =
    index.bindings.foldLeft(path) { case (p, (name, (from, at))) =>
      if !p.contains(s"{$name}") then p
      else p.replace(s"{$name}", valueAt(json(done(from)), at).str)
    }

  // An async job is awaited through the job store, not the route, so the counters stay exact.
  private def awaitJob(h: Harness, id: String, name: String): Unit =
    val done = eventually(10000)(h.stores.jobs.get(id).toOption.flatten.exists(_.state.finished))
    assert(done, s"the job of $name did not finish")

  // Every example request, in index order, against one harness: the fixture graph, the production
  // rag workflow with the deterministic stub LLM, deterministic IDs, and one fixed clock.
  private lazy val live: Map[String, ApiResponse] =
    val clock = TestClock(FixedMillis)
    val setup = harness(clock = clock, workflowOf = r => Some(workflow(r, Llm.adaProfile, clock)))
    opened = Some(setup)
    index.entries.foldLeft(Map.empty[String, ApiResponse]) { (done, e) =>
      val path = bind(e.path, done)
      val body = e.request.map(readText).orElse(e.body)
      val auth = Option.when(e.authenticated)(ApiKeyValue)
      val resp = setup.app.handle(request(e.method, path, body, query = e.query, key = auth))
      if e.method == "POST" && resp.status == 202 then
        awaitJob(setup, json(resp)("jobId").str, e.name)
      done + (e.name -> resp)
    }

  private def entry(name: String): Entry = index.entries.find(_.name == name).get

  private def routeOf(name: String): Route = RouteTable.all.find(_.name == name).get

  // (b) match: one test per example.
  Examples.foreach { ex =>
    val r = routeOf(ex.route)
    test(s"match: ${ex.name} (${r.method} ${r.path}) equals ${ex.response}") {
      val e   = entry(ex.name)
      val res = live(ex.name)
      assertEquals(res.status, e.status, res.body)
      assert(res.header("Content-Type").exists(_.startsWith("application/json")), res.headers)
      val got = normalize(json(res), ex.norms)
      if !Files.exists(Dir.resolve(ex.response)) then
        fail(s"missing ${ex.response}; normalized live body:\n${ujson.write(got, indent = 2)}")
      val expected = readJson(ex.response)
      assertEquals(normalize(expected, ex.norms), expected, "the example holds placeholders only")
      assertEquals(got, expected)
    }
  }

  // (a) decode.
  test("decode: query request examples through QueryRequestParser.parse, re-encoded unchanged") {
    val parser = QueryRequestParser(
      baseConfig.services.query.maxQuestionChars,
      ragCfg.windows.map(_.name).toSet
    )
    val files = Vector(
      "query-request-sync.json"  -> QueryMode.Sync,
      "query-request-async.json" -> QueryMode.Async
    )
    files.foreach { (f, mode) =>
      val bytes = Files.readAllBytes(Dir.resolve(f))
      val query = parser.parse(bytes).fold[QueryRequest](e => fail(s"$f: ${e.message}"), identity)
      assertEquals(query.mode, mode)
      val back = ujson.Obj(
        "question"    -> query.question,
        "mode"        -> query.mode.wire,
        "sessionId"   -> query.sessionId.fold[ujson.Value](ujson.Null)(ujson.Str(_)),
        "constraints" -> query.constraints.json
      )
      assertEquals(back: ujson.Value, readJson(f), f)
    }
  }

  private def optText(v: ujson.Value): Option[String] = v match
    case ujson.Null => None
    case x          => Some(x.str)

  private def jobErrorOf(v: ujson.Value): Option[JobError] = v match
    case ujson.Null => None
    case e          => Some(JobError(e("code").str, e("message").str, None))

  private def jobRecordOf(v: ujson.Value): JobRecord =
    JobRecord(
      v("jobId").str,
      v("queryId").str,
      "session-not-rendered",
      v("mode").str,
      JobState.values.find(_.wire == v("state").str).get,
      v("stage").str,
      v("createdAt").str,
      optText(v("startedAt")),
      optText(v("finishedAt")),
      jobErrorOf(v("error")),
      0L
    )

  test("decode: job examples rebuilt as JobRecord values and re-rendered by JobViews.json") {
    Vector("query-response-async.json", "job-response.json").foreach { f =>
      val ex = readJson(f)
      assertEquals(JobViews.json(jobRecordOf(ex)): ujson.Value, ex, f)
    }
  }

  test("decode: the error example rebuilt with ApiError(...).response and its ErrorCode") {
    val ex   = readJson("error-invalid-json-response.json")
    val e    = ex("error")
    val code = ErrorCode.values.find(_.wire == e("code").str)
    assertEquals(code, Some(ErrorCode.InvalidJson))
    val details = e.obj.get("details").map(d => ujson.Obj.from(d.obj))
    val ctx     = RequestContext(e("requestId").str, e("traceId").str, "span", 0L)
    val r       = ApiError(code.get, e("message").str, details).response(ctx)
    assertEquals(r.status, code.get.status)
    assertEquals(r.status, entry("error-invalid-json").status)
    assertEquals(json(r), ex)
  }

  test("decode: the neighbors example's nextCursor through Cursor.decode, re-encoded unchanged") {
    val page = readJson("graph-neighbors-response.json")("page")
    val next = page("nextCursor").str
    val back = Cursor.decode(next)
    assert(back.isRight, back)
    val (offset, hash) = back.toOption.get
    assertEquals(offset.toDouble, page("returned").num, "the next page starts after this one")
    assertEquals(hash.length, 16)
    assertEquals(Cursor.encode(offset, hash), next)
  }

  // R5-8: the embedded core records go through core's own decoders (`Json.decode` with the core
  // codecs, which reject unknown keys, missing fields, unknown enum strings, and unsupported
  // schema versions) and re-encode to the same JSON value. The evidence route's
  // `supporting.provenance` is the rag supporting-fact shape (no `contentHash`), not core
  // `Provenance`; it is matched as a whole by the match test only.
  private def roundTrip[A: upickle.default.ReadWriter](file: String, path: String): A =
    val v       = valueAt(readJson(file), path)
    val decoded = scholarchain.core.Json
      .decode[A](ujson.write(v))
      .fold(e => fail(s"$file $path does not decode with core's decoder: $e"), identity)
    assertEquals(ujson.read(scholarchain.core.Json.encode(decoded)), v, s"$file $path")
    decoded

  test("decode: embedded answer, plan, and provenance examples through core's decoders") {
    Vector("query-response-sync.json", "job-result-response.json").foreach { f =>
      val a = roundTrip[scholarchain.core.AnswerResponse](f, "answer")
      assertEquals(a.queryId, readJson(f)("queryId").str, f)
    }
    val plan = roundTrip[scholarchain.core.QueryPlan]("explain-response.json", "plan")
    assertEquals(plan.queryId, readJson("explain-response.json")("queryId").str)
    val p = roundTrip[scholarchain.core.Provenance]("evidence-response.json", "provenance")
    assertEquals(p.sourceRecordId, readJson("evidence-response.json")("sourceUri").str)
    // the decoders are strict: an added field or a wrong schema version is refused
    val extra = ujson.read(ujson.write(valueAt(readJson("explain-response.json"), "plan")))
    extra("reasoning") = "x"
    assert(scholarchain.core.Json.decode[scholarchain.core.QueryPlan](ujson.write(extra)).isLeft)
  }

  // Inventory: the directory holds exactly the mapped files; the index agrees with the mapping and
  // the route table; every route has an example; no example holds a secret or a configured value.
  test("inventory: exactly the mapped example files, every route covered, no secret or config") {
    val files  = Files.list(Dir).iterator.asScala.map(_.getFileName.toString).toSet
    val mapped = Set(IndexFile) ++ Examples.flatMap(e => e.request.toVector :+ e.response)
    assertEquals(files, mapped)
    assertEquals(index.entries.map(_.name), Examples.map(_.name))
    index.entries.zip(Examples).foreach { (e, ex) =>
      assertEquals((e.route, e.request, e.response), (ex.route, ex.request, ex.response), e.name)
      val rt = routeOf(e.route)
      assertEquals(e.method, rt.method, e.name)
      assertEquals(e.authenticated, rt.authenticated, e.name)
      assert(rt.bind(RouteTable.segments(e.path)).isDefined, e.name)
      assert(e.request.isEmpty || e.body.isEmpty, e.name)
    }
    assertEquals(Examples.map(_.route).toSet, RouteTable.all.map(_.name).toSet)
    val configured = required.collect {
      case (k, v) if k.endsWith("_BUCKET") || k.endsWith("_ENDPOINT") => v
    }
    val forbidden = Vector(ApiKeyValue, Llm.ReasoningMarker) ++ configured
    files.foreach { f =>
      val text = readText(f)
      val _    = ujson.read(text)
      forbidden.foreach(s => assert(!text.contains(s), s"$f contains a forbidden value"))
    }
  }

  // A renamed, removed, retyped, or added field anywhere in any live response breaks the match.
  test("field changes fail: every rename, removal, retype, and addition breaks the match") {
    Examples.foreach { ex =>
      val base     = json(live(ex.name))
      val expected = readJson(ex.response)
      assertEquals(normalize(base, ex.norms), expected, ex.name)
      val all = mutations(base)
      assert(all.nonEmpty, ex.name)
      all.foreach { (what, m) =>
        assertNotEquals(normalize(m, ex.norms), expected, s"${ex.name} $what")
      }
    }
  }
