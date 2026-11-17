package scholarchain.entityresolution.evaluation

import scholarchain.core.MatchOutcome
import scholarchain.entityresolution.policy.{DecisionContext, MatchPath, PolicyFixtures}
import scholarchain.entityresolution.review.{
  ReviewQueue,
  ReviewQueueMain,
  RunRootFixture,
  Split,
  SplitRule
}

/**
 * SYNTHETIC FIXTURE LABELS. Every label in this suite is invented inside the test.
 *
 * The run root is synthetic, in the system temporary directory, for the two prediction paths.
 *
 * None of the labels is a gold label, and none comes from or goes to a gold file.
 */
class PredictionsSuite extends munit.FunSuite:

  private val col = ReviewQueue.Columns.zipWithIndex.toMap
  private val Ctx = DecisionContext(RunRootFixture.RunIdV, ReviewQueueMain.ProvisionalDecidedAt)
  private val Cfg = PolicyFixtures.Cfg

  private def ok[A](e: Either[String, A]): A = e.fold(x => fail(x), identity)

  private def rows(tsv: String): Vector[Vector[String]] =
    tsv.split("\n").toVector.tail.map(_.split("\t", -1).toVector)

  /** Label every row; overwrite the frozen provisional columns with impossible values. */
  private def tampered(tsv: String): Vector[Vector[String]] =
    rows(tsv).map { r =>
      val labelled = r.updated(col(ReviewQueue.LabelColumn), "same")
      val outcome  = labelled.updated(col("provisional_outcome"), "CONFLICT")
      val path     = outcome.updated(col("match_path"), "LLM_ADJUDICATED")
      path.updated(col("score"), "0.000001")
    }

  test("frozen predictions read the queue columns; re-decided ones come from the run root") {
    val root = RunRootFixture.create()
    try
      val g    = ok(ReviewQueueMain.generate(root, Cfg))
      val gold = ok(GoldSet.parse(ReviewQueue.render(tampered(g.tsv))))
      assertEquals(gold.rows.size, g.rows)

      val frozen = Predictions.frozen(gold, "er-v2")
      assertEquals(frozen.source, PredictionSource.FrozenQueueColumns)
      assert(frozen.gold.rows.forall(_.predicted == MatchOutcome.Conflict))

      val re = ok(Predictions.redecide(gold, root, Cfg, Ctx))
      assertEquals(re.source, PredictionSource.RedecidedFromRunRoot)
      assertEquals(re.policyVersion, "er-v3")
      val original = rows(g.tsv).map(r => r(col("pair_id")) -> r).toMap
      re.gold.rows.foreach { r =>
        val o = original(r.pairId)
        assertEquals(r.predicted.wire, o(col("provisional_outcome")), r.pairId)
        assertEquals(r.matchPath.wire, o(col("match_path")), r.pairId)
        assertEquals(ReviewQueue.fmt(r.score), o(col("score")), r.pairId)
        assertEquals(r.candidateId, o(col("candidate_id")))
        // Labels, splits, and strata never change.
        assertEquals(r.label, GoldLabel.Same)
        assertEquals(r.split, SplitRule.assign(r.pairId))
        assertEquals(r.stratum, o(col("stratum")))
      }
      assert(re.gold.rows.exists(_.matchPath != MatchPath.LlmAdjudicated))
      // The run root is read only.
      val before = RunRootFixture.listing(root)
      Predictions.redecide(gold, root, Cfg, Ctx)
      assertEquals(RunRootFixture.listing(root), before)
    finally RunRootFixture.deleteTree(root)
  }

  test("re-decision refuses gold pairs absent from the run root and a foreign policy version") {
    val root = RunRootFixture.create()
    try
      val g     = ok(ReviewQueueMain.generate(root, Cfg))
      val base  = tampered(g.tsv)
      val ids   = Iterator.from(0).map(i => s"erp:absent$i")
      val pid   = ids.find(SplitRule.assign(_) == Split.Test).get
      val moved = base.head.updated(col("pair_id"), pid)
      val extra = moved.updated(col("split"), Split.Test.wire)
      val gold  = ok(GoldSet.parse(ReviewQueue.render(base :+ extra)))
      val res   = Predictions.redecide(gold, root, Cfg, Ctx)
      assert(res.left.exists(_.contains("not candidates in the run root")), res.toString)

      val fine  = ok(GoldSet.parse(ReviewQueue.render(base)))
      val other = Cfg.copy(policyVersion = "er-v9")
      assert(Predictions.redecide(fine, root, other, Ctx).isLeft)
    finally RunRootFixture.deleteTree(root)
  }
