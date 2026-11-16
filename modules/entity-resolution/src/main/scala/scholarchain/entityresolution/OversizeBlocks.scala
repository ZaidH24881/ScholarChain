package scholarchain.entityresolution

import scholarchain.core.config.{HadoopConfig, OversizeBlockPolicy}

/**
 * One block, or one sub-block of a split block, ready for pairwise comparison.
 *
 * @param key
 *   the block key; for a sub-block, `<blockKey>#<index>/<count>` (1-based index)
 * @param parentKey
 *   the original block key
 * @param index
 *   1-based sub-block index (1 for an unsplit block)
 * @param count
 *   number of sub-blocks the parent was split into (1 for an unsplit block)
 * @param members
 *   members sorted by member ID (ordinal)
 */
final case class SubBlock[A](
    key: String,
    parentKey: String,
    index: Int,
    count: Int,
    members: Vector[A]
)

/**
 * Result of [[OversizeBlocks.partition]].
 *
 * @param blocks
 *   the sub-blocks, in index order; exactly one when the block was within the limit
 * @param oversize
 *   true when the block held more than `maxBlockSize` members
 * @param memberCount
 *   members of the original block
 * @param comparedPairCount
 *   pairs inside the sub-blocks: the sum of `s * (s - 1) / 2` over sub-block sizes `s`
 * @param uncomparedPairCount
 *   pairs of the original block that fall across sub-blocks and so are never compared in this
 *   block; the producing job counts them, so the loss is visible, never silent
 */
final case class BlockPartition[A](
    blocks: Vector[SubBlock[A]],
    oversize: Boolean,
    memberCount: Int,
    comparedPairCount: Long,
    uncomparedPairCount: Long
)

/** Why a block could not be partitioned. */
enum BlockingError(val code: String, val message: String):
  case InvalidMaxBlockSize(value: Int)
      extends BlockingError(
        "INVALID_MAX_BLOCK_SIZE",
        s"max-block-size must be in [2, ${HadoopConfig.MaxBlockSizeLimit}], was $value"
      )
  case DuplicateMemberId(memberId: String)
      extends BlockingError(
        "DUPLICATE_MEMBER_ID",
        s"block holds member ID '$memberId' more than once"
      )
  case MissingMemberId
      extends BlockingError("MISSING_MEMBER_ID", "a block member has a null or blank member ID")
  case UnsupportedPolicy(policy: OversizeBlockPolicy)
      extends BlockingError(
        "UNSUPPORTED_OVERSIZE_POLICY",
        s"oversize-block policy ${policy.wire} is not supported by entity resolution; it is " +
          "deferred to match-policy review (rulings-04 item 4). Configure SPLIT."
      )

/**
 * Deterministic oversize-block handling.
 *
 * `SPLIT`: members are sorted by member ID (ordinal `String.compareTo`). A block of `n <= max`
 * members is returned unchanged as one sub-block with the original key. A block of `n > max`
 * members is cut into `k = ceil(n / max)` contiguous runs of that sorted order whose sizes differ
 * by at most one (the first `n mod k` runs hold one extra member), so every sub-block holds at most
 * `max` members and the split is balanced. The result depends only on the set of members, never on
 * input order.
 *
 * `TRUNCATE` is not supported: it always returns [[BlockingError.UnsupportedPolicy]], for blocks of
 * any size, so a job configured with it fails on its first block instead of silently switching
 * behavior when a block first becomes oversize. Dropping members from comparison would remove
 * candidate pairs without a decision record; whether that is acceptable is a match-policy question
 * deferred by `docs/agent-runs/phase-04/rulings-04.md` item 4. Use [[supports]] to fail fast at job
 * setup.
 */
object OversizeBlocks:

  /** Separator between the parent key and the sub-block suffix. */
  val SubBlockSeparator: String = "#"

  def supports(policy: OversizeBlockPolicy): Boolean = policy == OversizeBlockPolicy.Split

  /** Check `maxBlockSize` and the policy before a job starts. */
  def validate(maxBlockSize: Int, policy: OversizeBlockPolicy): Either[BlockingError, Unit] =
    if maxBlockSize < 2 || maxBlockSize > HadoopConfig.MaxBlockSizeLimit then
      Left(BlockingError.InvalidMaxBlockSize(maxBlockSize))
    else if !supports(policy) then Left(BlockingError.UnsupportedPolicy(policy))
    else Right(())

  private def pairs(n: Int): Long = if n < 2 then 0L else n.toLong * (n.toLong - 1L) / 2L

  def subBlockKey(parentKey: String, index: Int, count: Int): String =
    s"$parentKey$SubBlockSeparator$index/$count"

  def partition[A](
      blockKey: String,
      members: Seq[A],
      memberId: A => String,
      maxBlockSize: Int,
      policy: OversizeBlockPolicy
  ): Either[BlockingError, BlockPartition[A]] =
    validate(maxBlockSize, policy).flatMap { _ =>
      val keyed = members.toVector.map(m => (Option(memberId(m)).map(_.trim).getOrElse(""), m))
      if keyed.exists(_._1.isEmpty) then Left(BlockingError.MissingMemberId)
      else
        val sorted = keyed.sortBy(_._1)
        val dup    = sorted.iterator.sliding(2).collectFirst {
          case Seq((x, _), (y, _)) if x == y => x
        }
        dup match
          case Some(id) => Left(BlockingError.DuplicateMemberId(id))
          case None     =>
            val ordered = sorted.map(_._2)
            val n       = ordered.size
            if n <= maxBlockSize then
              Right(
                BlockPartition(
                  Vector(SubBlock(blockKey, blockKey, 1, 1, ordered)),
                  false,
                  n,
                  pairs(n),
                  0L
                )
              )
            else
              val k      = (n + maxBlockSize - 1) / maxBlockSize
              val base   = n / k
              val extra  = n % k
              val sizes  = Vector.tabulate(k)(i => if i < extra then base + 1 else base)
              val starts = sizes.scanLeft(0)(_ + _)
              val blocks = Vector.tabulate(k) { i =>
                SubBlock(
                  subBlockKey(blockKey, i + 1, k),
                  blockKey,
                  i + 1,
                  k,
                  ordered.slice(starts(i), starts(i + 1))
                )
              }
              val compared = sizes.map(pairs).sum
              Right(BlockPartition(blocks, true, n, compared, pairs(n) - compared))
    }
