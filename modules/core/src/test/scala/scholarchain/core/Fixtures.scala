package scholarchain.core

/**
 * Representative valid records. Every ID and hash below is a frozen literal. The Phase 3 values and
 * the Phase 4 mention IDs were computed independently (with Python's hashlib over the encoding
 * documented in `StableHash`); the Phase 4 pipeline-record IDs at the end were computed with the
 * project's own ID functions through sbt (ruling 2) and await independent human cross-checking.
 * Bucket-like strings are synthetic placeholders.
 */
object Fixtures:

  val Snapshot = "2026-11-01"
  val DblpKey  = "conf/example/Example2024"

  val Manifest: RunManifest = RunManifest(
    schemaVersion = "run-manifest-v1",
    jobName = "J01-DblpExtractJob",
    codeVersion = "0.1.0-SNAPSHOT",
    configVersion = 1,
    inputs = Vector("s3://example-raw/dblp/snapshot_date=2026-11-01/dblp.xml.gz"),
    parameters = Map("maxBlockSize" -> "1000"),
    nonce = "nonce-0001"
  )
  val RunIdValue = "run-d4b6708729fed006cdaf7665682d2c8f"

  val Mention0Id      = "am:c8ab010515821e9c73eda858a0e08980"
  val Mention1Id      = "am:fe2bd9db0239ffc4c1a6cbec7b6a2977"
  val ScResearcherId  = "sc:r:v1:d20f6d90ee1373d22a2839ffff88f498"
  val OrcidResearcher = "orcid:0000-0002-1825-0097"
  val OpenAlexAuthor  = "openalex:A123"
  val WorkIdValue     = "doi:10.1234/example.2024"
  val CoauthorEdgeIdV = "ce:f42f23da3f6ae233c7f0d2f20bd6bbe5"
  val GraphEdgeIdV    = "ge:28d96bfa1f90d138203580407749511b"
  // work-content/v1 hash of `Work` (see `WorkContentHash`): SHA-256 of `WorkPreimage`, the
  // length-prefixed encoding, both computed independently with Python hashlib.
  val WorkContentHashV =
    "sha256:69095ca41335b3f72ca15509c98c9a2adf01cd833dd9e314e4fc30b65b48b8da"
  val WorkPreimage =
    "12#28:scholarchain/work-content/v14:DBLP24:conf/example/Example202433:" +
      "Example Distributed Systems Paper1:14:20241:120:10.1234/example.20241:01:211:" +
      "Ada Example9:Bo Sample"

  val SummaryText = "One researcher ranked by distinct coauthors in 2015 to 2026."
  val SummaryHash = "sha256:9d0534e7ef5ab50eee1cd16a1ace706019f8f780f190d39fe09969fe1ce08c61"

  val ChunkText       = "A bounded supporting excerpt about distributed consensus."
  val ChunkHash       = "sha256:b8706c340e630f873856af53340d206487c24c7d47de815dee58efcb4c59603c"
  val ChunkEvidenceId = "ev:3fd41576feb5a52596b52f5e6101996e"

  val MetricText       = "publicationCount=87; distinctCoauthorCount=142; window=2015-2026"
  val MetricHash       = "sha256:5a2a744aa0e60eb3afa0b89cfef5e512dc9955a3be0781af76977e4e5ca0062b"
  val MetricEvidenceId = "ev:ee71a7336309e4fdb85a87ec39d7d4d4"

  val BundleId  = "eb:e6bb0c04e40635ea1e659005252f6f3b"
  val QueryId   = "qry-0001"
  val ClaimText = "The researcher has 142 distinct coauthors in the selected 2015 to 2026 window."
  val ClaimHash = "sha256:a26a3d6301f2d186640e0db80042c484a70ae4ebe1a3bb32f3f3a4d30eb05e69"

  val Window = YearWindow(2015, 2026)

  def prov(
      version: String,
      source: SourceType = SourceType.Dblp,
      recordId: String = DblpKey,
      policy: Option[String] = None,
      hash: Option[String] = None
  ): Provenance =
    Provenance(source, Snapshot, recordId, RunIdValue, policy, hash, version)

  def mention(position: Int, id: String, name: String): AuthorMention =
    AuthorMention(
      schemaVersion = "author-mention-v1",
      mentionId = id,
      workId = WorkIdValue,
      position = position,
      rawName = name,
      normalizedName = name.toLowerCase,
      sourceResearcherIds = Vector.empty,
      affiliationIds = Vector.empty,
      provenance = prov("author-mention-v1")
    )

  val Work: WorkRecord = WorkRecord(
    schemaVersion = "work-v1",
    workId = WorkIdValue,
    source = SourceType.Dblp,
    sourceRecordId = DblpKey,
    title = "Example Distributed Systems Paper",
    normalizedTitle = "example distributed systems paper",
    year = Some(2024),
    venueId = Some("dblp-venue:conf/example"),
    doi = Some("10.1234/example.2024"),
    arxivId = None,
    authors = Vector(mention(0, Mention0Id, "Ada Example"), mention(1, Mention1Id, "Bo Sample")),
    abstractTextRef = None,
    provenance = prov("work-v1", hash = Some(WorkContentHashV))
  )

  val Researcher: CanonicalResearcher = CanonicalResearcher(
    schemaVersion = "researcher-v1",
    researcherId = ScResearcherId,
    displayName = "Ada Example",
    normalizedName = "ada example",
    externalIds = Vector.empty,
    memberMentionIds = Vector(Mention0Id, Mention1Id),
    institutionIds = Vector("ror:example"),
    provenance = prov("researcher-v1", policy = Some("er-v1"))
  )

  val Authorship: AuthorshipRecord = AuthorshipRecord(
    schemaVersion = "authorship-v1",
    workId = WorkIdValue,
    researcherId = ScResearcherId,
    mentionId = Mention0Id,
    position = 0,
    year = Some(2024),
    resolutionConfidence = 0.97,
    provenance = prov("authorship-v1", policy = Some("er-v1"))
  )

  val Team: PublicationTeam = PublicationTeam(
    schemaVersion = "publication-team-v1",
    workId = WorkIdValue,
    year = Some(2024),
    researcherIds = Vector(OpenAlexAuthor, OrcidResearcher),
    teamSize = 2,
    provenance = prov("publication-team-v1")
  )

  val PairCandidate: CoauthorPairCandidate = CoauthorPairCandidate(
    schemaVersion = "pair-candidate-v1",
    researcherA = OpenAlexAuthor,
    researcherB = OrcidResearcher,
    workId = WorkIdValue,
    year = Some(2024),
    teamSize = 2,
    provenance = prov("pair-candidate-v1")
  )

  val Edge: CoauthorEdge = CoauthorEdge(
    schemaVersion = "coauthor-edge-v1",
    edgeId = CoauthorEdgeIdV,
    researcherA = OpenAlexAuthor,
    researcherB = OrcidResearcher,
    window = Window,
    jointPublicationCount = 3,
    collaborationSpan = YearWindow(2019, 2024),
    weight = 3.0,
    representativeWorkIds = Vector(WorkIdValue, "dblp:conf/example/Example2021"),
    provenance = prov(
      "coauthor-edge-v1",
      SourceType.ScholarChain,
      "pair-candidates/run_id=" + RunIdValue,
      Some("graph-v1")
    )
  )

  val Metrics: ResearcherMetrics = ResearcherMetrics(
    schemaVersion = "researcher-metrics-v1",
    researcherId = OrcidResearcher,
    window = Window,
    publicationCount = 87,
    distinctCoauthorCount = 142,
    totalCoauthorOccurrences = 400,
    averageCoauthorsPerPaper = 4.6,
    maximumCoauthorsOnOnePaper = 28,
    maximumTeamWorkIds = Vector(WorkIdValue),
    weightedDegree = 211.0,
    componentId = "cc-1",
    communityId = Some("community-17"),
    bridge = Some(BridgeMetric("approxBetweenness", 0.812)),
    coreness = None,
    provenance =
      prov("researcher-metrics-v1", SourceType.ScholarChain, OrcidResearcher, Some("graph-v1"))
  )

  val VenueRec: Venue =
    Venue(
      "venue-v1",
      "dblp-venue:conf/example",
      "Example Conference",
      Some("conference"),
      prov("venue-v1", recordId = "conf/example")
    )

  val InstitutionRec: Institution =
    Institution(
      "institution-v1",
      "ror:example",
      "Example University",
      Some("US"),
      prov("institution-v1", SourceType.OpenAlex, "I123")
    )

  val TopicRec: Topic =
    Topic(
      "topic-v1",
      "openalex:T123",
      "Distributed Systems",
      prov("topic-v1", SourceType.OpenAlex, "T123")
    )

  val Decision: MatchDecision = MatchDecision(
    schemaVersion = "match-decision-v1",
    sourceId = Mention0Id,
    targetId = OrcidResearcher,
    features = Map("titleSimilarity" -> 0.98, "coauthorOverlap" -> 0.5, "yearDistance" -> 0.0),
    rulesFired = Vector("exact-orcid"),
    modelVersion = None,
    promptVersion = None,
    decision = MatchOutcome.Accepted,
    confidence = 0.99,
    reasonCodes = Vector("ORCID_EXACT"),
    decidedAt = "2026-11-01T12:00:00Z",
    provenance = prov("match-decision-v1", policy = Some("er-v1"))
  )

  val Node: GraphNode = GraphNode(
    schemaVersion = "graph-node-v1",
    nodeId = OrcidResearcher,
    nodeType = NodeType.Researcher,
    label = "Ada Example",
    properties = Map("windowStartYear" -> "2015", "windowEndYear" -> "2026"),
    provenance = prov("graph-node-v1", SourceType.ScholarChain, OrcidResearcher, Some("graph-v1"))
  )

  val GraphEdgeRec: GraphEdge = GraphEdge(
    schemaVersion = "graph-edge-v1",
    edgeId = GraphEdgeIdV,
    edgeType = EdgeType.CoauthoredWith,
    fromId = OpenAlexAuthor,
    toId = OrcidResearcher,
    properties = Map("jointPublicationCount" -> "3"),
    sourceEvidenceIds = Vector(CoauthorEdgeIdV),
    provenance = prov("graph-edge-v1", SourceType.ScholarChain, CoauthorEdgeIdV, Some("graph-v1"))
  )

  val ChunkEvidence: EvidenceItem = EvidenceItem(
    schemaVersion = "evidence-v1",
    evidenceId = ChunkEvidenceId,
    evidenceType = EvidenceType.TextChunk,
    entityId = WorkIdValue,
    workId = Some(WorkIdValue),
    ordinal = 0,
    sourceUri = "s3://example-rag/chunks/doi-10.1234-example.2024/0.json",
    chunkId = Some("chunk-0"),
    graphPath = None,
    score = 0.842,
    text = Some(ChunkText),
    provenance = prov("evidence-v1", SourceType.OpenAlex, "W123", hash = Some(ChunkHash))
  )

  val MetricEvidence: EvidenceItem = EvidenceItem(
    schemaVersion = "evidence-v1",
    evidenceId = MetricEvidenceId,
    evidenceType = EvidenceType.MetricRecord,
    entityId = OrcidResearcher,
    workId = None,
    ordinal = 0,
    sourceUri = "s3://example-graph/metrics/type=researcher_collaboration/window=2015-2026/",
    chunkId = None,
    graphPath = None,
    score = 1.0,
    text = Some(MetricText),
    provenance = prov(
      "evidence-v1",
      SourceType.ScholarChain,
      OrcidResearcher,
      Some("graph-v1"),
      Some(MetricHash)
    )
  )

  val Bundle: EvidenceBundle = EvidenceBundle(
    schemaVersion = "evidence-bundle-v1",
    bundleId = BundleId,
    queryId = QueryId,
    graphFacts = Vector(MetricEvidence),
    semanticContext = Vector(ChunkEvidence),
    provenance = prov("evidence-bundle-v1", SourceType.ScholarChain, QueryId, Some("fusion-v1"))
  )

  val Plan: QueryPlan = QueryPlan(
    schemaVersion = "query-plan-v1",
    queryId = QueryId,
    operation = QueryOperation.RankResearchers,
    window = Window,
    researcherIds = Vector.empty,
    topics = Vector("distributed systems"),
    institutions = Vector.empty,
    venues = Vector.empty,
    rankingMetric = Some(CollaborationMetric.DistinctCoauthorCount),
    parameters = Map("includeBridgeMetrics" -> "true"),
    bounds = QueryBounds(100, 30, 6),
    provenance = prov("query-plan-v1", SourceType.ScholarChain, QueryId, Some("planner-v1"))
  )

  val Claim: AnswerClaim = AnswerClaim(
    schemaVersion = "answer-claim-v2",
    claimId = "claim-1",
    text = ClaimText,
    evidenceIds = Vector(MetricEvidenceId),
    verificationStatus = VerificationStatus.Verified,
    uncertainty = Some(
      "The value depends on the researcher-identity resolution policy and dataset snapshots."
    ),
    provenance = prov(
      "answer-claim-v2",
      SourceType.ScholarChain,
      QueryId,
      Some("verifier-v1"),
      Some(ClaimHash)
    )
  )

  // Phase 4: mention-level Hadoop records of a three-author version of the example DBLP record.
  // Mention IDs are AuthorMentionId("DBLP", DblpKey, position), computed with Python hashlib.
  val Mention2Id = "am:e58f37070ab989a34140cd1c009cc7c4"

  val Team3: MentionTeam = MentionTeam(
    schemaVersion = "mention-team-v1",
    workId = WorkIdValue,
    year = Some(2024),
    mentionIds = Vector(Mention0Id, Mention1Id, Mention2Id),
    teamSize = 3,
    expectedPairCount = 3,
    pairExpansion = PairExpansion.Full,
    provenance = prov("mention-team-v1", policy = Some("hadoop-v1"))
  )

  val AuthorPaper: AuthorPaperRecord = AuthorPaperRecord(
    schemaVersion = "author-paper-v1",
    mentionId = Mention1Id,
    workId = WorkIdValue,
    position = 1,
    teamSize = 3,
    year = Some(2024),
    provenance = prov("author-paper-v1", policy = Some("hadoop-v1"))
  )

  // Mention2Id sorts before Mention1Id, so mentionA sits at position 2 and mentionB at position 1.
  val MentionPairRec: MentionPairCandidate = MentionPairCandidate(
    schemaVersion = "mention-pair-candidate-v1",
    mentionA = Mention2Id,
    mentionB = Mention1Id,
    positionA = 2,
    positionB = 1,
    workId = WorkIdValue,
    year = Some(2024),
    teamSize = 3,
    provenance = prov("mention-pair-candidate-v1", policy = Some("hadoop-v1"))
  )

  // Phase 4 pipeline records. Their IDs are known answers computed with the project's own ID
  // functions in a Scala test run through sbt (docs/agent-runs/phase-04/rulings-01.md item 2);
  // `HadoopContractSuite` asserts that each function reproduces each literal. The human
  // cross-checks them independently.

  /** AuthorMentionId.derive(OPENALEX, "W123", 0). */
  val OpenAlexMention0Id = "am:9cf5ee7a073a6fd039586e4c5d889a42"

  val MatchCandidateIdV = "mc:0ed96c449635e841102a9c1823ea4370"
  // Work order 06 (rulings-04 item 1, finding 4): the identifier-link formula now hashes
  // provenance.sourceRecordId and derivation, and the reject formula always hashes inputPath and
  // the optional byte offset, so both literals were recomputed through sbt.
  val IdentifierLinkIdV = "il:81e360198536f6f78622f5aee3568c4c"
  val RejectIdV         = "rj:99fe6d640599bcc64eb6dac4dc6e6f09"

  /**
   * The reject bounds of the packaged defaults, loaded through `ConfigLoader.loadHadoop`, so the
   * excerpt limit in tests comes from configuration, never from a Scala literal.
   */
  lazy val RejectLimits: scholarchain.core.config.RejectConfig =
    scholarchain.core.config.ConfigLoader
      .loadHadoop(Map.empty)
      .fold(e => throw new IllegalStateException(s"packaged hadoop defaults: $e"), _.rejects)

  given rejectValidator: Validator[RejectRecord] = Validator.rejectRecord(RejectLimits)

  val RejectInputPath = "s3://example-raw/dblp/snapshot_date=2026-11-01/dblp.xml.gz"
  val RejectOffset    = 1048576L
  val RejectLocator   = s"$RejectInputPath@$RejectOffset"
  val RejectRaw       = "<article mdate=\"2024-01-01\"><title>Unclosed title</article>"
  val RejectRawHash   = "sha256:5b2ef27056ac0e0926e55d285fed3b2b2520ce5551123f71c2b212b5c33640fb"

  val MatchCandidateRec: MatchCandidate = MatchCandidate(
    schemaVersion = "match-candidate-v1",
    candidateId = MatchCandidateIdV,
    entityType = MatchEntityType.AuthorMention,
    // OpenAlexMention0Id (am:9...) sorts before Mention0Id (am:c...), so it is the left record.
    leftId = OpenAlexMention0Id,
    rightId = Mention0Id,
    leftSource = SourceType.OpenAlex,
    rightSource = SourceType.Dblp,
    blockKeys = Vector("fi-ln:a|example", "ln-y:example|2024"),
    features = Map("nameSimilarity" -> 1.0, "coauthorOverlap" -> 0.5, "yearDistance" -> 0.0),
    featureSetVersion = "features-v1",
    provenance = prov(
      "match-candidate-v1",
      SourceType.ScholarChain,
      "blocks/run_id=" + RunIdValue,
      Some("hadoop-v1")
    )
  )

  val IdentifierLinkRec: IdentifierLink = IdentifierLink(
    schemaVersion = "identifier-link-v1",
    linkId = IdentifierLinkIdV,
    subjectType = LinkSubjectType.Work,
    subjectId = WorkIdValue,
    kind = IdentifierKind.Doi,
    normalizedValue = "10.1234/example.2024",
    rawValue = "https://doi.org/10.1234/Example.2024",
    derivation = IdentifierDerivation.UrlDerived,
    provenance = prov("identifier-link-v1", policy = Some("hadoop-v1"))
  )

  val RejectRec: RejectRecord = RejectRecord(
    schemaVersion = "reject-v1",
    rejectId = RejectIdV,
    stage = "J01-DblpExtractJob",
    reasonCode = "MALFORMED_XML",
    detail = Some("title element is not closed"),
    inputPath = RejectInputPath,
    sourceRecordId = None,
    byteOffset = Some(RejectOffset),
    excerpt = Some(RejectRaw),
    excerptTruncated = false,
    provenance = prov(
      "reject-v1",
      recordId = RejectLocator,
      policy = Some("hadoop-v1"),
      hash = Some(RejectRawHash)
    )
  )

  // Phase 4 repair (rulings-10 item 1): a work-topic link observed on OpenAlex work W123. The ID is
  // a known answer computed with WorkTopicLinkId.derive through sbt; WorkTopicLinkSuite asserts it.
  val WorkTopicLinkIdV = "wt:91b8010570ca529fd60d29422ec844ac"

  val WorkTopicLinkRec: WorkTopicLink = WorkTopicLink(
    schemaVersion = "work-topic-link-v1",
    linkId = WorkTopicLinkIdV,
    workId = WorkIdValue,
    topicId = "openalex:T123",
    score = Some(0.9871),
    provenance = prov("work-topic-link-v1", SourceType.OpenAlex, "W123", policy = Some("hadoop-v1"))
  )

  val Response: AnswerResponse = AnswerResponse(
    schemaVersion = "answer-response-v2",
    queryId = QueryId,
    summary = SummaryText,
    window = Window,
    researchers = Vector(
      ResearcherSummary(
        researcherId = OrcidResearcher,
        displayName = "Ada Example",
        publicationCount = 87,
        distinctCoauthorCount = 142,
        weightedDegree = 211.0,
        averageCoauthorsPerPaper = 4.6,
        maximumCoauthorsOnOnePaper = 28,
        maximumTeamWorkIds = Vector(WorkIdValue),
        componentId = "cc-1",
        communityId = Some("community-17"),
        bridgeMetric = Some(BridgeMetric("approxBetweenness", 0.812)),
        claimIds = Vector("claim-1")
      )
    ),
    claims = Vector(Claim),
    evidenceIds = Vector(MetricEvidenceId, ChunkEvidenceId),
    provenance = prov(
      "answer-response-v2",
      SourceType.ScholarChain,
      QueryId,
      Some("synthesis-v1"),
      Some(SummaryHash)
    )
  )
