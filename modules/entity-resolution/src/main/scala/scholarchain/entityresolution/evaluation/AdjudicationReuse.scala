package scholarchain.entityresolution.evaluation

import scholarchain.core.MatchDecision
import scholarchain.entityresolution.adjudication.{AdjudicationRequest, PromptTemplate}

/**
 * One queue row re-decided under the current policy, as the reuse overlay sees it.
 *
 * `eligible` is LLM eligibility under the current policy (not the frozen columns).
 *
 * `inputHash` is the reuse hash of the row's request ([[AdjudicationReuse.reuseHash]]).
 *
 * `inputHash` is `None` when the row is not eligible.
 */
final case class ReuseTarget(
    pairId: String,
    candidateId: String,
    leftId: String,
    rightId: String,
    labelled: Boolean,
    eligible: Boolean,
    inputHash: Option[String]
)

/**
 * Counts of one set of queue rows under the reuse overlay.
 *
 * `accept`, `reject`, `abstain`: decisions reused; `invalid` is part of `abstain`.
 *
 * `evidenceMismatch`: an eligible row whose decision's content hash is not the reuse hash.
 *
 * `keyMismatch`: an eligible row whose decision has another model, prompt, or policy.
 *
 * `failed`: an eligible row whose decision has no adjudicated outcome.
 *
 * `noDecision`: an eligible row without any decision.
 *
 * `ineligibleIgnored`: a decision for a row that is not eligible under the current policy.
 */
final case class ReuseCounts(
    accept: Int,
    reject: Int,
    abstain: Int,
    invalid: Int,
    evidenceMismatch: Int,
    keyMismatch: Int,
    failed: Int,
    noDecision: Int,
    ineligibleIgnored: Int
):
  def reused: Int = accept + reject + abstain

  /** Eligible rows that stay UNRESOLVED because no decision could be reused. */
  def noMatchingDecision: Int = evidenceMismatch + keyMismatch + failed + noDecision

/** The gold set with reused decisions applied, and the counts of every queue row. */
final case class ReuseResult(
    gold: GoldSet,
    all: ReuseCounts,
    labelled: ReuseCounts,
    unlabelled: ReuseCounts
)

/** One reused decision: its verdict, whether an abstain was an invalid reply, and the decision. */
final case class ReusedVerdict(verdict: LlmVerdict, invalid: Boolean, decision: MatchDecision)

/**
 * The reuse rules applied to plain targets, without a gold set ([[AdjudicationReuse.reusable]]).
 *
 * `reused` is keyed by candidate ID; `counts` covers every target.
 */
final case class ReuseVerdicts(reused: Map[String, ReusedVerdict], counts: ReuseCounts)

/**
 * Reuse of adjudication decisions made under an earlier policy (Phase 5 rulings-22 item 1).
 *
 * It serves a gold-set evaluation of the current policy, re-decided by `pair_id`.
 *
 * No call is made, and the decisions and source records are never changed.
 *
 * A decision is reused for a queue row only when all of these hold:
 *
 *   1. the row is LLM-eligible under the current policy;
 *   2. the decision has the expected model, prompt version, and (earlier) policy version;
 *   3. its content hash equals the row's [[reuseHash]].
 *
 * The reuse hash is that of the current request, rendered by the expected prompt template.
 *
 * Only the request's `policyVersion` field is set to the decisions' policy for it.
 *
 * Every other piece of evidence, the score included, must be identical.
 *
 * The policy-version difference is allowed and reported, never hidden.
 *
 * An eligible row stays UNRESOLVED and is counted when its decision fails 2 or 3.
 *
 * So does one whose decision has no adjudicated outcome or is missing.
 *
 * A decision for a row that is not eligible is counted and ignored.
 *
 * Refused: a repeated decision, a decision outside the queue, and a decision with other IDs.
 *
 * Mapping, as in [[AdjudicationOverlay]]: accept is ACCEPTED, reject is REJECTED.
 *
 * An abstain or an invalid reply is UNRESOLVED. All three are on `LLM_ADJUDICATED`.
 *
 * Labels, splits, strata, and scores never change.
 */
object AdjudicationReuse:

  /**
   * The hash a reused decision must carry: `template`'s input hash of `request`.
   *
   * The request's `policyVersion` field is set to `decisionsPolicy` first.
   *
   * `decisionsPolicy` is the policy the decisions were made under.
   */
  def reuseHash(
      template: PromptTemplate,
      request: AdjudicationRequest,
      decisionsPolicy: String
  ): String =
    template.inputHash(request.copy(policyVersion = decisionsPolicy))

  private enum Kind:
    case Reused(verdict: LlmVerdict, invalid: Boolean)
    case EvidenceMismatch, KeyMismatch, Failed, NoDecision, Ineligible

  private def keyMatches(d: MatchDecision, e: AdjudicationExpectation): Boolean =
    val policy = d.provenance.policyVersion.contains(e.policyVersion)
    val model  = d.modelVersion.contains(e.modelId)
    val prompt = d.promptVersion.contains(e.promptVersion)
    policy && model && prompt

  private def eligibleKind(
      t: ReuseTarget,
      d: MatchDecision,
      e: AdjudicationExpectation
  ): Either[String, Option[Kind]] =
    AdjudicationOverlay.verdict(d).map { (v, invalid) =>
      val hashOk = t.inputHash.nonEmpty && d.provenance.contentHash == t.inputHash
      if v == LlmVerdict.Failed then Some(Kind.Failed)
      else if !keyMatches(d, e) then Some(Kind.KeyMismatch)
      else if hashOk then Some(Kind.Reused(v, invalid))
      else Some(Kind.EvidenceMismatch)
    }

  private def kindOf(
      t: ReuseTarget,
      found: Option[MatchDecision],
      e: AdjudicationExpectation
  ): Either[String, Option[Kind]] =
    found match
      case None    => Right(Option.when(t.eligible)(Kind.NoDecision))
      case Some(d) =>
        val id = d.provenance.sourceRecordId
        if Set(d.sourceId, d.targetId) != Set(t.leftId, t.rightId) then
          Left(s"decision for candidate $id names IDs other than the queue row's")
        else if !t.eligible then Right(Some(Kind.Ineligible))
        else eligibleKind(t, d, e)

  private def isVerdict(k: Kind, v: LlmVerdict): Boolean = k match
    case Kind.Reused(x, _) => x == v
    case _                 => false

  private def isInvalid(k: Kind): Boolean = k match
    case Kind.Reused(_, invalid) => invalid
    case _                       => false

  private def counts(kinds: Vector[Kind]): ReuseCounts =
    ReuseCounts(
      kinds.count(isVerdict(_, LlmVerdict.Accept)),
      kinds.count(isVerdict(_, LlmVerdict.Reject)),
      kinds.count(isVerdict(_, LlmVerdict.Abstain)),
      kinds.count(isInvalid),
      kinds.count(_ == Kind.EvidenceMismatch),
      kinds.count(_ == Kind.KeyMismatch),
      kinds.count(_ == Kind.Failed),
      kinds.count(_ == Kind.NoDecision),
      kinds.count(_ == Kind.Ineligible)
    )

  private def repeated(xs: Vector[String]): Vector[String] = xs.diff(xs.distinct).distinct.sorted

  /** `Left` naming the first refused input, or `Right` when there is none. */
  private def refusal(
      targets: Vector[ReuseTarget],
      decisions: Vector[MatchDecision]
  ): Either[String, Unit] =
    val ids        = decisions.map(_.provenance.sourceRecordId)
    val queued     = targets.map(_.candidateId).toSet
    val dupIds     = repeated(ids)
    val dupTargets = repeated(targets.map(_.candidateId))
    val unknown    = ids.filterNot(queued.contains).distinct.sorted
    if dupTargets.nonEmpty then
      Left(s"candidate IDs repeated in the queue: ${dupTargets.mkString(", ")}")
    else if dupIds.nonEmpty then
      Left(s"candidates with more than one decision: ${dupIds.mkString(", ")}")
    else if unknown.nonEmpty then
      Left(s"decisions for candidates not in the queue: ${unknown.mkString(", ")}")
    else Right(())

  private def all[B](xs: Vector[Either[String, B]]): Either[String, Vector[B]] =
    xs.collectFirst { case Left(e) => e }.toLeft(xs.collect { case Right(b) => b })

  /**
   * Apply reusable `decisions` to `gold`, the current policy's re-decided rows.
   *
   * `targets` holds every queue row. `Left` on a refusal.
   */
  def overlay(
      gold: GoldSet,
      targets: Vector[ReuseTarget],
      decisions: Vector[MatchDecision],
      expected: AdjudicationExpectation
  ): Either[String, ReuseResult] =
    placedKinds(targets, decisions, expected).map { placed =>
      val reused = placed.collect { case (t, Kind.Reused(v, _)) => t.pairId -> v }.toMap
      val rows   = gold.rows.map(r => reused.get(r.pairId).fold(r)(applied(r, _)))

      def of(p: ReuseTarget => Boolean): ReuseCounts =
        counts(placed.collect { case (t, k) if p(t) => k })

      ReuseResult(gold.copy(rows = rows), of(_ => true), of(_.labelled), of(!_.labelled))
    }

  /** Every target with a kind, after the refusal checks; `Left` on a refusal. */
  private def placedKinds(
      targets: Vector[ReuseTarget],
      decisions: Vector[MatchDecision],
      expected: AdjudicationExpectation
  ): Either[String, Vector[(ReuseTarget, Kind)]] =
    val byId = decisions.map(d => d.provenance.sourceRecordId -> d).toMap

    def kind(t: ReuseTarget): Either[String, (ReuseTarget, Option[Kind])] =
      kindOf(t, byId.get(t.candidateId), expected).map(k => (t, k))

    for
      _     <- refusal(targets, decisions)
      kinds <- all(targets.map(kind))
    yield kinds.collect { case (t, Some(k)) => (t, k) }

  /**
   * The same reuse rules and refusals as [[overlay]], over plain `targets` without a gold set.
   *
   * It serves the slice-wide decision export. The verdicts are keyed by candidate ID, with the
   * reused decision itself, and the counts cover every target (`labelled` is not read).
   */
  def reusable(
      targets: Vector[ReuseTarget],
      decisions: Vector[MatchDecision],
      expected: AdjudicationExpectation
  ): Either[String, ReuseVerdicts] =
    val byId = decisions.map(d => d.provenance.sourceRecordId -> d).toMap
    placedKinds(targets, decisions, expected).map { placed =>
      val reused = placed.collect { case (t, Kind.Reused(v, invalid)) =>
        t.candidateId -> ReusedVerdict(v, invalid, byId(t.candidateId))
      }
      ReuseVerdicts(reused.toMap, counts(placed.map(_._2)))
    }

  private def applied(r: LabeledPair, v: LlmVerdict): LabeledPair =
    AdjudicationOverlay.applyVerdict(r, v)
