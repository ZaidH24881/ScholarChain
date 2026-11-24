package scholarchain.services

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import java.util.concurrent.atomic.AtomicLong
import scholarchain.core.*
import scholarchain.core.config.{ConfigLoader, ScholarChainRuntimeConfig}
import scholarchain.rag.context.{SemanticContextBuilder, SemanticContextLimits}
import scholarchain.rag.embedding.Utf8UpperBoundEstimator
import scholarchain.rag.runtime.*
import scholarchain.storage.*

// Fakes for the services tests: a small collaboration graph behind the rag `RuntimeReads` port,
// a deterministic stub LLM behind rag's `MessagesTransport`, an in-memory audit sink, a
// capturing log sink, deterministic IDs, and the production composition over them. No network
// beyond a loopback test server, no paid call, no AWS.
object Fx:
  val Run      = "run-" + "a" * 32
  val Snapshot = "snap-2026-11-01"
  val Policy   = "graph-v1+er-v3"
  val All      = YearWindow(1900, 2100)
  val Recent   = YearWindow(2015, 2026)
  val Early    = YearWindow(2010, 2014)

  final case class P(id: String, name: String)

  val Ada     = P("openalex:A1", "Ada Lovelace")
  val Alan    = P("openalex:A2", "Alan Turing")
  val Grace   = P("openalex:A3", "Grace Hopper")
  val Barbara = P("openalex:A7", "Barbara Liskov")
  val people  = Vector(Ada, Alan, Grace, Barbara)

  def prov(kind: RecordKind, src: String): Provenance =
    Provenance(SourceType.ScholarChain, Snapshot, src, Run, Some(Policy), None, kind.current)

  private def edgesIn(w: YearWindow): Vector[(P, P, Long, Double)] =
    if w == Early then Vector((Ada, Alan, 1L, 1.0))
    else Vector((Ada, Alan, 3L, 2.5), (Alan, Grace, 1L, 1.0), (Ada, Barbara, 2L, 1.5))

  val windows: Vector[YearWindow] = Vector(All, Early, Recent)

  def coauthorEdge(a: P, b: P, j: Long, wt: Double, w: YearWindow): CoauthorEdge =
    val (x, y) = if a.id < b.id then (a.id, b.id) else (b.id, a.id)
    val id     = CoauthorEdgeId.derive(x, y, w, Policy).toOption.get
    CoauthorEdge(
      RecordKind.CoauthorEdge.current,
      id,
      x,
      y,
      w,
      j,
      YearWindow(math.max(w.startYear, 2016), math.min(w.endYear, 2020)),
      wt,
      Vector(s"doi:10.1000/${x.drop(10)}-${y.drop(10)}"),
      prov(RecordKind.CoauthorEdge, s"pair/$x/$y")
    )

  val edges: Vector[(YearWindow, CoauthorEdge)] =
    windows.flatMap(w => edgesIn(w).map((a, b, j, wt) => (w, coauthorEdge(a, b, j, wt, w))))

  private def touches(e: CoauthorEdge, id: String): Boolean =
    e.researcherA == id || e.researcherB == id

  def neighbours(id: String, w: YearWindow): Vector[CoauthorEdge] =
    edges.filter((ew, e) => ew == w && touches(e, id)).map(_._2)

  def otherEnd(e: CoauthorEdge, from: String): String =
    if e.researcherA == from then e.researcherB else e.researcherA

  def communityOf(id: String): String = "community:" + (if id == Grace.id then Grace.id else Ada.id)

  def componentOf(id: String): String = "component:" + Ada.id

  def metricsOf(id: String, w: YearWindow): Option[ResearcherMetrics] =
    val es = neighbours(id, w)
    Option.when(es.nonEmpty && (w != Early || id == Ada.id)) {
      ResearcherMetrics(
        RecordKind.ResearcherMetrics.current,
        id,
        w,
        es.map(_.jointPublicationCount).sum,
        es.size.toLong,
        es.map(_.jointPublicationCount).sum,
        1.5,
        es.size.toLong + 1,
        es.flatMap(_.representativeWorkIds).take(1),
        es.map(_.weight).sum,
        componentOf(id),
        Some(communityOf(id)),
        Some(BridgeMetric("participationCoefficient", 0.25)),
        Some(es.size),
        prov(RecordKind.ResearcherMetrics, s"researcher-metrics/$id")
      )
    }

  def bridgeOf(id: String, w: YearWindow): Option[ResearcherBridge] =
    metricsOf(id, w).map { m =>
      val es = neighbours(id, w)
      ResearcherBridge(
        RecordKind.ResearcherBridge.current,
        id,
        w,
        communityOf(id),
        es.size.toLong,
        m.weightedDegree,
        0L,
        0.0,
        0L,
        Some(0.0),
        Some(0.0),
        prov(RecordKind.ResearcherBridge, s"bridge/$id")
      )
    }

  def node(p: P): ResearcherNode =
    ResearcherNode(p.id, Some(p.name), Some(NameFold.fold(p.name)), Some(4L))

  private def membershipOf(id: String, w: YearWindow): Option[CommunityMembership] =
    val kind = RecordKind.CommunityMembership
    val size = people.count(p => communityOf(p.id) == communityOf(id)).toLong
    metricsOf(id, w).map(_ =>
      CommunityMembership(kind.current, id, w, communityOf(id), size, prov(kind, s"m/$id"))
    )

  private def communityRecord(cid: String, w: YearWindow): CommunityRecord =
    val size = people.count(p => communityOf(p.id) == cid).toLong
    CommunityRecord(
      RecordKind.Community.current,
      cid,
      w,
      size,
      size - 1,
      size - 1.0,
      2 * size,
      2.0 * size,
      "weighted-label-propagation",
      Map("maxIterations" -> "10"),
      3,
      true,
      prov(RecordKind.Community, cid)
    )

  private def link(from: String, e: CoauthorEdge): EvidencedLink =
    val other = otherEnd(e, from)
    val span  = e.collaborationSpan
    val l     = CoauthorLink(
      other,
      people.find(_.id == other).map(_.name),
      s"ge:${e.edgeId.drop(3)}",
      "w",
      e.window,
      e.jointPublicationCount,
      e.weight,
      span.startYear,
      span.endYear,
      e.edgeId
    )
    EvidencedLink(l, e)

  // The rag runtime read port over the fixture graph. `fault` may fail or slow any read by name;
  // `calls` counts reads by name.
  class Reads extends RuntimeReads:
    @volatile var fault: String => Option[StorageError] = _ => None
    @volatile var delayMillis: Long                     = 0L
    private val counts = scala.collection.concurrent.TrieMap.empty[String, Int]

    def calls(name: String): Int = counts.getOrElse(name, 0)

    private def on[A](name: String)(a: => A): Read[A] =
      counts.updateWith(name)(n => Some(n.getOrElse(0) + 1))
      if delayMillis > 0 then Thread.sleep(delayMillis)
      fault(name).toLeft(a)

    def graphRunId = on("graphRunId")(Run)
    val snapshot   = Snapshot

    def researcher(id: String) = on("researcher")(people.find(_.id == id).map(node))

    def researchersByName(n: String, limit: Int) =
      on("researchersByName")(people.filter(p => NameFold.fold(p.name) == n).map(node).take(limit))

    def directCoauthors(id: String, w: YearWindow, limit: Int) =
      on("directCoauthors")(
        neighbours(id, w).sortBy(e => (-e.weight, e.edgeId)).take(limit).map(link(id, _))
      )

    def pairEdge(a: String, b: String, w: YearWindow) =
      on("pairEdge")(neighbours(a, w).find(touches(_, b)).map(link(a, _)))

    def works(id: String, w: YearWindow, limit: Int) =
      on("works")(
        neighbours(id, w)
          .flatMap(_.representativeWorkIds)
          .distinct
          .take(limit)
          .map(x => WorkNode(x, Some(s"Title of $x"), Some(2018), None))
      )

    def shortestPaths(a: String, b: String, w: YearWindow, depth: Int, limit: Int) =
      on("shortestPaths")(Vector.empty)

    def metrics(id: String, w: YearWindow) = on("metrics")(metricsOf(id, w))

    def compareWindows(id: String, a: YearWindow, b: YearWindow) =
      on("compareWindows")(TemporalComparison(id, a, b, metricsOf(id, a), metricsOf(id, b)))

    def rankResearchers(m: CollaborationMetric, w: YearWindow, limit: Int) =
      on("rankResearchers")(Ranking(m, w, Run, Vector.empty[RankedRow[ResearcherMetrics]]))

    def rankBridges(w: YearWindow, limit: Int) =
      on("rankBridges")(
        Ranking(CollaborationMetric.BridgeScore, w, Run, Vector.empty[RankedRow[ResearcherBridge]])
      )

    def membership(id: String, w: YearWindow) = on("membership")(membershipOf(id, w))

    def bridge(id: String, w: YearWindow) = on("bridge")(bridgeOf(id, w))

    def component(cid: String, w: YearWindow) =
      val kind = RecordKind.Component
      on("component")(
        Some(ComponentRecord(kind.current, cid, w, people.size.toLong, prov(kind, cid)))
      )

    def community(cid: String, w: YearWindow) = on("community")(Some(communityRecord(cid, w)))

    def neighbourCommunities(id: String, w: YearWindow, limit: Int) =
      val ls = neighbours(id, w).take(limit).map(link(id, _))
      on("neighbourCommunities")(
        (CrossCommunityView(id, w, membershipOf(id, w), Vector.empty, ls.size, true), Vector.empty)
      )

    def decisionsFor(id: String, limit: Int) = on("decisionsFor")(Some(Vector.empty))

    def searchVectors(kind: SummaryKind, v: Vector[Float], topK: Int, f: Option[VectorFilter]) =
      on("searchVectors")(Vector.empty)

    def readContext(textRef: String) =
      Left(StorageError.NotFound(Service.S3, "NoSuchKey", textRef))

  // The storage neighbourhood read over the fixture graph: storage's own validation and walk
  // (`Neighbourhoods.validate`, `Neighbourhoods.walk`) over the `Reads` fixture, so the faults,
  // delays, and call counts of `Reads` apply to the graph routes. Each hop reads only the selected
  // edge types, at most `fanout` of each.
  final class Hoods(reads: Reads, limits: NeighbourhoodLimits) extends NeighbourhoodReads:
    def neighbourhood(request: NeighbourhoodRequest) =
      Neighbourhoods.validate(request, limits).flatMap { r =>
        val coauthors = r.edgeTypes.contains(EdgeType.CoauthoredWith)
        val authored  = r.edgeTypes.contains(EdgeType.Authored)
        Neighbourhoods.walk(
          r,
          id => reads.researcher(id).map(_.nonEmpty),
          from =>
            for
              ls <-
                if coauthors then reads.directCoauthors(from, r.window, r.fanout)
                else Right(Vector.empty)
              ws <- if authored then reads.works(from, r.window, r.fanout) else Right(Vector.empty)
            yield NeighbourhoodHop(ls, ws)
        )
      }

  // Fixture limits with storage's production fanout formula
  // (`CollaborationReads.neighbourhoodLimits`: maxFanout = min(graph-limit, max-lookups-per-call)).
  def limitsOf(rc: ScholarChainRuntimeConfig): NeighbourhoodLimits =
    val g = rc.core.retrieval.graphLimit
    val l = rc.reads.maxLookupsPerCall
    NeighbourhoodLimits(rc.services.graph.maxDepth, math.min(g, l), g, l)

  // An audit sink that keeps everything in memory.
  final class Sink extends AuditSink:
    @volatile var audits: Vector[Array[Byte]] = Vector.empty

    def recordPlan(s: String, p: QueryPlan, at: String) = Right(())

    def recordAnswer(s: String, a: AnswerResponse) = Right(())

    def putBundle(b: EvidenceBundle) = Right(())

    def writeAudit(snapshot: String, runId: String, q: String, bytes: Array[Byte]) =
      synchronized(audits :+= bytes)
      AuditSink.key(snapshot, runId, bytes).map(k => s"memory://${k.relative}")

// A Messages transport that answers from a function and records every request (the
// deterministic stub LLM; rag's own client abstraction, so `BudgetedLlm` limits still apply).
final class StubMessages(f: LlmRequest => Either[LlmFailure, LlmReply]) extends MessagesTransport:
  val modelId: String                        = "claude-haiku-5-5"
  @volatile var requests: Vector[LlmRequest] = Vector.empty

  def send(r: LlmRequest): Either[LlmFailure, LlmReply] =
    synchronized(requests :+= r)
    f(r)

// Model replies: the planner's plan and the synthesis claims, built like the rag tests do.
object Llm:
  // Free text that a model might produce as reasoning; it must never reach an API response.
  val ReasoningMarker = "MODEL-REASONING-MARKER-7f3a"

  def reply(text: String): Either[LlmFailure, LlmReply] =
    Right(LlmReply(text, Some("end_turn"), Some(LlmUsage(1000, 200))))

  private def strs(xs: Vector[String]): ujson.Arr = ujson.Arr.from(xs.map(ujson.Str(_)))

  def planJson(op: String, names: Vector[String], window: String = "2015-2026"): String =
    ujson.write(
      ujson.Obj(
        "decision"          -> "PLAN",
        "operation"         -> op,
        "researcherNames"   -> strs(names),
        "windowName"        -> window,
        "compareWindowName" -> ujson.Null,
        "topics"            -> ujson.Arr(),
        "venues"            -> ujson.Arr(),
        "institutions"      -> ujson.Arr(),
        "rankingMetric"     -> ujson.Null,
        "parameters"        -> ujson.Obj("limit" -> ujson.Null, "pathDepth" -> ujson.Null),
        "unsupportedReason" -> ujson.Null
      )
    )

  def graphFacts(user: String): Vector[ujson.Value] =
    val start = user.indexOf("GRAPH_FACTS (authoritative)\n")
    val from  = user.indexOf('\n', start) + 1
    val end   = user.indexOf("\n\n" + UntrustedText.ContextOpen)
    ujson.read(user.substring(from, end)).arr.toVector

  private def qty(field: String, value: Double, researcher: String): ujson.Obj =
    ujson.Obj(
      "field"             -> field,
      "researcherId"      -> researcher,
      "otherResearcherId" -> ujson.Null,
      "windowName"        -> ujson.Null,
      "isChange"          -> false,
      "value"             -> value
    )

  // One verified METRIC_VALUE claim about Ada in 2015-2026 (5 publications, 2 coauthors); with
  // `reasoning`, also a claim whose text carries the reasoning marker and that fails verification.
  def adaProfileClaims(user: String, reasoning: Boolean = false): String =
    val metric = graphFacts(user).find(_("facts")("kind").str == "METRIC").get("evidenceId").str
    val qs     =
      Vector(qty("PUBLICATION_COUNT", 5, Fx.Ada.id), qty("DISTINCT_COAUTHOR_COUNT", 2, Fx.Ada.id))
    def claim(id: String, text: String, q: Vector[ujson.Obj]) =
      ujson.Obj(
        "claimId"     -> id,
        "kind"        -> "METRIC_VALUE",
        "text"        -> text,
        "evidenceIds" -> strs(Vector(metric)),
        "values"      -> ujson.Obj(
          "researcherIds" -> strs(Vector(Fx.Ada.id)),
          "quantities"    -> ujson.Arr.from(q),
          "windowName"    -> "2015-2026"
        ),
        "uncertainty" -> ujson.Null
      )
    val c1 =
      claim("c1", "Ada Lovelace has 5 publications and 2 distinct coauthors in 2015-2026.", qs)
    val c2 = claim(
      "c2",
      s"Let me think step by step: ${ReasoningMarker} so she wrote 12 papers.",
      Vector.empty
    )
    val claims = if reasoning then Vector(c1, c2) else Vector(c1)
    ujson.write(ujson.Obj("claims" -> ujson.Arr.from(claims), "missingEvidence" -> ujson.Arr()))

  // The stub for an Ada profile question: plan, then the claims above.
  def adaProfile: StubMessages = adaProfileStub(false)

  def adaProfileStub(reasoning: Boolean): StubMessages =
    StubMessages(r =>
      if r.stage == "planner" then reply(planJson("RESEARCHER_PROFILE", Vector("Ada Lovelace")))
      else reply(adaProfileClaims(r.user, reasoning))
    )

object TestSupport:
  val ApiKeyValue = "sk-test-0123456789abcdef-SECRET"
  val KeyHeader   = "X-Api-Key"

  lazy val repoRoot: Path =
    Iterator
      .iterate(Paths.get("").toAbsolutePath)(_.getParent)
      .takeWhile(_ != null)
      .find(p =>
        Files.isRegularFile(p.resolve("build.sbt")) && Files.isDirectory(p.resolve("prompts"))
      )
      .getOrElse(
        throw IllegalStateException("repository root with build.sbt and prompts/ not found")
      )

  lazy val ragCfg: RuntimeConfig =
    RuntimeConfig.load(None).fold(e => throw AssertionError(e.mkString("; ")), identity)

  lazy val prompts: PromptSet =
    PromptSet
      .load(repoRoot.resolve("prompts"), ragCfg.prompts)
      .fold(e => throw AssertionError(e), identity)

  val required: Map[String, String] = Map(
    "SCHOLARCHAIN_ENVIRONMENT"             -> "dev",
    "SCHOLARCHAIN_AWS_REGION"              -> "us-east-2",
    "SCHOLARCHAIN_AWS_ACCOUNT_ID"          -> "000000000000",
    "SCHOLARCHAIN_RAW_BUCKET"              -> "example-raw",
    "SCHOLARCHAIN_CURATED_BUCKET"          -> "example-curated",
    "SCHOLARCHAIN_GRAPH_BUCKET"            -> "example-graph",
    "SCHOLARCHAIN_RAG_BUCKET"              -> "example-rag",
    "SCHOLARCHAIN_NEPTUNE_ENDPOINT"        -> "neptune.example.invalid",
    "SCHOLARCHAIN_DYNAMODB_TABLE_PREFIX"   -> "example-",
    "SCHOLARCHAIN_VECTOR_BUCKET"           -> "example-vectors",
    "SCHOLARCHAIN_EMBEDDING_MODEL_ID"      -> "example-embedding-model",
    "SCHOLARCHAIN_SYNTHESIS_MODEL_ID"      -> "example-synthesis-model",
    "SCHOLARCHAIN_VERIFICATION_MODEL_ID"   -> "example-verification-model",
    "SCHOLARCHAIN_REPORTS_BUCKET"          -> "example-reports",
    "SCHOLARCHAIN_LOGS_BUCKET"             -> "example-logs",
    "SCHOLARCHAIN_EMBEDDING_MODEL_VERSION" -> "example-embedding-v1",
    "SCHOLARCHAIN_EMBEDDING_PROVIDER"      -> "example-provider"
  )

  lazy val baseConfig: ScholarChainRuntimeConfig =
    ConfigLoader.loadRuntime(required).fold(e => throw AssertionError(e.toString), identity)

  // The packaged configuration with test-sized deadlines, queue, and breaker.
  def config(
      deadlineMs: Int = 5000,
      queue: Int = 8,
      workers: Int = 2,
      graphTimeoutMs: Long = 2000L,
      failureThreshold: Int = 2,
      openMs: Long = 1000L,
      retries: Int = 3,
      role: scholarchain.core.config.ServiceRole = scholarchain.core.config.ServiceRole.All,
      maxPageSize: Int = 100
  ): ScholarChainRuntimeConfig =
    val b   = baseConfig
    val s   = b.services
    val ops = b.core.operations.copy(synchronousDeadlineMs = deadlineMs)
    b.copy(
      core = b.core.copy(operations = ops),
      services = s.copy(
        role = role,
        query = s.query.copy(asyncQueueCapacity = queue, asyncWorkers = workers),
        graph = s.graph.copy(timeoutMs = graphTimeoutMs, maxPageSize = maxPageSize),
        resilience = s.resilience.copy(
          retryMaxAttempts = retries,
          retryBaseDelayMs = 1L,
          retryMaxDelayMs = 2L,
          circuitBreakerFailureThreshold = failureThreshold,
          circuitBreakerOpenMs = openMs,
          circuitBreakerHalfOpenCalls = 1
        )
      )
    )

  final class CapturingSink extends LogSink:
    @volatile var lines: Vector[String]           = Vector.empty
    def emit(level: LogLevel, line: String): Unit = synchronized(lines :+= line)

  // Deterministic IDs: a counter as hex.
  final class CountingIds extends IdSource:
    private val n               = AtomicLong(0)
    def hex(bytes: Int): String =
      String.format(s"%0${bytes * 2}x", java.lang.Long.valueOf(n.incrementAndGet()))

  // A settable clock (milliseconds) that also reads as wall time for the job timestamps.
  final class TestClock(start: Long) extends Clock:
    private val now             = AtomicLong(start)
    def nowMillis(): Long       = now.get()
    def advance(ms: Long): Unit = { val _ = now.addAndGet(ms) }

  val estimator = Utf8UpperBoundEstimator(0)

  def blocks: SemanticContextBuilder =
    SemanticContextBuilder(
      SemanticContextLimits(20, 6000, 1200, 80),
      DistanceMetric.Cosine,
      estimator,
      prompts.semanticBlockSchema
    )

  // A process spend cap of the packaged value for one test (not the JVM-wide instance, so tests
  // never draw on one another's spend).
  def freshCap(): ProcessSpendCap = ProcessSpendCap.of(ragCfg.llm, _ => ())

  // The production rag workflow port over the fixture graph and a stub LLM.
  def workflow(
      reads: RuntimeReads,
      llm: MessagesTransport,
      clock: Clock = Clock.system,
      cap: ProcessSpendCap = freshCap()
  ): RagWorkflow =
    RagWorkflow(
      ragCfg,
      prompts,
      reads,
      llm,
      QueryVectorSource.Disabled,
      k => k.wire.toLowerCase.replace('_', '-') + "-v1",
      DistanceMetric.Cosine,
      estimator,
      Fx.Sink(),
      blocks,
      clock,
      Sleeper.thread,
      "test",
      "rag-config-test",
      cap
    )

  def keySource(key: String = ApiKeyValue): ApiKeySource =
    EnvKeySource
      .load("TEST_KEY", Map("TEST_KEY" -> key).get)
      .fold(e => throw AssertionError(e), identity)

  final case class Harness(
      composition: Composition,
      sink: CapturingSink,
      reads: Fx.Reads,
      stores: Stores
  ):
    def app: ServiceApp = composition.app
    def close(): Unit   = composition.close()

  def harness(
      rc: ScholarChainRuntimeConfig = config(),
      workflowOf: Fx.Reads => Option[WorkflowPort] = r => Some(workflow(r, Llm.adaProfile)),
      clock: Clock = Clock.system,
      equal: (Array[Byte], Array[Byte]) => Boolean = java.security.MessageDigest.isEqual,
      keys: ApiKeySource = keySource(),
      hoodsOf: Option[Fx.Reads => NeighbourhoodReads] = None,
      newReads: () => Fx.Reads = () => Fx.Reads(),
      activeRun: Option[() => Either[StorageError, String]] = None,
      shared: Option[SharedRecords] = None
  ): Harness =
    val reads  = newReads()
    val sink   = CapturingSink()
    val stores = Stores.inMemory(rc, clock).copy(shared = shared)
    val hoods  = hoodsOf.fold(Fx.Hoods(reads, Fx.limitsOf(rc)))(_(reads))
    val ports  = RuntimePorts(
      workflowOf(reads),
      Some(reads),
      Some(hoods),
      ragCfg.windows.map(w => (w.name, w.window)),
      ragCfg.defaultWindow,
      activeRun
    )
    val c =
      Composition.build(rc, ports, keys, stores, clock, Sleeper.thread, CountingIds(), sink, equal)
    Harness(c, sink, reads, stores)

  def request(
      method: String,
      path: String,
      body: Option[String] = None,
      headers: Map[String, String] = Map.empty,
      query: Map[String, String] = Map.empty,
      key: Option[String] = Some(ApiKeyValue)
  ): ApiRequest =
    val hs =
      headers ++ key.map(KeyHeader -> _) ++ body.map(_ => "Content-Type" -> "application/json")
    ApiRequest(
      method,
      path,
      query.map((k, v) => (k, Vector(v))),
      hs.map((k, v) => (k.toLowerCase(java.util.Locale.ROOT), v)),
      body.fold(RequestBody.Empty)(b => RequestBody.Bytes(b.getBytes(StandardCharsets.UTF_8)))
    )

  def json(r: ApiResponse): ujson.Value = ujson.read(r.body)

  def errorCode(r: ApiResponse): String = json(r)("error")("code").str

  // Polls until `f` holds or the bound passes.
  def eventually(boundMillis: Long)(f: => Boolean): Boolean =
    val end = System.currentTimeMillis() + boundMillis
    var ok  = f
    while !ok && System.currentTimeMillis() < end do
      Thread.sleep(10)
      ok = f
    ok

  val AdaQuestion = "What is the collaboration profile of Ada Lovelace in 2015-2026?"

  def queryBody(mode: String = "sync", question: String = AdaQuestion, extra: String = ""): String =
    s"""{"question": ${ujson.write(ujson.Str(question))}, "mode": "$mode"$extra}"""
