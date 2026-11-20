package scholarchain.core

import upickle.default.ReadWriter
import Fixtures.{
  OpenAlexAuthor,
  RunIdValue,
  ChunkHash,
  MetricHash,
  ClaimHash,
  SummaryHash,
  Manifest,
  Window,
  WorkIdValue
}
import ExportFixtures.*
import ValidationCode.*

/**
 * Phase 6 (work order 04): contract tests of the Spark export records, load manifests, and their
 * stable IDs. One failing case per validator rule, with exact error paths and codes.
 */
class ExportContractSuite extends munit.FunSuite:

  private def errs[A: Validator](a: A): Vector[ValidationError] =
    Validation.validate(a).left.toOption.getOrElse(Vector.empty)

  private def pathCodes[A: Validator](a: A): Set[(String, ValidationCode)] =
    errs(a).map(e => (e.path, e.code)).toSet

  private val ZeroHash = "0" * StableHash.IdHexLength

  /** A summary with its ID recomputed from its own fields. */
  private def resummarized(s: SemanticSummary): SemanticSummary =
    s.copy(summaryId =
      SemanticSummaryId.derive(s.summaryKind, s.subjectIds, s.window, s.templateVersion)
    )

  /** A summary whose text and both hashes are consistent. */
  private def withText(s: SemanticSummary, text: String): SemanticSummary =
    val h = StableHash.contentHash(text)
    s.copy(text = text, contentHash = h, provenance = s.provenance.copy(contentHash = Some(h)))

  /** A path result with its ID recomputed from its own fields. */
  private def restamped(r: PathResult): PathResult =
    r.copy(pathResultId =
      right(
        PathResultId.derive(
          r.sourceResearcherId,
          r.targetResearcherId,
          r.window,
          r.maxDepth,
          r.frontierCap,
          r.provenance.policyVersion.getOrElse("")
        )
      )
    )

  private def withEntry(m: LoadManifest, f: LoadManifestEntry => LoadManifestEntry): LoadManifest =
    m.copy(entries = m.entries.map(f))

  // ---- known answers ---------------------------------------------------------------------------

  test("known answer: component and community IDs are prefix + smallest member ID") {
    assertEquals(ComponentRec.componentId, "component:openalex:A123")
    assertEquals(CommunityA, "community:openalex:A123")
    assertEquals(CommunityC, s"community:$R3")
    assertEquals(CommunityId.anchor(CommunityA), Right(OpenAlexAuthor))
  }

  test("known answer: PathResultId of the frozen path-result example") {
    assertEquals(PathId, "pr:fa1f383dd6dd76339d8fe6e2d4204c26")
  }

  test("known answer: SemanticSummaryId of the frozen semantic-summary example") {
    assertEquals(SummaryRec.summaryId, "ss:4e603af09d12694210a797dc7bb7a0b9")
    assertEquals(
      ProfileHash,
      "sha256:3f9e5b0782e0f4c2c236cbd5dafcf9ab3a58100aabdaec2fc07266b8e2f8308b"
    )
  }

  test("known answer: RunManifestHash, TableContentHash, and LoadManifestId") {
    assertEquals(
      RunHash,
      "sha256:daa19f73c56d17c0a1667e748019d43301c50ddbb89cb1283d328fa7c75a4d56"
    )
    assertEquals(
      SummaryTableHash,
      "sha256:3d4ea89f145d908274ecb57615383aae68fdff0e126ccd96f4854ea66830b5e4"
    )
    assertEquals(
      TableContentHash.compute(Nil),
      "sha256:d69e0e2cda891f292e5e4dd1770940cf00c8f1b1cc303340fe5da978e8bfeedd"
    )
    assertEquals(VectorManifestRec.manifestId, "lm:01814fac8823ce7ee8ee5f4bacd09111")
  }

  test("known answer: the hop edge IDs are coauthor edge IDs of the fixture policy") {
    assertEquals(Edge12, "ce:5ae7d51fbdabc9658523005c59b91fc6")
    assertEquals(Edge23, "ce:b474f335fab9243b69e2dd7a18e38c79")
  }

  // ---- valid records and JSON ------------------------------------------------------------------

  test("every representative export record is valid") {
    assertEquals(Validation.validate(ComponentRec), Right(ComponentRec))
    assertEquals(Validation.validate(MembershipRec), Right(MembershipRec))
    assertEquals(Validation.validate(CommunityRec), Right(CommunityRec))
    assertEquals(Validation.validate(CrossEdgeRec), Right(CrossEdgeRec))
    assertEquals(Validation.validate(BridgeRec), Right(BridgeRec))
    assertEquals(Validation.validate(PathRec), Right(PathRec))
    assertEquals(Validation.validate(Hop1), Right(Hop1))
    assertEquals(Validation.validate(Hop2), Right(Hop2))
    assertEquals(Validation.validate(SummaryRec), Right(SummaryRec))
    assertEquals(Validation.validate(CanonicalWorkRec), Right(CanonicalWorkRec))
    Seq(VectorManifestRec, NeptuneManifestRec, DynamoManifestRec, S3ManifestRec).foreach(m =>
      assertEquals(Validation.validate(m), Right(m), m.target.wire)
    )
  }

  private def roundTrip[A: ReadWriter](a: A)(using munit.Location): Unit =
    assertEquals(Json.decode[A](Json.encode(a)), Right(a))
    assertEquals(Json.decode[A](Json.encodePretty(a)), Right(a))

  test("JSON round trip of every new record, compact and pretty") {
    roundTrip(ComponentRec)
    roundTrip(MembershipRec)
    roundTrip(CommunityRec)
    roundTrip(CrossEdgeRec)
    roundTrip(BridgeRec)
    roundTrip(
      BridgeRec.copy(participationCoefficient = None, weightedParticipationCoefficient = None)
    )
    roundTrip(PathRec)
    roundTrip(Hop2)
    roundTrip(SummaryRec)
    roundTrip(SummaryRec.copy(window = None))
    roundTrip(CanonicalWorkRec)
    roundTrip(VectorManifestRec)
    roundTrip(NeptuneManifestRec)
    roundTrip(DynamoManifestRec)
    roundTrip(S3ManifestRec)
  }

  test("wire: enums use their upper-case wire strings, and absent options are explicit nulls") {
    val path = ujson.read(Json.encode(PathRec.copy(status = PathStatus.FrontierCap)))
    assertEquals(path("status"), ujson.Str("FRONTIER_CAP"))
    val bridge = ujson.read(Json.encode(BridgeRec.copy(weightedParticipationCoefficient = None)))
    assertEquals(bridge("weightedParticipationCoefficient"), ujson.Null)
    assertEquals(bridge("participationCoefficient"), ujson.Num(0.5))
    val m     = ujson.read(Json.encode(VectorManifestRec))
    val entry = m("entries")(0)
    assertEquals(m("target"), ujson.Str("S3_VECTORS"))
    assertEquals(entry("format"), ujson.Str("JSONL"))
    assertEquals(entry("neptune"), ujson.Null)
    assertEquals(entry("s3Vectors")("summaryKind"), ujson.Str("RESEARCHER_PROFILE"))
    assertEquals(
      ujson.read(Json.encode(NeptuneManifestRec))("entries")(0)("format"),
      ujson.Str("CSV_NEPTUNE_OPENCYPHER")
    )
    assertEquals(
      PathStatus.all.map(_.wire),
      Seq(
        "FOUND",
        "DIFFERENT_COMPONENT",
        "NO_PATH_WITHIN_BOUND",
        "FRONTIER_CAP",
        "ENDPOINT_NOT_IN_WINDOW"
      )
    )
    assertEquals(
      SummaryKind.all.map(_.wire),
      Seq(
        "RESEARCHER_PROFILE",
        "COMMUNITY",
        "COLLABORATION_PATH",
        "WORK",
        "TOPIC"
      )
    )
    assertEquals(LoadTarget.all.map(_.wire), Seq("NEPTUNE", "DYNAMODB", "S3_VECTORS", "S3"))
    assertEquals(FileFormat.all.map(_.wire), Seq("PARQUET", "CSV_NEPTUNE_OPENCYPHER", "JSONL"))
  }

  // ---- strict decoding -------------------------------------------------------------------------

  private def rejectsExtraKey[A: ReadWriter](a: A, edit: ujson.Value => Unit, key: String)(using
      munit.Location
  ): Unit =
    val js = ujson.read(Json.encode(a))
    edit(js)
    val result = Json.decode[A](ujson.write(js))
    assert(result.left.exists(_.contains(key)), result)

  test("strict decoding: an unknown top-level key is rejected for every new record") {
    def top[A: ReadWriter](a: A)(using munit.Location): Unit =
      rejectsExtraKey(a, js => js("reasoning") = ujson.Str("injected"), "reasoning")
    top(ComponentRec)
    top(MembershipRec)
    top(CommunityRec)
    top(CrossEdgeRec)
    top(BridgeRec)
    top(PathRec)
    top(Hop1)
    top(SummaryRec)
    top(CanonicalWorkRec)
    top(VectorManifestRec)
  }

  test("strict decoding: an unknown key in a nested record is rejected") {
    rejectsExtraKey(VectorManifestRec, js => js("entries")(0)("bucket") = ujson.Str("b"), "bucket")
    rejectsExtraKey(
      VectorManifestRec,
      js => js("entries")(0)("s3Vectors")("indexArn") = ujson.Str("arn"),
      "indexArn"
    )
    rejectsExtraKey(VectorManifestRec, js => js("windows")(0)("label") = ujson.Str("x"), "label")
    rejectsExtraKey(
      NeptuneManifestRec,
      js => js("entries")(0)("neptune")("endpoint") = ujson.Str("e"),
      "endpoint"
    )
    rejectsExtraKey(
      DynamoManifestRec,
      js => js("entries")(0)("dynamoDb")("tableArn") = ujson.Str("arn"),
      "tableArn"
    )
    rejectsExtraKey(
      CanonicalWorkRec,
      js => js("sourceRecords")(0)("sourceUrl") = ujson.Num(1),
      "sourceUrl"
    )
    rejectsExtraKey(PathRec, js => js("window")("windowLabel") = ujson.Str("w"), "windowLabel")
    rejectsExtraKey(SummaryRec, js => js("provenance")("reasoning") = ujson.Str("r"), "reasoning")
  }

  test("strict decoding: unknown enum values and missing optional fields are rejected") {
    def rejects[A: ReadWriter](a: A, edit: ujson.Value => Unit, text: String)(using
        munit.Location
    ): Unit =
      val js = ujson.read(Json.encode(a))
      edit(js)
      val result = Json.decode[A](ujson.write(js))
      assert(result.left.exists(_.contains(text)), result)
    rejects(
      PathRec,
      js => js("status") = ujson.Str("NO_PATH"),
      "unknown PathStatus value 'NO_PATH'"
    )
    rejects(SummaryRec, js => js("summaryKind") = ujson.Str("PROFILE"), "unknown SummaryKind")
    rejects(VectorManifestRec, js => js("target") = ujson.Str("OPENSEARCH"), "unknown LoadTarget")
    rejects(
      VectorManifestRec,
      js => js("entries")(0)("format") = ujson.Str("CSV"),
      "unknown FileFormat"
    )
    rejects(
      NeptuneManifestRec,
      js => js("entries")(0)("neptune")("role") = ujson.Str("VERTEX"),
      "unknown GraphElementRole"
    )
    rejects(PathRec, js => js.obj.remove("searchDepth"), "searchDepth")
    rejects(SummaryRec, js => js.obj.remove("window"), "window")
    rejects(BridgeRec, js => js.obj.remove("weightedParticipationCoefficient"), "weighted")
  }

  test("an unsupported schema version is rejected on decode and by the validator") {
    val js = ujson.read(Json.encode(CommunityRec))
    js("schemaVersion") = ujson.Str("community-v2")
    val decoded = Json.decode[CommunityRecord](ujson.write(js))
    assert(decoded.left.exists(_.contains("unsupported schemaVersion")), decoded)
    val bad = CommunityRec.copy(
      schemaVersion = "community-v2",
      provenance = CommunityRec.provenance.copy(schemaVersion = "community-v2")
    )
    assertEquals(pathCodes(bad), Set(("schemaVersion", UnsupportedSchemaVersion)))
  }

  // ---- semantic summary ------------------------------------------------------------------------

  test("summary: a text that does not match its content hash is rejected") {
    val bad =
      SummaryRec.copy(text = "Ada Example has 3 distinct coauthors in the 2015 to 2026 window.")
    assertEquals(pathCodes(bad), Set(("contentHash", ContentHashMismatch)))
  }

  test("summary: provenance.contentHash must equal contentHash, and hashes must be well formed") {
    val other =
      SummaryRec.copy(provenance = SummaryRec.provenance.copy(contentHash = Some(ChunkHash)))
    assertEquals(pathCodes(other), Set(("provenance.contentHash", Inconsistent)))
    val malformed = SummaryRec.copy(contentHash = "sha256:XYZ")
    assertEquals(
      pathCodes(malformed),
      Set(
        ("contentHash", ContentHashMismatch),
        ("contentHash", MalformedHash),
        ("provenance.contentHash", Inconsistent)
      )
    )
    val missing = SummaryRec.copy(provenance = SummaryRec.provenance.copy(contentHash = None))
    assertEquals(pathCodes(missing), Set(("provenance.contentHash", MissingProvenanceField)))
  }

  test("summary: evidence IDs are required, distinct, and free of white space") {
    assertEquals(
      pathCodes(SummaryRec.copy(evidenceIds = Vector.empty)),
      Set(("evidenceIds", Empty))
    )
    assertEquals(
      pathCodes(SummaryRec.copy(evidenceIds = Vector(Edge12, Edge12))),
      Set(("evidenceIds", Duplicate))
    )
    assertEquals(
      pathCodes(SummaryRec.copy(evidenceIds = Vector("metric row"))),
      Set(("evidenceIds[0]", MalformedValue))
    )
    assertEquals(
      pathCodes(SummaryRec.copy(evidenceIds = Vector(" "))),
      Set(("evidenceIds[0]", BlankField))
    )
  }

  test("summary: the text is bounded by MaxTextCodePoints, counted in code points") {
    assertEquals(SemanticSummary.MaxTextCodePoints, 4096)
    val atLimit = withText(SummaryRec, "x" * 4096)
    assertEquals(Validation.validate(atLimit), Right(atLimit))
    // 4096 surrogate pairs are 8192 UTF-16 units but 4096 code points.
    val emoji = withText(SummaryRec, "😀" * 4096)
    assertEquals(Validation.validate(emoji), Right(emoji))
    val over = withText(SummaryRec, "x" * 4097)
    assertEquals(pathCodes(over), Set(("text", OutOfRange)))
    assertEquals(pathCodes(withText(SummaryRec, "  ")), Set(("text", BlankField)))
  }

  test("summary: checkText applies a tighter configured cap, never a looser one") {
    assertEquals(SemanticSummary.checkText(SummaryRec, 1000), Vector.empty)
    assertEquals(SemanticSummary.checkText(SummaryRec, 10).map(_.code), Vector(OutOfRange))
    val over = withText(SummaryRec, "x" * 4097)
    assertEquals(SemanticSummary.checkText(over, 100000).map(_.code), Vector(OutOfRange))
  }

  test("summary: subject IDs follow the summary kind") {
    val two = resummarized(SummaryRec.copy(subjectIds = Vector(R1, R2)))
    assertEquals(pathCodes(two), Set(("subjectIds", Inconsistent)))
    val community = resummarized(SummaryRec.copy(summaryKind = SummaryKind.Community))
    assertEquals(pathCodes(community), Set(("subjectIds[0]", MalformedId)))
    val communityOk = resummarized(
      SummaryRec.copy(summaryKind = SummaryKind.Community, subjectIds = Vector(CommunityA))
    )
    assertEquals(Validation.validate(communityOk), Right(communityOk))
    val path = resummarized(
      SummaryRec.copy(summaryKind = SummaryKind.CollaborationPath, subjectIds = Vector(R1, R3))
    )
    assertEquals(Validation.validate(path), Right(path))
    val selfPath = resummarized(path.copy(subjectIds = Vector(R1, R1)))
    assertEquals(pathCodes(selfPath), Set(("subjectIds", SelfPair)))
    val work = resummarized(
      SummaryRec.copy(summaryKind = SummaryKind.Work, subjectIds = Vector("isbn:1"), window = None)
    )
    assertEquals(pathCodes(work), Set(("subjectIds[0]", MalformedId)))
  }

  test("summary: per-window kinds need a window; WORK and TOPIC may omit it") {
    val noWindow = resummarized(SummaryRec.copy(window = None))
    assertEquals(pathCodes(noWindow), Set(("window", Inconsistent)))
    val work = resummarized(
      SummaryRec.copy(
        summaryKind = SummaryKind.Work,
        subjectIds = Vector(WorkIdValue),
        window = None
      )
    )
    assertEquals(Validation.validate(work), Right(work))
    val topic = resummarized(
      SummaryRec.copy(summaryKind = SummaryKind.Topic, subjectIds = Vector("openalex:T123"))
    )
    assertEquals(Validation.validate(topic), Right(topic))
    val inverted = resummarized(SummaryRec.copy(window = Some(YearWindow(2026, 2015))))
    assertEquals(pathCodes(inverted), Set(("window", InvertedWindow)))
  }

  test("summary: the template version is a version token, and the ID follows its formula") {
    val bad = resummarized(SummaryRec.copy(templateVersion = "profile"))
    assertEquals(pathCodes(bad), Set(("templateVersion", MalformedValue)))
    assertEquals(
      pathCodes(SummaryRec.copy(summaryId = "ss:" + ZeroHash)),
      Set(("summaryId", Inconsistent))
    )
    assertEquals(
      pathCodes(SummaryRec.copy(summaryId = "ev:" + SummaryRec.summaryId.drop(3))),
      Set(("summaryId", MalformedId), ("summaryId", Inconsistent))
    )
  }

  // ---- graph analytics records -----------------------------------------------------------------

  test("component: ID format, positive size, and required policy version") {
    assertEquals(
      pathCodes(ComponentRec.copy(componentSize = 0)),
      Set(("componentSize", OutOfRange))
    )
    Seq("cc-1", "component:", "component:bob", "community:openalex:A123").foreach { c =>
      assertEquals(
        pathCodes(ComponentRec.copy(componentId = c)),
        Set(("componentId", MalformedId)),
        c
      )
    }
    val noPolicy =
      ComponentRec.copy(provenance = ComponentRec.provenance.copy(policyVersion = None))
    assertEquals(pathCodes(noPolicy), Set(("provenance.policyVersion", MissingProvenanceField)))
  }

  test("membership: the community anchor is the smallest member, and singletons name themselves") {
    val later = MembershipRec.copy(communityId = CommunityC)
    assertEquals(pathCodes(later), Set(("communityId", Inconsistent)))
    val foreignSingleton = MembershipRec.copy(communitySize = 1)
    assertEquals(pathCodes(foreignSingleton), Set(("communityId", Inconsistent)))
    val singleton = MembershipRec.copy(communitySize = 1, communityId = s"community:$R2")
    assertEquals(Validation.validate(singleton), Right(singleton))
    assertEquals(
      pathCodes(MembershipRec.copy(communitySize = -1)),
      Set(("communitySize", OutOfRange))
    )
  }

  test("community: negative counts are rejected") {
    assertEquals(
      pathCodes(CommunityRec.copy(internalEdges = -1)),
      Set(("internalEdges", OutOfRange), ("internalWeight", Inconsistent))
    )
    assertEquals(
      pathCodes(CommunityRec.copy(degreeSum = -1)),
      Set(("degreeSum", OutOfRange), ("degreeSum", Inconsistent))
    )
    assertEquals(
      pathCodes(CommunityRec.copy(internalWeight = -1.0)),
      Set(("internalWeight", OutOfRange))
    )
    assertEquals(
      pathCodes(CommunityRec.copy(weightedDegreeSum = Double.NaN)),
      Set(("weightedDegreeSum", OutOfRange))
    )
    assertEquals(
      pathCodes(CommunityRec.copy(communitySize = 0)),
      Set(("communitySize", OutOfRange))
    )
  }

  test("community: edge counts must fit the size and the degree sum") {
    assertEquals(
      pathCodes(CommunityRec.copy(internalEdges = 2)),
      Set(("internalEdges", Inconsistent), ("degreeSum", Inconsistent))
    )
    val noEdges = CommunityRec.copy(internalEdges = 0, internalWeight = 0.0)
    assertEquals(Validation.validate(noEdges), Right(noEdges))
    assertEquals(
      pathCodes(CommunityRec.copy(internalEdges = 0)),
      Set(("internalWeight", Inconsistent))
    )
  }

  test("community: method, parameters, iterations, and convergence are recorded") {
    val notConverged = CommunityRec.copy(iterations = 30, converged = false)
    assertEquals(Validation.validate(notConverged), Right(notConverged))
    assertEquals(pathCodes(CommunityRec.copy(iterations = 0)), Set(("iterations", OutOfRange)))
    assertEquals(pathCodes(CommunityRec.copy(algorithm = " ")), Set(("algorithm", BlankField)))
    assertEquals(
      pathCodes(CommunityRec.copy(algorithmParameters = Map("maxIterations" -> ""))),
      Set(("algorithmParameters.maxIterations", BlankField))
    )
  }

  test("cross-community edge: the pair must be canonically ordered") {
    val swapped = CrossEdgeRec.copy(
      researcherA = R3,
      researcherB = R2,
      communityA = CommunityC,
      communityB = CommunityA
    )
    assertEquals(pathCodes(swapped), Set(("researcherA", UnorderedPair)))
    val self = CrossEdgeRec.copy(researcherB = R2)
    assertEquals(pathCodes(self), Set(("researcherB", SelfPair), ("edgeId", Inconsistent)))
  }

  test("cross-community edge: different communities and the window's coauthor edge ID") {
    assertEquals(
      pathCodes(CrossEdgeRec.copy(communityB = CommunityA)),
      Set(("communityB", Inconsistent))
    )
    val otherPolicy =
      CrossEdgeRec.copy(provenance = CrossEdgeRec.provenance.copy(policyVersion = Some("graph-v9")))
    assertEquals(pathCodes(otherPolicy), Set(("edgeId", Inconsistent)))
    val otherWindow = CrossEdgeRec.copy(window = YearWindow(2010, 2014))
    assertEquals(pathCodes(otherWindow), Set(("edgeId", Inconsistent)))
    assertEquals(pathCodes(CrossEdgeRec.copy(weight = -2.0)), Set(("weight", OutOfRange)))
  }

  test("bridge: negative counts and weights are rejected") {
    assertEquals(
      pathCodes(BridgeRec.copy(distinctNeighbourCommunities = -1)),
      Set(("distinctNeighbourCommunities", OutOfRange))
    )
    assertEquals(
      pathCodes(BridgeRec.copy(crossCommunityWeight = -1.0)),
      Set(("crossCommunityWeight", OutOfRange))
    )
    assertEquals(
      pathCodes(BridgeRec.copy(crossCommunityDegree = 3)),
      Set(("crossCommunityDegree", Inconsistent))
    )
    assertEquals(
      pathCodes(BridgeRec.copy(distinctNeighbourCommunities = 2)),
      Set(("distinctNeighbourCommunities", Inconsistent))
    )
    assertEquals(
      pathCodes(BridgeRec.copy(distinctNeighbourCommunities = 0)),
      Set(("distinctNeighbourCommunities", Inconsistent))
    )
  }

  test("bridge: each participation coefficient is present exactly when its degree is positive") {
    val isolated = BridgeRec.copy(
      degree = 0,
      weightedDegree = 0.0,
      crossCommunityDegree = 0,
      crossCommunityWeight = 0.0,
      distinctNeighbourCommunities = 0,
      participationCoefficient = None,
      weightedParticipationCoefficient = None
    )
    assertEquals(Validation.validate(isolated), Right(isolated))
    assertEquals(
      pathCodes(isolated.copy(participationCoefficient = Some(0.0))),
      Set(("participationCoefficient", Inconsistent))
    )
    assertEquals(
      pathCodes(isolated.copy(weightedParticipationCoefficient = Some(0.0))),
      Set(("weightedParticipationCoefficient", Inconsistent))
    )
    assertEquals(
      pathCodes(BridgeRec.copy(participationCoefficient = None)),
      Set(("participationCoefficient", Inconsistent))
    )
    assertEquals(
      pathCodes(BridgeRec.copy(weightedParticipationCoefficient = None)),
      Set(("weightedParticipationCoefficient", Inconsistent))
    )
    assertEquals(
      pathCodes(isolated.copy(weightedDegree = 1.0, weightedParticipationCoefficient = Some(0.0))),
      Set(("weightedDegree", Inconsistent))
    )
  }

  test("bridge: coefficients lie in [0, 1] and are 0 without cross-community edges") {
    assertEquals(
      pathCodes(BridgeRec.copy(participationCoefficient = Some(1.2))),
      Set(("participationCoefficient", OutOfRange))
    )
    assertEquals(
      pathCodes(BridgeRec.copy(weightedParticipationCoefficient = Some(Double.NaN))),
      Set(("weightedParticipationCoefficient", OutOfRange))
    )
    val inside = BridgeRec.copy(
      crossCommunityDegree = 0,
      crossCommunityWeight = 0.0,
      distinctNeighbourCommunities = 0,
      participationCoefficient = Some(0.0),
      weightedParticipationCoefficient = Some(0.0)
    )
    assertEquals(Validation.validate(inside), Right(inside))
    assertEquals(
      pathCodes(inside.copy(participationCoefficient = Some(0.5))),
      Set(("participationCoefficient", Inconsistent))
    )
  }

  // ---- paths -----------------------------------------------------------------------------------

  test("path: the path length must match the researcher and hop lists") {
    assertEquals(
      pathCodes(PathRec.copy(pathLength = Some(3))),
      Set(("researcherIds", Inconsistent), ("hopEdgeIds", Inconsistent))
    )
    assertEquals(
      pathCodes(PathRec.copy(hopEdgeIds = Vector(Edge12))),
      Set(("hopEdgeIds", Inconsistent))
    )
    assertEquals(
      pathCodes(PathRec.copy(researcherIds = Vector(R3, R2, R1))),
      Set(("researcherIds", Inconsistent))
    )
    assertEquals(
      pathCodes(PathRec.copy(researcherIds = Vector(R1, R1, R3))),
      Set(("researcherIds", Duplicate))
    )
    assertEquals(pathCodes(PathRec.copy(pathLength = None)), Set(("pathLength", Inconsistent)))
    assertEquals(
      pathCodes(PathRec.copy(hopEdgeIds = Vector(Edge12, "ge:" + ZeroHash))),
      Set(("hopEdgeIds[1]", MalformedId))
    )
  }

  test("path: lengths and depths lie within the recorded bounds") {
    val tight = restamped(PathRec.copy(maxDepth = 1))
    assertEquals(pathCodes(tight), Set(("pathLength", OutOfRange), ("searchDepth", OutOfRange)))
    val zero = restamped(PathRec.copy(maxDepth = 0))
    assertEquals(
      pathCodes(zero),
      Set(("maxDepth", OutOfRange), ("pathLength", OutOfRange), ("searchDepth", OutOfRange))
    )
    assertEquals(
      pathCodes(restamped(PathRec.copy(frontierCap = 0))),
      Set(("frontierCap", OutOfRange))
    )
    assertEquals(
      pathCodes(PathRec.copy(searchDepth = Some(-1))),
      Set(("searchDepth", OutOfRange))
    )
  }

  test("path: results without a path list nothing, and every non-FOUND status is accepted") {
    val empty = PathRec.copy(
      pathLength = None,
      researcherIds = Vector.empty,
      hopEdgeIds = Vector.empty,
      searchDepth = None
    )
    PathStatus.all.filterNot(_ == PathStatus.Found).foreach { s =>
      val r = empty.copy(status = s)
      assertEquals(Validation.validate(r), Right(r), s.wire)
    }
    assertEquals(
      pathCodes(PathRec.copy(status = PathStatus.DifferentComponent)),
      Set(("pathLength", Inconsistent), ("researcherIds", Inconsistent))
    )
  }

  test("path: a self-pair is exactly the FOUND path of length 0") {
    val self = restamped(
      PathRec.copy(
        targetResearcherId = R1,
        pathLength = Some(0),
        researcherIds = Vector(R1),
        hopEdgeIds = Vector.empty,
        searchDepth = None
      )
    )
    assertEquals(Validation.validate(self), Right(self))
    val notFound = self.copy(
      status = PathStatus.NoPathWithinBound,
      pathLength = None,
      researcherIds = Vector.empty
    )
    assertEquals(pathCodes(notFound), Set(("targetResearcherId", SelfPair)))
    val zeroOther =
      PathRec.copy(pathLength = Some(0), researcherIds = Vector(R1), hopEdgeIds = Vector.empty)
    assertEquals(
      pathCodes(zeroOther),
      Set(("pathLength", Inconsistent), ("researcherIds", Inconsistent))
    )
  }

  test("path: the result ID follows its formula") {
    assertEquals(
      pathCodes(PathRec.copy(pathResultId = "pr:" + ZeroHash)),
      Set(("pathResultId", Inconsistent))
    )
    assertEquals(
      pathCodes(PathRec.copy(window = YearWindow(2000, 2009))),
      Set(("pathResultId", Inconsistent))
    )
    assertEquals(
      pathCodes(PathRec.copy(sourceResearcherId = "bob")),
      Set(
        ("sourceResearcherId", MalformedId),
        ("pathResultId", Inconsistent),
        ("researcherIds", Inconsistent)
      )
    )
  }

  test("path hop: index, counts, supporting works, and the hop's coauthor edge ID") {
    assertEquals(pathCodes(Hop1.copy(hopIndex = 0)), Set(("hopIndex", OutOfRange)))
    assertEquals(
      pathCodes(Hop1.copy(jointPublicationCount = 1)),
      Set(("supportingWorkIds", Inconsistent))
    )
    assertEquals(
      pathCodes(Hop1.copy(jointPublicationCount = 0)),
      Set(("jointPublicationCount", OutOfRange), ("supportingWorkIds", Inconsistent))
    )
    assertEquals(
      pathCodes(Hop1.copy(supportingWorkIds = Vector.empty)),
      Set(("supportingWorkIds", Empty))
    )
    assertEquals(pathCodes(Hop1.copy(edgeId = Edge23)), Set(("edgeId", Inconsistent)))
    assertEquals(pathCodes(Hop1.copy(toResearcherId = R1)), Set(("toResearcherId", SelfPair)))
    assertEquals(pathCodes(Hop1.copy(pairWorkPointer = "")), Set(("pairWorkPointer", BlankField)))
    // The hop direction follows the path; the edge ID is that of the unordered pair.
    val reversed = Hop1.copy(fromResearcherId = R2, toResearcherId = R1)
    assertEquals(Validation.validate(reversed), Right(reversed))
  }

  test("path evidence: a FOUND result has exactly its hops 1..n, in any listing order") {
    assertEquals(PathEvidence.errors(PathRec, Seq(Hop2, Hop1)), Vector.empty)
    assertEquals(
      PathEvidence.errors(PathRec, Seq(Hop1)).map(e => (e.path, e.code)),
      Vector(("hops", Inconsistent))
    )
    assertEquals(
      PathEvidence.errors(PathRec, Seq(Hop1, Hop2, Hop2.copy(hopIndex = 3))).map(_.path),
      Vector("hops")
    )
    val notFound = PathRec.copy(
      status = PathStatus.FrontierCap,
      pathLength = None,
      researcherIds = Vector.empty,
      hopEdgeIds = Vector.empty
    )
    assertEquals(PathEvidence.errors(notFound, Seq.empty), Vector.empty)
    assertEquals(
      PathEvidence.errors(notFound, Seq(Hop1)).map(e => (e.path, e.code)),
      Vector(("hops", Inconsistent))
    )
  }

  test("path evidence: hops must follow the result's researchers, edges, ID, and window") {
    assertEquals(
      PathEvidence
        .errors(PathRec, Seq(Hop1.copy(edgeId = Edge23), Hop2))
        .map(e => (e.path, e.code)),
      Vector(("hops[0].edgeId", Inconsistent))
    )
    assertEquals(
      PathEvidence.errors(PathRec, Seq(Hop1, Hop2.copy(fromResearcherId = R1))).map(_.path),
      Vector("hops[1]")
    )
    assertEquals(
      PathEvidence
        .errors(PathRec, Seq(Hop1, Hop2.copy(pathResultId = "pr:" + ZeroHash)))
        .map(_.path),
      Vector("hops[1].pathResultId")
    )
    assertEquals(
      PathEvidence
        .errors(PathRec, Seq(Hop1.copy(window = YearWindow(2000, 2009)), Hop2))
        .map(_.path),
      Vector("hops[0].window")
    )
  }

  // ---- canonical work --------------------------------------------------------------------------

  test("canonical work: the ID is the preferred member, and members are sorted and distinct") {
    assertEquals(
      pathCodes(CanonicalWorkRec.copy(workId = "openalex:W123")),
      Set(("workId", Inconsistent))
    )
    assertEquals(
      pathCodes(CanonicalWorkRec.copy(memberWorkIds = Vector("openalex:W123", WorkIdValue))),
      Set(("memberWorkIds", Duplicate))
    )
    assertEquals(
      pathCodes(CanonicalWorkRec.copy(memberWorkIds = Vector.empty)),
      Set(("memberWorkIds", Empty), ("doi", Inconsistent))
    )
    assertEquals(
      CanonicalWork.preferred(Seq("openalex:W1", "arxiv:2101.00001", "dblp:a/b")),
      Some("arxiv:2101.00001")
    )
    assertEquals(CanonicalWork.preferred(Seq("openalex:W1", "dblp:a/b")), Some("dblp:a/b"))
  }

  test("canonical work: DOI, title hash, and source records") {
    assertEquals(
      pathCodes(CanonicalWorkRec.copy(doi = Some("10.1234/other"))),
      Set(("doi", Inconsistent))
    )
    assertEquals(
      pathCodes(CanonicalWorkRec.copy(title = "Another Title")),
      Set(("provenance.contentHash", ContentHashMismatch))
    )
    assertEquals(
      pathCodes(CanonicalWorkRec.copy(sourceRecordCount = 3)),
      Set(("sourceRecordCount", Inconsistent))
    )
    assertEquals(
      pathCodes(CanonicalWorkRec.copy(sourceRecords = CanonicalWorkRec.sourceRecords.reverse)),
      Set(("sourceRecords", Duplicate))
    )
    assertEquals(
      pathCodes(
        CanonicalWorkRec.copy(provenance =
          CanonicalWorkRec.provenance.copy(sourceRecordId = "conf/x/Y")
        )
      ),
      Set(("provenance.sourceRecordId", Inconsistent))
    )
    assertEquals(
      pathCodes(
        CanonicalWorkRec.copy(provenance = CanonicalWorkRec.provenance.copy(contentHash = None))
      ),
      Set(("provenance.contentHash", MissingProvenanceField))
    )
  }

  // ---- load manifests --------------------------------------------------------------------------

  test("manifest: paths are relative and hold no physical location") {
    Seq(
      "s3://example-bucket/summaries/",
      "arn:aws:s3:::example-bucket/x",
      "/summaries/",
      "../summaries/",
      "summaries/../x",
      "./summaries",
      "summaries//x",
      "summaries/a b",
      "summaries\\x",
      "/"
    ).foreach { p =>
      val bad = withEntry(VectorManifestRec, _.copy(path = p))
      assertEquals(pathCodes(bad), Set(("entries[0].path", MalformedValue)), p)
    }
    assertEquals(
      pathCodes(withEntry(VectorManifestRec, _.copy(path = ""))),
      Set(("entries[0].path", BlankField))
    )
    val file = withEntry(VectorManifestRec, _.copy(path = "summaries/part-00000.jsonl"))
    assertEquals(Validation.validate(file), Right(file))
  }

  test("manifest: the Neptune CSV format is used by, and only by, NEPTUNE manifests") {
    assertEquals(
      pathCodes(withEntry(VectorManifestRec, _.copy(format = FileFormat.CsvNeptuneOpenCypher))),
      Set(("entries[0].format", Inconsistent))
    )
    assertEquals(
      pathCodes(withEntry(NeptuneManifestRec, _.copy(format = FileFormat.Parquet))),
      Set(("entries[0].format", Inconsistent))
    )
  }

  test("manifest: each target's load details are present exactly in that target's manifests") {
    assertEquals(
      pathCodes(withEntry(VectorManifestRec, _.copy(s3Vectors = None))),
      Set(("entries[0].s3Vectors", Inconsistent))
    )
    assertEquals(
      pathCodes(withEntry(DynamoManifestRec, _.copy(neptune = NeptuneEntry.neptune))),
      Set(("entries[0].neptune", Inconsistent))
    )
    assertEquals(
      pathCodes(withEntry(S3ManifestRec, _.copy(dynamoDb = DynamoEntry.dynamoDb))),
      Set(("entries[0].dynamoDb", Inconsistent))
    )
    assertEquals(
      pathCodes(withEntry(NeptuneManifestRec, _.copy(neptune = None))),
      Set(("entries[0].neptune", Inconsistent))
    )
  }

  test("manifest: record kind and schema version agree with a core record kind") {
    assertEquals(
      pathCodes(withEntry(DynamoManifestRec, _.copy(recordKind = "work"))),
      Set(("entries[0].recordKind", Inconsistent))
    )
    assertEquals(
      pathCodes(
        withEntry(DynamoManifestRec, _.copy(recordSchemaVersion = "researcher-metrics-v9"))
      ),
      Set(("entries[0].recordSchemaVersion", UnsupportedSchemaVersion))
    )
    assertEquals(
      pathCodes(
        withEntry(
          VectorManifestRec,
          _.copy(recordKind = "researcher-metrics", recordSchemaVersion = "researcher-metrics-v1")
        )
      ),
      Set(("entries[0].recordKind", Inconsistent))
    )
  }

  test("manifest: target load details are well formed") {
    assertEquals(
      pathCodes(
        withEntry(
          NeptuneManifestRec,
          _.copy(neptune = Some(NeptuneLoadSpec(GraphElementRole.Edge, "coauthored with")))
        )
      ),
      Set(("entries[0].neptune.label", MalformedValue))
    )
    assertEquals(
      pathCodes(
        withEntry(
          DynamoManifestRec,
          _.copy(dynamoDb =
            Some(DynamoDbLoadSpec("arn:aws:dynamodb:us-east-2:0:table/x", "researcherId", None))
          )
        )
      ),
      Set(("entries[0].dynamoDb.logicalTable", MalformedValue))
    )
    assertEquals(
      pathCodes(
        withEntry(
          DynamoManifestRec,
          _.copy(dynamoDb =
            Some(DynamoDbLoadSpec("researcher-metrics", "researcherId", Some("researcherId")))
          )
        )
      ),
      Set(("entries[0].dynamoDb.sortKey", Inconsistent))
    )
    val textInMetadata = withEntry(
      VectorManifestRec,
      e =>
        e.copy(s3Vectors =
          e.s3Vectors.map(v => v.copy(metadataFields = v.metadataFields :+ "text"))
        )
    )
    assertEquals(pathCodes(textInMetadata), Set(("entries[0].s3Vectors.fields", Duplicate)))
  }

  test("manifest: table names, partition columns, counts, and table hashes") {
    assertEquals(
      pathCodes(withEntry(VectorManifestRec, _.copy(tableName = "Summaries"))),
      Set(("entries[0].tableName", MalformedValue))
    )
    assertEquals(
      pathCodes(
        withEntry(VectorManifestRec, _.copy(partitionColumns = Vector("windowName", "windowName")))
      ),
      Set(("entries[0].partitionColumns", Duplicate))
    )
    assertEquals(
      pathCodes(withEntry(VectorManifestRec, _.copy(rowCount = -1))),
      Set(("entries[0].rowCount", OutOfRange))
    )
    assertEquals(
      pathCodes(withEntry(DynamoManifestRec, _.copy(rowCount = 5))),
      Set(("entries[0].fileCount", Inconsistent), ("entries[0].logicalContentHash", Inconsistent))
    )
    assertEquals(
      pathCodes(withEntry(DynamoManifestRec, _.copy(fileContentHash = ChunkHash))),
      Set(("entries[0].fileContentHash", Inconsistent))
    )
    assertEquals(
      pathCodes(withEntry(VectorManifestRec, _.copy(fileContentHash = "abc"))),
      Set(("entries[0].fileContentHash", MalformedHash))
    )
    val twice = VectorManifestRec.copy(entries = Vector(SummaryEntry, SummaryEntry))
    assertEquals(
      pathCodes(twice),
      Set(("entries.tableName", Duplicate), ("entries.path", Duplicate))
    )
    assertEquals(pathCodes(VectorManifestRec.copy(entries = Vector.empty)), Set(("entries", Empty)))
  }

  // ---- repair 03: logical table hash in load manifests -----------------------------------------

  test("manifest: the logical content hash is required, well formed, and versioned") {
    assertEquals(SummaryEntry.logicalContentHash, LogicalTableHash.compute(SummaryRows))
    assertEquals(
      pathCodes(withEntry(VectorManifestRec, _.copy(logicalContentHash = "abc"))),
      Set(("entries[0].logicalContentHash", MalformedHash))
    )
    assertEquals(
      pathCodes(withEntry(VectorManifestRec, _.copy(logicalContentHash = null))),
      Set(("entries[0].logicalContentHash", MalformedHash))
    )
    assertEquals(
      pathCodes(withEntry(VectorManifestRec, _.copy(logicalHashVersion = "logical-table-v2"))),
      Set(("entries[0].logicalHashVersion", UnsupportedSchemaVersion))
    )
    assertEquals(
      pathCodes(withEntry(VectorManifestRec, _.copy(logicalHashVersion = ""))),
      Set(("entries[0].logicalHashVersion", UnsupportedSchemaVersion))
    )
  }

  test("manifest: the logical hash of no rows is used exactly for tables without rows") {
    // A table with rows cannot carry the empty-table hash ...
    assertEquals(
      pathCodes(withEntry(VectorManifestRec, _.copy(logicalContentHash = LogicalTableHash.Empty))),
      Set(("entries[0].logicalContentHash", Inconsistent))
    )
    // ... and a table without rows must carry it, even when its files are listed.
    assertEquals(
      pathCodes(withEntry(DynamoManifestRec, _.copy(logicalContentHash = SummaryLogicalHash))),
      Set(("entries[0].logicalContentHash", Inconsistent))
    )
    val emptyWithFile = withEntry(
      DynamoManifestRec,
      _.copy(fileCount = 1, fileContentHash = TableContentHash.compute(Seq(ChunkHash)))
    )
    assertEquals(Validation.validate(emptyWithFile), Right(emptyWithFile))
    // The byte-level rule still holds separately: no files means the hash of no files.
    assertEquals(
      pathCodes(withEntry(DynamoManifestRec, _.copy(fileContentHash = SummaryTableHash))),
      Set(("entries[0].fileContentHash", Inconsistent))
    )
  }

  test("manifest: the Neptune entry's logical hash covers header-named CSV rows") {
    assertEquals(NeptuneEntry.logicalContentHash, LogicalTableHash.computeRows(Seq(NeptuneRow)))
    assertNotEquals(NeptuneEntry.logicalContentHash, LogicalTableHash.Empty)
  }

  test("strict decoding: load-manifest-v3 entries need every hash field; v1 and v2 are rejected") {
    def decodeEdited(edit: ujson.Value => Unit): Either[String, LoadManifest] =
      val js = ujson.read(Json.encode(VectorManifestRec))
      edit(js)
      Json.decode[LoadManifest](ujson.write(js))
    Seq("fileContentHash", "logicalContentHash", "logicalHashVersion").foreach { f =>
      val missing = decodeEdited(js => js("entries")(0).obj.remove(f))
      assert(missing.left.exists(_.contains(f)), (f, missing))
    }
    // uPickle decodes a JSON null into a String field; the validator then rejects it.
    val nullHash = decodeEdited(js => js("entries")(0)("logicalContentHash") = ujson.Null)
    assertEquals(
      nullHash.map(pathCodes(_)),
      Right(Set(("entries[0].logicalContentHash", MalformedHash)))
    )
    // The v1 field name is an unknown key in v3.
    val oldName = decodeEdited { js =>
      val e = js("entries")(0)
      e("contentHash") = e("fileContentHash")
      e.obj.remove("fileContentHash")
    }
    assert(oldName.left.exists(_.contains("contentHash")), oldName)
    val v1 = decodeEdited { js =>
      js("schemaVersion") = ujson.Str("load-manifest-v1")
      js("provenance")("schemaVersion") = ujson.Str("load-manifest-v1")
    }
    assert(v1.left.exists(_.contains("unsupported schemaVersion")), v1)
    val v2 = decodeEdited { js =>
      js("schemaVersion") = ujson.Str("load-manifest-v2")
      js("provenance")("schemaVersion") = ujson.Str("load-manifest-v2")
    }
    assert(v2.left.exists(_.contains("unsupported schemaVersion 'load-manifest-v2'")), v2)
    assertEquals(
      pathCodes(
        VectorManifestRec.copy(
          schemaVersion = "load-manifest-v2",
          provenance = VectorManifestRec.provenance.copy(schemaVersion = "load-manifest-v2")
        )
      ),
      Set(("schemaVersion", UnsupportedSchemaVersion))
    )
  }

  test("the second summary row of the frozen manifest table is a valid, distinct record") {
    assertEquals(Validation.validate(SummaryRec2), Right(SummaryRec2))
    assertNotEquals(SummaryRec2.summaryId, SummaryRec.summaryId)
  }

  test("manifest: windows are named, valid, and distinct") {
    assertEquals(pathCodes(VectorManifestRec.copy(windows = Vector.empty)), Set(("windows", Empty)))
    assertEquals(
      pathCodes(
        VectorManifestRec.copy(windows = ManifestWindows :+ NamedYearWindow("All Years", Window))
      ),
      Set(("windows[2].name", MalformedValue))
    )
    assertEquals(
      pathCodes(
        VectorManifestRec.copy(windows =
          Vector(NamedYearWindow(WindowName, YearWindow(2026, 2015)))
        )
      ),
      Set(("windows[0].window", InvertedWindow))
    )
    assertEquals(
      pathCodes(VectorManifestRec.copy(windows = ManifestWindows :+ ManifestWindows.head)),
      Set(("windows.name", Duplicate))
    )
  }

  test("manifest: the manifest ID, run manifest hash, and provenance") {
    assertEquals(
      pathCodes(VectorManifestRec.copy(manifestId = NeptuneManifestRec.manifestId)),
      Set(("manifestId", Inconsistent))
    )
    assertEquals(
      pathCodes(VectorManifestRec.copy(runManifestHash = "x")),
      Set(("runManifestHash", MalformedHash), ("manifestId", Inconsistent))
    )
    assertEquals(
      pathCodes(
        VectorManifestRec.copy(provenance =
          VectorManifestRec.provenance.copy(sourceDataset = SourceType.Dblp)
        )
      ),
      Set(("provenance.sourceDataset", Inconsistent))
    )
    assertEquals(
      pathCodes(
        VectorManifestRec.copy(provenance = VectorManifestRec.provenance.copy(policyVersion = None))
      ),
      Set(("provenance.policyVersion", MissingProvenanceField), ("manifestId", Inconsistent))
    )
    assertEquals(
      pathCodes(VectorManifestRec.copy(codeVersion = "")),
      Set(("codeVersion", BlankField))
    )
  }

  // ---- stable ID determinism -------------------------------------------------------------------

  test("determinism: every ID and hash function returns the same value for the same input") {
    assertEquals(PathResultId.derive(R1, R3, Window, MaxDepth, FrontierCap, Policy), Right(PathId))
    assertEquals(
      SemanticSummaryId
        .derive(SummaryKind.ResearcherProfile, Seq(R2), Some(Window), ProfileTemplate),
      SummaryRec.summaryId
    )
    assertEquals(
      LoadManifestId.derive(LoadTarget.S3Vectors, RunIdValue, RunHash, Policy),
      VectorManifestRec.manifestId
    )
    assertEquals(RunManifestHash.compute(Manifest.copy()), RunHash)
    assertEquals(CommunityId.derive(Seq(R1, R2)), CommunityId.derive(Seq(R2, R1)))
    assertEquals(ComponentId.derive(Vector(R3, R1, R2)), Right(ComponentRec.componentId))
  }

  test("determinism: the path result ID depends on every input, including direction") {
    val variants = Seq(
      PathResultId.derive(R3, R1, Window, MaxDepth, FrontierCap, Policy),
      PathResultId.derive(R1, R2, Window, MaxDepth, FrontierCap, Policy),
      PathResultId.derive(R2, R3, Window, MaxDepth, FrontierCap, Policy),
      PathResultId.derive(R1, R3, YearWindow(2015, 2025), MaxDepth, FrontierCap, Policy),
      PathResultId.derive(R1, R3, Window, MaxDepth + 1, FrontierCap, Policy),
      PathResultId.derive(R1, R3, Window, MaxDepth, FrontierCap + 1, Policy),
      PathResultId.derive(R1, R3, Window, MaxDepth, FrontierCap, "graph-v2")
    ).map(right)
    assertEquals((variants :+ PathId).distinct.size, 8)
    variants.foreach(v => assert(v.startsWith("pr:") && PathResultId.validate(v).isRight, v))
    assert(PathResultId.derive("bob", R3, Window, MaxDepth, FrontierCap, Policy).isLeft)
    assertEquals(
      PathResultId.derive(R1, R1, Window, MaxDepth, FrontierCap, Policy).map(_.take(3)),
      Right("pr:")
    )
    val reverse = restamped(
      PathRec.copy(
        sourceResearcherId = R3,
        targetResearcherId = R1,
        researcherIds = PathRec.researcherIds.reverse,
        hopEdgeIds = PathRec.hopEdgeIds.reverse
      )
    )
    assertEquals(Validation.validate(reverse), Right(reverse))
    assertNotEquals(reverse.pathResultId, PathId)
  }

  test("determinism: the summary ID depends on kind, subject order, window, and template only") {
    val base     = SummaryRec.summaryId
    val variants = Seq(
      SemanticSummaryId.derive(SummaryKind.Community, Seq(R2), Some(Window), ProfileTemplate),
      SemanticSummaryId
        .derive(SummaryKind.ResearcherProfile, Seq(R1), Some(Window), ProfileTemplate),
      SemanticSummaryId.derive(SummaryKind.ResearcherProfile, Seq(R2), None, ProfileTemplate),
      SemanticSummaryId.derive(
        SummaryKind.ResearcherProfile,
        Seq(R2),
        Some(YearWindow(2015, 2025)),
        ProfileTemplate
      ),
      SemanticSummaryId.derive(
        SummaryKind.ResearcherProfile,
        Seq(R2),
        Some(Window),
        "researcher-profile-template-v2"
      ),
      SemanticSummaryId
        .derive(SummaryKind.CollaborationPath, Seq(R1, R3), Some(Window), ProfileTemplate),
      SemanticSummaryId.derive(
        SummaryKind.CollaborationPath,
        Seq(R3, R1),
        Some(Window),
        ProfileTemplate
      )
    )
    assertEquals((variants :+ base).distinct.size, 8)
    // A re-render with new text keeps the ID; only the content hash changes.
    val rerendered =
      withText(SummaryRec, "Ada Example has 3 distinct coauthors in the 2015 to 2026 window.")
    assertEquals(Validation.validate(rerendered), Right(rerendered))
    assertEquals(rerendered.summaryId, base)
    assertNotEquals(rerendered.contentHash, SummaryRec.contentHash)
  }

  test(
    "determinism: table hashes ignore file order but count duplicates; manifests differ by target"
  ) {
    assertEquals(
      TableContentHash.compute(Seq(SummaryHash, ClaimHash, MetricHash, ChunkHash)),
      SummaryTableHash
    )
    assertNotEquals(
      TableContentHash.compute(Seq(ChunkHash, ChunkHash)),
      TableContentHash.compute(Seq(ChunkHash))
    )
    assertNotEquals(TableContentHash.compute(Seq(ChunkHash)), TableContentHash.compute(Nil))
    val ids = LoadTarget.all.map(t => LoadManifestId.derive(t, RunIdValue, RunHash, Policy))
    assertEquals(ids.distinct.size, LoadTarget.all.size)
    assertNotEquals(RunManifestHash.compute(Manifest.copy(nonce = "nonce-0002")), RunHash)
  }

  test("group IDs: anchors, validation, and empty or malformed member lists") {
    assert(CommunityId.derive(Nil).isLeft)
    assert(
      CommunityId.derive(Seq("bob", R2)).isLeft
    ) // "bob" sorts first and is not a researcher ID
    assertEquals(ComponentId.validate(s"component:$R2"), Right(s"component:$R2"))
    Seq("community:", "community:cc-1", "communityx:openalex:A1", s"component:$R1", "", null)
      .foreach { c =>
        assert(CommunityId.validate(c).isLeft, String.valueOf(c))
      }
    assert(CommunityId.validate(s"community:sc:r:v2:$ZeroHash").isLeft)
    assertEquals(NamespacedId.validate(CommunityA), Right(CommunityA))
  }

  test("record kinds: family names and lookup by schema version") {
    assertEquals(RecordKind.Work.family, "work")
    assertEquals(RecordKind.SemanticSummary.family, "semantic-summary")
    assertEquals(RecordKind.CommunityMembership.family, "community-membership")
    assertEquals(RecordKind.forVersion("path-hop-v1"), Some(RecordKind.PathHop))
    assertEquals(RecordKind.forVersion("load-manifest-v3"), Some(RecordKind.LoadManifest))
    assertEquals(RecordKind.forVersion("load-manifest-v2"), None)
    assertEquals(RecordKind.forVersion("load-manifest-v1"), None)
    assertEquals(RecordKind.forVersion("path-hop-v2"), None)
    assertEquals(RecordKind.values.map(_.family).distinct.length, RecordKind.values.length)
  }
