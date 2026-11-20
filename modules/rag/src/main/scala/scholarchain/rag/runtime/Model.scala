package scholarchain.rag.runtime

import scholarchain.core.*
import scholarchain.rag.context.ContextCandidate
import scholarchain.storage.StorageError

// ---------------------------------------------------------------------------------------------
// Typed values shared by the ten stages. Deterministic graph facts ([[GraphFact]]) and semantic
// context ([[SemanticItem]]) are different types: nothing that holds a vector hit can be passed
// where a graph fact is required, so similarity can never stand in for an edge or a metric.
// ---------------------------------------------------------------------------------------------

// The LLM stage whose output failed validation (Phase 11 B04-7): the abstention names the stage
// that failed, so a synthesis failure is never reported as a planner failure.
enum ModelStage(val label: String):
  case Planner   extends ModelStage("query planner")
  case Synthesis extends ModelStage("answer synthesis")

// Why the workflow returns an abstaining answer. An abstention is a typed answer, not an error.
enum AbstainReason:
  case OutsideAllowlist(detail: String)
  case MalformedModelOutput(stage: ModelStage, detail: String)
  case ModelUnavailable(detail: String)
  // The model stopped at its output token cap (`stop_reason: max_tokens`) before the answer was
  // complete (work order 16, item 1(b)); a configuration cause, not an unavailable model.
  case OutputLimitReached(detail: String)
  case QuestionRejected(detail: String)
  case AmbiguousIdentity(name: String, candidates: Vector[Candidate], bound: String)
  case UnresolvedIdentity(name: String)
  case FilterNotApplicable(filter: String, detail: String)
  case MissingEvidence(detail: String)
  case RetrievalFailed(detail: String)
  case AllClaimsFailed(detail: String)
  // The process-wide LLM spend cap refused the call (Phase 11 ruling 6): no model call was made.
  // Code `LLM_BUDGET_EXHAUSTED`.
  case LlmBudgetExhausted(detail: String)
  // A store does not serve one agreed COMPLETE run (Phase 11 rulings 3 and 4): a fail-closed
  // storage error (`NoActiveRun`, `RunNotComplete`, `RunMismatch`). No data of the run is used;
  // the code is the storage fail-closed code, which the services return with HTTP 503.
  case RunNotServed(error: StorageError)

  // The upper-case code of the case (`OutsideAllowlist` gives `OUTSIDE_ALLOWLIST`).
  def code: String = this match
    case RunNotServed(e) => e.failClosedCode.getOrElse(StorageError.RunMismatchCode)
    case _               => productPrefix.replaceAll("([a-z])([A-Z])", "$1_$2").toUpperCase

  // A user-facing explanation; it states missing evidence and never guesses.
  def explanation: String = this match
    case OutsideAllowlist(d)         => s"The request is outside the allowlisted analyses ($d)."
    case MalformedModelOutput(s, d)  => s"The ${s.label} output failed validation ($d)."
    case ModelUnavailable(d)         => s"The language model is unavailable ($d)."
    case OutputLimitReached(d)       => AbstainReason.outputLimit(d)
    case QuestionRejected(d)         => s"The question was not processed ($d)."
    case AmbiguousIdentity(n, cs, b) => AbstainReason.ambiguous(n, cs, b)
    case UnresolvedIdentity(n)       => s"No researcher named \"$n\" exists in this run."
    case FilterNotApplicable(f, d)   => s"The $f filter cannot be applied: $d."
    case MissingEvidence(d)          => s"The required evidence is missing: $d."
    case RetrievalFailed(d)          => s"Retrieval failed; no evidence-backed answer ($d)."
    case AllClaimsFailed(d)          => s"No statement could be verified ($d)."
    case LlmBudgetExhausted(d)       =>
      s"The process-wide language-model spend cap is reached; no model call was made ($d)."
    case RunNotServed(e) =>
      s"The stores do not serve one complete run; no partial answer is given (${e.message})."

object AbstainReason:
  // A storage error as an abstention: a fail-closed serving error is `RunNotServed` (503 in the
  // services); every other error is a retrieval failure.
  def ofStorage(e: StorageError): AbstainReason =
    if e.failClosedCode.isDefined then RunNotServed(e) else RetrievalFailed(e.message)

  def outputLimit(d: String): String =
    "The output limit was reached: the language model stopped at its configured output token " +
      s"cap before the answer was complete, so no answer was produced ($d)."

  // The abstention for a failed model call: a `max_tokens` stop is an output-limit abstention;
  // every other failure means the model could not be used.
  def ofLlm(f: LlmFailure): AbstainReason = f match
    case LlmFailure.Incomplete(r) if r == MessagesCodec.MaxTokensStop =>
      OutputLimitReached(f.message)
    case LlmFailure.ProcessBudget(_, _, _) => LlmBudgetExhausted(f.message)
    case other                             => ModelUnavailable(other.message)

  // Abstentions that come from the LLM path (a model call or its output), not from retrieval.
  def fromLlm(r: AbstainReason): Boolean = r match
    case ModelUnavailable(_) | OutputLimitReached(_) | MalformedModelOutput(_, _) => true
    case LlmBudgetExhausted(_)                                                    => true
    case _                                                                        => false

  // `bound` states how far the candidate search went (the homonym probe bound and the candidate
  // limit), so the reader knows the list may be incomplete beyond it.
  def ambiguous(n: String, cs: Vector[Candidate], bound: String): String =
    val listed = cs.map(c => s"${c.displayName} (${c.researcherId}, ${c.mentions} mentions)")
    val head   = s"The name \"$n\" matches ${cs.size} researcher(s) in this run that DBLP or the"
    val rest   = "data treat as distinct namesakes; nothing decides between them, so I will not"
    s"$head $rest pick one. Candidates: ${listed.mkString("; ")}. $bound"

// The allowlisted parameter slots of a plan (QueryPlan.parameters keys).
object PlanParameters:
  val Limit: String         = "limit"
  val PathDepth: String     = "pathDepth"
  val CompareWindow: String = "compareWindow"
  val WindowName: String    = "windowName"
  val All: Set[String]      = Set(Limit, PathDepth, CompareWindow, WindowName)

// The planner's validated output, before names are resolved. It carries no query text.
final case class PlanDraft(
    operation: QueryOperation,
    names: Vector[String],
    window: NamedWindow,
    compareWindow: Option[NamedWindow],
    topics: Vector[String],
    venues: Vector[String],
    institutions: Vector[String],
    metric: Option[CollaborationMetric],
    limit: Option[Int],
    pathDepth: Option[Int]
)

// One identity candidate with the evidence used to consider it.
final case class Candidate(
    researcherId: String,
    displayName: String,
    normalizedName: Option[String],
    mentionCount: Option[Long],
    namespace: String,
    sourceIdentifiers: Vector[String],
    matchedBy: String,
    coauthorContext: Vector[(String, String)],
    erDecisions: Option[Vector[MatchDecision]]
):
  def mentions: Long = mentionCount.getOrElse(0L)

// The outcome of resolving one name.
enum Resolution:
  case Resolved(name: String, candidate: Candidate, rule: String)
  case Ambiguous(name: String, candidates: Vector[Candidate], rule: String)
  case NotFound(name: String)

// A typed quantity field of a fact (also the `field` enum of answer-synthesis-output-v2).
enum QuantityField(val wire: String, val integral: Boolean):
  case PublicationCount             extends QuantityField("PUBLICATION_COUNT", true)
  case DistinctCoauthorCount        extends QuantityField("DISTINCT_COAUTHOR_COUNT", true)
  case TotalCoauthorOccurrences     extends QuantityField("TOTAL_COAUTHOR_OCCURRENCES", true)
  case AverageCoauthorsPerPaper     extends QuantityField("AVERAGE_COAUTHORS_PER_PAPER", false)
  case MaximumCoauthorsOnOnePaper   extends QuantityField("MAXIMUM_COAUTHORS_ON_ONE_PAPER", true)
  case WeightedDegree               extends QuantityField("WEIGHTED_DEGREE", false)
  case Coreness                     extends QuantityField("CORENESS", true)
  case BridgeScore                  extends QuantityField("BRIDGE_SCORE", false)
  case WeightedBridgeScore          extends QuantityField("WEIGHTED_BRIDGE_SCORE", false)
  case Degree                       extends QuantityField("DEGREE", true)
  case CrossCommunityDegree         extends QuantityField("CROSS_COMMUNITY_DEGREE", true)
  case DistinctNeighbourCommunities extends QuantityField("DISTINCT_NEIGHBOUR_COMMUNITIES", true)
  case ComponentSize                extends QuantityField("COMPONENT_SIZE", true)
  case CommunitySize                extends QuantityField("COMMUNITY_SIZE", true)
  case JointPublicationCount        extends QuantityField("JOINT_PUBLICATION_COUNT", true)
  case EdgeWeight                   extends QuantityField("EDGE_WEIGHT", false)
  case FirstCollaborationYear       extends QuantityField("FIRST_COLLABORATION_YEAR", true)
  case LastCollaborationYear        extends QuantityField("LAST_COLLABORATION_YEAR", true)
  case PathLength                   extends QuantityField("PATH_LENGTH", true)
  case Rank                         extends QuantityField("RANK", true)
  case MentionCount                 extends QuantityField("MENTION_COUNT", true)
  case LinksIntoCommunity           extends QuantityField("LINKS_INTO_COMMUNITY", true)

  // Anchors a claimed quantity must name (answer-synthesis-output-v2, M2 of Phase 9 review 05):
  // a researcher-scoped field names its `researcherId`; a pair field also names its
  // `otherResearcherId`; a community-scoped field needs the claim's `communityId`; a
  // component-scoped field needs the claim's `componentId`. A windowed fact also needs a window.
  def researcherScoped: Boolean = !QuantityField.Unscoped.contains(this)

  def pair: Boolean = QuantityField.Pairs.contains(this)

  def communityScoped: Boolean = QuantityField.CommunityScoped.contains(this)

  def componentScoped: Boolean = this == QuantityField.ComponentSize

object QuantityField:
  def fromWire(s: String): Option[QuantityField] = values.find(_.wire == s)

  val Unscoped: Set[QuantityField] = Set(ComponentSize, CommunitySize)

  val CommunityScoped: Set[QuantityField] = Set(CommunitySize, LinksIntoCommunity)

  private val Years: Set[QuantityField] = Set(FirstCollaborationYear, LastCollaborationYear)

  val Pairs: Set[QuantityField] = Years ++ Set(JointPublicationCount, EdgeWeight, PathLength)

  // The quantity field of a Spark metric, where one exists.
  def ofMetric(m: CollaborationMetric): Option[QuantityField] = m match
    case CollaborationMetric.PublicationCount           => Some(PublicationCount)
    case CollaborationMetric.DistinctCoauthorCount      => Some(DistinctCoauthorCount)
    case CollaborationMetric.TotalCoauthorOccurrences   => Some(TotalCoauthorOccurrences)
    case CollaborationMetric.AverageCoauthorsPerPaper   => Some(AverageCoauthorsPerPaper)
    case CollaborationMetric.MaximumCoauthorsOnOnePaper => Some(MaximumCoauthorsOnOnePaper)
    case CollaborationMetric.WeightedDegree             => Some(WeightedDegree)
    case CollaborationMetric.BridgeScore                => Some(BridgeScore)
    case CollaborationMetric.Coreness                   => Some(Coreness)
    case _                                              => None

// Claim kinds of answer-synthesis-output-v2.
enum ClaimKind(val wire: String, val graphFact: Boolean):
  case Identity            extends ClaimKind("IDENTITY", true)
  case MetricValue         extends ClaimKind("METRIC_VALUE", true)
  case TeamSize            extends ClaimKind("TEAM_SIZE", true)
  case PathHop             extends ClaimKind("PATH_HOP", true)
  case Community           extends ClaimKind("COMMUNITY", true)
  case Bridge              extends ClaimKind("BRIDGE", true)
  case TimeWindow          extends ClaimKind("TIME_WINDOW", true)
  case Publication         extends ClaimKind("PUBLICATION", true)
  case Comparison          extends ClaimKind("COMPARISON", true)
  case SemanticDescription extends ClaimKind("SEMANTIC_DESCRIPTION", false)
  case MissingEvidence     extends ClaimKind("MISSING_EVIDENCE", false)

object ClaimKind:
  def fromWire(s: String): Option[ClaimKind] = values.find(_.wire == s)

  // The fact kinds that can support each graph-fact claim kind (verification rule R4). A claim
  // is checked only against the cited facts of these kinds; citing none of them is UNSUPPORTED.
  // SEMANTIC_DESCRIPTION and MISSING_EVIDENCE support no graph fact. Fitting is necessary, not
  // sufficient: a communityId, componentId, or work value matches only the fitting facts about
  // the claim's researchers that R10 names (work order 08); for example a COMMUNITY claim's
  // communityId matches a NEIGHBOUR_COMMUNITY fact only when it states LINKS_INTO_COMMUNITY, a
  // TEAM_SIZE work only a METRIC fact's maximum-team works, and a PUBLICATION work only WORK facts.
  def factKinds(k: ClaimKind): Set[FactKind] =
    import FactKind as F
    k match
      case Identity            => Set(F.Identity, F.CoauthorContext)
      case MetricValue         => Set(F.Metric, F.RankedMetric, F.Bridge, F.Component)
      case TeamSize            => Set(F.Metric, F.RankedMetric, F.Work)
      case PathHop             => Set(F.Path, F.NoPath, F.Edge, F.NoEdge)
      case Community           => Set(F.Community, F.NeighbourCommunity, F.Bridge)
      case Bridge              => Set(F.Bridge, F.RankedMetric, F.Metric)
      case TimeWindow          => Set(F.Metric, F.RankedMetric, F.Comparison, F.Edge, F.Path)
      case Publication         => Set(F.Work, F.Metric, F.Edge, F.Path)
      case Comparison          => Set(F.Comparison, F.Metric, F.RankedMetric)
      case SemanticDescription => Set.empty
      case MissingEvidence     => Set.empty

// One quantity a graph fact holds: its field, subject researcher, other researcher (edges and
// comparisons), window, and value. `derived` marks a comparison delta computed from two stored
// rows (the only arithmetic the workflow does), with both inputs named in `inputs`.
final case class FactQuantity(
    field: QuantityField,
    researcherId: Option[String],
    otherResearcherId: Option[String],
    window: Option[YearWindow],
    value: Double,
    derived: Boolean = false,
    inputs: Vector[String] = Vector.empty
)

final case class WorkRef(workId: String, title: Option[String])

// What kind of deterministic fact a [[GraphFact]] is (for rendering and dropping order).
enum FactKind(val wire: String, val evidenceType: EvidenceType, val dropRank: Int):
  case Identity           extends FactKind("IDENTITY", EvidenceType.MatchDecision, 0)
  case Metric             extends FactKind("METRIC", EvidenceType.MetricRecord, 1)
  case Comparison         extends FactKind("COMPARISON", EvidenceType.MetricRecord, 1)
  case Bridge             extends FactKind("BRIDGE", EvidenceType.MetricRecord, 1)
  case Component          extends FactKind("COMPONENT", EvidenceType.MetricRecord, 1)
  case Community          extends FactKind("COMMUNITY", EvidenceType.CommunityRecord, 1)
  case Path               extends FactKind("PATH", EvidenceType.GraphPath, 1)
  case NoPath             extends FactKind("NO_PATH", EvidenceType.GraphPath, 1)
  case Edge               extends FactKind("EDGE", EvidenceType.CoauthorEdge, 2)
  case NoEdge             extends FactKind("NO_EDGE", EvidenceType.CoauthorEdge, 1)
  case RankedMetric       extends FactKind("RANKED_METRIC", EvidenceType.MetricRecord, 2)
  case NeighbourCommunity extends FactKind("NEIGHBOUR_COMMUNITY", EvidenceType.CommunityRecord, 3)
  case Work               extends FactKind("WORK", EvidenceType.WorkRecord, 3)
  case CoauthorContext    extends FactKind("COAUTHOR_CONTEXT", EvidenceType.MatchDecision, 4)

// A deterministic graph or metric fact, copied from one stored record or one template row.
// `order` is its position within its stage (rank, hop order); the evidence builder drops facts by
// `(kind.dropRank, order)` from the end when over budget, never cutting a fact's values.
// `comparedWindows`: the two windows of a COMPARISON fact (first, second), in typed form; the
// verifier ties a derived delta's quantity window to them (rulings-08 item 2), never to `detail`.
final case class GraphFact(
    kind: FactKind,
    entityId: String,
    sourceUri: String,
    source: Provenance,
    template: String,
    researcherIds: Vector[String],
    window: Option[YearWindow],
    quantities: Vector[FactQuantity],
    works: Vector[WorkRef],
    path: Option[Vector[String]],
    communityId: Option[String],
    componentId: Option[String],
    names: Map[String, String],
    order: Int,
    detail: Vector[(String, ujson.Value)] = Vector.empty,
    comparedWindows: Option[(YearWindow, YearWindow)] = None
)

// Semantic context: a retrieved vector hit with its verified document. Never a graph fact.
final case class SemanticItem(
    candidate: ContextCandidate,
    score: Double,
    evidenceType: EvidenceType
)
