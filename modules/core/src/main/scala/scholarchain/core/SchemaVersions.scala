package scholarchain.core

/**
 * Registry of wire schema versions. Every top-level wire record carries a `schemaVersion` string.
 * Encoders write `current`; decoders accept only versions in `supported` and fail otherwise.
 *
 * A wire-format change needs a new version string here, an updated frozen example under
 * `modules/core/src/test/resources/wire/`, and a test.
 */
enum RecordKind(val current: String, val supported: Set[String]):
  case Work                  extends RecordKind("work-v1", Set("work-v1"))
  case AuthorMention         extends RecordKind("author-mention-v1", Set("author-mention-v1"))
  case CanonicalResearcher   extends RecordKind("researcher-v1", Set("researcher-v1"))
  case Authorship            extends RecordKind("authorship-v1", Set("authorship-v1"))
  case PublicationTeam       extends RecordKind("publication-team-v1", Set("publication-team-v1"))
  case CoauthorPairCandidate extends RecordKind("pair-candidate-v1", Set("pair-candidate-v1"))
  case CoauthorEdge          extends RecordKind("coauthor-edge-v1", Set("coauthor-edge-v1"))
  case ResearcherMetrics extends RecordKind("researcher-metrics-v1", Set("researcher-metrics-v1"))
  case Venue             extends RecordKind("venue-v1", Set("venue-v1"))
  case Institution       extends RecordKind("institution-v1", Set("institution-v1"))
  case Topic             extends RecordKind("topic-v1", Set("topic-v1"))
  case MatchDecision     extends RecordKind("match-decision-v1", Set("match-decision-v1"))
  case GraphNode         extends RecordKind("graph-node-v1", Set("graph-node-v1"))
  case GraphEdge         extends RecordKind("graph-edge-v1", Set("graph-edge-v1"))
  case EvidenceItem      extends RecordKind("evidence-v1", Set("evidence-v1"))
  case EvidenceBundle    extends RecordKind("evidence-bundle-v1", Set("evidence-bundle-v1"))
  case QueryPlan         extends RecordKind("query-plan-v1", Set("query-plan-v1"))
  case AnswerClaim       extends RecordKind("answer-claim-v1", Set("answer-claim-v1"))
  case AnswerResponse    extends RecordKind("answer-response-v1", Set("answer-response-v1"))
  case RunManifest       extends RecordKind("run-manifest-v1", Set("run-manifest-v1"))
  // Phase 4 additions: mention-level and pipeline records of the Hadoop stage, which runs before
  // entity resolution.
  case MentionTeam extends RecordKind("mention-team-v1", Set("mention-team-v1"))
  case AuthorPaper extends RecordKind("author-paper-v1", Set("author-paper-v1"))
  case MentionPairCandidate
      extends RecordKind("mention-pair-candidate-v1", Set("mention-pair-candidate-v1"))
  case MatchCandidate extends RecordKind("match-candidate-v1", Set("match-candidate-v1"))
  case IdentifierLink extends RecordKind("identifier-link-v1", Set("identifier-link-v1"))
  case Reject         extends RecordKind("reject-v1", Set("reject-v1"))
  // Phase 4 repair (rulings-10 item 1): the work-to-topic link.
  case WorkTopicLink extends RecordKind("work-topic-link-v1", Set("work-topic-link-v1"))

  def isSupported(version: String): Boolean = supported.contains(version)

/** A record that carries its wire schema version. */
trait Versioned:
  def schemaVersion: String
