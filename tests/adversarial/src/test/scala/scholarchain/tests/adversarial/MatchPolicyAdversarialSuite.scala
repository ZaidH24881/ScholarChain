package scholarchain.tests.adversarial

import scholarchain.core.*
import scholarchain.core.config.{ConfigLoader, EntityResolutionConfig}
import scholarchain.entityresolution.{
  MentionContext,
  ResearcherBlocking,
  ResearcherFeatures as R,
  WorkFeatures as W
}
import scholarchain.entityresolution.policy.*
import scholarchain.hadoop.normalize.{AuthorInput, RecordBuilders}
import scholarchain.tests.adversarial.Adv.*

/**
 * Phase 11 work order 01, categories 3, 4, 6, and 9: duplicate and conflicting DOI records,
 * reordered author lists, conflicting researcher identifiers, and common-name resolution. Records
 * are built by the production Hadoop `RecordBuilders`, features by the production entity-resolution
 * `ResearcherFeatures` and `WorkFeatures`, and decisions by `MatchPolicy.decide` under the packaged
 * entity-resolution configuration (`ConfigLoader.loadEntityResolution`), exactly as a Hadoop
 * candidate would be decided.
 */
class MatchPolicyAdversarialSuite extends munit.FunSuite:

  private val st                          = settings()
  private val b                           = RecordBuilders(st)
  private val cfg: EntityResolutionConfig =
    ConfigLoader
      .loadEntityResolution(Map.empty)
      .fold(e => throw new IllegalStateException(e.toString), identity)
  private val ctx = DecisionContext(RunIdV, "2026-11-20T00:00:00Z")

  private val OrcidA = "orcid:0000-0002-1825-0097"
  private val OrcidB = s"orcid:0000-0001-5109-370${Orcid.checkCharacter("000000015109370")}"

  private def work(
      source: SourceType,
      recordId: String,
      title: String,
      year: Option[Int],
      authors: Seq[(String, Vector[String])],
      doi: Option[String] = None,
      arxiv: Option[String] = None,
      venue: Option[String] = None
  ): Either[scholarchain.hadoop.NormalizeFailure, WorkRecord] =
    // A Crossref record is keyed by its DOI (it has no source-native work ID).
    val d = doi.orElse(Option.when(source == SourceType.Crossref)(recordId))
    b.work(
      source,
      recordId,
      title,
      year,
      venue,
      d,
      arxiv,
      authors.toVector.map((n, ids) => AuthorInput(n, b.normalizedName(n), ids, Vector.empty)),
      None
    )

  private def ok(e: Either[scholarchain.hadoop.NormalizeFailure, WorkRecord]): WorkRecord =
    e.fold(f => fail(s"fixture work refused: $f"), identity)

  private def plain(names: String*): Seq[(String, Vector[String])] = names.map(_ -> Vector.empty)

  /** Decide the researcher pair (mention `i` of `wa`, mention `j` of `wb`) as J05 would form it. */
  private def decideMentions(wa: WorkRecord, i: Int, wb: WorkRecord, j: Int): PolicyDecision =
    val (ma, mb)           = (wa.authors(i), wb.authors(j))
    val ((l, lw), (r, rw)) =
      if ma.mentionId < mb.mentionId then ((ma, wa), (mb, wb)) else ((mb, wb), (ma, wa))
    val features =
      R.compute(MentionContext.fromWork(lw, l), MentionContext.fromWork(rw, r))
    val id = MatchCandidateId
      .derive(
        MatchEntityType.AuthorMention,
        l.mentionId,
        r.mentionId,
        R.FeatureSetVersion,
        st.policyVersion
      )
      .fold(fail(_), identity)
    val c = MatchCandidate(
      RecordKind.MatchCandidate.current,
      id,
      MatchEntityType.AuthorMention,
      l.mentionId,
      r.mentionId,
      lw.source,
      rw.source,
      Vector.empty,
      features,
      R.FeatureSetVersion,
      Provenance(
        SourceType.ScholarChain,
        st.snapshotTag,
        id,
        RunIdV,
        Some(st.policyVersion),
        None,
        RecordKind.MatchCandidate.current
      )
    )
    val supp =
      SupplementaryFeatures.mentions(l, Some(lw.authors.size), r, Some(rw.authors.size), None)
    MatchPolicy.decide(c, supp, cfg, ctx).fold(fail(_), identity)

  private def workCandidate(wa: WorkRecord, wb: WorkRecord): Either[String, MatchCandidate] =
    val (l, r) = if wa.workId < wb.workId then (wa, wb) else (wb, wa)
    MatchCandidateId
      .derive(MatchEntityType.Work, l.workId, r.workId, W.FeatureSetVersion, st.policyVersion)
      .map(id =>
        MatchCandidate(
          RecordKind.MatchCandidate.current,
          id,
          MatchEntityType.Work,
          l.workId,
          r.workId,
          l.source,
          r.source,
          Vector.empty,
          W.compute(l, r),
          W.FeatureSetVersion,
          Provenance(
            SourceType.ScholarChain,
            st.snapshotTag,
            id,
            RunIdV,
            Some(st.policyVersion),
            None,
            RecordKind.MatchCandidate.current
          )
        )
      )

  private def decideWorks(wa: WorkRecord, wb: WorkRecord): PolicyDecision =
    val c = workCandidate(wa, wb).fold(fail(_), identity)
    MatchPolicy
      .decide(c, SupplementaryFeatures.works(c.leftSource, c.rightSource, None), cfg, ctx)
      .fold(fail(_), identity)

  /**
   * A work pair decided as the production decision path decides it under er-v4: with both work
   * records read, so the supplementary features include the generic-title evidence (ruling 1).
   */
  private def decideWorksRead(wa: WorkRecord, wb: WorkRecord): PolicyDecision =
    val c      = workCandidate(wa, wb).fold(fail(_), identity)
    val (l, r) = if wa.workId < wb.workId then (wa, wb) else (wb, wa)
    MatchPolicy
      .decide(c, SupplementaryFeatures.workRecords(l, r, None), cfg, ctx)
      .fold(fail(_), identity)

  private def dblpWork(
      key: String,
      title: String,
      venue: String,
      doi: Option[String] = None
  ): WorkRecord =
    ok(
      work(
        SourceType.Dblp,
        key,
        title,
        Some(2020),
        plain("Wei Zhang"),
        doi = doi,
        venue = Some(venue)
      )
    )

  test("fixture: the packaged entity-resolution configuration is the one this policy implements") {
    assertEquals(cfg.policyVersion, ScoringPolicy.Version)
    assertEquals(MatchPolicy.checkConfig(cfg), Right(()))
  }

  // ---- 3. duplicate and conflicting DOI records ----------------------------------------------------

  test(
    "3. two source records with one DOI but conflicting titles share one work ID, so no work candidate can be formed"
  ) {
    val dblp = ok(
      work(
        SourceType.Dblp,
        "conf/adv/Dup1",
        "Graph mining at scale",
        Some(2019),
        plain("Ann Lee"),
        doi = Some("10.5555/adv.dup")
      )
    )
    val cr = ok(
      work(
        SourceType.Crossref,
        "10.5555/adv.dup",
        "A completely different title",
        Some(2021),
        plain("Bob Ray"),
        doi = Some("10.5555/adv.dup")
      )
    )
    assertEquals(dblp.workId, "doi:10.5555/adv.dup")
    assertEquals(cr.workId, dblp.workId)
    val refused = workCandidate(dblp, cr)
    assert(refused.left.exists(_.contains("self-pair")), refused.toString)
  }

  test(
    "3. a DOI that is not in normalized form never becomes a work record: it is a schema failure"
  ) {
    val r = work(
      SourceType.Crossref,
      "10.5555/adv.raw",
      "Raw DOI",
      Some(2020),
      plain("Ann Lee"),
      doi = Some("https://doi.org/10.5555/ADV.RAW")
    )
    assertEquals(r.left.map(_.reason), Left(scholarchain.hadoop.RejectReason.SchemaValidation))
  }

  test(
    "3. different DOIs on otherwise identical records are REJECTED with DOI_DISAGREEMENT, never merged"
  ) {
    val authors = plain("Ann Lee", "Bob Ray")
    val a       = ok(
      work(
        SourceType.Crossref,
        "10.5555/adv.d1",
        "Identical title",
        Some(2020),
        authors,
        doi = Some("10.5555/adv.d1"),
        venue = Some("dblp-venue:conf/x")
      )
    )
    val c = ok(
      work(
        SourceType.Crossref,
        "10.5555/adv.d2",
        "Identical title",
        Some(2020),
        authors,
        doi = Some("10.5555/adv.d2"),
        venue = Some("dblp-venue:conf/x")
      )
    )
    val d = decideWorks(a, c)
    assertEquals(d.outcome, MatchOutcome.Rejected)
    assertEquals(d.path, MatchPath.ExactId)
    assert(
      d.decision.reasonCodes.contains(MatchPolicy.Rules.disagreement(ExactIdKind.Doi.wire)),
      d.decision.reasonCodes
    )
    assertEquals(d.decision.confidence, 1.0)
  }

  test(
    "3. a shared arXiv ID with two different DOIs is a CONFLICT with zero confidence, never a merge"
  ) {
    val authors = plain("Ann Lee", "Bob Ray")
    val a       = ok(
      work(
        SourceType.Crossref,
        "10.5555/adv.v1",
        "Preprint and paper",
        Some(2020),
        authors,
        doi = Some("10.5555/adv.v1"),
        arxiv = Some("2001.00001")
      )
    )
    val c = ok(
      work(
        SourceType.Crossref,
        "10.5555/adv.v2",
        "Preprint and paper",
        Some(2020),
        authors,
        doi = Some("10.5555/adv.v2"),
        arxiv = Some("2001.00001")
      )
    )
    val d = decideWorks(a, c)
    assertEquals(d.outcome, MatchOutcome.Conflict)
    assertEquals(d.path, MatchPath.ExactId)
    assertEquals(d.decision.confidence, 0.0)
    assertEquals(d.exact.shared, Vector(ExactIdKind.Arxiv.wire))
    assertEquals(d.exact.conflicting, Vector(ExactIdKind.Doi.wire))
  }

  // ---- 4. reordered author lists -------------------------------------------------------------------

  test(
    "4. reordering the coauthors around a fixed author position changes no feature and no decision"
  ) {
    val a = ok(
      work(
        SourceType.Dblp,
        "conf/adv/R1",
        "Ordered",
        Some(2018),
        plain("Ann Lee", "Bob Ray", "Cy Fox", "Dee Moe")
      )
    )
    val b1 = ok(
      work(
        SourceType.Dblp,
        "conf/adv/R2",
        "Second",
        Some(2019),
        plain("Ann Lee", "Bob Ray", "Cy Fox", "Dee Moe")
      )
    )
    val b2 = ok(
      work(
        SourceType.Dblp,
        "conf/adv/R3",
        "Second",
        Some(2019),
        plain("Ann Lee", "Dee Moe", "Cy Fox", "Bob Ray")
      )
    )
    // Ann moved from first to last: the pair features (rft) still do not change.
    val b3 = ok(
      work(
        SourceType.Dblp,
        "conf/adv/R4",
        "Second",
        Some(2019),
        plain("Dee Moe", "Cy Fox", "Bob Ray", "Ann Lee")
      )
    )
    val f1 = R.compute(
      MentionContext.fromWork(a, a.authors(0)),
      MentionContext.fromWork(b1, b1.authors(0))
    )
    val f2 = R.compute(
      MentionContext.fromWork(a, a.authors(0)),
      MentionContext.fromWork(b2, b2.authors(0))
    )
    val f3 = R.compute(
      MentionContext.fromWork(a, a.authors(0)),
      MentionContext.fromWork(b3, b3.authors(3))
    )
    assertEquals(f2, f1)
    assertEquals(f3, f1)
    assertEquals(f1(R.SharedCoauthorCount), 3.0)
    assertEquals(f1(R.CoauthorJaccard), 1.0)
    val d1 = decideMentions(a, 0, b1, 0)
    val d2 = decideMentions(a, 0, b2, 0)
    assertEquals((d2.outcome, d2.path, d2.score), (d1.outcome, d1.path, d1.score))
  }

  test(
    "4. two records of one paper with reversed author order lose the first-author rule but are never REJECTED"
  ) {
    val names = Seq("Ann Lee", "Bob Ray", "Cy Fox")
    val a     = ok(
      work(
        SourceType.Dblp,
        "conf/adv/O1",
        "Same paper twice",
        Some(2020),
        plain(names*),
        venue = Some("dblp-venue:conf/adv")
      )
    )
    val c = ok(
      work(
        SourceType.Dblp,
        "conf/adv/O2",
        "Same paper twice",
        Some(2020),
        plain(names.reverse*),
        venue = Some("dblp-venue:conf/adv")
      )
    )
    val f = W.compute(a, c)
    assertEquals(f(W.TitleExact), 1.0)
    assertEquals(f(W.AuthorCountGap), 0.0)
    assertEquals(f(W.AuthorSurnameJaccard), 1.0)
    assertEquals(f(W.FirstAuthorSurname), 0.0)
    val d = decideWorks(a, c)
    // The deterministic equal-records rule needs the same first author, so it must not fire.
    assertEquals(d.path, MatchPath.Probabilistic)
    assertNotEquals(d.outcome, MatchOutcome.Rejected, d.toString)
    assertNotEquals(d.outcome, MatchOutcome.Conflict, d.toString)
  }

  // ---- 6 and 9. conflicting identifiers and common names ---------------------------------------------

  test("6. one mention holding two ORCIDs is an internal CONFLICT even against the same ORCID") {
    val a = ok(
      work(
        SourceType.Crossref,
        "10.5555/adv.p1",
        "Profile",
        Some(2020),
        Seq("Wei Wang" -> Vector(OrcidA, OrcidB))
      )
    )
    val c = ok(
      work(
        SourceType.Crossref,
        "10.5555/adv.p2",
        "Paper",
        Some(2021),
        Seq("Wei Wang" -> Vector(OrcidA))
      )
    )
    val d = decideMentions(a, 0, c, 0)
    assertEquals(d.outcome, MatchOutcome.Conflict)
    assertEquals(d.path, MatchPath.ExactId)
    assert(
      d.decision.reasonCodes.contains(MatchPolicy.Rules.ExactIdInternalConflict),
      d.decision.reasonCodes
    )
  }

  test(
    "9. a common name with one shared ORCID is ACCEPTED on the exact-ID path; with two ORCIDs it is REJECTED"
  ) {
    val a = ok(
      work(
        SourceType.Crossref,
        "10.5555/adv.o1",
        "First",
        Some(1995),
        Seq("Wei Wang" -> Vector(OrcidA))
      )
    )
    val c = ok(
      work(
        SourceType.Crossref,
        "10.5555/adv.o2",
        "Second",
        Some(2020),
        Seq("Wei Wang" -> Vector(OrcidA))
      )
    )
    val e = ok(
      work(
        SourceType.Crossref,
        "10.5555/adv.o3",
        "Third",
        Some(2020),
        Seq("Wei Wang" -> Vector(OrcidB))
      )
    )
    val same = decideMentions(a, 0, c, 0)
    assertEquals(
      (same.outcome, same.path, same.decision.confidence),
      (MatchOutcome.Accepted, MatchPath.ExactId, 1.0)
    )
    val diff = decideMentions(c, 0, e, 0)
    assertEquals((diff.outcome, diff.path), (MatchOutcome.Rejected, MatchPath.ExactId))
    assert(
      diff.decision.reasonCodes.contains(MatchPolicy.Rules.OrcidDisagreement),
      diff.decision.reasonCodes
    )
  }

  test(
    "9. thirty namesakes 'Wei Wang' without IDs or shared context share a block and are never merged"
  ) {
    // Each namesake has its own coauthor, year, and venue, written in a different spelling of the
    // common name. All 435 pairs meet in the surname-first-initial block; none may be ACCEPTED.
    val spellings = Vector("Wei Wang", "Wang, Wei", "WEI WANG", "Wéi Wáng", "Wei  Wang")
    // Two distinct letters per namesake, so no two namesakes share a coauthor surname or initial.
    def tag(i: Int): String = s"${('a' + i / 26).toChar}${('a' + i % 26).toChar}"
    val ws                  = (0 until 30).toVector.map(i =>
      ok(
        work(
          SourceType.Crossref,
          f"10.5555/adv.ww$i%02d",
          s"Unrelated topic number $i",
          Some(1990 + i),
          plain(spellings(i % spellings.size), s"Co${tag(i)} Other${tag(i)}"),
          venue = Some(s"dblp-venue:conf/v$i")
        )
      )
    )
    val sfi = s"${ResearcherBlocking.KeySetVersion}:sfi:wang|w"
    ws.foreach(w =>
      assert(
        ResearcherBlocking.keys(w.authors.head, w.authors).contains(sfi),
        w.authors.head.rawName
      )
    )
    val decisions = for
      i <- ws.indices
      j <- (i + 1) until ws.size
    yield decideMentions(ws(i), 0, ws(j), 0)
    assertEquals(decisions.size, 435)
    val accepted = decisions.filter(_.outcome == MatchOutcome.Accepted)
    assert(
      accepted.isEmpty,
      s"${accepted.size} namesake pairs merged, e.g. ${accepted.headOption.map(_.score)}"
    )
    assert(decisions.forall(_.path == MatchPath.Probabilistic), decisions.map(_.path).distinct)
    // An unresolved decision makes no identity claim.
    assert(
      decisions.filter(_.outcome == MatchOutcome.Unresolved).forall(_.decision.confidence == 0.0)
    )
  }

  test(
    "9. two different people with one common name on one work are REJECTED by the same-work rule"
  ) {
    val w = ok(
      work(
        SourceType.Dblp,
        "conf/adv/Twins",
        "Twin authors",
        Some(2020),
        plain("Wei Wang", "Wei Wang", "Ann Lee")
      )
    )
    val d = decideMentions(w, 0, w, 1)
    assertEquals(d.outcome, MatchOutcome.Rejected)
    assertEquals(d.path, MatchPath.DeterministicBibliographic)
    // er-v4 (human ruling 2; work orders 28 and 33): `rulesFired` is the full diagnostic list, so it
    // also names the ruling-2 gate, which is a true fact of this pair (the two mentions share the
    // surname-and-initial coauthor "Ann Lee" and nothing else). Exact equality is kept; the outcome
    // and the path are unchanged.
    assertEquals(
      d.decision.rulesFired,
      Vector(MatchPolicy.Rules.SameWork, ScoringPolicy.CoauthorCollisionUncorroborated)
    )
  }

  // ---- work order 32: human ruling 1 (generic titles), through MatchPolicy.decide with records ----

  test(
    "R1. two distinct Editorials by one name in one year never merge, in any spelling of the title"
  ) {
    // Control: the same pair with a specific title merges on the title rule, so the refusals
    // below come from the generic-title rule, not from missing evidence.
    val pa = dblpWork("journals/advx/Zhang20", "Graph mining at scale", "dblp-venue:journals/advx")
    val pb = dblpWork("journals/advy/Zhang20", "Graph mining at scale", "dblp-venue:journals/advy")
    val control = decideWorksRead(pa, pb)
    assertEquals(control.outcome, MatchOutcome.Accepted, control.toString)
    val spellings = Vector(
      ("Editorial.", "Editorial."),
      ("Editorial", "EDITORIAL"),
      ("Éditorial", "Editorial"),
      ("  Editorial  ", "Editorial:"),
      ("Guest Editorial", "Guest editorial."),
      ("Preface", "Preface"),
      ("Erratum", "Erratum."),
      ("Message from the Chairs", "Message from the chairs")
    )
    val merged = spellings.flatMap { (ta, tb) =>
      val a = dblpWork("journals/advx/Zhang20", ta, "dblp-venue:journals/advx")
      val b = dblpWork("journals/advy/Zhang20", tb, "dblp-venue:journals/advy")
      assertNotEquals(a.workId, b.workId)
      val d = decideWorksRead(a, b)
      Option.when(
        d.outcome == MatchOutcome.Accepted ||
          !d.decision.rulesFired.contains(MatchPolicy.Rules.GenericTitleNoMerge)
      )(s"'$ta' / '$tb': ${d.outcome} ${d.path} ${d.decision.rulesFired}")
    }
    assertEquals(merged, Vector.empty[String])
    // the same venue and year without the same DBLP key is still no merge evidence
    val sa   = dblpWork("journals/advx/Zhang20a", "Editorial", "dblp-venue:journals/advx")
    val sb   = dblpWork("journals/advx/Zhang20b", "Editorial", "dblp-venue:journals/advx")
    val same = decideWorksRead(sa, sb)
    assertNotEquals(same.outcome, MatchOutcome.Accepted, same.toString)
    assertEquals(same.decision.confidence, 0.0)
    // two Editorials whose DOIs disagree are REJECTED, never merged
    val da = dblpWork(
      "journals/advx/Zhang20",
      "Editorial",
      "dblp-venue:journals/advx",
      Some("10.5555/adv.ed1")
    )
    val db = dblpWork(
      "journals/advy/Zhang20",
      "Editorial",
      "dblp-venue:journals/advy",
      Some("10.5555/adv.ed2")
    )
    val dd = decideWorksRead(da, db)
    assertEquals((dd.outcome, dd.path), (MatchOutcome.Rejected, MatchPath.ExactId))
  }

  test("R1. the same Editorial by DOI merges: one work ID, and DOI equality on a candidate") {
    val doi  = Some("10.5555/adv.editorial")
    val dblp = dblpWork("journals/advx/Zhang20", "Editorial.", "dblp-venue:journals/advx", doi)
    val cr   = ok(
      work(
        SourceType.Crossref,
        "10.5555/adv.editorial",
        "EDITORIAL",
        Some(2020),
        plain("W. Zhang"),
        doi = doi
      )
    )
    // the production record builders give both source records the one DOI-derived work ID
    assertEquals(
      (dblp.workId, cr.workId),
      ("doi:10.5555/adv.editorial", "doi:10.5555/adv.editorial")
    )
    assert(workCandidate(dblp, cr).left.exists(_.contains("self-pair")))
    // a candidate whose two records still carry one DOI under different work IDs (for example a
    // record keyed before its DOI was known) is ACCEPTED on the exact-ID path, generic title or not
    val keyed = dblpWork("journals/advx/Zhang20", "Editorial.", "dblp-venue:journals/advx")
    assertNotEquals(keyed.workId, cr.workId)
    val pair = cr.copy(workId = keyed.workId)
    assertEquals(
      SupplementaryFeatures.workRecords(dblp, pair, None)(SupplementaryFeatures.GenericTitle),
      1.0
    )
    val d = decideWorksRead(dblp, pair)
    assertEquals(
      (d.outcome, d.path, d.decision.confidence),
      (MatchOutcome.Accepted, MatchPath.ExactId, 1.0)
    )
    assert(!d.decision.rulesFired.contains(MatchPolicy.Rules.GenericTitleNoMerge), d.toString)
  }
