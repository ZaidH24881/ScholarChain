package scholarchain.entityresolution.evaluation

import java.nio.file.Path
import scholarchain.core.MatchCandidate
import scholarchain.core.config.EntityResolutionConfig
import scholarchain.entityresolution.adjudication.{Adjudication, PromptTemplate}
import scholarchain.entityresolution.policy.{
  DecisionContext,
  MatchPolicy,
  PolicyDecision,
  PolicyVariant
}
import scholarchain.entityresolution.review.{
  AdjudicationMain,
  ExportReader,
  ReviewQueueMain,
  Split,
  SplitRule
}

/** Where the predictions of an evaluation came from. */
enum PredictionSource(val wire: String):
  /** The provisional columns frozen in the queue file when it was generated. */
  case FrozenQueueColumns extends PredictionSource("frozen-queue-columns")

  /** Each pair re-decided by `pair_id` from a run root under the given policy. */
  case RedecidedFromRunRoot extends PredictionSource("redecided-from-run-root")

/** Gold rows with the predictions they are evaluated against, and where those came from. */
final case class Predicted(gold: GoldSet, source: PredictionSource, policyVersion: String)

/**
 * LLM eligibility of the test-split pairs under the baseline policy and under a variant: how many
 * were eligible before and after, and how many became or stopped being eligible.
 */
final case class EligibilityShift(
    baseline: String,
    variant: String,
    rows: Int,
    before: Int,
    after: Int,
    newlyEligible: Int,
    noLongerEligible: Int
)

/**
 * The two prediction paths of the gold-set evaluation (rulings-09 item 4, rulings-10 item 3).
 *
 *   - [[frozen]]: the queue's frozen provisional columns, the policy that generated the queue.
 *   - [[redecide]]: each gold pair re-decided by `pair_id` from a run root, under a given policy.
 *
 * The second path evaluates a later policy against the frozen labels.
 *
 * Labels, splits, and strata never change; only the candidate ID, path, score, and outcome do.
 *
 * LLM adjudication is not applied here; [[AdjudicationOverlay]] applies it to frozen predictions.
 *
 * [[AdjudicationReuse]] reuses earlier decisions for re-decided ones ([[reuseTargets]]).
 */
object Predictions:
  def frozen(gold: GoldSet, queuePolicyVersion: String): Predicted =
    Predicted(gold, PredictionSource.FrozenQueueColumns, queuePolicyVersion)

  /** The run's candidates of the wanted pair IDs, by pair ID (read only). */
  def candidates(
      reader: ExportReader,
      wanted: Set[String]
  ): Either[String, Map[String, Vector[MatchCandidate]]] =
    // Local, single-threaded accumulator of one pass; never shared.
    val hits = scala.collection.mutable.HashMap.empty[String, Vector[MatchCandidate]]
    val read = reader.foreach[MatchCandidate](reader.candidateDirs) { c =>
      val pid = SplitRule.pairId(c.entityType, c.leftId, c.rightId)
      if wanted.contains(pid) then hits.update(pid, hits.getOrElse(pid, Vector.empty) :+ c)
    }
    read.map(_ => hits.toMap)

  /** Exactly one candidate per wanted pair ID, or `Left`. */
  def single(
      found: Map[String, Vector[MatchCandidate]],
      wanted: Set[String]
  ): Either[String, Map[String, MatchCandidate]] =
    val missing = wanted.diff(found.keySet).toVector.sorted
    val many    = found.filter(_._2.size > 1).keys.toVector.sorted
    if missing.nonEmpty then
      Left(s"${missing.size} gold pairs are not candidates in the run root: ${missing.head}")
    else if many.nonEmpty then Left(s"pairs with several candidates: ${many.mkString(", ")}")
    else Right(found.map((k, v) => k -> v.head))

  private def redecideRow(
      r: LabeledPair,
      c: MatchCandidate,
      inputs: ReviewQueueMain.Inputs,
      cfg: EntityResolutionConfig,
      ctx: DecisionContext,
      variant: PolicyVariant
  ): Either[String, (LabeledPair, PolicyDecision)] =
    val sameType = c.entityType == r.entityType
    val sameIds  = Set(c.leftId, c.rightId) == Set(r.leftId, r.rightId)
    if !(sameType && sameIds) then Left(s"pair ${r.pairId}: other records in the run")
    else
      val supp = ReviewQueueMain.supplementary(c, inputs)
      MatchPolicy.decideAs(c, supp, cfg, ctx, variant).map { d =>
        val row = r.copy(
          candidateId = c.candidateId,
          matchPath = d.path,
          score = d.score.value,
          predicted = d.outcome
        )
        (row, d)
      }

  /** Every gold pair re-decided under `variant`, with its policy decision, in gold-row order. */
  private def decisions(
      gold: GoldSet,
      runRoot: Path,
      cfg: EntityResolutionConfig,
      ctx: DecisionContext,
      variants: Vector[PolicyVariant]
  ): Either[String, Vector[Vector[(LabeledPair, PolicyDecision)]]] =
    val reader = ExportReader(runRoot)
    val wanted = gold.rows.map(_.pairId).toSet
    for
      _      <- MatchPolicy.checkConfig(cfg)
      inputs <- ReviewQueueMain.loadInputs(reader)
      found  <- candidates(reader, wanted)
      one    <- single(found, wanted)
      out    <- all(variants.map { v =>
        all(gold.rows.map(r => redecideRow(r, one(r.pairId), inputs, cfg, ctx, v)))
      })
    yield out

  /**
   * Each gold pair re-decided by `pair_id` under `variant` (default: the configured `er-v3`).
   *
   * The `ErV2` variant's predictions carry `er-v2`.
   */
  def redecide(
      gold: GoldSet,
      runRoot: Path,
      cfg: EntityResolutionConfig,
      ctx: DecisionContext,
      variant: PolicyVariant = PolicyVariant.Standard
  ): Either[String, Predicted] =
    decisions(gold, runRoot, cfg, ctx, Vector(variant)).map { out =>
      val rows    = out.head.map(_._1)
      val source  = PredictionSource.RedecidedFromRunRoot
      val version =
        if variant == PolicyVariant.Standard then cfg.policyVersion else variant.version
      Predicted(gold.copy(rows = rows), source, version)
    }

  /**
   * How LLM eligibility ([[Adjudication.eligible]]) of the test-split pairs changes from the
   * standard policy to `variant`. Labels are not read.
   */
  def eligibilityShift(
      gold: GoldSet,
      runRoot: Path,
      cfg: EntityResolutionConfig,
      ctx: DecisionContext,
      variant: PolicyVariant
  ): Either[String, EligibilityShift] =
    decisions(gold, runRoot, cfg, ctx, Vector(PolicyVariant.Standard, variant)).map { out =>
      val pairs = out(0).zip(out(1)).collect {
        case ((r, b), (_, a)) if r.split == Split.Test =>
          (Adjudication.eligible(b), Adjudication.eligible(a))
      }
      EligibilityShift(
        baseline = cfg.policyVersion,
        variant = variant.version,
        rows = pairs.size,
        before = pairs.count(_._1),
        after = pairs.count(_._2),
        newlyEligible = pairs.count((b, a) => !b && a),
        noLongerEligible = pairs.count((b, a) => b && !a)
      )
    }

  private def target(
      q: QueueRow,
      c: MatchCandidate,
      inputs: ReviewQueueMain.Inputs,
      cfg: EntityResolutionConfig,
      ctx: DecisionContext,
      template: PromptTemplate,
      decisionsPolicy: String
  ): Either[String, ReuseTarget] =
    if Set(c.leftId, c.rightId) != Set(q.leftId, q.rightId) then
      Left(s"pair ${q.pairId}: other records in the run")
    else
      val supp = ReviewQueueMain.supplementary(c, inputs)
      for
        d   <- MatchPolicy.decide(c, supp, cfg, ctx)
        req <- AdjudicationMain.requestOf(d, c, inputs, cfg)
      yield ReuseTarget(
        q.pairId,
        c.candidateId,
        q.leftId,
        q.rightId,
        q.labelled,
        Adjudication.eligible(d),
        req.map(AdjudicationReuse.reuseHash(template, _, decisionsPolicy))
      )

  /**
   * Every queue row (labelled or not) re-decided by `pair_id` under the configured policy.
   *
   * Each comes with its LLM eligibility and the reuse hash of its adjudication request.
   *
   * The hash is [[AdjudicationReuse.reuseHash]] with `template` and `decisionsPolicy`.
   *
   * Labels are not read.
   */
  def reuseTargets(
      gold: GoldSet,
      runRoot: Path,
      cfg: EntityResolutionConfig,
      ctx: DecisionContext,
      template: PromptTemplate,
      decisionsPolicy: String
  ): Either[String, Vector[ReuseTarget]] =
    val reader = ExportReader(runRoot)
    val wanted = gold.queue.map(_.pairId).toSet
    for
      _      <- MatchPolicy.checkConfig(cfg)
      inputs <- ReviewQueueMain.loadInputs(reader)
      found  <- candidates(reader, wanted)
      one    <- single(found, wanted)
      out    <- all(gold.queue.map { q =>
        target(q, one(q.pairId), inputs, cfg, ctx, template, decisionsPolicy)
      })
    yield out

  private def all[B](xs: Vector[Either[String, B]]): Either[String, Vector[B]] =
    xs.collectFirst { case Left(e) => e }.toLeft(xs.collect { case Right(b) => b })
