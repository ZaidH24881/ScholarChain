package scholarchain.entityresolution.adjudication

import scholarchain.core.MatchOutcome
import scholarchain.core.config.{EntityResolutionConfig, ScoreBand}
import scholarchain.entityresolution.policy.{MatchPath, MatchPolicy, PolicyDecision}

/**
 * Summary of one adjudication run: counts, the pre-run estimate, and the actual spend.
 *
 * `callsMade` counts attempts admitted by the client limit; cache hits are not calls.
 *
 * `actualUsd` is the spend from reported usage, plus worst cases where usage is missing.
 */
final case class AdjudicationSummary(
    provider: String,
    modelId: Option[String],
    promptVersion: String,
    policyVersion: String,
    llmMaxCalls: Int,
    eligible: Int,
    cacheHits: Int,
    callsMade: Int,
    callLimitReached: Int,
    costBudgetReached: Int,
    callFailures: Int,
    refusals: Int,
    incompleteReplies: Int,
    estimate: Option[CostEstimate],
    inputTokens: Long,
    outputTokens: Long,
    actualUsd: Option[BigDecimal],
    worstCaseChargedCalls: Int
):
  def toJson: ujson.Value = ujson.Obj(
    "provider"              -> provider,
    "modelId"               -> opt(modelId)(ujson.Str(_)),
    "promptVersion"         -> promptVersion,
    "policyVersion"         -> policyVersion,
    "llmMaxCalls"           -> ujson.Num(llmMaxCalls),
    "eligible"              -> ujson.Num(eligible),
    "cacheHits"             -> ujson.Num(cacheHits),
    "callsMade"             -> ujson.Num(callsMade),
    "callLimitReached"      -> ujson.Num(callLimitReached),
    "costBudgetReached"     -> ujson.Num(costBudgetReached),
    "callFailures"          -> ujson.Num(callFailures),
    "refusals"              -> ujson.Num(refusals),
    "incompleteReplies"     -> ujson.Num(incompleteReplies),
    "estimate"              -> opt(estimate)(_.toJson),
    "actualInputTokens"     -> ujson.Num(inputTokens.toDouble),
    "actualOutputTokens"    -> ujson.Num(outputTokens.toDouble),
    "actualUsd"             -> opt(actualUsd)(u => ujson.Str(CostModel.plain(u))),
    "worstCaseChargedCalls" -> ujson.Num(worstCaseChargedCalls)
  )

  private def opt[A](o: Option[A])(f: A => ujson.Value): ujson.Value =
    o.fold(ujson.Null: ujson.Value)(f)

/** Result of one bounded adjudication step. */
final case class AdjudicationRun(
    decisions: Vector[PolicyDecision],
    cache: AdjudicationCache,
    summary: AdjudicationSummary
):
  def eligible: Int          = summary.eligible
  def callsMade: Int         = summary.callsMade
  def cacheHits: Int         = summary.cacheHits
  def callLimitReached: Int  = summary.callLimitReached
  def costBudgetReached: Int = summary.costBudgetReached
  def callFailures: Int      = summary.callFailures
  def refusals: Int          = summary.refusals
  def incompleteReplies: Int = summary.incompleteReplies

/**
 * The bounded LLM adjudication step over policy decisions.
 *
 *   - Only eligible decisions ([[eligible]]) are adjudicated, in candidate-ID order.
 *   - Exact-ID, deterministic, conflict, accepted, and rejected decisions are never sent.
 *   - The cache is the first lookup, and a cached reply costs no call.
 *   - A decision served from the cache carries [[Reasons.CacheHit]]; a fresh call never does.
 *   - Only a schema-valid reply that ended normally is cached. Invalid JSON, a schema failure, an
 *     incomplete reply (for example `max_tokens`), a refusal, or a failure is never cached.
 *   - With a budget, the run refuses to start when the [[estimate]] exceeds `cost.max-run-usd`.
 *   - Every call goes through a fresh [[LimitedAdjudicator]]: the call limit and the budget.
 *   - Pairs past a limit stay UNRESOLVED with [[Reasons.CallLimitReached]] or the cost reason.
 *   - A valid `accept` or `reject` reply decides the pair on the LLM-adjudicated path.
 *   - Abstain, an invalid reply, a refusal, a timeout, or an error leaves the pair UNRESOLVED.
 *   - The decision's IDs always come from the candidate; source records are never touched.
 *   - Adjudicated decisions record the model ID, the prompt version, and the input hash.
 *   - The input hash (cache key and decision content hash) is the hash of the evidence that the
 *     current template sends ([[PromptTemplate.evidence]]).
 */
object Adjudication:
  object Reasons:
    val Disabled          = "LLM_DISABLED"
    val CallLimitReached  = "LLM_CALL_LIMIT_REACHED"
    val CostBudgetReached = "LLM_COST_BUDGET_REACHED"
    val CallFailed        = "LLM_CALL_FAILED"
    val Refused           = "LLM_REFUSED"
    val Accepted          = "LLM_ACCEPT"
    val Rejected          = "LLM_REJECT"
    val Abstained         = "LLM_ABSTAIN"
    val InvalidResponse   = "LLM_INVALID_RESPONSE"
    val NoRequest         = "LLM_NO_REQUEST"
    val IncompleteReply   = "LLM_INCOMPLETE_REPLY"
    val CacheHit          = "LLM_CACHE_HIT"

  val NoBudget: String = "entity-resolution.cost.* is not configured; no estimate is possible"

  /**
   * Eligible: UNRESOLVED on the probabilistic path with a score in the LLM band.
   *
   * The policy must also have given reason `LLM_BAND_PENDING`.
   *
   * A pair unresolved for absent evidence (`COMPARISON_EVIDENCE_ABSENT`) is never eligible.
   */
  def eligible(d: PolicyDecision): Boolean =
    d.band == ScoreBand.LlmAdjudication && d.path == MatchPath.Probabilistic &&
      d.outcome == MatchOutcome.Unresolved &&
      d.decision.reasonCodes.contains(MatchPolicy.Rules.LlmBandPending)

  private def addReason(d: PolicyDecision, reason: String): PolicyDecision =
    d.copy(decision = d.decision.copy(reasonCodes = (d.decision.reasonCodes :+ reason).distinct))

  private def applyReply(
      d: PolicyDecision,
      request: AdjudicationRequest,
      raw: String,
      modelId: String
  ): PolicyDecision =
    val parsed                       = AdjudicationSchema.parse(raw, request)
    val outcome                      = AdjudicationSchema.effectiveOutcome(parsed)
    val (result, reason, confidence) = outcome match
      case AdjudicationOutcome.Accept => (MatchOutcome.Accepted, Reasons.Accepted, d.score.value)
      case AdjudicationOutcome.Reject =>
        (MatchOutcome.Rejected, Reasons.Rejected, 1.0 - d.score.value)
      case AdjudicationOutcome.Abstain =>
        val r = if parsed.isLeft then Reasons.InvalidResponse else Reasons.Abstained
        (MatchOutcome.Unresolved, r, 0.0)
    val codes =
      MatchPath.LlmAdjudicated.reasonCode +:
        d.decision.reasonCodes.filterNot(_.startsWith(MatchPath.ReasonPrefix)) :+ reason
    val decision = d.decision.copy(
      // The IDs are the candidate's, whatever the reply says.
      sourceId = d.candidate.leftId,
      targetId = d.candidate.rightId,
      decision = result,
      confidence = confidence,
      modelVersion = Some(modelId),
      promptVersion = Some(AdjudicationPrompt.Version),
      rulesFired =
        (d.decision.rulesFired :+ s"LLM_${outcome.wire.toUpperCase(java.util.Locale.ROOT)}").distinct,
      reasonCodes = codes.distinct,
      provenance =
        d.decision.provenance.copy(contentHash = Some(AdjudicationPrompt.inputHash(request)))
    )
    d.copy(decision = decision, path = MatchPath.LlmAdjudicated)

  private def cacheKey(
      req: AdjudicationRequest,
      modelId: String,
      cfg: EntityResolutionConfig
  ): AdjudicationCacheKey =
    // The hash of the evidence the current template sends, not of the unfiltered request.
    AdjudicationCacheKey(
      AdjudicationPrompt.inputHash(req),
      AdjudicationPrompt.Version,
      modelId,
      cfg.policyVersion
    )

  /** Eligible decisions with their index, in candidate-ID order. */
  private def ordered(decisions: Vector[PolicyDecision]): Vector[(PolicyDecision, Int)] =
    decisions.zipWithIndex.filter((d, _) => eligible(d)).sortBy(_._1.candidate.candidateId)

  /** What a run would do with one eligible decision before any call. */
  private enum Planned:
    case Hit, Skip
    case Send(tokens: Long)

  private def sendOf(p: RenderedPrompt): Planned = Planned.Send(CostModel.inputTokens(p))

  private def plan(
      d: PolicyDecision,
      requestFor: PolicyDecision => Option[AdjudicationRequest],
      modelId: String,
      cache: AdjudicationCache,
      cfg: EntityResolutionConfig
  ): Planned =
    requestFor(d) match
      case None      => Planned.Skip
      case Some(req) =>
        val hit = cache.get(cacheKey(req, modelId, cfg)).isDefined
        if hit then Planned.Hit
        else AdjudicationPrompt.render(req).fold(_ => Planned.Skip, sendOf)

  /**
   * The worst-case cost estimate of adjudicating `decisions` with `modelId`; see [[CostModel]].
   *
   * Makes no call. Needs the cost keys (`entity-resolution.cost.*`).
   */
  def estimate(
      decisions: Vector[PolicyDecision],
      requestFor: PolicyDecision => Option[AdjudicationRequest],
      modelId: String,
      cache: AdjudicationCache,
      cfg: EntityResolutionConfig
  ): Either[String, CostEstimate] =
    val plans  = ordered(decisions).map((d, _) => plan(d, requestFor, modelId, cache, cfg))
    val tokens = plans.collect { case Planned.Send(t) => t }
    val hits   = plans.count(_ == Planned.Hit)
    for
      b   <- cfg.adjudication.budget.toRight(NoBudget)
      est <- CostModel.estimate(tokens, cfg.llmMaxCalls, b)
    yield CostEstimate(
      plans.size,
      hits,
      plans.size - hits - tokens.size,
      tokens.size,
      est._1,
      est._2,
      b.maxOutputTokens,
      est._3,
      est._4,
      b.maxRunUsd
    )

  private def checkModel(
      adjudicator: Option[Adjudicator],
      cfg: EntityResolutionConfig
  ): Either[String, Unit] =
    adjudicator match
      case Some(a) if !cfg.adjudicationModelId.contains(a.modelId) =>
        Left(
          s"adjudicator model '${a.modelId}' is not entity-resolution.adjudication-model-id " +
            s"'${cfg.adjudicationModelId.getOrElse("(unset)")}'"
        )
      case _ => Right(())

  /** The pre-run estimate, with a budget; refuses when it exceeds `cost.max-run-usd`. */
  private def preRun(
      decisions: Vector[PolicyDecision],
      requestFor: PolicyDecision => Option[AdjudicationRequest],
      active: Option[Adjudicator],
      cache: AdjudicationCache,
      cfg: EntityResolutionConfig
  ): Either[String, Option[CostEstimate]] =
    (active, cfg.adjudication.budget) match
      case (Some(a), Some(_)) =>
        estimate(decisions, requestFor, a.modelId, cache, cfg).flatMap(within).map(Some(_))
      case _ => Right(None)

  private def within(e: CostEstimate): Either[String, CostEstimate] =
    if e.withinBudget then Right(e)
    else Left(s"refusing to start: the worst-case estimate exceeds the budget (${e.render})")

  private final case class State(
      out: Map[Int, PolicyDecision],
      cache: AdjudicationCache,
      hits: Int,
      limitReached: Int,
      budgetReached: Int,
      failures: Int,
      refusals: Int,
      incomplete: Int
  ):
    def put(i: Int, d: PolicyDecision): State = copy(out = out.updated(i, d))

    def mark(i: Int, d: PolicyDecision, reason: String): State = put(i, addReason(d, reason))

    def count(o: CallOutcome): State = o match
      case CallOutcome.Refused(_)        => copy(refusals = refusals + 1)
      case CallOutcome.Incomplete(_, _)  => copy(incomplete = incomplete + 1)
      case CallOutcome.Failed(_, _, _)   => copy(failures = failures + 1)
      case CallOutcome.CallLimitReached  => copy(limitReached = limitReached + 1)
      case CallOutcome.CostBudgetReached => copy(budgetReached = budgetReached + 1)
      case CallOutcome.Replied(_, _)     => this

  private def reasonOf(o: CallOutcome): String = o match
    case CallOutcome.Refused(_)        => Reasons.Refused
    case CallOutcome.Incomplete(_, _)  => Reasons.IncompleteReply
    case CallOutcome.CallLimitReached  => Reasons.CallLimitReached
    case CallOutcome.CostBudgetReached => Reasons.CostBudgetReached
    case _                             => Reasons.CallFailed

  private def sendOne(
      st: State,
      d: PolicyDecision,
      i: Int,
      req: AdjudicationRequest,
      key: AdjudicationCacheKey,
      a: Adjudicator,
      onCached: AdjudicationCache => Unit
  ): State =
    AdjudicationPrompt.render(req) match
      case Left(_)       => st.mark(i, d, Reasons.NoRequest)
      case Right(prompt) =>
        a.call(req, prompt) match
          case CallOutcome.Replied(raw, _) =>
            // Only a schema-valid reply is cached, so an invalid one is asked again next run.
            val next  = st.put(i, applyReply(d, req, raw, a.modelId))
            val valid = AdjudicationSchema.parse(raw, req).isRight
            if valid then
              val cache = next.cache.put(key, raw)
              // Persist the paid reply before the next call (B02b-7).
              onCached(cache)
              next.copy(cache = cache)
            else next
          case other => st.mark(i, d, reasonOf(other)).count(other)

  private def lookup(
      st: State,
      d: PolicyDecision,
      i: Int,
      req: AdjudicationRequest,
      a: Adjudicator,
      cfg: EntityResolutionConfig,
      onCached: AdjudicationCache => Unit
  ): State =
    val key = cacheKey(req, a.modelId, cfg)
    st.cache.get(key) match
      case Some(raw) =>
        val hit = st.mark(i, applyReply(d, req, raw, a.modelId), Reasons.CacheHit)
        hit.copy(hits = hit.hits + 1)
      case None => sendOne(st, d, i, req, key, a, onCached)

  private def step(
      st: State,
      d: PolicyDecision,
      i: Int,
      requestFor: PolicyDecision => Option[AdjudicationRequest],
      limited: Option[Adjudicator],
      cfg: EntityResolutionConfig,
      onCached: AdjudicationCache => Unit
  ): State =
    (limited, requestFor(d)) match
      case (None, _)            => st.mark(i, d, Reasons.Disabled)
      case (_, None)            => st.mark(i, d, Reasons.NoRequest)
      case (Some(a), Some(req)) => lookup(st, d, i, req, a, cfg, onCached)

  private def summary(
      cfg: EntityResolutionConfig,
      eligible: Int,
      end: State,
      spend: Option[Spend],
      est: Option[CostEstimate]
  ): AdjudicationSummary =
    val s = spend.getOrElse(Spend(0, 0L, 0L, BigDecimal(0), 0))
    AdjudicationSummary(
      cfg.adjudication.provider.wire,
      cfg.adjudicationModelId,
      AdjudicationPrompt.Version,
      cfg.policyVersion,
      cfg.llmMaxCalls,
      eligible,
      end.hits,
      s.calls,
      end.limitReached,
      end.budgetReached,
      end.failures,
      end.refusals,
      end.incomplete,
      est,
      s.inputTokens,
      s.outputTokens,
      cfg.adjudication.budget.map(_ => s.usd),
      s.worstCaseChargedCalls
    )

  /**
   * Adjudicate the eligible decisions. `requestFor` builds the evidence request of a decision
   * (`None` leaves it unresolved). `adjudicator` must use the configured model ID.
   *
   * `onCached` receives the whole cache each time a model reply is added to it, before the next
   * call, so a caller can persist paid replies as the run goes (B02b-7). An exception it throws
   * stops the run and propagates; no further call is made.
   */
  def run(
      decisions: Vector[PolicyDecision],
      requestFor: PolicyDecision => Option[AdjudicationRequest],
      adjudicator: Option[Adjudicator],
      cache: AdjudicationCache,
      cfg: EntityResolutionConfig,
      onCached: AdjudicationCache => Unit = _ => ()
  ): Either[String, AdjudicationRun] =
    val active = adjudicator.filter(_ => cfg.llmMaxCalls > 0)
    for
      _   <- MatchPolicy.checkConfig(cfg)
      _   <- checkModel(adjudicator, cfg)
      est <- preRun(decisions, requestFor, active, cache, cfg)
    yield
      val limited = active.map(LimitedAdjudicator(_, cfg.llmMaxCalls, cfg.adjudication.budget))
      val order   = ordered(decisions)
      val start   = State(Map.empty, cache, 0, 0, 0, 0, 0, 0)
      val end     = order.foldLeft(start) { case (st, (d, i)) =>
        step(st, d, i, requestFor, limited, cfg, onCached)
      }
      AdjudicationRun(
        decisions.zipWithIndex.map((d, i) => end.out.getOrElse(i, d)),
        end.cache,
        summary(cfg, order.size, end, limited.map(_.spend), est)
      )
