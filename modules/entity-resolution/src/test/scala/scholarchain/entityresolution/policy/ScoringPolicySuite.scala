package scholarchain.entityresolution.policy

import scholarchain.entityresolution.{ResearcherFeatures as R, WorkFeatures as W}
import PolicyFixtures.*

class ScoringPolicySuite extends munit.FunSuite:

  private val dblpPair = SupplementaryFeatures.sources(
    scholarchain.core.SourceType.Dblp,
    scholarchain.core.SourceType.Dblp
  )

  test("policy version is pinned") {
    assertEquals(ScoringPolicy.Version, "er-v4")
    assertEquals(ScoringPolicy.ErV3Version, "er-v3")
    assertEquals(ScoringPolicy.ErV2Version, "er-v2")
  }

  test("er-v3 has no homonym weight; the er-v2 weights add it last, at -4.0") {
    val homonym = Set(R.HomonymPresent, R.HomonymConflict)
    assert(!ScoringPolicy.ResearcherNameWeights.exists((n, _) => homonym.contains(n)))
    assertEquals(
      ScoringPolicy.ErV2ResearcherNameWeights,
      ScoringPolicy.ResearcherNameWeights :+ (R.HomonymConflict -> -4.0)
    )
    // A conflicting homonym number changes nothing in the er-v3 score.
    val conflict = sameFullName ++ Map(R.HomonymPresent -> 1.0, R.HomonymConflict -> 1.0)
    val v3       = ScoringPolicy.researcher(conflict, dblpPair)
    assertEquals(v3, ScoringPolicy.researcher(sameFullName, dblpPair))
    assert(!v3.terms.exists(t => homonym.contains(t.name)), v3.terms.toString)
  }

  test("known researcher scores: a same-name pair lies between a conflict and a coauthor match") {
    val nameOnly = ScoringPolicy.researcher(sameFullName, dblpPair)
    assertEqualsDouble(nameOnly.logit, 1.9, 1e-9)
    assertEqualsDouble(nameOnly.value, 1.0 / (1.0 + math.exp(-1.9)), 1e-12)

    val withCoauthor = ScoringPolicy.researcher(
      sameFullName ++ Map(R.SharedCoauthorCount -> 1.0, R.CoauthorJaccard -> 0.2),
      dblpPair
    )
    assertEqualsDouble(withCoauthor.logit, 3.3, 1e-9)

    val conflict = ScoringPolicy.researcher(givenNameConflict, dblpPair)
    assertEqualsDouble(conflict.logit, -4.23, 1e-9)
    assert(conflict.value < nameOnly.value && nameOnly.value < withCoauthor.value)
  }

  test("absent names add no name term, so an absent name is never a mismatch") {
    val absent  = researcherFeatures(R.YearPresent -> 1.0, R.YearGap -> 2.0)
    val score   = ScoringPolicy.researcher(absent, dblpPair)
    val nameSet = ScoringPolicy.ResearcherNameWeights.map(_._1).toSet
    assert(score.terms.forall(t => !nameSet.contains(t.name)), score.terms.toString)
    // A present but conflicting name scores lower than an absent one.
    val mismatch = ScoringPolicy.researcher(
      absent ++ Map(R.NamesPresent -> 1.0, R.GivenNameConflict -> 1.0),
      dblpPair
    )
    assert(mismatch.value < score.value, s"${mismatch.value} vs ${score.value}")
  }

  test("an absent citation overlap differs from a present overlap of zero") {
    val absent = ScoringPolicy.researcher(sameFullName, dblpPair)
    val zero   =
      ScoringPolicy.researcher(
        sameFullName,
        dblpPair + (SupplementaryFeatures.CitationOverlap -> 0.0)
      )
    val full =
      ScoringPolicy.researcher(
        sameFullName,
        dblpPair + (SupplementaryFeatures.CitationOverlap -> 1.0)
      )
    assert(!absent.terms.exists(_.name == SupplementaryFeatures.CitationOverlap))
    assertEqualsDouble(absent.logit - zero.logit, 0.5, 1e-9)
    assertEqualsDouble(full.logit - absent.logit, 1.5, 1e-9)
  }

  test("year gap is applied only when both years are present, and it is capped") {
    val noYears = sameFullName ++ Map(R.YearPresent -> 0.0, R.YearGap -> 0.0)
    val far     = sameFullName + (R.YearGap -> 500.0)
    val capped  = sameFullName + (R.YearGap -> 20.0)
    assert(!ScoringPolicy.researcher(noYears, dblpPair).terms.exists(_.name == R.YearGap))
    assertEqualsDouble(
      ScoringPolicy.researcher(far, dblpPair).logit,
      ScoringPolicy.researcher(capped, dblpPair).logit,
      1e-12
    )
  }

  test("known work scores: identical bibliographic records score high, unrelated ones low") {
    val same = workFeatures(
      W.TitlesPresent        -> 1.0,
      W.TitleExact           -> 1.0,
      W.TitleTokenJaccard    -> 1.0,
      W.TitleLevenshtein     -> 1.0,
      W.AuthorSurnameJaccard -> 1.0,
      W.FirstAuthorSurname   -> 1.0,
      W.YearPresent          -> 1.0,
      W.VenuePresent         -> 1.0,
      W.SameVenue            -> 1.0
    )
    val other = workFeatures(
      W.TitlesPresent     -> 1.0,
      W.TitleTokenJaccard -> 0.2,
      W.TitleLevenshtein  -> 0.4166,
      W.AuthorCountGap    -> 1.0,
      W.YearPresent       -> 1.0,
      W.YearGap           -> 1.0,
      W.VenuePresent      -> 1.0,
      W.SameVenue         -> 1.0
    )
    val s = ScoringPolicy.work(same, dblpPair)
    val o = ScoringPolicy.work(other, dblpPair)
    assertEqualsDouble(s.logit, 3.7, 1e-9)
    assert(s.value > 0.97 && o.value < 0.01, s"${s.value} ${o.value}")
  }

  test("scores lie in [0, 1] and are deterministic") {
    val inputs = Vector(sameFullName, givenNameConflict, researcherFeatures())
    inputs.foreach { f =>
      val a = ScoringPolicy.researcher(f, dblpPair)
      val b = ScoringPolicy.researcher(f, dblpPair)
      assertEquals(a, b)
      assert(a.value >= 0.0 && a.value <= 1.0)
    }
  }
