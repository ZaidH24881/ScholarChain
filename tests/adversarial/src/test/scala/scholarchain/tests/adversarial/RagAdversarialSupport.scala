package scholarchain.tests.adversarial

import java.nio.file.{Files, Path, Paths}
import scholarchain.core.*
import scholarchain.rag.context.{SemanticContextBuilder, SemanticContextLimits}
import scholarchain.rag.embedding.Utf8UpperBoundEstimator
import scholarchain.rag.runtime.*
import scholarchain.storage.*

/** Deterministic clock and sleeper for the rag workflow: sleeping advances the clock only. */
final class AdvTime(start: Long) extends Clock with Sleeper:
  private var now               = start
  private var slept             = Vector.empty[Long]
  def sleeps: Vector[Long]      = synchronized(slept)
  def nowMillis(): Long         = synchronized(now)
  def sleep(millis: Long): Unit = synchronized {
    slept :+= millis
    now += millis
  }

/**
 * A fake Messages transport (no network, no paid API): it answers every request from a function and
 * records each request it was given.
 */
final class ScriptedMessages(f: LlmRequest => Either[LlmFailure, LlmReply])
    extends MessagesTransport:
  val modelId: String                       = "fake-llm-model"
  private var seen                          = Vector.empty[LlmRequest]
  def requests: Vector[LlmRequest]          = synchronized(seen)
  def stages: Vector[String]                = requests.map(_.stage)
  def of(stage: String): Vector[LlmRequest] = requests.filter(_.stage == stage)

  def send(r: LlmRequest): Either[LlmFailure, LlmReply] =
    synchronized { seen :+= r }
    f(r)

/**
 * Fixtures for the rag adversarial suites (work order 07): a small graph behind the rag
 * `RuntimeReads` port, built only from the modules' main classes (module test helpers are not on
 * this classpath), plus the production workflow wired to fake LLM and query-vector sources.
 *
 * Graph, window 2015-2026 only: Ada coauthors with Alan (3 joint works) and with six more people
 * (one joint work each). Grace Hopper exists as a Researcher node but has no edge, no metric row,
 * no membership, no component, and no profile: her researcher-profile metadata is missing. No
 * researcher has a community membership, component record, or bridge record.
 */
object RagAdv:
  val Run      = "run-" + "d" * 32
  val Snapshot = "snap-2026-11-01"
  val Policy   = "graph-v1+er-v3"
  val All      = YearWindow(1900, 2100)
  val Recent   = YearWindow(2015, 2026)
  val RecentNm = "2015-2026"

  lazy val repoRoot: Path =
    Iterator
      .iterate(Paths.get("").toAbsolutePath)(_.getParent)
      .takeWhile(_ != null)
      .find(p =>
        Files.isRegularFile(p.resolve("build.sbt")) && Files.isDirectory(p.resolve("prompts"))
      )
      .getOrElse(throw IllegalStateException("repository root with build.sbt and prompts/"))

  lazy val cfg: RuntimeConfig =
    RuntimeConfig.load(None).fold(e => throw AssertionError(e.mkString("; ")), identity)

  lazy val prompts: PromptSet =
    PromptSet
      .load(repoRoot.resolve("prompts"), cfg.prompts)
      .fold(m => throw AssertionError(m), identity)

  val estimator = Utf8UpperBoundEstimator(0)

  /** The embedding model the fake vector hits carry (a stand-in; no provider is called). */
  val Model = EmbeddingModel("fake-provider", "fake-embedding", "v1", 8)

  final case class P(id: String, name: String)

  val Ada               = P("openalex:A1", "Ada Lovelace")
  val Alan              = P("openalex:A2", "Alan Turing")
  val Grace             = P("openalex:A3", "Grace Hopper")
  val Others: Vector[P] = Vector(
    P("openalex:A4", "Barbara Liskov"),
    P("openalex:A5", "Edsger Dijkstra"),
    P("openalex:A6", "Donald Knuth"),
    P("openalex:A7", "Frances Allen"),
    P("openalex:A8", "John Backus"),
    P("openalex:A9", "Niklaus Wirth")
  )
  val people: Vector[P]          = Vector(Ada, Alan, Grace) ++ Others
  def nameOf(id: String): String = people.find(_.id == id).fold(id)(_.name)

  def prov(kind: RecordKind, src: String): Provenance =
    Provenance(SourceType.ScholarChain, Snapshot, src, Run, Some(Policy), None, kind.current)

  def workOf(a: String, b: String): String = s"doi:10.1000/${a.drop(10)}-${b.drop(10)}"

  def coauthorEdge(a: P, b: P, j: Long, wt: Double): CoauthorEdge =
    val (x, y) = if a.id < b.id then (a.id, b.id) else (b.id, a.id)
    val id     = CoauthorEdgeId.derive(x, y, Recent, Policy).toOption.get
    CoauthorEdge(
      RecordKind.CoauthorEdge.current,
      id,
      x,
      y,
      Recent,
      j,
      YearWindow(2016, 2020),
      wt,
      Vector(workOf(x, y)),
      prov(RecordKind.CoauthorEdge, s"pair/$x/$y")
    )

  val edges: Vector[CoauthorEdge] =
    coauthorEdge(Ada, Alan, 3L, 2.5) +: Others.map(o => coauthorEdge(Ada, o, 1L, 1.0))

  def touches(e: CoauthorEdge, id: String): Boolean = e.researcherA == id || e.researcherB == id

  def neighbours(id: String, w: YearWindow): Vector[CoauthorEdge] =
    if w != Recent then Vector.empty else edges.filter(touches(_, id))

  def otherEnd(e: CoauthorEdge, from: String): String =
    if e.researcherA == from then e.researcherB else e.researcherA

  /** Metric rows exist for every researcher with an edge in the window; Grace has none. */
  def metricsOf(id: String, w: YearWindow): Option[ResearcherMetrics] =
    val es = neighbours(id, w)
    Option.when(es.nonEmpty) {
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
        "component:" + Ada.id,
        Some("community:" + Ada.id),
        Some(BridgeMetric("participationCoefficient", 0.25)),
        Some(es.size),
        prov(RecordKind.ResearcherMetrics, s"researcher-metrics/$id")
      )
    }

  def node(p: P): ResearcherNode =
    ResearcherNode(p.id, Some(p.name), Some(NameFold.fold(p.name)), Some(4L))

  // ------------------------------------------------------------------ semantic units

  def summary(
      kind: SummaryKind,
      subjects: Vector[String],
      window: Option[YearWindow],
      template: String,
      text: String,
      ev: Vector[String]
  ): SemanticSummary =
    val hash = StableHash.contentHash(text)
    val kv   = RecordKind.SemanticSummary.current
    SemanticSummary(
      kv,
      SemanticSummaryId.derive(kind, subjects, window, template),
      kind,
      subjects,
      window,
      template,
      text,
      hash,
      ev,
      Provenance(
        SourceType.ScholarChain,
        Snapshot,
        s"src/${subjects.head}",
        Run,
        Some(Policy),
        Some(hash),
        kv
      )
    )

  val Body = "works on analytical engines, programming languages, and the history of computing."

  def profile(p: P, extra: String = ""): SemanticSummary =
    val text = s"Researcher profile of \"${p.name}\" in window \"all-years\": $Body $extra".trim
    summary(
      SummaryKind.ResearcherProfile,
      Vector(p.id),
      Some(All),
      "researcher-profile-v1",
      text,
      Vector(s"researcher-metrics/all-years/${p.id}", p.id)
    )

  /** A work summary (a paper abstract / full-text chunk; evidence type TEXT_CHUNK). */
  def work(workId: String, authors: Vector[P], text: String): SemanticSummary =
    summary(
      SummaryKind.Work,
      Vector(workId),
      None,
      "work-summary-v1",
      text,
      Vector(workId) ++ authors.map(_.id)
    )

  def topic(topicId: String, text: String): SemanticSummary =
    summary(SummaryKind.Topic, Vector(topicId), None, "topic-summary-v1", text, Vector(topicId))

  def uri(s: SemanticSummary): String =
    s"s3://local-rag/semantic-context/${s.summaryId.drop(3)}.json"

  def hit(s: SemanticSummary, distance: Double): VectorHit =
    val sidecar = SidecarRef(uri(s), StableHash.contentHash("doc"))
    val meta    = VectorMetadata.of(s, sidecar, Model, EmbeddingInputType.Document, Run)
    VectorHit(s.summaryId, Some(distance), meta)

  def document(s: SemanticSummary, text: String): SemanticContextDocument =
    SemanticContextDocument(
      SemanticContextDocument.Format,
      s.summaryId,
      s.summaryKind,
      s.subjectIds,
      s.contentHash,
      text,
      s.evidenceIds
    )

  private def mentions(s: SemanticSummary, id: String): Boolean =
    s.subjectIds.contains(id) || s.evidenceIds.contains(id)

  private def keep(f: Option[VectorFilter])(s: SemanticSummary): Boolean = f match
    case Some(VectorFilter.Researcher(id))     => mentions(s, id)
    case Some(VectorFilter.AnyResearcher(ids)) => ids.exists(i => s.subjectIds.contains(i))
    case _                                     => true

  /**
   * The rag read port over the fixture. Knobs: semantic `units`; work `titles`; documents that are
   * `missingDocs` (NoSuchKey) or `tampered` (stored text differs from what was embedded); a failure
   * returned by every metric read, coauthor read, or vector search; and `duplicateHits` (each hit
   * returned twice in one search). `calls` records every graph and vector read with its arguments.
   */
  final class Reads(
      units: Vector[SemanticSummary] = Vector.empty,
      titles: Map[String, String] = Map.empty,
      missingDocs: Set[String] = Set.empty,
      tampered: Map[String, String] = Map.empty,
      failMetrics: Option[StorageError] = None,
      failCoauthors: Option[StorageError] = None,
      failSearch: Option[StorageError] = None,
      duplicateHits: Boolean = false
  ) extends RuntimeReads:
    private var log                   = Vector.empty[String]
    def calls: Vector[String]         = synchronized(log)
    private def note(s: String): Unit = synchronized { log :+= s }

    def graphRunId: Read[String] = Right(Run)
    val snapshot: String         = Snapshot

    def researcher(id: String): Read[Option[ResearcherNode]] =
      note(s"researcher $id")
      Right(people.find(_.id == id).map(node))

    def researchersByName(n: String, limit: Int): Read[Vector[ResearcherNode]] =
      note(s"researchers-by-name $n")
      Right(people.filter(p => NameFold.fold(p.name) == n).map(node).take(limit))

    private def link(from: String, e: CoauthorEdge): EvidencedLink =
      val other = otherEnd(e, from)
      val span  = e.collaborationSpan
      val l     = CoauthorLink(
        other,
        Some(nameOf(other)),
        s"ge:${e.edgeId.drop(3)}",
        RecentNm,
        e.window,
        e.jointPublicationCount,
        e.weight,
        span.startYear,
        span.endYear,
        e.edgeId
      )
      EvidencedLink(l, e)

    def directCoauthors(id: String, w: YearWindow, limit: Int): Read[Vector[EvidencedLink]] =
      note(s"direct-coauthors $id limit=$limit")
      failCoauthors.toLeft(
        neighbours(id, w).sortBy(e => (-e.weight, e.edgeId)).take(limit).map(link(id, _))
      )

    def pairEdge(a: String, b: String, w: YearWindow): Read[Option[EvidencedLink]] =
      note(s"pair-edge $a $b")
      Right(neighbours(a, w).find(touches(_, b)).map(link(a, _)))

    def works(id: String, w: YearWindow, limit: Int): Read[Vector[WorkNode]] =
      note(s"works $id")
      val ids = neighbours(id, w).flatMap(_.representativeWorkIds).distinct.take(limit)
      Right(ids.map(x => WorkNode(x, Some(titles.getOrElse(x, s"Title of $x")), Some(2018), None)))

    def shortestPaths(a: String, b: String, w: YearWindow, depth: Int, limit: Int) =
      note(s"shortest-paths $a $b")
      Right(Vector.empty[EvidencedPath])

    def metrics(id: String, w: YearWindow): Read[Option[ResearcherMetrics]] =
      note(s"metrics $id")
      failMetrics.toLeft(metricsOf(id, w))

    def compareWindows(id: String, a: YearWindow, b: YearWindow): Read[TemporalComparison] =
      note(s"compare $id")
      Right(TemporalComparison(id, a, b, metricsOf(id, a), metricsOf(id, b)))

    def rankResearchers(m: CollaborationMetric, w: YearWindow, limit: Int) =
      note("rank-researchers")
      Right(Ranking[ResearcherMetrics](m, w, Run, Vector.empty))

    def rankBridges(w: YearWindow, limit: Int) =
      note("rank-bridges")
      Right(Ranking[ResearcherBridge](CollaborationMetric.BridgeScore, w, Run, Vector.empty))

    def membership(id: String, w: YearWindow): Read[Option[CommunityMembership]] =
      note(s"membership $id")
      Right(None)

    def bridge(id: String, w: YearWindow): Read[Option[ResearcherBridge]] =
      note(s"bridge $id")
      Right(None)

    def component(cid: String, w: YearWindow): Read[Option[ComponentRecord]] =
      note(s"component $cid")
      Right(None)

    def community(cid: String, w: YearWindow): Read[Option[CommunityRecord]] =
      note(s"community $cid")
      Right(None)

    def neighbourCommunities(id: String, w: YearWindow, limit: Int) =
      note(s"neighbour-communities $id")
      Right((CrossCommunityView(id, w, None, Vector.empty, 0, true), Vector.empty))

    def decisionsFor(id: String, limit: Int): Read[Option[Vector[MatchDecision]]] =
      Right(Some(Vector.empty))

    def searchVectors(
        kind: SummaryKind,
        vector: Vector[Float],
        topK: Int,
        filter: Option[VectorFilter]
    ): Read[Vector[VectorHit]] =
      note(s"search ${kind.wire}")
      failSearch.toLeft {
        val found = units.filter(s => s.summaryKind == kind && keep(filter)(s))
        val hits  = found.zipWithIndex.map((s, i) => hit(s, 0.1 + 0.01 * i)).take(topK)
        if duplicateHits then hits ++ hits else hits
      }

    def readContext(textRef: String): Read[SemanticContextDocument] =
      note(s"read-context $textRef")
      units.find(s => uri(s) == textRef) match
        case None =>
          Left(StorageError.NotFound(Service.S3, "NoSuchKey", textRef))
        case Some(s) if missingDocs.contains(s.summaryId) =>
          Left(StorageError.NotFound(Service.S3, "NoSuchKey", textRef))
        case Some(s) => Right(document(s, tampered.getOrElse(s.summaryId, s.text)))

  /** An audit sink that keeps what it was given. */
  final class Sink extends AuditSink:
    private var ps                      = Vector.empty[QueryPlan]
    private var as                      = Vector.empty[AnswerResponse]
    private var bs                      = Vector.empty[EvidenceBundle]
    def plans: Vector[QueryPlan]        = synchronized(ps)
    def answers: Vector[AnswerResponse] = synchronized(as)
    def bundles: Vector[EvidenceBundle] = synchronized(bs)

    def recordPlan(s: String, p: QueryPlan, at: String): Read[Unit] =
      synchronized { ps :+= p }
      Right(())

    def recordAnswer(s: String, a: AnswerResponse): Read[Unit] =
      synchronized { as :+= a }
      Right(())

    def putBundle(b: EvidenceBundle): Read[Unit] =
      synchronized { bs :+= b }
      Right(())

    def writeAudit(snapshot: String, runId: String, q: String, bytes: Array[Byte]) =
      AuditSink.key(snapshot, runId, bytes).map(k => s"memory://${k.relative}")

  /** A fixed query vector: the fake reads ignore it, so no embedding provider is involved. */
  val vectors: QueryVectorSource = (_, _) => Right(Some(Vector.fill(Model.outputDimension)(0.5f)))

  def blocks: SemanticContextBuilder =
    SemanticContextBuilder(
      SemanticContextLimits(20, 6000, 1200, 80),
      DistanceMetric.Cosine,
      estimator,
      prompts.semanticBlockSchema
    )

  def reply(text: String): Either[LlmFailure, LlmReply] =
    Right(LlmReply(text, Some("end_turn"), Some(LlmUsage(1000, 200))))

  final case class Outcome(result: WorkflowResult, sink: Sink, llm: ScriptedMessages):
    def code: Option[String] = result.abstention.map(_.code)

    def explanation: String = result.abstention.fold("")(_.explanation)

    def synthesisUser: String = llm.of("synthesis").head.user

    def statuses: Map[String, VerificationStatus] =
      result.verification.toVector.flatMap(_.checks).map(c => c.claim.claimId -> c.status).toMap

    def reasons(id: String): Vector[String] =
      result.verification.toVector
        .flatMap(_.checks)
        .find(_.claim.claimId == id)
        .toVector
        .flatMap(_.reasons)

    def summary: String = result.answer.summary

  /**
   * One question through the production `CollaborationWorkflow` with the LLM planner and
   * synthesizer over a fake transport. The n-th planner call (0-based) gets `plans(min(n, last))`;
   * the n-th synthesis call gets `synth(user, n)`.
   */
  def run(
      question: String,
      plans: Vector[String],
      synth: (String, Int) => String,
      reads: Reads,
      c: RuntimeConfig = cfg
  ): Outcome =
    val time = AdvTime(1794998205881L)
    var p    = 0
    var s    = 0
    val t    = ScriptedMessages { r =>
      if r.stage == "planner" then
        val text = plans(math.min(p, plans.size - 1))
        p += 1
        reply(text)
      else
        val text = synth(r.user, s)
        s += 1
        reply(text)
    }
    val prices = LlmPrices(c.llm.inputUsdPerMtok, c.llm.outputUsdPerMtok)
    val llm    = BudgetedLlm(
      t,
      prices,
      20,
      BigDecimal(1),
      estimator,
      c.llm.maxTransportAttempts,
      1000,
      8000,
      time,
      time,
      // one process cap per run (work order 32, ruling 6), never the JVM-wide default
      ProcessSpendCap.of(c.llm, _ => ())
    )
    val sink = Sink()
    val wf   = CollaborationWorkflow(
      c,
      prompts,
      reads,
      LlmQueryPlanner(llm, prompts, c),
      LlmAnswerSynthesizer(llm, prompts, c, blocks, 20),
      vectors,
      k => k.wire.toLowerCase.replace('_', '-') + "-v1",
      DistanceMetric.Cosine,
      estimator,
      sink,
      time,
      "test",
      Some(t.modelId),
      () => llm.records,
      "adv-config-1"
    )
    val r = wf.answer(question, "session-adv", "2026-11-20T06:00:00Z")
    Outcome(r.fold(e => throw AssertionError(e), identity), sink, t)

  // ------------------------------------------------------------------ model JSON helpers

  private def jsonOpt(s: Option[String]): ujson.Value =
    s.fold[ujson.Value](ujson.Null)(ujson.Str(_))

  private def strs(xs: Vector[String]): ujson.Arr = ujson.Arr.from(xs.map(ujson.Str(_)))

  def planObj(
      op: String,
      names: Vector[String] = Vector.empty,
      window: String = RecentNm,
      limit: Option[Int] = None,
      institutions: Vector[String] = Vector.empty,
      topics: Vector[String] = Vector.empty
  ): ujson.Obj =
    ujson.Obj(
      "decision"          -> "PLAN",
      "operation"         -> op,
      "researcherNames"   -> strs(names),
      "windowName"        -> window,
      "compareWindowName" -> ujson.Null,
      "topics"            -> strs(topics),
      "venues"            -> ujson.Arr(),
      "institutions"      -> strs(institutions),
      "rankingMetric"     -> ujson.Null,
      "parameters"        -> ujson.Obj(
        "limit"     -> limit.fold[ujson.Value](ujson.Null)(l => ujson.Num(l)),
        "pathDepth" -> ujson.Null
      ),
      "unsupportedReason" -> ujson.Null
    )

  def plan(op: String, names: Vector[String] = Vector.empty, window: String = RecentNm): String =
    ujson.write(planObj(op, names, window))

  def claim(
      id: String,
      kind: String,
      text: String,
      ev: Vector[String],
      quantities: Vector[ujson.Obj] = Vector.empty,
      researchers: Vector[String] = Vector.empty,
      extra: Vector[(String, ujson.Value)] = Vector.empty,
      uncertainty: Option[String] = None
  ): ujson.Obj =
    val base = Vector[(String, ujson.Value)](
      "researcherIds" -> strs(researchers),
      "quantities"    -> ujson.Arr.from(quantities)
    )
    ujson.Obj(
      "claimId"     -> id,
      "kind"        -> kind,
      "text"        -> text,
      "evidenceIds" -> strs(ev),
      "values"      -> ujson.Obj.from(base ++ extra),
      "uncertainty" -> jsonOpt(uncertainty)
    )

  def qty(field: String, value: Double, researcher: Option[String], window: Option[String]) =
    ujson.Obj(
      "field"             -> field,
      "researcherId"      -> jsonOpt(researcher),
      "otherResearcherId" -> ujson.Null,
      "windowName"        -> jsonOpt(window),
      "isChange"          -> false,
      "value"             -> value
    )

  def synthesis(claims: Vector[ujson.Obj]): String =
    ujson.write(ujson.Obj("claims" -> ujson.Arr.from(claims)))

  /** The GRAPH_FACTS array of a synthesis request, as the model reads it. */
  def graphFacts(user: String): Vector[ujson.Value] =
    val start = user.indexOf("GRAPH_FACTS (authoritative)\n")
    val from  = user.indexOf('\n', start) + 1
    val end   = user.indexOf("\n\n" + UntrustedText.ContextOpen)
    ujson.read(user.substring(from, end)).arr.toVector

  /** The hits of the semantic block of a synthesis request. */
  def semanticHits(user: String): Vector[ujson.Value] =
    val start = user.indexOf(UntrustedText.ContextOpen) + UntrustedText.ContextOpen.length + 1
    val end   = user.lastIndexOf("\n" + UntrustedText.ContextClose)
    ujson.read(user.substring(start, end))("hits").arr.toVector

  /** The MISSING_EVIDENCE entries of a synthesis request. */
  def missingEntries(user: String): Vector[String] =
    val start = user.indexOf("MISSING_EVIDENCE (deterministic)\n")
    val from  = user.indexOf('\n', start) + 1
    val end   = user.indexOf("\n\nGRAPH_FACTS (authoritative)")
    ujson.read(user.substring(from, end)).arr.toVector.map(_("text").str)

  /** (evidence ID, fact JSON) of the first graph fact of `kind` about `researcher`. */
  def fact(user: String, kind: String, researcher: String): (String, ujson.Value) =
    val f = graphFacts(user)
      .find(x =>
        x("facts")("kind").str == kind &&
          x("facts")("researchers").arr.exists(_("researcherId").str == researcher)
      )
      .getOrElse(throw AssertionError(s"no $kind fact about $researcher in the request"))
    (f("evidenceId").str, f("facts"))

  def quantityOf(f: ujson.Value, field: String): Double =
    f("quantities").arr.find(_("field").str == field).map(_("value").num).get

  /** A correct METRIC_VALUE claim about `p`'s publication count, built from the request's facts. */
  def publicationClaim(user: String, id: String, p: P): ujson.Obj =
    val (ev, f) = fact(user, "METRIC", p.id)
    val v       = quantityOf(f, "PUBLICATION_COUNT")
    val text    = s"${p.name} has ${v.toLong} publications in $RecentNm."
    val q       = Vector(qty("PUBLICATION_COUNT", v, Some(p.id), Some(RecentNm)))
    claim(id, "METRIC_VALUE", text, Vector(ev), q, Vector(p.id), Vector("windowName" -> RecentNm))

  def occurrences(text: String, sub: String): Int =
    if sub.isEmpty then 0 else text.sliding(sub.length).count(_ == sub)
