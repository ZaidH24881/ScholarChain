package scholarchain.rag.runtime

import java.nio.charset.StandardCharsets
import scala.collection.mutable.LinkedHashMap
import scholarchain.core.*
import scholarchain.rag.context.ContextCandidate
import scholarchain.storage.{Clock, DistanceMetric, StorageError, TokenEstimator}

// ---------------------------------------------------------------------------------------------
// The composition entry point: the ten stages in order, returning the answer, the bundle, and
// the audit record. Every abstention is a typed answer; only a missing graph run is an error.
// Latencies are recorded per stage: planner, resolver, graph (stages 3 to 5), semantic,
// evidence, synthesis, verification, and audit.
// ---------------------------------------------------------------------------------------------

// Everything one question produced.
final case class WorkflowResult(
    queryId: String,
    answer: AnswerResponse,
    abstention: Option[AbstainReason],
    draft: Option[PlanDraft],
    plan: Option[QueryPlan],
    resolutions: Vector[Resolution],
    bundle: Option[BuiltBundle],
    verification: Option[VerificationResult],
    audit: ujson.Obj,
    auditRef: Option[String],
    auditErrors: Vector[String]
)

// Why a question produced no workflow result (see `CollaborationWorkflow.run`).
enum WorkflowFailure:
  // A store does not serve one agreed COMPLETE run, or stopped serving it during the question
  // (`StorageError.failClosedCode` is defined): the services answer HTTP 503 with that code.
  case NotServed(error: StorageError)

  // Any other failure to start the run (a store error that is not a serving state).
  case Failed(error: StorageError)

  // The fail-closed code of a serving failure; `None` for any other failure.
  def failClosedCode: Option[String] = this match
    case NotServed(e) => e.failClosedCode.orElse(Some(StorageError.RunMismatchCode))
    case Failed(_)    => None

  def message: String = this match
    case NotServed(e) => s"${failClosedCode.getOrElse("")}: ${e.message}"
    case Failed(e)    => e.message

object WorkflowFailure:
  def of(e: StorageError): WorkflowFailure =
    if e.failClosedCode.isDefined then NotServed(e) else Failed(e)

// What one run recorded for the audit (updated stage by stage).
final case class Trace(
    draft: Option[PlanDraft] = None,
    plan: Option[QueryPlan] = None,
    resolutions: Vector[Resolution] = Vector.empty,
    built: Option[BuiltBundle] = None,
    verified: Option[VerificationResult] = None,
    plannerLog: Vector[String] = Vector.empty,
    templates: Vector[String] = Vector.empty,
    droppedHits: Vector[String] = Vector.empty,
    disclosures: Vector[String] = Vector.empty,
    missing: Vector[String] = Vector.empty
)

// The run facts of one audit record.
final case class AuditContext(
    mode: String,
    adapter: Option[String],
    queryId: String,
    sessionId: String,
    createdAt: String,
    question: String,
    runId: String,
    snapshot: String,
    modelId: Option[String],
    configVersion: String,
    calls: Vector[LlmCallRecord],
    latencies: Vector[(String, Long)]
)

// A labelled transform of retrieved context (the benchmark-only injection adapter).
type Adapter = (String, ContextCandidate => ContextCandidate)

// The runtime collaboration-analysis workflow: the ten stages in order.
final class CollaborationWorkflow(
    cfg: RuntimeConfig,
    prompts: PromptSet,
    reads: RuntimeReads,
    planner: QueryPlanner,
    synthesizer: AnswerSynthesizer,
    vectors: QueryVectorSource,
    indexName: SummaryKind => String,
    metric: DistanceMetric,
    estimator: TokenEstimator,
    sink: AuditSink,
    clock: Clock,
    mode: String,
    modelId: Option[String],
    llmCalls: () => Vector[LlmCallRecord],
    configVersion: String
):
  private type Step[A] = Either[AbstainReason, A]

  private type Resolved = Read[Vector[Resolution]]

  private val composer = AnswerComposer(reads.snapshot, prompts.synthesis.version)
  private val verifier = ClaimVerifier(cfg)
  private val evidence = EvidenceBuilder(cfg.evidence, estimator)
  private val topK     = cfg.retrieval.vectorTopK

  private val noResolutions: Resolved = Right(Vector.empty)

  def queryIdOf(sessionId: String, question: String): String =
    "q:" + StableHash.idHash("scholarchain/runtime-query/v1", sessionId, question)

  // The run of one question, or why there is none. Fail-closed serving errors (Phase 11 rulings 3
  // and 4) are typed: `WorkflowFailure.NotServed` carries the storage error whose
  // `failClosedCode` (`NO_ACTIVE_RUN`, `RUN_NOT_COMPLETE`, `RUN_MISMATCH`) the services return with
  // HTTP 503. Such a failure is returned whether it is found before the stages (no agreed COMPLETE
  // run) or by a stage or the final re-check (a store stopped serving the run, or a pointer moved,
  // while the question ran); the stages' partial results are never returned as an answer. The
  // audit record of a run that started is still written.
  def run(
      question: String,
      sessionId: String,
      createdAt: String,
      adapter: Option[Adapter] = None
  ): Either[WorkflowFailure, WorkflowResult] =
    reads.servingRun.left.map(WorkflowFailure.of).flatMap { runId =>
      val r = Execution(question, sessionId, createdAt, adapter, runId).result
      r.abstention match
        case Some(AbstainReason.RunNotServed(e)) => Left(WorkflowFailure.NotServed(e))
        case _                                   => Right(r)
    }

  // [[run]] with the failure as text (the Phase 10 signature). A fail-closed failure's text starts
  // with its code.
  def answer(
      question: String,
      sessionId: String,
      createdAt: String,
      adapter: Option[Adapter] = None
  ): Either[String, WorkflowResult] =
    run(question, sessionId, createdAt, adapter).left.map(_.message)

  // Filters the run cannot apply abstain; they are never ignored silently.
  def filterAbstention(d: PlanDraft): Option[AbstainReason] =
    val inst  = d.institutions.mkString(", ")
    val noOrg = s"no institution or affiliation data exists in this run (requested: $inst)"
    val noVen = "the graph and metric stores of this run hold no venue dimension"
    val noTop = "graph metrics carry no topic dimension; only SEMANTIC_CONTEXT can use a topic"
    val topic = d.topics.nonEmpty && d.operation != QueryOperation.SemanticContext
    if d.institutions.nonEmpty then Some(AbstainReason.FilterNotApplicable("institution", noOrg))
    else if d.venues.nonEmpty then Some(AbstainReason.FilterNotApplicable("venue", noVen))
    else if topic then Some(AbstainReason.FilterNotApplicable("topic", noTop))
    else None

  private def needsGraph(d: PlanDraft, subjects: Vector[Candidate]): Boolean =
    !(d.operation == QueryOperation.SemanticContext && subjects.isEmpty)

  private def addResolution(r: ResearcherResolver, w: YearWindow)(acc: Resolved, n: String) =
    acc.flatMap(v => r.resolve(n, w).map(v :+ _))

  // One question's run: the stages, the trace they record, and the audit.
  private final class Execution(
      question: String,
      sessionId: String,
      createdAt: String,
      adapter: Option[Adapter],
      runId: String
  ):
    val queryId: String = queryIdOf(sessionId, question)

    private val callsAt   = llmCalls().size
    private val lat       = LinkedHashMap.empty[String, Long]
    private val facts     = FactBuilder(reads.snapshot, runId, cfg.workflowVersion)
    private val transform = adapter.map(_._2).getOrElse(identity[ContextCandidate])
    private var t         = Trace()

    private def timed[A](stage: String)(f: => A): A =
      val t0 = clock.nowMillis()
      val a  = f
      lat(stage) = lat.getOrElse(stage, 0L) + (clock.nowMillis() - t0)
      a

    private def checkQuestion: Step[Unit] =
      val n  = question.codePointCount(0, question.length)
      val ok = question.trim.nonEmpty && n <= cfg.llm.questionMaxCodePoints
      val no = s"empty or longer than ${cfg.llm.questionMaxCodePoints} code points"
      Either.cond(ok, (), AbstainReason.QuestionRejected(no))

    private def planned: Step[PlanDraft] =
      val pr = timed("planner")(planner.plan(question))
      t = t.copy(plannerLog = pr.attempts, draft = pr.outcome.toOption)
      pr.outcome

    private def corePlan(d: PlanDraft, ids: Vector[String]): Step[QueryPlan] =
      val version = prompts.planner.version
      val p       = PlanRules.corePlan(d, ids, queryId, runId, reads.snapshot, version, cfg)
      val errs    = PlanRules.planErrors(p, cfg)
      val bad = AbstainReason.MalformedModelOutput(ModelStage.Planner, errs.take(3).mkString("; "))
      if errs.isEmpty then t = t.copy(plan = Some(p))
      Either.cond(errs.isEmpty, p, bad)

    private def resolved(d: PlanDraft): Step[Vector[Candidate]] =
      val resolver = ResearcherResolver(reads, cfg.resolver)
      val add      = addResolution(resolver, d.window.window)
      val all      = timed("resolver")(d.names.foldLeft(noResolutions)(add))
      all.left.map(AbstainReason.ofStorage).flatMap(accepted)

    private def accepted(rs: Vector[Resolution]): Step[Vector[Candidate]] =
      val bound  = ResolverDisclosures.bound(cfg.resolver)
      val notes  = Vector(ResolverDisclosures.NoErConfidence, ResolverDisclosures.NoAffiliations)
      val shown  = if rs.isEmpty then Vector.empty else notes :+ bound
      val failed = rs.collectFirst {
        case Resolution.Ambiguous(n, cs, _) => AbstainReason.AmbiguousIdentity(n, cs, bound)
        case Resolution.NotFound(n)         => AbstainReason.UnresolvedIdentity(n)
      }
      t = t.copy(resolutions = rs, disclosures = shown)
      failed.toLeft(rs.collect { case Resolution.Resolved(_, c, _) => c })

    private def graph(d: PlanDraft, subjects: Vector[Candidate]): Step[Vector[StageOutput]] =
      val outs = timed("graph")(GraphStages(reads, cfg, facts).run(d, subjects))
      outs.left.map(AbstainReason.ofStorage).flatMap(found(d, subjects, _))

    private def found(d: PlanDraft, subjects: Vector[Candidate], os: Vector[StageOutput]) =
      val used    = subjects.map(_.matchedBy.takeWhile(_ != ':')) ++ os.flatMap(_.templates)
      val missing = os.flatMap(_.missing)
      val ok      = !needsGraph(d, subjects) || os.exists(_.facts.nonEmpty)
      val none    = if missing.isEmpty then "no graph fact was found" else missing.mkString("; ")
      t = t.copy(templates = used.distinct, missing = missing)
      Either.cond(ok, os, AbstainReason.MissingEvidence(none))

    private def semantic(d: PlanDraft, subjects: Vector[Candidate]): Step[SemanticOutput] =
      val ids   = subjects.map(_.researcherId)
      val stage = SemanticStage(reads, vectors, indexName, metric, topK, transform)
      val out   = timed("semantic")(stage.run(question, d, ids, runId))
      t = t.copy(
        droppedHits = out.dropped,
        missing = t.missing ++ out.missing,
        disclosures = t.disclosures ++ out.disclosures
      )
      val ok   = needsGraph(d, subjects) || out.items.nonEmpty
      val none = ("no semantic context was retrieved" +: t.missing).mkString("; ")
      out.failClosed match
        case Some(e) => Left(AbstainReason.RunNotServed(e))
        case None    => Either.cond(ok, out, AbstainReason.MissingEvidence(none))

    // Before any model sees the evidence, and again before the answer is returned, the stores
    // must still serve the run the question started on (Phase 11 rulings 3 and 4): a pointer that
    // moved, or a load that began, fails the question closed instead of mixing runs.
    private def stillServed: Step[Unit] =
      reads.servingRun match
        case Left(e)                => Left(AbstainReason.ofStorage(e))
        case Right(r) if r == runId => Right(())
        case Right(r)               =>
          val moved = s"the question started on run $runId, the stores now serve run $r"
          Left(AbstainReason.RunNotServed(StorageError.RunMismatch(moved)))

    private def bundled(
        subjects: Vector[Candidate],
        outs: Vector[StageOutput],
        sem: SemanticOutput
    ): Step[BuiltBundle] =
      val rules = t.resolutions.collect { case Resolution.Resolved(_, _, rule) => rule }
      val ids   = subjects.zip(rules).map((c, rule) => facts.identity(c, rule))
      val all   = ids ++ outs.flatMap(_.facts)
      val snap  = reads.snapshot
      val v     = cfg.workflowVersion
      val built = timed("evidence")(evidence.build(queryId, snap, runId, v, all, sem.items))
      // Graph facts dropped by the bounds become a deterministic missing-evidence entry (B04b-3):
      // the synthesizer sees it, a MISSING_EVIDENCE claim may cite it, and the answer states it.
      built.left.map(e => AbstainReason.RetrievalFailed(s"evidence bundle: $e")).map { b =>
        t = t.copy(built = Some(b), missing = t.missing ++ b.droppedGraphNote)
        b
      }

    private def synthesized(
        d: PlanDraft,
        subjects: Vector[Candidate],
        b: BuiltBundle
    ): Step[SynthesisOutput] =
      val in = SynthesisInput(question, d, subjects, t.disclosures, t.missing, b)
      timed("synthesis")(synthesizer.synthesize(in)).outcome

    // The model's free `missingEvidence` strings are never used (M1): missing-evidence notes come
    // only from the deterministic stages (`t.missing`), which MISSING_EVIDENCE claims must cite.
    private def verifiedOf(out: SynthesisOutput, b: BuiltBundle): Step[VerificationResult] =
      val v       = timed("verification")(verifier.verify(out.claims, b, t.missing))
      val failure = s"${v.checks.size} claim(s); answer status ${v.answerStatus.wire}"
      t = t.copy(verified = Some(v))
      Either.cond(!v.abstain, v, AbstainReason.AllClaimsFailed(failure))

    private def compose(
        d: PlanDraft,
        v: VerificationResult,
        b: BuiltBundle,
        subjects: Vector[Candidate]
    ): AnswerResponse =
      val w = d.window.window
      composer.answer(queryId, runId, w, v, b, subjects, t.missing, t.disclosures)

    private def pipeline: Step[AnswerResponse] =
      for
        _        <- checkQuestion
        d        <- planned
        _        <- corePlan(d, Vector.empty)
        _        <- filterAbstention(d).toLeft(())
        subjects <- resolved(d)
        _        <- corePlan(d, subjects.map(_.researcherId))
        outs     <- graph(d, subjects)
        sem      <- semantic(d, subjects)
        _        <- stillServed
        b        <- bundled(subjects, outs, sem)
        out      <- synthesized(d, subjects, b)
        v        <- verifiedOf(out, b)
        _        <- stillServed
      yield compose(d, v, b, subjects)

    private def abstained(r: AbstainReason): AnswerResponse =
      val w   = t.draft.map(_.window.window).getOrElse(cfg.defaultNamed.window)
      val ids = t.built.map(_.ids).getOrElse(Vector.empty)
      composer.abstaining(queryId, runId, w, r, t.disclosures, ids, cfg.workflowVersion)

    private def persist(answer: AnswerResponse): Vector[String] =
      val t0   = clock.nowMillis()
      val errs = Vector(
        t.plan.flatMap(p => sink.recordPlan(sessionId, p, createdAt).left.toOption),
        t.built.flatMap(b => sink.putBundle(b.bundle).left.toOption),
        t.plan.flatMap(_ => sink.recordAnswer(sessionId, answer).left.toOption)
      )
      lat("audit") = clock.nowMillis() - t0
      errs.flatten.map(_.message)

    private def writeAudit(errs: Vector[String], bytes: Array[Byte]): Either[String, String] =
      val schemaId = prompts.auditSchema.id
      if errs.nonEmpty then Left(s"audit record fails $schemaId: ${errs.take(3).mkString("; ")}")
      else sink.writeAudit(reads.snapshot, runId, queryId, bytes).left.map(_.message)

    def result: WorkflowResult =
      val outcome = pipeline
      val answer  = outcome.fold(abstained, identity)
      val sinkErr = persist(answer)
      val calls   = llmCalls().drop(callsAt)
      val ctx     = AuditContext(
        mode,
        adapter.map(_._1),
        queryId,
        sessionId,
        createdAt,
        question,
        runId,
        reads.snapshot,
        modelId,
        configVersion,
        calls,
        lat.toVector
      )
      val record  = AuditRecord.of(cfg, prompts, ctx, t, outcome.left.toOption, answer)
      val errs    = prompts.auditSchema.errors(record)
      val bytes   = ujson.write(record, indent = 2).getBytes(StandardCharsets.UTF_8)
      val written = writeAudit(errs, bytes)
      WorkflowResult(
        queryId,
        answer,
        outcome.left.toOption,
        t.draft,
        t.plan,
        t.resolutions,
        t.built,
        t.verified,
        record,
        written.toOption,
        sinkErr ++ written.left.toOption
      )

// The query-audit-v1 record (`prompts/schemas/query-audit-v1.json`): no chain-of-thought, no
// model text, no question text (only its hash), and no secret.
object AuditRecord:
  private def usd(b: BigDecimal): String = b.bigDecimal.stripTrailingZeros.toPlainString

  private def optS(s: Option[String]): ujson.Value = s.fold[ujson.Value](ujson.Null)(ujson.Str(_))

  private def optN(n: Option[Long]): ujson.Value =
    n.fold[ujson.Value](ujson.Null)(x => ujson.Num(x.toDouble))

  private def strs(v: Vector[String]): ujson.Value = ujson.Arr.from(v.map(ujson.Str(_)))

  def candidateJson(c: Candidate): ujson.Obj =
    ujson.Obj(
      "researcherId"      -> c.researcherId,
      "displayName"       -> c.displayName,
      "mentionCount"      -> optN(c.mentionCount),
      "namespace"         -> c.namespace,
      "sourceIdentifiers" -> strs(c.sourceIdentifiers),
      "matchedBy"         -> c.matchedBy,
      "coauthorContext"   -> strs(c.coauthorContext.map(_._1)),
      "erDecisions"       -> optN(c.erDecisions.map(_.size.toLong))
    )

  private def resolution(n: String, outcome: String, rule: String, cs: Vector[Candidate]) =
    ujson.Obj(
      "name"          -> n,
      "outcome"       -> outcome,
      "rule"          -> rule,
      "researcherIds" -> strs(cs.map(_.researcherId)),
      "candidates"    -> ujson.Arr.from(cs.map(candidateJson))
    )

  private val NoCandidate = "no candidate"

  def resolutionJson(r: Resolution): ujson.Obj = r match
    case Resolution.Resolved(n, c, rule)   => resolution(n, "RESOLVED", rule, Vector(c))
    case Resolution.Ambiguous(n, cs, rule) => resolution(n, "AMBIGUOUS", rule, cs)
    case Resolution.NotFound(n)            => resolution(n, "NOT_FOUND", NoCandidate, Vector.empty)

  private def evidenceJson(b: BuiltBundle, dropped: Vector[String]): ujson.Obj =
    ujson.Obj(
      "bundleId"             -> b.bundle.bundleId,
      "evidenceIds"          -> strs(b.ids),
      "graphFacts"           -> b.graph.size.toDouble,
      "semanticItems"        -> b.semantic.size.toDouble,
      "droppedGraphFacts"    -> b.droppedGraph.toDouble,
      "droppedSemanticItems" -> b.droppedSemantic.toDouble,
      "estimatedTokens"      -> b.estimatedTokens.toDouble,
      "droppedSemanticHits"  -> strs(dropped.take(100))
    )

  private def callJson(c: LlmCallRecord): ujson.Obj =
    ujson.Obj(
      "stage"                -> c.stage,
      "attempt"              -> c.attempt.toDouble,
      "outcome"              -> c.outcome.take(500),
      "inputTokens"          -> optN(c.inputTokens),
      "outputTokens"         -> optN(c.outputTokens),
      "estimatedInputTokens" -> c.estimatedInputTokens.toDouble,
      "worstCaseUsd"         -> usd(c.worstCaseUsd),
      "costUsd"              -> usd(c.costUsd),
      "latencyMs"            -> c.latencyMillis.toDouble
    )

  private def checkJson(ch: ClaimCheck): ujson.Obj =
    ujson.Obj(
      "claimId"     -> ch.claim.claimId,
      "kind"        -> ch.claim.kind.wire,
      "status"      -> ch.status.wire,
      "kept"        -> ch.kept,
      "reasons"     -> strs(ch.reasons),
      "evidenceIds" -> strs(ch.citedKnown)
    )

  private def verificationJson(v: VerificationResult): ujson.Obj =
    ujson.Obj(
      "answerStatus" -> v.answerStatus.wire,
      "claims"       -> ujson.Arr.from(v.checks.take(30).map(checkJson))
    )

  private def plannerJson(t: Trace): ujson.Obj =
    val attempts = math.min(10, t.plannerLog.size + (if t.draft.isDefined then 1 else 0))
    ujson.Obj(
      "attempts" -> attempts.toDouble,
      "errors"   -> strs(t.plannerLog.take(10).map(_.take(2000)))
    )

  private def versionsJson(p: PromptSet, ctx: AuditContext): ujson.Obj =
    val fixed: Vector[(String, ujson.Value)] = Vector(
      "modelId"       -> optS(ctx.modelId),
      "configVersion" -> ujson.Str(ctx.configVersion)
    )
    ujson.Obj.from(p.versions.map((k, v) => (k, ujson.Str(v))) ++ fixed)

  private def abstentionJson(r: AbstainReason): ujson.Obj =
    ujson.Obj("code" -> r.code, "explanation" -> r.explanation.take(4000))

  private def latenciesJson(ls: Vector[(String, Long)]): ujson.Obj =
    ujson.Obj.from(ls.map((k, v) => (k, ujson.Num(v.toDouble))))

  def of(
      cfg: RuntimeConfig,
      prompts: PromptSet,
      ctx: AuditContext,
      t: Trace,
      abstention: Option[AbstainReason],
      answer: AnswerResponse
  ): ujson.Obj =
    val planJson   = t.plan.fold[ujson.Value](ujson.Null)(p => ujson.read(Json.encode(p)))
    val evidence   = t.built.fold[ujson.Value](ujson.Null)(evidenceJson(_, t.droppedHits))
    val versions   = t.built.toVector.flatMap(_.graph.flatMap(_._2.source.policyVersion))
    val verified   = t.verified.fold[ujson.Value](ujson.Null)(verificationJson)
    val abstained  = abstention.fold[ujson.Value](ujson.Null)(abstentionJson)
    val adapter    = optS(ctx.adapter)
    val calls      = ujson.Arr.from(ctx.calls.map(callJson))
    val resolution = ujson.Arr.from(t.resolutions.map(resolutionJson))
    ujson.Obj(
      "format"           -> "query-audit-v1",
      "workflowVersion"  -> cfg.workflowVersion,
      "mode"             -> ctx.mode,
      "benchmarkAdapter" -> adapter,
      "queryId"          -> ctx.queryId,
      "sessionId"        -> ctx.sessionId,
      "createdAt"        -> ctx.createdAt,
      "questionHash"     -> StableHash.contentHash(ctx.question),
      "graphRunId"       -> ctx.runId,
      "snapshot"         -> ctx.snapshot,
      "plan"             -> planJson,
      "planner"          -> plannerJson(t),
      "resolution"       -> resolution,
      "evidence"         -> evidence,
      "metricVersions"   -> strs(versions.distinct.sorted),
      "templates"        -> strs(t.templates),
      "versions"         -> versionsJson(prompts, ctx),
      "llmCalls"         -> calls,
      "latenciesMs"      -> latenciesJson(ctx.latencies),
      "verification"     -> verified,
      "abstention"       -> abstained,
      "disclosures"      -> strs(t.disclosures),
      "answerHash"       -> StableHash.contentHash(answer.summary)
    )
