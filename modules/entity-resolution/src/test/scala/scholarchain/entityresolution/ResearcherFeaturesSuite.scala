package scholarchain.entityresolution

import scholarchain.core.SourceType
import ErFixtures.*
import ResearcherFeatures.*

class ResearcherFeaturesSuite extends munit.FunSuite:

  private val OrcidA = "orcid:0000-0002-1825-0097"
  private val OrcidB = "orcid:0000-0001-5109-3700"

  private def ctx(
      source: SourceType,
      rec: String,
      name: String,
      coauthors: Vector[String] = Vector.empty,
      year: Option[Int] = None,
      venue: Option[String] = None,
      ids: Vector[String] = Vector.empty,
      affs: Vector[String] = Vector.empty,
      workId: String = "doi:10.1234/example"
  ): MentionContext =
    MentionContext(
      mention(source, rec, 0, name, workId = workId, researcherIds = ids, affiliations = affs),
      coauthors,
      year,
      venue
    )

  test("feature-set version and feature names are pinned") {
    assertEquals(FeatureSetVersion, "rft-v2")
    assertEquals(
      Names,
      Vector(
        "context.affiliations_both_present",
        "context.coauthor_jaccard",
        "context.same_venue",
        "context.same_work",
        "context.shared_affiliation_count",
        "context.shared_coauthor_count",
        "context.venue_both_present",
        "context.year_both_present",
        "context.year_gap",
        "id.openalex_author_conflict",
        "id.orcid_conflict",
        "id.shared_researcher_id_count",
        "name.both_present",
        "name.first_initial_match",
        "name.full_jaro_winkler",
        "name.given_name_conflict",
        "name.given_name_exact",
        "name.homonym_both_present",
        "name.homonym_conflict",
        "name.initials_compatible",
        "name.surname_exact",
        "name.surname_jaro_winkler",
        "name.token_jaccard",
        "source.same_dataset"
      )
    )
  }

  test("same person across sources: known feature values") {
    val a = ctx(
      SourceType.Dblp,
      "conf/x/1",
      "Ada Lovelace",
      coauthors = Vector("Charles Babbage", "Mary Somerville"),
      year = Some(1843),
      venue = Some("dblp-venue:conf/x"),
      ids = Vector(OrcidA),
      affs = Vector("ror:03vek6s52"),
      workId = "dblp:conf/x/1"
    )
    val b = ctx(
      SourceType.OpenAlex,
      "W1",
      "Lovelace, Ada",
      coauthors = Vector("C. Babbage"),
      year = Some(1845),
      venue = Some("openalex:S1"),
      ids = Vector(OrcidA),
      affs = Vector("ror:03vek6s52", "ror:other"),
      workId = "openalex:W1"
    )
    val f = compute(a, b)
    assertEquals(f.keySet, Names.toSet)
    assertEquals(f(SurnameExact), 1.0)
    assertEquals(f(SurnameJaroWinkler), 1.0)
    assertEquals(f(FirstInitialMatch), 1.0)
    assertEquals(f(InitialsCompatible), 1.0)
    assertEquals(f(GivenNameExact), 1.0)
    assertEquals(f(GivenNameConflict), 0.0)
    assertEquals(f(NameTokenJaccard), 1.0)
    assertEquals(f(FullNameJaroWinkler), 1.0)
    assertEquals(f(NamesPresent), 1.0)
    assertEquals(f(SharedResearcherIds), 1.0)
    assertEquals(f(OrcidConflict), 0.0)
    assertEquals(f(SharedCoauthorCount), 1.0)
    assertEqualsDouble(f(CoauthorJaccard), 0.5, 1e-12)
    assertEquals(f(SharedAffiliationCount), 1.0)
    assertEquals(f(AffiliationsPresent), 1.0)
    assertEquals(f(SameWork), 0.0)
    assertEquals(f(YearPresent), 1.0)
    assertEquals(f(YearGap), 2.0)
    assertEquals(f(VenuePresent), 1.0)
    assertEquals(f(SameVenue), 0.0)
    assertEquals(f(SameSourceDataset), 0.0)
  }

  test("common surname with different full given names is a given-name conflict") {
    val f =
      compute(ctx(SourceType.Dblp, "a", "John Smith"), ctx(SourceType.Dblp, "b", "James Smith"))
    assertEquals(f(SurnameExact), 1.0)
    assertEquals(f(FirstInitialMatch), 1.0)
    assertEquals(f(GivenNameConflict), 1.0)
    assertEquals(f(GivenNameExact), 0.0)
    assertEquals(f(SameSourceDataset), 1.0)
  }

  test("an initial is compatible with a full given name and is not a conflict") {
    val f =
      compute(ctx(SourceType.Dblp, "a", "J. Smith"), ctx(SourceType.Crossref, "b", "John R. Smith"))
    assertEquals(f(InitialsCompatible), 1.0)
    assertEquals(f(GivenNameConflict), 0.0)
    assertEquals(f(GivenNameExact), 0.0)
    val g =
      compute(ctx(SourceType.Dblp, "a", "J. Q. Smith"), ctx(SourceType.Dblp, "b", "J. R. Smith"))
    assertEquals(g(InitialsCompatible), 0.0)
  }

  test("diacritic variants compare as identical names") {
    val f = compute(
      ctx(SourceType.Dblp, "a", "José García-Márquez"),
      ctx(SourceType.Orcid, "b", "Jose Garcia Marquez")
    )
    // The hyphen joins, the space does not: surnames differ, tokens partly overlap.
    assertEquals(f(SurnameExact), 0.0)
    val g = compute(
      ctx(SourceType.Dblp, "a", "José García-Márquez"),
      ctx(SourceType.Orcid, "b", "JOSE GARCIA-MARQUEZ")
    )
    assertEquals(g(SurnameExact), 1.0)
    assertEquals(g(GivenNameExact), 1.0)
    assertEquals(g(FullNameJaroWinkler), 1.0)
  }

  test("format characters inside names do not change name features") {
    def ch(cp: Int) = new String(Character.toChars(cp))

    val (zwsp, zwj, wj) = (ch(0x200b), ch(0x200d), ch(0x2060))

    val f = compute(
      ctx(SourceType.Dblp, "a", s"Ada$zwsp Love${zwj}lace", Vector(s"Char${wj}les Babbage")),
      ctx(SourceType.OpenAlex, "b", "Ada Lovelace", Vector("Charles Babbage"))
    )
    assertEquals(f(SurnameExact), 1.0)
    assertEquals(f(GivenNameExact), 1.0)
    assertEquals(f(NameTokenJaccard), 1.0)
    assertEquals(f(FullNameJaroWinkler), 1.0)
    assertEquals(f(SharedCoauthorCount), 1.0)
    assertEquals(f(CoauthorJaccard), 1.0)
  }

  test("different DBLP homonym numbers are a homonym conflict") {
    val f = compute(
      ctx(SourceType.Dblp, "a", "Wei Wang 0001"),
      ctx(SourceType.Dblp, "b", "Wei Wang 0002")
    )
    assertEquals(f(HomonymPresent), 1.0)
    assertEquals(f(HomonymConflict), 1.0)
    assertEquals(f(SurnameExact), 1.0)
    val g = compute(
      ctx(SourceType.Dblp, "a", "Wei Wang 0001"),
      ctx(SourceType.OpenAlex, "W1", "Wei Wang")
    )
    assertEquals(g(HomonymPresent), 0.0)
    assertEquals(g(HomonymConflict), 0.0)
  }

  test("different ORCIDs are an identifier conflict; OpenAlex conflicts are separate") {
    val f = compute(
      ctx(SourceType.Orcid, "a", "Ada Lovelace", ids = Vector(OrcidA, "openalex:A1")),
      ctx(SourceType.Orcid, "b", "Ada Lovelace", ids = Vector(OrcidB, "openalex:A1"))
    )
    assertEquals(f(OrcidConflict), 1.0)
    assertEquals(f(OpenAlexConflict), 0.0)
    assertEquals(f(SharedResearcherIds), 1.0)
    val g = compute(
      ctx(SourceType.OpenAlex, "a", "Ada Lovelace", ids = Vector("openalex:A1")),
      ctx(SourceType.OpenAlex, "b", "Ada Lovelace", ids = Vector("openalex:A2", OrcidA))
    )
    assertEquals(g(OpenAlexConflict), 1.0)
    assertEquals(g(OrcidConflict), 0.0)
  }

  test("two mentions on the same work are flagged") {
    val f = compute(
      ctx(SourceType.Dblp, "a", "Wei Wang", workId = "dblp:conf/x/1"),
      ctx(SourceType.Dblp, "b", "Wei Wang", workId = "dblp:conf/x/1")
    )
    assertEquals(f(SameWork), 1.0)
  }

  test("missing context gives zero comparisons with explicit presence indicators") {
    val f = compute(
      ctx(SourceType.Dblp, "a", "Ada Lovelace", year = Some(2000)),
      ctx(SourceType.Dblp, "b", "Ada Lovelace")
    )
    assertEquals(f(YearPresent), 0.0)
    assertEquals(f(YearGap), 0.0)
    assertEquals(f(VenuePresent), 0.0)
    assertEquals(f(SameVenue), 0.0)
    assertEquals(f(AffiliationsPresent), 0.0)
    assertEquals(f(CoauthorJaccard), 0.0)
  }

  test("unusable names and null inputs give all features, all name features zero") {
    val unusable = ctx(SourceType.Dblp, "a", "???")
    val noName   = unusable.copy(mention = unusable.mention.copy(normalizedName = "--"))
    val f        = compute(noName, ctx(SourceType.Dblp, "b", "Ada Lovelace"))
    assertEquals(f.keySet, Names.toSet)
    Names.filter(_.startsWith("name.")).foreach(n => assertEquals(f(n), 0.0, n))
    val g = compute(null, null)
    assertEquals(g.keySet, Names.toSet)
    assert(g.values.forall(_ == 0.0))
    val h = compute(MentionContext(null, null, null, null), ctx(SourceType.Dblp, "b", "Ada"))
    assertEquals(h.keySet, Names.toSet)
  }

  test("features are symmetric and deterministic") {
    val cs = Vector(
      ctx(
        SourceType.Dblp,
        "a",
        "Ada Lovelace",
        Vector("Charles Babbage"),
        Some(1843),
        ids = Vector(OrcidA)
      ),
      ctx(SourceType.OpenAlex, "W2", "A. Lovelace", Vector("C Babbage", "X Y"), Some(1844)),
      ctx(SourceType.Crossref, "c", "Lovelace, Augusta Ada", Vector.empty, None, Some("v")),
      ctx(
        SourceType.Dblp,
        "d",
        "Wei Wang 0003",
        Vector("Ada Lovelace"),
        Some(1999),
        affs = Vector("ror:1")
      ),
      ctx(SourceType.Orcid, "e", "王 小明")
    )
    for a <- cs; b <- cs do
      assertEquals(compute(a, b), compute(b, a))
      assertEquals(compute(a, b), compute(a.copy(), b.copy()))
  }

  test("MentionContext.fromWork excludes the mention itself and carries year and venue") {
    val w = work(
      SourceType.Dblp,
      "conf/x/W",
      "T",
      Some(2020),
      venueId = Some("dblp-venue:conf/x"),
      authorNames = Vector("Ada Lovelace", "Charles Babbage", "Mary Somerville")
    )
    val c = MentionContext.fromWork(w, w.authors(1))
    assertEquals(c.coauthorNames, Vector("Ada Lovelace", "Mary Somerville"))
    assertEquals(c.year, Some(2020))
    assertEquals(c.venueId, Some("dblp-venue:conf/x"))
    assertEquals(MentionContext.allFromWork(w).map(_.mention), w.authors)
    assertEquals(MentionContext.allFromWork(null), Vector.empty)
  }
