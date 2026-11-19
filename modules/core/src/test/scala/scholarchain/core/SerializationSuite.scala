package scholarchain.core

import upickle.default.ReadWriter
import Fixtures.*

class SerializationSuite extends munit.FunSuite:

  private def roundTrip[A: ReadWriter](name: String, a: A)(using munit.Location): Unit =
    test(s"round-trip: $name") {
      assertEquals(Json.decode[A](Json.encode(a)), Right(a))
      assertEquals(Json.decode[A](Json.encodePretty(a)), Right(a))
    }

  roundTrip("WorkRecord", Work)
  roundTrip("AuthorMention", Work.authors.head)
  roundTrip("CanonicalResearcher", Researcher)
  roundTrip("AuthorshipRecord", Authorship)
  roundTrip("PublicationTeam", Team)
  roundTrip("CoauthorPairCandidate", PairCandidate)
  roundTrip("CoauthorEdge", Edge)
  roundTrip("ResearcherMetrics", Metrics)
  roundTrip("Venue", VenueRec)
  roundTrip("Institution", InstitutionRec)
  roundTrip("Topic", TopicRec)
  roundTrip("Provenance", Work.provenance)
  roundTrip("MatchDecision", Decision)
  roundTrip("GraphNode", Node)
  roundTrip("GraphEdge", GraphEdgeRec)
  roundTrip("EvidenceItem (text chunk)", ChunkEvidence)
  roundTrip("EvidenceItem (metric)", MetricEvidence)
  roundTrip("EvidenceBundle", Bundle)
  roundTrip("QueryPlan", Plan)
  roundTrip("AnswerClaim", Claim)
  roundTrip("AnswerResponse", Response)
  roundTrip("RunManifest", Manifest)
  roundTrip("YearWindow", Window)
  roundTrip("MentionTeam", Team3)
  roundTrip("AuthorPaperRecord", AuthorPaper)
  roundTrip("MentionPairCandidate", MentionPairRec)
  roundTrip("MatchCandidate", MatchCandidateRec)
  roundTrip("IdentifierLink", IdentifierLinkRec)
  roundTrip("RejectRecord", RejectRec)

  test("None is written as an explicit null and decodes back to None") {
    val js = ujson.read(Json.encode(Metrics))
    assertEquals(js("coreness"), ujson.Null)
    assertEquals(js("bridge")("value"), ujson.Num(0.812))
    assertEquals(Json.decode[ResearcherMetrics](Json.encode(Metrics)).map(_.coreness), Right(None))
  }

  test("a missing Option field fails decoding (fields are never omitted)") {
    val js = ujson.read(Json.encode(Metrics))
    js.obj.remove("coreness")
    val result = Json.decode[ResearcherMetrics](ujson.write(js))
    assert(result.left.exists(_.contains("coreness")), result)
  }

  test("a record without provenance fails decoding") {
    val js = ujson.read(Json.encode(Decision))
    js.obj.remove("provenance")
    val result = Json.decode[MatchDecision](ujson.write(js))
    assert(result.left.exists(_.contains("provenance")), result)
  }

  test("enums serialize as stable upper-case strings") {
    assertEquals(Json.encode(MatchOutcome.Accepted), "\"ACCEPTED\"")
    assertEquals(
      MatchOutcome.all.map(_.wire),
      Seq("ACCEPTED", "REJECTED", "UNRESOLVED", "CONFLICT")
    )
    assertEquals(Json.encode(SourceType.Crossref), "\"CROSSREF\"")
    assertEquals(Json.decode[EvidenceType]("\"TEXT_CHUNK\""), Right(EvidenceType.TextChunk))
    val allWire = SourceType.all.map(_.wire) ++ EvidenceType.all.map(_.wire) ++
      CollaborationMetric.all.map(_.wire) ++ QueryOperation.all.map(_.wire) ++
      VerificationStatus.all.map(_.wire) ++ NodeType.all.map(_.wire) ++ EdgeType.all.map(_.wire)
    allWire.foreach(w => assert(w.matches("^[A-Z][A-Z0-9_]*$"), w))
  }

  test("VerificationStatus has exactly the spec's four wire values") {
    assertEquals(
      VerificationStatus.all.map(_.wire),
      Seq("VERIFIED", "PARTIALLY_SUPPORTED", "UNSUPPORTED", "CONFLICTING")
    )
    assertEquals(
      Json.decode[VerificationStatus]("\"PARTIALLY_SUPPORTED\""),
      Right(VerificationStatus.PartiallySupported)
    )
    assertEquals(
      Json.decode[VerificationStatus]("\"CONFLICTING\""),
      Right(VerificationStatus.Conflicting)
    )
    for old <- Seq("UNCERTAIN", "REMOVED") do
      val result = Json.decode[VerificationStatus](s"\"$old\"")
      assert(result.left.exists(_.contains(s"unknown VerificationStatus value '$old'")), result)
      val inClaim = Json.encode(Claim).replace("\"VERIFIED\"", s"\"$old\"")
      assert(inClaim.contains(old), inClaim)
      assert(Json.decode[AnswerClaim](inClaim).left.exists(_.contains(old)))
  }

  test("a v1 answer claim or response fails decoding as an unsupported schema version") {
    val claimV1 = Json.encode(Claim).replace("answer-claim-v2", "answer-claim-v1")
    val claim   = Json.decode[AnswerClaim](claimV1)
    assert(claim.left.exists(_.contains("unsupported schemaVersion")), claim)
    val responseV1 = Json.encode(Response).replace("answer-response-v2", "answer-response-v1")
    val response   = Json.decode[AnswerResponse](responseV1)
    assert(response.left.exists(_.contains("unsupported schemaVersion")), response)
    val nestedV1 = Json.encode(Response).replace("answer-claim-v2", "answer-claim-v1")
    val nested   = Json.decode[AnswerResponse](nestedV1)
    assert(nested.left.exists(_.contains("answer-claim-v1")), nested)
  }

  test("an unknown enum string fails decoding with a clear error") {
    val result = Json.decode[MatchOutcome]("\"accepted\"")
    assert(result.left.exists(_.contains("unknown MatchOutcome value 'accepted'")), result)
    assert(result.left.exists(_.contains("ACCEPTED, REJECTED, UNRESOLVED, CONFLICT")), result)
    val inRecord = Json.encode(Decision).replace("\"ACCEPTED\"", "\"MAYBE\"")
    assert(Json.decode[MatchDecision](inRecord).left.exists(_.contains("MAYBE")))
  }

  test("Semantic Scholar is not a source type: SEMANTIC_SCHOLAR fails decoding") {
    val result = Json.decode[SourceType]("\"SEMANTIC_SCHOLAR\"")
    assert(result.left.exists(_.contains("unknown SourceType value 'SEMANTIC_SCHOLAR'")), result)
    assert(result.left.exists(_.contains("DBLP, OPENALEX, ORCID, CROSSREF, SCHOLARCHAIN")), result)
    assert(SourceType.fromWire("SEMANTIC_SCHOLAR").isLeft)
    val inRecord = Json.encode(Work).replace("\"DBLP\"", "\"SEMANTIC_SCHOLAR\"")
    assert(inRecord.contains("SEMANTIC_SCHOLAR"), inRecord)
    assert(Json.decode[WorkRecord](inRecord).left.exists(_.contains("SEMANTIC_SCHOLAR")))
  }

  test("required source types and collaboration metrics are present") {
    assertEquals(
      SourceType.all.map(_.wire).toSet,
      Set("DBLP", "OPENALEX", "ORCID", "CROSSREF", "SCHOLARCHAIN")
    )
    assertEquals(
      CollaborationMetric.all.map(_.wire).toSet,
      Set(
        "PUBLICATION_COUNT",
        "DISTINCT_COAUTHOR_COUNT",
        "TOTAL_COAUTHOR_OCCURRENCES",
        "AVERAGE_COAUTHORS_PER_PAPER",
        "MAXIMUM_COAUTHORS_ON_ONE_PAPER",
        "WEIGHTED_DEGREE",
        "COMPONENT",
        "COMMUNITY",
        "BRIDGE_SCORE",
        "CORENESS"
      )
    )
  }

  test("string maps are written in sorted key order regardless of insertion order") {
    val a = Decision.copy(features = Map("z" -> 1.0, "a" -> 0.5))
    val b = Decision.copy(features = Map("a" -> 0.5, "z" -> 1.0))
    assertEquals(Json.encode(a), Json.encode(b))
    assert(Json.encode(a).contains("\"features\":{\"a\":0.5,\"z\":1}"), Json.encode(a))
  }

  test("field names are camelCase") {
    val keys = ujson.read(Json.encode(Edge)).obj.keys.toSet
    assert(keys.contains("jointPublicationCount"))
    assert(keys.contains("representativeWorkIds"))
    assert(keys.contains("schemaVersion"))
  }

  test("no record exposes a reasoning or chain-of-thought field") {
    val json = Seq(Json.encode(Response), Json.encode(Bundle), Json.encode(Plan)).mkString
    assert(!json.toLowerCase.contains("reasoning"))
    assert(!json.toLowerCase.contains("thought"))
  }
