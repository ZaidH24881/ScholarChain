package scholarchain.entityresolution.evaluation

import java.nio.file.{Path, Paths}
import java.util.Locale
import scholarchain.core.config.{ConfigLoader, EntityResolutionConfig}
import scholarchain.entityresolution.adjudication.AdjudicationPrompt
import scholarchain.entityresolution.policy.{DecisionContext, MatchPath, PolicyVariant}
import scholarchain.entityresolution.review.{ReviewQueueMain, Split}

/**
 * Gold-set evaluation entry point (development use by the entity-resolution owner; frozen final
 * evaluations belong to `experiment-engineer`). Usage:
 *
 * {{{
 *   entityResolution/runMain scholarchain.entityresolution.evaluation.EvaluateGoldMain \
 *     --gold <labeled full queue TSV> --provenance <queue provenance JSON> \
 *     [--predictions frozen | --predictions redecide --run-root <run root>
 *      [--policy-variant er-v2]] \
 *     [--min-precision 0.95] [--min-negative-agreement 0.95] \
 *     [--adjudication <decisions JSONL> --adjudication-summary <summary JSON> \
 *      --adjudication-model <model ID> --adjudication-scope <scope> \
 *      [--adjudication-prompt-version <prompt version>] \
 *      [--adjudication-reuse-policy <policy of the decisions>]]
 * }}}
 *
 * The four adjudication flags go together.
 *
 * `--adjudication-prompt-version` is optional with them; see [[PromptVersionFlag]].
 *
 * Without them the output is exactly the baseline below.
 *
 * With them and `--predictions frozen`, the strict overlay ([[AdjudicationOverlay]]): the baseline
 * is printed unchanged, and then:
 *
 *   - `ADJUDICATION_OVERLAY`, then `ADJUDICATION_COUNTS` for all, labelled, and unlabelled rows;
 *   - every report line with adjudication applied, prefixed `WITH_ADJUDICATION`;
 *   - the `LLM_ADJUDICATED` path on its own, prefixed `LLM_ADJUDICATED_PATH`;
 *   - `ENTITY_TOTALS` per entity type over every path, without and with adjudication.
 *
 * With them and `--predictions redecide`, `--adjudication-reuse-policy` is required; it names the
 * policy the decisions were made under (for example `er-v2`). The reuse overlay
 * ([[AdjudicationReuse]]) then reuses a decision for a row eligible under the configured policy
 * only when the input hash, prompt, and model match. The output is the same as above, with
 * `ADJUDICATION_REUSE` and `ADJUDICATION_REUSE_COUNTS` in place of `ADJUDICATION_OVERLAY` and
 * `ADJUDICATION_COUNTS`. The policy difference is printed as `reused_across_policy=<from>-><to>`.
 *
 * `--predictions frozen` (the default) evaluates the queue's frozen provisional columns.
 *
 * `--predictions redecide` re-decides each gold pair by `pair_id` from the run root.
 *
 * Re-decision uses the configured policy (`er-v3`), so a later policy is evaluated on the frozen
 * labels.
 *
 * `--policy-variant er-v2` needs `--predictions redecide` and refuses the overlay.
 *
 * It re-decides under `er-v2` ([[PolicyVariant.ErV2]]), with the DBLP homonym rules and features,
 * and no LLM adjudication. Every output line is then prefixed `POLICY_VARIANT=er-v2`.
 *
 * A last `LLM_ELIGIBILITY_CHANGE` line counts test pairs whose LLM eligibility changed from the
 * configured policy (`baseline_policy`) to the variant.
 *
 * Output, first, the `ASSUMPTION` line: unlabelled and `unsure` rows are missing at random within
 * each stratum (labelling followed `pair_id` order).
 *
 * Then `LABEL_COVERAGE` per split and stratum, and `LABEL_COVERAGE_TOTAL` per split and overall.
 *
 * Then `STRATUM_ABSENT_IN_SPLIT ... reason=no-decided-labels` for each stratum with candidates but
 * no decided (`same` or `different`) row in a split.
 *
 * That split's weighted figures exclude the stratum's population.
 *
 * Then, per entity type and match path, on the test split:
 *
 *   - `WEIGHTED_*`: weighted by available / decided-in-test, over the strata with a decided test
 *     row;
 *   - `UNWEIGHTED_*`: unweighted figures, which are not population estimates;
 *   - `STRATUM_METRICS`: unweighted figures per stratum.
 *
 * Then the calibration-split sensitivity and tuned thresholds, weighted and unweighted.
 *
 * The weighted ones use available / decided-in-calibration.
 *
 * Then the test-split false positives and false negatives with their source record IDs.
 */
object EvaluateGoldMain:
  /** Threshold grid of the sensitivity analysis: 0.05 to 0.95 in steps of 0.05. */
  val Grid: Vector[Double] =
    (1 to 19).map(i => (BigDecimal(i) * BigDecimal("0.05")).toDouble).toVector

  val NotPopulation: String = "basis=unweighted-not-population-estimates"
  val Population: String    = "basis=per-split-sampling-weighted-estimates"

  /** Marker of a stratum whose population a split's weighted estimate cannot represent. */
  val AbsentInSplit: String = "STRATUM_ABSENT_IN_SPLIT"

  val Excluded: String = "estimate=excludes-this-stratum-population"

  def absentLine(a: AbsentStratum): String =
    val reason = a.reason.fold("")(r => s" reason=$r")
    s"$AbsentInSplit split=${a.split.wire} stratum=${a.stratum} available=${a.available} " +
      s"$Excluded$reason"

  /** The missingness assumption behind the decided-label weights (rulings-14). */
  val Assumption: String =
    "ASSUMPTION missing-labels=missing-at-random-within-stratum-and-split " +
      "unlabelled and unsure rows are treated as missing at random within each stratum; " +
      "weights are available / decided-in-split; labelling followed pair_id order, " +
      "which is random with respect to strata and split"

  private def counts(c: LabelCoverage): String =
    s"selected=${c.selected} labelled=${c.labelled} same=${c.same} different=${c.different} " +
      s"unsure=${c.unsure} unlabelled=${c.unlabelled} decided=${c.decided}"

  /**
   * Label coverage per split and stratum, then per-split totals, then the total of both splits.
   */
  def coverageLines(cov: Vector[LabelCoverage]): Vector[String] =
    val rows = cov.map { c =>
      val sp = c.split.fold("all")(_.wire)
      s"LABEL_COVERAGE split=$sp stratum=${c.stratum} ${counts(c)}"
    }
    def total(name: String, cs: Vector[LabelCoverage]): String =
      val zero = LabelCoverage("", None, 0, 0, 0, 0)
      s"LABEL_COVERAGE_TOTAL split=$name ${counts(cs.foldLeft(zero)(_ + _))}"
    val perSplit = Split.values.toVector.map(sp => total(sp.wire, cov.filter(_.split.contains(sp))))
    rows ++ perSplit :+ total("all", cov)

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
      s"rows=${m.rows} labeled=${d(m.labeled)} unsure_unweighted=${m.unsure}",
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

    val absent = r.absentStrata.map(absentLine)

    Vector(s"ROWS calibration=${r.calibrationRows} test=${r.testRows}") ++ absent ++ weighted ++
      unweighted ++ strata ++ wSens ++ wTuned ++ sens ++ tuned ++ errs

  /** The configured policy and the decision context of run root `root`. */
  private def setup(root: Path): Either[String, (EntityResolutionConfig, DecisionContext)] =
    for
      cfg <- ConfigLoader
        .loadEntityResolution(sys.env)
        .left
        .map(_.map(e => s"${e.path}: ${e.message}").mkString("; "))
      id <- ReviewQueueMain.runIdentity(root)
    yield (cfg, DecisionContext(id.runId, ReviewQueueMain.ProvisionalDecidedAt))

  /** Re-decide the gold pairs from `root` under the configured policy, or under `variant`. */
  def redecided(
      set: GoldSet,
      root: Path,
      variant: PolicyVariant = PolicyVariant.Standard
  ): Either[String, Predicted] =
    setup(root).flatMap((cfg, ctx) => Predictions.redecide(set, root, cfg, ctx, variant))

  /** The change of LLM eligibility on the test split from the configured policy to `variant`. */
  def eligibilityShift(
      set: GoldSet,
      root: Path,
      variant: PolicyVariant
  ): Either[String, EligibilityShift] =
    setup(root).flatMap((cfg, ctx) => Predictions.eligibilityShift(set, root, cfg, ctx, variant))

  /** Selects an evaluation-only policy variant; needs `--predictions redecide`, no overlay. */
  val PolicyVariantFlag: String = "--policy-variant"

  /** Prefix of every output line of a variant run: `POLICY_VARIANT=<variant policy version>`. */
  def variantTag(v: PolicyVariant): String = s"POLICY_VARIANT=${v.version}"

  // Refused with the adjudication overlay (its decisions were made under the standard policy's LLM
  // eligibility) and without `--predictions redecide`.
  /** The variant named by [[PolicyVariantFlag]]; `Standard` when the flag is absent. */
  def policyVariant(
      args: Array[String],
      mode: String,
      overlay: Boolean
  ): Either[String, PolicyVariant] =
    val i = args.indexOf(PolicyVariantFlag)
    if i < 0 then Right(PolicyVariant.Standard)
    else if i + 1 >= args.length then Left(s"$PolicyVariantFlag needs a value")
    else if overlay then
      Left(
        s"$PolicyVariantFlag cannot be combined with the adjudication overlay: " +
          "the adjudication decisions were made under the standard policy's LLM eligibility"
      )
    else if mode != "redecide" then Left(s"$PolicyVariantFlag needs --predictions redecide")
    else PolicyVariant.byName(args(i + 1))

  /** The eligibility-change line of a variant run (test split, labels not read). */
  def eligibilityLine(s: EligibilityShift): String =
    s"LLM_ELIGIBILITY_CHANGE split=test baseline_policy=${s.baseline} " +
      s"variant_policy=${s.variant} rows=${s.rows} eligible_baseline=${s.before} " +
      s"eligible_variant=${s.after} newly_eligible=${s.newlyEligible} " +
      s"no_longer_eligible=${s.noLongerEligible}"

  /** The adjudication-overlay flags; all four or none. */
  val AdjudicationFlags: Vector[String] = Vector(
    "--adjudication",
    "--adjudication-summary",
    "--adjudication-model",
    "--adjudication-scope"
  )

  /** With the overlay and `--predictions redecide`: the policy the decisions were made under. */
  val ReusePolicyFlag: String = "--adjudication-reuse-policy"

  /** Optional with the overlay: the prompt version of the run; default the current one. */
  val PromptVersionFlag: String = "--adjudication-prompt-version"

  /** The value of [[PromptVersionFlag]], or the current version when it is absent. */
  def promptVersion(args: Array[String], overlay: Boolean): Either[String, String] =
    val i = args.indexOf(PromptVersionFlag)
    if i < 0 then Right(AdjudicationPrompt.Version)
    else if !overlay then Left(s"$PromptVersionFlag applies to the adjudication overlay only")
    else if i + 1 >= args.length then Left(s"$PromptVersionFlag needs a value")
    else AdjudicationPrompt.byVersion(args(i + 1)).map(_.version)

  /** Prefix of every with-adjudication report line. */
  val WithAdjudication: String = "WITH_ADJUDICATION"

  /** Prefix of the lines of the `LLM_ADJUDICATED` path on its own. */
  val LlmPath: String = "LLM_ADJUDICATED_PATH"

  private def countLine(rows: String, c: OverlayCounts): String =
    s"ADJUDICATION_COUNTS rows=$rows decisions=${c.decisions} accept=${c.accept} " +
      s"reject=${c.reject} abstain=${c.abstain} abstain_invalid=${c.invalid} " +
      s"failed=${c.failed} no_decision=${c.noDecision}"

  /** The overlay's header and counts over all, labelled, and unlabelled eligible rows. */
  def overlayLines(e: AdjudicationExpectation, o: OverlayResult): Vector[String] =
    Vector(
      s"ADJUDICATION_OVERLAY scope=${e.scope} model=${e.modelId} policy=${e.policyVersion} " +
        s"prompt=${e.promptVersion} mapping=accept:ACCEPTED/LLM_ADJUDICATED," +
        "reject:REJECTED/LLM_ADJUDICATED,abstain-or-invalid:UNRESOLVED/LLM_ADJUDICATED," +
        "failed-or-no-decision:unchanged",
      countLine("all", o.all),
      countLine("labelled", o.labelled),
      countLine("unlabelled", o.unlabelled)
    )

  /** The `LLM_ADJUDICATED` path on its own, test split, weighted then unweighted. */
  def llmPathLines(r: EvaluationReport): Vector[String] =
    val llm        = MatchPath.LlmAdjudicated
    val weighted   = r.weightedTestMetrics.filter(_.matchPath == llm).flatMap(weightedGroup)
    val unweighted = r.testMetrics
      .filter(_.matchPath == llm)
      .flatMap(group("UNWEIGHTED_METRICS", _, NotPopulation))
    val all = weighted ++ unweighted
    if all.isEmpty then Vector(s"$LlmPath split=test rows=0")
    else all.map(l => s"$LlmPath $l")

  /** Per-entity totals over every path, test split; precision and recall stay separate. */
  def totalLines(variant: String, basis: String, ts: Vector[EntityTotals]): Vector[String] =
    ts.map { t =>
      Vector(
        s"ENTITY_TOTALS variant=$variant split=test $basis entity=${t.entityType.wire}",
        "paths=all",
        s"rows=${t.rows} labeled=${d(t.labeled)} unsure=${t.unsure}",
        s"tp=${d(t.tp)} fp=${d(t.fp)} tn=${d(t.tn)} fn=${d(t.fn)}",
        s"precision=${f(t.precision)} recall=${f(t.recall)}",
        s"f1=${f(t.f1)} coverage=${f(t.coverage)}"
      ).mkString(" ")
    }

  private def totals(
      variant: String,
      gold: GoldSet,
      w: SplitWeights
  ): Either[String, Vector[String]] =
    val test  = gold.rows.filter(_.split == Split.Test)
    val plain = AdjudicationOverlay.unweightedTotals(test)
    AdjudicationOverlay.weightedTotals(test, w.test).map { wt =>
      totalLines(variant, Population, wt) ++ totalLines(variant, NotPopulation, plain)
    }

  /** Run the evaluation; the lines to print, or the reason for refusing. */
  def run(args: Array[String]): Either[String, Vector[String]] =
    def opt(flag: String): Option[String] =
      val i = args.indexOf(flag)
      if i >= 0 && i + 1 < args.length then Some(args(i + 1)) else None

    val mode    = opt("--predictions").getOrElse("frozen")
    val present = AdjudicationFlags.filter(args.contains)

    def predictions(
        set: GoldSet,
        design: SamplingDesign,
        variant: PolicyVariant
    ): Either[String, Predicted] =
      mode match
        case "frozen"   => Right(Predictions.frozen(set, design.policyVersion))
        case "redecide" => opt("--run-root").toRight("no --run-root").flatMap(redo(set, variant))
        case other      => Left(s"unknown --predictions '$other'")
    def redo(set: GoldSet, variant: PolicyVariant)(root: String): Either[String, Predicted] =
      redecided(set, Paths.get(root), variant)

    // A variant run's eligibility line; nothing for the standard policy.
    def shift(set: GoldSet, variant: PolicyVariant): Either[String, Vector[String]] =
      if variant == PolicyVariant.Standard then NoLines
      else opt("--run-root").toRight("no --run-root").flatMap(lines(set, variant))
    def lines(set: GoldSet, v: PolicyVariant)(root: String): Either[String, Vector[String]] =
      eligibilityShift(set, Paths.get(root), v).map(s => Vector(eligibilityLine(s)))

    val reuseFlag = args.contains(ReusePolicyFlag)
    val reuse     = opt(ReusePolicyFlag)
    val overlay   =
      if present.isEmpty then
        if reuseFlag then Left(s"$ReusePolicyFlag applies to the adjudication overlay only")
        else Right(None)
      else
        val missing = AdjudicationFlags.filter(fl => opt(fl).isEmpty)
        if missing.nonEmpty then
          Left(s"the adjudication overlay needs ${missing.mkString(", ")} with a value")
        else if mode == "frozen" && reuseFlag then
          Left(s"$ReusePolicyFlag needs --predictions redecide")
        else if mode == "redecide" && reuseFlag && reuse.isEmpty then
          Left(s"$ReusePolicyFlag needs a value")
        else if mode != "frozen" && reuse.isEmpty then
          Left(
            "the adjudication overlay applies to frozen predictions only, unless " +
              s"$ReusePolicyFlag names the decisions' policy with --predictions redecide"
          )
        else Right(Some(AdjudicationFlags.map(fl => opt(fl).get)))

    // The strict overlay for frozen predictions; the reuse overlay for re-decided ones.
    def withAdjudication(
        predicted: Predicted,
        weights: SplitWeights,
        minP: Double,
        minN: Double,
        v: Vector[String],
        prompt: String
    ): Either[String, Vector[String]] =
      reuse match
        case None       => withFlags(predicted, weights, minP, minN, v, prompt)
        case Some(from) =>
          for
            root <- opt("--run-root").toRight("no --run-root")
            out  <- withReuse(predicted, weights, minP, minN, v, prompt, from, Paths.get(root))
          yield out

    for
      pvar <- policyVariant(args, mode, present.nonEmpty)
      ov   <- overlay
      pv   <- promptVersion(args, present.nonEmpty)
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
      predicted <- predictions(set, design, pvar)
      weights = design.decidedWeights(set)
      rep <- Evaluation.run(predicted.gold, weights, Grid, minP, minN)
      baseline = baselineLines(set, predicted, design, rep)
      extra <- ov.fold(NoLines)(v => withAdjudication(predicted, weights, minP, minN, v, pv))
      delta <- shift(set, pvar)
    yield labelled(pvar, baseline ++ extra ++ delta)

  /** A variant run's lines, each prefixed with [[variantTag]]; standard runs are unchanged. */
  def labelled(variant: PolicyVariant, lines: Vector[String]): Vector[String] =
    if variant == PolicyVariant.Standard then lines
    else lines.map(l => s"${variantTag(variant)} $l")

  private val NoLines: Either[String, Vector[String]] = Right(Vector.empty)

  /** The overlay from the flag values, in [[AdjudicationFlags]] order. */
  private def withFlags(
      predicted: Predicted,
      weights: SplitWeights,
      minP: Double,
      minN: Double,
      v: Vector[String],
      prompt: String
  ): Either[String, Vector[String]] =
    val expected = AdjudicationExpectation(v(3), v(2), predicted.policyVersion, prompt)
    adjudicated(predicted, weights, minP, minN, expected, Paths.get(v(0)), Paths.get(v(1)))

  private def baselineLines(
      set: GoldSet,
      predicted: Predicted,
      design: SamplingDesign,
      rep: EvaluationReport
  ): Vector[String] =
    val source = s"source=${predicted.source.wire} policy=${predicted.policyVersion}"
    Vector(
      s"PREDICTIONS $source queue=${design.queueVersion}",
      s"UNLABELED rows=${set.unlabeled}",
      Assumption
    ) ++ coverageLines(design.coverage(set)) ++ report(rep)

  /** The overlay's lines, printed after the unchanged baseline. */
  def adjudicated(
      predicted: Predicted,
      weights: SplitWeights,
      minP: Double,
      minN: Double,
      expected: AdjudicationExpectation,
      decisionsPath: Path,
      summaryPath: Path
  ): Either[String, Vector[String]] =
    for
      summary   <- AdjudicationOverlay.readSummary(summaryPath)
      _         <- AdjudicationOverlay.checkSummary(summary, expected)
      decisions <- AdjudicationOverlay.readDecisions(decisionsPath)
      o         <- AdjudicationOverlay.overlay(predicted.gold, decisions, expected)
      rep       <- Evaluation.run(o.gold, weights, Grid, minP, minN)
      before    <- totals("without-adjudication", predicted.gold, weights)
      after     <- totals("with-adjudication", o.gold, weights)
    yield overlayLines(expected, o) ++ withLines(rep) ++ before ++ after

  private def reuseCountLine(rows: String, c: ReuseCounts): String =
    s"ADJUDICATION_REUSE_COUNTS rows=$rows reused=${c.reused} accept=${c.accept} " +
      s"reject=${c.reject} abstain=${c.abstain} abstain_invalid=${c.invalid} " +
      s"evidence_mismatch=${c.evidenceMismatch} key_mismatch=${c.keyMismatch} " +
      s"failed=${c.failed} no_decision=${c.noDecision} " +
      s"no_matching_decision=${c.noMatchingDecision} ineligible_ignored=${c.ineligibleIgnored}"

  /**
   * The reuse overlay's header and counts over all, labelled, and unlabelled queue rows. `e` names
   * the decisions' policy; `current` is the policy the rows were re-decided under.
   */
  def reuseLines(e: AdjudicationExpectation, current: String, o: ReuseResult): Vector[String] =
    Vector(
      s"ADJUDICATION_REUSE scope=${e.scope} model=${e.modelId} prompt=${e.promptVersion} " +
        s"decisions_policy=${e.policyVersion} policy=$current " +
        s"reused_across_policy=${e.policyVersion}->$current " +
        "match=eligible-under-policy+model+prompt+input-hash " +
        s"input_hash=request-with-policyVersion-${e.policyVersion} " +
        "mapping=accept:ACCEPTED/LLM_ADJUDICATED,reject:REJECTED/LLM_ADJUDICATED," +
        "abstain-or-invalid:UNRESOLVED/LLM_ADJUDICATED,no-matching-decision:unchanged," +
        "ineligible:ignored",
      reuseCountLine("all", o.all),
      reuseCountLine("labelled", o.labelled),
      reuseCountLine("unlabelled", o.unlabelled)
    )

  /** The reuse overlay of re-decided `predicted`, from the flag values and run root `root`. */
  private def withReuse(
      predicted: Predicted,
      weights: SplitWeights,
      minP: Double,
      minN: Double,
      v: Vector[String],
      prompt: String,
      decisionsPolicy: String,
      root: Path
  ): Either[String, Vector[String]] =
    val expected = AdjudicationExpectation(v(3), v(2), decisionsPolicy, prompt)
    for
      template  <- AdjudicationPrompt.byVersion(prompt)
      summary   <- AdjudicationOverlay.readSummary(Paths.get(v(1)))
      _         <- AdjudicationOverlay.checkSummary(summary, expected)
      decisions <- AdjudicationOverlay.readDecisions(Paths.get(v(0)))
      cc        <- setup(root)
      targets   <-
        Predictions.reuseTargets(predicted.gold, root, cc._1, cc._2, template, decisionsPolicy)
      o      <- AdjudicationReuse.overlay(predicted.gold, targets, decisions, expected)
      rep    <- Evaluation.run(o.gold, weights, Grid, minP, minN)
      before <- totals("without-adjudication", predicted.gold, weights)
      after  <- totals("with-adjudication", o.gold, weights)
    yield reuseLines(expected, predicted.policyVersion, o) ++ withLines(rep) ++ before ++ after

  private def withLines(rep: EvaluationReport): Vector[String] =
    report(rep).map(l => s"$WithAdjudication $l") ++ llmPathLines(rep)

  def main(args: Array[String]): Unit =
    run(args) match
      case Left(e) =>
        System.err.println(s"evaluation failed: $e")
        sys.exit(1)
      case Right(lines) => lines.foreach(println)
