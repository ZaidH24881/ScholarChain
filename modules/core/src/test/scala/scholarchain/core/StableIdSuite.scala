package scholarchain.core

import Fixtures.*

class StableIdSuite extends munit.FunSuite:

  test("encoding is length-prefixed, so delimiter-shifted parts differ") {
    assertEquals(new String(StableHash.encode(Seq("a|b", "c")), "UTF-8"), "2#3:a|b1:c")
    assertEquals(new String(StableHash.encode(Seq("a", "b|c")), "UTF-8"), "2#1:a3:b|c")
    assertEquals(StableHash.idHash("t", "a|b", "c"), "c463315d5ab8d9322602c97762af9986")
    assertEquals(StableHash.idHash("t", "a", "b|c"), "b3b9b8a74324d5cc29fa3f76237798ac")
    assertNotEquals(StableHash.idHash("t", "a|b", "c"), StableHash.idHash("t", "a", "b|c"))
  }

  test("length prefix counts UTF-8 bytes, not characters") {
    assertEquals(new String(StableHash.encode(Seq("é")), "UTF-8"), "1#2:é")
  }

  test("hashed IDs have a fixed 32-hex hash part; content hashes are full SHA-256") {
    assertEquals(StableHash.IdHexLength, 32)
    assertEquals(StableHash.idHash("d", "x").length, 32)
    assertEquals(StableHash.contentHash(ChunkText), ChunkHash)
    assertEquals(StableHash.contentHash(ClaimText), ClaimHash)
    assert(StableHash.isContentHash(ChunkHash))
    assert(!StableHash.isContentHash("sha256:ABC"))
  }

  test("run ID known answer, determinism, and parameter-order independence") {
    assertEquals(RunId.derive(Manifest), RunIdValue)
    assertEquals(RunId.derive(Manifest.copy()), RunIdValue)
    val reordered = Manifest.copy(parameters = Map("b" -> "2", "a" -> "1"))
    val ordered   = Manifest.copy(parameters = Map("a" -> "1", "b" -> "2"))
    assertEquals(RunId.derive(reordered), RunId.derive(ordered))
    assertNotEquals(RunId.derive(Manifest.copy(nonce = "nonce-0002")), RunIdValue)
    assert(RunIdValue.startsWith("run-") && !RunIdValue.contains(":"))
    assert(RunId.validate(RunIdValue).isRight)
    assert(RunId.validate("run:d4b6708729fed006cdaf7665682d2c8f").isLeft)
  }

  test("author mention ID known answers") {
    assertEquals(AuthorMentionId.derive(SourceType.Dblp, DblpKey, 0), Mention0Id)
    assertEquals(AuthorMentionId.derive(SourceType.Dblp, DblpKey, 1), Mention1Id)
    assert(AuthorMentionId.validate("am:XYZ").isLeft)
  }

  test("DOI normalization strips resolver prefixes and lower-cases") {
    assertEquals(
      Doi.normalize("https://doi.org/10.1234/Example.2024"),
      Right("10.1234/example.2024")
    )
    assertEquals(Doi.normalize("  DOI:10.1234/ABC "), Right("10.1234/abc"))
    assertEquals(Doi.normalize("http://dx.doi.org/10.1234/x"), Right("10.1234/x"))
    assert(Doi.normalize("11.1234/x").isLeft)
    assert(Doi.normalize("10.12/x").isLeft)
  }

  test("arXiv normalization strips prefix and version, keeps old-style case") {
    assertEquals(ArxivId.normalize("arXiv:2101.00001v3"), Right("2101.00001"))
    assertEquals(
      ArxivId.normalize("https://arxiv.org/abs/math.GT/0309136v1"),
      Right("math.GT/0309136")
    )
    assert(ArxivId.normalize("not-an-id").isLeft)
  }

  test("work ID precedence: DOI, then arXiv, then source-native") {
    assertEquals(
      WorkId.derive(
        SourceType.Dblp,
        DblpKey,
        Some("https://doi.org/10.1234/Example.2024"),
        Some("2101.00001")
      ),
      Right(WorkIdValue)
    )
    assertEquals(
      WorkId.derive(SourceType.Dblp, DblpKey, None, Some("arXiv:2101.00001v2")),
      Right("arxiv:2101.00001")
    )
    assertEquals(WorkId.derive(SourceType.Dblp, DblpKey, None, None), Right(s"dblp:$DblpKey"))
    assertEquals(
      WorkId.derive(SourceType.OpenAlex, "https://openalex.org/W42", None, None),
      Right("openalex:W42")
    )
    assert(WorkId.derive(SourceType.Crossref, "x", None, None).isLeft)
    assert(WorkId.derive(SourceType.Orcid, "x", None, None).isLeft)
  }

  test("work ID validation rejects malformed and non-normalized IDs") {
    assert(WorkId.validate(WorkIdValue).isRight)
    assert(WorkId.validate(s"dblp:$DblpKey").isRight)
    assert(WorkId.validate("doi:10.1234/Example.2024").isLeft) // not lower-cased
    assert(WorkId.validate("dblp:no slash").isLeft)
    assert(WorkId.validate("openalex:A1").isLeft)
    assert(WorkId.validate("isbn:123").isLeft)
  }

  test("s2: work IDs are no longer a work-ID namespace") {
    val s2     = "s2:" + "0123456789abcdef0123456789abcdef01234567"
    val result = WorkId.validate(s2)
    assert(result.left.exists(_.contains(s"malformed work ID '$s2'")), result)
    assert(result.left.exists(_.contains("doi:, arxiv:, dblp:, or openalex:W form")), result)
  }

  test("ORCID checksum: ISO 7064 Mod 11-2") {
    assertEquals(Orcid.normalize("0000-0002-1825-0097"), Right("0000-0002-1825-0097"))
    assertEquals(
      Orcid.normalize("https://orcid.org/0000-0002-1694-233x"),
      Right("0000-0002-1694-233X")
    )
    assertEquals(Orcid.checkCharacter("000000021694233"), 'X')
    val bad = Orcid.normalize("0000-0002-1825-0098")
    assert(bad.left.exists(_.contains("checksum")), bad)
    assert(Orcid.normalize("0000-0002-1825-009").isLeft)
  }

  test("researcher ID precedence: validated ORCID, then OpenAlex, then versioned ScholarChain ID") {
    val members = Seq(Mention1Id, Mention0Id)
    assertEquals(
      ResearcherId.canonical(Some("0000-0002-1825-0097"), Some("A123"), members),
      Right(OrcidResearcher)
    )
    assertEquals(ResearcherId.canonical(None, Some("A123"), members), Right(OpenAlexAuthor))
    assertEquals(ResearcherId.canonical(None, None, members), Right(ScResearcherId))
    assertEquals(ResearcherId.scholarChain(members.reverse), Right(ScResearcherId))
    assert(ResearcherId.canonical(Some("0000-0002-1825-0098"), None, members).isLeft)
  }

  test("researcher ID validation") {
    assert(ResearcherId.validate(OrcidResearcher).isRight)
    assert(ResearcherId.validate(OpenAlexAuthor).isRight)
    assert(ResearcherId.validate(ScResearcherId).isRight)
    assert(ResearcherId.validate("orcid:0000-0002-1825-0098").isLeft)
    assert(ResearcherId.validate("sc:r:v2:d20f6d90ee1373d22a2839ffff88f498").isLeft)
    assert(ResearcherId.validate("openalex:W123").isLeft)
    assert(ResearcherId.validate("Ada Example").isLeft)
  }

  test("ScholarChain researcher ID version must be canonical and supported, and never throws") {
    val hash = ScResearcherId.stripPrefix("sc:r:v1:")
    assertEquals(ResearcherId.validate(s"sc:r:v1:$hash"), Right(ScResearcherId))
    val leadingZero = ResearcherId.validate(s"sc:r:v01:$hash")
    assert(leadingZero.left.exists(_.contains("malformed researcher ID")), leadingZero)
    val zero = ResearcherId.validate(s"sc:r:v0:$hash")
    assert(zero.left.exists(_.contains("malformed researcher ID")), zero)
    val longZero = ResearcherId.validate(s"sc:r:v00000000000000000001:$hash")
    assert(longZero.left.exists(_.contains("malformed researcher ID")), longZero)
    val oversized = ResearcherId.validate(s"sc:r:v99999999999:$hash")
    assert(
      oversized.left.exists(_.contains("unsupported ScholarChain identity version")),
      oversized
    )
    val huge = ResearcherId.validate(s"sc:r:v${"9" * 400}:$hash")
    assert(huge.left.exists(_.contains("unsupported ScholarChain identity version")), huge)
    val v2 = ResearcherId.validate(s"sc:r:v2:$hash")
    assert(v2.left.exists(_.contains("unsupported ScholarChain identity version v2")), v2)
    assert(ResearcherId.validate(s"sc:r:v:$hash").isLeft)
    assert(ResearcherId.validate(s"sc:r:v-1:$hash").isLeft)
    assert(ResearcherId.validate(s"sc:r:v1:${hash.toUpperCase}").isLeft)
  }

  test("work content hash known answer (work-content/v1), computed independently") {
    assertEquals(new String(StableHash.encode(WorkContentHash.parts(Work)), "UTF-8"), WorkPreimage)
    assertEquals(WorkContentHash.compute(Work), WorkContentHashV)
    assertEquals(StableHash.contentHash(SummaryText), SummaryHash)
  }

  test("work content hash covers every listed field and distinguishes absent from present") {
    val base     = WorkContentHash.compute(Work)
    val variants = Seq(
      Work.copy(source = SourceType.OpenAlex),
      Work.copy(sourceRecordId = "conf/example/Other"),
      Work.copy(title = "Another Title"),
      Work.copy(year = None),
      Work.copy(year = Some(2023)),
      Work.copy(doi = None),
      Work.copy(arxivId = Some("2101.00001")),
      Work.copy(authors = Work.authors.reverse),
      Work.copy(authors = Work.authors.take(1)),
      Work.copy(authors = Vector(Work.authors(0).copy(rawName = "Ada  Example"), Work.authors(1)))
    )
    variants.foreach(v => assertNotEquals(WorkContentHash.compute(v), base, v))
    assertEquals(WorkContentHash.compute(Work.copy(normalizedTitle = "x", venueId = None)), base)
  }

  test("pair canonicalization orders by ordinal string order and rejects self-pairs") {
    val p = ResearcherPair.of(OrcidResearcher, OpenAlexAuthor).toOption.get
    assertEquals((p.a, p.b), (OpenAlexAuthor, OrcidResearcher))
    assertEquals(
      ResearcherPair.of(OpenAlexAuthor, OrcidResearcher).map(x => (x.a, x.b)),
      Right((p.a, p.b))
    )
    assert(ResearcherPair.of(OrcidResearcher, OrcidResearcher).left.exists(_.contains("self-pair")))
    assert(
      ResearcherPair
        .ordered(OrcidResearcher, OpenAlexAuthor)
        .left
        .exists(_.contains("not canonically"))
    )
    assert(ResearcherPair.ordered(OpenAlexAuthor, OrcidResearcher).isRight)
  }

  test("coauthor edge ID known answer and argument-order independence") {
    assertEquals(
      CoauthorEdgeId.derive(OpenAlexAuthor, OrcidResearcher, Window, "graph-v1"),
      Right(CoauthorEdgeIdV)
    )
    assertEquals(
      CoauthorEdgeId.derive(OrcidResearcher, OpenAlexAuthor, Window, "graph-v1"),
      Right(CoauthorEdgeIdV)
    )
    assertNotEquals(
      CoauthorEdgeId.derive(OpenAlexAuthor, OrcidResearcher, YearWindow(2016, 2026), "graph-v1"),
      Right(CoauthorEdgeIdV)
    )
    assertNotEquals(
      CoauthorEdgeId.derive(OpenAlexAuthor, OrcidResearcher, Window, "graph-v2"),
      Right(CoauthorEdgeIdV)
    )
    assert(CoauthorEdgeId.derive(OrcidResearcher, OrcidResearcher, Window, "graph-v1").isLeft)
  }

  test("graph edge ID known answer; undirected endpoints are order-independent, directed are not") {
    val ev = Seq(CoauthorEdgeIdV)
    assertEquals(
      GraphEdgeId.derive(EdgeType.CoauthoredWith, OrcidResearcher, OpenAlexAuthor, "graph-v1", ev),
      Right(GraphEdgeIdV)
    )
    assertEquals(
      GraphEdgeId
        .derive(EdgeType.CoauthoredWith, OpenAlexAuthor, OrcidResearcher, "graph-v1", ev ++ ev),
      Right(GraphEdgeIdV)
    )
    assertNotEquals(
      GraphEdgeId.derive(EdgeType.Authored, OrcidResearcher, WorkIdValue, "graph-v1", ev),
      GraphEdgeId.derive(EdgeType.Authored, WorkIdValue, OrcidResearcher, "graph-v1", ev)
    )
  }

  test("evidence and bundle ID known answers") {
    assertEquals(
      EvidenceId.derive(WorkIdValue, Snapshot, "TEXT_CHUNK", 0, ChunkHash),
      ChunkEvidenceId
    )
    assertEquals(
      EvidenceId.derive(OrcidResearcher, Snapshot, "METRIC_RECORD", 0, MetricHash),
      MetricEvidenceId
    )
    assertNotEquals(
      EvidenceId.derive(WorkIdValue, Snapshot, "TEXT_CHUNK", 1, ChunkHash),
      ChunkEvidenceId
    )
    assertEquals(EvidenceBundleId.derive(QueryId, Seq(MetricEvidenceId, ChunkEvidenceId)), BundleId)
    assertEquals(EvidenceBundleId.derive(QueryId, Seq(ChunkEvidenceId, MetricEvidenceId)), BundleId)
  }

  test("namespaced IDs") {
    assert(NamespacedId.validate("ror:example").isRight)
    assert(NamespacedId.validate("dblp-venue:conf/example").isRight)
    assert(NamespacedId.validate("no-namespace").isLeft)
    assert(NamespacedId.validate("ror:has space").isLeft)
  }
