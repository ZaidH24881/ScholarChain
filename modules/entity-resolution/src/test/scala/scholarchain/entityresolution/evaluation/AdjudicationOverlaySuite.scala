package scholarchain.entityresolution.evaluation

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scholarchain.core.{
  Json,
  MatchDecision,
  MatchEntityType,
  MatchOutcome,
  Provenance,
  SourceType
}
import scholarchain.entityresolution.adjudication.{Adjudication, AdjudicationPrompt}
import scholarchain.entityresolution.policy.MatchPath
import scholarchain.entityresolution.review.{ReviewQueue, Split, SplitRule}

/**
 * SYNTHETIC FIXTURE LABELS AND DECISIONS.
 *
 * Every label and every adjudication decision here is invented to exercise the overlay.
 *
 * None is a gold label or a real model reply.
 */
class AdjudicationOverlaySuite extends munit.FunSuite:

  import MatchOutcome.*
  import MatchPath.{LlmAdjudicated, Probabilistic}
  import Adjudication.Reasons

  private val Model  = "model-synthetic-1"
  private val Policy = "er-v2"
  private val Scope  = "queue:synthetic-queue.tsv"
  private val Prompt = AdjudicationPrompt.Version
  private val Expect = AdjudicationExpectation(Scope, Model, Policy)

  private val LlmStratum = "R_PROBABILISTIC_LLM_BAND"
  private val AccStratum = "R_PROBABILISTIC_ACCEPT"
  private val WStratum   = "W_PROBABILISTIC_LLM_BAND"

  private val Cols = ReviewQueue.Columns

  private def isTest(p: String): Boolean = SplitRule.assign(p) == Split.Test

  private val pids = Iterator.from(0).map(i => s"erp:overlay$i").filter(isTest).take(20).toVector

  private def cid(i: Int): String = s"mc:c$i"

  private val PendingCodes = "MATCH_PATH_PROBABILISTIC | SCORE_BAND_LLM | LLM_BAND_PENDING"

  private def cells(
      i: Int,
      label: String,
      stratum: String = LlmStratum,
      entity: String = "AUTHOR_MENTION",
      outcome: String = "UNRESOLVED",
      band: String = "LlmAdjudication",
      codes: String = PendingCodes
  ): Map[String, String] =
    Map(
      "pair_id"             -> pids(i),
      "candidate_id"        -> cid(i),
      "split"               -> "test",
      "stratum"             -> stratum,
      "entity_type"         -> entity,
      "left_id"             -> s"am:l$i",
      "right_id"            -> s"am:r$i",
      "match_path"          -> "PROBABILISTIC",
      "score"               -> "0.700000",
      "score_band"          -> band,
      "provisional_outcome" -> outcome,
      "reason_codes"        -> codes,
      "label"               -> label
    )

  private def line(cs: Map[String, String], columns: Vector[String]): String =
    columns.map(c => cs.getOrElse(c, "x")).mkString("\t")

  private val Accepted9 = cells(9, "same", AccStratum, "AUTHOR_MENTION", "ACCEPTED", "Accept", "X")

  /**
   * Rows 0 to 5: eligible and labelled. Rows 6 to 8: eligible and unlabelled.
   *
   * Row 9: labelled, accepted, not eligible. Row 10: an eligible labelled work pair.
   */
  private def fixtureCells: Vector[Map[String, String]] = Vector(
    cells(0, "same"),
    cells(1, "different"),
    cells(2, "same"),
    cells(3, "different"),
    cells(4, "same"),
    cells(5, "different"),
    cells(6, ""),
    cells(7, ""),
    cells(8, ""),
    Accepted9,
    cells(10, "different", WStratum, entity = "WORK")
  )

  private def goldText(rows: Vector[Map[String, String]], columns: Vector[String]): String =
    (columns.mkString("\t") +: rows.map(line(_, columns))).mkString("\n") + "\n"

  private def ok[A](e: Either[String, A]): A = e.fold(x => fail(x), identity)

  private def fixtureGold: GoldSet = ok(GoldSet.parse(goldText(fixtureCells, Cols)))

  private def dec(
      i: Int,
      outcome: MatchOutcome,
      last: String,
      path: MatchPath = LlmAdjudicated,
      model: Option[String] = Some(Model),
      prompt: Option[String] = Some(Prompt),
      policy: Option[String] = Some(Policy),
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
        None,
        "match-decision-v1"
      )
    )

  private def accept(i: Int)  = dec(i, Accepted, Reasons.Accepted)
  private def reject(i: Int)  = dec(i, Rejected, Reasons.Rejected)
  private def abstain(i: Int) = dec(i, Unresolved, Reasons.Abstained)
  private def invalid(i: Int) = dec(i, Unresolved, Reasons.InvalidResponse)
  private def failed(i: Int)  = dec(i, Unresolved, Reasons.CallFailed, Probabilistic, None, None)

  /** Rows 5 and 8 get no decision. */
  private val fixtureDecisions: Vector[MatchDecision] = Vector(
    accept(0),
    reject(1),
    abstain(2),
    invalid(3),
    failed(4),
    accept(6),
    reject(7),
    accept(10)
  )

  private def summary(
      scope: String = Scope,
      model: ujson.Value = ujson.Str(Model),
      policy: String = Policy,
      prompt: String = Prompt
  ): ujson.Value =
    ujson.Obj(
      "provider"      -> "synthetic",
      "modelId"       -> model,
      "promptVersion" -> prompt,
      "policyVersion" -> policy,
      "eligible"      -> ujson.Num(9),
      "scope"         -> scope
    )

  private def byPair(g: GoldSet) = g.rows.map(r => r.pairId -> r).toMap

  test("eligibility is read from score_band and reason_codes for every queue row") {
    val g = fixtureGold
    assertEquals(g.queue.size, 11)
    assertEquals(g.allCandidates, (0 to 10).map(cid).toSet)
    assertEquals(g.eligibleCandidates, ((0 to 8) :+ 10).map(cid).toSet)
    val labelled = ((0 to 5) ++ Seq(9, 10)).map(cid).toVector
    assertEquals(g.queue.filter(_.labelled).map(_.candidateId), labelled)
    assert(byPair(g)(pids(0)).llmEligible)
    assert(!byPair(g)(pids(9)).llmEligible)
    // The band alone is not enough: LLM_BAND_PENDING must be among the reason codes.
    val noPending = cells(0, "same", codes = "MATCH_PATH_PROBABILISTIC | SCORE_BAND_LLM")
    val g2        = ok(GoldSet.parse(goldText(Vector(noPending), Cols)))
    assertEquals(g2.eligibleCandidates, Set.empty[String])
    // Without the optional columns the file still parses, and no row is eligible.
    val narrow = Cols.filterNot(Set("score_band", "reason_codes"))
    val g3     = ok(GoldSet.parse(goldText(fixtureCells, narrow)))
    assertEquals(g3.rows.size, 8)
    assertEquals(g3.eligibleCandidates, Set.empty[String])
  }

  test("mapping: accept, reject, abstain, invalid, failed, and no decision") {
    val o    = ok(AdjudicationOverlay.overlay(fixtureGold, fixtureDecisions, Expect))
    val rows = byPair(o.gold)

    def at(i: Int) = (rows(pids(i)).matchPath, rows(pids(i)).predicted)

    assertEquals(at(0), (LlmAdjudicated, Accepted))
    assertEquals(at(1), (LlmAdjudicated, Rejected))
    assertEquals(at(2), (LlmAdjudicated, Unresolved))
    // An invalid reply counts as abstain.
    assertEquals(at(3), (LlmAdjudicated, Unresolved))
    // Failed, and no decision: unchanged.
    assertEquals(at(4), (Probabilistic, Unresolved))
    assertEquals(at(5), (Probabilistic, Unresolved))
    // Not eligible: untouched.
    assertEquals(at(9), (Probabilistic, Accepted))
    assertEquals(at(10), (LlmAdjudicated, Accepted))
    // Labels, scores, strata, and splits never change.
    val before = byPair(fixtureGold)

    def key(r: LabeledPair) = (r.label, r.score, r.stratum, r.split)

    rows.foreach((p, r) => assertEquals(key(r), key(before(p))))
    assertEquals(o.all, OverlayCounts(3, 2, 2, 1, 1, 2))
    assertEquals(o.labelled, OverlayCounts(2, 1, 2, 1, 1, 1))
  }

  test("decisions of unlabelled rows are counted, and never become gold rows") {
    val o = ok(AdjudicationOverlay.overlay(fixtureGold, fixtureDecisions, Expect))
    assertEquals(o.unlabelled, OverlayCounts(1, 1, 0, 0, 0, 1))
    assertEquals(o.unlabelled.decisions, 2)
    assertEquals(o.gold.rows.size, fixtureGold.rows.size)
    val unlabelled = Set(6, 7, 8).map(pids)
    assert(!o.gold.rows.exists(r => unlabelled.contains(r.pairId)))
  }

  test("refusal: summary scope, model, policy, or prompt differs") {
    val good = AdjudicationOverlay.checkSummary(summary(), Expect)
    assertEquals(good, Right(()))
    val cases = Vector(
      (summary(scope = "queue:other.tsv"), "scope"),
      (summary(model = ujson.Str("other-model")), "modelId"),
      (summary(model = ujson.Null), "modelId"),
      (summary(policy = "er-v1"), "policyVersion"),
      (summary(prompt = "er-adj-prompt-v0"), "promptVersion")
    )
    cases.foreach { (s, field) =>
      val r = AdjudicationOverlay.checkSummary(s, Expect)
      assert(r.left.exists(_.contains(field)), s"$field: $r")
    }
  }

  test("refusal: a decision's policy, model, or prompt version differs") {
    val failedOther = dec(4, Unresolved, Reasons.CallFailed, Probabilistic, Some("other"), None)
    val bad         = Vector(
      (dec(0, Accepted, Reasons.Accepted, policy = Some("er-v1")), "policy"),
      (dec(0, Accepted, Reasons.Accepted, policy = None), "policy"),
      (dec(0, Accepted, Reasons.Accepted, model = Some("other")), "model"),
      (dec(0, Accepted, Reasons.Accepted, model = None), "model"),
      (dec(0, Accepted, Reasons.Accepted, prompt = Some("p-v0")), "prompt"),
      (failedOther, "model")
    )
    bad.foreach { (d, what) =>
      val r = AdjudicationOverlay.overlay(fixtureGold, Vector(d), Expect)
      assert(r.left.exists(_.contains(s"has $what")), s"$what: $r")
    }
  }

  test("refusal: the same candidate twice, a candidate outside the queue, an ineligible one") {
    val g = fixtureGold

    def run(ds: MatchDecision*) = AdjudicationOverlay.overlay(g, ds.toVector, Expect)

    val dup = run(accept(0), reject(0))
    assert(dup.left.exists(_.contains("more than one decision")), dup.toString)
    val out = run(dec(0, Accepted, Reasons.Accepted, candidate = Some("mc:no")))
    assert(out.left.exists(_.contains("not in the queue")), out.toString)
    val inel = run(accept(9))
    assert(inel.left.exists(_.contains("not eligible")), inel.toString)
    val ids = run(dec(0, Accepted, Reasons.Accepted, right = Some("am:zz")))
    assert(ids.left.exists(_.contains("IDs other than")), ids.toString)
    val conflict = run(dec(0, Conflict, Reasons.Accepted))
    assert(conflict.left.exists(_.contains("CONFLICT")), conflict.toString)
    // One bad decision refuses the whole overlay, even beside good ones.
    assert(run((fixtureDecisions :+ accept(9))*).isLeft)
  }

  test("decisions file: strict JSON lines, blank lines skipped, a bad line refused") {
    val text = fixtureDecisions.map(Json.encode(_)).mkString("\n", "\n\n", "\n")
    assertEquals(ok(AdjudicationOverlay.parseDecisions(text)), fixtureDecisions)
    val extra = Json.encode(accept(0)).dropRight(1) + ""","reasoning":"x"}"""
    val r     = AdjudicationOverlay.parseDecisions(extra)
    assert(r.left.exists(_.startsWith("decision line 1")), r.toString)
  }

  test("per-entity totals over every path, weighted and unweighted, without and with overlay") {
    val g     = fixtureGold
    val o     = ok(AdjudicationOverlay.overlay(g, fixtureDecisions, Expect))
    val base  = AdjudicationOverlay.unweightedTotals(g.rows)
    val after = AdjudicationOverlay.unweightedTotals(o.gold.rows)
    val types = Vector(MatchEntityType.AuthorMention, MatchEntityType.Work)
    assertEquals(after.map(_.entityType), types)
    val (b, a) = (base.head, after.head)
    // Researcher, without: only the accepted row 9 is decided. With: rows 0 and 9 TP, row 1 TN.
    assertEquals((b.tp, b.fp, b.tn, b.fn), (1.0, 0.0, 0.0, 0.0))
    assertEquals((a.tp, a.fp, a.tn, a.fn), (2.0, 0.0, 1.0, 0.0))
    assertEquals((b.precision, a.precision), (Some(1.0), Some(1.0)))
    assertEqualsDouble(b.recall.get, 1.0 / 4.0, 1e-12)
    assertEqualsDouble(a.recall.get, 2.0 / 4.0, 1e-12)
    assertEqualsDouble(a.coverage.get, 3.0 / 7.0, 1e-12)
    // Work: the LLM accept of a `different` pair is a false positive; recall has no denominator.
    val w = after(1)
    assertEquals((w.tp, w.fp, w.precision, w.recall), (0.0, 1.0, Some(0.0), None))
    assertEquals(base(1).precision, None)

    val weights = Map(LlmStratum -> 10.0, AccStratum -> 2.0, WStratum -> 5.0)
    val wa      = ok(AdjudicationOverlay.weightedTotals(o.gold.rows, weights)).head
    assertEquals((wa.tp, wa.tn, wa.labeled), (12.0, 10.0, 62.0))
    assertEqualsDouble(wa.recall.get, 12.0 / 32.0, 1e-12)
    assertEqualsDouble(wa.coverage.get, 22.0 / 62.0, 1e-12)
    assert(AdjudicationOverlay.weightedTotals(o.gold.rows, weights - WStratum).isLeft)
  }

  // EvaluateGoldMain end to end, on temporary files.

  private def write(dir: Path, name: String, text: String): Path =
    Files.write(dir.resolve(name), text.getBytes(StandardCharsets.UTF_8))

  private def entry(s: String, a: Int, n: Int): ujson.Value =
    ujson.Obj(
      "stratum"     -> s,
      "available"   -> ujson.Num(a),
      "selected"    -> ujson.Num(n),
      "calibration" -> ujson.Num(0),
      "test"        -> ujson.Num(n)
    )

  private final case class Inputs(gold: Path, prov: Path, decisions: Path, summary: Path)

  private def files(
      sum: ujson.Value = summary(),
      decisions: Vector[MatchDecision] = fixtureDecisions
  ): Inputs =
    val dir    = Files.createTempDirectory("er-overlay-suite")
    val strata = Vector(entry(LlmStratum, 90, 9), entry(AccStratum, 10, 1), entry(WStratum, 5, 1))
    val prov   = ujson.Obj(
      "queueVersion"  -> "er-review-queue-v4",
      "policyVersion" -> Policy,
      "strata"        -> ujson.Arr(strata*)
    )
    val jsonl = decisions.map(Json.encode(_)).mkString("", "\n", "\n")
    Inputs(
      write(dir, "gold.tsv", goldText(fixtureCells, Cols)),
      write(dir, "prov.json", ujson.write(prov)),
      write(dir, "decisions.jsonl", jsonl),
      write(dir, "summary.json", ujson.write(sum))
    )

  private def baseArgs(f: Inputs): Vector[String] =
    Vector("--gold", f.gold.toString, "--provenance", f.prov.toString)

  private def flagArgs(f: Inputs): Vector[String] =
    Vector(
      "--adjudication",
      f.decisions.toString,
      "--adjudication-summary",
      f.summary.toString,
      "--adjudication-model",
      Model,
      "--adjudication-scope",
      Scope
    )

  private val NewTags = Vector(
    "ADJUDICATION_",
    EvaluateGoldMain.WithAdjudication,
    EvaluateGoldMain.LlmPath,
    "ENTITY_TOTALS"
  )

  private val AllCounts =
    "ADJUDICATION_COUNTS rows=all decisions=8 accept=3 reject=2 abstain=2 abstain_invalid=1 " +
      "failed=1 no_decision=2"

  test("without the flags the output is the baseline; with them the baseline is a prefix") {
    // The baseline is composed below exactly as before the overlay existed.
    val f        = files()
    val baseline = ok(EvaluateGoldMain.run(baseArgs(f).toArray))
    val set      = ok(GoldSet.read(f.gold))
    val design   = ok(SamplingDesign.read(f.prov))
    val weights  = design.decidedWeights(set)
    val rep      = ok(Evaluation.run(set, weights, EvaluateGoldMain.Grid, 0.95, 0.95))
    val head     = Vector(
      s"PREDICTIONS source=frozen-queue-columns policy=$Policy queue=er-review-queue-v4",
      "UNLABELED rows=3",
      EvaluateGoldMain.Assumption
    )
    val coverage = EvaluateGoldMain.coverageLines(design.coverage(set))
    assertEquals(baseline, head ++ coverage ++ EvaluateGoldMain.report(rep))
    assert(!baseline.exists(l => NewTags.exists(l.startsWith)), baseline.mkString("\n"))

    val withOverlay = ok(EvaluateGoldMain.run((baseArgs(f) ++ flagArgs(f)).toArray))
    assertEquals(withOverlay.take(baseline.size), baseline)
    val extra = withOverlay.drop(baseline.size)
    assert(extra.contains(AllCounts), extra.mkString("\n"))
    val unlabelled = "ADJUDICATION_COUNTS rows=unlabelled decisions=2 accept=1"
    assert(extra.exists(_.startsWith(unlabelled)), extra.mkString("\n"))
    val withTag = s"${EvaluateGoldMain.WithAdjudication} UNWEIGHTED_METRICS"
    assert(extra.exists(_.startsWith(withTag)), extra.mkString("\n"))
    val llm = extra.filter(_.startsWith(EvaluateGoldMain.LlmPath))
    assert(llm.nonEmpty && llm.forall(_.contains("path=LLM_ADJUDICATED")), llm.mkString("\n"))
    val totals = extra.filter(_.startsWith("ENTITY_TOTALS"))
    // Two variants, two bases, two entity types.
    assertEquals(totals.size, 8)
    assert(totals.forall(l => l.contains("precision=") && l.contains("recall=")))
    val researcher = totals.filter(_.contains("entity=AUTHOR_MENTION"))
    val plainWith  = researcher.filter(_.contains("variant=with-adjudication"))
    val unweighted = plainWith.filter(_.contains(EvaluateGoldMain.NotPopulation))
    assertEquals(unweighted.size, 1)
    assert(unweighted.head.contains("tp=2.00 fp=0.00 tn=1.00 fn=0.00"), unweighted.head)
  }

  test("the flags go together, need frozen predictions, and refuse a mismatched summary") {
    val f       = files()
    val partial = EvaluateGoldMain.run((baseArgs(f) ++ flagArgs(f).take(4)).toArray)
    assert(partial.left.exists(_.contains("--adjudication-model")), partial.toString)
    val redecide = Vector("--predictions", "redecide", "--run-root", "/nonexistent")
    val r        = EvaluateGoldMain.run((baseArgs(f) ++ redecide ++ flagArgs(f)).toArray)
    assert(r.left.exists(_.contains("frozen predictions only")), r.toString)
    val wrongModel = flagArgs(f).updated(5, "other-model")
    val m          = EvaluateGoldMain.run((baseArgs(f) ++ wrongModel).toArray)
    assert(m.left.exists(_.contains("modelId")), m.toString)
    val g = files(summary(scope = "queue:other.tsv"))
    val s = EvaluateGoldMain.run((baseArgs(g) ++ flagArgs(g)).toArray)
    assert(s.left.exists(_.contains("scope")), s.toString)
  }

  test("an earlier prompt version's run is scored only when its version is named") {
    val v1 = AdjudicationPrompt.V1.version
    assertNotEquals(v1, Prompt)
    val v1Decs = fixtureDecisions.map(d => d.copy(promptVersion = d.promptVersion.map(_ => v1)))
    val f      = files(summary(prompt = v1), v1Decs)
    val flag   = EvaluateGoldMain.PromptVersionFlag
    // By default the overlay expects the current prompt version.
    val dflt = EvaluateGoldMain.run((baseArgs(f) ++ flagArgs(f)).toArray)
    assert(dflt.left.exists(_.contains("promptVersion")), dflt.toString)
    // Named, the v1 run is scored exactly as a current-version run with the same verdicts.
    val named = ok(EvaluateGoldMain.run((baseArgs(f) ++ flagArgs(f) ++ Vector(flag, v1)).toArray))
    assert(named.contains(AllCounts), named.mkString("\n"))
    assert(named.exists(_.contains(s"prompt=$v1")), named.mkString("\n"))
    val c       = files()
    val current = ok(EvaluateGoldMain.run((baseArgs(c) ++ flagArgs(c)).toArray))
    assertEquals(named.map(_.replace(s"prompt=$v1 ", s"prompt=$Prompt ")), current)
    // An unknown version, a missing value, or the flag without the overlay is refused.
    val unknown = EvaluateGoldMain.run((baseArgs(f) ++ flagArgs(f) ++ Vector(flag, "p-v9")).toArray)
    assert(unknown.left.exists(_.contains("unknown prompt version")), unknown.toString)
    val missing = EvaluateGoldMain.run((baseArgs(f) ++ flagArgs(f) :+ flag).toArray)
    assert(missing.left.exists(_.contains("needs a value")), missing.toString)
    val alone = EvaluateGoldMain.run((baseArgs(f) ++ Vector(flag, v1)).toArray)
    assert(alone.left.exists(_.contains("overlay only")), alone.toString)
  }
