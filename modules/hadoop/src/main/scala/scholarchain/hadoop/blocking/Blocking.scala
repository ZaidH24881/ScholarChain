package scholarchain.hadoop.blocking

import scholarchain.core.*
import scholarchain.core.config.BlockingConfig
import scholarchain.entityresolution.{
  BlockPartition,
  BlockingError,
  MentionContext,
  OversizeBlocks,
  ResearcherBlocking,
  SubBlock,
  WorkBlocking
}
import scholarchain.hadoop.*

/**
 * Blocking (J04) as pure functions. Block keys come only from the entity-resolution key functions:
 * `ResearcherBlocking.keysByMention` for author mentions and `WorkBlocking.keys` for works. Mention
 * context comes from `MentionContext.fromWork`. Nothing here defines a key.
 */
object Blocking:

  /** Map-output key of one block: entity type and rendered blocking key. */
  def mapKey(entityType: MatchEntityType, blockKey: String): String =
    s"${entityType.wire}\t$blockKey"

  def parseMapKey(key: String): (MatchEntityType, String) =
    key.split("\t", 2) match
      case Array(t, k) =>
        (MatchEntityType.fromWire(t).fold(m => throw new IllegalArgumentException(m), identity), k)
      case _ => throw new IllegalArgumentException(s"malformed blocking map key '$key'")

  def workMember(w: WorkRecord): BlockMember =
    BlockMember(
      InternalSchemas.BlockMember,
      MatchEntityType.Work,
      s"${w.source.wire}|${w.sourceRecordId}",
      w.workId,
      w.source,
      None,
      Some(w)
    )

  def mentionMember(w: WorkRecord, m: AuthorMention): BlockMember =
    val c = MentionContext.fromWork(w, m)
    BlockMember(
      InternalSchemas.BlockMember,
      MatchEntityType.AuthorMention,
      m.mentionId,
      m.mentionId,
      m.provenance.sourceDataset,
      Some(MentionMember(c.mention, c.coauthorNames, c.year, c.venueId)),
      None
    )

  /** Every (block key, member) of one work, and the members that got no key at all. */
  final case class Emission(
      pairs: Vector[(MatchEntityType, String, BlockMember)],
      workWithoutKey: Boolean,
      mentionsWithoutKey: Int
  )

  def emissions(w: WorkRecord): Emission =
    val workKeys     = WorkBlocking.keys(w)
    val wm           = workMember(w)
    val byWork       = workKeys.map(k => (MatchEntityType.Work, k, wm))
    val byMention    = ResearcherBlocking.keysByMention(w)
    val mentionPairs = w.authors.flatMap { m =>
      val mm = mentionMember(w, m)
      byMention
        .getOrElse(m.mentionId, Vector.empty)
        .map(k => (MatchEntityType.AuthorMention, k, mm))
    }
    val without = w.authors.count(m => byMention.getOrElse(m.mentionId, Vector.empty).isEmpty)
    Emission(byWork ++ mentionPairs, workKeys.isEmpty, without)

  /**
   * Partition one whole, in-memory block with the entity-resolution oversize policy. J04 does not
   * call this (it streams with [[StreamingSplit]]); it is the reference that [[StreamingSplit]] is
   * tested against. A `BlockingError` (for example `UNSUPPORTED_OVERSIZE_POLICY` for `TRUNCATE`)
   * fails the task; there is no fallback.
   */
  def partition(
      entityType: MatchEntityType,
      blockKey: String,
      members: Vector[BlockMember],
      cfg: BlockingConfig
  ): (BlockPartition[BlockMember], Vector[CandidateBlock]) =
    OversizeBlocks.partition(
      blockKey,
      members,
      _.memberId,
      cfg.maxBlockSize,
      cfg.oversizePolicy
    ) match
      case Left(err) =>
        throw new IllegalStateException(
          s"blocking failed for '$blockKey': ${err.code}: ${err.message}"
        )
      case Right(p) =>
        val blocks = p.blocks.filter(_.members.size >= 2).map { s =>
          CandidateBlock(
            InternalSchemas.CandidateBlock,
            entityType,
            s.key,
            s.parentKey,
            s.index,
            s.count,
            p.memberCount,
            s.members
          )
        }
        (p, blocks)

  def candidateBlock(
      entityType: MatchEntityType,
      plan: SplitPlan,
      s: SubBlock[BlockMember]
  ): CandidateBlock =
    CandidateBlock(
      InternalSchemas.CandidateBlock,
      entityType,
      s.key,
      s.parentKey,
      s.index,
      s.count,
      plan.memberCount,
      s.members
    )

/**
 * The sizes and keys of the sub-blocks of one block of `memberCount` members under SPLIT, known
 * before any member is read: the arithmetic of `OversizeBlocks.partition` (entity resolution)
 * without the members. A block of `n <= maxBlockSize` members is one sub-block with the block's own
 * key; a larger block is cut into `k = ceil(n / maxBlockSize)` contiguous runs of the member-ID
 * order, the first `n mod k` of them one member larger, keyed with `OversizeBlocks.subBlockKey`.
 * `BlockingAndFeaturesSuite` checks that this plan and [[StreamingSplit]] give exactly the
 * sub-blocks of `OversizeBlocks.partition` for every block size and limit it tries, so the two
 * cannot drift apart unnoticed.
 */
final case class SplitPlan(parentKey: String, memberCount: Int, maxBlockSize: Int):
  require(memberCount >= 0, "memberCount must be >= 0")
  require(maxBlockSize >= 2, "maxBlockSize must be >= 2")

  val oversize: Boolean = memberCount > maxBlockSize

  /** Number of sub-blocks. */
  val count: Int =
    if !oversize then 1 else ((memberCount.toLong + maxBlockSize - 1) / maxBlockSize).toInt

  private val base  = memberCount / count
  private val extra = memberCount % count

  /** Size of sub-block `i` (0-based). */
  def size(i: Int): Int = if i < extra then base + 1 else base

  /** Key of sub-block `i` (0-based). */
  def key(i: Int): String =
    if !oversize then parentKey else OversizeBlocks.subBlockKey(parentKey, i + 1, count)

  private def pairs(n: Long): Long = if n < 2 then 0L else n * (n - 1L) / 2L

  val comparedPairCount: Long =
    extra.toLong * pairs(base + 1L) + (count - extra).toLong * pairs(base.toLong)

  val uncomparedPairCount: Long = pairs(memberCount.toLong) - comparedPairCount

object SplitPlan:
  /**
   * The plan for one block under the configured policy; a `BlockingError` from
   * `OversizeBlocks.validate` (an invalid limit or `TRUNCATE`) fails the task, with no fallback.
   */
  def of(blockKey: String, memberCount: Long, cfg: BlockingConfig): SplitPlan =
    OversizeBlocks.validate(cfg.maxBlockSize, cfg.oversizePolicy) match
      case Left(err) =>
        throw new IllegalStateException(
          s"blocking failed for '$blockKey': ${err.code}: ${err.message}"
        )
      case Right(_) =>
        if memberCount > Int.MaxValue then
          throw new IllegalStateException(s"block '$blockKey' has $memberCount members")
        SplitPlan(blockKey, memberCount.toInt, cfg.maxBlockSize)

/**
 * Cuts one block into the sub-blocks of its [[SplitPlan]] while its members arrive one at a time in
 * ascending member-ID order (ordinal `String.compareTo`, as `OversizeBlocks.partition` sorts). Only
 * the sub-block being filled is held, never the whole block. A blank member ID or a repeated one
 * fails with the entity-resolution `BlockingError` that `OversizeBlocks.partition` gives; a member
 * out of order or a count that differs from the plan fails too.
 *
 * One instance per block, used by one reducer task; nothing is shared.
 */
final class StreamingSplit[A](val plan: SplitPlan):
  private val buffer                     = scala.collection.mutable.ArrayBuffer.empty[A]
  private var index                      = 0
  private var seen                       = 0
  private var previous: String           = null
  private def fail(msg: String): Nothing =
    throw new IllegalStateException(s"blocking failed for '${plan.parentKey}': $msg")

  /** Add the next member; returns the sub-block it completed, if any. */
  def add(memberId: String, member: A): Option[SubBlock[A]] =
    val id = Option(memberId).map(_.trim).getOrElse("")
    if id.isEmpty then
      val e = BlockingError.MissingMemberId
      fail(s"${e.code}: ${e.message}")
    if previous != null then
      val c = id.compareTo(previous)
      if c == 0 then
        val e = BlockingError.DuplicateMemberId(id)
        fail(s"${e.code}: ${e.message}")
      if c < 0 then fail(s"member '$id' arrived after '$previous'; members must be sorted")
    if seen >= plan.memberCount then fail(s"more than the ${plan.memberCount} counted members")
    previous = id
    seen += 1
    buffer += member
    if buffer.size == plan.size(index) then
      val s = SubBlock(plan.key(index), plan.parentKey, index + 1, plan.count, buffer.toVector)
      buffer.clear()
      index += 1
      Some(s)
    else None

  /** Check that every counted member arrived. */
  def finish(): Unit =
    if seen != plan.memberCount || buffer.nonEmpty then
      fail(s"received $seen of ${plan.memberCount} counted members")

/**
 * The J04 map-output key: `<entityType>\t<blockKey>` (the group, which alone decides the partition
 * and the reduce call), then [[Separator]] (U+0000), then a tag and the member ID.
 *
 *   - Tag [[CountTag]] with no member ID: a count marker, value the number of members it stands for
 *     (summed by the combiner). It sorts before every member of its block, so the reducer knows the
 *     block size, and so its [[SplitPlan]], before the first member arrives.
 *   - Tag [[MemberTag]] followed by the trimmed member ID: one member, value its [[BlockMember]].
 *
 * Group order is the UTF-8 byte order of the group (the order of the pre-streaming `Text` key, so
 * blocks reach reducers and part files in the same order as before); within a group, the rest is
 * compared as a `String` (ordinal `compareTo`), the member order of `OversizeBlocks.partition`. A
 * group that contains U+0000 is refused, so the first U+0000 always ends the group.
 */
object BlockSortKey:
  val Separator: Char = 0.toChar
  val CountTag: Char  = '0'
  val MemberTag: Char = '1'

  private def checked(group: String): String =
    if group.indexOf(Separator) >= 0 then
      throw new IllegalStateException(s"block key '${group.replace(Separator, '?')}' holds U+0000")
    group

  def count(group: String): String = s"${checked(group)}$Separator$CountTag"

  def member(group: String, memberId: String): String =
    s"${checked(group)}$Separator$MemberTag${Option(memberId).map(_.trim).getOrElse("")}"

  /** (group, tag, member ID) of a key built by [[count]] or [[member]]. */
  def parse(key: String): (String, Char, String) =
    val i = key.indexOf(Separator)
    if i < 0 || i + 1 >= key.length then
      throw new IllegalArgumentException(s"malformed blocking sort key '$key'")
    (key.substring(0, i), key.charAt(i + 1), key.substring(i + 2))

  /** End of the group in serialized key bytes: the first 0 byte, else the end. */
  def groupEnd(b: Array[Byte], start: Int, length: Int): Int =
    var i   = start
    val end = start + length
    while i < end && b(i) != 0 do i += 1
    i

  /**
   * Compare two serialized key bodies (UTF-8, without the `Text` length prefix): the groups by
   * unsigned bytes, then, unless `groupOnly`, the rest as strings.
   */
  def compare(
      b1: Array[Byte],
      s1: Int,
      l1: Int,
      b2: Array[Byte],
      s2: Int,
      l2: Int,
      groupOnly: Boolean
  ): Int =
    val g1 = groupEnd(b1, s1, l1)
    val g2 = groupEnd(b2, s2, l2)
    val c  = java.util.Arrays.compareUnsigned(b1, s1, g1, b2, s2, g2)
    if c != 0 || groupOnly then c
    else
      def rest(b: Array[Byte], g: Int, s: Int, l: Int): String =
        if g >= s + l then ""
        else new String(b, g + 1, s + l - g - 1, java.nio.charset.StandardCharsets.UTF_8)
      rest(b1, g1, s1, l1).compareTo(rest(b2, g2, s2, l2))
