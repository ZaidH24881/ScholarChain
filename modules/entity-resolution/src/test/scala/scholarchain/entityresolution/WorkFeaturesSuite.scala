package scholarchain.entityresolution

import scholarchain.core.SourceType
import ErFixtures.*
import WorkFeatures.*

class WorkFeaturesSuite extends munit.FunSuite:

  test("feature-set version, title cap, and feature names are pinned") {
    assertEquals(FeatureSetVersion, "wft-v2")
    assertEquals(MaxTitleCodePoints, 512)
    assertEquals(
      Names,
      Vector(
        "authors.count_gap",
        "authors.first_surname_equal",
        "authors.surname_jaccard",
        "id.arxiv_both_present",
        "id.arxiv_conflict",
        "id.arxiv_equal",
        "id.doi_both_present",
        "id.doi_conflict",
        "id.doi_equal",
        "source.same_dataset",
        "title.both_present",
        "title.exact",
        "title.levenshtein_similarity",
        "title.token_jaccard",
        "venue.both_present",
        "venue.same",
        "year.both_present",
        "year.gap"
      )
    )
  }

  private val dblp = work(
    SourceType.Dblp,
    "conf/cvpr/HeZRS16",
    "Deep Residual Learning for Image Recognition.",
    Some(2016),
    venueId = Some("dblp-venue:conf/cvpr"),
    doi = Some("10.1109/cvpr.2016.90"),
    authorNames = Vector("Kaiming He", "Xiangyu Zhang", "Shaoqing Ren", "Jian Sun")
  )
  private val openAlex = work(
    SourceType.OpenAlex,
    "W1",
    "Deep residual learning for image recognition",
    Some(2016),
    venueId = Some("openalex:S1"),
    doi = Some("10.1109/cvpr.2016.90"),
    authorNames = Vector("He, Kaiming", "Zhang, Xiangyu", "Ren, Shaoqing")
  )

  test("same work across sources: known feature values") {
    val f = compute(dblp, openAlex)
    assertEquals(f.keySet, Names.toSet)
    assertEquals(f(TitleExact), 1.0)
    assertEquals(f(TitleTokenJaccard), 1.0)
    assertEquals(f(TitleLevenshtein), 1.0)
    assertEquals(f(TitlesPresent), 1.0)
    assertEquals(f(YearPresent), 1.0)
    assertEquals(f(YearGap), 0.0)
    assertEquals(f(VenuePresent), 1.0)
    assertEquals(f(SameVenue), 0.0)
    assertEquals(f(DoiPresent), 1.0)
    assertEquals(f(DoiEqual), 1.0)
    assertEquals(f(DoiConflict), 0.0)
    assertEquals(f(ArxivPresent), 0.0)
    assertEquals(f(AuthorCountGap), 1.0)
    assertEqualsDouble(f(AuthorSurnameJaccard), 0.75, 1e-12)
    assertEquals(f(FirstAuthorSurname), 1.0)
    assertEquals(f(SameSourceDataset), 0.0)
  }

  test("different DOIs are an identifier conflict") {
    val other = dblp.copy(doi = Some("10.1109/other"))
    val f     = compute(other, openAlex)
    assertEquals(f(DoiPresent), 1.0)
    assertEquals(f(DoiEqual), 0.0)
    assertEquals(f(DoiConflict), 1.0)
    val g =
      compute(dblp.copy(arxivId = Some("1512.03385")), openAlex.copy(arxivId = Some("1512.99999")))
    assertEquals(g(ArxivConflict), 1.0)
    assertEquals(g(ArxivEqual), 0.0)
  }

  test("missing values give zero comparisons with presence indicators") {
    val f = compute(dblp.copy(year = None, venueId = None, doi = None), openAlex)
    assertEquals(f(YearPresent), 0.0)
    assertEquals(f(YearGap), 0.0)
    assertEquals(f(VenuePresent), 0.0)
    assertEquals(f(DoiPresent), 0.0)
    assertEquals(f(DoiConflict), 0.0)
  }

  test("format characters inside titles and author names do not change title features") {
    def ch(cp: Int) = new String(Character.toChars(cp))

    val (zwsp, rlo, bom, zwj) = (ch(0x200b), ch(0x202e), ch(0xfeff), ch(0x200d))

    val hidden = openAlex.copy(
      title = s"Deep re${zwsp}sidual lear${rlo}ning for image recog${bom}nition",
      authors = openAlex.authors.map(m => m.copy(rawName = m.rawName.replace("e", s"e$zwj")))
    )
    val f = compute(dblp, hidden)
    assertEquals(f(TitleExact), 1.0)
    assertEquals(f(TitleTokenJaccard), 1.0)
    assertEquals(f(TitleLevenshtein), 1.0)
    assertEqualsDouble(f(AuthorSurnameJaccard), 0.75, 1e-12)
    assertEquals(f(FirstAuthorSurname), 1.0)
  }

  test("a near-duplicate title has partial similarity") {
    val f = compute(dblp, openAlex.copy(title = "Deep residual learning for image classification"))
    assertEquals(f(TitleExact), 0.0)
    assertEqualsDouble(f(TitleTokenJaccard), 5.0 / 7.0, 1e-12)
    assert(f(TitleLevenshtein) > 0.6 && f(TitleLevenshtein) < 1.0, f(TitleLevenshtein).toString)
  }

  test("very long titles are compared within the cap and stay deterministic") {
    val long = "graph " * 50000
    val a    = dblp.copy(title = long)
    val b    = openAlex.copy(title = long + "x")
    val f    = compute(a, b)
    assertEquals(f(TitleLevenshtein), 1.0) // the difference lies beyond the cap
    assertEquals(f(TitleExact), 0.0)
  }

  test("null and unusable inputs give all features without throwing") {
    assertEquals(compute(null, null).keySet, Names.toSet)
    assert(compute(null, null).values.forall(_ == 0.0))
    val blank = dblp.copy(title = "...", normalizedTitle = null, authors = null, venueId = null)
    val f     = compute(blank, openAlex)
    assertEquals(f.keySet, Names.toSet)
    assertEquals(f(TitlesPresent), 0.0)
    assertEquals(f(TitleTokenJaccard), 0.0)
  }

  test("features are symmetric") {
    val ws = Vector(
      dblp,
      openAlex,
      dblp.copy(year = Some(2015), doi = None),
      openAlex.copy(authors = Vector.empty)
    )
    for a <- ws; b <- ws do assertEquals(compute(a, b), compute(b, a))
  }
