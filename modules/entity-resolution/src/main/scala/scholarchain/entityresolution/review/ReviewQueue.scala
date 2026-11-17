package scholarchain.entityresolution.review

import scholarchain.core.{
  AuthorMention,
  MatchEntityType,
  MatchOutcome,
  SourceType,
  StableHash,
  WorkRecord
}
import scholarchain.core.config.ScoreBand
import scholarchain.entityresolution.policy.{MatchPath, MatchPolicy, PolicyDecision}

private val AM = MatchEntityType.AuthorMention
private val WK = MatchEntityType.Work

/**
 * Review-queue strata. Every candidate falls in exactly one stratum (first match wins, see
 * [[ReviewQueue.stratumOf]]); `quota` is how many rows the queue takes from it.
 *
 * `*_ID_DISAGREE_HIGH_SCORE` (queue v2): exact-ID rejects with a score in the accept or LLM band.
 *
 * They are identifier disagreements, such as `ORCID_DISAGREEMENT`, that other evidence matches.
 *
 * Queue v1 put these pairs in `R_CONFLICT` and `W_CONFLICT` (policy `er-v1`).
 *
 * Queue v4 adds the supplemental strata `R_SAME_WORK_DISTINCT_POSITIONS` and `R_CROSS_SOURCE_*`.
 *
 * Supplemental strata are outside the minimum-and-backfill computation (rulings-10 item 1).
 */
enum Stratum(val code: String, val entityType: MatchEntityType, val quota: Int):
  case RConflict        extends Stratum("R_CONFLICT", AM, 10)
  case RIdDisagree      extends Stratum("R_ID_DISAGREE_HIGH_SCORE", AM, 15)
  case RExactAccept     extends Stratum("R_EXACT_ID_ACCEPT", AM, 20)
  case RExactReject     extends Stratum("R_EXACT_ID_REJECT", AM, 15)
  case RDetAccept       extends Stratum("R_DETERMINISTIC_ACCEPT", AM, 20)
  case RDetReject       extends Stratum("R_DETERMINISTIC_REJECT", AM, 15)
  case RNameCollision   extends Stratum("R_NAME_COLLISION_BLOCK", AM, 25)
  case RProbAccept      extends Stratum("R_PROBABILISTIC_ACCEPT", AM, 25)
  case RLlmBand         extends Stratum("R_PROBABILISTIC_LLM_BAND", AM, 35)
  case RUnresolved      extends Stratum("R_PROBABILISTIC_UNRESOLVED", AM, 25)
  case RProbReject      extends Stratum("R_PROBABILISTIC_REJECT", AM, 15)
  case WConflict        extends Stratum("W_CONFLICT", WK, 5)
  case WIdDisagree      extends Stratum("W_ID_DISAGREE_HIGH_SCORE", WK, 10)
  case WExactAccept     extends Stratum("W_EXACT_ID_ACCEPT", WK, 10)
  case WExactReject     extends Stratum("W_EXACT_ID_REJECT", WK, 15)
  case WDetAccept       extends Stratum("W_DETERMINISTIC_ACCEPT", WK, 10)
  case WDetReject       extends Stratum("W_DETERMINISTIC_REJECT", WK, 10)
  case WProbAccept      extends Stratum("W_PROBABILISTIC_ACCEPT", WK, 10)
  case WLlmBand         extends Stratum("W_PROBABILISTIC_LLM_BAND", WK, 10)
  case WUnresolved      extends Stratum("W_PROBABILISTIC_UNRESOLVED", WK, 10)
  case WProbReject      extends Stratum("W_PROBABILISTIC_REJECT", WK, 10)
  case RSameWork        extends Stratum("R_SAME_WORK_DISTINCT_POSITIONS", AM, 10)
  case RCrossAccept     extends Stratum("R_CROSS_SOURCE_ACCEPT", AM, 6)
  case RCrossReject     extends Stratum("R_CROSS_SOURCE_REJECT", AM, 5)
  case RCrossLlmBand    extends Stratum("R_CROSS_SOURCE_LLM_BAND", AM, 5)
  case RCrossUnresolved extends Stratum("R_CROSS_SOURCE_UNRESOLVED", AM, 4)

  /** A queue v4 stratum: quota only, never backfilled, not counted toward the minimum. */
  def supplemental: Boolean = Stratum.Supplemental.contains(this)

  /** Which candidates the stratum holds, after the precedence of `ReviewQueue.stratumOf`. */
  def definition: String = s"${entityType.wire}, ${Stratum.sources(this)}, ${Stratum.Rule(this)}"

object Stratum:
  val Supplemental: Set[Stratum] =
    Set(RSameWork, RCrossAccept, RCrossReject, RCrossLlmBand, RCrossUnresolved)

  val Cross: Set[Stratum] = Set(RCrossAccept, RCrossReject, RCrossLlmBand, RCrossUnresolved)

  val AnySource: Set[Stratum] = Set(RConflict, RSameWork)

  def sources(s: Stratum): String =
    if s.entityType == MatchEntityType.Work || AnySource.contains(s) then "any source"
    else if Cross.contains(s) then "an OpenAlex or Crossref side"
    else "no OpenAlex or Crossref side"

  val Rule: Map[Stratum, String] = Map(
    RConflict        -> "outcome CONFLICT",
    RIdDisagree      -> "EXACT_ID REJECTED, score band ACCEPT or LLM",
    RExactAccept     -> "EXACT_ID ACCEPTED",
    RExactReject     -> "EXACT_ID REJECTED, score band UNRESOLVED or REJECT",
    RDetAccept       -> "DETERMINISTIC_BIBLIOGRAPHIC ACCEPTED",
    RDetReject       -> "DETERMINISTIC_BIBLIOGRAPHIC REJECTED by another rule",
    RNameCollision   -> "probabilistic path, in a largest rbk-v2:sfi: name block",
    RProbAccept      -> "PROBABILISTIC ACCEPTED, outside the collision blocks",
    RLlmBand         -> "PROBABILISTIC UNRESOLVED, band LLM, outside the collision blocks",
    RUnresolved      -> "PROBABILISTIC UNRESOLVED, band not LLM, outside the collision blocks",
    RProbReject      -> "PROBABILISTIC REJECTED, outside the collision blocks",
    WConflict        -> "outcome CONFLICT",
    WIdDisagree      -> "EXACT_ID REJECTED, score band ACCEPT or LLM",
    WExactAccept     -> "EXACT_ID ACCEPTED",
    WExactReject     -> "EXACT_ID REJECTED, score band UNRESOLVED or REJECT",
    WDetAccept       -> "DETERMINISTIC_BIBLIOGRAPHIC ACCEPTED",
    WDetReject       -> "DETERMINISTIC_BIBLIOGRAPHIC REJECTED",
    WProbAccept      -> "PROBABILISTIC ACCEPTED",
    WLlmBand         -> "PROBABILISTIC UNRESOLVED, band LLM",
    WUnresolved      -> "PROBABILISTIC UNRESOLVED, band not LLM",
    WProbReject      -> "PROBABILISTIC REJECTED",
    RSameWork        -> "DETERMINISTIC_BIBLIOGRAPHIC REJECTED by SAME_WORK_DISTINCT_POSITIONS",
    RCrossAccept     -> "ACCEPTED on any path",
    RCrossReject     -> "REJECTED on any path",
    RCrossLlmBand    -> "UNRESOLVED, band LLM",
    RCrossUnresolved -> "UNRESOLVED, band not LLM"
  )

/**
 * What stratification reads from a policy decision.
 *
 * Entity type, outcome, path, band, both candidate sources, and the rules fired; no evidence.
 */
final case class DecisionSummary(
    entityType: MatchEntityType,
    outcome: MatchOutcome,
    path: MatchPath,
    band: ScoreBand,
    leftSource: SourceType = SourceType.Dblp,
    rightSource: SourceType = SourceType.Dblp,
    rulesFired: Vector[String] = Vector.empty
)

object DecisionSummary:
  def of(d: PolicyDecision): DecisionSummary =
    DecisionSummary(
      d.entityType,
      d.outcome,
      d.path,
      d.band,
      d.candidate.leftSource,
      d.candidate.rightSource,
      d.decision.rulesFired
    )

/** One candidate's place in the queue selection: no source data, only what selection needs. */
final case class QueueEntry(
    candidateId: String,
    pairId: String,
    stratum: Stratum,
    sampleKey: String
)

/**
 * The selected entries, and per-stratum counts of what was available and what was taken.
 *
 * `backfill` counts the taken rows beyond the quota.
 */
final case class QueueSelection(
    selected: Vector[QueueEntry],
    available: Map[Stratum, Int],
    taken: Map[Stratum, Int],
    backfill: Map[Stratum, Int] = Map.empty
)

/** One side of a queue row: the evidence a human labeler needs. */
final case class SideEvidence(
    sourceDataset: String,
    sourceRecordId: String,
    name: String,
    title: String,
    year: Option[Int],
    venue: Option[String],
    coauthors: Vector[String],
    identifiers: Vector[String],
    affiliations: Vector[String],
    position: Option[Int]
)

object SideEvidence:
  val MaxCoauthors: Int = 15

  /** Evidence of an author mention on its work: the work's other authors are coauthors. */
  def ofMention(m: AuthorMention, w: Option[WorkRecord]): SideEvidence =
    val others = w.toVector.flatMap(_.authors).filter(_.mentionId != m.mentionId).map(_.rawName)
    SideEvidence(
      m.provenance.sourceDataset.wire,
      m.provenance.sourceRecordId,
      m.rawName,
      w.map(_.title).getOrElse(""),
      w.flatMap(_.year),
      w.flatMap(_.venueId),
      coauthorList(others),
      m.sourceResearcherIds.sorted,
      m.affiliationIds.sorted,
      Some(m.position)
    )

  def ofWork(w: WorkRecord): SideEvidence =
    SideEvidence(
      w.source.wire,
      w.sourceRecordId,
      "",
      w.title,
      w.year,
      w.venueId,
      coauthorList(w.authors.map(_.rawName)),
      (w.doi.map(d => s"doi:$d").toVector ++ w.arxivId.map(a => s"arxiv:$a")).sorted,
      Vector.empty,
      None
    )

  private def coauthorList(names: Vector[String]): Vector[String] =
    if names.size <= MaxCoauthors then names
    else names.take(MaxCoauthors) :+ s"(+${names.size - MaxCoauthors} more)"

/**
 * The human review queue, version [[Version]]: deterministic stratified sampling, the split, and
 * the TSV format. No label is ever written: the `label` and `notes` cells are always empty, and
 * [[checkNoLabels]] refuses to overwrite a queue in which a human has filled any label or note.
 *
 * The labelling copy ([[LabelingColumns]]) is the file a human labels.
 */
object ReviewQueue:
  // Queue v2 (interim rules revision er-v1-rules-2): identifier disagreements became rejects, the
  // *_ID_DISAGREE_HIGH_SCORE strata were added, and the conflict and work LLM-band quotas shrank.
  // Queue v3 follows match policy er-v2: SAME_WORK_DISTINCT_POSITIONS needs one source dataset and
  // known, different positions (rulings-09 item 1). Strata, quotas, the sampling seed, the sample
  // domain, pair IDs, and the split rule are unchanged from v2.
  // Queue v4 (rulings-10 item 1) adds the supplemental strata R_SAME_WORK_DISTINCT_POSITIONS and
  // R_CROSS_SOURCE_*, and a labelling copy without decision columns. Seed, sample domain, pair IDs,
  // the split rule, and the v3 strata, quotas, and backfill are unchanged.
  /** Queue version. */
  val Version: String = "er-review-queue-v4"

  /** The queue version this one replaces; its files are kept unchanged and unlabeled. */
  val Supersedes: String = "er-review-queue-v3"

  /** Every earlier queue version, oldest first; each superseded the one before it. */
  val Lineage: Vector[String] =
    Vector("er-review-queue-v1", "er-review-queue-v2", "er-review-queue-v3")

  /** Sources whose presence on either side of a researcher pair makes it cross-source. */
  val CrossSources: Set[SourceType] = Set(SourceType.OpenAlex, SourceType.Crossref)

  /** The rule of `SAME_WORK_DISTINCT_POSITIONS`. */
  val SameWorkRule: String = MatchPolicy.Rules.SameWork

  /** The stratum precedence of [[stratumOf]], in words, for the provenance and the guide. */
  val Precedence: Vector[String] = Vector(
    "1. outcome CONFLICT: R_CONFLICT or W_CONFLICT",
    "2. decided by SAME_WORK_DISTINCT_POSITIONS: R_SAME_WORK_DISTINCT_POSITIONS",
    "3. an OpenAlex or Crossref side: R_CROSS_SOURCE_* by outcome and band",
    "4. the v3 rules: exact-ID, deterministic, name-collision block, probabilistic"
  )

  /** Versioned sampling seed: changing it is a new queue version. */
  val SamplingSeed: String    = "er-review-seed-v1-20261116"
  val SampleDomain: String    = "scholarchain/er/review-sample/v1"
  val MinRows: Int            = 250
  val BackfillTarget: Int     = 260
  val CollisionBlocks: Int    = 5
  val CollisionFamily: String = "rbk-v2:sfi:"

  /** Strata that receive extra rows, in order, when the quotas give fewer than [[MinRows]]. */
  val BackfillOrder: Vector[Stratum] = Vector(
    Stratum.RLlmBand,
    Stratum.RUnresolved,
    Stratum.RNameCollision,
    Stratum.RProbAccept,
    Stratum.RProbReject,
    Stratum.RExactAccept,
    Stratum.RExactReject,
    Stratum.RDetReject
  )

  val LabelColumn: String           = "label"
  val NotesColumn: String           = "notes"
  val AllowedLabels: Vector[String] = Vector("same", "different", "unsure")

  val Columns: Vector[String] = Vector(
    "pair_id",
    "candidate_id",
    "split",
    "stratum",
    "entity_type",
    "left_id",
    "right_id",
    "left_source",
    "right_source",
    "left_source_record_id",
    "right_source_record_id",
    "left_name",
    "right_name",
    "left_title",
    "right_title",
    "left_year",
    "right_year",
    "left_venue",
    "right_venue",
    "left_coauthors",
    "right_coauthors",
    "left_identifiers",
    "right_identifiers",
    "left_affiliations",
    "right_affiliations",
    "left_position",
    "right_position",
    "block_keys",
    "score",
    "score_band",
    "provisional_outcome",
    "match_path",
    "rules_fired",
    "reason_codes",
    "features",
    LabelColumn,
    NotesColumn
  )

  def sampleKey(pairId: String): String = StableHash.idHash(SampleDomain, SamplingSeed, pairId)

  /** The stratum of a policy decision; `collision` marks a pair from a largest-name block. */
  def stratumOf(d: PolicyDecision, collision: Boolean): Stratum =
    stratumOf(DecisionSummary.of(d), collision)

  /** Whether rule `SAME_WORK_DISTINCT_POSITIONS` decided the pair on the deterministic path. */
  def decidedBySameWork(d: DecisionSummary): Boolean =
    d.path == MatchPath.DeterministicBibliographic && d.rulesFired.contains(SameWorkRule)

  /** Whether either side of the pair is from OpenAlex or Crossref. */
  def crossSource(d: DecisionSummary): Boolean =
    CrossSources.contains(d.leftSource) || CrossSources.contains(d.rightSource)

  /**
   * First match wins, in the order of [[Precedence]].
   *
   * A pair that qualifies for several strata goes to the first.
   *
   * No v3 row qualifies for rule 2 or 3, so every v3 row keeps its v3 stratum.
   *
   * All v3 rows are DBLP pairs, and none was decided by `SAME_WORK_DISTINCT_POSITIONS`.
   *
   * An exact-ID decision that also lists `SAME_WORK_DISTINCT_POSITIONS` stays on exact-ID strata.
   */
  def stratumOf(d: DecisionSummary, collision: Boolean): Stratum =
    val researcher                            = d.entityType == MatchEntityType.AuthorMention
    def pick(r: Stratum, w: Stratum): Stratum = if researcher then r else w
    val accepted                              = d.outcome == MatchOutcome.Accepted
    if d.outcome == MatchOutcome.Conflict then pick(Stratum.RConflict, Stratum.WConflict)
    else if researcher && decidedBySameWork(d) then Stratum.RSameWork
    else if researcher && crossSource(d) then
      if accepted then Stratum.RCrossAccept
      else if d.outcome == MatchOutcome.Rejected then Stratum.RCrossReject
      else if d.band == ScoreBand.LlmAdjudication then Stratum.RCrossLlmBand
      else Stratum.RCrossUnresolved
    else
      d.path match
        case MatchPath.ExactId =>
          if accepted then pick(Stratum.RExactAccept, Stratum.WExactAccept)
          else if d.band == ScoreBand.Accept || d.band == ScoreBand.LlmAdjudication then
            pick(Stratum.RIdDisagree, Stratum.WIdDisagree)
          else pick(Stratum.RExactReject, Stratum.WExactReject)
        case MatchPath.DeterministicBibliographic =>
          if accepted then pick(Stratum.RDetAccept, Stratum.WDetAccept)
          else pick(Stratum.RDetReject, Stratum.WDetReject)
        case _ if researcher && collision => Stratum.RNameCollision
        case _                            =>
          d.outcome match
            case MatchOutcome.Accepted => pick(Stratum.RProbAccept, Stratum.WProbAccept)
            case MatchOutcome.Rejected => pick(Stratum.RProbReject, Stratum.WProbReject)
            case _                     =>
              if d.band == ScoreBand.LlmAdjudication then pick(Stratum.RLlmBand, Stratum.WLlmBand)
              else pick(Stratum.RUnresolved, Stratum.WUnresolved)

  /**
   * The `CollisionBlocks` researcher name blocks (`rbk-v2:sfi:` keys) with the most candidate
   * pairs; ties broken by key. These are the hard name-collision cases.
   */
  def collisionKeys(pairsPerKey: Map[String, Long]): Vector[String] =
    pairsPerKey.toVector
      .filter(_._1.startsWith(CollisionFamily))
      .sortBy((k, n) => (-n, k))
      .take(CollisionBlocks)
      .map(_._1)

  /**
   * Deterministic stratified selection: in each stratum, entries in ascending sample-key order, up
   * to the stratum quota. When the total is below [[MinRows]], strata in [[BackfillOrder]] give
   * further entries, in the same order, until [[BackfillTarget]] rows or exhaustion. The result
   * depends only on the set of entries, not on their order. The selected rows are ordered by
   * stratum, then sample key.
   *
   * The total and the target count the non-supplemental (v3) strata only.
   *
   * Supplemental strata take their quota only and are never backfilled.
   */
  def select(entries: Vector[QueueEntry]): QueueSelection =
    val byStratum =
      entries.groupBy(_.stratum).view.mapValues(_.sortBy(e => (e.sampleKey, e.pairId))).toMap
    val available = Stratum.values.map(s => s -> byStratum.getOrElse(s, Vector.empty).size).toMap
    val base      = Stratum.values.map(s => s -> math.min(s.quota, available(s))).toMap
    val baseTotal = Stratum.values.filterNot(_.supplemental).map(base).sum
    val extra     =
      if baseTotal >= MinRows then Map.empty[Stratum, Int]
      else
        BackfillOrder
          .foldLeft((Map.empty[Stratum, Int], baseTotal)) { case ((acc, total), s) =>
            val add = math.min(available(s) - base(s), math.max(0, BackfillTarget - total))
            (if add > 0 then acc.updated(s, add) else acc, total + add)
          }
          ._1
    val taken    = Stratum.values.map(s => s -> (base(s) + extra.getOrElse(s, 0))).toMap
    val selected =
      Stratum.values.toVector.flatMap(s => byStratum.getOrElse(s, Vector.empty).take(taken(s)))
    QueueSelection(selected, available, taken, extra)

  /** Sampling weight of a stratum: available / selected, or `None` when nothing was selected. */
  def weight(selection: QueueSelection, s: Stratum): Option[Double] =
    val t = selection.taken(s)
    Option.when(t > 0)(selection.available(s).toDouble / t.toDouble)

  /** One TSV cell: tabs, line breaks, and control characters become spaces; formula guard. */
  def cell(s: String): String =
    val flat = Option(s).getOrElse("").map(c => if Character.isISOControl(c) then ' ' else c)
    if flat.nonEmpty && "=+-@".contains(flat.head) then "'" + flat else flat

  private def opt(o: Option[Any]): String = o.fold("")(_.toString)

  private def list(v: Vector[String]): String = v.mkString(" | ")

  /** The cells of one queue row, in [[Columns]] order. Label and notes are always empty. */
  def row(
      d: PolicyDecision,
      pairId: String,
      split: Split,
      stratum: Stratum,
      left: SideEvidence,
      right: SideEvidence
  ): Vector[String] =
    val c        = d.candidate
    val features = d.decision.features.toVector.sortBy(_._1).map((k, v) => s"$k=${fmt(v)}")
    Vector(
      pairId,
      c.candidateId,
      split.wire,
      stratum.code,
      c.entityType.wire,
      c.leftId,
      c.rightId,
      left.sourceDataset,
      right.sourceDataset,
      left.sourceRecordId,
      right.sourceRecordId,
      left.name,
      right.name,
      left.title,
      right.title,
      opt(left.year),
      opt(right.year),
      opt(left.venue),
      opt(right.venue),
      list(left.coauthors),
      list(right.coauthors),
      list(left.identifiers),
      list(right.identifiers),
      list(left.affiliations),
      list(right.affiliations),
      opt(left.position),
      opt(right.position),
      c.blockKeys.mkString(" | "),
      fmt(d.score.value),
      d.band.toString,
      d.outcome.wire,
      d.path.wire,
      d.decision.rulesFired.mkString(" | "),
      d.decision.reasonCodes.mkString(" | "),
      features.mkString(" ; "),
      "",
      ""
    ).map(cell)

  /** Fixed six-decimal rendering, so the bytes never depend on the JVM's double printing. */
  def fmt(v: Double): String = java.lang.String.format(java.util.Locale.ROOT, "%.6f", v)

  def render(rows: Vector[Vector[String]]): String = renderWith(Columns, rows)

  private def renderWith(header: Vector[String], rows: Vector[Vector[String]]): String =
    val sb = new StringBuilder
    sb.append(header.mkString("\t")).append('\n')
    rows.foreach(r => sb.append(r.mkString("\t")).append('\n'))
    sb.toString

  /**
   * Columns of the labelling copy, the file a human labels (rulings-10 item 3).
   *
   * The pair ID, the split, and the evidence of both sides, then `label` and `notes`.
   *
   * No column shows what the provisional policy decided or how the row was sampled.
   */
  val LabelingColumns: Vector[String] = Vector(
    "pair_id",
    "split",
    "entity_type",
    "left_source",
    "right_source",
    "left_source_record_id",
    "right_source_record_id",
    "left_name",
    "right_name",
    "left_title",
    "right_title",
    "left_year",
    "right_year",
    "left_venue",
    "right_venue",
    "left_coauthors",
    "right_coauthors",
    "left_identifiers",
    "right_identifiers",
    "left_affiliations",
    "right_affiliations",
    "left_position",
    "right_position",
    LabelColumn,
    NotesColumn
  )

  /** Queue columns that must never appear in the labelling copy. */
  val LabelingExcluded: Vector[String] = Vector(
    "candidate_id",
    "stratum",
    "left_id",
    "right_id",
    "block_keys",
    "score",
    "score_band",
    "provisional_outcome",
    "match_path",
    "rules_fired",
    "reason_codes",
    "features"
  )

  /** Labelling-copy columns a human may change: everything else must stay as generated. */
  val Editable: Set[String] = Set(LabelColumn, NotesColumn)

  /**
   * The labelling copy of queue rows (cells in [[Columns]] order).
   *
   * Every row's [[LabelingColumns]] cells, ordered by `pair_id`, so the order hides the stratum.
   */
  def labelingRows(rows: Vector[Vector[String]]): Vector[Vector[String]] =
    val ix  = LabelingColumns.map(c => Columns.indexOf(c))
    val pid = Columns.indexOf("pair_id")
    rows.sortBy(_(pid)).map(r => ix.map(r))

  def renderLabeling(rows: Vector[Vector[String]]): String =
    renderWith(LabelingColumns, labelingRows(rows))

  /**
   * Refuse to overwrite a queue that holds human input: `Left` when any `label` or `notes` cell of
   * `existing` is non-empty.
   */
  def checkNoLabels(existing: String): Either[String, Unit] =
    val lines = existing.split("\n", -1).toVector.filter(_.nonEmpty)
    lines.headOption match
      case None         => Right(())
      case Some(header) =>
        val cols  = header.split("\t", -1).toVector
        val li    = cols.indexOf(LabelColumn)
        val ni    = cols.indexOf(NotesColumn)
        val dirty = lines.drop(1).zipWithIndex.exists { (l, _) =>
          val cells = l.split("\t", -1).toVector
          (li >= 0 && cells.lift(li).exists(_.trim.nonEmpty)) ||
          (ni >= 0 && cells.lift(ni).exists(_.trim.nonEmpty))
        }
        if dirty then
          Left("the existing review queue holds human labels or notes; refusing to overwrite it")
        else Right(())
