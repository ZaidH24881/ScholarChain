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
  // Phase 9 (work order 01): v2 replaces the VerificationStatus values with the spec's VERIFIED,
  // PARTIALLY_SUPPORTED, UNSUPPORTED, and CONFLICTING, and requires every non-VERIFIED claim to
  // state its uncertainty. AnswerResponse embeds AnswerClaim, so it moves to v2 as well. v1 was
  // never persisted or consumed, and its UNCERTAIN and REMOVED values have no v2 meaning, so v1 is
  // no longer supported.
  case AnswerClaim    extends RecordKind("answer-claim-v2", Set("answer-claim-v2"))
  case AnswerResponse extends RecordKind("answer-response-v2", Set("answer-response-v2"))
  case RunManifest    extends RecordKind("run-manifest-v1", Set("run-manifest-v1"))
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
  // Phase 6 additions (work order 04): Spark export contracts.
  case CanonicalWork extends RecordKind("canonical-work-v1", Set("canonical-work-v1"))
  case Component     extends RecordKind("component-v1", Set("component-v1"))
  case CommunityMembership
      extends RecordKind("community-membership-v1", Set("community-membership-v1"))
  case Community extends RecordKind("community-v1", Set("community-v1"))
  case CrossCommunityEdge
      extends RecordKind("cross-community-edge-v1", Set("cross-community-edge-v1"))
  case ResearcherBridge extends RecordKind("researcher-bridge-v1", Set("researcher-bridge-v1"))
  case PathResult       extends RecordKind("path-result-v1", Set("path-result-v1"))
  case PathHop          extends RecordKind("path-hop-v1", Set("path-hop-v1"))
  case SemanticSummary  extends RecordKind("semantic-summary-v1", Set("semantic-summary-v1"))
  // Repair 03 (review M1): v2 renames the byte hash to `fileContentHash` and adds the logical
  // table hash. v1 was never committed or consumed, so it is no longer supported.
  // Phase 7 (work order 02, carry-over m4): v3 requires loadable scalar DynamoDB keys and S3
  // Vectors fields and JSON Lines for DYNAMODB and S3_VECTORS entries. v2 was never consumed by a
  // loader, so it is no longer supported.
  // Phase 11 (work order 23, human ruling 3): `load-manifest-v3.1` is an additive minor version.
  // It adds the producing run's `runId` and the run's expected per-store row counts
  // (`expectedCounts`), so loaders can mark a run COMPLETE only when every store's loaded count
  // matches. v3 documents still decode and validate, without the new fields.
  case LoadManifest
      extends RecordKind("load-manifest-v3.1", Set("load-manifest-v3", "load-manifest-v3.1"))

  def isSupported(version: String): Boolean = supported.contains(version)

  /**
   * The record family: `current` without its `-v<n>` or `-v<n>.<m>` suffix (`work` for `work-v1`,
   * `load-manifest` for `load-manifest-v3.1`). It is the `recordKind` value of a
   * [[LoadManifestEntry]].
   */
  def family: String = current.replaceFirst("-v[0-9]+(\\.[0-9]+)?$", "")

object RecordKind:
  /** The kind whose `supported` versions contain `version`, if any. */
  def forVersion(version: String): Option[RecordKind] = values.find(_.isSupported(version))

/** A record that carries its wire schema version. */
trait Versioned:
  def schemaVersion: String
