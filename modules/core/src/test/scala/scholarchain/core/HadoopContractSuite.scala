package scholarchain.core

import java.nio.charset.StandardCharsets
import Fixtures.{*, given}
import ValidationCode.*

/**
 * Phase 4 contracts for the Hadoop stage: mention-level team, author-paper, and pair records, the
 * mention-pair ordering rule, and the identifier normalizers of the selected datasets. Known
 * answers are literals computed outside the code under test (Python hashlib for mention IDs;
 * published examples for ROR, ISSN, and ISBN).
 */
class HadoopContractSuite extends munit.FunSuite:

  private def codes[A: Validator](a: A): Set[ValidationCode] =
    Validation.validate(a).left.toOption.getOrElse(Vector.empty).map(_.code).toSet

  private def paths[A: Validator](a: A): Set[String] =
    Validation.validate(a).left.toOption.getOrElse(Vector.empty).map(_.path).toSet

  test("representative mention-level records are valid") {
    assertEquals(Validation.validate(Team3), Right(Team3))
    assertEquals(Validation.validate(AuthorPaper), Right(AuthorPaper))
    assertEquals(Validation.validate(MentionPairRec), Right(MentionPairRec))
  }

  test("mention ID known answer for position 2") {
    assertEquals(AuthorMentionId.derive(SourceType.Dblp, DblpKey, 2), Mention2Id)
  }

  // Known answers for the pipeline-record IDs (ruling 2). Each literal in `Fixtures` was obtained
  // by running these functions through sbt; the assertions freeze them.

  test("known answer: OpenAlex mention ID used by the match-candidate example") {
    assertEquals(AuthorMentionId.derive(SourceType.OpenAlex, "W123", 0), OpenAlexMention0Id)
  }

  test("known answer: MatchCandidateId of the frozen match-candidate example") {
    val derived = MatchCandidateId.derive(
      MatchEntityType.AuthorMention,
      Mention0Id,
      OpenAlexMention0Id,
      "features-v1",
      "hadoop-v1"
    )
    assertEquals(derived, Right(MatchCandidateIdV))
    // Independent of argument order.
    assertEquals(
      MatchCandidateId.derive(
        MatchEntityType.AuthorMention,
        OpenAlexMention0Id,
        Mention0Id,
        "features-v1",
        "hadoop-v1"
      ),
      Right(MatchCandidateIdV)
    )
    assertEquals(
      MatchCandidateId.derive(
        MatchEntityType.AuthorMention,
        MatchCandidateRec.leftId,
        MatchCandidateRec.rightId,
        MatchCandidateRec.featureSetVersion,
        MatchCandidateRec.provenance.policyVersion.get
      ),
      Right(MatchCandidateRec.candidateId)
    )
  }

  test("known answer: IdentifierLinkId of the frozen identifier-link example") {
    assertEquals(
      IdentifierLinkId.derive(
        LinkSubjectType.Work,
        "doi:10.1234/example.2024",
        IdentifierKind.Doi,
        "10.1234/example.2024",
        SourceType.Dblp,
        "conf/example/Example2024",
        IdentifierDerivation.UrlDerived
      ),
      IdentifierLinkIdV
    )
    assertEquals(
      IdentifierLinkId.derive(
        IdentifierLinkRec.subjectType,
        IdentifierLinkRec.subjectId,
        IdentifierLinkRec.kind,
        IdentifierLinkRec.normalizedValue,
        IdentifierLinkRec.provenance.sourceDataset,
        IdentifierLinkRec.provenance.sourceRecordId,
        IdentifierLinkRec.derivation
      ),
      IdentifierLinkRec.linkId
    )
    assertEquals(
      IdentifierNormalizer.normalize(IdentifierKind.Doi, IdentifierLinkRec.rawValue),
      Right(IdentifierLinkRec.normalizedValue)
    )
  }

  test("known answer: RejectId and raw-input hash of the frozen reject example") {
    assertEquals(RejectId.locator(RejectInputPath, None, Some(RejectOffset)), Right(RejectLocator))
    assertEquals(
      RejectId.derive(
        "J01-DblpExtractJob",
        SourceType.Dblp,
        "2026-11-01",
        "run-d4b6708729fed006cdaf7665682d2c8f",
        "s3://example-raw/dblp/snapshot_date=2026-11-01/dblp.xml.gz",
        Some(1048576L),
        "s3://example-raw/dblp/snapshot_date=2026-11-01/dblp.xml.gz@1048576",
        "MALFORMED_XML"
      ),
      RejectIdV
    )
    assertEquals(StableHash.contentHash(RejectRaw), RejectRawHash)
    // Finding 5: the raw-input hash is computed from the bytes as read.
    assertEquals(StableHash.contentHash(RejectRaw.getBytes(StandardCharsets.UTF_8)), RejectRawHash)
  }

  test("representative pipeline records are valid") {
    assertEquals(Validation.validate(MatchCandidateRec), Right(MatchCandidateRec))
    assertEquals(Validation.validate(IdentifierLinkRec), Right(IdentifierLinkRec))
    assertEquals(Validation.validate(RejectRec), Right(RejectRec))
  }

  // MentionTeam

  test("a team must list mentions in author-position order") {
    val swapped = Team3.copy(mentionIds = Vector(Mention1Id, Mention0Id, Mention2Id))
    assertEquals(codes(swapped), Set(Inconsistent))
    assertEquals(paths(swapped), Set("mentionIds[0]", "mentionIds[1]"))
  }

  test("a team mention from another source record is rejected") {
    val foreign = AuthorMentionId.derive(SourceType.OpenAlex, "W123", 2)
    val bad     = Team3.copy(mentionIds = Vector(Mention0Id, Mention1Id, foreign))
    assertEquals(paths(bad), Set("mentionIds[2]"))
  }

  test("duplicate, malformed, and miscounted team members are rejected") {
    assert(codes(Team3.copy(mentionIds = Vector(Mention0Id, Mention0Id))).contains(Duplicate))
    assert(codes(Team3.copy(mentionIds = Vector("am:XYZ", Mention1Id))).contains(MalformedId))
    assertEquals(paths(Team3.copy(teamSize = 4)), Set("teamSize"))
    assertEquals(paths(Team3.copy(expectedPairCount = 6)), Set("expectedPairCount"))
  }

  test("expectedPairCount is n * (n - 1) / 2 in Long arithmetic") {
    assertEquals(MentionTeam.pairCount(0), 0L)
    assertEquals(MentionTeam.pairCount(1), 0L)
    assertEquals(MentionTeam.pairCount(2), 1L)
    assertEquals(MentionTeam.pairCount(3), 3L)
    assertEquals(MentionTeam.pairCount(100000), 4999950000L)
  }

  test("pairExpansion must agree with team size") {
    assertEquals(
      paths(Team3.copy(pairExpansion = PairExpansion.NotApplicable)),
      Set("pairExpansion")
    )
    val solo = Team3.copy(
      mentionIds = Vector(Mention0Id),
      teamSize = 1,
      expectedPairCount = 0,
      pairExpansion = PairExpansion.NotApplicable
    )
    assertEquals(Validation.validate(solo), Right(solo))
    assertEquals(paths(solo.copy(pairExpansion = PairExpansion.Full)), Set("pairExpansion"))
    val empty = solo.copy(mentionIds = Vector.empty, teamSize = 0)
    assertEquals(Validation.validate(empty), Right(empty))
  }

  // Ruling 4 (docs/agent-runs/phase-04/rulings-01.md item 4): no team of two or more authors is
  // left unexpanded. These tests fail if a suppressing expansion state or size cap returns.

  test("ruling 4: PairExpansion has no suppressing value") {
    assertEquals(PairExpansion.values.toSeq, Seq(PairExpansion.Full, PairExpansion.NotApplicable))
    val js = ujson.read(Json.encode(Team3))
    js("pairExpansion") = ujson.Str("SKIPPED_OVERSIZE")
    val result = Json.decode[MentionTeam](ujson.write(js))
    assert(result.left.exists(_.contains("unknown PairExpansion value 'SKIPPED_OVERSIZE'")), result)
  }

  test("ruling 4: every team of 2 or more, of any size, must be FULL with n(n-1)/2 pairs") {
    // 600 exceeds both the packaged oversize-team threshold (100) and the removed cap (500).
    Seq(2, 3, 101, 501, 600).foreach { n =>
      val ids  = Vector.tabulate(n)(i => AuthorMentionId.derive(SourceType.Dblp, DblpKey, i))
      val team = Team3.copy(
        mentionIds = ids,
        teamSize = n,
        expectedPairCount = MentionTeam.pairCount(n)
      )
      assertEquals(Validation.validate(team), Right(team), s"n = $n")
      assertEquals(
        paths(team.copy(pairExpansion = PairExpansion.NotApplicable)),
        Set("pairExpansion"),
        s"n = $n"
      )
    }
    assertEquals(MentionTeam.pairCount(600), 179700L)
  }

  test("a team without a valid run ID or snapshot is rejected (provenance)") {
    val bad = Team3.copy(provenance = Team3.provenance.copy(runId = "", snapshot = " "))
    assertEquals(codes(bad), Set(MissingProvenanceField))
  }

  // AuthorPaperRecord

  test("an author-paper mention ID must match its position") {
    assertEquals(paths(AuthorPaper.copy(position = 0)), Set("mentionId"))
    assertEquals(codes(AuthorPaper.copy(position = 3)), Set(OutOfRange, Inconsistent))
    assertEquals(paths(AuthorPaper.copy(teamSize = 0)), Set("teamSize", "position"))
    assertEquals(paths(AuthorPaper.copy(workId = "isbn:1")), Set("workId"))
  }

  // MentionPairCandidate

  test("mention pairs must be canonically ordered by mention ID, not by position") {
    val reversed = MentionPairRec.copy(
      mentionA = Mention1Id,
      mentionB = Mention2Id,
      positionA = 1,
      positionB = 2
    )
    assertEquals(codes(reversed), Set(UnorderedPair))
    assertEquals(paths(reversed), Set("mentionA"))
  }

  test("a mention self-pair is rejected") {
    val self = MentionPairRec.copy(mentionA = Mention1Id, positionA = 1)
    assert(codes(self).contains(SelfPair), codes(self))
  }

  test("pair positions must match the mention IDs and lie inside the team") {
    assertEquals(
      paths(MentionPairRec.copy(positionA = 0)),
      Set("mentionA")
    )
    assert(codes(MentionPairRec.copy(teamSize = 2)).contains(OutOfRange))
    assertEquals(
      paths(MentionPairRec.copy(teamSize = 1)),
      Set("teamSize", "positionA", "positionB")
    )
  }

  test("a pair with a researcher ID instead of a mention ID is rejected") {
    val bad = MentionPairRec.copy(mentionA = OpenAlexAuthor)
    assert(codes(bad).contains(MalformedId), codes(bad))
  }

  test("MentionPair.of orders by ordinal mention ID; ordered rejects reversed input") {
    val p = MentionPair.of(Mention1Id, Mention2Id).toOption.get
    assertEquals((p.a, p.b), (Mention2Id, Mention1Id))
    assert(MentionPair.ordered(Mention1Id, Mention2Id).left.exists(_.contains("not canonically")))
    assert(MentionPair.of(Mention1Id, Mention1Id).left.exists(_.contains("self-pair")))
    assert(MentionPair.of(Mention1Id, OpenAlexAuthor).isLeft)
  }

  test("an unknown pairExpansion value fails decoding") {
    val js = ujson.read(Json.encode(Team3))
    js("pairExpansion") = ujson.Str("TRUNCATED")
    val result = Json.decode[MentionTeam](ujson.write(js))
    assert(result.left.exists(_.contains("unknown PairExpansion value 'TRUNCATED'")), result)
  }

  // Identifier normalizers

  test("ROR: resolver prefix stripped, lower-cased, MOD 97-10 checksum enforced") {
    assertEquals(Ror.normalize("https://ror.org/03vek6s52"), Right("03vek6s52"))
    assertEquals(Ror.normalize(" ROR:042NB2S44 "), Right("042nb2s44"))
    assertEquals(Ror.normalize("02mhbdp94"), Right("02mhbdp94"))
    assertEquals(Ror.checksum("00f54p0"), "54")
    assert(Ror.normalize("03vek6s53").left.exists(_.contains("checksum")))
    assert(Ror.normalize("13vek6s52").isLeft)
    assert(Ror.normalize("03vek6i52").isLeft) // 'i' is not Crockford base-32
  }

  test("ISSN: hyphenated, upper-case X, MOD 11 check enforced") {
    assertEquals(Issn.normalize("00280836"), Right("0028-0836"))
    assertEquals(Issn.normalize("issn:0317-8471"), Right("0317-8471"))
    assertEquals(Issn.checkCharacter("0028083"), '6')
    assert(Issn.normalize("0028-0837").left.exists(_.contains("check")))
    assert(Issn.normalize("0028-083").isLeft)
  }

  test("ISBN: ISBN-10 converted to ISBN-13, checks enforced") {
    assertEquals(Isbn.normalize("0-306-40615-2"), Right("9780306406157"))
    assertEquals(Isbn.normalize("978-0-306-40615-7"), Right("9780306406157"))
    assertEquals(Isbn.normalize("ISBN: 978 0 306 40615 7"), Right("9780306406157"))
    assert(Isbn.normalize("0-306-40615-3").isLeft)
    assert(Isbn.normalize("978-0-306-40615-8").isLeft)
    assert(Isbn.normalize("977-0-306-40615-7").isLeft)
  }

  test("DBLP key: trimmed, otherwise opaque and case-sensitive") {
    // `Fixtures.DblpKey` (the sample key string) shadows the normalizer object through the
    // wildcard import, so the normalizer is named by its full path.
    val key = scholarchain.core.DblpKey
    assertEquals(key.normalize(" conf/sigmod/Name21 "), Right("conf/sigmod/Name21"))
    assertEquals(key.normalize("homepages/g/MingGu2"), Right("homepages/g/MingGu2"))
    assert(key.normalize("conf").isLeft)
    assert(key.normalize("Conf/sigmod/x").isLeft)
    assert(key.normalize("conf/sig mod/x").isLeft)
    assertEquals(key.normalize(DblpKey), Right(DblpKey))
  }

  test("DBLP person name keeps the homonym number and collapses whitespace") {
    assertEquals(
      DblpPersonName.normalize("  Ming   Gu 0002 "),
      Right(DblpPersonName("Ming Gu 0002", "Ming Gu", Some("0002")))
    )
    assertEquals(
      DblpPersonName.normalize("Ada Example"),
      Right(DblpPersonName("Ada Example", "Ada Example", None))
    )
    // Decomposed o + combining diaeresis normalizes to the precomposed character (NFC).
    assertEquals(DblpPersonName.normalize("Christof Vömel").map(_.key), Right("Christof Vömel"))
    assertEquals(DblpPersonName.normalize("Ada 123").map(_.homonym), Right(None))
    assert(DblpPersonName.normalize("   ").isLeft)
  }

  test("GRID and Ringgold") {
    assertEquals(Grid.normalize(" GRID.38142.3C "), Right("grid.38142.3c"))
    assert(Grid.normalize("grid.38142").isLeft)
    assertEquals(Ringgold.normalize("ringgold:60002"), Right("60002"))
    assert(Ringgold.normalize("060002").isLeft)
  }

  test("every identifier normalizer is idempotent and has a join key namespace") {
    val samples: Map[IdentifierKind, String] = Map(
      IdentifierKind.Doi                 -> "https://doi.org/10.1234/Example.2024",
      IdentifierKind.Arxiv               -> "arXiv:2101.00001v3",
      IdentifierKind.Orcid               -> "https://orcid.org/0000-0002-1825-0097",
      IdentifierKind.OpenAlexWork        -> "https://openalex.org/W42",
      IdentifierKind.OpenAlexAuthor      -> "a123",
      IdentifierKind.OpenAlexInstitution -> "https://openalex.org/I27837315",
      IdentifierKind.DblpKey             -> "conf/sigmod/Name21",
      IdentifierKind.DblpPerson          -> "Ming  Gu 0002",
      IdentifierKind.Ror                 -> "https://ror.org/03vek6s52",
      IdentifierKind.Grid                -> "grid.38142.3c",
      IdentifierKind.Ringgold            -> "1812",
      IdentifierKind.Issn                -> "00280836",
      IdentifierKind.Isbn                -> "0-306-40615-2"
    )
    assertEquals(samples.keySet, IdentifierKind.values.toSet)
    IdentifierKind.values.foreach { k =>
      val once = IdentifierNormalizer.normalize(k, samples(k))
      assert(once.isRight, s"$k: $once")
      assertEquals(once.flatMap(IdentifierNormalizer.normalize(k, _)), once, k.toString)
      assert(k.namespace.matches("^[a-z][a-z-]*$"), k.toString)
    }
    assertEquals(
      IdentifierNormalizer.normalize(IdentifierKind.OpenAlexInstitution, "I1"),
      Right("I1")
    )
    assert(IdentifierNormalizer.normalize(IdentifierKind.OpenAlexInstitution, "W1").isLeft)
    assert(IdentifierNormalizer.normalize(IdentifierKind.Doi, null).isLeft)
  }

  test("join keys for DOI, arXiv, and DBLP keys equal the corresponding work IDs") {
    assertEquals(
      IdentifierNormalizer.joinKey(IdentifierKind.Doi, "10.1234/example.2024"),
      WorkIdValue
    )
    assertEquals(
      IdentifierNormalizer.joinKey(IdentifierKind.DblpKey, DblpKey),
      WorkId.derive(SourceType.Dblp, DblpKey, None, None).toOption.get
    )
    assertEquals(
      IdentifierNormalizer.joinKey(IdentifierKind.Arxiv, "2101.00001"),
      WorkId.derive(SourceType.Dblp, DblpKey, None, Some("2101.00001")).toOption.get
    )
    assertEquals(
      IdentifierNormalizer.joinKey(IdentifierKind.Orcid, "0000-0002-1825-0097"),
      OrcidResearcher
    )
  }

  test("new wire enums use stable upper-case strings") {
    assertEquals(Json.encode(PairExpansion.Full), "\"FULL\"")
    assertEquals(Json.encode(PairExpansion.NotApplicable), "\"NOT_APPLICABLE\"")
    assertEquals(Json.encode(IdentifierKind.OpenAlexInstitution), "\"OPENALEX_INSTITUTION\"")
    assertEquals(Json.encode(LinkSubjectType.ResearcherProfile), "\"RESEARCHER_PROFILE\"")
    assertEquals(Json.encode(IdentifierDerivation.UrlDerived), "\"URL_DERIVED\"")
    assertEquals(Json.encode(MatchEntityType.AuthorMention), "\"AUTHOR_MENTION\"")
  }

  // ---------------------------------------------------------------------------------------------
  // Work order 06 (review 02 findings; rulings-04). One failing case per validator rule.
  // ---------------------------------------------------------------------------------------------

  private def errs[A: Validator](a: A): Vector[ValidationError] =
    Validation.validate(a).left.toOption.getOrElse(Vector.empty)

  private def codeAt[A: Validator](a: A, path: String): Set[ValidationCode] =
    errs(a).filter(_.path == path).map(_.code).toSet

  private val ZeroHash = "0" * StableHash.IdHexLength

  // Finding 1: MatchCandidate

  test("MatchCandidate: a reversed pair is rejected as unordered") {
    val reversed = MatchCandidateRec.copy(leftId = Mention0Id, rightId = OpenAlexMention0Id)
    assertEquals(codes(reversed), Set(UnorderedPair))
    assertEquals(paths(reversed), Set("leftId"))
  }

  test("MatchCandidate: a self-pair is rejected") {
    val self = MatchCandidateRec.copy(rightId = OpenAlexMention0Id)
    assertEquals(codeAt(self, "rightId"), Set(SelfPair))
    // The candidate ID cannot be derived for a self-pair.
    assertEquals(codeAt(self, "candidateId"), Set(Inconsistent))
  }

  test("MatchCandidate: subject IDs must fit the entity type") {
    val wrongType = MatchCandidateRec.copy(entityType = MatchEntityType.Work)
    assertEquals(codeAt(wrongType, "leftId"), Set(MalformedId))
    assertEquals(codeAt(wrongType, "rightId"), Set(MalformedId))
  }

  test("MatchCandidate: blockKeys must be non-empty, non-blank, sorted, and distinct") {
    val unsorted = MatchCandidateRec.copy(blockKeys = MatchCandidateRec.blockKeys.reverse)
    assertEquals(codes(unsorted), Set(Duplicate))
    assertEquals(paths(unsorted), Set("blockKeys"))
    val dup = MatchCandidateRec.copy(blockKeys = Vector("fi-ln:a|example", "fi-ln:a|example"))
    assertEquals(codes(dup), Set(Duplicate))
    assertEquals(codes(MatchCandidateRec.copy(blockKeys = Vector.empty)), Set(Empty))
    assertEquals(paths(MatchCandidateRec.copy(blockKeys = Vector(" "))), Set("blockKeys[0]"))
  }

  test("MatchCandidate: features must be non-empty and finite") {
    Seq(Double.NaN, Double.PositiveInfinity, Double.NegativeInfinity).foreach { v =>
      val bad =
        MatchCandidateRec.copy(features = MatchCandidateRec.features + ("yearDistance" -> v))
      assertEquals(codes(bad), Set(OutOfRange), v.toString)
      assertEquals(paths(bad), Set("features.yearDistance"), v.toString)
    }
    assertEquals(codes(MatchCandidateRec.copy(features = Map.empty)), Set(Empty))
    assertEquals(paths(MatchCandidateRec.copy(features = Map(" " -> 1.0))), Set("features"))
  }

  test("MatchCandidate: provenance.policyVersion is required") {
    val bad =
      MatchCandidateRec.copy(provenance = MatchCandidateRec.provenance.copy(policyVersion = None))
    assertEquals(codeAt(bad, "provenance.policyVersion"), Set(MissingProvenanceField))
  }

  test("MatchCandidate: candidateId must follow its formula") {
    val stale = MatchCandidateRec.copy(candidateId = "mc:" + ZeroHash)
    assertEquals(codes(stale), Set(Inconsistent))
    assertEquals(paths(stale), Set("candidateId"))
    val otherFeatures = MatchCandidateRec.copy(featureSetVersion = "features-v2")
    assertEquals(paths(otherFeatures), Set("candidateId"))
    val otherPolicy = MatchCandidateRec.copy(provenance =
      MatchCandidateRec.provenance.copy(policyVersion = Some("hadoop-v2"))
    )
    assertEquals(paths(otherPolicy), Set("candidateId"))
    assertEquals(
      codeAt(MatchCandidateRec.copy(candidateId = "mc:XYZ"), "candidateId"),
      Set(MalformedId, Inconsistent)
    )
    assertEquals(
      codeAt(MatchCandidateRec.copy(featureSetVersion = " "), "featureSetVersion"),
      Set(BlankField)
    )
  }

  // Finding 1 and finding 3 (ruling 1): IdentifierLink

  private def relinked(l: IdentifierLink): IdentifierLink =
    l.copy(linkId =
      IdentifierLinkId.derive(
        l.subjectType,
        l.subjectId,
        l.kind,
        l.normalizedValue,
        l.provenance.sourceDataset,
        l.provenance.sourceRecordId,
        l.derivation
      )
    )

  test("IdentifierLink: a non-normalized or malformed value is rejected") {
    val upper = IdentifierLinkRec.copy(normalizedValue = "10.1234/Example.2024")
    assertEquals(codeAt(upper, "normalizedValue"), Set(Inconsistent))
    // Even with a matching link ID, the value itself is rejected.
    assertEquals(paths(relinked(upper)), Set("normalizedValue"))
    val malformed = relinked(IdentifierLinkRec.copy(normalizedValue = "not-a-doi"))
    assertEquals(codes(malformed), Set(MalformedId))
    assertEquals(paths(malformed), Set("normalizedValue"))
  }

  test("IdentifierLink: linkId must follow its formula") {
    val stale = IdentifierLinkRec.copy(linkId = "il:" + ZeroHash)
    assertEquals(codes(stale), Set(Inconsistent))
    assertEquals(paths(stale), Set("linkId"))
    assertEquals(
      codeAt(IdentifierLinkRec.copy(linkId = "il:XYZ"), "linkId"),
      Set(MalformedId, Inconsistent)
    )
  }

  test("IdentifierLink: subject ID must fit the subject type; rawValue must not be blank") {
    val wrongType = relinked(IdentifierLinkRec.copy(subjectType = LinkSubjectType.AuthorMention))
    assertEquals(codes(wrongType), Set(MalformedId))
    assertEquals(paths(wrongType), Set("subjectId"))
    assertEquals(codes(IdentifierLinkRec.copy(rawValue = " ")), Set(BlankField))
  }

  test("ruling 1: links that differ only in source record ID get distinct IDs") {
    val other = relinked(
      IdentifierLinkRec.copy(provenance =
        IdentifierLinkRec.provenance.copy(sourceRecordId = "journals/example/Example2024b")
      )
    )
    assertEquals(Validation.validate(other), Right(other))
    assertNotEquals(other.linkId, IdentifierLinkRec.linkId)
    // Keeping the old ID for the other source record is rejected.
    val collapsed = other.copy(linkId = IdentifierLinkRec.linkId)
    assertEquals(paths(collapsed), Set("linkId"))
  }

  test("ruling 1: links that differ only in derivation get distinct IDs") {
    val other = relinked(IdentifierLinkRec.copy(derivation = IdentifierDerivation.SourceField))
    assertEquals(Validation.validate(other), Right(other))
    assertNotEquals(other.linkId, IdentifierLinkRec.linkId)
    val collapsed = other.copy(linkId = IdentifierLinkRec.linkId)
    assertEquals(paths(collapsed), Set("linkId"))
  }

  test("ruling 1: links that differ only in source dataset still get distinct IDs") {
    val other = relinked(
      IdentifierLinkRec.copy(provenance =
        IdentifierLinkRec.provenance.copy(sourceDataset = SourceType.Crossref)
      )
    )
    assertEquals(Validation.validate(other), Right(other))
    assertNotEquals(other.linkId, IdentifierLinkRec.linkId)
  }

  // Finding 1: RejectRecord

  private def reIded(r: RejectRecord): RejectRecord =
    val loc = RejectId.locator(r.inputPath, r.sourceRecordId, r.byteOffset).toOption.get
    r.copy(
      rejectId = RejectId.derive(
        r.stage,
        r.provenance.sourceDataset,
        r.provenance.snapshot,
        r.provenance.runId,
        r.inputPath,
        r.byteOffset,
        loc,
        r.reasonCode
      ),
      provenance = r.provenance.copy(sourceRecordId = loc)
    )

  test("RejectRecord: provenance.sourceRecordId must equal the locator") {
    val bad = RejectRec.copy(provenance = RejectRec.provenance.copy(sourceRecordId = DblpKey))
    assertEquals(codes(bad), Set(Inconsistent))
    assertEquals(paths(bad), Set("provenance.sourceRecordId"))
    // With a source record ID, the locator is that ID, not path@offset.
    val withId = RejectRec.copy(sourceRecordId = Some(DblpKey))
    assertEquals(codeAt(withId, "provenance.sourceRecordId"), Set(Inconsistent))
    val fixed = reIded(withId)
    assertEquals(Validation.validate(fixed), Right(fixed))
    assertEquals(fixed.provenance.sourceRecordId, DblpKey)
  }

  test("RejectRecord: neither a source record ID nor a byte offset is rejected") {
    val bad = RejectRec.copy(sourceRecordId = None, byteOffset = None)
    assertEquals(codes(bad), Set(MissingProvenanceField))
    assertEquals(paths(bad), Set("sourceRecordId"))
  }

  test("finding 10: a reasonCode outside the pattern is MalformedValue, a blank one BlankField") {
    Seq("malformed_xml", "1BAD", "BAD-CODE", "_BAD", "BAD CODE").foreach { rc =>
      val bad = reIded(RejectRec.copy(reasonCode = rc))
      assertEquals(codes(bad), Set(MalformedValue), rc)
      assertEquals(paths(bad), Set("reasonCode"), rc)
    }
    Seq("", "  ").foreach { rc =>
      val bad = reIded(RejectRec.copy(reasonCode = rc))
      assertEquals(codes(bad), Set(BlankField), s"'$rc'")
    }
    val ok = reIded(RejectRec.copy(reasonCode = "MISSING_TITLE_2"))
    assertEquals(Validation.validate(ok), Right(ok))
  }

  test("RejectRecord: provenance.contentHash is required and well-formed (requireHash)") {
    val missing = RejectRec.copy(provenance = RejectRec.provenance.copy(contentHash = None))
    assertEquals(codes(missing), Set(MissingProvenanceField))
    assertEquals(paths(missing), Set("provenance.contentHash"))
    val malformed =
      RejectRec.copy(provenance = RejectRec.provenance.copy(contentHash = Some("sha256:xyz")))
    assertEquals(codes(malformed), Set(MalformedHash))
  }

  test("RejectRecord: excerptTruncated needs an excerpt; an excerpt must not be empty") {
    val truncated = RejectRec.copy(excerpt = None, excerptTruncated = true)
    assertEquals(codes(truncated), Set(Inconsistent))
    assertEquals(paths(truncated), Set("excerptTruncated"))
    val noExcerpt = RejectRec.copy(excerpt = None)
    assertEquals(Validation.validate(noExcerpt), Right(noExcerpt))
    assertEquals(codes(RejectRec.copy(excerpt = Some(""))), Set(BlankField))
  }

  test("RejectRecord: stage, inputPath, detail, byteOffset, and rejectId rules") {
    assertEquals(codeAt(RejectRec.copy(stage = " "), "stage"), Set(BlankField))
    assertEquals(codeAt(RejectRec.copy(detail = Some(" ")), "detail"), Set(BlankField))
    val negative = reIded(RejectRec.copy(byteOffset = Some(-1L)))
    assertEquals(codes(negative), Set(OutOfRange))
    assertEquals(paths(negative), Set("byteOffset"))
    val blankPath = reIded(RejectRec.copy(inputPath = " "))
    assertEquals(paths(blankPath), Set("inputPath"))
    val stale = RejectRec.copy(rejectId = "rj:" + ZeroHash)
    assertEquals(codes(stale), Set(Inconsistent))
    assertEquals(paths(stale), Set("rejectId"))
  }

  // Finding 4: reject IDs keep input file and offset apart.

  test("finding 4: the same source record ID in two input files gives two reject IDs") {
    val a = reIded(
      RejectRec.copy(sourceRecordId = Some(DblpKey), byteOffset = None, inputPath = "s3://x/part-0")
    )
    val b = reIded(a.copy(inputPath = "s3://x/part-1"))
    assertEquals(Validation.validate(a), Right(a))
    assertEquals(Validation.validate(b), Right(b))
    assertEquals(a.provenance.sourceRecordId, b.provenance.sourceRecordId)
    assertNotEquals(a.rejectId, b.rejectId)
    // Reusing the first file's ID for the second file is rejected.
    assertEquals(paths(b.copy(rejectId = a.rejectId)), Set("rejectId"))
  }

  test("finding 4: the same source record ID at two offsets, or with and without one, differs") {
    val base = RejectRec.copy(sourceRecordId = Some(DblpKey))
    val at0  = reIded(base.copy(byteOffset = Some(0L)))
    val at10 = reIded(base.copy(byteOffset = Some(10L)))
    val none = reIded(base.copy(byteOffset = None))
    Seq(at0, at10, none).foreach(r => assertEquals(Validation.validate(r), Right(r)))
    assertEquals(Set(at0.rejectId, at10.rejectId, none.rejectId).size, 3)
    assertEquals(paths(at10.copy(rejectId = at0.rejectId)), Set("rejectId"))
  }

  // Finding 2: the excerpt bound comes from configuration and is enforced by the validator.

  test("finding 2: excerpt exactly at the configured limit is valid; one over is rejected") {
    val limit   = RejectLimits.maxExcerptChars
    val atLimit = RejectRec.copy(excerpt = Some("a" * limit), excerptTruncated = true)
    assertEquals(Validation.validate(atLimit), Right(atLimit))
    val over = RejectRec.copy(excerpt = Some("a" * (limit + 1)), excerptTruncated = true)
    assertEquals(codes(over), Set(OutOfRange))
    assertEquals(paths(over), Set("excerpt"))
    assertEquals(Validation.checkExcerpt(atLimit, limit), Vector.empty)
    assertEquals(Validation.checkExcerpt(over, limit).map(_.code), Vector(OutOfRange))
  }

  test("finding 2: the excerpt bound counts code points, so a surrogate pair counts once") {
    val limit = RejectLimits.maxExcerptChars
    val face  = new String(Character.toChars(0x1f600)) // U+1F600, two UTF-16 code units
    assertEquals(face.length, 2)
    val atLimit = RejectRec.copy(excerpt = Some(face * limit))
    assertEquals(atLimit.excerpt.get.length, 2 * limit) // over the limit in UTF-16 units
    assertEquals(Validation.validate(atLimit), Right(atLimit))
    val over = RejectRec.copy(excerpt = Some(face * limit + "a"))
    assertEquals(paths(over), Set("excerpt"))
    val mixed = RejectRec.copy(excerpt = Some("a" * (limit - 1) + face))
    assertEquals(Validation.validate(mixed), Right(mixed))
  }

  test("finding 2: the validator takes its limit from the loaded configuration") {
    val env     = Map("SCHOLARCHAIN_HADOOP_REJECT_MAX_EXCERPT_CHARS" -> "8")
    val rejects = scholarchain.core.config.ConfigLoader
      .loadHadoop(env)
      .fold(e => fail(s"unexpected errors: $e"), _.rejects)
    val v     = Validator.rejectRecord(rejects)
    val eight = RejectRec.copy(excerpt = Some("12345678"))
    val nine  = RejectRec.copy(excerpt = Some("123456789"))
    assertEquals(v.errors(eight, ""), Vector.empty)
    assertEquals(v.errors(nine, "").map(e => (e.path, e.code)), Vector(("excerpt", OutOfRange)))
    // The frozen example's excerpt exceeds 8 code points, so it fails under this configuration
    // and passes under the packaged one.
    assert(RejectRaw.length > 8)
    assertEquals(v.errors(RejectRec, "").map(_.path), Vector("excerpt"))
    assertEquals(Validation.validate(RejectRec), Right(RejectRec))
  }

  // Finding 5: content hash of raw bytes.

  test("finding 5: contentHash over raw bytes; known answers and non-UTF-8 input") {
    assertEquals(
      StableHash.contentHash(Array.emptyByteArray),
      "sha256:e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
    )
    assertEquals(
      StableHash.contentHash("abc".getBytes(StandardCharsets.US_ASCII)),
      "sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    )
    // 0xC3 0x28 is not valid UTF-8. Decoding it would replace bytes, so hashing the decoded text
    // differs from hashing the bytes as read.
    val invalid = Array(0xc3.toByte, 0x28.toByte)
    val decoded = new String(invalid, StandardCharsets.UTF_8)
    assertNotEquals(StableHash.contentHash(invalid), StableHash.contentHash(decoded))
    assert(StableHash.isContentHash(StableHash.contentHash(invalid)))
  }

  // Finding 9: common real-world identifier forms.

  test("finding 9: ISBN with an 'ISBN' label and no colon") {
    Seq(
      "ISBN 978-0-306-40615-7",
      "ISBN 0-306-40615-2",
      "isbn  9780306406157",
      "ISBN-13: 978-0-306-40615-7",
      "ISBN-10 0-306-40615-2",
      "ISBN 978 0 306 40615 7"
    ).foreach(s => assertEquals(Isbn.normalize(s), Right("9780306406157"), s))
    Seq(
      "ISBN 978-0-306-40615-8", // check digit
      "ISBN978-0-306-40615-7",  // label run into the value
      "ISBX 978-0-306-40615-7",
      "ISBN 978-0-306-40615"
    ).foreach(s => assert(Isbn.normalize(s).isLeft, s))
  }

  test("finding 9: ISSN with an 'ISSN' label and no colon") {
    Seq("ISSN 0028-0836", "ISSN: 0028-0836", "issn 00280836", " ISSN 0028-0836")
      .foreach(s => assertEquals(Issn.normalize(s), Right("0028-0836"), s))
    Seq("ISSN 0028-0837", "ISSN0028-0836", "ISSN 0028-08361", "ISBN 0028-0836")
      .foreach(s => assert(Issn.normalize(s).isLeft, s))
  }

  test("finding 9: ROR without the URL scheme") {
    Seq("ror.org/03vek6s52", "www.ror.org/03vek6s52", "ROR.ORG/03VEK6S52", " ror.org/03vek6s52 ")
      .foreach(s => assertEquals(Ror.normalize(s), Right("03vek6s52"), s))
    Seq("ror.org/03vek6s53", "example.org/03vek6s52", "ror.org/", "ror.org//03vek6s52")
      .foreach(s => assert(Ror.normalize(s).isLeft, s))
  }

  test("finding 9: no-break and other Unicode spaces in DBLP person names") {
    assertEquals(
      DblpPersonName.normalize("Ada Example"),
      Right(DblpPersonName("Ada Example", "Ada Example", None))
    )
    assertEquals(
      DblpPersonName.normalize(" Ming Gu  0002　"),
      Right(DblpPersonName("Ming Gu 0002", "Ming Gu", Some("0002")))
    )
    assertEquals(
      IdentifierNormalizer.normalize(IdentifierKind.DblpPerson, "Ada Example"),
      Right("Ada Example")
    )
    assert(DblpPersonName.normalize("  　").isLeft)
    assert(DblpPersonName.normalize("Ada\u0000Example").left.exists(_.contains("control")))
    assert(DblpPersonName.normalize("Ada\u0007Example").isLeft)
  }

  test("finding 9: a DBLP person name with spaces has a valid, injective join key") {
    val key = IdentifierNormalizer.joinKey(IdentifierKind.DblpPerson, "Ming Gu 0002")
    assertEquals(key, "dblp-person:Ming%20Gu%200002")
    assertEquals(NamespacedId.validate(key), Right(key))
    assertNotEquals(
      IdentifierNormalizer.joinKey(IdentifierKind.DblpPerson, "A B"),
      IdentifierNormalizer.joinKey(IdentifierKind.DblpPerson, "A%20B")
    )
    assertEquals(
      IdentifierNormalizer.joinKey(IdentifierKind.DblpPerson, "A%20B"),
      "dblp-person:A%2520B"
    )
    // Every other kind keeps the plain form; DOI join keys still equal work IDs.
    assertEquals(
      IdentifierNormalizer.joinKey(IdentifierKind.Doi, "10.1234/example.2024"),
      WorkIdValue
    )
  }

  test("finding 9: the join key of every normalized sample is a valid namespaced ID") {
    Seq(
      IdentifierKind.Doi                 -> "10.1234/example.2024",
      IdentifierKind.Arxiv               -> "2101.00001",
      IdentifierKind.Orcid               -> "0000-0002-1825-0097",
      IdentifierKind.OpenAlexWork        -> "W42",
      IdentifierKind.OpenAlexAuthor      -> "A123",
      IdentifierKind.OpenAlexInstitution -> "I27837315",
      IdentifierKind.DblpKey             -> "conf/sigmod/Name21",
      IdentifierKind.DblpPerson          -> "Ming Gu 0002",
      IdentifierKind.Ror                 -> "03vek6s52",
      IdentifierKind.Grid                -> "grid.38142.3c",
      IdentifierKind.Ringgold            -> "1812",
      IdentifierKind.Issn                -> "0028-0836",
      IdentifierKind.Isbn                -> "9780306406157"
    ).foreach { (k, v) =>
      assertEquals(IdentifierNormalizer.normalize(k, v), Right(v), k.toString)
      val key = IdentifierNormalizer.joinKey(k, v)
      assertEquals(NamespacedId.validate(key), Right(key), k.toString)
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Work order 07 (review 03; rulings-05). Remaining failing cases and documented behavior.
  // ---------------------------------------------------------------------------------------------

  private def pathCodes[A: Validator](a: A): Set[(String, ValidationCode)] =
    errs(a).map(e => (e.path, e.code)).toSet

  // Ruling 1 (a)

  test("ruling 1a: IdentifierLink provenance with blank runId and snapshot and a foreign version") {
    val bad = IdentifierLinkRec.copy(provenance =
      IdentifierLinkRec.provenance.copy(runId = "", snapshot = " ", schemaVersion = "reject-v1")
    )
    assertEquals(
      pathCodes(bad),
      Set(
        ("provenance.runId", MissingProvenanceField),
        ("provenance.snapshot", MissingProvenanceField),
        ("provenance.schemaVersion", SchemaVersionMismatch)
      )
    )
  }

  // Ruling 1 (b): the record schema version is checked by the validator, not only by the decoder.
  // Record and provenance carry the same unsupported version, so the schema check is the only
  // defect.

  test("ruling 1b: MatchCandidate with an unsupported schemaVersion is rejected by the validator") {
    val v   = "match-candidate-v99"
    val bad = MatchCandidateRec.copy(
      schemaVersion = v,
      provenance = MatchCandidateRec.provenance.copy(schemaVersion = v)
    )
    assertEquals(pathCodes(bad), Set(("schemaVersion", UnsupportedSchemaVersion)))
  }

  test("ruling 1b: IdentifierLink with an unsupported schemaVersion is rejected by the validator") {
    val v   = "identifier-link-v99"
    val bad = IdentifierLinkRec.copy(
      schemaVersion = v,
      provenance = IdentifierLinkRec.provenance.copy(schemaVersion = v)
    )
    assertEquals(pathCodes(bad), Set(("schemaVersion", UnsupportedSchemaVersion)))
  }

  test("ruling 1b: RejectRecord with an unsupported schemaVersion is rejected by the validator") {
    val v   = "reject-v99"
    val bad =
      RejectRec.copy(schemaVersion = v, provenance = RejectRec.provenance.copy(schemaVersion = v))
    assertEquals(pathCodes(bad), Set(("schemaVersion", UnsupportedSchemaVersion)))
  }

  // Ruling 1 (c)

  test("ruling 1c: a malformed rejectId is MalformedId and Inconsistent") {
    val bad = RejectRec.copy(rejectId = "rj:XYZ")
    assertEquals(codeAt(bad, "rejectId"), Set(MalformedId, Inconsistent))
    assertEquals(paths(bad), Set("rejectId"))
  }

  // Ruling 1 (d). The locator of a blank source record ID is that blank string, and the locator is
  // also provenance.sourceRecordId, so the provenance rule reports it as well. Both errors are the
  // same defect seen through the two fields that carry it.

  test("ruling 1d: a blank RejectRecord sourceRecordId is BlankField") {
    val bad = reIded(RejectRec.copy(sourceRecordId = Some(" ")))
    assertEquals(bad.provenance.sourceRecordId, " ")
    assertEquals(codeAt(bad, "sourceRecordId"), Set(BlankField))
    assertEquals(
      pathCodes(bad),
      Set(
        ("sourceRecordId", BlankField),
        ("provenance.sourceRecordId", MissingProvenanceField)
      )
    )
  }

  // Ruling 2: rawValue is not part of the link ID.

  test("ruling 2: same-record links differing only in rawValue share one ID and both validate") {
    val other = IdentifierLinkRec.copy(rawValue = "10.1234/EXAMPLE.2024")
    assertNotEquals(other.rawValue, IdentifierLinkRec.rawValue)
    assertEquals(
      IdentifierNormalizer.normalize(IdentifierKind.Doi, other.rawValue),
      Right(IdentifierLinkRec.normalizedValue)
    )
    assertEquals(relinked(other).linkId, IdentifierLinkRec.linkId)
    assertEquals(other.linkId, IdentifierLinkIdV)
    assertEquals(Validation.validate(IdentifierLinkRec), Right(IdentifierLinkRec))
    assertEquals(Validation.validate(other), Right(other))
  }

  // Ruling 3: control characters are not trimmed, so the value is rejected.

  test("ruling 3: leading or trailing control characters are rejected, unlike String.trim") {
    assert(Ror.normalize("03vek6s52\u001F").isLeft)
    assert(IdentifierNormalizer.normalize(IdentifierKind.Ror, "03vek6s52\u001F").isLeft)
    assert(Issn.normalize("ISSN 0028-0836\u0001").isLeft)
    assert(IdentifierNormalizer.normalize(IdentifierKind.Issn, "ISSN 0028-0836\u0001").isLeft)
    assert(
      DblpPersonName.normalize("\u0001Ada Example").left.exists(_.contains("control")),
      DblpPersonName.normalize("\u0001Ada Example")
    )
    assert(IdentifierNormalizer.normalize(IdentifierKind.DblpPerson, "\u0001Ada Example").isLeft)
    // String.trim would have stripped them; trimAll keeps them.
    assertEquals("03vek6s52\u001F".trim, "03vek6s52")
    assertEquals(PrefixSupport.trimAll("03vek6s52\u001F"), "03vek6s52\u001F")
    assertEquals(PrefixSupport.trimAll("\u0001Ada Example"), "\u0001Ada Example")
  }

  test("ruling 3: ordinary ASCII and Unicode spaces at the ends are still stripped") {
    assertEquals(PrefixSupport.trimAll(" \t\n\u000B\f\r x   　"), "x")
    assertEquals(Ror.normalize("\t 03vek6s52 \n"), Right("03vek6s52"))
    assertEquals(Issn.normalize("　ISSN 0028-0836\r\n"), Right("0028-0836"))
    assertEquals(
      DblpPersonName.normalize(" Ada Example\t "),
      Right(DblpPersonName("Ada Example", "Ada Example", None))
    )
    assertEquals(
      IdentifierNormalizer.normalize(IdentifierKind.DblpPerson, "  Ada Example \n"),
      Right("Ada Example")
    )
  }
