package scholarchain.rag

import scholarchain.core.*
import scholarchain.rag.runtime.*
import scholarchain.storage.*
import RagTestSupport.*
import RuntimeFixture.*

// Phase 9 work order 08 (review 07, F1 and F2): a claim's communityId, componentId, and works
// verify only against a cited fact about the claim's own researchers, and R7 matches full names
// case-insensitively. Each repair has a test that is VERIFIED without it.
class RuntimeVerifierSubjectSuite extends munit.FunSuite:
  private val cfg      = RuntimeTestSupport.cfg
  private val facts    = FactBuilder(Snapshot, Run, "test")
  private val reads    = RuntimeFixture.Reads()
  private val verifier = ClaimVerifier(cfg)
  private val names    = people.map(p => (p.id, p.name)).toMap
  private val window   = cfg.nameOf(Recent).get
  private val Tied     = VerifierText.NotHeld

  private def get[A](e: Either[StorageError, A]): A = e.fold(x => fail(x.toString), identity)

  private def metric(p: P): GraphFact = facts.metric(metricsOf(p.id, Recent).get, 0, None, names)

  private def membership(p: P): GraphFact =
    val kind = RecordKind.CommunityMembership
    val src  = prov(kind, p.id)
    val m    = CommunityMembership(kind.current, p.id, Recent, communityOf(p.id), 3, src)
    facts.community(m, None, names)

  private def component(p: P): GraphFact =
    val m = metricsOf(p.id, Recent).get
    facts.component(m, get(reads.component(m.componentId, Recent)).get, names)

  // Alan's only neighbour community in 2015-2026 is Grace's (through the Alan-Grace edge).
  private def neighbour(p: P): GraphFact =
    val ns = get(reads.neighbourCommunities(p.id, Recent, 10))._2
    facts.neighbour(p.id, ns.head, Recent, 0, names)

  private def work(p: P, id: String): GraphFact =
    facts.work(p.id, WorkNode(id, Some(s"Title of $id"), Some(2018), None), 0, names)

  private def bundle(fs: GraphFact*): BuiltBundle =
    val b = EvidenceBuilder(cfg.evidence, RuntimeTestSupport.estimator)
    ok(b.build("q-subject", Snapshot, Run, Policy, fs.toVector, Vector.empty))

  private def idOf(b: BuiltBundle, f: GraphFact): String =
    b.graph.find(_._2 == f).get._1.evidenceId

  private def claim(
      kind: ClaimKind,
      text: String,
      ev: Vector[String],
      who: Vector[String],
      qs: Vector[ClaimQuantity] = Vector.empty,
      works: Vector[WorkRef] = Vector.empty,
      community: Option[String] = None,
      comp: Option[String] = None
  ): Claim =
    val v = ClaimValues(who, None, qs, works, None, community, comp)
    Claim("c1", kind, text, ev, v, None)

  private def links(p: P, n: Int): ClaimQuantity =
    val f = QuantityField.LinksIntoCommunity
    ClaimQuantity(f, Some(p.id), None, Some(window), false, BigDecimal(n))

  private def status(c: Claim, b: BuiltBundle): VerificationStatus =
    verifier.check(c, b, Vector.empty).status

  // ------------------------------------------------------------------ communityId

  test("F1: a membership claim with a NEIGHBOUR_COMMUNITY communityId is UNSUPPORTED") {
    val near  = neighbour(Alan)
    val b     = bundle(near)
    val text  = "Alan Turing is a member of that collaboration community."
    val ev    = Vector(idOf(b, near))
    val c     = claim(ClaimKind.Community, text, ev, Vector(Alan.id), community = near.communityId)
    val check = verifier.check(c, b, Vector.empty)
    assertEquals(near.communityId, Some(communityOf(Grace.id)))
    assertEquals(check.status, VerificationStatus.Unsupported)
    assert(check.reasons.exists(_.contains(Tied)), check.reasons)
  }

  test("F1: the neighbour ID is UNSUPPORTED, not CONFLICTING, beside the own community fact") {
    val near  = neighbour(Alan)
    val own   = membership(Alan)
    val b     = bundle(near, own)
    val ev    = Vector(idOf(b, near), idOf(b, own))
    val text  = "Alan Turing belongs to this community."
    val who   = Vector(Alan.id)
    val wrong = claim(ClaimKind.Community, text, ev, who, community = near.communityId)
    val right = claim(ClaimKind.Community, text, ev, who, community = own.communityId)
    assertEquals(status(wrong, b), VerificationStatus.Unsupported)
    assertEquals(status(right, b), VerificationStatus.Verified)
  }

  test("F1: a neighbour claim that states its subject's links into the community is VERIFIED") {
    val near = neighbour(Alan)
    val b    = bundle(near)
    val text = "Alan Turing has 1 coauthor link into a neighbouring community."
    val ev   = Vector(idOf(b, near))
    val qs   = Vector(links(Alan, 1))
    val cid  = near.communityId
    val c    = claim(ClaimKind.Community, text, ev, Vector(Alan.id), qs, community = cid)
    assertEquals(status(c, b), VerificationStatus.Verified)
  }

  test("F1: a communityId taken from the other subject's community fact is UNSUPPORTED") {
    val ada  = membership(Ada)
    val wen  = membership(Wen1)
    val b    = bundle(ada, wen)
    val ev   = Vector(idOf(b, ada), idOf(b, wen))
    val text = "Ada Lovelace belongs to this community."
    val c    = claim(ClaimKind.Community, text, ev, Vector(Ada.id), community = wen.communityId)
    assertEquals(status(c, b), VerificationStatus.Unsupported)
  }

  // ------------------------------------------------------------------ componentId

  test("F1: a componentId taken from the other subject's component fact is UNSUPPORTED") {
    val ada   = component(Ada)
    val wen   = component(Wen1)
    val b     = bundle(ada, wen)
    val ev    = Vector(idOf(b, ada), idOf(b, wen))
    val text  = "Ada Lovelace is in this connected component."
    val who   = Vector(Ada.id)
    val cross = claim(ClaimKind.MetricValue, text, ev, who, comp = wen.componentId)
    val own   = claim(ClaimKind.MetricValue, text, ev, who, comp = ada.componentId)
    val check = verifier.check(cross, b, Vector.empty)
    assertNotEquals(ada.componentId, wen.componentId)
    assertEquals(check.status, VerificationStatus.Unsupported)
    assert(check.reasons.exists(_.contains(Tied)), check.reasons)
    assertEquals(status(own, b), VerificationStatus.Verified)
  }

  test("F1: a componentId cited only from the other subject's metric fact is UNSUPPORTED") {
    val wen  = metric(Wen1)
    val b    = bundle(wen)
    val ev   = Vector(idOf(b, wen))
    val text = "Ada Lovelace is in this connected component."
    val c    = claim(ClaimKind.MetricValue, text, ev, Vector(Ada.id), comp = wen.componentId)
    assertEquals(status(c, b), VerificationStatus.Unsupported)
  }

  // ------------------------------------------------------------------ works

  private val adaTeam: String = metricsOf(Ada.id, Recent).get.maximumTeamWorkIds.head

  private val adaOther: String =
    neighbours(Ada.id, Recent).flatMap(_.representativeWorkIds).find(_ != adaTeam).get

  private val teamText = "Ada Lovelace's largest team worked on this paper."

  test("F1: a TEAM_SIZE work that is not in maximumTeamWorkIds is UNSUPPORTED") {
    val m     = metric(Ada)
    val w     = work(Ada, adaOther)
    val b     = bundle(m, w)
    val ev    = Vector(idOf(b, m), idOf(b, w))
    val ws    = Vector(WorkRef(adaOther, None))
    val c     = claim(ClaimKind.TeamSize, teamText, ev, Vector(Ada.id), works = ws)
    val check = verifier.check(c, b, Vector.empty)
    assert(!m.works.exists(_.workId == adaOther))
    assertEquals(check.status, VerificationStatus.Unsupported)
    assert(check.reasons.exists(_.contains("is not a TEAM_SIZE work")), check.reasons)
  }

  test("F1: a TEAM_SIZE work from maximumTeamWorkIds is VERIFIED, with the WORK fact's title") {
    val m  = metric(Ada)
    val w  = work(Ada, adaTeam)
    val b  = bundle(m, w)
    val ev = Vector(idOf(b, m), idOf(b, w))
    val ws = Vector(WorkRef(adaTeam, Some(s"title of $adaTeam")))
    val c  = claim(ClaimKind.TeamSize, teamText, ev, Vector(Ada.id), works = ws)
    assertEquals(status(c, b), VerificationStatus.Verified)
  }

  test("F1: a TEAM_SIZE work of the other subject's metric fact is UNSUPPORTED") {
    val ada = metric(Ada)
    val wen = metric(Wen1)
    val b   = bundle(ada, wen)
    val ev  = Vector(idOf(b, ada), idOf(b, wen))
    val ws  = Vector(wen.works.head)
    val c   = claim(ClaimKind.TeamSize, teamText, ev, Vector(Ada.id), works = ws)
    assertEquals(status(c, b), VerificationStatus.Unsupported)
  }

  test("F1: a PUBLICATION work matches only a WORK fact of a claim researcher") {
    val alanOnly                                  = "doi:10.1000/alan-only"
    val m                                         = metric(Ada)
    val own                                       = work(Ada, adaOther)
    val alan                                      = work(Alan, alanOnly)
    val b                                         = bundle(m, own, alan)
    def pub(id: String, cited: GraphFact*): Claim =
      val ev   = cited.toVector.map(idOf(b, _))
      val ws   = Vector(WorkRef(id, None))
      val text = "Ada Lovelace published this paper."
      claim(ClaimKind.Publication, text, ev, Vector(Ada.id), works = ws)
    assertEquals(status(pub(adaOther, own), b), VerificationStatus.Verified)
    assertEquals(status(pub(alanOnly, own, alan), b), VerificationStatus.Unsupported)
    assertEquals(status(pub(adaTeam, m), b), VerificationStatus.Unsupported)
  }

  // ------------------------------------------------------------------ every researcher (F5)

  // Phase 9 work order 10 (review 09, F5; rulings-06 item 2): a claim that lists [Ada, Wen1] and
  // cites both researchers' facts may not borrow Wen1's value for Ada. Each test is VERIFIED
  // against the work order 08 rule, which accepted a value on a fact of ANY claim researcher.
  private val both     = Vector(Ada.id, Wen1.id)
  private val bothText = "Ada Lovelace and Wen Chen 0001 share this."

  test("F5: [Ada, Wen1] with Wen1's communityId is UNSUPPORTED") {
    val ada   = membership(Ada)
    val wen   = membership(Wen1)
    val b     = bundle(ada, wen)
    val ev    = Vector(idOf(b, ada), idOf(b, wen))
    val c     = claim(ClaimKind.Community, bothText, ev, both, community = wen.communityId)
    val check = verifier.check(c, b, Vector.empty)
    assertNotEquals(ada.communityId, wen.communityId)
    assertEquals(check.status, VerificationStatus.Unsupported)
    assert(check.reasons.exists(_.contains(Tied)), check.reasons)
    val adaOnly = claim(ClaimKind.Community, bothText, ev, both, community = ada.communityId)
    assertEquals(status(adaOnly, b), VerificationStatus.Unsupported)
  }

  test("F5: [Ada, Wen1] with Wen1's componentId is UNSUPPORTED") {
    val ada   = component(Ada)
    val wen   = component(Wen1)
    val b     = bundle(ada, wen)
    val ev    = Vector(idOf(b, ada), idOf(b, wen))
    val c     = claim(ClaimKind.MetricValue, bothText, ev, both, comp = wen.componentId)
    val check = verifier.check(c, b, Vector.empty)
    assertNotEquals(ada.componentId, wen.componentId)
    assertEquals(check.status, VerificationStatus.Unsupported)
    assert(check.reasons.exists(_.contains(Tied)), check.reasons)
  }

  test("F5: [Ada, Wen1] with Wen1's TEAM_SIZE work is UNSUPPORTED") {
    val ada   = metric(Ada)
    val wen   = metric(Wen1)
    val b     = bundle(ada, wen)
    val ev    = Vector(idOf(b, ada), idOf(b, wen))
    val ws    = Vector(WorkRef(wen.works.head.workId, None))
    val c     = claim(ClaimKind.TeamSize, bothText, ev, both, works = ws)
    val check = verifier.check(c, b, Vector.empty)
    assert(!ada.works.exists(_.workId == ws.head.workId))
    assertEquals(check.status, VerificationStatus.Unsupported)
    assert(check.reasons.exists(_.contains("of each of its researchers")), check.reasons)
  }

  test("F5: [Ada, Wen1] with Wen1's PUBLICATION work is UNSUPPORTED; a shared work is VERIFIED") {
    val wenOnly                                        = "doi:10.1000/wen-only"
    val shared                                         = "doi:10.1000/ada-wen-shared"
    val ada                                            = work(Ada, adaOther)
    val wen                                            = work(Wen1, wenOnly)
    val adaS                                           = work(Ada, shared)
    val wenS                                           = work(Wen1, shared)
    val b                                              = bundle(ada, wen, adaS, wenS)
    def pub(id: String, cited: GraphFact*): ClaimCheck =
      val ev = cited.toVector.map(idOf(b, _))
      val c  = claim(ClaimKind.Publication, bothText, ev, both, works = Vector(WorkRef(id, None)))
      verifier.check(c, b, Vector.empty)
    val borrowed = pub(wenOnly, ada, wen)
    assertEquals(borrowed.status, VerificationStatus.Unsupported)
    assert(borrowed.reasons.exists(_.contains("of each of its researchers")), borrowed.reasons)
    assertEquals(pub(shared, adaS, wenS).status, VerificationStatus.Verified)
    assertEquals(pub(shared, adaS).status, VerificationStatus.Unsupported)
  }

  test("F5 control: two researchers of one community, each with a cited COMMUNITY fact, VERIFIED") {
    val ada  = membership(Ada)
    val alan = membership(Alan)
    val b    = bundle(ada, alan)
    val ev   = Vector(idOf(b, ada), idOf(b, alan))
    val who  = Vector(Ada.id, Alan.id)
    val text = "Ada Lovelace and Alan Turing are in the same community."
    val c    = claim(ClaimKind.Community, text, ev, who, community = ada.communityId)
    val half =
      claim(ClaimKind.Community, text, Vector(idOf(b, ada)), who, community = ada.communityId)
    assertEquals(ada.communityId, alan.communityId)
    assertEquals(status(c, b), VerificationStatus.Verified)
    assertEquals(status(half, b), VerificationStatus.Unsupported)
  }

  // ------------------------------------------------------------------ subject closure (F7)

  // Phase 9 work order 12 (review 11, F7; rulings-07 item 2): every value has one declared tie,
  // and the tie of a value is its source fact's mode, never the claim kind's. Each test marked
  // "fails without" is VERIFIED against the work order 10 rule.
  private def metricIn(p: P, w: YearWindow): GraphFact =
    facts.metric(metricsOf(p.id, w).get, 0, None, names)

  private def edge(a: P, b: P): GraphFact =
    facts.edge(get(reads.pairEdge(a.id, b.id, Recent)).get, a.id, 0, names)

  private def path(a: P, b: P): GraphFact =
    facts.path(get(reads.shortestPaths(a.id, b.id, Recent, 3, 1)).head, Recent, 0, names)

  private def withPath(c: Claim, p: Vector[String]): Claim =
    c.copy(values = c.values.copy(path = Some(p)))

  test("F7: [Ada, Wen1] with Wen1's maximum-team work is UNSUPPORTED for every claim kind") {
    val ada   = metric(Ada)
    val wen   = metric(Wen1)
    val b     = bundle(ada, wen)
    val ev    = Vector(idOf(b, ada), idOf(b, wen))
    val ws    = Vector(WorkRef(wen.works.head.workId, None))
    val kinds =
      Vector(ClaimKind.MetricValue, ClaimKind.Bridge, ClaimKind.Comparison, ClaimKind.TimeWindow)
    assert(!ada.works.exists(_.workId == ws.head.workId))
    kinds.foreach { k =>
      val check = verifier.check(claim(k, bothText, ev, both, works = ws), b, Vector.empty)
      assertEquals(check.status, VerificationStatus.Unsupported, k.wire)
      assert(check.reasons.exists(_.contains("of each of its researchers")), check.reasons)
    }
  }

  test("F7 control: a single researcher's own maximum-team work is VERIFIED for those kinds") {
    val wen   = metric(Wen1)
    val b     = bundle(wen)
    val ws    = Vector(WorkRef(wen.works.head.workId, None))
    val text  = "Wen Chen 0001 worked on this paper."
    val kinds =
      Vector(ClaimKind.MetricValue, ClaimKind.Bridge, ClaimKind.Comparison, ClaimKind.TimeWindow)
    kinds.foreach { k =>
      val c = claim(k, text, Vector(idOf(b, wen)), Vector(Wen1.id), works = ws)
      assertEquals(status(c, b), VerificationStatus.Verified, k.wire)
    }
  }

  test("F7 pairwise control: an edge work on a cited EDGE between Ada and Alan is VERIFIED") {
    val e    = edge(Ada, Alan)
    val b    = bundle(e)
    val ev   = Vector(idOf(b, e))
    val ws   = Vector(WorkRef(e.works.head.workId, None))
    val text = "Ada Lovelace and Alan Turing coauthored this paper."
    val who  = Vector(Ada.id, Alan.id)
    assertEquals(TieMode.of(e.kind), TieMode.Pairwise)
    assertEquals(
      status(claim(ClaimKind.PathHop, text, ev, who, works = ws), b),
      VerificationStatus.Verified
    )
    assertEquals(
      status(claim(ClaimKind.TimeWindow, text, ev, who, works = ws), b),
      VerificationStatus.Verified
    )
  }

  test(
    "F7 pairwise negative: an edge work whose other end is not in researcherIds is UNSUPPORTED"
  ) {
    val e  = edge(Ada, Alan)
    val b  = bundle(e)
    val ev = Vector(idOf(b, e))
    val ws = Vector(WorkRef(e.works.head.workId, None))
    val c  = claim(
      ClaimKind.PathHop,
      "Ada Lovelace coauthored this paper.",
      ev,
      Vector(Ada.id),
      works = ws
    )
    val check = verifier.check(c, b, Vector.empty)
    assertEquals(check.status, VerificationStatus.Unsupported)
    assert(check.reasons.exists(_.contains(VerifierText.NotClosed)), check.reasons)
  }

  test("F7 path: a path verifies only when every researcher on it is in researcherIds") {
    val p     = path(Ada, Grace)
    val b     = bundle(p)
    val ev    = Vector(idOf(b, p))
    val nodes = p.path.get
    val text  = "Ada Lovelace reaches Grace Hopper through this path."
    val ends  = Vector(Ada.id, Grace.id)
    val c     = withPath(claim(ClaimKind.PathHop, text, ev, nodes), nodes)
    val short = withPath(claim(ClaimKind.PathHop, text, ev, ends), nodes)
    val check = verifier.check(short, b, Vector.empty)
    assertEquals(nodes, Vector(Ada.id, Alan.id, Grace.id))
    assertEquals(status(c, b), VerificationStatus.Verified)
    assertEquals(check.status, VerificationStatus.Unsupported)
    assert(check.reasons.exists(_.contains(VerifierText.NotClosed)), check.reasons)
  }

  test("F7 window: a windowName held by only one of [Ada, Wen1] is UNSUPPORTED") {
    val early                                             = metricIn(Ada, Early)
    val wen                                               = metric(Wen1)
    val b                                                 = bundle(early, wen)
    val ev                                                = Vector(idOf(b, early), idOf(b, wen))
    val name                                              = cfg.nameOf(Early).get
    def at(text: String, who: Vector[String]): ClaimCheck =
      val c = claim(ClaimKind.TimeWindow, text, ev, who)
      verifier.check(c.copy(values = c.values.copy(windowName = Some(name))), b, Vector.empty)
    val check = at(bothText, both)
    assertEquals(check.status, VerificationStatus.Unsupported)
    assert(check.reasons.exists(_.contains(Tied)), check.reasons)
    val alone = at("Ada Lovelace was active in this window.", Vector(Ada.id))
    assertEquals(alone.status, VerificationStatus.Verified)
  }

  test("F7 researcherIds: a NEIGHBOUR_COMMUNITY coauthor is not a subject of that fact") {
    val br   = facts.bridge(bridgeOf(Alan.id, Recent).get, 0, None, names)
    val near = neighbour(Alan)
    val b    = bundle(br, near)
    val ev   = Vector(idOf(b, br), idOf(b, near))
    val deg  = br.quantities.find(_.field == QuantityField.Degree).get
    val q    =
      ClaimQuantity(deg.field, Some(Alan.id), None, Some(window), false, BigDecimal(deg.value))
    val text  = "Alan Turing has this degree; Grace Hopper is a coauthor."
    val who   = Vector(Alan.id, Grace.id)
    val check =
      verifier.check(claim(ClaimKind.Community, text, ev, who, Vector(q)), b, Vector.empty)
    assert(near.researcherIds.contains(Grace.id))
    assertEquals(check.status, VerificationStatus.Unsupported)
    assert(check.reasons.exists(_.contains(s"researcher ${Grace.id} is not cited")), check.reasons)
    val alone =
      claim(ClaimKind.Community, "Alan Turing has this degree.", ev, Vector(Alan.id), Vector(q))
    assertEquals(status(alone, b), VerificationStatus.Verified)
  }

  test("F7 quantities: a quantity is compared only with a fact whose subject is its anchor") {
    val adaM   = metricsOf(Ada.id, Recent).get
    val forged = metric(Wen1).copy(quantities = facts.metricQuantities(adaM))
    val own    = component(Ada)
    val b      = bundle(forged, own)
    val ev     = Vector(idOf(b, forged), idOf(b, own))
    val pubs   = BigDecimal(adaM.publicationCount)
    val q      =
      ClaimQuantity(QuantityField.PublicationCount, Some(Ada.id), None, Some(window), false, pubs)
    val check =
      verifier.check(claim(ClaimKind.MetricValue, bothText, ev, both, Vector(q)), b, Vector.empty)
    assertEquals(check.status, VerificationStatus.Unsupported)
    assert(check.reasons.exists(_.contains("is not in the cited evidence")), check.reasons)
  }

  test("F7 coverage: every fact kind has one tie mode and every checked value one tie") {
    val pairwise = FactKind.values.toSet.filter(k => TieMode.of(k) == TieMode.Pairwise)
    val ties     = CheckedValue.values.map(v => (v.wire, v.tie)).toMap
    assertEquals(pairwise, Set(FactKind.Edge, FactKind.NoEdge, FactKind.Path, FactKind.NoPath))
    assertEquals(
      ties,
      Map(
        "researcherIds" -> Tie.Anchored,
        "windowName"    -> Tie.Closure,
        "quantities"    -> Tie.Anchored,
        "works"         -> Tie.Closure,
        "path"          -> Tie.PairwiseOnly,
        "communityId"   -> Tie.Closure,
        "componentId"   -> Tie.Closure
      )
    )
  }

  // ------------------------------------------------------------------ quantity window (F8)

  // Phase 9 work order 14 (review 13, F8; rulings-08 items 2 and 3): a quantity's own windowName
  // has a declared tie. Each test marked "fails without" is VERIFIED against the work order 12
  // rule, which accepted any quantity window on a fact quantity with no window.
  private def comparison(p: P): GraphFact =
    facts.comparison(get(reads.compareWindows(p.id, Early, Recent)), 0, names).get

  private def pubsDelta(f: GraphFact): FactQuantity =
    f.quantities.find(_.field == QuantityField.PublicationCount).get

  private def deltaClaim(f: GraphFact, b: BuiltBundle, text: String, w: Option[String]): Claim =
    val d = pubsDelta(f)
    val q = ClaimQuantity(d.field, Some(Ada.id), None, w, true, BigDecimal(d.value))
    claim(ClaimKind.Comparison, text, Vector(idOf(b, f)), Vector(Ada.id), Vector(q))

  test("F8 (a), fails without: a delta windowed outside the two compared windows is UNSUPPORTED") {
    val cmp  = comparison(Ada)
    val b    = bundle(cmp)
    val d    = pubsDelta(cmp)
    val text =
      s"Between 2000 and 2009 Ada Lovelace's publication count changed by ${d.value.toLong}."
    val c     = deltaClaim(cmp, b, text, Some("2000-2009"))
    val check = verifier.check(c, b, Vector.empty)
    val years = Vector(BigDecimal(2000), BigDecimal(2009))
    val quiet = deltaClaim(cmp, b, "Ada Lovelace's publication count changed.", Some("2000-2009"))
    val alone = verifier.check(quiet, b, Vector.empty)
    assertEquals(cmp.comparedWindows, Some((Early, Recent)))
    assert(d.derived && d.window.isEmpty)
    assertEquals(d.value, 4.0)
    assertEquals(check.status, VerificationStatus.Unsupported)
    assert(check.reasons.exists(_.startsWith("R9: 2 number")), check.reasons)
    val allowed = verifier.allowedNumbers(c.values, Vector(cmp))
    assert(years.forall(y => !allowed.exists(_.compare(y) == 0)), allowed)
    assertEquals(alone.status, VerificationStatus.Unsupported)
    assert(alone.reasons.exists(_.contains(VerifierText.WindowUntied)), alone.reasons)
  }

  test("F8 control: a delta with no window, or one of the two compared windows, is VERIFIED") {
    val cmp  = comparison(Ada)
    val b    = bundle(cmp)
    val n    = pubsDelta(cmp).value.toLong
    val none = deltaClaim(cmp, b, s"Ada Lovelace's publication count changed by $n.", None)
    assertEquals(status(none, b), VerificationStatus.Verified)
    Vector(Early, Recent).foreach { w =>
      val name = cfg.nameOf(w).get
      val text = s"Since $name Ada Lovelace's publication count changed by $n."
      val c    = deltaClaim(cmp, b, text, Some(name))
      assertEquals(status(c, b), VerificationStatus.Verified, name)
      val allowed = verifier.allowedNumbers(c.values, Vector(cmp))
      assert(allowed.exists(_.compare(BigDecimal(w.startYear)) == 0), allowed)
    }
  }

  test("F8 (b), fails without: an IDENTITY MENTION_COUNT with a quantity window is UNSUPPORTED") {
    val cand =
      Candidate(Ada.id, Ada.name, None, Some(7L), "dblp", Vector.empty, "id", Vector.empty, None)
    val id                   = facts.identity(cand, "exact-id")
    val b                    = bundle(id)
    val ev                   = Vector(idOf(b, id))
    val f                    = QuantityField.MentionCount
    def q(w: Option[String]) = ClaimQuantity(f, Some(Ada.id), None, w, false, BigDecimal(7))
    val text                 = "Ada Lovelace has 7 author mentions."
    val made  = claim(ClaimKind.Identity, text, ev, Vector(Ada.id), Vector(q(Some(window))))
    val plain = claim(ClaimKind.Identity, text, ev, Vector(Ada.id), Vector(q(None)))
    val check = verifier.check(made, b, Vector.empty)
    assertEquals(id.quantities.map(_.window), Vector(None))
    assertEquals(check.status, VerificationStatus.Unsupported)
    assert(check.reasons.exists(_.contains(VerifierText.WindowUntied)), check.reasons)
    assertEquals(status(plain, b), VerificationStatus.Verified)
  }

  test(
    "onAnchor pair branch, fails without: a pair quantity on a single-subject fact is UNSUPPORTED"
  ) {
    val e      = edge(Ada, Alan)
    val joint  = e.quantities.find(_.field == QuantityField.JointPublicationCount).get
    val forged = metric(Ada).copy(quantities = Vector(joint))
    val alan   = metric(Alan)
    val b      = bundle(forged, alan)
    val ev     = Vector(idOf(b, forged), idOf(b, alan))
    val q      = ClaimQuantity(
      joint.field,
      joint.researcherId,
      joint.otherResearcherId,
      Some(window),
      false,
      BigDecimal(joint.value)
    )
    val text  = "Ada Lovelace and Alan Turing have joint papers."
    val who   = Vector(Ada.id, Alan.id)
    val check =
      verifier.check(claim(ClaimKind.MetricValue, text, ev, who, Vector(q)), b, Vector.empty)
    assert(q.field.pair && q.field.researcherScoped)
    assertEquals(joint.researcherId, Some(Ada.id))
    assertEquals(TieMode.of(forged.kind), TieMode.SingleSubject)
    assert(!verifier.onAnchor(q, forged))
    assert(verifier.onAnchor(q, e))
    assertEquals(check.status, VerificationStatus.Unsupported)
    assert(check.reasons.exists(_.contains("is not in the cited evidence")), check.reasons)
  }

  test("F8 guard: every field of ClaimValues and ClaimQuantity has exactly one declared tie") {
    val sample    = ClaimQuantity(QuantityField.Degree, None, None, None, false, BigDecimal(0))
    val vFields   = ClaimValues.Empty.productElementNames.toVector
    val qFields   = sample.productElementNames.toVector
    val vDeclared = CheckedValue.values.toVector.map(_.wire)
    val qDeclared = QuantityPart.values.toVector.map(_.wire)
    assertEquals(vFields.size, ClaimValues.Empty.productArity)
    assertEquals(qFields.size, sample.productArity)
    assertEquals(vDeclared.distinct.size, vDeclared.size)
    assertEquals(qDeclared.distinct.size, qDeclared.size)
    assertEquals(vDeclared.sorted, vFields.sorted)
    assertEquals(qDeclared.sorted, qFields.sorted)
    assertEquals(
      vFields,
      Vector(
        "researcherIds",
        "windowName",
        "quantities",
        "works",
        "path",
        "communityId",
        "componentId"
      )
    )
    assertEquals(
      qFields,
      Vector("field", "researcherId", "otherResearcherId", "windowName", "isChange", "value")
    )
    assertEquals(QuantityPart.WindowName.tie, QuantityTie.FactWindow)
  }

  // ------------------------------------------------------------------ R7 (F2)

  test("F2: R7 removes a claim naming a bundle researcher who is not in its researcherIds") {
    val ada    = component(Ada)
    val alan   = component(Alan)
    val b      = bundle(ada, alan)
    val ev     = Vector(idOf(b, ada))
    val text   = "Ada Lovelace shares a component with Alan Turing."
    val named  = claim(ClaimKind.MetricValue, text, ev, Vector(Ada.id), comp = ada.componentId)
    val plain  = named.copy(claimId = "c2", text = "Ada Lovelace is in this component.")
    val v      = verifier.verify(Vector(named, plain), b, Vector.empty)
    val none   = Vector.empty[String]
    val answer = AnswerComposer(Snapshot, "answer-synthesis-v3")
      .answer("q-subject", Run, Recent, v, b, Vector.empty, none, none)
    assertEquals(v.checks.head.status, VerificationStatus.Unsupported)
    assertEquals(v.checks.head.reasons, Vector(VerifierText.R7))
    assertEquals(v.checks(1).status, VerificationStatus.Verified)
    assertEquals(answer.claims.head.text, RemovedClaim.Text)
    assert(!answer.summary.contains("Alan Turing"), answer.summary)
    assert(answer.summary.contains("Ada Lovelace is in this component."), answer.summary)
  }

  test("F2: R7 matches full names case- and accent-insensitively") {
    val ada                         = component(Ada)
    val alan                        = component(Alan)
    val b                           = bundle(ada, alan)
    val ev                          = Vector(idOf(b, ada))
    def said(t: String): ClaimCheck =
      val c = claim(ClaimKind.MetricValue, t, ev, Vector(Ada.id), comp = ada.componentId)
      verifier.check(c, b, Vector.empty)
    val foreign = Vector(
      said("Ada Lovelace works with ALAN TURING."),
      said("ada lovelace works with alan turing."),
      said("Ada Lovelace works with Alan Túring.")
    )
    foreign.foreach { c =>
      assertEquals(c.status, VerificationStatus.Unsupported)
      assertEquals(c.reasons, Vector(VerifierText.R7))
    }
    assertEquals(said("ADA LOVELACE is in this component.").status, VerificationStatus.Verified)
  }
