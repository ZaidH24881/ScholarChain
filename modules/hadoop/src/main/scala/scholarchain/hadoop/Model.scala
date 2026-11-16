package scholarchain.hadoop

import upickle.default.{ReadWriter, macroRW}
import upickle.implicits.allowUnknownKeys
import scholarchain.core.*
import scholarchain.core.JsonSupport.given

/**
 * Hadoop-internal record formats: map outputs and intermediate job outputs between the Hadoop jobs.
 * They are owned by this module, carry their own `schemaVersion`, and are never read by Spark;
 * Spark reads only the core contracts in the `j07-export` output. Every format decodes strictly.
 */
object InternalSchemas:
  /** `v2`: adds `topicLinks`. */
  val SourceEnvelope: String = "source-envelope-v2"
  val BlockMember: String    = "block-member-v1"
  val CandidateBlock: String = "candidate-block-v1"

  /** `v2`: member IDs and computed features instead of the two full block members. */
  val PairObservation: String    = "pair-observation-v2"
  val IdentifierJoinKey: String  = "identifier-join-key-v1"
  val IdentifierConflict: String = "identifier-conflict-v1"
  val OversizeTeam: String       = "oversize-team-v1"
  val Stat: String               = "pipeline-stat-v1"

  def require(kind: String, actual: String): Unit =
    if actual != kind then
      throw new IllegalArgumentException(s"unsupported schemaVersion '$actual'; expected '$kind'")

/** Where a source record came from; used for rejects raised after the map phase. */
@allowUnknownKeys(false)
final case class RecordOrigin(
    inputPath: String,
    byteOffset: Option[Long],
    rawContentHash: String,
    excerpt: String
)

object RecordOrigin:
  given ReadWriter[RecordOrigin] = macroRW

/**
 * Everything one source record normalizes to. `work` is absent for researcher-profile sources
 * (ORCID summaries, OpenAlex authors), which contribute identifier links and institutions only.
 * `topicLinks` are the work's topic assignments (one [[WorkTopicLink]] per link ID).
 */
@allowUnknownKeys(false)
final case class SourceEnvelope(
    schemaVersion: String,
    source: SourceType,
    sourceRecordId: String,
    work: Option[WorkRecord],
    links: Vector[IdentifierLink],
    venues: Vector[Venue],
    institutions: Vector[Institution],
    topics: Vector[Topic],
    topicLinks: Vector[WorkTopicLink],
    origin: RecordOrigin
):
  /** The envelope without its origin: two copies of one record compare equal on this. */
  def payload: SourceEnvelope = copy(origin = RecordOrigin("", None, "", ""))

object SourceEnvelope:
  given ReadWriter[SourceEnvelope] = macroRW

/** An author mention with the work context that researcher features compare. */
@allowUnknownKeys(false)
final case class MentionMember(
    mention: AuthorMention,
    coauthorNames: Vector[String],
    year: Option[Int],
    venueId: Option[String]
)

object MentionMember:
  given ReadWriter[MentionMember] = macroRW

/**
 * One member of a candidate block. `memberId` is unique within a block: the mention ID for author
 * mentions, `<source>|<sourceRecordId>` for works (two sources can share a work ID). `entityId` is
 * the ID compared in [[MatchCandidate]]s: the mention ID or the work ID.
 */
@allowUnknownKeys(false)
final case class BlockMember(
    schemaVersion: String,
    entityType: MatchEntityType,
    memberId: String,
    entityId: String,
    source: SourceType,
    mention: Option[MentionMember],
    work: Option[WorkRecord]
)

object BlockMember:
  given ReadWriter[BlockMember] = macroRW

/** One block, or one sub-block of a split block, with at least two members. */
@allowUnknownKeys(false)
final case class CandidateBlock(
    schemaVersion: String,
    entityType: MatchEntityType,
    blockKey: String,
    parentKey: String,
    index: Int,
    count: Int,
    parentMemberCount: Int,
    members: Vector[BlockMember]
)

object CandidateBlock:
  given ReadWriter[CandidateBlock] = macroRW

/**
 * One within-block pair found in block `parentKey`, with its entity-resolution features already
 * computed from the two members (`leftId < rightId`). It carries member IDs, never the members
 * themselves, so a pair observation stays small whatever the size of the records compared.
 *
 * @param leftMemberId
 *   the [[BlockMember.memberId]] of the left member; with `rightMemberId` it decides which
 *   observation of a pair supplies the candidate's features
 */
@allowUnknownKeys(false)
final case class PairObservation(
    schemaVersion: String,
    entityType: MatchEntityType,
    parentKey: String,
    leftId: String,
    rightId: String,
    leftMemberId: String,
    rightMemberId: String,
    leftSource: SourceType,
    rightSource: SourceType,
    featureSetVersion: String,
    features: Map[String, Double]
)

object PairObservation:
  given ReadWriter[PairObservation] = macroRW

/** One subject of an exact-identifier join key. */
@allowUnknownKeys(false)
final case class JoinSubject(
    subjectType: LinkSubjectType,
    subjectId: String,
    sourceDataset: SourceType,
    linkId: String
)

object JoinSubject:
  given ReadWriter[JoinSubject] = macroRW

/**
 * An exact-identifier join key (`IdentifierLink.joinKey`) with every subject that carries it.
 * Subjects are sorted and distinct.
 */
@allowUnknownKeys(false)
final case class IdentifierJoinKey(
    schemaVersion: String,
    joinKey: String,
    kind: IdentifierKind,
    subjectCount: Int,
    subjects: Vector[JoinSubject]
)

object IdentifierJoinKey:
  given ReadWriter[IdentifierJoinKey] = macroRW

/** A subject with more than one distinct value for a single-valued identifier kind. */
@allowUnknownKeys(false)
final case class IdentifierConflict(
    schemaVersion: String,
    subjectType: LinkSubjectType,
    subjectId: String,
    kind: IdentifierKind,
    normalizedValues: Vector[String],
    linkIds: Vector[String]
)

object IdentifierConflict:
  given ReadWriter[IdentifierConflict] = macroRW

/** A team above `hadoop.teams.oversize-team-threshold`: counted and reported, still expanded. */
@allowUnknownKeys(false)
final case class OversizeTeamReport(
    schemaVersion: String,
    workId: String,
    source: SourceType,
    sourceRecordId: String,
    teamSize: Int,
    expectedPairCount: Long,
    emittedPairCount: Long,
    threshold: Int
)

object OversizeTeamReport:
  given ReadWriter[OversizeTeamReport] = macroRW

/** A per-task maximum (Hadoop counters only sum). The driver keeps the largest per `stat`. */
@allowUnknownKeys(false)
final case class StatRecord(schemaVersion: String, stat: String, value: Long, ref: String)

object StatRecord:
  given ReadWriter[StatRecord] = macroRW

  val MaxTeamSize: String         = "MAX_TEAM_SIZE"
  val MaxPairExpansion: String    = "MAX_PAIR_EXPANSION"
  val MaxBlockBeforeSplit: String = "MAX_BLOCK_BEFORE_SPLIT"
  val MaxBlockAfterSplit: String  = "MAX_BLOCK_AFTER_SPLIT"

  /** Larger value wins; ties go to the ordinally smaller reference, so the result is stable. */
  def better(a: StatRecord, b: StatRecord): StatRecord =
    if a.value != b.value then (if a.value > b.value then a else b)
    else if a.ref.compareTo(b.ref) <= 0 then a
    else b

/** A task-local running maximum. Each task owns its instance; nothing is shared across tasks. */
final class StatMax(stat: String):
  private var best: Option[StatRecord]      = None
  def offer(value: Long, ref: String): Unit =
    val r = StatRecord(InternalSchemas.Stat, stat, value, ref)
    best = Some(best.fold(r)(StatRecord.better(_, r)))
  def result: Option[StatRecord] = best
