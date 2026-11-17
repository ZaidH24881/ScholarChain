package scholarchain.entityresolution.adjudication

import scholarchain.core.MatchOutcome
import scholarchain.core.config.{EntityResolutionConfig, ScoreBand}
import scholarchain.entityresolution.policy.{MatchPath, MatchPolicy, PolicyDecision}

/**
 * Result of one bounded adjudication step.
 *
 * @param callsMade
 *   model calls made (cache hits are not calls); never more than `llm-max-calls`
 */
final case class AdjudicationRun(
    decisions: Vector[PolicyDecision],
    cache: AdjudicationCache,
    eligible: Int,
    callsMade: Int,
    cacheHits: Int,
    budgetExhausted: Int,
    callFailures: Int
)

/**
 * The bounded LLM adjudication step over policy decisions.
 *
 *   - Only a decision that the policy left UNRESOLVED on the probabilistic path with its score in
 *     the configured LLM band ([[eligible]]) is adjudicated. Exact-ID, deterministic, conflict,
 *     accepted, and rejected decisions are never sent, and neither is a score of exactly the accept
 *     threshold (its band is accept).
 *   - Eligible decisions are processed in candidate-ID order. At most `llm-max-calls` model calls
 *     are made; `0` (the packaged default) makes none. A cached reply costs no call.
 *   - The reply is validated by [[AdjudicationSchema.parse]]. `accept` gives ACCEPTED and `reject`
 *     gives REJECTED on the LLM-adjudicated path; `abstain` or any invalid reply leaves the pair
 *     UNRESOLVED. The decision's source and target IDs always come from the candidate, never from
 *     the reply, and source records are never touched.
 *   - The model ID and the prompt version are recorded on every adjudicated decision, and its
 *     `provenance.contentHash` is the request's input hash.
 */
object Adjudication:
  object Reasons:
    val Disabled        = "LLM_DISABLED"
    val BudgetExhausted = "LLM_BUDGET_EXHAUSTED"
    val CallFailed      = "LLM_CALL_FAILED"
    val Accepted        = "LLM_ACCEPT"
    val Rejected        = "LLM_REJECT"
    val Abstained       = "LLM_ABSTAIN"
    val InvalidResponse = "LLM_INVALID_RESPONSE"
    val NoRequest       = "LLM_NO_REQUEST"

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
      provenance = d.decision.provenance.copy(contentHash = Some(request.inputHash))
    )
    d.copy(decision = decision, path = MatchPath.LlmAdjudicated)

  /**
   * Adjudicate the eligible decisions. `requestFor` builds the evidence request of a decision
   * (`None` leaves it unresolved). `adjudicator` must use the configured model ID.
   */
  def run(
      decisions: Vector[PolicyDecision],
      requestFor: PolicyDecision => Option[AdjudicationRequest],
      adjudicator: Option[Adjudicator],
      cache: AdjudicationCache,
      cfg: EntityResolutionConfig
  ): Either[String, AdjudicationRun] =
    for
      _ <- MatchPolicy.checkConfig(cfg)
      _ <- adjudicator match
        case Some(a) if cfg.adjudicationModelId.contains(a.modelId) => Right(())
        case Some(a)                                                =>
          Left(
            s"adjudicator model '${a.modelId}' is not entity-resolution.adjudication-model-id " +
              s"'${cfg.adjudicationModelId.getOrElse("(unset)")}'"
          )
        case None => Right(())
    yield
      val order =
        decisions.zipWithIndex.filter((d, _) => eligible(d)).sortBy(_._1.candidate.candidateId)
      final case class State(
          out: Map[Int, PolicyDecision],
          cache: AdjudicationCache,
          calls: Int,
          hits: Int,
          exhausted: Int,
          failures: Int
      )
      val start = State(Map.empty, cache, 0, 0, 0, 0)
      val end   = order.foldLeft(start) { case (st, (d, i)) =>
        def mark(reason: String): State = st.copy(out = st.out.updated(i, addReason(d, reason)))
        adjudicator match
          case None                            => mark(Reasons.Disabled)
          case Some(_) if cfg.llmMaxCalls == 0 => mark(Reasons.Disabled)
          case Some(a)                         =>
            requestFor(d) match
              case None      => mark(Reasons.NoRequest)
              case Some(req) =>
                val key = AdjudicationCacheKey(
                  req.inputHash,
                  AdjudicationPrompt.Version,
                  a.modelId,
                  cfg.policyVersion
                )
                st.cache.get(key) match
                  case Some(raw) =>
                    st.copy(
                      out = st.out.updated(i, applyReply(d, req, raw, a.modelId)),
                      hits = st.hits + 1
                    )
                  case None if st.calls >= cfg.llmMaxCalls =>
                    mark(Reasons.BudgetExhausted).copy(exhausted = st.exhausted + 1)
                  case None =>
                    AdjudicationPrompt.render(req) match
                      case Left(_) => mark(Reasons.CallFailed).copy(failures = st.failures + 1)
                      case Right(prompt) =>
                        a.complete(req, prompt) match
                          case Right(raw) =>
                            st.copy(
                              out = st.out.updated(i, applyReply(d, req, raw, a.modelId)),
                              cache = st.cache.put(key, raw),
                              calls = st.calls + 1
                            )
                          case Left(_) =>
                            mark(Reasons.CallFailed)
                              .copy(calls = st.calls + 1, failures = st.failures + 1)
      }
      AdjudicationRun(
        decisions.zipWithIndex.map((d, i) => end.out.getOrElse(i, d)),
        end.cache,
        order.size,
        end.calls,
        end.hits,
        end.exhausted,
        end.failures
      )
