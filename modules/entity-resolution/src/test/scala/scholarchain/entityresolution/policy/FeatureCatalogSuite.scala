package scholarchain.entityresolution.policy

import scholarchain.core.{AuthorMention, SourceType}
import scholarchain.entityresolution.{ErFixtures, ResearcherFeatures, WorkFeatures}

class FeatureCatalogSuite extends munit.FunSuite:

  test("the catalog documents exactly the features the policy reads") {
    assertEquals(FeatureCatalog.Researcher.map(_.name), ResearcherFeatures.Names)
    assertEquals(FeatureCatalog.Work.map(_.name), WorkFeatures.Names)
    assertEquals(
      FeatureCatalog.Supplementary.map(_.name).toSet,
      Set(
        SupplementaryFeatures.BothFirstAuthor,
        SupplementaryFeatures.BothLastAuthor,
        SupplementaryFeatures.CitationOverlap,
        SupplementaryFeatures.MinSourceReliability,
        SupplementaryFeatures.InternalOrcidConflict,
        SupplementaryFeatures.InternalOpenAlexConflict,
        SupplementaryFeatures.DistinctPositions,
        SupplementaryFeatures.GenericTitle,
        SupplementaryFeatures.SourceKeyEqual
      )
    )
    assertEquals(SupplementaryFeatures.Version, "sfx-v4")
    (FeatureCatalog.Researcher ++ FeatureCatalog.Work ++ FeatureCatalog.Supplementary).foreach {
      s =>
        assert(s.definition.nonEmpty && s.missing.nonEmpty, s.name)
    }
  }

  test("validation rejects unknown, missing, non-finite, and out-of-range values") {
    val ok = ResearcherFeatures.Names.map(_ -> 0.0).toMap
    assertEquals(
      FeatureCatalog.validate(FeatureCatalog.Researcher, ok, allowSubset = false),
      Right(())
    )
    assert(
      FeatureCatalog
        .validate(FeatureCatalog.Researcher, ok - ResearcherFeatures.YearGap, false)
        .isLeft
    )
    assert(FeatureCatalog.validate(FeatureCatalog.Researcher, ok + ("x" -> 0.0), false).isLeft)
    assert(
      FeatureCatalog
        .validate(FeatureCatalog.Researcher, ok + (ResearcherFeatures.YearGap -> -1.0), false)
        .isLeft
    )
    assert(
      FeatureCatalog
        .validate(
          FeatureCatalog.Researcher,
          ok + (ResearcherFeatures.YearGap -> Double.PositiveInfinity),
          false
        )
        .isLeft
    )
    assert(
      FeatureCatalog
        .validate(FeatureCatalog.Researcher, ok + (ResearcherFeatures.YearGap -> 40.0), false)
        .isRight
    )
    assert(
      FeatureCatalog.validate(FeatureCatalog.Supplementary, Map.empty, allowSubset = true).isRight
    )
  }

  test("supplementary author-order features are absent unless positions and team sizes are known") {
    val a: AuthorMention = ErFixtures.mention(SourceType.Dblp, "conf/a/1", 0, "Ada Lovelace")
    val b: AuthorMention = ErFixtures.mention(SourceType.OpenAlex, "W1", 2, "Ada Lovelace")
    val known            = SupplementaryFeatures.mentions(a, Some(3), b, Some(3), None)
    assertEquals(known(SupplementaryFeatures.BothFirstAuthor), 0.0)
    assertEquals(known(SupplementaryFeatures.BothLastAuthor), 0.0)
    assertEquals(known(SupplementaryFeatures.MinSourceReliability), 0.80)
    assert(!known.contains(SupplementaryFeatures.CitationOverlap))
    val unknownSize = SupplementaryFeatures.mentions(a, None, b, Some(3), Some(0.0))
    assert(!unknownSize.contains(SupplementaryFeatures.BothLastAuthor))
    assertEquals(unknownSize(SupplementaryFeatures.CitationOverlap), 0.0)
    val lastBoth = SupplementaryFeatures.mentions(
      a.copy(position = 1),
      Some(2),
      b.copy(position = 1),
      Some(2),
      None
    )
    assertEquals(lastBoth(SupplementaryFeatures.BothLastAuthor), 1.0)
  }

  test("order.distinct_positions compares real positions and is absent for an invalid one") {
    val a: AuthorMention = ErFixtures.mention(SourceType.Dblp, "conf/a/1", 0, "Ada Lovelace")
    val b: AuthorMention = ErFixtures.mention(SourceType.Dblp, "conf/a/1", 2, "Bob Smith")
    val differ           = SupplementaryFeatures.mentions(a, None, b, None, None)
    assertEquals(differ(SupplementaryFeatures.DistinctPositions), 1.0)
    val same = SupplementaryFeatures.mentions(a, None, b.copy(position = 0), None, None)
    assertEquals(same(SupplementaryFeatures.DistinctPositions), 0.0)
    val invalid = SupplementaryFeatures.mentions(a, None, b.copy(position = -1), None, None)
    assert(!invalid.contains(SupplementaryFeatures.DistinctPositions))
    val unread = SupplementaryFeatures.mentions(a, None, null, None, None)
    assert(!unread.contains(SupplementaryFeatures.DistinctPositions))
  }

  test("internal-contradiction indicators flag a mention holding two values of a single kind") {
    def m(ids: String*): AuthorMention =
      ErFixtures.mention(SourceType.OpenAlex, "W1", 0, "Ada Lovelace", researcherIds = ids.toVector)
    val clean =
      SupplementaryFeatures.mentions(m("orcid:0000-0002-1825-0097"), None, m(), None, None)
    assertEquals(clean(SupplementaryFeatures.InternalOrcidConflict), 0.0)
    assertEquals(clean(SupplementaryFeatures.InternalOpenAlexConflict), 0.0)
    val twoOrcids = SupplementaryFeatures.mentions(
      m(),
      None,
      m("orcid:0000-0002-1825-0097", "orcid:0000-0001-5109-3700"),
      None,
      None
    )
    assertEquals(twoOrcids(SupplementaryFeatures.InternalOrcidConflict), 1.0)
    assertEquals(twoOrcids(SupplementaryFeatures.InternalOpenAlexConflict), 0.0)
    // The same ORCID in two spellings is one value after normalization, not a contradiction.
    val spellings = SupplementaryFeatures.mentions(
      m("orcid:0000-0002-1825-0097", "orcid:https://orcid.org/0000-0002-1825-0097"),
      None,
      m(),
      None,
      None
    )
    assertEquals(spellings(SupplementaryFeatures.InternalOrcidConflict), 0.0)
    val twoOpenAlex =
      SupplementaryFeatures.mentions(m("openalex:A111", "openalex:A222"), None, m(), None, None)
    assertEquals(twoOpenAlex(SupplementaryFeatures.InternalOpenAlexConflict), 1.0)
  }
