package scholarchain.entityresolution.evaluation

import java.nio.file.{Path, Paths}
import java.util.Locale
import scholarchain.core.config.ConfigLoader
import scholarchain.entityresolution.policy.DecisionContext
import scholarchain.entityresolution.review.ReviewQueueMain

/**
 * Gold-set evaluation entry point (development use by the entity-resolution owner; frozen final
 * evaluations belong to `experiment-engineer`). Usage:
 *
 * {{{
 *   entityResolution/runMain scholarchain.entityresolution.evaluation.EvaluateGoldMain \
 *     --gold <labeled full queue TSV> --provenance <queue provenance JSON> \
 *     [--predictions frozen | --predictions redecide --run-root <run root>] \
 *     [--min-precision 0.95] [--min-negative-agreement 0.95]
 * }}}
 *
 * `--predictions frozen` (the default) evaluates the queue's frozen provisional columns.
 *
 * `--predictions redecide` re-decides each gold pair by `pair_id` from the run root.
 *
 * Re-decision uses the configured policy, so a later policy is evaluated on the frozen labels.
 *
 * Output, per entity type and match path, on the test split:
 *
 *   - `WEIGHTED_*`: sampling-weighted figures, which are population estimates;
 *   - `UNWEIGHTED_*`: unweighted figures, which are not population estimates;
 *   - `STRATUM_METRICS`: unweighted figures per stratum.
 *
 * Then the calibration-split sensitivity and tuned thresholds, weighted and unweighted.
 *
 * Then the test-split false positives and false negatives with their source record IDs.
 */
object EvaluateGoldMain:
  /** Threshold grid of the sensitivity analysis: 0.05 to 0.95 in steps of 0.05. */
  val Grid: Vector[Double] =
    (1 to 19).map(i => (BigDecimal(i) * BigDecimal("0.05")).toDouble).toVector

  val NotPopulation: String = "basis=unweighted-not-population-estimates"
  val Population: String    = "basis=sampling-weighted-population-estimates"

  private def f(o: Option[Double]): String =
    o.fold("n/a")(v => String.format(Locale.ROOT, "%.4f", v))

  private def d(v: Double): String = String.format(Locale.ROOT, "%.2f", v)

  private def order(k: (scholarchain.core.MatchOutcome, GoldLabel)): (Int, Int) =
    (k._1.ordinal, k._2.ordinal)

  private def group(tag: String, m: GroupMetrics, extra: String): Vector[String] =
    val head = Vector(
      s"$tag split=test $extra",
      s"entity=${m.entityType.wire} path=${m.matchPath.wire}",
      s"labeled=${m.labeled} unsure=${m.unsure}",
      s"tp=${m.tp} fp=${m.fp} tn=${m.tn} fn=${m.fn}",
      s"precision=${f(m.precision)} recall=${f(m.recall)}",
      s"f1=${f(m.f1)} coverage=${f(m.coverage)}"
    ).mkString(" ")
    val cells = m.confusion.toVector.sortBy((k, _) => order(k)).map { (k, n) =>
      val at = s"entity=${m.entityType.wire} path=${m.matchPath.wire}"
      s"${tag}_CONFUSION $extra $at predicted=${k._1.wire} gold=${k._2.wire} count=$n"
    }
    head +: cells

  private def weightedGroup(m: WeightedGroupMetrics): Vector[String] =
    val at   = s"entity=${m.entityType.wire} path=${m.matchPath.wire}"
    val head = Vector(
      s"WEIGHTED_METRICS split=test $Population $at",
      s"rows=${m.rows} labeled=${d(m.labeled)} unsure=${d(m.unsure)}",
      s"tp=${d(m.tp)} fp=${d(m.fp)} tn=${d(m.tn)} fn=${d(m.fn)}",
      s"precision=${f(m.precision)} recall=${f(m.recall)}",
      s"f1=${f(m.f1)} coverage=${f(m.coverage)}"
    ).mkString(" ")
    val cells = m.confusion.toVector.sortBy((k, _) => order(k)).map { (k, n) =>
      val cell = s"predicted=${k._1.wire} gold=${k._2.wire}"
      s"WEIGHTED_CONFUSION $Population $at $cell weight=${d(n)}"
    }
    head +: cells

  def report(r: EvaluationReport): Vector[String] =
    val weighted   = r.weightedTestMetrics.flatMap(weightedGroup)
    val unweighted = r.testMetrics.flatMap(group("UNWEIGHTED_METRICS", _, NotPopulation))
    val strata     = r.stratumTestMetrics.flatMap { s =>
      s.metrics.flatMap(group("STRATUM_METRICS", _, s"$NotPopulation stratum=${s.stratum}"))
    }

    val wSens = r.weightedCalibrationSensitivity.map { p =>
      val at = s"entity=${p.entityType.wire} threshold=${f(Some(p.threshold))}"
      val pr = s"precision=${f(p.precision)} recall=${f(p.recall)}"
      val n  = s"tp=${d(p.tp)} fp=${d(p.fp)} fn=${d(p.fn)}"
      s"WEIGHTED_SENSITIVITY split=calibration $Population $at $n $pr"
    }

    val wTuned = r.weightedTuned.map { t =>
      s"WEIGHTED_TUNED split=calibration $Population entity=${t.entityType.wire} " +
        s"accept=${f(t.accept)} reject=${f(t.reject)}"
    }

    val sens = r.calibrationSensitivity.map { p =>
      val at = s"entity=${p.entityType.wire} threshold=${f(Some(p.threshold))}"
      val pr = s"precision=${f(p.precision)} recall=${f(p.recall)}"
      val n  = s"tp=${p.tp} fp=${p.fp} fn=${p.fn}"
      s"UNWEIGHTED_SENSITIVITY split=calibration $NotPopulation $at $n $pr"
    }

    val tuned = r.tuned.map { t =>
      s"UNWEIGHTED_TUNED split=calibration $NotPopulation entity=${t.entityType.wire} " +
        s"accept=${f(t.accept)} reject=${f(t.reject)}"
    }

    val errs = r.testErrors.map { e =>
      s"ERROR ${e.kind} entity=${e.entityType.wire} path=${e.matchPath.wire} pair=${e.pairId} " +
        s"candidate=${e.candidateId} left=${e.leftId} (${e.leftSourceRecordId}) " +
        s"right=${e.rightId} (${e.rightSourceRecordId}) score=${f(Some(e.score))}"
    }

    Vector(s"ROWS calibration=${r.calibrationRows} test=${r.testRows}") ++ weighted ++
      unweighted ++ strata ++ wSens ++ wTuned ++ sens ++ tuned ++ errs

  /** Re-decide the gold pairs from `root` under the configured policy. */
  def redecided(set: GoldSet, root: Path): Either[String, Predicted] =
    for
      cfg <- ConfigLoader
        .loadEntityResolution(sys.env)
        .left
        .map(_.map(e => s"${e.path}: ${e.message}").mkString("; "))
      id <- ReviewQueueMain.runIdentity(root)
      ctx = DecisionContext(id.runId, ReviewQueueMain.ProvisionalDecidedAt)
      p <- Predictions.redecide(set, root, cfg, ctx)
    yield p

  def main(args: Array[String]): Unit =
    def opt(flag: String): Option[String] =
      val i = args.indexOf(flag)
      if i >= 0 && i + 1 < args.length then Some(args(i + 1)) else None
    def predictions(set: GoldSet, design: SamplingDesign): Either[String, Predicted] =
      opt("--predictions").getOrElse("frozen") match
        case "frozen"   => Right(Predictions.frozen(set, design.policyVersion))
        case "redecide" => opt("--run-root").toRight("no --run-root").flatMap(redecide(set))
        case other      => Left(s"unknown --predictions '$other'")
    def redecide(set: GoldSet)(root: String): Either[String, Predicted] =
      redecided(set, Paths.get(root))
    val result = for
      gold <- opt("--gold").toRight("missing --gold <path>")
      prov <- opt("--provenance").toRight("missing --provenance <queue provenance JSON>")
      minP <- opt("--min-precision").getOrElse("0.95").toDoubleOption.toRight("bad --min-precision")
      minN <- opt("--min-negative-agreement")
        .getOrElse("0.95")
        .toDoubleOption
        .toRight("bad --min-negative-agreement")
      set       <- GoldSet.read(Paths.get(gold))
      design    <- SamplingDesign.read(Paths.get(prov))
      _         <- design.check(set)
      predicted <- predictions(set, design)
      rep       <- Evaluation.run(predicted.gold, design.weights, Grid, minP, minN)
    yield (set, predicted, design, rep)
    result match
      case Left(e) =>
        System.err.println(s"evaluation failed: $e")
        sys.exit(1)
      case Right((set, predicted, design, rep)) =>
        val source = s"source=${predicted.source.wire} policy=${predicted.policyVersion}"
        println(s"PREDICTIONS $source queue=${design.queueVersion}")
        println(s"UNLABELED rows=${set.unlabeled}")
        report(rep).foreach(println)
