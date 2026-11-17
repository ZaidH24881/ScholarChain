package scholarchain.entityresolution.evaluation

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scholarchain.core.{MatchEntityType, MatchOutcome}
import scholarchain.entityresolution.policy.MatchPath
import scholarchain.entityresolution.review.{ReviewQueue, Split, SplitRule}

/** A human gold label. */
enum GoldLabel(val wire: String):
  case Same      extends GoldLabel("same")
  case Different extends GoldLabel("different")
  case Unsure    extends GoldLabel("unsure")

object GoldLabel:
  def fromWire(s: String): Either[String, GoldLabel] =
    values.find(_.wire == s).toRight(s"unknown label '$s'; expected same, different, or unsure")

/**
 * One human-labeled pair with the decision it is evaluated against.
 *
 * `split` is always `SplitRule.assign(pairId)`.
 *
 * `stratum` is the queue stratum the row was sampled from; it gives the row's sampling weight.
 *
 * `matchPath`, `score`, and `predicted` come from a [[Predictions]] source.
 */
final case class LabeledPair(
    pairId: String,
    candidateId: String,
    entityType: MatchEntityType,
    split: Split,
    matchPath: MatchPath,
    score: Double,
    predicted: MatchOutcome,
    label: GoldLabel,
    leftId: String,
    rightId: String,
    leftSourceRecordId: String,
    rightSourceRecordId: String,
    stratum: String = ""
)

/**
 * The labeled rows of a gold file and the number of rows still unlabeled.
 *
 * `strataRows` counts every row of the file (labeled or not) per stratum.
 */
final case class GoldSet(
    rows: Vector[LabeledPair],
    unlabeled: Int,
    strataRows: Map[String, Int] = Map.empty
)

/**
 * Reads human gold labels from a labeled review-queue TSV (the queue format of `ReviewQueue`, with
 * the `label` column filled by a human). The path is always a caller argument; no gold location is
 * known to the matching code. Rows with an empty label are counted as unlabeled and skipped.
 *
 * The split of every row is recomputed with `SplitRule.assign(pair_id)`.
 *
 * A row whose `split` cell disagrees, and a duplicate `pair_id`, are refused.
 *
 * The provisional columns are the frozen predictions; see [[Predictions]].
 */
object GoldSet:
  val Required: Vector[String] = Vector(
    "pair_id",
    "candidate_id",
    "split",
    "stratum",
    "entity_type",
    "match_path",
    "score",
    "provisional_outcome",
    "left_id",
    "right_id",
    "left_source_record_id",
    "right_source_record_id",
    ReviewQueue.LabelColumn
  )

  def read(path: Path): Either[String, GoldSet] =
    if !Files.isRegularFile(path) then Left(s"gold file $path does not exist")
    else parse(new String(Files.readAllBytes(path), StandardCharsets.UTF_8))

  /** The split of a row, refused when its `split` cell is not `er-split-v1` of its pair ID. */
  def checkedSplit(pairId: String, cell: String): Either[String, Split] =
    Split.fromWire(cell).flatMap { split =>
      val expected = SplitRule.assign(pairId)
      if pairId.isEmpty then Left("empty pair_id")
      else if split == expected then Right(split)
      else Left(s"split '$cell' disagrees with ${SplitRule.Version} ('${expected.wire}')")
    }

  private def labeled(get: String => String, split: Split): Either[String, LabeledPair] =
    for
      label   <- GoldLabel.fromWire(get(ReviewQueue.LabelColumn))
      etype   <- MatchEntityType.fromWire(get("entity_type"))
      path    <- MatchPath.fromWire(get("match_path"))
      outcome <- MatchOutcome.fromWire(get("provisional_outcome"))
      score   <- get("score").toDoubleOption.toRight(s"bad score '${get("score")}'")
    yield LabeledPair(
      get("pair_id"),
      get("candidate_id"),
      etype,
      split,
      path,
      score,
      outcome,
      label,
      get("left_id"),
      get("right_id"),
      get("left_source_record_id"),
      get("right_source_record_id"),
      get("stratum")
    )

  private def parseRow(get: String => String, i: Int): Either[String, Option[LabeledPair]] =
    val row = checkedSplit(get("pair_id"), get("split")).flatMap { split =>
      if get(ReviewQueue.LabelColumn).isEmpty then Right(None)
      else labeled(get, split).map(Some(_))
    }
    row.left.map(e => s"gold row ${i + 2}: $e")

  def parse(text: String): Either[String, GoldSet] =
    val lines = text.split("\n", -1).toVector.filter(_.nonEmpty)
    lines.headOption.toRight("gold file is empty").flatMap { header =>
      val cols    = header.split("\t", -1).toVector
      val missing = Required.filterNot(cols.contains)
      if missing.nonEmpty then Left(s"gold file lacks columns: ${missing.mkString(", ")}")
      else
        val ix    = Required.map(c => c -> cols.indexOf(c)).toMap
        val cells = lines.drop(1).map(_.split("\t", -1).toVector)
        val gets  = cells.map(r => (c: String) => r.lift(ix(c)).getOrElse("").trim)
        val ids   = gets.map(_("pair_id"))
        val dup   = ids.diff(ids.distinct).distinct.sorted

        val results = gets.zipWithIndex.map((g, i) => parseRow(g, i))
        val strata  = gets.groupBy(_("stratum")).view.mapValues(_.size).toMap
        if dup.nonEmpty then Left(s"duplicate pair_id in the gold file: ${dup.mkString(", ")}")
        else
          results.collectFirst { case Left(e) => e } match
            case Some(e) => Left(e)
            case None    =>
              val rows = results.collect { case Right(Some(r)) => r }
              Right(GoldSet(rows, results.count(_ == Right(None)), strata))
    }
