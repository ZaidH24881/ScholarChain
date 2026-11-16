package scholarchain.hadoop.features

import scholarchain.core.*
import scholarchain.entityresolution.{MentionContext, ResearcherFeatures, WorkFeatures}
import scholarchain.hadoop.*

/**
 * Candidate feature construction (J05) as pure functions. Features come only from the
 * entity-resolution feature functions `ResearcherFeatures.compute` and `WorkFeatures.compute`, and
 * `featureSetVersion` is their `FeatureSetVersion`. No decision is made: the output is a
 * [[MatchCandidate]] for entity resolution to score.
 *
 * Features are computed where both members are at hand, in the map phase, once per pair
 * observation; a [[PairObservation]] then carries only the member IDs, sources, and features. The
 * reducer keeps the observation with the smallest `(leftMemberId, rightMemberId)`, which is the
 * observation whose members the pre-streaming reducer computed the features from, so candidates are
 * unchanged.
 */
object CandidateFeatures:

  private def context(m: BlockMember): MentionContext =
    val mm = m.mention.getOrElse(
      throw new IllegalStateException(s"mention member ${m.memberId} has no mention")
    )
    MentionContext(mm.mention, mm.coauthorNames, mm.year, mm.venueId)

  private def work(m: BlockMember): WorkRecord =
    m.work.getOrElse(throw new IllegalStateException(s"work member ${m.memberId} has no work"))

  /** Entity-resolution features and feature-set version of an ordered member pair. */
  def features(left: BlockMember, right: BlockMember): (Map[String, Double], String) =
    left.entityType match
      case MatchEntityType.AuthorMention =>
        (
          ResearcherFeatures.compute(context(left), context(right)),
          ResearcherFeatures.FeatureSetVersion
        )
      case MatchEntityType.Work =>
        (WorkFeatures.compute(work(left), work(right)), WorkFeatures.FeatureSetVersion)

  /** The observation of `l` and `r` (`l.entityId < r.entityId`) in block `parentKey`. */
  def observation(parentKey: String, l: BlockMember, r: BlockMember): PairObservation =
    val (fs, version) = features(l, r)
    PairObservation(
      InternalSchemas.PairObservation,
      l.entityType,
      parentKey,
      l.entityId,
      r.entityId,
      l.memberId,
      r.memberId,
      l.source,
      r.source,
      version,
      fs
    )

  /**
   * Within-block pairs of one candidate block, each ordered so that `leftId < rightId`, produced
   * lazily one at a time. A pair of two members with the same entity ID is `Left`.
   */
  def pairs(block: CandidateBlock): Iterator[Either[BlockMember, PairObservation]] =
    val ms = block.members
    for
      i <- (0 until ms.size).iterator
      j <- (i + 1 until ms.size).iterator
    yield
      val (a, b) = (ms(i), ms(j))
      if a.entityId == b.entityId then Left(a)
      else
        val (l, r) = if a.entityId.compareTo(b.entityId) < 0 then (a, b) else (b, a)
        Right(observation(block.parentKey, l, r))

  def mapKey(p: PairObservation): String =
    s"${p.entityType.wire}\t${p.leftId}\t${p.rightId}"

  /**
   * The observations of one pair, consumed one at a time: holds the observation with the smallest
   * `(leftMemberId, rightMemberId, parentKey)` and the distinct block keys, never the list of
   * observations. The result does not depend on arrival order.
   */
  final class Accumulator:
    private var chosen: PairObservation = null
    private val keys                    = scala.collection.mutable.TreeSet.empty[String]
    private var n                       = 0L

    def count: Long = n

    private def rank(o: PairObservation): (String, String, String) =
      (o.leftMemberId, o.rightMemberId, o.parentKey)

    def add(o: PairObservation): Unit =
      if chosen != null && mapKey(o) != mapKey(chosen) then
        throw new IllegalStateException(
          s"pair observation ${mapKey(o)} mixed with ${mapKey(chosen)}"
        )
      n += 1
      keys += o.parentKey
      if chosen == null || Ordering[(String, String, String)].lt(rank(o), rank(chosen)) then
        chosen = o

    /** The candidate; `blockKeys` is the sorted, distinct set of blocks the pair was found in. */
    def result(settings: TaskSettings): MatchCandidate =
      require(chosen != null, "a candidate needs at least one observation")
      val policy = settings.policyVersion
      val id     = MatchCandidateId
        .derive(chosen.entityType, chosen.leftId, chosen.rightId, chosen.featureSetVersion, policy)
        .fold(m => throw new IllegalStateException(m), identity)
      MatchCandidate(
        RecordKind.MatchCandidate.current,
        id,
        chosen.entityType,
        chosen.leftId,
        chosen.rightId,
        chosen.leftSource,
        chosen.rightSource,
        keys.toVector,
        chosen.features,
        chosen.featureSetVersion,
        Provenance(
          SourceType.ScholarChain,
          settings.snapshotTag,
          id,
          settings.runId,
          Some(policy),
          None,
          RecordKind.MatchCandidate.current
        )
      )

  /** Build the candidate for every observation of one pair (see [[Accumulator]]). */
  def candidate(observations: Seq[PairObservation], settings: TaskSettings): MatchCandidate =
    require(observations.nonEmpty, "a candidate needs at least one observation")
    val acc = new Accumulator
    observations.foreach(acc.add)
    acc.result(settings)
