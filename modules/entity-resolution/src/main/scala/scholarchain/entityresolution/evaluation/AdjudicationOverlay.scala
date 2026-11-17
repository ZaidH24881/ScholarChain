package scholarchain.entityresolution.evaluation

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scala.util.control.NonFatal
import scholarchain.core.{Json, MatchDecision, MatchEntityType, MatchOutcome}
import scholarchain.entityresolution.adjudication.{Adjudication, AdjudicationPrompt}
import scholarchain.entityresolution.policy.MatchPath

/** How one adjudication decision counts in the overlay. */
enum LlmVerdict(val wire: String):
  /** ACCEPTED on `LLM_ADJUDICATED`. */
  case Accept extends LlmVerdict("accept")

  /** REJECTED on `LLM_ADJUDICATED`. */
  case Reject extends LlmVerdict("reject")

  /** UNRESOLVED on `LLM_ADJUDICATED`: an abstain or an invalid reply. */
  case Abstain extends LlmVerdict("abstain")

  /** No adjudicated path (failure, refusal, incomplete reply, limit): the row is unchanged. */
  case Failed extends LlmVerdict("failed")

/** The values an adjudication run must have been made with to be overlaid. */
final case class AdjudicationExpectation(
    scope: String,
    modelId: String,
    policyVersion: String,
    promptVersion: String = AdjudicationPrompt.Version
)

/**
 * Counts of one set of eligible queue rows.
 *
 * `invalid` is the part of `abstain` that was an invalid reply.
 *
 * `noDecision` counts eligible rows without any decision.
 */
final case class OverlayCounts(
    accept: Int,
    reject: Int,
    abstain: Int,
    invalid: Int,
    failed: Int,
    noDecision: Int
):
  def decisions: Int = accept + reject + abstain + failed

/** The gold set with the decisions applied, and the counts of the eligible rows. */
final case class OverlayResult(
    gold: GoldSet,
    all: OverlayCounts,
    labelled: OverlayCounts,
    unlabelled: OverlayCounts
)

/** Totals of one entity type over every match path; see [[AdjudicationOverlay.entityTotals]]. */
final case class EntityTotals(
    entityType: MatchEntityType,
    rows: Int,
    labeled: Double,
    unsure: Int,
    tp: Double,
    fp: Double,
    tn: Double,
    fn: Double,
    precision: Option[Double],
    recall: Option[Double],
    f1: Option[Double],
    coverage: Option[Double]
)

/**
 * Overlay of LLM adjudication decisions on the frozen predictions of a gold set.
 *
 * Evaluation code may read adjudication output; adjudication code never reads this.
 *
 * The summary must name the expected scope, model, policy, and prompt.
 *
 * Every decision must carry the expected policy; an adjudicated one also the model and prompt.
 *
 * Every decision must be for a distinct, LLM-eligible queue row, with the row's two IDs.
 *
 * Mapping, each on `LLM_ADJUDICATED`: accept is ACCEPTED, reject is REJECTED.
 *
 * An abstain or an invalid reply is UNRESOLVED on `LLM_ADJUDICATED`.
 *
 * A decision without the adjudicated path leaves the row unchanged.
 *
 * Such a decision failed, was refused, was incomplete, or was past a limit.
 *
 * A row without a decision is unchanged too.
 *
 * Labels, splits, strata, and scores never change.
 */
object AdjudicationOverlay:

  private def readText(path: Path, what: String): Either[String, String] =
    if !Files.isRegularFile(path) then Left(s"$what file $path does not exist")
    else Right(new String(Files.readAllBytes(path), StandardCharsets.UTF_8))

  def readSummary(path: Path): Either[String, ujson.Value] =
    readText(path, "adjudication summary").flatMap { t =>
      try Right(ujson.read(t))
      catch case NonFatal(e) => Left(s"unreadable summary: ${e.getMessage}")
    }

  def readDecisions(path: Path): Either[String, Vector[MatchDecision]] =
    readText(path, "adjudication decisions").flatMap(parseDecisions)

  private def decodeLine(l: String, i: Int): Either[String, MatchDecision] =
    Json.decode[MatchDecision](l).left.map(e => s"decision line ${i + 1}: $e")

  /** One `MatchDecision` per non-empty line, decoded strictly. */
  def parseDecisions(text: String): Either[String, Vector[MatchDecision]] =
    val lines  = text.split("\n", -1).toVector.zipWithIndex
    val parsed = lines.filter(_._1.trim.nonEmpty).map((l, i) => decodeLine(l, i))
    parsed.collectFirst { case Left(e) => e }.toLeft(parsed.collect { case Right(d) => d })

  private def field(js: ujson.Value, k: String): Option[String] =
    js.objOpt.flatMap(_.get(k)).collect { case ujson.Str(v) => v }

  /** `Left` naming every summary field that differs from `expected`. */
  def checkSummary(
      summary: ujson.Value,
      expected: AdjudicationExpectation
  ): Either[String, Unit] =
    val want = Vector(
      "scope"         -> expected.scope,
      "modelId"       -> expected.modelId,
      "policyVersion" -> expected.policyVersion,
      "promptVersion" -> expected.promptVersion
    )

    def found(k: String): String = field(summary, k).getOrElse("(absent)")

    val bad = want.filterNot((k, v) => field(summary, k).contains(v))
    if bad.isEmpty then Right(())
    else
      val text = bad.map((k, v) => s"$k is '${found(k)}', expected '$v'").mkString("; ")
      Left(s"adjudication summary mismatch: $text")

  private def checkVersions(
      d: MatchDecision,
      adjudicated: Boolean,
      e: AdjudicationExpectation
  ): Either[String, Unit] =
    val id = d.provenance.sourceRecordId

    def bad(o: Option[String], want: String): Boolean =
      if adjudicated then !o.contains(want) else o.exists(_ != want)

    val policy = d.provenance.policyVersion
    if !policy.contains(e.policyVersion) then
      Left(s"decision $id has policy $policy, expected ${e.policyVersion}")
    else if bad(d.modelVersion, e.modelId) then
      Left(s"decision $id has model ${d.modelVersion}, expected ${e.modelId}")
    else if bad(d.promptVersion, e.promptVersion) then
      Left(s"decision $id has prompt ${d.promptVersion}, expected ${e.promptVersion}")
    else Right(())

  /** The verdict of one decision, with whether an abstain was an invalid reply. */
  def verdict(d: MatchDecision): Either[String, (LlmVerdict, Boolean)] =
    val id = d.provenance.sourceRecordId
    MatchPath.fromReasonCodes(d.reasonCodes) match
      case Some(MatchPath.LlmAdjudicated) =>
        d.decision match
          case MatchOutcome.Accepted   => Right((LlmVerdict.Accept, false))
          case MatchOutcome.Rejected   => Right((LlmVerdict.Reject, false))
          case MatchOutcome.Unresolved =>
            val invalid = d.reasonCodes.contains(Adjudication.Reasons.InvalidResponse)
            Right((LlmVerdict.Abstain, invalid))
          case other => Left(s"decision $id is ${other.wire} on the LLM_ADJUDICATED path")
      case Some(MatchPath.Probabilistic) if d.decision == MatchOutcome.Unresolved =>
        Right((LlmVerdict.Failed, false))
      case _ => Left(s"decision $id is neither adjudicated nor an unresolved probabilistic pair")

  private final case class Placed(row: QueueRow, verdict: LlmVerdict, invalid: Boolean)

  private def check(ok: Boolean, id: String, what: String): Either[String, Unit] =
    if ok then Right(()) else Left(s"decision for candidate $id, $what")

  private def place(
      d: MatchDecision,
      byCandidate: Map[String, QueueRow],
      e: AdjudicationExpectation
  ): Either[String, Placed] =
    val id = d.provenance.sourceRecordId

    def sameIds(row: QueueRow): Boolean =
      Set(d.sourceId, d.targetId) == Set(row.leftId, row.rightId)

    val row = byCandidate.get(id)
    for
      _ <- check(row.nonEmpty, id, "which is not in the queue")
      _ <- check(row.exists(_.llmEligible), id, "which is not eligible")
      _ <- check(row.exists(sameIds), id, "which names IDs other than the queue row's")
      v <- verdict(d)
      _ <- checkVersions(d, v._1 != LlmVerdict.Failed, e)
    yield Placed(row.get, v._1, v._2)

  private def counts(eligible: Vector[QueueRow], placed: Map[String, Placed]): OverlayCounts =
    val got = eligible.flatMap(r => placed.get(r.candidateId))

    def n(v: LlmVerdict): Int = got.count(_.verdict == v)

    OverlayCounts(
      n(LlmVerdict.Accept),
      n(LlmVerdict.Reject),
      n(LlmVerdict.Abstain),
      got.count(_.invalid),
      n(LlmVerdict.Failed),
      eligible.size - got.size
    )

  private def overlayRow(r: LabeledPair, p: Option[Placed]): LabeledPair =
    p.fold(r)(x => applyVerdict(r, x.verdict))

  /** The row with verdict `v` applied: the mapping documented on [[AdjudicationOverlay]]. */
  def applyVerdict(r: LabeledPair, v: LlmVerdict): LabeledPair =
    val llm = MatchPath.LlmAdjudicated

    def as(o: MatchOutcome): LabeledPair = r.copy(matchPath = llm, predicted = o)

    v match
      case LlmVerdict.Accept  => as(MatchOutcome.Accepted)
      case LlmVerdict.Reject  => as(MatchOutcome.Rejected)
      case LlmVerdict.Abstain => as(MatchOutcome.Unresolved)
      case LlmVerdict.Failed  => r

  private def repeated(xs: Vector[String]): Vector[String] = xs.diff(xs.distinct).distinct.sorted

  /** Apply `decisions` to `gold`; `Left` on any refusal. */
  def overlay(
      gold: GoldSet,
      decisions: Vector[MatchDecision],
      expected: AdjudicationExpectation
  ): Either[String, OverlayResult] =
    val dupIds   = repeated(decisions.map(_.provenance.sourceRecordId))
    val dupQueue = repeated(gold.queue.map(_.candidateId))
    if dupQueue.nonEmpty then
      Left(s"candidate IDs repeated in the queue: ${dupQueue.mkString(", ")}")
    else if dupIds.nonEmpty then
      Left(s"candidates with more than one decision: ${dupIds.mkString(", ")}")
    else
      val byCandidate = gold.queue.map(r => r.candidateId -> r).toMap
      val results     = decisions.map(place(_, byCandidate, expected))
      results.collectFirst { case Left(e) => e } match
        case Some(e) => Left(e)
        case None    =>
          val placed   = results.collect { case Right(p) => p.row.candidateId -> p }.toMap
          val eligible = gold.queue.filter(_.llmEligible)
          val rows     = gold.rows.map(r => overlayRow(r, placed.get(r.candidateId)))
          Right(
            OverlayResult(
              gold.copy(rows = rows),
              counts(eligible, placed),
              counts(eligible.filter(_.labelled), placed),
              counts(eligible.filterNot(_.labelled), placed)
            )
          )

  private def ratio(n: Double, d: Double): Option[Double] = Option.when(d > 0.0)(n / d)

  private def f1(p: Option[Double], r: Option[Double]): Option[Double] =
    for x <- p; y <- r if x + y > 0 yield 2 * x * y / (x + y)

  private def decided(o: MatchOutcome): Boolean =
    o == MatchOutcome.Accepted || o == MatchOutcome.Rejected

  private def totalsOf(
      t: MatchEntityType,
      group: Seq[LabeledPair],
      w: LabeledPair => Double
  ): EntityTotals =
    import GoldLabel.{Different, Same}
    import MatchOutcome.{Accepted, Rejected}
    val sure = group.filter(_.label != GoldLabel.Unsure)

    def sum(f: LabeledPair => Boolean): Double = sure.filter(f).map(w).sum

    def n(o: MatchOutcome, l: GoldLabel): Double = sum(r => r.predicted == o && r.label == l)

    val tp = n(Accepted, Same)
    val fp = n(Accepted, Different)
    val tn = n(Rejected, Different)
    val fn = n(Rejected, Same)

    val labeled = sum(_ => true)

    val precision = ratio(tp, tp + fp)

    val recall = ratio(tp, sum(_.label == Same))

    val coverage = ratio(sum(r => decided(r.predicted)), labeled)

    val unsure = group.size - sure.size
    EntityTotals(
      t,
      group.size,
      labeled,
      unsure,
      tp,
      fp,
      tn,
      fn,
      precision,
      recall,
      f1(precision, recall),
      coverage
    )

  /**
   * Totals per entity type over every match path, with row weight `w`; sorted by entity type.
   *
   * Definitions follow [[GroupMetrics]]: `unsure` rows are counted only, and an UNRESOLVED or
   * CONFLICT `same` row lowers recall.
   */
  def entityTotals(rows: Seq[LabeledPair], w: LabeledPair => Double): Vector[EntityTotals] =
    val groups = rows.groupBy(_.entityType).toVector.sortBy(_._1.ordinal)
    groups.map((t, g) => totalsOf(t, g, w))

  /** Unweighted totals: not population estimates. */
  def unweightedTotals(rows: Seq[LabeledPair]): Vector[EntityTotals] =
    entityTotals(rows, _ => 1.0)

  /** Sampling-weighted totals; `Left` when a decided row's stratum has no weight. */
  def weightedTotals(
      rows: Seq[LabeledPair],
      weights: Map[String, Double]
  ): Either[String, Vector[EntityTotals]] =
    val sure = rows.filter(_.label != GoldLabel.Unsure)
    Evaluation.rowWeights(sure, weights).map(w => entityTotals(rows, w))
