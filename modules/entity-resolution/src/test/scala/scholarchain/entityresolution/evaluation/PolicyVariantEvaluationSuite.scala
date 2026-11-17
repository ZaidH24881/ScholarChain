package scholarchain.entityresolution.evaluation

import scholarchain.entityresolution.policy.{DecisionContext, PolicyFixtures, PolicyVariant}
import scholarchain.entityresolution.review.{
  AdjudicationMain,
  ReviewQueue,
  ReviewQueueMain,
  RunRootFixture,
  Split
}

/**
 * SYNTHETIC FIXTURE LABELS. Every label here is invented inside the test.
 *
 * The run root is the synthetic `RunRootFixture` in the system temporary directory.
 *
 * No gold file is read.
 */
class PolicyVariantEvaluationSuite extends munit.FunSuite:

  private val col = ReviewQueue.Columns.zipWithIndex.toMap

  private val Ctx = DecisionContext(RunRootFixture.RunIdV, ReviewQueueMain.ProvisionalDecidedAt)

  private val Cfg = PolicyFixtures.Cfg

  private val V2 = PolicyVariant.ErV2

  private val Flag = EvaluateGoldMain.PolicyVariantFlag

  private val Tag = "POLICY_VARIANT=er-v2 "

  private def ok[A](e: Either[String, A]): A = e.fold(x => fail(x), identity)

  private def labelledRows(tsv: String): Vector[Vector[String]] =
    val rows = tsv.split("\n").toVector.tail.map(_.split("\t", -1).toVector)
    rows.map(_.updated(col(ReviewQueue.LabelColumn), "same"))

  private val Overlay = Vector(
    "--adjudication",
    "/nonexistent/decisions.jsonl",
    "--adjudication-summary",
    "/nonexistent/summary.json",
    "--adjudication-model",
    "model-synthetic-1",
    "--adjudication-scope",
    "queue:synthetic.tsv"
  )

  private val Base = Vector("--gold", "/nonexistent/gold.tsv", "--provenance", "/nonexistent/p")

  private val Redo = Vector("--predictions", "redecide", "--run-root", "/nonexistent/root")

  private val ErV2Args = Vector(Flag, PolicyVariant.ErV2Name)

  private def run(args: Vector[String]): Either[String, Vector[String]] =
    EvaluateGoldMain.run(args.toArray)

  private def refused(r: Either[String, Vector[String]], text: String): Unit =
    assert(r.left.exists(_.contains(text)), r.toString)

  test("the flag is refused without --predictions redecide") {
    val msg    = "needs --predictions redecide"
    val frozen = Vector("--predictions", "frozen")
    refused(run(Base ++ ErV2Args), msg)
    refused(run(Base ++ frozen ++ ErV2Args), msg)
  }

  test("the flag is refused with the adjudication overlay, whatever the prediction mode") {
    val msg = "cannot be combined with the adjudication overlay"
    refused(run(Base ++ Redo ++ ErV2Args ++ Overlay), msg)
    refused(run(Base ++ ErV2Args ++ Overlay), msg)
  }

  test("the flag needs a known variant name and a value; the retired ablation is unknown") {
    refused(run(Base ++ Redo ++ Vector(Flag, "er-v3")), "unknown policy variant")
    refused(run(Base ++ Redo ++ Vector(Flag, "ablate-homonym")), "unknown policy variant")
    refused(run(Base ++ Redo :+ Flag), "needs a value")
    val args = (Base ++ Redo ++ ErV2Args).toArray
    assertEquals(EvaluateGoldMain.policyVariant(args, "redecide", overlay = false), Right(V2))
    val plain    = (Base ++ Redo).toArray
    val standard = Right(PolicyVariant.Standard)
    assertEquals(EvaluateGoldMain.policyVariant(plain, "redecide", overlay = false), standard)
  }

  test("every line of an er-v2 run names it; default (er-v3) output is unchanged") {
    val lines = Vector("PREDICTIONS source=x", "UNWEIGHTED_METRICS split=test", "ERROR FP")
    assertEquals(EvaluateGoldMain.labelled(PolicyVariant.Standard, lines), lines)
    val tagged = EvaluateGoldMain.labelled(V2, lines)
    assertEquals(tagged, lines.map(Tag + _))
    assertEquals(EvaluateGoldMain.variantTag(V2) + " ", Tag)
    val shift = EligibilityShift("er-v3", "er-v2", 10, 4, 5, 2, 1)
    assertEquals(EvaluateGoldMain.eligibilityLine(shift), ShiftLine)
  }

  private val ShiftLine: String =
    "LLM_ELIGIBILITY_CHANGE split=test baseline_policy=er-v3 " +
      "variant_policy=er-v2 rows=10 eligible_baseline=4 eligible_variant=5 " +
      "newly_eligible=2 no_longer_eligible=1"

  test("three predictions: er-v2 frozen, er-v2 re-decided, and er-v3 re-decided (the default)") {
    val root = RunRootFixture.create()
    try
      // Frozen predictions are the queue's columns as written, under the policy the queue
      // provenance records (er-v2 for the frozen v4 queue). This fixture queue is generated now,
      // so its columns are er-v3's.
      val g      = ok(ReviewQueueMain.generate(root, Cfg))
      val gold   = ok(GoldSet.parse(ReviewQueue.render(labelledRows(g.tsv))))
      val frozen = Predictions.frozen(gold, "er-v2")
      assertEquals(frozen.policyVersion, "er-v2")
      assertEquals(frozen.gold, gold)

      def outcomes(p: Predicted) = p.gold.rows.map(r => (r.pairId, r.predicted))

      val dflt = ok(Predictions.redecide(gold, root, Cfg, Ctx))
      assertEquals(outcomes(dflt), outcomes(frozen))
      val same = ok(Predictions.redecide(gold, root, Cfg, Ctx, PolicyVariant.Standard))
      assertEquals(same, dflt)
      assertEquals(dflt.policyVersion, "er-v3")

      val v2 = ok(Predictions.redecide(gold, root, Cfg, Ctx, V2))
      assertEquals(v2.policyVersion, "er-v2")
      assertEquals(v2.source, PredictionSource.RedecidedFromRunRoot)
      // Labels, splits, strata, and pair IDs never change.
      def fixed(p: Predicted) = p.gold.rows.map(r => (r.pairId, r.label, r.split, r.stratum))
      assertEquals(fixed(v2), fixed(dflt))
      // The fixture's DBLP homonym pairs are decided differently by the two policies.
      val paths = (p: Predicted) => p.gold.rows.map(r => (r.pairId, r.matchPath, r.predicted))
      assertNotEquals(paths(v2), paths(dflt))

      val s = ok(Predictions.eligibilityShift(gold, root, Cfg, Ctx, V2))
      assertEquals(s.rows, gold.rows.count(_.split == Split.Test))
      assertEquals(s.after - s.before, s.newlyEligible - s.noLongerEligible)
      assertEquals((s.baseline, s.variant), ("er-v3", "er-v2"))
      val none = ok(Predictions.eligibilityShift(gold, root, Cfg, Ctx, PolicyVariant.Standard))
      assertEquals((none.newlyEligible, none.noLongerEligible), (0, 0))
    finally RunRootFixture.deleteTree(root)
  }

  test("production paths decide under er-v3 only: queue generation and adjudication runs") {
    val root = RunRootFixture.create()
    try
      val g    = ok(ReviewQueueMain.generate(root, Cfg))
      val prov = ujson.read(g.provenance)
      assertEquals(prov("policyVersion").str, "er-v3")
      assertEquals(prov("scoringPolicyVersion").str, "er-v3")
      val found = ok(AdjudicationMain.eligible(root, Cfg, Ctx))
      assert(found.decisions.forall(_.decision.provenance.policyVersion.contains("er-v3")))
      assert(found.requests.values.forall(_.policyVersion == "er-v3"))
      // Neither can be made to decide under er-v2 through the configuration.
      val old = Cfg.copy(policyVersion = "er-v2")
      assert(ReviewQueueMain.generate(root, old).isLeft)
      assert(AdjudicationMain.eligible(root, old, Ctx).isLeft)
    finally RunRootFixture.deleteTree(root)
  }
