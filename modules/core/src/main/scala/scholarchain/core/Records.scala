package scholarchain.core

import upickle.default.{ReadWriter, macroRW}
import upickle.implicits.allowUnknownKeys
import JsonSupport.given

// Shared immutable domain records. Field lists start from the spec's "Core data model" and are
// extended with schema versions, provenance, and typed enums. Codecs live in each companion, so
// `Json.encode` and `Json.decode` find them without imports. Wire rules: see `JsonSupport`.
// Every case class here carries `@allowUnknownKeys(false)`, uPickle's per-class switch for strict
// decoding: a JSON key outside the record's fields fails decoding at every nesting level.

/**
 * Inclusive year window. Used for graph windows, first-to-last collaboration spans, metric windows,
 * and query windows. Validation rejects `startYear > endYear`.
 */
@allowUnknownKeys(false)
final case class YearWindow(startYear: Int, endYear: Int):
  def contains(year: Int): Boolean           = year >= startYear && year <= endYear
  def containsWindow(w: YearWindow): Boolean = w.startYear >= startYear && w.endYear <= endYear

object YearWindow:
  given ReadWriter[YearWindow] = macroRW

/**
 * Provenance carried by every record.
 *
 * @param sourceDataset
 *   dataset of origin, or `SCHOLARCHAIN` for pipeline- or runtime-derived records
 * @param snapshot
 *   dataset snapshot or retrieval date, or the graph snapshot a derived record was computed from
 * @param sourceRecordId
 *   ID of the source record (DBLP key, OpenAlex ID, DOI, ...) or of the derived input
 * @param runId
 *   pipeline or runtime run that produced the record (`run-<32 hex>`)
 * @param policyVersion
 *   entity-resolution, graph, fusion, or prompt policy version, when one applies
 * @param contentHash
 *   `sha256:<64 hex>`; required where the record carries text
 * @param schemaVersion
 *   must equal the enclosing record's `schemaVersion`
 */
@allowUnknownKeys(false)
final case class Provenance(
    sourceDataset: SourceType,
    snapshot: String,
    sourceRecordId: String,
    runId: String,
    policyVersion: Option[String],
    contentHash: Option[String],
    schemaVersion: String
)

object Provenance:
  given ReadWriter[Provenance] = macroRW

/** One author position on one source work record. */
@allowUnknownKeys(false)
final case class AuthorMention(
    schemaVersion: String,
    mentionId: String,
    workId: String,
    position: Int,
    rawName: String,
    normalizedName: String,
    sourceResearcherIds: Vector[String],
    affiliationIds: Vector[String],
    provenance: Provenance
) extends Versioned

object AuthorMention:
  given ReadWriter[AuthorMention] = JsonSupport.versioned(RecordKind.AuthorMention, macroRW)

@allowUnknownKeys(false)
final case class WorkRecord(
    schemaVersion: String,
    workId: String,
    source: SourceType,
    sourceRecordId: String,
    title: String,
    normalizedTitle: String,
    year: Option[Int],
    venueId: Option[String],
    doi: Option[String],
    arxivId: Option[String],
    authors: Vector[AuthorMention],
    abstractTextRef: Option[String],
    provenance: Provenance
) extends Versioned

object WorkRecord:
  given ReadWriter[WorkRecord] = JsonSupport.versioned(RecordKind.Work, macroRW)

/** A resolved researcher identity and the author mentions that resolve to it. */
@allowUnknownKeys(false)
final case class CanonicalResearcher(
    schemaVersion: String,
    researcherId: String,
    displayName: String,
    normalizedName: String,
    externalIds: Vector[String],
    memberMentionIds: Vector[String],
    institutionIds: Vector[String],
    provenance: Provenance
) extends Versioned

object CanonicalResearcher:
  given ReadWriter[CanonicalResearcher] =
    JsonSupport.versioned(RecordKind.CanonicalResearcher, macroRW)

/** Researcher-to-work authorship after resolution. */
@allowUnknownKeys(false)
final case class AuthorshipRecord(
    schemaVersion: String,
    workId: String,
    researcherId: String,
    mentionId: String,
    position: Int,
    year: Option[Int],
    resolutionConfidence: Double,
    provenance: Provenance
) extends Versioned

object AuthorshipRecord:
  given ReadWriter[AuthorshipRecord] = JsonSupport.versioned(RecordKind.Authorship, macroRW)

/** The distinct resolved researchers of one work, in canonical (sorted) order. */
@allowUnknownKeys(false)
final case class PublicationTeam(
    schemaVersion: String,
    workId: String,
    year: Option[Int],
    researcherIds: Vector[String],
    teamSize: Int,
    provenance: Provenance
) extends Versioned

object PublicationTeam:
  given ReadWriter[PublicationTeam] = JsonSupport.versioned(RecordKind.PublicationTeam, macroRW)

/** One unordered coauthor pair from one work; `researcherA < researcherB`. */
@allowUnknownKeys(false)
final case class CoauthorPairCandidate(
    schemaVersion: String,
    researcherA: String,
    researcherB: String,
    workId: String,
    year: Option[Int],
    teamSize: Int,
    provenance: Provenance
) extends Versioned

object CoauthorPairCandidate:
  given ReadWriter[CoauthorPairCandidate] =
    JsonSupport.versioned(RecordKind.CoauthorPairCandidate, macroRW)

/**
 * Consolidated undirected coauthor edge for one graph window; `researcherA < researcherB`. `edgeId`
 * follows [[CoauthorEdgeId]] with the policy version from `provenance.policyVersion` (required).
 * `collaborationSpan` holds the first and last collaboration years and lies inside `window`.
 */
@allowUnknownKeys(false)
final case class CoauthorEdge(
    schemaVersion: String,
    edgeId: String,
    researcherA: String,
    researcherB: String,
    window: YearWindow,
    jointPublicationCount: Long,
    collaborationSpan: YearWindow,
    weight: Double,
    representativeWorkIds: Vector[String],
    provenance: Provenance
) extends Versioned

object CoauthorEdge:
  given ReadWriter[CoauthorEdge] = JsonSupport.versioned(RecordKind.CoauthorEdge, macroRW)

/** A named bridge measure, for example approximate betweenness. */
@allowUnknownKeys(false)
final case class BridgeMetric(name: String, value: Double)

object BridgeMetric:
  given ReadWriter[BridgeMetric] = macroRW

/** Spark-computed collaboration measures for one researcher and one window. */
@allowUnknownKeys(false)
final case class ResearcherMetrics(
    schemaVersion: String,
    researcherId: String,
    window: YearWindow,
    publicationCount: Long,
    distinctCoauthorCount: Long,
    totalCoauthorOccurrences: Long,
    averageCoauthorsPerPaper: Double,
    maximumCoauthorsOnOnePaper: Long,
    maximumTeamWorkIds: Vector[String],
    weightedDegree: Double,
    componentId: String,
    communityId: Option[String],
    bridge: Option[BridgeMetric],
    coreness: Option[Int],
    provenance: Provenance
) extends Versioned

object ResearcherMetrics:
  given ReadWriter[ResearcherMetrics] =
    JsonSupport.versioned(RecordKind.ResearcherMetrics, macroRW)

@allowUnknownKeys(false)
final case class Venue(
    schemaVersion: String,
    venueId: String,
    name: String,
    venueType: Option[String],
    provenance: Provenance
) extends Versioned

object Venue:
  given ReadWriter[Venue] = JsonSupport.versioned(RecordKind.Venue, macroRW)

@allowUnknownKeys(false)
final case class Institution(
    schemaVersion: String,
    institutionId: String,
    name: String,
    countryCode: Option[String],
    provenance: Provenance
) extends Versioned

object Institution:
  given ReadWriter[Institution] = JsonSupport.versioned(RecordKind.Institution, macroRW)

@allowUnknownKeys(false)
final case class Topic(
    schemaVersion: String,
    topicId: String,
    name: String,
    provenance: Provenance
) extends Versioned

object Topic:
  given ReadWriter[Topic] = JsonSupport.versioned(RecordKind.Topic, macroRW)

/**
 * Auditable entity-resolution decision. Run ID and policy version are in `provenance` (both
 * required). `decidedAt` is an ISO-8601 UTC instant supplied by the caller; core never reads a
 * clock.
 */
@allowUnknownKeys(false)
final case class MatchDecision(
    schemaVersion: String,
    sourceId: String,
    targetId: String,
    features: Map[String, Double],
    rulesFired: Vector[String],
    modelVersion: Option[String],
    promptVersion: Option[String],
    decision: MatchOutcome,
    confidence: Double,
    reasonCodes: Vector[String],
    decidedAt: String,
    provenance: Provenance
) extends Versioned

object MatchDecision:
  given ReadWriter[MatchDecision] = JsonSupport.versioned(RecordKind.MatchDecision, macroRW)

@allowUnknownKeys(false)
final case class GraphNode(
    schemaVersion: String,
    nodeId: String,
    nodeType: NodeType,
    label: String,
    properties: Map[String, String],
    provenance: Provenance
) extends Versioned

object GraphNode:
  given ReadWriter[GraphNode] = JsonSupport.versioned(RecordKind.GraphNode, macroRW)

/**
 * Graph edge. `edgeId` follows [[GraphEdgeId]] with the policy version from
 * `provenance.policyVersion` (required). Undirected edge types store `fromId < toId`.
 */
@allowUnknownKeys(false)
final case class GraphEdge(
    schemaVersion: String,
    edgeId: String,
    edgeType: EdgeType,
    fromId: String,
    toId: String,
    properties: Map[String, String],
    sourceEvidenceIds: Vector[String],
    provenance: Provenance
) extends Versioned

object GraphEdge:
  given ReadWriter[GraphEdge] = JsonSupport.versioned(RecordKind.GraphEdge, macroRW)

/**
 * One piece of evidence. `evidenceId` follows [[EvidenceId]] over (entityId, provenance.snapshot,
 * evidenceType wire string, ordinal, provenance.contentHash). The content hash is required; when
 * `text` is present it must be the SHA-256 of that text.
 */
@allowUnknownKeys(false)
final case class EvidenceItem(
    schemaVersion: String,
    evidenceId: String,
    evidenceType: EvidenceType,
    entityId: String,
    workId: Option[String],
    ordinal: Int,
    sourceUri: String,
    chunkId: Option[String],
    graphPath: Option[Vector[String]],
    score: Double,
    text: Option[String],
    provenance: Provenance
) extends Versioned

object EvidenceItem:
  given ReadWriter[EvidenceItem] = JsonSupport.versioned(RecordKind.EvidenceItem, macroRW)

/**
 * Bounded evidence for one query. Deterministic graph facts and semantic context are kept in
 * separate lists; `graphFacts` may hold only graph-fact evidence types.
 */
@allowUnknownKeys(false)
final case class EvidenceBundle(
    schemaVersion: String,
    bundleId: String,
    queryId: String,
    graphFacts: Vector[EvidenceItem],
    semanticContext: Vector[EvidenceItem],
    provenance: Provenance
) extends Versioned:
  def allItems: Vector[EvidenceItem] = graphFacts ++ semanticContext

object EvidenceBundle:
  given ReadWriter[EvidenceBundle] = JsonSupport.versioned(RecordKind.EvidenceBundle, macroRW)

/** Retrieval bounds of one plan. Values come from configuration or the caller, never core. */
@allowUnknownKeys(false)
final case class QueryBounds(graphLimit: Int, vectorLimit: Int, maxPathDepth: Int)

object QueryBounds:
  given ReadWriter[QueryBounds] = macroRW

/** Normalized runtime query plan with one allowlisted operation. */
@allowUnknownKeys(false)
final case class QueryPlan(
    schemaVersion: String,
    queryId: String,
    operation: QueryOperation,
    window: YearWindow,
    researcherIds: Vector[String],
    topics: Vector[String],
    institutions: Vector[String],
    venues: Vector[String],
    rankingMetric: Option[CollaborationMetric],
    parameters: Map[String, String],
    bounds: QueryBounds,
    provenance: Provenance
) extends Versioned

object QueryPlan:
  given ReadWriter[QueryPlan] = JsonSupport.versioned(RecordKind.QueryPlan, macroRW)

/** A verified or qualified answer claim. `provenance.contentHash` is the SHA-256 of `text`. */
@allowUnknownKeys(false)
final case class AnswerClaim(
    schemaVersion: String,
    claimId: String,
    text: String,
    evidenceIds: Vector[String],
    verificationStatus: VerificationStatus,
    uncertainty: Option[String],
    provenance: Provenance
) extends Versioned

object AnswerClaim:
  given ReadWriter[AnswerClaim] = JsonSupport.versioned(RecordKind.AnswerClaim, macroRW)

/** Per-researcher result row of an answer, mirroring the spec's REST example. */
@allowUnknownKeys(false)
final case class ResearcherSummary(
    researcherId: String,
    displayName: String,
    publicationCount: Long,
    distinctCoauthorCount: Long,
    weightedDegree: Double,
    averageCoauthorsPerPaper: Double,
    maximumCoauthorsOnOnePaper: Long,
    maximumTeamWorkIds: Vector[String],
    componentId: String,
    communityId: Option[String],
    bridgeMetric: Option[BridgeMetric],
    claimIds: Vector[String]
)

object ResearcherSummary:
  given ReadWriter[ResearcherSummary] = macroRW

/**
 * Final runtime answer. Every claim's evidence IDs must appear in `evidenceIds`, and every
 * researcher row's claim IDs must name claims in `claims`. `provenance.contentHash` is required and
 * must be the SHA-256 of `summary`. No reasoning trace is carried.
 */
@allowUnknownKeys(false)
final case class AnswerResponse(
    schemaVersion: String,
    queryId: String,
    summary: String,
    window: YearWindow,
    researchers: Vector[ResearcherSummary],
    claims: Vector[AnswerClaim],
    evidenceIds: Vector[String],
    provenance: Provenance
) extends Versioned

object AnswerResponse:
  given ReadWriter[AnswerResponse] = JsonSupport.versioned(RecordKind.AnswerResponse, macroRW)

/**
 * Immutable run manifest; the input of [[RunId.derive]]. It is the root of provenance, so it
 * carries no `Provenance` itself. `nonce` is caller-supplied (for example a UUID drawn by the
 * launcher) to distinguish deliberate re-runs of identical inputs; reuse it for idempotent retries.
 */
@allowUnknownKeys(false)
final case class RunManifest(
    schemaVersion: String,
    jobName: String,
    codeVersion: String,
    configVersion: Int,
    inputs: Vector[String],
    parameters: Map[String, String],
    nonce: String
) extends Versioned

object RunManifest:
  given ReadWriter[RunManifest] = JsonSupport.versioned(RecordKind.RunManifest, macroRW)

// ---------------------------------------------------------------------------------------------
// Phase 4 additions. The Hadoop stage runs before entity resolution, so these records are keyed by
// author mention IDs, never by researcher IDs. A mention ID is
// `AuthorMentionId.derive(provenance.sourceDataset, provenance.sourceRecordId, position)`, and the
// validators check that every mention ID matches its stated position under that formula.
// ---------------------------------------------------------------------------------------------

/**
 * The ordered author mentions of one source work record, before resolution. `mentionIds(i)` is the
 * mention at author position `i`. A work with no authors has an empty team (`teamSize = 0`).
 * `expectedPairCount` is always `n * (n - 1) / 2`, so the quadratic cost of a large team is
 * visible. Every team of two or more mentions is expanded into exactly `expectedPairCount`
 * [[MentionPairCandidate]]s (`pairExpansion = FULL`); no team size suppresses expansion.
 */
@allowUnknownKeys(false)
final case class MentionTeam(
    schemaVersion: String,
    workId: String,
    year: Option[Int],
    mentionIds: Vector[String],
    teamSize: Int,
    expectedPairCount: Long,
    pairExpansion: PairExpansion,
    provenance: Provenance
) extends Versioned

object MentionTeam:
  given ReadWriter[MentionTeam] = JsonSupport.versioned(RecordKind.MentionTeam, macroRW)

  /** `n * (n - 1) / 2` in `Long` arithmetic; 0 for `n < 2`. */
  def pairCount(teamSize: Int): Long =
    if teamSize < 2 then 0L else teamSize.toLong * (teamSize.toLong - 1L) / 2L

/** One author mention on one work, keyed by mention ID and work ID. */
@allowUnknownKeys(false)
final case class AuthorPaperRecord(
    schemaVersion: String,
    mentionId: String,
    workId: String,
    position: Int,
    teamSize: Int,
    year: Option[Int],
    provenance: Provenance
) extends Versioned

object AuthorPaperRecord:
  given ReadWriter[AuthorPaperRecord] = JsonSupport.versioned(RecordKind.AuthorPaper, macroRW)

/**
 * One unordered coauthor pair of author mentions from one work, before resolution. `mentionA <
 * mentionB` (see [[MentionPair]]); `positionA` and `positionB` are the author positions of
 * `mentionA` and `mentionB` respectively, so `positionA` may exceed `positionB`.
 */
@allowUnknownKeys(false)
final case class MentionPairCandidate(
    schemaVersion: String,
    mentionA: String,
    mentionB: String,
    positionA: Int,
    positionB: Int,
    workId: String,
    year: Option[Int],
    teamSize: Int,
    provenance: Provenance
) extends Versioned

object MentionPairCandidate:
  given ReadWriter[MentionPairCandidate] =
    JsonSupport.versioned(RecordKind.MentionPairCandidate, macroRW)

/**
 * A candidate pair found inside one or more blocks, with deterministic match features and no
 * decision. Entity resolution turns candidates into [[MatchDecision]]s. `leftId < rightId`
 * (ordinal); `leftSource` and `rightSource` are the datasets of the left and right records.
 * `blockKeys` is sorted and distinct. `featureSetVersion` names the feature functions (owned by
 * entity resolution); `provenance.policyVersion` (required) is the Hadoop pipeline policy version.
 * `candidateId` follows [[MatchCandidateId]].
 */
@allowUnknownKeys(false)
final case class MatchCandidate(
    schemaVersion: String,
    candidateId: String,
    entityType: MatchEntityType,
    leftId: String,
    rightId: String,
    leftSource: SourceType,
    rightSource: SourceType,
    blockKeys: Vector[String],
    features: Map[String, Double],
    featureSetVersion: String,
    provenance: Provenance
) extends Versioned

object MatchCandidate:
  given ReadWriter[MatchCandidate] = JsonSupport.versioned(RecordKind.MatchCandidate, macroRW)

/**
 * An exact external identifier found on one subject record: an identity-link input. `rawValue` is
 * the value as found in the source (for `URL_DERIVED`, the URL it was extracted from);
 * `normalizedValue` is its [[IdentifierNormalizer]] form. `linkId` follows [[IdentifierLinkId]].
 */
@allowUnknownKeys(false)
final case class IdentifierLink(
    schemaVersion: String,
    linkId: String,
    subjectType: LinkSubjectType,
    subjectId: String,
    kind: IdentifierKind,
    normalizedValue: String,
    rawValue: String,
    derivation: IdentifierDerivation,
    provenance: Provenance
) extends Versioned:
  def joinKey: String = IdentifierNormalizer.joinKey(kind, normalizedValue)

object IdentifierLink:
  given ReadWriter[IdentifierLink] = JsonSupport.versioned(RecordKind.IdentifierLink, macroRW)

/**
 * One topic assignment observed on one source work record (Phase 4 repair, rulings-10 item 1). It
 * keeps the work-to-topic link that neither [[WorkRecord]] nor [[Topic]] carries, so merging topic
 * entities never loses which works name a topic.
 *
 * @param linkId
 *   follows [[WorkTopicLinkId]]
 * @param workId
 *   the work's [[WorkId]]
 * @param topicId
 *   the topic's [[NamespacedId]], the same value as the matching [[Topic.topicId]] (for example
 *   `openalex:T10471`)
 * @param score
 *   the source's assignment score, when the source gives one. Range: the closed unit interval
 *   `[0, 1]` (OpenAlex topic scores lie in `0..1`); NaN and infinities are rejected
 * @param provenance
 *   `sourceDataset` and `sourceRecordId` name the source work record the topic was found on;
 *   `policyVersion` is required (see [[PolicyVersion]])
 */
@allowUnknownKeys(false)
final case class WorkTopicLink(
    schemaVersion: String,
    linkId: String,
    workId: String,
    topicId: String,
    score: Option[Double],
    provenance: Provenance
) extends Versioned

object WorkTopicLink:
  given ReadWriter[WorkTopicLink] = JsonSupport.versioned(RecordKind.WorkTopicLink, macroRW)

/**
 * A malformed or unsupported input record, written to the versioned reject output instead of being
 * dropped. The reason codes and their meanings belong to the producing stage.
 *
 * @param stage
 *   producing job or step, for example `J01-DblpExtractJob`
 * @param reasonCode
 *   upper-case code `[A-Z][A-Z0-9_]*`
 * @param inputPath
 *   input file or split the record came from
 * @param sourceRecordId
 *   source record ID, when one could be read
 * @param byteOffset
 *   byte offset of the record in `inputPath`; required when there is no source record ID
 * @param excerpt
 *   bounded excerpt of the raw input (untrusted data): non-empty and at most
 *   `hadoop.rejects.max-excerpt-chars` Unicode code points. There is no unbounded validator: the
 *   only validator is [[Validator.rejectRecord]], built from the loaded `RejectConfig`.
 * @param excerptTruncated
 *   true when `excerpt` is not the verbatim raw input (bounded or redacted)
 * @param provenance
 *   `sourceRecordId` must equal the [[RejectId.locator]]; `contentHash` (required) is
 *   `StableHash.contentHash(rawBytes)` over the raw input bytes as read (the `Array[Byte]`
 *   overload), which may differ from the hash of the excerpt. Validation checks its format only,
 *   because the raw bytes are not part of the record. `rejectId` follows [[RejectId]].
 */
@allowUnknownKeys(false)
final case class RejectRecord(
    schemaVersion: String,
    rejectId: String,
    stage: String,
    reasonCode: String,
    detail: Option[String],
    inputPath: String,
    sourceRecordId: Option[String],
    byteOffset: Option[Long],
    excerpt: Option[String],
    excerptTruncated: Boolean,
    provenance: Provenance
) extends Versioned

object RejectRecord:
  given ReadWriter[RejectRecord] = JsonSupport.versioned(RecordKind.Reject, macroRW)
