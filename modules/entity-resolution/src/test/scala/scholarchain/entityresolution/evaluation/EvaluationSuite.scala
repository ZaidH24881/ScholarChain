package scholarchain.entityresolution.evaluation

import scholarchain.core.{MatchEntityType, MatchOutcome}
import scholarchain.entityresolution.policy.MatchPath
import scholarchain.entityresolution.review.{ReviewQueue, Split, SplitRule}

/**
 * SYNTHETIC FIXTURE LABELS. Every label in this suite is invented inside the test to exercise the
 * harness. None of them is a gold label, and none comes from or goes to a gold file.
 */
class EvaluationSuite extends munit.FunSuite:

  private var n = 0
  private def row(
      t: MatchEntityType,
      path: MatchPath,
      predicted: MatchOutcome,
      label: GoldLabel,
      split: Split = Split.Test,
      score: Double = 0.5,
      stratum: String = "S_ONE"
  ): LabeledPair =
    n += 1
    LabeledPair(
      f"erp:synthetic$n%04d",
      f"mc:synthetic$n%04d",
      t,
      split,
      path,
      score,
      predicted,
      label,
      s"left-$n",
      s"right-$n",
      s"conf/synthetic/L$n",
      s"conf/synthetic/R$n",
      stratum
    )

  private def ok[A](e: Either[String, A]): A = e.fold(x => fail(x), identity)

  import MatchEntityType.{AuthorMention as AM, Work as WK}
  import MatchOutcome.*
  import GoldLabel.*
  import MatchPath.*

  private val Unit1 = Map("S_ONE" -> 1.0)

  test("metrics are separate per entity type and match path, with confusion and coverage") {
    val rows = Vector(
      row(AM, Probabilistic, Accepted, Same),
      row(AM, Probabilistic, Accepted, Same),
      row(AM, Probabilistic, Accepted, Different),
      row(AM, Probabilistic, Rejected, Same),
      row(AM, Probabilistic, Rejected, Different),
      row(AM, Probabilistic, Unresolved, Same),
      row(AM, Probabilistic, Unresolved, Unsure),
      row(AM, ExactId, Accepted, Same),
      row(WK, Probabilistic, Accepted, Different)
    )
    val m = Evaluation.metrics(rows)
    assertEquals(
      m.map(g => (g.entityType, g.matchPath)),
      Vector((AM, ExactId), (AM, Probabilistic), (WK, Probabilistic))
    )
    val p = m(1)
    assertEquals((p.tp, p.fp, p.tn, p.fn), (2, 1, 1, 1))
    assertEquals((p.labeled, p.unsure), (6, 1))
    assertEqualsDouble(p.precision.get, 2.0 / 3.0, 1e-12)
    assertEqualsDouble(
      p.recall.get,
      2.0 / 4.0,
      1e-12
    ) // the unresolved `same` row counts against recall
    assertEqualsDouble(p.f1.get, 2 * (2.0 / 3) * 0.5 / (2.0 / 3 + 0.5), 1e-12)
    assertEqualsDouble(p.coverage.get, 5.0 / 6.0, 1e-12)
    assertEquals(p.confusion((Unresolved, Unsure)), 1)
    assertEquals(p.confusion((Accepted, Same)), 2)
    val w = m(2)
    assertEquals(w.precision, Some(0.0))
    assertEquals(w.recall, None)

    // With unit weights the weighted figures equal the unweighted ones.
    val wm = ok(Evaluation.weightedMetrics(rows, Unit1))
    assertEquals(wm.map(_.matchPath), m.map(_.matchPath))
    assertEquals(wm(1).precision, p.precision)
    assertEquals(wm(1).recall, p.recall)
    assertEquals(wm(1).coverage, p.coverage)
  }

  test("sampling weights change precision, recall, confusion, and coverage estimates") {
    // Stratum A was sampled at 10 of 1000 (weight 100), stratum B at 50 of 50 (weight 1).
    val weights = Map("A" -> 100.0, "B" -> 1.0)
    val rows    = Vector(
      row(AM, Probabilistic, Accepted, Same, stratum = "A"),
      row(AM, Probabilistic, Rejected, Same, stratum = "A"),
      row(AM, Probabilistic, Unresolved, Different, stratum = "A"),
      row(AM, Probabilistic, Accepted, Same, stratum = "B"),
      row(AM, Probabilistic, Accepted, Same, stratum = "B"),
      row(AM, Probabilistic, Accepted, Same, stratum = "B"),
      row(AM, Probabilistic, Accepted, Same, stratum = "B"),
      row(AM, Probabilistic, Accepted, Different, stratum = "B")
    )
    val u = Evaluation.metrics(rows).head
    val w = ok(Evaluation.weightedMetrics(rows, weights)).head
    assertEqualsDouble(u.precision.get, 5.0 / 6.0, 1e-12)
    assertEqualsDouble(u.recall.get, 5.0 / 6.0, 1e-12)
    assertEqualsDouble(u.coverage.get, 7.0 / 8.0, 1e-12)
    assertEqualsDouble(w.precision.get, 104.0 / 105.0, 1e-12)
    assertEqualsDouble(w.recall.get, 104.0 / 204.0, 1e-12)
    assertEqualsDouble(w.coverage.get, 205.0 / 305.0, 1e-12)
    assertEqualsDouble(w.confusion((Rejected, Same)), 100.0, 1e-12)
    assertEqualsDouble(w.confusion((Accepted, Same)), 104.0, 1e-12)
    assertEquals(w.rows, 8)
    assertNotEquals(w.recall, u.recall)
    // A row whose stratum has no weight is refused, never weighted as 1.
    assert(Evaluation.weightedMetrics(rows, Map("A" -> 100.0)).isLeft)
  }

  test("weighted tuning and sensitivity use calibration rows only and differ from unweighted") {
    def c(l: GoldLabel, score: Double, s: String): LabeledPair =
      row(AM, Probabilistic, Unresolved, l, Split.Calibration, score, s)
    val many    = Vector.fill(20)(c(Same, 0.66, "B"))
    val cal     = many ++ Vector(c(Different, 0.66, "A"), c(Same, 0.90, "B"))
    val weights = Map("A" -> 100.0, "B" -> 1.0)
    val grid    = EvaluateGoldMain.Grid
    val u       = ok(Evaluation.tune(cal, grid, 0.95, 0.95))
    val w       = ok(Evaluation.tuneWeighted(cal, weights, grid, 0.95, 0.95))
    // Unweighted: 21 of 22 rows at or above 0.05 are `same` (0.955). Weighted: 21 / 121.
    assertEqualsDouble(u.head.accept.get, 0.05, 1e-9)
    assertEqualsDouble(w.head.accept.get, 0.70, 1e-9)
    val test = row(AM, Probabilistic, Accepted, Same, Split.Test, 0.9, "B")
    assert(Evaluation.tuneWeighted(cal :+ test, weights, grid, 0.95, 0.95).isLeft)
    assert(Evaluation.weightedSensitivity(cal :+ test, weights, grid).isLeft)
    val pts = ok(Evaluation.weightedSensitivity(cal, weights, Vector(0.5)))
    assertEquals(pts.map(p => (p.tp, p.fp, p.fn)), Vector((21.0, 100.0, 0.0)))
  }

  test("tuning refuses test rows; reporting uses only test rows") {
    val cal = Vector(
      row(AM, Probabilistic, Unresolved, Same, Split.Calibration, 0.90),
      row(AM, Probabilistic, Unresolved, Same, Split.Calibration, 0.80),
      row(AM, Probabilistic, Unresolved, Different, Split.Calibration, 0.60),
      row(AM, Probabilistic, Unresolved, Different, Split.Calibration, 0.20)
    )
    val test = Vector(
      // Would pull the accept threshold down to 0.30 if it leaked into tuning.
      row(AM, Probabilistic, Accepted, Same, Split.Test, 0.30),
      row(AM, Probabilistic, Accepted, Different, Split.Test, 0.85)
    )
    val grid = EvaluateGoldMain.Grid
    assert(Evaluation.tune(cal ++ test, grid, 0.95, 0.95).isLeft)
    val tuned = Evaluation.tune(cal, grid, 0.95, 0.95).fold(e => fail(e), identity)
    assertEquals(tuned.size, 1)
    assertEqualsDouble(tuned.head.accept.get, 0.65, 1e-9)
    assertEqualsDouble(tuned.head.reject.get, 0.60, 1e-9)

    val unit   = SplitWeights(Unit1, Unit1)
    val report = ok(Evaluation.run(GoldSet(cal ++ test, 0), unit, grid, 0.95, 0.95))
    assertEquals(report.testRows, 2)
    assertEquals(report.calibrationRows, 4)
    assertEquals(report.testMetrics.map(_.labeled).sum, 2)
    assertEquals(report.weightedTestMetrics.map(_.rows).sum, 2)
    assertEquals(report.stratumTestMetrics.map(_.stratum), Vector("S_ONE"))
    assertEquals(report.tuned, tuned)
    assertEquals(report.weightedTuned, tuned)
    assertEquals(report.testErrors.map(_.kind), Vector("FP"))
    assertEquals(report.testErrors.head.leftSourceRecordId, test(1).leftSourceRecordId)

    val lines      = EvaluateGoldMain.report(report)
    val weighted   = lines.filter(_.startsWith("WEIGHTED_METRICS split=test"))
    val unweighted = lines.filter(_.startsWith("UNWEIGHTED_"))
    val strata     = lines.filter(_.startsWith("STRATUM_"))
    val np         = EvaluateGoldMain.NotPopulation
    assert(weighted.nonEmpty && weighted.forall(_.contains(EvaluateGoldMain.Population)))
    assert(unweighted.nonEmpty && unweighted.forall(_.contains(np)))
    assert(strata.nonEmpty && strata.forall(_.contains(np)))
  }

  test("per-stratum figures are reported separately and unweighted") {
    val rows = Vector(
      row(AM, Probabilistic, Accepted, Same, stratum = "R_X"),
      row(AM, ExactId, Accepted, Different, stratum = "R_X"),
      row(AM, Probabilistic, Rejected, Same, stratum = "R_Y")
    )
    val s = Evaluation.stratumMetrics(rows)
    assertEquals(s.map(_.stratum), Vector("R_X", "R_Y"))
    assertEquals(s.head.metrics.map(_.matchPath), Vector(ExactId, Probabilistic))
    assertEquals(s(1).metrics.map(m => (m.tp, m.fn)), Vector((0, 1)))
  }

  test("threshold sensitivity is per entity type and ignores exact and deterministic paths") {
    val rows = Vector(
      row(AM, Probabilistic, Unresolved, Same, score = 0.9),
      row(AM, LlmAdjudicated, Accepted, Different, score = 0.7),
      row(AM, ExactId, Accepted, Different, score = 0.1),
      row(WK, Probabilistic, Rejected, Same, score = 0.2)
    )
    val pts = Evaluation.sensitivity(rows, Vector(0.5, 0.8))
    val am  = pts.filter(_.entityType == AM)
    assertEquals(
      am.map(p => (p.threshold, p.tp, p.fp, p.fn)),
      Vector((0.5, 1, 1, 0), (0.8, 1, 0, 0))
    )
    assertEquals(pts.filter(_.entityType == WK).map(_.fn), Vector(1, 1))
  }

  test("error analysis lists false positives and false negatives with source record IDs") {
    val rows = Vector(
      row(AM, Probabilistic, Accepted, Different),
      row(WK, ExactId, Rejected, Same),
      row(AM, Probabilistic, Accepted, Same),
      row(AM, Probabilistic, Unresolved, Same)
    )
    val e = Evaluation.errors(rows)
    assertEquals(e.map(x => (x.kind, x.entityType)), Vector(("FN", WK), ("FP", AM)))
    assert(e.forall(x => x.leftSourceRecordId.startsWith("conf/synthetic/")))
  }

  /** A pair ID whose `er-split-v1` split is `split`. */
  private def pidWith(split: Split): String =
    Iterator.from(0).map(i => s"erp:fixture$i").find(SplitRule.assign(_) == split).get

  private def goldLine(pid: String, label: String, split: String, stratum: String = "W_X") =
    ReviewQueue.Columns
      .map {
        case "pair_id"               => pid
        case "candidate_id"          => "mc:1"
        case "split"                 => split
        case "stratum"               => stratum
        case "entity_type"           => "WORK"
        case "match_path"            => "PROBABILISTIC"
        case "score"                 => "0.700000"
        case "provisional_outcome"   => "UNRESOLVED"
        case ReviewQueue.LabelColumn => label
        case _                       => "x"
      }
      .mkString("\t")

  private val header = ReviewQueue.Columns.mkString("\t")

  private def gold(lines: String*): Either[String, GoldSet] =
    GoldSet.parse((header +: lines).mkString("\n") + "\n")

  test("gold files: labeled rows are parsed, unlabeled rows are counted, bad labels fail") {
    val t   = pidWith(Split.Test)
    val c   = pidWith(Split.Calibration)
    val set = ok(gold(goldLine(t, "same", "test"), goldLine(c, "", "calibration")))
    assertEquals(set.unlabeled, 1)
    assertEquals(
      set.rows.map(r => (r.label, r.split, r.entityType, r.stratum)),
      Vector((Same, Split.Test, WK, "W_X"))
    )
    assertEquals(set.strataRows, Map("W_X" -> 2))
    assert(gold(goldLine(t, "maybe", "test")).isLeft)
    assert(GoldSet.parse("pair_id\tlabel\n").isLeft)
  }

  test("gold files: the split is recomputed from pair_id and a disagreeing cell is refused") {
    // Labeled or not, a row whose split cell is not er-split-v1 of its pair ID is refused.
    val t    = pidWith(Split.Test)
    val c    = pidWith(Split.Calibration)
    val bad1 = gold(goldLine(t, "same", "calibration"))
    val bad2 = gold(goldLine(c, "", "test"))
    assert(bad1.left.exists(_.contains("disagrees with er-split-v1")), bad1.toString)
    assert(bad2.left.exists(_.contains("disagrees with er-split-v1")), bad2.toString)
    val dup = gold(goldLine(t, "same", "test"), goldLine(t, "", "test"))
    assert(dup.left.exists(_.contains("duplicate pair_id")), dup.toString)
  }

  private def entry(s: String, a: Int, n: Int, c: Int, t: Int): ujson.Value =
    ujson.Obj(
      "stratum"     -> s,
      "available"   -> ujson.Num(a),
      "selected"    -> ujson.Num(n),
      "calibration" -> ujson.Num(c),
      "test"        -> ujson.Num(t)
    )

  private def designOf(entries: ujson.Value*): SamplingDesign =
    val obj = ujson.Obj("queueVersion" -> "er-review-queue-v4", "strata" -> ujson.Arr(entries*))
    ok(SamplingDesign.parse(ujson.write(obj)))

  test("sampling design: weights come from the provenance and must match the gold file") {
    val design = designOf(entry("W_X", 30, 2, 1, 1), entry("W_EMPTY", 0, 0, 0, 0))
    // One row in each split: each split's row stands for all 30 candidates of the stratum.
    assertEquals(design.splitWeights.test, Map("W_X" -> 30.0))
    assertEquals(design.splitWeights.calibration, Map("W_X" -> 30.0))
    assertEquals(design.splitWeights.absent, Vector.empty)
    assertEquals(design.queueVersion, "er-review-queue-v4")
    val t     = pidWith(Split.Test)
    val c     = pidWith(Split.Calibration)
    val two   = ok(gold(goldLine(t, "same", "test"), goldLine(c, "", "calibration")))
    val one   = ok(gold(goldLine(t, "same", "test")))
    val other = ok(gold(goldLine(t, "same", "test", "W_OTHER")))
    assertEquals(design.check(two), Right(()))
    assert(design.check(one).isLeft)
    assert(design.check(other).isLeft)
    val tooMany =
      """{"strata":[{"stratum":"A","available":1,"selected":2,"calibration":1,"test":1}]}"""
    assert(SamplingDesign.parse(tooMany).isLeft)
    assert(SamplingDesign.parse("not json").isLeft)
  }

  test("sampling design: per-split counts are required, must sum, and must match the gold file") {
    val noSplit = """{"strata":[{"stratum":"A","available":9,"selected":2}]}"""
    assert(SamplingDesign.parse(noSplit).isLeft)
    val badSum =
      """{"strata":[{"stratum":"A","available":9,"selected":2,"calibration":2,"test":1}]}"""
    assert(SamplingDesign.parse(badSum).isLeft)
    // The totals agree with the gold file, but the recorded split counts do not.
    val design = designOf(entry("W_X", 30, 2, 2, 0))
    val t      = pidWith(Split.Test)
    val c      = pidWith(Split.Calibration)
    val two    = ok(gold(goldLine(t, "same", "test"), goldLine(c, "", "calibration")))
    val counts = Map(("W_X", Split.Test) -> 1, ("W_X", Split.Calibration) -> 1)
    assertEquals(two.strataSplitRows, counts)
    val res = design.check(two)
    assert(res.left.exists(_.contains("split counts differ")), res.toString)
  }

  test("weights are available / selected-in-split, and absent strata are flagged, not dropped") {
    // A: 100 candidates, 4 selected (3 calibration, 1 test). The whole-stratum weight is 25, but
    // the one test row stands for all 100 and each calibration row for 100 / 3.
    // B: 10 candidates, all 10 selected, all in calibration: absent from the test split.
    // C: 5 candidates, none selected: absent from both splits. D: no candidates: not flagged.
    val design = designOf(
      entry("A", 100, 4, 3, 1),
      entry("B", 10, 10, 10, 0),
      entry("C", 5, 0, 0, 0),
      entry("D", 0, 0, 0, 0)
    )
    val w = design.splitWeights
    assertEquals(w.test, Map("A" -> 100.0))
    assertEquals(w.calibration.keySet, Set("A", "B"))
    assertEqualsDouble(w.calibration("A"), 100.0 / 3.0, 1e-12)
    assertEqualsDouble(w.calibration("B"), 1.0, 1e-12)
    assertEquals(
      w.absent,
      Vector(
        AbsentStratum("C", Split.Calibration, 5),
        AbsentStratum("B", Split.Test, 10),
        AbsentStratum("C", Split.Test, 5)
      )
    )
    assertEquals(w.absentIn(Split.Test).map(_.stratum), Vector("B", "C"))

    def cal(l: GoldLabel, s: String): LabeledPair =
      row(AM, Probabilistic, Unresolved, l, Split.Calibration, 0.9, s)
    val calRows = Vector.fill(3)(cal(Different, "A")) ++ Vector.fill(10)(cal(Same, "B"))
    val testRow = row(AM, Probabilistic, Accepted, Same, Split.Test, 0.9, "A")
    val grid    = Vector(0.5)
    val report  = ok(Evaluation.run(GoldSet(calRows :+ testRow, 0), w, grid, 0.95, 0.95))

    // Test metrics use the test weight 100, not the whole-stratum weight 25.
    val m = report.weightedTestMetrics.head
    assertEqualsDouble(m.tp, 100.0, 1e-9)
    assertEqualsDouble(m.labeled, 100.0, 1e-9)
    // Calibration sensitivity uses 100 / 3 per A row (fp 100, not 75) and 1 per B row.
    val p = report.weightedCalibrationSensitivity.head
    assertEqualsDouble(p.fp, 100.0, 1e-9)
    assertEqualsDouble(p.tp, 10.0, 1e-9)
    assertEqualsDouble(p.precision.get, 10.0 / 110.0, 1e-12)
    assertEquals(report.weightedTuned.head.accept, None)
    assertEquals(report.absentStrata, w.absent)

    // The absent strata are reported, with what the estimate excludes.
    val lines  = EvaluateGoldMain.report(report)
    val absent = lines.filter(_.startsWith(EvaluateGoldMain.AbsentInSplit))
    assertEquals(
      absent,
      Vector(
        "STRATUM_ABSENT_IN_SPLIT split=calibration stratum=C available=5 " +
          "estimate=excludes-this-stratum-population",
        "STRATUM_ABSENT_IN_SPLIT split=test stratum=B available=10 " +
          "estimate=excludes-this-stratum-population",
        "STRATUM_ABSENT_IN_SPLIT split=test stratum=C available=5 " +
          "estimate=excludes-this-stratum-population"
      )
    )
    // A test row of a stratum without a test weight is refused, never weighted as 1 or dropped.
    val stray = row(AM, Probabilistic, Accepted, Same, Split.Test, 0.9, "B")
    assert(Evaluation.run(GoldSet(calRows :+ stray, 0), w, grid, 0.95, 0.95).isLeft)
  }

  // Partially labelled fixture (work order 31). Unlabelled rows are not in `GoldSet.rows`.
  //   A: 100 candidates, 6 selected: calibration 2 (both decided); test 4 (2 decided, 1 unsure,
  //      1 unlabelled).
  //   B: 20 candidates, 2 selected: calibration 1 (decided); test 1 (unsure only).
  //   C: 10 candidates, 2 selected: test 2, both unlabelled.
  private val partialDesign = designOf(
    entry("A", 100, 6, 2, 4),
    entry("B", 20, 2, 1, 1),
    entry("C", 10, 2, 0, 2)
  )

  private def partialGold(): GoldSet =
    def cal(l: GoldLabel, s: String) =
      row(AM, Probabilistic, Unresolved, l, Split.Calibration, 0.9, s)
    def tst(o: MatchOutcome, l: GoldLabel, s: String) =
      row(AM, Probabilistic, o, l, Split.Test, 0.9, s)
    val rows = Vector(
      cal(Same, "A"),
      cal(Different, "A"),
      cal(Same, "B"),
      tst(Accepted, Same, "A"),
      tst(Accepted, Different, "A"),
      tst(Rejected, Unsure, "A"),
      tst(Accepted, Unsure, "B")
    )
    val strataRows = Map("A" -> 6, "B" -> 2, "C" -> 2)
    val bySplit    = Map(
      ("A", Split.Calibration) -> 2,
      ("A", Split.Test)        -> 4,
      ("B", Split.Calibration) -> 1,
      ("B", Split.Test)        -> 1,
      ("C", Split.Test)        -> 2
    )
    GoldSet(rows, 3, strataRows, bySplit)

  test("decided-label weights: unlabelled and unsure rows change the weights") {
    val gold = partialGold()
    assertEquals(partialDesign.check(gold), Right(()))
    val old = partialDesign.splitWeights
    val w   = partialDesign.decidedWeights(gold)
    // A test: 4 selected but 2 decided, so each decided row stands for 100 / 2, not 100 / 4.
    assertEqualsDouble(old.test("A"), 25.0, 1e-12)
    assertEqualsDouble(w.test("A"), 50.0, 1e-12)
    assertEquals(w.test.keySet, Set("A"))
    assertEqualsDouble(w.calibration("A"), 50.0, 1e-12)
    assertEqualsDouble(w.calibration("B"), 20.0, 1e-12)
    val report = ok(Evaluation.run(gold, w, Vector(0.5), 0.95, 0.95))
    val m      = report.weightedTestMetrics.head
    assertEqualsDouble(m.tp, 50.0, 1e-9)
    assertEqualsDouble(m.fp, 50.0, 1e-9)
    assertEqualsDouble(m.labeled, 100.0, 1e-9)
    // Calibration: tp 50 (A) + 20 (B), fp 50 (A).
    val p = report.weightedCalibrationSensitivity.head
    assertEquals((p.tp, p.fp, p.fn), (70.0, 50.0, 0.0))
  }

  test("decided-label weights: unsure rows carry no weight and leave the confusion") {
    val gold = partialGold()
    val test = gold.rows.filter(_.split == Split.Test)
    // B's only test row is unsure, so B has no test weight; it must not be refused.
    val m = ok(Evaluation.weightedMetrics(test, Map("A" -> 50.0))).head
    assertEquals(m.rows, 4)
    assertEquals(m.unsure, 2)
    assertEqualsDouble(m.labeled, 100.0, 1e-12)
    assert(!m.confusion.keySet.exists(_._2 == Unsure), m.confusion.toString)
    assertEquals(m.confusion.values.sum, 100.0)
    val weights = SplitWeights(Map("A" -> 50.0, "B" -> 20.0), Map("A" -> 50.0))
    val report  = ok(Evaluation.run(gold, weights, Vector(0.5), 0.95, 0.95))
    val line    = EvaluateGoldMain.report(report).find(_.startsWith("WEIGHTED_METRICS"))
    assert(line.exists(_.contains("labeled=100.00 unsure_unweighted=2")), line.toString)
  }

  test("decided-label weights: a stratum with no decided row in a split is flagged absent") {
    val w      = partialDesign.decidedWeights(partialGold())
    val reason = Some(AbsentStratum.NoDecidedLabels)
    assertEquals(
      w.absent,
      Vector(
        AbsentStratum("C", Split.Calibration, 10, reason),
        AbsentStratum("B", Split.Test, 20, reason),
        AbsentStratum("C", Split.Test, 10, reason)
      )
    )
    val report = ok(Evaluation.run(partialGold(), w, Vector(0.5), 0.95, 0.95))
    val all    = EvaluateGoldMain.report(report)
    val lines  = all.filter(_.startsWith(EvaluateGoldMain.AbsentInSplit))
    assertEquals(
      lines(1),
      "STRATUM_ABSENT_IN_SPLIT split=test stratum=B available=20 " +
        "estimate=excludes-this-stratum-population reason=no-decided-labels"
    )
    assertEquals(lines.size, 3)
  }

  test("label coverage: counts per stratum and split, and totals") {
    val cov = partialDesign.coverage(partialGold())

    def at(s: String, sp: Split) = cov.find(c => c.stratum == s && c.split.contains(sp)).get

    val a = at("A", Split.Test)
    assertEquals(
      (a.selected, a.labelled, a.same, a.different, a.unsure, a.unlabelled, a.decided),
      (4, 3, 1, 1, 1, 1, 2)
    )
    val c = at("C", Split.Test)
    assertEquals((c.selected, c.labelled, c.unlabelled, c.decided), (2, 0, 2, 0))
    assertEquals(cov.size, 6)
    val lines = EvaluateGoldMain.coverageLines(cov)
    assert(
      lines.contains(
        "LABEL_COVERAGE split=test stratum=A selected=4 labelled=3 same=1 different=1 " +
          "unsure=1 unlabelled=1 decided=2"
      ),
      lines.mkString("\n")
    )
    assertEquals(
      lines.filter(_.startsWith("LABEL_COVERAGE_TOTAL")),
      Vector(
        "LABEL_COVERAGE_TOTAL split=calibration selected=3 labelled=3 same=2 different=1 " +
          "unsure=0 unlabelled=0 decided=3",
        "LABEL_COVERAGE_TOTAL split=test selected=7 labelled=4 same=1 different=1 " +
          "unsure=2 unlabelled=3 decided=2",
        "LABEL_COVERAGE_TOTAL split=all selected=10 labelled=7 same=3 different=2 " +
          "unsure=2 unlabelled=3 decided=5"
      )
    )
    assert(EvaluateGoldMain.Assumption.contains("missing at random within each stratum"))
    assert(EvaluateGoldMain.Assumption.contains("pair_id order"))
  }

  test("decided-label weights: a fully labelled gold set gives the earlier result") {
    val design = designOf(entry("A", 100, 4, 2, 2), entry("B", 9, 3, 2, 1))

    def r(sp: Split, o: MatchOutcome, l: GoldLabel, s: String, score: Double) =
      row(AM, Probabilistic, o, l, sp, score, s)
    val rows = Vector(
      r(Split.Calibration, Unresolved, Same, "A", 0.9),
      r(Split.Calibration, Unresolved, Different, "A", 0.3),
      r(Split.Calibration, Unresolved, Same, "B", 0.8),
      r(Split.Calibration, Unresolved, Different, "B", 0.6),
      r(Split.Test, Accepted, Same, "A", 0.9),
      r(Split.Test, Rejected, Same, "A", 0.2),
      r(Split.Test, Accepted, Different, "B", 0.7)
    )
    val bySplit = Map(
      ("A", Split.Calibration) -> 2,
      ("A", Split.Test)        -> 2,
      ("B", Split.Calibration) -> 2,
      ("B", Split.Test)        -> 1
    )
    val gold = GoldSet(rows, 0, Map("A" -> 4, "B" -> 3), bySplit)
    assertEquals(design.check(gold), Right(()))
    val old = design.splitWeights
    val now = design.decidedWeights(gold)
    assertEquals(now.test, old.test)
    assertEquals(now.calibration, old.calibration)
    assertEquals(now.absent, Vector.empty)
    val grid = EvaluateGoldMain.Grid
    val a    = ok(Evaluation.run(gold, old, grid, 0.95, 0.95))
    val b    = ok(Evaluation.run(gold, now, grid, 0.95, 0.95))
    assertEquals(b, a)
    // Pinned: test tp 50 (A), fn 50 (A), fp 9 (B).
    val m = b.weightedTestMetrics.head
    assertEquals((m.tp, m.fn, m.fp), (50.0, 50.0, 9.0))
  }
