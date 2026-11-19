package scholarchain.core

import Fixtures.*
import ValidationCode.*

class ValidationSuite extends munit.FunSuite:

  private def codes[A: Validator](a: A): Set[ValidationCode] =
    Validation.validate(a).left.toOption.getOrElse(Vector.empty).map(_.code).toSet

  private def paths[A: Validator](a: A): Set[String] =
    Validation.validate(a).left.toOption.getOrElse(Vector.empty).map(_.path).toSet

  private def assertValid[A: Validator](a: A)(using munit.Location): Unit =
    assertEquals(Validation.validate(a), Right(a))

  test("every representative record is valid") {
    assertValid(Work)
    assertValid(Researcher)
    assertValid(Authorship)
    assertValid(Team)
    assertValid(PairCandidate)
    assertValid(Edge)
    assertValid(Metrics)
    assertValid(VenueRec)
    assertValid(InstitutionRec)
    assertValid(TopicRec)
    assertValid(Decision)
    assertValid(Node)
    assertValid(GraphEdgeRec)
    assertValid(ChunkEvidence)
    assertValid(MetricEvidence)
    assertValid(Bundle)
    assertValid(Plan)
    assertValid(Claim)
    assertValid(Response)
    assertValid(Manifest)
  }

  test("missing or blank provenance fields are rejected, with every error accumulated") {
    val bad =
      Work.copy(provenance = Work.provenance.copy(snapshot = " ", sourceRecordId = "", runId = ""))
    val errs = Validation.validate(bad).left.toOption.get
    assertEquals(
      errs.filter(_.code == MissingProvenanceField).map(_.path).toSet,
      Set("provenance.snapshot", "provenance.sourceRecordId", "provenance.runId")
    )
  }

  test("required policy version and content hash are enforced") {
    assert(
      codes(Edge.copy(provenance = Edge.provenance.copy(policyVersion = None)))
        .contains(MissingProvenanceField)
    )
    assert(
      codes(Work.copy(provenance = Work.provenance.copy(contentHash = None)))
        .contains(MissingProvenanceField)
    )
    assert(
      codes(Work.copy(provenance = Work.provenance.copy(contentHash = Some("md5:abc"))))
        .contains(MalformedHash)
    )
    assert(
      codes(Work.copy(provenance = Work.provenance.copy(policyVersion = Some(""))))
        .contains(MissingProvenanceField)
    )
  }

  test("a malformed provenance run ID is rejected") {
    assertEquals(
      codes(TopicRec.copy(provenance = TopicRec.provenance.copy(runId = "run-123"))),
      Set(MalformedId)
    )
    assertEquals(
      paths(TopicRec.copy(provenance = TopicRec.provenance.copy(runId = "run-123"))),
      Set("provenance.runId")
    )
  }

  test("confidence and score outside [0, 1], including NaN, are rejected") {
    assertEquals(codes(Decision.copy(confidence = 1.01)), Set(OutOfRange))
    assertEquals(codes(Decision.copy(confidence = -0.1)), Set(OutOfRange))
    assertEquals(codes(Decision.copy(confidence = Double.NaN)), Set(OutOfRange))
    assertEquals(codes(Authorship.copy(resolutionConfidence = 2.0)), Set(OutOfRange))
    assertEquals(codes(ChunkEvidence.copy(score = Double.NaN)), Set(OutOfRange))
    assertValid(Decision.copy(confidence = 0.0))
    assertValid(Decision.copy(confidence = 1.0))
  }

  test("unsupported schema versions are rejected") {
    val v2 = Work.copy(
      schemaVersion = "work-v2",
      provenance = Work.provenance.copy(schemaVersion = "work-v2")
    )
    assertEquals(codes(v2), Set(UnsupportedSchemaVersion))
    assertEquals(
      codes(Work.copy(provenance = Work.provenance.copy(schemaVersion = "work-v0"))),
      Set(SchemaVersionMismatch)
    )
  }

  test("malformed stable IDs are rejected") {
    assert(codes(Work.copy(workId = "work-1")).contains(MalformedId))
    assert(codes(Metrics.copy(researcherId = "orcid:0000-0002-1825-0098")).contains(MalformedId))
    assert(codes(Edge.copy(edgeId = "ce:short")).contains(MalformedId))
    assert(codes(Claim.copy(evidenceIds = Vector("ev-metric-17"))).contains(MalformedId))
  }

  test("an s2: work ID is rejected as malformed") {
    val s2 = "s2:" + "0123456789abcdef0123456789abcdef01234567"
    assert(codes(Work.copy(workId = s2)).contains(MalformedId))
  }

  test("derived IDs must match their formulas") {
    assertEquals(codes(Edge.copy(edgeId = "ce:" + "0" * 32)), Set(Inconsistent))
    assertEquals(codes(Work.copy(workId = s"dblp:$DblpKey")), Set(Inconsistent))
    assertEquals(codes(ChunkEvidence.copy(ordinal = 1)), Set(Inconsistent))
    assertEquals(codes(GraphEdgeRec.copy(sourceEvidenceIds = Vector("other"))), Set(Inconsistent))
  }

  test("an undirected pair not in canonical order is rejected") {
    val swapped = PairCandidate.copy(researcherA = OrcidResearcher, researcherB = OpenAlexAuthor)
    assertEquals(codes(swapped), Set(UnorderedPair))
    assertEquals(
      codes(GraphEdgeRec.copy(fromId = OrcidResearcher, toId = OpenAlexAuthor)),
      Set(UnorderedPair)
    )
    assert(
      codes(Edge.copy(researcherA = OrcidResearcher, researcherB = OpenAlexAuthor))
        .contains(UnorderedPair)
    )
  }

  test("a self-pair is rejected") {
    assertEquals(
      codes(PairCandidate.copy(researcherA = OrcidResearcher, researcherB = OrcidResearcher)),
      Set(SelfPair)
    )
  }

  test("a window whose start year exceeds its end year is rejected") {
    assertEquals(codes(YearWindow(2027, 2026)), Set(InvertedWindow))
    assertValid(YearWindow(2026, 2026))
    assert(codes(Metrics.copy(window = YearWindow(2027, 2026))).contains(InvertedWindow))
    assert(codes(Plan.copy(window = YearWindow(2027, 2026))).contains(InvertedWindow))
    assert(codes(Edge.copy(collaborationSpan = YearWindow(2024, 2019))).contains(InvertedWindow))
    assertEquals(codes(Edge.copy(collaborationSpan = YearWindow(2010, 2024))), Set(Inconsistent))
  }

  test("text-bearing records must hash their text") {
    assertEquals(codes(ChunkEvidence.copy(text = Some("tampered"))), Set(ContentHashMismatch))
    assertEquals(codes(Claim.copy(text = "tampered")), Set(ContentHashMismatch))
  }

  test("a researcher ID with a non-canonical or oversized version is rejected without throwing") {
    val hash = ScResearcherId.stripPrefix("sc:r:v1:")
    for bad <- Seq(
        s"sc:r:v01:$hash",
        s"sc:r:v0:$hash",
        s"sc:r:v99999999999:$hash",
        s"sc:r:v${"9" * 400}:$hash"
      )
    do
      val metrics = Validation.validate(Metrics.copy(researcherId = bad))
      assert(metrics.left.exists(_.exists(e => e.code == MalformedId && e.path == "researcherId")))
      val researcher = Validation.validate(Researcher.copy(researcherId = bad))
      assert(
        researcher.left.exists(_.exists(e => e.code == MalformedId && e.path == "researcherId")),
        researcher
      )
      assert(codes(Team.copy(researcherIds = Vector(OpenAlexAuthor, bad))).contains(MalformedId))
      assert(codes(PairCandidate.copy(researcherB = bad)).contains(MalformedId))
  }

  test("a CanonicalResearcher with sc:r:v01 is checked against the formula, not as external") {
    val bad  = ScResearcherId.replace("sc:r:v1:", "sc:r:v01:")
    val errs = Validation.validate(Researcher.copy(researcherId = bad)).left.toOption.get
    assert(errs.exists(_.code == MalformedId), errs)
    assert(!errs.exists(_.message.contains("externalIds")), errs)
  }

  test("a WorkRecord content hash must match the work-content/v1 formula") {
    assertValid(Work)
    val other = "sha256:" + "0" * 64
    assertEquals(
      codes(Work.copy(provenance = Work.provenance.copy(contentHash = Some(other)))),
      Set(ContentHashMismatch)
    )
    assertEquals(
      paths(Work.copy(provenance = Work.provenance.copy(contentHash = Some(other)))),
      Set("provenance.contentHash")
    )
    assertEquals(codes(Work.copy(title = "Tampered Title")), Set(ContentHashMismatch))
    val renamed = Work.authors(1).copy(rawName = "Bo Tampered")
    assertEquals(
      codes(Work.copy(authors = Vector(Work.authors(0), renamed))),
      Set(ContentHashMismatch)
    )
    val rehashed = Work.copy(title = "Tampered Title")
    val fixed    = rehashed.copy(provenance =
      rehashed.provenance.copy(contentHash = Some(WorkContentHash.compute(rehashed)))
    )
    assertValid(fixed)
  }

  test("an AnswerResponse must carry the SHA-256 of its summary") {
    assertValid(Response)
    assertEquals(Response.provenance.contentHash, Some(StableHash.contentHash(Response.summary)))
    assertEquals(
      codes(Response.copy(provenance = Response.provenance.copy(contentHash = None))),
      Set(MissingProvenanceField)
    )
    assertEquals(codes(Response.copy(summary = "A tampered summary.")), Set(ContentHashMismatch))
    assertEquals(
      codes(Response.copy(provenance = Response.provenance.copy(contentHash = Some(ClaimHash)))),
      Set(ContentHashMismatch)
    )
  }

  test("graph facts and semantic context stay separate in a bundle") {
    val mixed =
      Bundle.copy(graphFacts = Vector(ChunkEvidence), semanticContext = Vector(MetricEvidence))
    assertEquals(codes(mixed), Set(Inconsistent))
  }

  test("answers must cite listed evidence and existing claims") {
    assertEquals(codes(Response.copy(evidenceIds = Vector(ChunkEvidenceId))), Set(Inconsistent))
    val row = Response.researchers.head.copy(claimIds = Vector("claim-9"))
    assertEquals(codes(Response.copy(researchers = Vector(row))), Set(Inconsistent))
    assertEquals(codes(Claim.copy(evidenceIds = Vector.empty)), Set(Inconsistent))
  }

  test("a VERIFIED claim must cite at least one evidence ID") {
    val bare = Claim.copy(verificationStatus = VerificationStatus.Verified, evidenceIds = Vector())
    assertEquals(codes(bare), Set(Inconsistent))
    assertEquals(paths(bare), Set("evidenceIds"))
    assertValid(Claim.copy(verificationStatus = VerificationStatus.Verified, uncertainty = None))
  }

  test("a PARTIALLY_SUPPORTED, UNSUPPORTED, or CONFLICTING claim must state its uncertainty") {
    val qualified = Seq(
      VerificationStatus.PartiallySupported,
      VerificationStatus.Unsupported,
      VerificationStatus.Conflicting
    )
    assertEquals(
      qualified.toSet ++ Set(VerificationStatus.Verified),
      VerificationStatus.all.toSet
    )
    qualified.foreach { s =>
      val silent = Claim.copy(verificationStatus = s, uncertainty = None)
      assertEquals(codes(silent), Set(Inconsistent), s)
      assertEquals(paths(silent), Set("uncertainty"), s)
      assertEquals(codes(silent.copy(uncertainty = Some(" "))), Set(BlankField), s)
      assertValid(Claim.copy(verificationStatus = s))
      // Only VERIFIED must cite evidence: a qualified claim may cite none.
      assertValid(Claim.copy(verificationStatus = s, evidenceIds = Vector.empty))
    }
    val inResponse = Response.copy(claims =
      Vector(Claim.copy(verificationStatus = VerificationStatus.Conflicting, uncertainty = None))
    )
    assertEquals(paths(inResponse), Set("claims[0].uncertainty"))
  }

  test("v1 answer claims and responses are no longer supported") {
    val claimV1 = Claim.copy(
      schemaVersion = "answer-claim-v1",
      provenance = Claim.provenance.copy(schemaVersion = "answer-claim-v1")
    )
    assertEquals(codes(claimV1), Set(UnsupportedSchemaVersion))
    val responseV1 = Response.copy(
      schemaVersion = "answer-response-v1",
      provenance = Response.provenance.copy(schemaVersion = "answer-response-v1")
    )
    assertEquals(codes(responseV1), Set(UnsupportedSchemaVersion))
    assertEquals(RecordKind.AnswerClaim.current, "answer-claim-v2")
    assertEquals(RecordKind.AnswerResponse.current, "answer-response-v2")
  }

  test("match decisions need reason codes and a UTC timestamp") {
    assertEquals(codes(Decision.copy(reasonCodes = Vector.empty)), Set(Empty))
    assertEquals(codes(Decision.copy(decidedAt = "2026-11-01 12:00")), Set(MalformedTimestamp))
    assertEquals(
      codes(Decision.copy(features = Map("x" -> Double.PositiveInfinity))),
      Set(OutOfRange)
    )
  }

  test("publication teams must be sorted, distinct, and sized consistently") {
    assertEquals(codes(Team.copy(researcherIds = Team.researcherIds.reverse)), Set(UnorderedPair))
    assertEquals(codes(Team.copy(teamSize = 3)), Set(Inconsistent))
  }

  test("plan bounds are checked against configured maxima") {
    assertEquals(Validation.checkBounds(Plan.bounds, QueryBounds(100, 50, 6)), Vector.empty)
    val errs = Validation.checkBounds(QueryBounds(101, 0, 6), QueryBounds(100, 50, 6))
    assertEquals(errs.map(_.path).toSet, Set("bounds.graphLimit", "bounds.vectorLimit"))
  }
