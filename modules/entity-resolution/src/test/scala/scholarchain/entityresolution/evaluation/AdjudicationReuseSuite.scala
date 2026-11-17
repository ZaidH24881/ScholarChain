package scholarchain.entityresolution.evaluation

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scholarchain.core.{MatchDecision, MatchEntityType, MatchOutcome, Provenance, SourceType}
import scholarchain.core.config.EntityResolutionConfig
import scholarchain.entityresolution.adjudication.{
  Adjudication,
  AdjudicationPrompt,
  AdjudicationRequest,
  EvidenceSide
}
import scholarchain.entityresolution.policy.{DecisionContext, MatchPath, PolicyFixtures}
import scholarchain.entityresolution.review.{
  AdjudicationMain,
  ReviewQueue,
  ReviewQueueMain,
  RunRootFixture,
  Split,
  SplitRule
}

/**
 * SYNTHETIC FIXTURE LABELS AND DECISIONS.
 *
 * Every label and every adjudication decision here is invented to exercise the reuse overlay.
 *
 * None is a gold label or a real model reply, and no gold file is read.
 *
 * The run root is the synthetic `RunRootFixture` in the system temporary directory.
 */
class AdjudicationReuseSuite extends munit.FunSuite:

  import MatchOutcome.*
  import MatchPath.{LlmAdjudicated, Probabilistic}
  import Adjudication.Reasons

  private val Model  = "model-synthetic-1"
  private val From   = "er-v2"
  private val Scope  = "queue:synthetic-queue.tsv"
  private val Prompt = AdjudicationPrompt.V2.version
  private val Expect = AdjudicationExpectation(Scope, Model, From, Prompt)

  private def ok[A](e: Either[String, A]): A = e.fold(x => fail(x), identity)

  private def isTest(p: String): Boolean = SplitRule.assign(p) == Split.Test

  private val pids = Iterator.from(0).map(i => s"erp:reuse$i").filter(isTest).take(12).toVector

  private def cid(i: Int): String = s"mc:c$i"

  private def hash(i: Int): String = s"sha256:h$i"

  private val PendingCodes = "MATCH_PATH_PROBABILISTIC | SCORE_BAND_LLM | LLM_BAND_PENDING"

  private def cells(i: Int, label: String): Map[String, String] =
    Map(
      "pair_id"             -> pids(i),
      "candidate_id"        -> cid(i),
      "split"               -> "test",
      "stratum"             -> "R_PROBABILISTIC_LLM_BAND",
      "entity_type"         -> "AUTHOR_MENTION",
      "left_id"             -> s"am:l$i",
      "right_id"            -> s"am:r$i",
      "match_path"          -> "PROBABILISTIC",
      "score"               -> "0.700000",
      "score_band"          -> "LlmAdjudication",
      "provisional_outcome" -> "UNRESOLVED",
      "reason_codes"        -> PendingCodes,
      "label"               -> label
    )

  private val Cols = ReviewQueue.Columns

  private def goldText(rows: Vector[Map[String, String]]): String =
    val lines = rows.map(cs => Cols.map(c => cs.getOrElse(c, "x")).mkString("\t"))
    (Cols.mkString("\t") +: lines).mkString("\n") + "\n"

  private def labelOf(i: Int): String =
    if i >= 9 then "" else if i % 2 == 0 then "same" else "different"

  /** Rows 0 to 8 labelled, rows 9 to 11 unlabelled. */
  private def gold: GoldSet =
    ok(GoldSet.parse(goldText(Vector.tabulate(12)(i => cells(i, labelOf(i))))))

  private def eligibleNow(i: Int): Boolean = i != 7 && i != 11

  /** Current-policy targets: every row eligible with hash `hash(i)`, except rows 7 and 11. */
  private def targets: Vector[ReuseTarget] =
    gold.queue.zipWithIndex.map { (q, i) =>
      val h = Option.when(eligibleNow(i))(hash(i))
      ReuseTarget(q.pairId, q.candidateId, q.leftId, q.rightId, q.labelled, eligibleNow(i), h)
    }

  private def dec(
      i: Int,
      outcome: MatchOutcome,
      last: String,
      path: MatchPath = LlmAdjudicated,
      contentHash: Option[String] = None,
      model: Option[String] = Some(Model),
      prompt: Option[String] = Some(Prompt),
      policy: Option[String] = Some(From),
      candidate: Option[String] = None,
      right: Option[String] = None
  ): MatchDecision =
    MatchDecision(
      "match-decision-v1",
      s"am:l$i",
      right.getOrElse(s"am:r$i"),
      Map.empty,
      Vector.empty,
      model,
      prompt,
      outcome,
      0.0,
      Vector(path.reasonCode, "SCORE_BAND_LLM", "LLM_BAND_PENDING", last),
      "2026-11-17T00:00:00Z",
      Provenance(
        SourceType.ScholarChain,
        "synthetic-snapshot",
        candidate.getOrElse(cid(i)),
        "run-00000000000000000000000000000000",
        policy,
        Some(contentHash.getOrElse(hash(i))),
        "match-decision-v1"
      )
    )

  private def accept(i: Int)  = dec(i, Accepted, Reasons.Accepted)
  private def reject(i: Int)  = dec(i, Rejected, Reasons.Rejected)
  private def abstain(i: Int) = dec(i, Unresolved, Reasons.Abstained)
  private def invalid(i: Int) = dec(i, Unresolved, Reasons.InvalidResponse)

  private val OtherEvidence = Some("sha256:other-evidence")

  /**
   * Rows 0 to 3 (accept, reject, abstain, invalid) and 9 (accept, unlabelled) are reused.
   *
   * Row 4 has other evidence, row 5 another model, row 6 another prompt.
   *
   * Rows 7 and 11 are not eligible now. Row 8 has no decision. Row 10 is a failed call.
   */
  private def decisions: Vector[MatchDecision] = Vector(
    accept(0),
    reject(1),
    abstain(2),
    invalid(3),
    dec(4, Accepted, Reasons.Accepted, contentHash = OtherEvidence),
    dec(5, Accepted, Reasons.Accepted, model = Some("other-model")),
    dec(6, Accepted, Reasons.Accepted, prompt = Some(AdjudicationPrompt.V1.version)),
    accept(7),
    accept(9),
    dec(10, Unresolved, Reasons.CallFailed, Probabilistic, model = None, prompt = None),
    reject(11)
  )

  private def byPair(g: GoldSet) = g.rows.map(r => r.pairId -> r).toMap

  private def at(o: ReuseResult, i: Int) =
    val r = byPair(o.gold)(pids(i))
    (r.matchPath, r.predicted)

  private val Unchanged = (Probabilistic, Unresolved)

  private def reuse(
      ts: Vector[ReuseTarget],
      ds: Vector[MatchDecision]
  ): Either[String, ReuseResult] =
    AdjudicationReuse.overlay(gold, ts, ds, Expect)

  test("reuse only when input hash, prompt, and model all match; mapping as in the overlay") {
    val o = ok(reuse(targets, decisions))
    assertEquals(at(o, 0), (LlmAdjudicated, Accepted))
    assertEquals(at(o, 1), (LlmAdjudicated, Rejected))
    assertEquals(at(o, 2), (LlmAdjudicated, Unresolved))
    assertEquals(at(o, 3), (LlmAdjudicated, Unresolved))
    // Evidence, model, or prompt differ: unchanged, UNRESOLVED.
    Vector(4, 5, 6).foreach(i => assertEquals(at(o, i), Unchanged, s"row $i"))
    // Labels, scores, strata, and splits never change; unlabelled rows never become gold rows.
    def key(r: LabeledPair) = (r.label, r.score, r.stratum, r.split, r.candidateId)

    val before = byPair(gold)
    byPair(o.gold).foreach((p, r) => assertEquals(key(r), key(before(p))))
    assertEquals(o.gold.rows.size, gold.rows.size)
  }

  test("an evidence mismatch stays unresolved and is counted") {
    val o = ok(reuse(targets, decisions))
    assertEquals(at(o, 4), Unchanged)
    assertEquals(o.all.evidenceMismatch, 1)
    // The same decision with the matching hash is reused.
    val p = ok(reuse(targets, decisions.updated(4, accept(4))))
    assertEquals(at(p, 4), (LlmAdjudicated, Accepted))
    assertEquals(p.all.evidenceMismatch, 0)
    // A target without a hash never matches.
    val noHash = targets.updated(0, targets(0).copy(inputHash = None))
    val q      = ok(reuse(noHash, decisions))
    assertEquals(at(q, 0), Unchanged)
    assertEquals(q.all.evidenceMismatch, 2)
  }

  test("a model, prompt, or policy mismatch is never reused") {
    val o = ok(reuse(targets, decisions))
    assertEquals(o.all.keyMismatch, 2)
    val otherPolicy = dec(0, Accepted, Reasons.Accepted, policy = Some("er-v1"))
    val p           = ok(reuse(targets, decisions.updated(0, otherPolicy)))
    assertEquals(at(p, 0), Unchanged)
    assertEquals(p.all.keyMismatch, 3)
    val noPolicy = dec(0, Accepted, Reasons.Accepted, policy = None)
    assertEquals(ok(reuse(targets, decisions.updated(0, noPolicy))).all.keyMismatch, 3)
  }

  test("a missing decision stays unresolved and is counted") {
    val o = ok(reuse(targets, decisions))
    assertEquals(at(o, 8), Unchanged)
    assertEquals(o.all.noDecision, 1)
    val none = ok(reuse(targets, Vector.empty))
    assertEquals(none.all.noDecision, 10)
    assertEquals(none.all.noMatchingDecision, 10)
    assertEquals(none.gold, gold)
  }

  test("decisions for pairs not eligible now are ignored and counted, never refused") {
    val o = ok(reuse(targets, decisions))
    assertEquals(at(o, 7), Unchanged)
    assertEquals(o.all.ineligibleIgnored, 2)
    assertEquals(o.labelled.ineligibleIgnored, 1)
    assertEquals(o.unlabelled.ineligibleIgnored, 1)
    // Even a decision that is not readable as a verdict is ignored when the row is not eligible.
    val conflict = decisions.updated(7, dec(7, Conflict, Reasons.Accepted))
    assert(reuse(targets, conflict).isRight)
  }

  private val AllCounts =
    "ADJUDICATION_REUSE_COUNTS rows=all reused=5 accept=2 reject=1 abstain=2 " +
      "abstain_invalid=1 evidence_mismatch=1 key_mismatch=2 failed=1 no_decision=1 " +
      "no_matching_decision=5 ineligible_ignored=2"

  test("counts over all, labelled, and unlabelled rows") {
    val o = ok(reuse(targets, decisions))
    assertEquals(o.all, ReuseCounts(2, 1, 2, 1, 1, 2, 1, 1, 2))
    assertEquals(o.labelled, ReuseCounts(1, 1, 2, 1, 1, 2, 0, 1, 1))
    assertEquals(o.unlabelled, ReuseCounts(1, 0, 0, 0, 0, 0, 1, 0, 1))
    assertEquals(o.all.reused, 5)
    assertEquals(o.all.noMatchingDecision, 5)
    val lines = EvaluateGoldMain.reuseLines(Expect, "er-v3", o)
    assert(lines.head.contains("reused_across_policy=er-v2->er-v3"), lines.head)
    assert(lines.head.contains(s"model=$Model prompt=$Prompt"), lines.head)
    assertEquals(lines(1), AllCounts)
  }

  test("refusal: a repeated decision, a candidate outside the queue, other IDs") {
    def run(ds: MatchDecision*) = reuse(targets, ds.toVector)

    val dup = run(accept(0), reject(0))
    assert(dup.left.exists(_.contains("more than one decision")), dup.toString)
    val out = run(dec(0, Accepted, Reasons.Accepted, candidate = Some("mc:no")))
    assert(out.left.exists(_.contains("not in the queue")), out.toString)
    val ids = run(dec(0, Accepted, Reasons.Accepted, right = Some("am:zz")))
    assert(ids.left.exists(_.contains("IDs other than")), ids.toString)
    val conflict = run(dec(0, Conflict, Reasons.Accepted))
    assert(conflict.left.exists(_.contains("CONFLICT")), conflict.toString)
  }

  private def side(id: String): EvidenceSide =
    EvidenceSide(
      id,
      "dblp",
      s"rec-$id",
      "Ada Lovelace",
      "A title",
      Some(2020),
      None,
      Vector.empty,
      Vector.empty,
      Vector.empty
    )

  private val request = AdjudicationRequest(
    "mc:c0",
    MatchEntityType.AuthorMention,
    side("am:l0"),
    side("am:r0"),
    Map("name.surname_exact" -> 1.0),
    0.7,
    "er-v3"
  )

  test("the reuse hash is the template's input hash with only the policy label substituted") {
    val v2 = AdjudicationPrompt.V2
    val h  = AdjudicationReuse.reuseHash(v2, request, From)
    assertEquals(h, v2.inputHash(request.copy(policyVersion = From)))
    // The label is part of the request, so without the substitution nothing would ever match.
    assertNotEquals(h, v2.inputHash(request))
    // Any other evidence difference, the score included, changes the hash.
    assertNotEquals(h, AdjudicationReuse.reuseHash(v2, request.copy(score = 0.71), From))
    // The template is part of the hash: v1 shows a DBLP homonym number that v2 hides.
    val numbered = request.copy(left = request.left.copy(name = "Ada Lovelace 0001"))
    assertNotEquals(
      AdjudicationReuse.reuseHash(v2, numbered, From),
      AdjudicationReuse.reuseHash(AdjudicationPrompt.V1, numbered, From)
    )
  }

  // The synthetic run root, with an LLM band that covers every score so pairs are eligible.

  private val Wide = EntityResolutionConfig("er-v3", 0.999999, 0.0, 0.000001, 0.999999, 0, None)

  private val Ctx = DecisionContext(RunRootFixture.RunIdV, ReviewQueueMain.ProvisionalDecidedAt)

  private def targetsOf(set: GoldSet, root: Path): Vector[ReuseTarget] =
    ok(Predictions.reuseTargets(set, root, Wide, Ctx, AdjudicationPrompt.V2, From))

  private def allSame(tsv: String): String =
    val labelColumn = ReviewQueue.Columns.indexOf(ReviewQueue.LabelColumn)
    val rows        = tsv.split("\n").toVector.tail.map(_.split("\t", -1).toVector)
    ReviewQueue.render(rows.map(_.updated(labelColumn, "same")))

  /** A synthetic er-v2-style accept for target `t` with content hash `h`. */
  private def asV2(t: ReuseTarget, h: Option[String]): MatchDecision =
    val d = dec(0, Accepted, Reasons.Accepted, contentHash = h, candidate = Some(t.candidateId))
    d.copy(sourceId = t.leftId, targetId = t.rightId)

  test("run root: targets follow er-v3 eligibility and the er-v3 requests of AdjudicationMain") {
    val root = RunRootFixture.create()
    try
      val g     = ok(ReviewQueueMain.generate(root, Wide))
      val set   = ok(GoldSet.parse(g.tsv))
      val ts    = targetsOf(set, root)
      val found = ok(AdjudicationMain.eligible(root, Wide, Ctx))
      assertEquals(ts.map(_.pairId), set.queue.map(_.pairId))
      val eligible = ts.filter(_.eligible)
      assert(eligible.nonEmpty, ts.toString)
      // Every decision behind the requests is er-v3.
      assert(found.decisions.forall(_.decision.provenance.policyVersion.contains("er-v3")))
      eligible.foreach { t =>
        val req = found.requests(t.candidateId)
        assertEquals(req.policyVersion, "er-v3")
        val want = AdjudicationPrompt.V2.inputHash(req.copy(policyVersion = From))
        assertEquals(t.inputHash, Some(want), t.pairId)
      }
      ts.filterNot(_.eligible).foreach(t => assertEquals(t.inputHash, None, t.pairId))
      val queued = set.queue.map(_.candidateId).toSet
      assertEquals(eligible.map(_.candidateId).toSet, found.requests.keySet.intersect(queued))

      // Decisions recorded under er-v2 with the matching hash are reused; strict hashes are not.
      val lgold  = ok(GoldSet.parse(allSame(g.tsv)))
      val pred   = ok(Predictions.redecide(lgold, root, Wide, Ctx))
      val ltgts  = targetsOf(lgold, root)
      val el     = ltgts.filter(_.eligible)
      val good   = el.map(t => asV2(t, t.inputHash))
      val reused = ok(AdjudicationReuse.overlay(pred.gold, ltgts, good, Expect))
      assertEquals(reused.all.reused, el.size)
      val strict = el.map { t =>
        asV2(t, Some(AdjudicationPrompt.V2.inputHash(found.requests(t.candidateId))))
      }
      val none = ok(AdjudicationReuse.overlay(pred.gold, ltgts, strict, Expect))
      assertEquals((none.all.reused, none.all.evidenceMismatch), (0, el.size))
    finally RunRootFixture.deleteTree(root)
  }

  // EvaluateGoldMain flags.

  private val Overlay = Vector(
    "--adjudication",
    "/nonexistent/decisions.jsonl",
    "--adjudication-summary",
    "/nonexistent/summary.json",
    "--adjudication-model",
    Model,
    "--adjudication-scope",
    Scope
  )

  private val Base  = Vector("--gold", "/nonexistent/gold.tsv", "--provenance", "/nonexistent/p")
  private val Redo  = Vector("--predictions", "redecide", "--run-root", "/nonexistent/root")
  private val Reuse = Vector(EvaluateGoldMain.ReusePolicyFlag, From)

  private def run(args: Vector[String]) = EvaluateGoldMain.run(args.toArray)

  private def refused(r: Either[String, Vector[String]], text: String): Unit =
    assert(r.left.exists(_.contains(text)), r.toString)

  test("the reuse flag needs the overlay and --predictions redecide; redecide needs the flag") {
    val flag = EvaluateGoldMain.ReusePolicyFlag
    refused(run(Base ++ Redo ++ Reuse), "applies to the adjudication overlay only")
    refused(run(Base ++ Overlay ++ Reuse), "needs --predictions redecide")
    refused(run(Base ++ Redo ++ Overlay), "frozen predictions only")
    refused(run(Base ++ Redo ++ Overlay :+ flag), "needs a value")
    // The er-v2 variant never takes the overlay, with or without reuse.
    val v2 = Vector(EvaluateGoldMain.PolicyVariantFlag, "er-v2")
    refused(run(Base ++ Redo ++ v2 ++ Overlay ++ Reuse), "cannot be combined")
    // With every flag right, the run gets as far as reading the (absent) gold file.
    refused(run(Base ++ Redo ++ Overlay ++ Reuse), "gold file")
  }

  private def write(dir: Path, name: String, text: String): Path =
    Files.write(dir.resolve(name), text.getBytes(StandardCharsets.UTF_8))

  private val Summary = ujson.Obj(
    "modelId"       -> Model,
    "promptVersion" -> Prompt,
    "policyVersion" -> From,
    "scope"         -> Scope
  )

  private val Head = "PREDICTIONS source=redecided-from-run-root policy=er-v3"

  test("end to end: redecide under er-v3 with reuse prints the reuse lines after the baseline") {
    val root = RunRootFixture.create()
    val dir  = Files.createTempDirectory("er-reuse-suite")
    try
      val g        = ok(ReviewQueueMain.generate(root, PolicyFixtures.Cfg))
      val goldPath = write(dir, "gold.tsv", allSame(g.tsv))
      val provPath = write(dir, "prov.json", g.provenance)
      val decPath  = write(dir, "decisions.jsonl", "")
      val sumPath  = write(dir, "summary.json", ujson.write(Summary))
      val files    = Vector(
        "--gold",
        goldPath.toString,
        "--provenance",
        provPath.toString,
        "--adjudication",
        decPath.toString,
        "--adjudication-summary",
        sumPath.toString
      )
      val modes = Vector("--predictions", "redecide", "--run-root", root.toString)
      val names = Vector("--adjudication-model", Model, "--adjudication-scope", Scope)
      val args  = files ++ modes ++ names ++ Reuse
      val out   = ok(run(args))
      assert(out.head.startsWith(Head), out.head)
      val text = out.mkString("\n")
      val head = out.filter(_.startsWith("ADJUDICATION_REUSE "))
      assertEquals(head.size, 1)
      assert(head.head.contains("reused_across_policy=er-v2->er-v3"), head.head)
      assert(out.exists(_.startsWith("ADJUDICATION_REUSE_COUNTS rows=all reused=0")), text)
      assert(out.exists(_.startsWith(EvaluateGoldMain.WithAdjudication)), text)
      assert(!out.exists(_.startsWith("ADJUDICATION_OVERLAY")), text)
      // A summary under another policy than the one named is refused.
      val wrong = files ++ modes ++ names ++ Vector(EvaluateGoldMain.ReusePolicyFlag, "er-v3")
      refused(run(wrong), "policyVersion")
    finally
      RunRootFixture.deleteTree(root)
      RunRootFixture.deleteTree(dir)
  }
