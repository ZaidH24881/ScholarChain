package scholarchain.entityresolution.policy

import scholarchain.core.*
import scholarchain.entityresolution.{ErFixtures, ResearcherFeatures, WorkFeatures}
import ExactIdentifiers.*

class ExactIdentifiersSuite extends munit.FunSuite:

  test("identifier kinds are exactly DOI, arXiv, ORCID, OpenAlex, and repository URL") {
    assertEquals(
      ExactIdKind.values.toVector.map(_.wire),
      Vector("DOI", "ARXIV", "ORCID", "OPENALEX_AUTHOR", "OPENALEX_WORK", "REPOSITORY_URL")
    )
  }

  test("normalization strips DOI prefixes, arXiv versions, and URL forms") {
    assertEquals(
      normalize(ExactIdKind.Doi, "https://doi.org/10.1109/CVPR.2016.90"),
      Right("10.1109/cvpr.2016.90")
    )
    assertEquals(
      normalize(ExactIdKind.Doi, "doi:10.1109/cvpr.2016.90"),
      Right("10.1109/cvpr.2016.90")
    )
    assertEquals(normalize(ExactIdKind.Arxiv, "arXiv:1512.03385v2"), Right("1512.03385"))
    assertEquals(
      normalize(ExactIdKind.Orcid, "https://orcid.org/0000-0002-1825-0097"),
      Right("0000-0002-1825-0097")
    )
    assert(normalize(ExactIdKind.Orcid, "0000-0002-1825-0098").isLeft) // checksum
    assertEquals(
      normalize(ExactIdKind.OpenAlexAuthor, "https://openalex.org/a5023888391"),
      Right("A5023888391")
    )
    assertEquals(
      normalize(ExactIdKind.RepositoryUrl, " https://www.GitHub.com/Org/Repo.git/?tab=readme#x "),
      Right("github.com/org/repo")
    )
    assert(normalize(ExactIdKind.RepositoryUrl, "https://github.com/").isLeft)
    assert(normalize(ExactIdKind.RepositoryUrl, "localhost/repo").isLeft)
  }

  test("mention identifiers keep ORCID and OpenAlex author IDs and ignore other namespaces") {
    val m = ErFixtures.mention(
      SourceType.OpenAlex,
      "W1",
      0,
      "Ada Lovelace",
      researcherIds = Vector("orcid:0000-0002-1825-0097", "openalex:A123", "s2:999", "orcid:bad")
    )
    assertEquals(
      ofMention(m),
      Map(
        ExactIdKind.Orcid          -> Set("0000-0002-1825-0097"),
        ExactIdKind.OpenAlexAuthor -> Set("A123")
      )
    )
  }

  test("comparison reports shared and conflicting kinds separately") {
    val a = Map(ExactIdKind.Orcid -> Set("o1", "o2"), ExactIdKind.OpenAlexAuthor -> Set("A1"))
    val b = Map(ExactIdKind.Orcid -> Set("o2"), ExactIdKind.OpenAlexAuthor -> Set("A2"))
    assertEquals(compare(a, b), ExactIdEvidence(Vector("ORCID"), Vector("OPENALEX_AUTHOR")))
    assertEquals(compare(a, Map.empty), ExactIdEvidence.Empty)
  }

  test("internal contradictions: two values of ORCID or OpenAlex author ID on one mention") {
    assertEquals(
      internalContradictions(
        Map(ExactIdKind.Orcid -> Set("o1", "o2"), ExactIdKind.OpenAlexAuthor -> Set("A1"))
      ),
      Vector(ExactIdKind.Orcid)
    )
    assertEquals(
      internalContradictions(
        Map(ExactIdKind.Orcid -> Set("o1"), ExactIdKind.OpenAlexAuthor -> Set("A1", "A2"))
      ),
      Vector(ExactIdKind.OpenAlexAuthor)
    )
    assertEquals(internalContradictions(Map(ExactIdKind.RepositoryUrl -> Set("a", "b"))), Vector())
    // Feature-based evidence reads the supplementary indicators; absent means no contradiction.
    val f = ResearcherFeatures.Names.map(_ -> 0.0).toMap
    assertEquals(fromFeatures(MatchEntityType.AuthorMention, f, Map.empty).internal, Vector())
    assertEquals(
      fromFeatures(
        MatchEntityType.AuthorMention,
        f,
        Map(SupplementaryFeatures.InternalOrcidConflict -> 1.0)
      ).internal,
      Vector("ORCID")
    )
  }

  test("work identifiers: DOI, arXiv, OpenAlex work ID, and caller-supplied repository URLs") {
    val w = ErFixtures.work(
      SourceType.OpenAlex,
      "W42",
      "T",
      Some(2020),
      doi = Some("10.1234/x"),
      arxivId = Some("2101.00001")
    )
    val ids = ofWork(w, Seq("https://github.com/a/b"))
    assertEquals(ids(ExactIdKind.Doi), Set("10.1234/x"))
    assertEquals(ids(ExactIdKind.Arxiv), Set("2101.00001"))
    assertEquals(ids(ExactIdKind.OpenAlexWork), Set("W42"))
    assertEquals(ids(ExactIdKind.RepositoryUrl), Set("github.com/a/b"))
  }

  test("feature-based evidence agrees with record-based evidence on real feature functions") {
    val a = ErFixtures.mention(
      SourceType.Dblp,
      "conf/a/X1",
      0,
      "Ada Lovelace",
      researcherIds = Vector("orcid:0000-0002-1825-0097")
    )
    val b = ErFixtures.mention(
      SourceType.OpenAlex,
      "W9",
      0,
      "Ada Lovelace",
      researcherIds = Vector("orcid:0000-0002-1825-0097", "openalex:A1")
    )
    val c = ErFixtures.mention(
      SourceType.Dblp,
      "conf/a/X2",
      0,
      "Ada Lovelace",
      researcherIds = Vector("orcid:0000-0001-5109-3700")
    )
    def feats(x: AuthorMention, y: AuthorMention) =
      ResearcherFeatures.compute(
        scholarchain.entityresolution.MentionContext(x, Vector.empty, None, None),
        scholarchain.entityresolution.MentionContext(y, Vector.empty, None, None)
      )
    val shared = fromFeatures(MatchEntityType.AuthorMention, feats(a, b))
    assertEquals(shared.hasShared, compare(ofMention(a), ofMention(b)).hasShared)
    assert(shared.hasShared && !shared.hasConflict)
    val conflict = fromFeatures(MatchEntityType.AuthorMention, feats(a, c))
    assertEquals(conflict.conflicting, compare(ofMention(a), ofMention(c)).conflicting)

    val w1 = ErFixtures.work(SourceType.Dblp, "conf/a/W1", "T", Some(2020), doi = Some("10.1234/a"))
    val w2 = ErFixtures.work(SourceType.Dblp, "conf/a/W2", "T", Some(2020), doi = Some("10.1234/b"))
    val wf = fromFeatures(MatchEntityType.Work, WorkFeatures.compute(w1, w2))
    assertEquals(wf, ExactIdEvidence(Vector.empty, Vector("DOI")))
    assertEquals(wf.conflicting, compare(ofWork(w1), ofWork(w2)).conflicting)
  }
