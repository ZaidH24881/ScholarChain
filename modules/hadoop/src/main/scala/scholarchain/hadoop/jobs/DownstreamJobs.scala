package scholarchain.hadoop.jobs

import java.util.zip.CRC32
import org.apache.hadoop.io.{
  LongWritable,
  Text,
  WritableComparable,
  WritableComparator,
  WritableUtils
}
import org.apache.hadoop.mapreduce.{Mapper, Partitioner, Reducer, TaskInputOutputContext}
import scala.jdk.CollectionConverters.*
import scholarchain.core.*
import scholarchain.hadoop.*
import scholarchain.hadoop.blocking.{Blocking, BlockSortKey, SplitPlan, StreamingSplit}
import scholarchain.hadoop.features.CandidateFeatures
import scholarchain.hadoop.identifiers.IdentifierConsolidation
import scholarchain.hadoop.teams.TeamExpansion

/** Task-local wiring of the downstream jobs. */
private[jobs] final class TaskWiring(ctx: TaskInputOutputContext[?, ?, Text, Text]):
  val settings: TaskSettings = TaskSettings.read(ctx.getConfiguration)
  val counters               = new HadoopCounterSink(ctx)
  counters.init()
  val out       = new RecordOutput(ctx)
  private val k = new Text()
  private val v = new Text()

  def emit(key: String, value: String): Unit =
    k.set(key)
    v.set(value)
    ctx.write(k, v)

  def writeStats(stats: Iterable[StatMax]): Unit =
    stats.flatMap(_.result).foreach(s => out.write(Dirs.Stats, Codec.encode(s)))

/** Sorted, distinct string values of one reduce key, so reducers never depend on arrival order. */
private[jobs] object Values:
  def sorted(values: java.lang.Iterable[Text]): Vector[String] =
    values.asScala.map(_.toString).toVector.sorted

// ---------------------------------------------------------------------------------------------
// J03 identifier extraction and join preparation
// ---------------------------------------------------------------------------------------------

/**
 * J03 mapper. Input: identifier observations (`IdentifierLink` JSON) from J01 and J02. Output: each
 * observation three times, keyed `L\t<linkId>`, `J\t<joinKey>`, and
 * `S\t<subjectType>\t<subjectId>\t<kind>`.
 */
class IdentifierMapper extends Mapper[LongWritable, Text, Text, Text]:
  private var t: TaskWiring = scala.compiletime.uninitialized

  override def setup(context: Mapper[LongWritable, Text, Text, Text]#Context): Unit =
    t = new TaskWiring(context)

  override def map(
      key: LongWritable,
      line: Text,
      context: Mapper[LongWritable, Text, Text, Text]#Context
  ): Unit =
    val s = line.toString
    t.counters.pipeline(Counters.Input)
    val l = Codec.decode[IdentifierLink](s, "identifier observation")
    IdentifierConsolidation.keysOf(l).foreach(t.emit(_, s))

  override def cleanup(context: Mapper[LongWritable, Text, Text, Text]#Context): Unit =
    t.out.close()

/**
 * J03 reducer. `L` keys: one [[IdentifierLink]] per link ID with the smallest `rawValue`; the other
 * observations are collapsed and counted (`DUPLICATE_RECORDS` and
 * `SAME_RECORD_DUPLICATES_COLLAPSED`). `J` keys: one [[IdentifierJoinKey]] (exact-identifier key)
 * with its distinct subjects. `S` keys: an [[IdentifierConflict]] when a single-valued kind has
 * more than one value on one subject (`CONFLICT_RECORDS`).
 */
class IdentifierReducer extends Reducer[Text, Text, Text, Text]:
  private var t: TaskWiring = scala.compiletime.uninitialized

  override def setup(context: Reducer[Text, Text, Text, Text]#Context): Unit = t = new TaskWiring(
    context
  )

  override def reduce(
      key: Text,
      values: java.lang.Iterable[Text],
      context: Reducer[Text, Text, Text, Text]#Context
  ): Unit =
    val links = Values.sorted(values).map(Codec.decode[IdentifierLink](_, "identifier observation"))
    key.toString.take(2) match
      case "L\t" =>
        val (link, collapsed) = IdentifierConsolidation.collapse(links)
        t.out.write(Dirs.IdentifierLinks, Codec.encode(link))
        t.counters.pipeline(Counters.Accepted)
        t.counters.pipeline(Counters.Duplicate, collapsed.toLong)
        t.counters.detail("SAME_RECORD_DUPLICATES_COLLAPSED", collapsed.toLong)
        // Each observation reaches exactly one L key, so its outcome is decided here.
        t.counters.outcome(Counters.Outcome.Accepted)
        t.counters.outcome(Counters.Outcome.Duplicate, collapsed.toLong)
      case "J\t" =>
        val jk = IdentifierConsolidation.joinKey(links.distinctBy(_.linkId))
        t.out.write(Dirs.JoinKeys, Codec.encode(jk))
        t.counters.detail("JOIN_KEYS")
        if jk.subjectCount > 1 then t.counters.detail("JOIN_KEYS_SHARED_BY_SUBJECTS")
      case "S\t" =>
        IdentifierConsolidation.conflict(links.distinctBy(_.linkId)).foreach { c =>
          t.out.write(Dirs.Conflicts, Codec.encode(c))
          t.counters.pipeline(Counters.Conflict)
          t.counters.detail(s"CONFLICT_${c.subjectType.wire}_${c.kind.wire}")
        }
      case other => throw new IllegalStateException(s"unexpected identifier key prefix '$other'")

  override def cleanup(context: Reducer[Text, Text, Text, Text]#Context): Unit = t.out.close()

// ---------------------------------------------------------------------------------------------
// J04 researcher and work blocking
// ---------------------------------------------------------------------------------------------

/**
 * J04 mapper. Input: works (`WorkRecord` JSON). Output, once per key from
 * `ResearcherBlocking.keysByMention` (each author mention) and `WorkBlocking.keys` (the work), two
 * records whose keys follow [[BlockSortKey]] over the group `<entityType>\t<blocking key>`:
 *
 *   - key `<group>U+0000 1<memberId>`, value the [[BlockMember]];
 *   - key `<group>U+0000 0`, value `1` (a count marker, summed by [[BlockCountCombiner]]).
 *
 * A work or mention with no key is counted as `MISSING_KEY`. Outcome per input work: ACCEPTED when
 * it emitted at least one block membership, OUT_OF_SCOPE when neither the work nor any of its
 * mentions has a blocking key.
 */
class BlockingMapper extends Mapper[LongWritable, Text, Text, Text]:
  private var t: TaskWiring = scala.compiletime.uninitialized

  override def setup(context: Mapper[LongWritable, Text, Text, Text]#Context): Unit = t =
    new TaskWiring(context)

  override def map(
      key: LongWritable,
      line: Text,
      context: Mapper[LongWritable, Text, Text, Text]#Context
  ): Unit =
    t.counters.pipeline(Counters.Input)
    val w       = Codec.decode[WorkRecord](line.toString, "work")
    val e       = Blocking.emissions(w)
    val encoded = scala.collection.mutable.HashMap.empty[String, String]
    e.pairs.foreach { (tpe, k, m) =>
      val json  = encoded.getOrElseUpdate(m.memberId, Codec.encode(m))
      val group = Blocking.mapKey(tpe, k)
      t.emit(BlockSortKey.member(group, m.memberId), json)
      t.emit(BlockSortKey.count(group), "1")
      t.counters.detail(s"BLOCK_KEY_EMISSIONS_${tpe.wire}")
    }
    t.counters.outcome(
      if e.pairs.nonEmpty then Counters.Outcome.Accepted else Counters.Outcome.OutOfScope
    )
    if e.workWithoutKey then
      t.counters.pipeline(Counters.MissingKey)
      t.counters.detail("WORK_WITHOUT_BLOCKING_KEY")
    if e.mentionsWithoutKey > 0 then
      t.counters.pipeline(Counters.MissingKey, e.mentionsWithoutKey.toLong)
      t.counters.detail("MENTION_WITHOUT_BLOCKING_KEY", e.mentionsWithoutKey.toLong)

  override def cleanup(context: Mapper[LongWritable, Text, Text, Text]#Context): Unit =
    t.out.close()

/**
 * J04 partitioner: CRC-32 of the group bytes of a [[BlockSortKey]] (up to the first 0 byte) modulo
 * the reducer count. The group is the pre-streaming map key, so every block goes to the same
 * reducer as before, and all records of one block (its count markers and members) meet there.
 */
class BlockGroupPartitioner extends Partitioner[Text, Text]:
  def getPartition(key: Text, value: Text, numPartitions: Int): Int =
    val b   = key.getBytes
    val end = BlockSortKey.groupEnd(b, 0, key.getLength)
    val crc = new CRC32()
    crc.update(b, 0, end)
    (crc.getValue % numPartitions.toLong).toInt

/** Raw comparison of serialized `Text` [[BlockSortKey]]s (the `Text` length prefix skipped). */
private[jobs] object BlockKeyBytes:
  def compare(
      b1: Array[Byte],
      s1: Int,
      l1: Int,
      b2: Array[Byte],
      s2: Int,
      l2: Int,
      groupOnly: Boolean
  ): Int =
    val n1 = WritableUtils.decodeVIntSize(b1(s1))
    val n2 = WritableUtils.decodeVIntSize(b2(s2))
    BlockSortKey.compare(b1, s1 + n1, l1 - n1, b2, s2 + n2, l2 - n2, groupOnly)

  def compare(a: Text, b: Text, groupOnly: Boolean): Int =
    BlockSortKey.compare(a.getBytes, 0, a.getLength, b.getBytes, 0, b.getLength, groupOnly)

/** J04 sort comparator: block group (bytes), then count markers, then members by member ID. */
class BlockSortComparator extends WritableComparator(classOf[Text], false):
  override def compare(
      b1: Array[Byte],
      s1: Int,
      l1: Int,
      b2: Array[Byte],
      s2: Int,
      l2: Int
  ): Int = BlockKeyBytes.compare(b1, s1, l1, b2, s2, l2, groupOnly = false)

  override def compare(a: WritableComparable[?], b: WritableComparable[?]): Int =
    BlockKeyBytes.compare(a.asInstanceOf[Text], b.asInstanceOf[Text], groupOnly = false)

/** J04 grouping comparator: one reduce call per block group. */
class BlockGroupingComparator extends WritableComparator(classOf[Text], false):
  override def compare(
      b1: Array[Byte],
      s1: Int,
      l1: Int,
      b2: Array[Byte],
      s2: Int,
      l2: Int
  ): Int = BlockKeyBytes.compare(b1, s1, l1, b2, s2, l2, groupOnly = true)

  override def compare(a: WritableComparable[?], b: WritableComparable[?]): Int =
    BlockKeyBytes.compare(a.asInstanceOf[Text], b.asInstanceOf[Text], groupOnly = true)

/**
 * J04 combiner: sums the count markers of one block (its calls are grouped by the full sort key, so
 * one call sees either the markers of one block or the copies of one member). Members pass through
 * unchanged. No counters: a combiner may run any number of times.
 */
class BlockCountCombiner extends Reducer[Text, Text, Text, Text]:
  private val out = new Text()

  override def reduce(
      key: Text,
      values: java.lang.Iterable[Text],
      context: Reducer[Text, Text, Text, Text]#Context
  ): Unit =
    val (_, tag, _) = BlockSortKey.parse(key.toString)
    if tag == BlockSortKey.CountTag then
      var n  = 0L
      val it = values.iterator()
      while it.hasNext do n += it.next().toString.toLong
      out.set(n.toString)
      context.write(key, out)
    else
      val it = values.iterator()
      while it.hasNext do context.write(key, it.next())

/**
 * J04 reducer, streaming. One call per block (grouping comparator); the values arrive sorted by
 * [[BlockSortComparator]]: first the count markers, whose sum is the block size `n`, then the
 * members in ascending member-ID order, one at a time (Hadoop updates `key` to each value's key).
 *
 * The block is partitioned under `hadoop.blocking` by a [[SplitPlan]] made from `n` before the
 * first member is read, with the SPLIT semantics of `OversizeBlocks.partition`: a block above
 * `max-block-size` is split deterministically into contiguous runs of the sorted member IDs and
 * counted as `OVERSIZE_BLOCKS`, with the compared and uncompared pair counts reported. Members are
 * cut into sub-blocks by [[StreamingSplit]] as they arrive; each sub-block with at least two
 * members is written as a [[CandidateBlock]] (a candidate identity group) as soon as it is
 * complete.
 *
 * Memory: one sub-block (at most `max-block-size` decoded members), never the whole block.
 * Task-local maxima of the block size before and after splitting go to `stats`.
 */
class BlockingReducer extends Reducer[Text, Text, Text, Text]:
  private var t: TaskWiring = scala.compiletime.uninitialized
  private val before        = new StatMax(StatRecord.MaxBlockBeforeSplit)
  private val after         = new StatMax(StatRecord.MaxBlockAfterSplit)

  override def setup(context: Reducer[Text, Text, Text, Text]#Context): Unit =
    t = new TaskWiring(context)
    scholarchain.entityresolution.OversizeBlocks
      .validate(t.settings.hadoop.blocking.maxBlockSize, t.settings.hadoop.blocking.oversizePolicy)
      .left
      .foreach(err => throw new IllegalStateException(s"${err.code}: ${err.message}"))

  override def reduce(
      key: Text,
      values: java.lang.Iterable[Text],
      context: Reducer[Text, Text, Text, Text]#Context
  ): Unit =
    val (group, _, _)                        = BlockSortKey.parse(key.toString)
    val (entityType, blockKey)               = Blocking.parseMapKey(group)
    val cfg                                  = t.settings.hadoop.blocking
    var counted                              = 0L
    var split: StreamingSplit[BlockMember]   = null
    def start(): StreamingSplit[BlockMember] =
      val plan = SplitPlan.of(blockKey, counted, cfg)
      t.counters.detail(s"BLOCKS_${entityType.wire}")
      t.counters.detail("BLOCK_MEMBERSHIPS", plan.memberCount.toLong)
      t.counters.detail("COMPARED_PAIRS", plan.comparedPairCount)
      t.counters.detail("UNCOMPARED_PAIRS_ACROSS_SUB_BLOCKS", plan.uncomparedPairCount)
      if plan.memberCount < 2 then t.counters.detail("SINGLETON_BLOCKS")
      if plan.oversize then
        t.counters.pipeline(Counters.OversizeBlocks)
        t.counters.detail("SUB_BLOCKS_FROM_SPLITS", plan.count.toLong)
      before.offer(plan.memberCount.toLong, s"${entityType.wire}\t$blockKey")
      new StreamingSplit[BlockMember](plan)
    val it = values.iterator()
    while it.hasNext do
      val v                  = it.next()
      val (_, tag, memberId) = BlockSortKey.parse(key.toString)
      if tag == BlockSortKey.CountTag then
        if split != null then
          throw new IllegalStateException(s"block '$blockKey': a count marker after a member")
        counted += v.toString.toLong
      else
        if split == null then split = start()
        val m = Codec.decode[BlockMember](v.toString, "block member")
        split.add(memberId, m).foreach { s =>
          after.offer(s.members.size.toLong, s"${entityType.wire}\t${s.key}")
          if s.members.size >= 2 then
            t.out.write(
              Dirs.CandidateBlocks,
              Codec.encode(Blocking.candidateBlock(entityType, split.plan, s))
            )
            t.counters.pipeline(Counters.Accepted)
        }
    if split == null then
      throw new IllegalStateException(s"block '$blockKey' has count markers but no member")
    split.finish()

  override def cleanup(context: Reducer[Text, Text, Text, Text]#Context): Unit =
    t.writeStats(Seq(before, after))
    t.out.close()

// ---------------------------------------------------------------------------------------------
// J05 candidate feature construction
// ---------------------------------------------------------------------------------------------

/**
 * J05 mapper. Input: candidate blocks (each at most `max-block-size` members, the one block this
 * call holds). Output: every within-block pair, key `<entityType>\t<leftId>\t<rightId>` (`leftId <
 * rightId`), value a compact [[PairObservation]] whose features are computed here with the
 * entity-resolution feature functions; the members themselves are not copied into it. Two work
 * records with the same work ID (an exact DOI or arXiv join) are not a candidate and are counted.
 * Outcome per input block: ACCEPTED when it gave at least one pair observation, OUT_OF_SCOPE when
 * every pair in it joined two members with the same entity ID.
 */
class CandidatePairMapper extends Mapper[LongWritable, Text, Text, Text]:
  private var t: TaskWiring = scala.compiletime.uninitialized

  override def setup(context: Mapper[LongWritable, Text, Text, Text]#Context): Unit = t =
    new TaskWiring(context)

  override def map(
      key: LongWritable,
      line: Text,
      context: Mapper[LongWritable, Text, Text, Text]#Context
  ): Unit =
    t.counters.pipeline(Counters.Input)
    val block    = Codec.decode[CandidateBlock](line.toString, "candidate block")
    var observed = false
    CandidateFeatures.pairs(block).foreach {
      case Left(_)  => t.counters.detail("SAME_ENTITY_ID_PAIRS_SKIPPED")
      case Right(p) =>
        t.emit(CandidateFeatures.mapKey(p), Codec.encode(p))
        t.counters.detail("PAIR_OBSERVATIONS")
        observed = true
    }
    t.counters.outcome(
      if observed then Counters.Outcome.Accepted else Counters.Outcome.OutOfScope
    )

  override def cleanup(context: Mapper[LongWritable, Text, Text, Text]#Context): Unit =
    t.out.close()

/**
 * J05 reducer, streaming. Key: one candidate pair; values: its observations in every block, read
 * one at a time into a [[CandidateFeatures.Accumulator]] (the observation with the smallest member
 * IDs so far, and the distinct block keys). Output: one validated [[MatchCandidate]] with the
 * entity-resolution features and the sorted blocking keys; observations beyond the first are
 * counted as `DUPLICATE_RECORDS`.
 */
class CandidateFeatureReducer extends Reducer[Text, Text, Text, Text]:
  private var t: TaskWiring = scala.compiletime.uninitialized

  override def setup(context: Reducer[Text, Text, Text, Text]#Context): Unit = t = new TaskWiring(
    context
  )

  override def reduce(
      key: Text,
      values: java.lang.Iterable[Text],
      context: Reducer[Text, Text, Text, Text]#Context
  ): Unit =
    val acc = new CandidateFeatures.Accumulator
    val it  = values.iterator()
    while it.hasNext do
      acc.add(Codec.decode[PairObservation](it.next().toString, "pair observation"))
    val c = acc.result(t.settings)
    Validation.validate(c) match
      case Left(errs) =>
        throw new IllegalStateException(
          s"match candidate ${c.candidateId} failed validation: ${errs.map(_.message).mkString("; ")}"
        )
      case Right(ok) =>
        t.out.write(Dirs.MatchCandidates, Codec.encode(ok))
        t.counters.pipeline(Counters.Accepted)
        t.counters.pipeline(Counters.Duplicate, acc.count - 1L)
        t.counters.detail(s"MATCH_CANDIDATES_${ok.entityType.wire}")

  override def cleanup(context: Reducer[Text, Text, Text, Text]#Context): Unit = t.out.close()

// ---------------------------------------------------------------------------------------------
// J06 publication team extraction and pair expansion
// ---------------------------------------------------------------------------------------------

/**
 * J06 mapper. Input: works. Output, per work: one [[MentionTeam]] (key
 * `T\t<workId>\t<source>\t<sourceRecordId>`), one [[AuthorPaperRecord]] per mention (key
 * `A\t<mentionId>\t<workId>`), and all `n * (n - 1) / 2` [[MentionPairCandidate]]s (key
 * `P\t<mentionA>\t<mentionB>`). Every pair is counted as `EMITTED_PAIRS`; the task fails if a
 * team's emitted count differs from its expected count. Teams above the oversize threshold are
 * counted as `OVERSIZE_TEAMS` and reported to `oversize-teams`, and are expanded in full like every
 * other team.
 */
class TeamExpansionMapper extends Mapper[LongWritable, Text, Text, Text]:
  private var t: TaskWiring = scala.compiletime.uninitialized
  private val maxTeam       = new StatMax(StatRecord.MaxTeamSize)
  private val maxPairs      = new StatMax(StatRecord.MaxPairExpansion)

  override def setup(context: Mapper[LongWritable, Text, Text, Text]#Context): Unit = t =
    new TaskWiring(context)

  private def checked[A](a: A, what: String)(using v: Validator[A]): A =
    Validation
      .validate(a)
      .fold(
        errs =>
          throw new IllegalStateException(
            s"$what failed validation: ${errs.map(_.message).mkString("; ")}"
          ),
        identity
      )

  override def map(
      key: LongWritable,
      line: Text,
      context: Mapper[LongWritable, Text, Text, Text]#Context
  ): Unit =
    t.counters.pipeline(Counters.Input)
    val w    = Codec.decode[WorkRecord](line.toString, "work")
    val s    = t.settings
    val team = checked(TeamExpansion.team(w, s), s"mention team of ${w.workId}")
    t.emit(TeamExpansion.teamKey(team), Codec.encode(team))
    TeamExpansion.authorPapers(w, s).foreach { a =>
      t.emit(
        TeamExpansion.authorPaperKey(a),
        Codec.encode(checked(a, s"author-paper ${a.mentionId}"))
      )
    }
    var emitted = 0L
    TeamExpansion.pairs(w, s).foreach { p =>
      t.emit(TeamExpansion.pairKey(p), Codec.encode(checked(p, s"pair of ${w.workId}")))
      emitted += 1
    }
    if emitted != team.expectedPairCount then
      throw new IllegalStateException(
        s"work ${w.workId}: emitted $emitted pairs, expected ${team.expectedPairCount}"
      )
    t.counters.pipeline(Counters.EmittedPairs, emitted)
    t.counters.detail("EXPECTED_PAIRS", team.expectedPairCount)
    t.counters.detail("TEAMS")
    if team.teamSize < 2 then t.counters.detail("TEAMS_WITHOUT_PAIRS")
    if TeamExpansion.isOversize(team.teamSize, s) then
      t.counters.pipeline(Counters.OversizeTeams)
      t.out.write(Dirs.OversizeTeams, Codec.encode(TeamExpansion.oversizeReport(w, emitted, s)))
    val ref = s"${w.workId}\t${w.source.wire}\t${w.sourceRecordId}"
    maxTeam.offer(team.teamSize.toLong, ref)
    maxPairs.offer(team.expectedPairCount, ref)

  override def cleanup(context: Mapper[LongWritable, Text, Text, Text]#Context): Unit =
    t.writeStats(Seq(maxTeam, maxPairs))
    t.out.close()

/**
 * J06 reducer: consolidates duplicates of one team, author-paper record, or pair (identical copies
 * are `DUPLICATE_RECORDS`; differing copies are `CONFLICT_RECORDS`, the smallest is kept) and
 * writes `mention-teams`, `author-papers`, and `mention-pair-candidates`. Each input work emits
 * exactly one mention team, so the outcome of a work is decided at its `T` key: the kept team is
 * ACCEPTED, an identical copy a DUPLICATE, and the first copy of each further distinct team a
 * CONFLICT.
 */
class TeamExpansionReducer extends Reducer[Text, Text, Text, Text]:
  private var t: TaskWiring = scala.compiletime.uninitialized

  override def setup(context: Reducer[Text, Text, Text, Text]#Context): Unit = t = new TaskWiring(
    context
  )

  override def reduce(
      key: Text,
      values: java.lang.Iterable[Text],
      context: Reducer[Text, Text, Text, Text]#Context
  ): Unit =
    val all      = Values.sorted(values)
    val distinct = all.distinct
    t.counters.pipeline(Counters.Duplicate, (all.size - distinct.size).toLong)
    t.counters.pipeline(Counters.Conflict, (distinct.size - 1).toLong)
    val dir = key.toString.take(2) match
      case "T\t" => Dirs.MentionTeams
      case "A\t" => Dirs.AuthorPapers
      case "P\t" => Dirs.MentionPairs
      case other => throw new IllegalStateException(s"unexpected team key prefix '$other'")
    t.out.write(dir, distinct.head)
    t.counters.pipeline(Counters.Accepted)
    if dir == Dirs.MentionTeams then
      t.counters.outcome(Counters.Outcome.Accepted)
      t.counters.outcome(Counters.Outcome.Duplicate, (all.size - distinct.size).toLong)
      t.counters.outcome(Counters.Outcome.Conflict, (distinct.size - 1).toLong)

  override def cleanup(context: Reducer[Text, Text, Text, Text]#Context): Unit = t.out.close()

// ---------------------------------------------------------------------------------------------
// J07 graph export preparation
// ---------------------------------------------------------------------------------------------

/** The export record types: input directory name to export directory and decoder. */
object ExportTypes:
  /** (partition directory, entity key) of one record line of an input directory. */
  def route(inputDir: String, json: String): (String, String, String) =
    def src(p: Provenance) = s"source=${p.sourceDataset.wire}"
    inputDir match
      case Dirs.Works =>
        val w = Codec.decode[WorkRecord](json, "work")
        ("works", src(w.provenance), s"${w.source.wire}|${w.sourceRecordId}")
      case Dirs.Mentions =>
        val m = Codec.decode[AuthorMention](json, "author mention")
        ("author-mentions", src(m.provenance), m.mentionId)
      case Dirs.IdentifierLinks =>
        val l = Codec.decode[IdentifierLink](json, "identifier link")
        ("identifier-links", src(l.provenance), l.linkId)
      case Dirs.MatchCandidates =>
        val c = Codec.decode[MatchCandidate](json, "match candidate")
        ("match-candidates", s"entity_type=${c.entityType.wire}", c.candidateId)
      case Dirs.MentionTeams =>
        val t = Codec.decode[MentionTeam](json, "mention team")
        (
          "mention-teams",
          src(t.provenance),
          s"${t.workId}|${t.provenance.sourceDataset.wire}|${t.provenance.sourceRecordId}"
        )
      case Dirs.AuthorPapers =>
        val a = Codec.decode[AuthorPaperRecord](json, "author-paper record")
        ("author-papers", src(a.provenance), s"${a.mentionId}|${a.workId}")
      case Dirs.MentionPairs =>
        val p = Codec.decode[MentionPairCandidate](json, "mention pair")
        ("mention-pair-candidates", src(p.provenance), s"${p.mentionA}|${p.mentionB}")
      case Dirs.VenueObs =>
        val v = Codec.decode[Venue](json, "venue")
        ("venues", src(v.provenance), v.venueId)
      case Dirs.InstitutionObs =>
        val i = Codec.decode[Institution](json, "institution")
        ("institutions", src(i.provenance), i.institutionId)
      case Dirs.TopicObs =>
        val t = Codec.decode[Topic](json, "topic")
        ("topics", src(t.provenance), t.topicId)
      case Dirs.WorkTopicLinks =>
        val l = Codec.decode[WorkTopicLink](json, "work-topic link")
        ("work-topic-links", src(l.provenance), l.linkId)
      case other =>
        throw new IllegalArgumentException(s"no export route for input directory '$other'")

  /** Entity types merged across source records; the others are already one record per key. */
  val Entities: Set[String] = Set("venues", "institutions", "topics")

  def nameOf(exportType: String, json: String): String =
    exportType match
      case "venues"       => Codec.decode[Venue](json, "venue").name
      case "institutions" => Codec.decode[Institution](json, "institution").name
      case "topics"       => Codec.decode[Topic](json, "topic").name
      case _              => ""

/**
 * J07 mapper. Input: the record directories of J01 to J06. The input directory name selects the
 * record type. Output: key `<exportType>\t<entityKey>`, value `<partition>\t<record JSON>`.
 */
class ExportMapper extends Mapper[LongWritable, Text, Text, Text]:
  private var t: TaskWiring = scala.compiletime.uninitialized
  private var dir: String   = ""

  override def setup(context: Mapper[LongWritable, Text, Text, Text]#Context): Unit =
    t = new TaskWiring(context)
    dir = Splits.path(context.getInputSplit).getParent.getName

  override def map(
      key: LongWritable,
      line: Text,
      context: Mapper[LongWritable, Text, Text, Text]#Context
  ): Unit =
    t.counters.pipeline(Counters.Input)
    val json                = line.toString
    val (tpe, part, entity) = ExportTypes.route(dir, json)
    t.emit(s"$tpe\t$entity", s"$part\t$json")

  override def cleanup(context: Mapper[LongWritable, Text, Text, Text]#Context): Unit =
    t.out.close()

/**
 * J07 reducer. Writes one record per key to `<exportType>/<partition>/part-r-NNNNN` (partitioned by
 * source dataset, or by entity type for match candidates). Venue, institution, and topic
 * observations of one ID are merged into the ordinally smallest record: extra observations are
 * `DUPLICATE_RECORDS`, and observations with a different name are also `CONFLICT_RECORDS`.
 *
 * Outcome per input line: the kept record is ACCEPTED. For venues, institutions, and topics, every
 * other observation is a CONFLICT when its name differs from the kept record's name, else a
 * DUPLICATE. For the other types, the first copy of each further distinct record is a CONFLICT and
 * repeated copies are DUPLICATEs.
 */
class ExportReducer extends Reducer[Text, Text, Text, Text]:
  private var t: TaskWiring = scala.compiletime.uninitialized

  override def setup(context: Reducer[Text, Text, Text, Text]#Context): Unit = t = new TaskWiring(
    context
  )

  override def reduce(
      key: Text,
      values: java.lang.Iterable[Text],
      context: Reducer[Text, Text, Text, Text]#Context
  ): Unit =
    val tpe = key.toString.takeWhile(_ != '\t')
    val all = Values.sorted(values).map { v =>
      val i = v.indexOf('\t')
      (v.substring(0, i), v.substring(i + 1))
    }
    val distinct     = all.distinctBy(_._2).sortBy(_._2)
    val (part, json) = distinct.head
    t.counters.pipeline(Counters.Duplicate, (all.size - 1).toLong)
    if ExportTypes.Entities.contains(tpe) then
      val names = distinct.map((_, j) => ExportTypes.nameOf(tpe, j)).distinct
      if names.size > 1 then
        t.counters.pipeline(Counters.Conflict)
        t.counters.detail(s"ENTITY_NAME_CONFLICTS_$tpe")
      t.counters.detail(s"ENTITY_OBSERVATIONS_MERGED_$tpe", (all.size - 1).toLong)
    else if distinct.size > 1 then
      t.counters.pipeline(Counters.Conflict, (distinct.size - 1).toLong)
    t.out.write(s"$tpe/$part", json)
    t.counters.pipeline(Counters.Accepted)
    // Every other input line of this key, with one occurrence of the kept record removed.
    val rest      = all.map(_._2).diff(Vector(json))
    val conflicts =
      if ExportTypes.Entities.contains(tpe) then
        val keptName = ExportTypes.nameOf(tpe, json)
        rest.count(j => ExportTypes.nameOf(tpe, j) != keptName)
      else rest.distinct.count(_ != json)
    t.counters.outcome(Counters.Outcome.Accepted)
    t.counters.outcome(Counters.Outcome.Conflict, conflicts.toLong)
    t.counters.outcome(Counters.Outcome.Duplicate, (rest.size - conflicts).toLong)

  override def cleanup(context: Reducer[Text, Text, Text, Text]#Context): Unit = t.out.close()
