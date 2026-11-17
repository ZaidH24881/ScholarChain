package scholarchain.entityresolution.evaluation

import scholarchain.core.{MatchEntityType, MatchOutcome}
import scholarchain.entityresolution.policy.MatchPath
import scholarchain.entityresolution.review.Split

/**
 * Metrics of one (entity type, match path) group. Precision, recall, and F1 are `None` when their
 * denominator is 0. There is deliberately no metric over all groups: researcher-identity and work
 * resolution, and each match path, are reported separately.
 *
 * Definitions (gold `unsure` rows are excluded and only counted):
 *   - TP: ACCEPTED and `same`; FP: ACCEPTED and `different`;
 *   - TN: REJECTED and `different`; FN: REJECTED and `same`;
 *   - precision `TP / (TP + FP)`; recall `TP / (all same)`, so a `same` pair left UNRESOLVED or
 *     CONFLICT lowers recall; F1 their harmonic mean;
 *   - coverage: decided (ACCEPTED or REJECTED) rows / labeled rows.
 *
 * @param confusion
 *   count per (predicted outcome, gold label), unsure included
 */
final case class GroupMetrics(
    entityType: MatchEntityType,
    matchPath: MatchPath,
    labeled: Int,
    unsure: Int,
    tp: Int,
    fp: Int,
    tn: Int,
    fn: Int,
    precision: Option[Double],
    recall: Option[Double],
    f1: Option[Double],
    coverage: Option[Double],
    confusion: Map[(MatchOutcome, GoldLabel), Int]
)

/** Precision and recall of `score >= threshold` as an accept rule, for one entity type. */
final case class ThresholdPoint(
    entityType: MatchEntityType,
    threshold: Double,
    tp: Int,
    fp: Int,
    fn: Int,
    precision: Option[Double],
    recall: Option[Double],
    f1: Option[Double]
)

/** A false positive or false negative, with the IDs needed to trace it to its source records. */
final case class ErrorCase(
    kind: String,
    entityType: MatchEntityType,
    matchPath: MatchPath,
    pairId: String,
    candidateId: String,
    leftId: String,
    rightId: String,
    leftSourceRecordId: String,
    rightSourceRecordId: String,
    score: Double
)

/** Thresholds chosen on the calibration split for one entity type. */
final case class TunedThresholds(
    entityType: MatchEntityType,
    accept: Option[Double],
    reject: Option[Double]
)

/**
 * Sampling-weighted metrics of one (entity type, match path) group; see [[GroupMetrics]].
 *
 * Every count is a sum of per-split row weights ([[SamplingDesign.decidedWeights]]).
 *
 * A decided row of split `s` in stratum `h` weighs `available_h / decided_{h,s}`.
 *
 * `unsure` rows carry no weight and are not in the confusion; `unsure` is their unweighted count.
 *
 * The counts estimate the population of the strata with at least one decided row in the split.
 *
 * Any other stratum is excluded and listed in [[EvaluationReport.absentStrata]].
 *
 * `rows` is the unweighted number of rows (unsure included).
 */
final case class WeightedGroupMetrics(
    entityType: MatchEntityType,
    matchPath: MatchPath,
    rows: Int,
    labeled: Double,
    unsure: Int,
    tp: Double,
    fp: Double,
    tn: Double,
    fn: Double,
    precision: Option[Double],
    recall: Option[Double],
    f1: Option[Double],
    coverage: Option[Double],
    confusion: Map[(MatchOutcome, GoldLabel), Double]
)

/** Weighted precision and recall of `score >= threshold` as an accept rule. */
final case class WeightedThresholdPoint(
    entityType: MatchEntityType,
    threshold: Double,
    tp: Double,
    fp: Double,
    fn: Double,
    precision: Option[Double],
    recall: Option[Double],
    f1: Option[Double]
)

/** Unweighted metrics of the rows of one stratum, per entity type and match path. */
final case class StratumMetrics(stratum: String, metrics: Vector[GroupMetrics])

/**
 * @param testMetrics
 *   unweighted, per (entity type, match path): not population estimates
 * @param weightedTestMetrics
 *   test-split weighted, per (entity type, match path); see [[WeightedGroupMetrics]]
 * @param stratumTestMetrics
 *   unweighted, per stratum and (entity type, match path)
 * @param weightedCalibrationSensitivity
 *   calibration-split weighted
 * @param absentStrata
 *   strata with candidates but no row in a split; that split's estimates exclude them
 */
final case class EvaluationReport(
    testMetrics: Vector[GroupMetrics],
    calibrationSensitivity: Vector[ThresholdPoint],
    testSensitivity: Vector[ThresholdPoint],
    tuned: Vector[TunedThresholds],
    testErrors: Vector[ErrorCase],
    calibrationRows: Int,
    testRows: Int,
    weightedTestMetrics: Vector[WeightedGroupMetrics] = Vector.empty,
    stratumTestMetrics: Vector[StratumMetrics] = Vector.empty,
    weightedCalibrationSensitivity: Vector[WeightedThresholdPoint] = Vector.empty,
    weightedTuned: Vector[TunedThresholds] = Vector.empty,
    absentStrata: Vector[AbsentStratum] = Vector.empty
)

/**
 * Gold-set evaluation. It lives apart from the matching code, which never imports it (enforced by
 * the leakage-guard test), and it reads gold labels only from a caller-given file.
 *
 * Thresholds are tuned on `calibration` rows only ([[tune]] refuses any other row), and metrics,
 * sensitivity at the tuned thresholds, and error analysis are reported on `test` rows only.
 *
 * The queue is a stratified sample with unequal inclusion rates.
 *
 * Unweighted figures describe the queue mix only: they are not population estimates.
 *
 * Weighted figures weight a decided row by available / decided-in-split of its stratum.
 *
 * Unlabelled and `unsure` rows are treated as missing at random within the stratum and split.
 *
 * Test metrics use the test-split weights; calibration tuning the calibration-split weights.
 *
 * Weighted sensitivity and weighted tuning ([[tuneWeighted]]) use calibration rows only.
 */
object Evaluation:

  private def ratio(n: Int, d: Int): Option[Double] =
    if d == 0 then None else Some(n.toDouble / d.toDouble)

  private def f1(p: Option[Double], r: Option[Double]): Option[Double] =
    for x <- p; y <- r if x + y > 0 yield 2 * x * y / (x + y)

  /** Metrics per (entity type, match path), sorted by entity type and path. */
  def metrics(rows: Seq[LabeledPair]): Vector[GroupMetrics] =
    rows
      .groupBy(r => (r.entityType, r.matchPath))
      .toVector
      .sortBy((k, _) => (k._1.ordinal, k._2.ordinal))
      .map { case ((t, p), group) =>
        val sure                                  = group.filter(_.label != GoldLabel.Unsure)
        def n(o: MatchOutcome, l: GoldLabel): Int =
          sure.count(r => r.predicted == o && r.label == l)
        val tp      = n(MatchOutcome.Accepted, GoldLabel.Same)
        val fp      = n(MatchOutcome.Accepted, GoldLabel.Different)
        val tn      = n(MatchOutcome.Rejected, GoldLabel.Different)
        val fn      = n(MatchOutcome.Rejected, GoldLabel.Same)
        val same    = sure.count(_.label == GoldLabel.Same)
        val decided = sure
          .count(r => r.predicted == MatchOutcome.Accepted || r.predicted == MatchOutcome.Rejected)
        val precision = ratio(tp, tp + fp)
        val recall    = ratio(tp, same)
        val confusion = group.groupBy(r => (r.predicted, r.label)).view.mapValues(_.size).toMap
        GroupMetrics(
          t,
          p,
          sure.size,
          group.size - sure.size,
          tp,
          fp,
          tn,
          fn,
          precision,
          recall,
          f1(precision, recall),
          ratio(decided, sure.size),
          confusion
        )
      }

  /** Score-driven rows: the probabilistic and LLM paths, whose outcome depends on thresholds. */
  def scoreDriven(r: LabeledPair): Boolean =
    r.matchPath == MatchPath.Probabilistic || r.matchPath == MatchPath.LlmAdjudicated

  /** Sensitivity of an accept threshold over `grid`, per entity type, on score-driven rows. */
  def sensitivity(rows: Seq[LabeledPair], grid: Seq[Double]): Vector[ThresholdPoint] =
    val sure = rows.filter(r => r.label != GoldLabel.Unsure && scoreDriven(r))
    MatchEntityType.values.toVector.flatMap { t =>
      val typed = sure.filter(_.entityType == t)
      if typed.isEmpty then Vector.empty
      else
        grid.sorted.toVector.map { th =>
          val tp = typed.count(r => r.score >= th && r.label == GoldLabel.Same)
          val fp = typed.count(r => r.score >= th && r.label == GoldLabel.Different)
          val fn = typed.count(r => r.score < th && r.label == GoldLabel.Same)
          val p  = ratio(tp, tp + fp)
          val rc = ratio(tp, tp + fn)
          ThresholdPoint(t, th, tp, fp, fn, p, rc, f1(p, rc))
        }
    }

  /**
   * Tune thresholds on calibration rows only. Per entity type: the accept threshold is the lowest
   * grid value whose accept rule reaches `minPrecision` (most recall at that precision); the reject
   * threshold is the highest grid value below the accept threshold under which at least
   * `minNegativeAgreement` of rows are `different`. `Left` when any row is not a calibration row.
   */
  def tune(
      calibration: Seq[LabeledPair],
      grid: Seq[Double],
      minPrecision: Double,
      minNegativeAgreement: Double
  ): Either[String, Vector[TunedThresholds]] =
    if calibration.exists(_.split != Split.Calibration) then
      Left("thresholds may be tuned on calibration rows only")
    else
      val points = sensitivity(calibration, grid)
      val sure   = calibration.filter(r => r.label != GoldLabel.Unsure && scoreDriven(r))
      Right(MatchEntityType.values.toVector.flatMap { t =>
        val typed = sure.filter(_.entityType == t)
        if typed.isEmpty then None
        else
          val accept = points
            .filter(p => p.entityType == t && p.precision.exists(_ >= minPrecision) && p.tp > 0)
            .map(_.threshold)
            .minOption
          val reject = grid.sorted
            .filter(th => accept.forall(th < _))
            .filter { th =>
              val below = typed.filter(_.score < th)
              below.nonEmpty &&
              below
                .count(_.label == GoldLabel.Different)
                .toDouble / below.size >= minNegativeAgreement
            }
            .maxOption
          Some(TunedThresholds(t, accept, reject))
      })

  /** False positives (ACCEPTED, `different`) and false negatives (REJECTED, `same`). */
  def errors(rows: Seq[LabeledPair]): Vector[ErrorCase] =
    rows.toVector
      .flatMap { r =>
        val kind =
          if r.predicted == MatchOutcome.Accepted && r.label == GoldLabel.Different then Some("FP")
          else if r.predicted == MatchOutcome.Rejected && r.label == GoldLabel.Same then Some("FN")
          else None
        kind.map(k =>
          ErrorCase(
            k,
            r.entityType,
            r.matchPath,
            r.pairId,
            r.candidateId,
            r.leftId,
            r.rightId,
            r.leftSourceRecordId,
            r.rightSourceRecordId,
            r.score
          )
        )
      }
      .sortBy(e => (e.kind, e.entityType.ordinal, e.matchPath.ordinal, e.pairId))

  private def weightedRatio(n: Double, d: Double): Option[Double] =
    if d <= 0.0 then None else Some(n / d)

  /** The weight of every row, or `Left` naming a row whose stratum has no weight. */
  def rowWeights(
      rows: Seq[LabeledPair],
      weights: Map[String, Double]
  ): Either[String, LabeledPair => Double] =
    rows.find(r => !weights.get(r.stratum).exists(_ > 0.0)) match
      case Some(r) => Left(s"row ${r.pairId} is in stratum '${r.stratum}', which has no weight")
      case None    => Right(r => weights(r.stratum))

  /** Sampling-weighted metrics per (entity type, match path), sorted by entity type and path. */
  def weightedMetrics(
      rows: Seq[LabeledPair],
      weights: Map[String, Double]
  ): Either[String, Vector[WeightedGroupMetrics]] =
    // Only decided labels carry a weight; `unsure` rows are counted, never weighted.
    rowWeights(rows.filter(_.label != GoldLabel.Unsure), weights).map { w =>
      val groups = rows.groupBy(r => (r.entityType, r.matchPath)).toVector
      val sorted = groups.sortBy((k, _) => (k._1.ordinal, k._2.ordinal))
      sorted.map((k, g) => weightedGroup(k._1, k._2, g, w))
    }

  private def decided(o: MatchOutcome): Boolean =
    o == MatchOutcome.Accepted || o == MatchOutcome.Rejected

  private def weightedGroup(
      t: MatchEntityType,
      p: MatchPath,
      group: Seq[LabeledPair],
      w: LabeledPair => Double
  ): WeightedGroupMetrics =
    val sure = group.filter(_.label != GoldLabel.Unsure)

    def sum(f: LabeledPair => Boolean): Double = sure.filter(f).map(w).sum

    def n(o: MatchOutcome, l: GoldLabel): Double = sum(r => r.predicted == o && r.label == l)

    val tp        = n(MatchOutcome.Accepted, GoldLabel.Same)
    val fp        = n(MatchOutcome.Accepted, GoldLabel.Different)
    val tn        = n(MatchOutcome.Rejected, GoldLabel.Different)
    val fn        = n(MatchOutcome.Rejected, GoldLabel.Same)
    val same      = sum(_.label == GoldLabel.Same)
    val labeled   = sum(_ => true)
    val made      = sum(r => decided(r.predicted))
    val precision = weightedRatio(tp, tp + fp)
    val recall    = weightedRatio(tp, same)
    val cells     = sure.groupBy(r => (r.predicted, r.label))
    val confusion = cells.view.mapValues(_.map(w).sum).toMap
    WeightedGroupMetrics(
      t,
      p,
      group.size,
      labeled,
      group.size - sure.size,
      tp,
      fp,
      tn,
      fn,
      precision,
      recall,
      f1(precision, recall),
      weightedRatio(made, labeled),
      confusion
    )

  /** Weighted sensitivity of an accept threshold over `grid`; calibration rows only. */
  def weightedSensitivity(
      calibration: Seq[LabeledPair],
      weights: Map[String, Double],
      grid: Seq[Double]
  ): Either[String, Vector[WeightedThresholdPoint]] =
    if calibration.exists(_.split != Split.Calibration) then
      Left("weighted sensitivity uses calibration rows only")
    else
      val sure = calibration.filter(r => r.label != GoldLabel.Unsure && scoreDriven(r))
      rowWeights(sure, weights).map { w =>
        MatchEntityType.values.toVector.flatMap { t =>
          val typed = sure.filter(_.entityType == t)
          if typed.isEmpty then Vector.empty
          else
            grid.sorted.toVector.map { th =>
              def sum(f: LabeledPair => Boolean): Double = typed.filter(f).map(w).sum

              val tp = sum(r => r.score >= th && r.label == GoldLabel.Same)
              val fp = sum(r => r.score >= th && r.label == GoldLabel.Different)
              val fn = sum(r => r.score < th && r.label == GoldLabel.Same)
              val p  = weightedRatio(tp, tp + fp)
              val rc = weightedRatio(tp, tp + fn)
              WeightedThresholdPoint(t, th, tp, fp, fn, p, rc, f1(p, rc))
            }
        }
      }

  /**
   * [[tune]] with sampling weights, on calibration rows only.
   *
   * Accept: the lowest grid value whose weighted precision reaches `minPrecision`, with TP above 0.
   *
   * Reject: the highest grid value below it whose weighted `different` share reaches the minimum.
   */
  def tuneWeighted(
      calibration: Seq[LabeledPair],
      weights: Map[String, Double],
      grid: Seq[Double],
      minPrecision: Double,
      minNegativeAgreement: Double
  ): Either[String, Vector[TunedThresholds]] =
    for
      points <- weightedSensitivity(calibration, weights, grid)
      sure = calibration.filter(r => r.label != GoldLabel.Unsure && scoreDriven(r))
      w <- rowWeights(sure, weights)
    yield MatchEntityType.values.toVector.flatMap { t =>
      val typed = sure.filter(_.entityType == t)
      if typed.isEmpty then None
      else
        val accept = points
          .filter(p => p.entityType == t && p.precision.exists(_ >= minPrecision) && p.tp > 0.0)
          .map(_.threshold)
          .minOption
        val reject = grid.sorted
          .filter(th => accept.forall(th < _))
          .filter { th =>
            val below = typed.filter(_.score < th)
            val total = below.map(w).sum
            val other = below.filter(_.label == GoldLabel.Different).map(w).sum
            total > 0.0 && other / total >= minNegativeAgreement
          }
          .maxOption
        Some(TunedThresholds(t, accept, reject))
    }

  /** Unweighted metrics per stratum (each per entity type and match path), sorted by stratum. */
  def stratumMetrics(rows: Seq[LabeledPair]): Vector[StratumMetrics] =
    rows
      .groupBy(_.stratum)
      .toVector
      .sortBy(_._1)
      .map((s, group) => StratumMetrics(s, metrics(group)))

  /**
   * Tune on calibration, report on test, unweighted and sampling-weighted.
   *
   * Test rows are weighted by `weights.test`, calibration rows by `weights.calibration`.
   *
   * `Left` when a row's stratum has no weight in its split.
   *
   * The strata absent from a split are carried into the report.
   */
  def run(
      gold: GoldSet,
      weights: SplitWeights,
      grid: Seq[Double],
      minPrecision: Double,
      minNegativeAgreement: Double
  ): Either[String, EvaluationReport] =
    val calibration = gold.rows.filter(_.split == Split.Calibration)
    val test        = gold.rows.filter(_.split == Split.Test)
    val cw          = weights.calibration
    for
      tuned  <- tune(calibration, grid, minPrecision, minNegativeAgreement)
      wTest  <- weightedMetrics(test, weights.test)
      wSens  <- weightedSensitivity(calibration, cw, grid)
      wTuned <- tuneWeighted(calibration, cw, grid, minPrecision, minNegativeAgreement)
    yield EvaluationReport(
      metrics(test),
      sensitivity(calibration, grid),
      sensitivity(test, tuned.flatMap(_.accept).distinct),
      tuned,
      errors(test),
      calibration.size,
      test.size,
      wTest,
      stratumMetrics(test),
      wSens,
      wTuned,
      weights.absent
    )
