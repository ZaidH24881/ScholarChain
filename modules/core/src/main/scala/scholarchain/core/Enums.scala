package scholarchain.core

import upickle.default.{ReadWriter, readwriter}

/** An enum value with a stable, upper-case wire string. */
trait WireEnum:
  def wire: String

/**
 * Shared companion behavior for wire enums: lookup by wire string with a clear error, and one
 * uPickle codec that writes the wire string and rejects unknown strings.
 */
abstract class WireEnumCompanion[E <: WireEnum](typeName: String):
  def all: Seq[E]

  def fromWire(s: String): Either[String, E] =
    all
      .find(_.wire == s)
      .toRight(
        s"unknown $typeName value '$s'; expected one of: ${all.map(_.wire).mkString(", ")}"
      )

  given ReadWriter[E] =
    readwriter[String].bimap[E](
      _.wire,
      s => fromWire(s).fold(msg => throw upickle.core.Abort(msg), identity)
    )

/**
 * Origin of a record. The first four are the datasets recorded in `datasets/dataset-manifest.yaml`.
 * `SCHOLARCHAIN` marks records derived by the ScholarChain pipeline or runtime (for example
 * metrics, query plans, answers), whose `sourceRecordId` points at the derived input (an edge ID,
 * query ID, or manifest path) rather than at an external dataset record.
 */
enum SourceType(val wire: String) extends WireEnum:
  case Dblp         extends SourceType("DBLP")
  case OpenAlex     extends SourceType("OPENALEX")
  case Orcid        extends SourceType("ORCID")
  case Crossref     extends SourceType("CROSSREF")
  case ScholarChain extends SourceType("SCHOLARCHAIN")

object SourceType extends WireEnumCompanion[SourceType]("SourceType"):
  def all: Seq[SourceType] = values.toSeq

/** Entity-resolution outcome. Exactly the four outcomes of the spec's linkage policy. */
enum MatchOutcome(val wire: String) extends WireEnum:
  case Accepted   extends MatchOutcome("ACCEPTED")
  case Rejected   extends MatchOutcome("REJECTED")
  case Unresolved extends MatchOutcome("UNRESOLVED")
  case Conflict   extends MatchOutcome("CONFLICT")

object MatchOutcome extends WireEnumCompanion[MatchOutcome]("MatchOutcome"):
  def all: Seq[MatchOutcome] = values.toSeq

/**
 * Kind of evidence. `isGraphFact` separates deterministic facts that come from graph or metric
 * stores from semantic context that may come from vector retrieval. An `EvidenceBundle` keeps the
 * two apart.
 */
enum EvidenceType(val wire: String, val isGraphFact: Boolean) extends WireEnum:
  case WorkRecord        extends EvidenceType("WORK_RECORD", true)
  case CoauthorEdge      extends EvidenceType("COAUTHOR_EDGE", true)
  case MetricRecord      extends EvidenceType("METRIC_RECORD", true)
  case GraphPath         extends EvidenceType("GRAPH_PATH", true)
  case CommunityRecord   extends EvidenceType("COMMUNITY_RECORD", true)
  case MatchDecision     extends EvidenceType("MATCH_DECISION", true)
  case TextChunk         extends EvidenceType("TEXT_CHUNK", false)
  case ResearcherProfile extends EvidenceType("RESEARCHER_PROFILE", false)
  case CommunityProfile  extends EvidenceType("COMMUNITY_PROFILE", false)
  case PathSummary       extends EvidenceType("PATH_SUMMARY", false)
  case TopicSummary      extends EvidenceType("TOPIC_SUMMARY", false)

object EvidenceType extends WireEnumCompanion[EvidenceType]("EvidenceType"):
  def all: Seq[EvidenceType] = values.toSeq

/** Spark-computed collaboration measures (spec "What must be measured"). */
enum CollaborationMetric(val wire: String) extends WireEnum:
  case PublicationCount           extends CollaborationMetric("PUBLICATION_COUNT")
  case DistinctCoauthorCount      extends CollaborationMetric("DISTINCT_COAUTHOR_COUNT")
  case TotalCoauthorOccurrences   extends CollaborationMetric("TOTAL_COAUTHOR_OCCURRENCES")
  case AverageCoauthorsPerPaper   extends CollaborationMetric("AVERAGE_COAUTHORS_PER_PAPER")
  case MaximumCoauthorsOnOnePaper extends CollaborationMetric("MAXIMUM_COAUTHORS_ON_ONE_PAPER")
  case WeightedDegree             extends CollaborationMetric("WEIGHTED_DEGREE")
  case Component                  extends CollaborationMetric("COMPONENT")
  case Community                  extends CollaborationMetric("COMMUNITY")
  case BridgeScore                extends CollaborationMetric("BRIDGE_SCORE")
  case Coreness                   extends CollaborationMetric("CORENESS")

object CollaborationMetric extends WireEnumCompanion[CollaborationMetric]("CollaborationMetric"):
  def all: Seq[CollaborationMetric] = values.toSeq

/** The allowlist of runtime query operations a `QueryPlan` may contain. */
enum QueryOperation(val wire: String) extends WireEnum:
  case RankResearchers     extends QueryOperation("RANK_RESEARCHERS")
  case ResearcherProfile   extends QueryOperation("RESEARCHER_PROFILE")
  case DirectCollaboration extends QueryOperation("DIRECT_COLLABORATION")
  case ShortestPath        extends QueryOperation("SHORTEST_PATH")
  case ComponentLookup     extends QueryOperation("COMPONENT_LOOKUP")
  case CommunityAnalysis   extends QueryOperation("COMMUNITY_ANALYSIS")
  case BridgeAnalysis      extends QueryOperation("BRIDGE_ANALYSIS")
  case CorenessLookup      extends QueryOperation("CORENESS_LOOKUP")
  case TeamSizeAnalysis    extends QueryOperation("TEAM_SIZE_ANALYSIS")
  case TemporalTrend       extends QueryOperation("TEMPORAL_TREND")
  case Neighbors           extends QueryOperation("NEIGHBORS")
  case SemanticContext     extends QueryOperation("SEMANTIC_CONTEXT")

object QueryOperation extends WireEnumCompanion[QueryOperation]("QueryOperation"):
  def all: Seq[QueryOperation] = values.toSeq

/**
 * Outcome of claim verification against an evidence bundle: exactly the four results of the spec's
 * ClaimVerificationAgent. Introduced with `answer-claim-v2`; the v1 values `UNCERTAIN` and
 * `REMOVED` no longer exist.
 */
enum VerificationStatus(val wire: String) extends WireEnum:
  case Verified           extends VerificationStatus("VERIFIED")
  case PartiallySupported extends VerificationStatus("PARTIALLY_SUPPORTED")
  case Unsupported        extends VerificationStatus("UNSUPPORTED")
  case Conflicting        extends VerificationStatus("CONFLICTING")

object VerificationStatus extends WireEnumCompanion[VerificationStatus]("VerificationStatus"):
  def all: Seq[VerificationStatus] = values.toSeq

/** Research graph node classes (spec "Research graph model"). */
enum NodeType(val wire: String) extends WireEnum:
  case Researcher      extends NodeType("RESEARCHER")
  case AuthorMention   extends NodeType("AUTHOR_MENTION")
  case Work            extends NodeType("WORK")
  case Venue           extends NodeType("VENUE")
  case Institution     extends NodeType("INSTITUTION")
  case Topic           extends NodeType("TOPIC")
  case TextChunk       extends NodeType("TEXT_CHUNK")
  case DatasetSnapshot extends NodeType("DATASET_SNAPSHOT")

object NodeType extends WireEnumCompanion[NodeType]("NodeType"):
  def all: Seq[NodeType] = values.toSeq

/**
 * Research graph edge classes. `COAUTHORED_WITH` is the only undirected class: its endpoints are
 * stored in canonical order.
 */
enum EdgeType(val wire: String, val undirected: Boolean) extends WireEnum:
  case Authored       extends EdgeType("AUTHORED", false)
  case ResolvesTo     extends EdgeType("RESOLVES_TO", false)
  case CoauthoredWith extends EdgeType("COAUTHORED_WITH", true)
  case PublishedIn    extends EdgeType("PUBLISHED_IN", false)
  case AffiliatedWith extends EdgeType("AFFILIATED_WITH", false)
  case HasTopic       extends EdgeType("HAS_TOPIC", false)
  case DerivedFrom    extends EdgeType("DERIVED_FROM", false)
  case SupportedBy    extends EdgeType("SUPPORTED_BY", false)

object EdgeType extends WireEnumCompanion[EdgeType]("EdgeType"):
  def all: Seq[EdgeType] = values.toSeq

/**
 * How the Hadoop stage expanded one [[MentionTeam]] into [[MentionPairCandidate]]s.
 *
 *   - `FULL`: all `n * (n - 1) / 2` unordered pairs were emitted (team size >= 2).
 *   - `NOT_APPLICABLE`: the team has fewer than two mentions, so no pair exists.
 *
 * There is deliberately no value that suppresses expansion: every team of two or more mentions is
 * expanded in full, whatever its size (`docs/agent-runs/phase-04/rulings-01.md` item 4). Teams
 * larger than `hadoop.teams.oversize-team-threshold` are only counted and reported.
 */
enum PairExpansion(val wire: String) extends WireEnum:
  case Full          extends PairExpansion("FULL")
  case NotApplicable extends PairExpansion("NOT_APPLICABLE")

object PairExpansion extends WireEnumCompanion[PairExpansion]("PairExpansion"):
  def all: Seq[PairExpansion] = values.toSeq

/** The kind of entity a [[MatchCandidate]] compares. */
enum MatchEntityType(val wire: String) extends WireEnum:
  case AuthorMention extends MatchEntityType("AUTHOR_MENTION")
  case Work          extends MatchEntityType("WORK")

object MatchEntityType extends WireEnumCompanion[MatchEntityType]("MatchEntityType"):
  def all: Seq[MatchEntityType] = values.toSeq

/**
 * Exact external identifier kinds for the selected datasets (DBLP, OpenAlex, ORCID, Crossref).
 * `namespace` is the lower-case prefix of the join key `<namespace>:<normalized value>`; for DOI,
 * arXiv, and DBLP keys the join key equals the corresponding work ID. The normalizer for each kind
 * is [[IdentifierNormalizer]].
 */
enum IdentifierKind(val wire: String, val namespace: String) extends WireEnum:
  case Doi                 extends IdentifierKind("DOI", "doi")
  case Arxiv               extends IdentifierKind("ARXIV", "arxiv")
  case Orcid               extends IdentifierKind("ORCID", "orcid")
  case OpenAlexWork        extends IdentifierKind("OPENALEX_WORK", "openalex")
  case OpenAlexAuthor      extends IdentifierKind("OPENALEX_AUTHOR", "openalex")
  case OpenAlexInstitution extends IdentifierKind("OPENALEX_INSTITUTION", "openalex")
  case DblpKey             extends IdentifierKind("DBLP_KEY", "dblp")
  case DblpPerson          extends IdentifierKind("DBLP_PERSON", "dblp-person")
  case Ror                 extends IdentifierKind("ROR", "ror")
  case Grid                extends IdentifierKind("GRID", "grid")
  case Ringgold            extends IdentifierKind("RINGGOLD", "ringgold")
  case Issn                extends IdentifierKind("ISSN", "issn")
  case Isbn                extends IdentifierKind("ISBN", "isbn")

object IdentifierKind extends WireEnumCompanion[IdentifierKind]("IdentifierKind"):
  def all: Seq[IdentifierKind] = values.toSeq

/** What an [[IdentifierLink]] attaches an identifier to. */
enum LinkSubjectType(val wire: String) extends WireEnum:
  case Work              extends LinkSubjectType("WORK")
  case AuthorMention     extends LinkSubjectType("AUTHOR_MENTION")
  case ResearcherProfile extends LinkSubjectType("RESEARCHER_PROFILE")
  case Institution       extends LinkSubjectType("INSTITUTION")
  case Venue             extends LinkSubjectType("VENUE")

object LinkSubjectType extends WireEnumCompanion[LinkSubjectType]("LinkSubjectType"):
  def all: Seq[LinkSubjectType] = values.toSeq

/**
 * Where an identifier value was found. `URL_DERIVED` marks a weaker signal, for example a DOI
 * embedded in a publisher URL inside a DBLP `ee` element (see `datasets/schemas/dblp.md`).
 */
enum IdentifierDerivation(val wire: String) extends WireEnum:
  case SourceField extends IdentifierDerivation("SOURCE_FIELD")
  case UrlDerived  extends IdentifierDerivation("URL_DERIVED")

object IdentifierDerivation extends WireEnumCompanion[IdentifierDerivation]("IdentifierDerivation"):
  def all: Seq[IdentifierDerivation] = values.toSeq
