package scholarchain.entityresolution.evaluation

import java.nio.file.Path
import scholarchain.core.MatchCandidate
import scholarchain.core.config.EntityResolutionConfig
import scholarchain.entityresolution.policy.{DecisionContext, MatchPolicy}
import scholarchain.entityresolution.review.{ExportReader, ReviewQueueMain, SplitRule}

/** Where the predictions of an evaluation came from. */
enum PredictionSource(val wire: String):
  /** The provisional columns frozen in the queue file when it was generated. */
  case FrozenQueueColumns extends PredictionSource("frozen-queue-columns")

  /** Each pair re-decided by `pair_id` from a run root under the given policy. */
  case RedecidedFromRunRoot extends PredictionSource("redecided-from-run-root")

/** Gold rows with the predictions they are evaluated against, and where those came from. */
final case class Predicted(gold: GoldSet, source: PredictionSource, policyVersion: String)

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
 * LLM adjudication is not applied.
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
      ctx: DecisionContext
  ): Either[String, LabeledPair] =
    val sameType = c.entityType == r.entityType
    val sameIds  = Set(c.leftId, c.rightId) == Set(r.leftId, r.rightId)
    if !(sameType && sameIds) then Left(s"pair ${r.pairId}: other records in the run")
    else
      val supp = ReviewQueueMain.supplementary(c, inputs)
      MatchPolicy.decide(c, supp, cfg, ctx).map { d =>
        r.copy(
          candidateId = c.candidateId,
          matchPath = d.path,
          score = d.score.value,
          predicted = d.outcome
        )
      }

  def redecide(
      gold: GoldSet,
      runRoot: Path,
      cfg: EntityResolutionConfig,
      ctx: DecisionContext
  ): Either[String, Predicted] =
    val reader = ExportReader(runRoot)
    val wanted = gold.rows.map(_.pairId).toSet
    for
      _      <- MatchPolicy.checkConfig(cfg)
      inputs <- ReviewQueueMain.loadInputs(reader)
      found  <- candidates(reader, wanted)
      one    <- single(found, wanted)
      rows   <- all(gold.rows.map(r => redecideRow(r, one(r.pairId), inputs, cfg, ctx)))
    yield
      val source = PredictionSource.RedecidedFromRunRoot
      Predicted(gold.copy(rows = rows), source, cfg.policyVersion)

  private def all[B](xs: Vector[Either[String, B]]): Either[String, Vector[B]] =
    xs.collectFirst { case Left(e) => e }.toLeft(xs.collect { case Right(b) => b })
