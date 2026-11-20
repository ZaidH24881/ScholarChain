package scholarchain.entityresolution.policy

import scholarchain.core.*
import scholarchain.entityresolution.{
  ErFixtures,
  MentionContext,
  ResearcherFeatures as R,
  WorkFeatures as W
}
import PolicyFixtures.*

/**
 * Policy amendment `er-v4` (2026-11-20, Phase 11 human rulings 1 and 2). Records are built with
 * [[ErFixtures]] and features by the production `ResearcherFeatures`, `WorkFeatures`, and
 * `SupplementaryFeatures`, as a production decision path computes them. No gold label is read.
 */
class ErV4AmendmentSuite extends munit.FunSuite:

  private def ok[A](e: Either[String, A]): A = e.fold(x => fail(x), identity)

  private val Rules = MatchPolicy.Rules

  // ---- ruling 1: generic titles ------------------------------------------------------------------

  private def workCandidate(a: WorkRecord, b: WorkRecord): MatchCandidate =
    candidate(MatchEntityType.Work, a.workId, b.workId, W.compute(a, b), a.source, b.source)

  private def decideWorks(a: WorkRecord, b: WorkRecord): PolicyDecision =
    val c = workCandidate(a, b)
    ok(MatchPolicy.decide(c, SupplementaryFeatures.workRecords(a, b, None), Cfg, Ctx))

  private def editorial(key: String, venue: String, title: String = "Editorial."): WorkRecord =
    ErFixtures.work(
      SourceType.Dblp,
      key,
      title,
      Some(2020),
      Some(venue),
      authorNames = Vector("Wei Zhang")
    )

  test("the generic-title list: whole folded titles only, in any case or punctuation") {
    val generic = Vector(
      "Editorial.",
      "EDITORIAL",
      "Guest Editorial",
      "Preface",
      "Foreword.",
      "Introduction",
      "Front Matter",
      "Erratum",
      "Corrigendum",
      "In Memoriam",
      "Message from the Chairs",
      "Editor's Note"
    )
    generic.foreach(t => assert(GenericTitles.isGeneric(t), t))
    val specific = Vector(
      "Introduction to graph mining",
      "Editorial policies for open data",
      "Graph mining at scale",
      "",
      null
    )
    specific.foreach(t => assert(!GenericTitles.isGeneric(t), String.valueOf(t)))
    assertEquals(GenericTitles.Version, "gtl-v1")
  }

  test("ruling 1: two distinct Editorials by namesakes in two journals do not merge") {
    val a = editorial("journals/x/Zhang20", "dblp-venue:journals/x")
    val b = editorial("journals/y/Zhang20", "dblp-venue:journals/y")
    val f = W.compute(a, b)
    // The er-v3 deterministic rule's conditions all hold (B02-1).
    assertEquals(
      (f(W.TitleExact), f(W.YearGap), f(W.FirstAuthorSurname), f(W.AuthorCountGap)),
      (1.0, 0.0, 1.0, 0.0)
    )
    val supp = SupplementaryFeatures.workRecords(a, b, None)
    assertEquals(supp(SupplementaryFeatures.GenericTitle), 1.0)
    assertEquals(supp(SupplementaryFeatures.SourceKeyEqual), 0.0)
    val d = decideWorks(a, b)
    assertNotEquals(d.outcome, MatchOutcome.Accepted, d.toString)
    assertEquals(d.outcome, MatchOutcome.Unresolved)
    assertEquals(d.decision.confidence, 0.0)
    assert(d.decision.rulesFired.contains(Rules.GenericTitleNoMerge), d.decision.rulesFired)
    assert(!d.decision.rulesFired.contains(Rules.WorkBibliographicEqual), d.decision.rulesFired)
    assert(d.decision.reasonCodes.contains(Rules.GenericTitleNoMerge), d.decision.reasonCodes)
    // The blocked pair is never sent to the LLM, which would see only the same title evidence.
    assert(!scholarchain.entityresolution.adjudication.Adjudication.eligible(d))
  }

  test("ruling 1: the same venue and year without key agreement still do not merge") {
    val a = editorial("journals/x/Zhang20a", "dblp-venue:journals/x")
    val b = editorial("journals/x/Zhang20b", "dblp-venue:journals/x", "Editorial")
    val d = decideWorks(a, b)
    assertNotEquals(d.outcome, MatchOutcome.Accepted, d.toString)
    assert(d.decision.rulesFired.contains(Rules.GenericTitleNoMerge), d.decision.rulesFired)
  }

  test("ruling 1: the same Editorial by DOI merges on the exact-ID path") {
    // Two source records of one DOI are one work ID (core derivation): the identifier merges them.
    val doi  = Some("10.5555/editorial.2020")
    val dblp = ErFixtures.work(
      SourceType.Dblp,
      "journals/x/Zhang20",
      "Editorial.",
      Some(2020),
      Some("dblp-venue:journals/x"),
      doi = doi,
      authorNames = Vector("Wei Zhang")
    )
    val cr = ErFixtures.work(
      SourceType.Crossref,
      "10.5555/editorial.2020",
      "Editorial",
      Some(2020),
      None,
      doi = doi,
      authorNames = Vector("W. Zhang")
    )
    assertEquals(cr.workId, dblp.workId)
    // A candidate whose records agree on the DOI is ACCEPTED, generic title or not.
    val f = workFeatures(
      W.TitlesPresent     -> 1.0,
      W.TitleExact        -> 1.0,
      W.TitleTokenJaccard -> 1.0,
      W.TitleLevenshtein  -> 1.0,
      W.DoiPresent        -> 1.0,
      W.DoiEqual          -> 1.0
    )
    val supp = Map(
      SupplementaryFeatures.GenericTitle   -> 1.0,
      SupplementaryFeatures.SourceKeyEqual -> 0.0
    )
    val d = ok(MatchPolicy.decide(work(f), supp, Cfg, Ctx))
    assertEquals((d.outcome, d.path), (MatchOutcome.Accepted, MatchPath.ExactId))
    assertEquals(d.decision.confidence, 1.0)
    // The merge-blocking finding never turns a shared identifier into a CONFLICT.
    assert(!d.decision.rulesFired.exists(_.startsWith(Rules.ExactIdConflict)), d.toString)
    // And a DOI disagreement is still a reject.
    val other = workFeatures(W.TitlesPresent -> 1.0, W.TitleExact -> 1.0, W.DoiPresent -> 1.0)
      .updated(W.DoiConflict, 1.0)
    val r = ok(MatchPolicy.decide(work(other), supp, Cfg, Ctx))
    assertEquals((r.outcome, r.path), (MatchOutcome.Rejected, MatchPath.ExactId))
  }

  test("ruling 1: venue + year + source-key agreement merges a generic title") {
    // One DBLP record seen twice, once without its DOI: two work IDs, one DBLP key.
    val withDoi = ErFixtures.work(
      SourceType.Dblp,
      "journals/x/Zhang20",
      "Editorial.",
      Some(2020),
      Some("dblp-venue:journals/x"),
      doi = Some("10.5555/editorial.2020"),
      authorNames = Vector("Wei Zhang")
    )
    val noDoi = editorial("journals/x/Zhang20", "dblp-venue:journals/x")
    assertNotEquals(withDoi.workId, noDoi.workId)
    val supp = SupplementaryFeatures.workRecords(withDoi, noDoi, None)
    assertEquals(supp(SupplementaryFeatures.SourceKeyEqual), 1.0)
    val d = decideWorks(withDoi, noDoi)
    assertEquals((d.outcome, d.path), (MatchOutcome.Accepted, MatchPath.DeterministicBibliographic))
    assertEquals(d.decision.rulesFired, Vector(Rules.GenericTitleKeyEqual))
    // A different year breaks the agreement.
    val later = noDoi.copy(year = Some(2021))
    val l     = decideWorks(withDoi, later)
    assertNotEquals(l.outcome, MatchOutcome.Accepted, l.toString)
  }

  test("ruling 1: a non-generic title keeps the title rule; an unread title never gets it") {
    val a = ErFixtures.work(
      SourceType.Dblp,
      "conf/a/P1",
      "Graph mining at scale",
      Some(2020),
      Some("dblp-venue:conf/a"),
      authorNames = Vector("Ann Lee")
    )
    val b = a.copy(
      workId = ErFixtures
        .work(SourceType.Dblp, "conf/a/P2", "x", Some(2020), authorNames = Vector("Ann Lee"))
        .workId,
      sourceRecordId = "conf/a/P2"
    )
    val d = decideWorks(a, b)
    assertEquals(
      SupplementaryFeatures.workRecords(a, b, None)(SupplementaryFeatures.GenericTitle),
      0.0
    )
    assertEquals(d.decision.rulesFired, Vector(Rules.WorkBibliographicEqual))
    assertEquals(d.outcome, MatchOutcome.Accepted)
    // Without the records (indicator absent), a generic title cannot be ruled out: no title rule.
    val c      = workCandidate(a, b)
    val unread = SupplementaryFeatures.works(a.source, b.source, None)
    assertEquals(MatchPolicy.deterministic(c, unread), None)
  }

  test("ruling 1 is not part of the er-v2 reproduction") {
    val a = editorial("journals/x/Zhang20", "dblp-venue:journals/x")
    val b = editorial("journals/y/Zhang20", "dblp-venue:journals/y")
    val c = workCandidate(a, b)
    val s = SupplementaryFeatures.workRecords(a, b, None)
    assertEquals(
      MatchPolicy.deterministic(c, s, PolicyVariant.ErV2),
      Some(DeterministicFinding(true, Rules.WorkBibliographicEqual))
    )
  }

  // ---- ruling 2: weak coauthor evidence --------------------------------------------------------

  private val Venue = Some("dblp-venue:conf/cvpr")

  /**
   * "Wei Wang 0001" and "Wei Wang 0003", each with one coauthor that folds to `zhang|y`. Wei Wang
   * is second on one work and first on the other, so the author-order terms add 0 and the score is
   * exactly the reviewer's arithmetic.
   */
  private def weiWangPair(
      venueA: Option[String],
      venueB: Option[String],
      affiliation: Vector[String] = Vector.empty
  ): (MatchCandidate, Map[String, Double]) =
    val wa = ErFixtures.work(
      SourceType.Dblp,
      "conf/cvpr/WangZ20",
      "Scene parsing",
      Some(2020),
      venueA,
      authorNames = Vector("Yi Zhang", "Wei Wang 0001")
    )
    val wb = ErFixtures.work(
      SourceType.Dblp,
      "conf/cvpr/WangZ21",
      "Video detection",
      Some(2021),
      venueB,
      authorNames = Vector("Wei Wang 0003", "Yu Zhang 0002")
    )
    val ma = wa.authors(1).copy(affiliationIds = affiliation)
    val mb = wb.authors(0).copy(affiliationIds = affiliation)
    val f  = R.compute(
      MentionContext.fromWork(wa, ma),
      MentionContext.fromWork(wb, mb)
    )
    val c    = candidate(MatchEntityType.AuthorMention, ma.mentionId, mb.mentionId, f)
    val supp = SupplementaryFeatures.mentions(ma, Some(2), mb, Some(2), None)
    (c, supp)

  private def decided(p: (MatchCandidate, Map[String, Double])): PolicyDecision =
    ok(MatchPolicy.decide(p._1, p._2, Cfg, Ctx))

  test("ruling 2: the WO 02 B02-2 case without a shared venue is no longer ACCEPTED") {
    val (c, supp) = weiWangPair(Some("dblp-venue:conf/cvpr"), Some("dblp-venue:conf/iccv"))
    val f         = c.features
    assertEquals((f(R.SharedCoauthorCount), f(R.CoauthorJaccard), f(R.SameVenue)), (1.0, 1.0, 0.0))
    // The er-v3 arithmetic: -6.5 + 8.0 (names) + 1.2 + 1.0 (coauthor) - 0.15 (gap) + 0.2 = 3.75.
    val named = ScoringPolicy.ResearcherNameWeights.map((n, w) => f(n) * w).sum
    assertEqualsDouble(named, 8.0, 1e-9)
    val erV3Logit = -6.5 + named + 1.2 + 1.0 - 0.15 + 0.2
    assertEqualsDouble(erV3Logit, 3.75, 1e-9)
    assert(1.0 / (1.0 + math.exp(-erV3Logit)) >= Cfg.acceptThreshold)

    val d = decided((c, supp))
    // er-v4: the collision adds nothing without an independent signal: 3.75 - 2.2 = 1.55.
    assertEqualsDouble(d.score.logit, 1.55, 1e-9)
    assertNotEquals(d.outcome, MatchOutcome.Accepted, d.toString)
    assertEquals(d.outcome, MatchOutcome.Unresolved)
    assert(d.score.value < Cfg.acceptThreshold, d.score.toString)
    assert(
      d.decision.rulesFired.contains(ScoringPolicy.CoauthorCollisionUncorroborated),
      d.decision.rulesFired
    )
    // The coauthor terms are still listed, with weight 0, so the score stays explainable.
    val coauthor =
      d.score.terms.filter(t => t.name == R.SharedCoauthorCount || t.name == R.CoauthorJaccard)
    assertEquals(coauthor.map(_.contribution), Vector(0.0, 0.0))
  }

  test("ruling 2: with no venue on either side the collision alone also cannot merge") {
    val d = decided(weiWangPair(None, None))
    assertNotEquals(d.outcome, MatchOutcome.Accepted, d.toString)
    assert(d.decision.rulesFired.contains(ScoringPolicy.CoauthorCollisionUncorroborated))
  }

  test("ruling 2: an independent signal (shared affiliation) lets the coauthor evidence count") {
    val p = weiWangPair(
      Some("dblp-venue:conf/cvpr"),
      Some("dblp-venue:conf/iccv"),
      Vector("ror:00example1")
    )
    assertEquals(p._1.features(R.SharedAffiliationCount), 1.0)
    val d = decided(p)
    assert(!d.decision.rulesFired.contains(ScoringPolicy.CoauthorCollisionUncorroborated))
    // 3.75 + 1.0 (affiliation): the coauthor terms count again.
    assertEqualsDouble(d.score.logit, 4.75, 1e-9)
    assertEquals(d.outcome, MatchOutcome.Accepted)
  }

  test(
    "ruling 2 as written: the same venue is an independent signal, so the WO 02 venue case counts"
  ) {
    // Disclosed limitation (work order 28 report): the reviewer's headline case shares
    // dblp-venue:conf/cvpr, which ruling 2 lists as an independent signal, so the gate does not
    // apply and the er-v3 arithmetic (4.25) stands.
    val d = decided(weiWangPair(Venue, Venue))
    assertEquals(d.candidate.features(R.SameVenue), 1.0)
    assert(!d.decision.rulesFired.contains(ScoringPolicy.CoauthorCollisionUncorroborated))
    assertEqualsDouble(d.score.logit, 4.25, 1e-9)
  }

  test("ruling 2 is not part of the er-v2 reproduction") {
    val (c, supp) = weiWangPair(Some("dblp-venue:conf/cvpr"), Some("dblp-venue:conf/iccv"))
    val v2        = ok(MatchPolicy.decideAs(c, supp, Cfg, Ctx, PolicyVariant.ErV2))
    assert(!v2.decision.rulesFired.contains(ScoringPolicy.CoauthorCollisionUncorroborated))
    // er-v2 also scores the homonym conflict (-4.0): 3.75 - 4.0.
    assertEqualsDouble(v2.score.logit, -0.25, 1e-9)
    assertEquals(MatchPolicy.gates(c, PolicyVariant.ErV2), Vector.empty)
  }
