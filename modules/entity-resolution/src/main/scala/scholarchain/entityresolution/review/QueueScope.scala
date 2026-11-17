package scholarchain.entityresolution.review

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.util.Locale
import scholarchain.core.{MatchCandidate, MatchCandidateId}
import scholarchain.entityresolution.policy.PolicyDecision

/**
 * The scope of an adjudication run: the pairs of one frozen full review queue, both splits.
 *
 * The input is the unlabelled full queue, for example `review-queue-v4.tsv`.
 *
 * Leakage guard: a file is refused unless every check below holds.
 *
 *   - Its name has none of [[RefusedNameMarkers]], case-insensitive (labelling copies, joins).
 *   - Its header is exactly [[ReviewQueue.Columns]]; the labelling copy has another header.
 *   - Every data line has exactly the header's cell count.
 *   - Every `label` and `notes` cell is empty (zero length); a joined file fails this.
 *   - It has a row, and its `pair_id` and `candidate_id` cells are unique and well formed.
 *
 * Only the `pair_id` and `candidate_id` cells are extracted as text.
 *
 * Other checks use tab positions only; no label, notes, split, or evidence cell is extracted.
 *
 * Nothing from the file reaches a prompt: prompts are built from the run root's records only.
 */
object QueueScope:
  val Version: String = "er-adjudication-queue-scope-v1"

  val PairIdColumn: String      = "pair_id"
  val CandidateIdColumn: String = "candidate_id"

  /** File-name fragments of a labelling copy or a joined file. */
  val RefusedNameMarkers: Vector[String] = Vector("label", "join")

  private val Columns = ReviewQueue.Columns
  private val PairIdx = Columns.indexOf(PairIdColumn)
  private val CandIdx = Columns.indexOf(CandidateIdColumn)
  private val LabelIx = Columns.indexOf(ReviewQueue.LabelColumn)
  private val NotesIx = Columns.indexOf(ReviewQueue.NotesColumn)

  /** The pair and candidate IDs of one accepted queue file. */
  final case class Scope(fileName: String, pairIds: Set[String], candidateIds: Set[String]):
    def name: String = s"queue:$fileName"

    /** In scope: the candidate ID, or the candidate's stable pair ID, is in the queue. */
    def contains(c: MatchCandidate): Boolean =
      val pair = SplitRule.pairId(c.entityType, c.leftId, c.rightId)
      candidateIds.contains(c.candidateId) || pairIds.contains(pair)

  /** The in-scope candidate IDs of `decisions`: the plain set passed to adjudication. */
  def candidateIds(scope: Scope, decisions: Vector[PolicyDecision]): Set[String] =
    decisions.map(_.candidate).filter(scope.contains).map(_.candidateId).toSet

  /** Cell boundaries: -1, every tab position, then the line length. No cell is extracted. */
  private def bounds(line: String): Vector[Int] =
    (-1 +: line.indices.filter(line.charAt(_) == '\t').toVector) :+ line.length

  private def isEmptyCell(b: Vector[Int], i: Int): Boolean = b(i + 1) == b(i) + 1

  private def cell(line: String, b: Vector[Int], i: Int): String =
    line.substring(b(i) + 1, b(i + 1))

  private def checkName(fileName: String): Either[String, Unit] =
    val lower = fileName.toLowerCase(Locale.ROOT)
    RefusedNameMarkers.find(lower.contains) match
      case Some(_) => Left(s"--queue $fileName looks like a labelling copy or a joined file")
      case None    => Right(())

  private def checkHeader(first: Option[String]): Either[String, Unit] =
    val header = first.map(_.split("\t", -1).toVector)
    if header.isEmpty then Left("--queue is empty")
    else if header.contains(Columns) then Right(())
    else Left("--queue lacks the full review queue header; a labelling copy is refused")

  /** The two ID cells of one data line, after the width and empty-cell checks. */
  private def idsOf(line: String, lineNo: Int): Either[String, (String, String)] =
    val b = bounds(line)
    if b.size != Columns.size + 1 then Left(s"--queue line $lineNo has a wrong cell count")
    else if !isEmptyCell(b, LabelIx) || !isEmptyCell(b, NotesIx) then
      Left(s"--queue line $lineNo has a non-empty label or notes cell; refused")
    else Right(cell(line, b, PairIdx) -> cell(line, b, CandIdx))

  private def ids(dataLines: Vector[String]): Either[String, Vector[(String, String)]] =
    val rows = dataLines.zipWithIndex.map((line, n) => idsOf(line, n + 2))
    rows.collectFirst { case Left(e) => e }.toLeft(rows.collect { case Right(r) => r })

  private def duplicates(ids: Vector[String]): Vector[String] =
    ids.groupBy(identity).collect { case (k, v) if v.size > 1 => k }.toVector.sorted

  private def wellFormedIds(p: String, c: String): Boolean =
    p.startsWith(SplitRule.PairPrefix) && c.startsWith(MatchCandidateId.Prefix)

  private def wellFormed(rows: Vector[(String, String)]): Either[String, Unit] =
    val bad   = rows.indexWhere((p, c) => !wellFormedIds(p, c))
    val pairs = duplicates(rows.map(_._1))
    val cands = duplicates(rows.map(_._2))
    if rows.isEmpty then Left("--queue has no rows")
    else if bad >= 0 then Left(s"--queue line ${bad + 2} has a malformed ID")
    else if pairs.nonEmpty then Left("--queue has a duplicate pair_id")
    else if cands.nonEmpty then Left("--queue has a duplicate candidate_id")
    else Right(())

  /** Parses the queue text under the checks above; `fileName` is used for the name check. */
  def parse(fileName: String, text: String): Either[String, Scope] =
    val lines = Option(text).getOrElse("").split("\n", -1).toVector.filter(_.nonEmpty)
    for
      _    <- checkName(fileName)
      _    <- checkHeader(lines.headOption)
      rows <- ids(lines.drop(1))
      _    <- wellFormed(rows)
    yield Scope(fileName, rows.map(_._1).toSet, rows.map(_._2).toSet)

  /** Reads and parses a queue file; the file is never written. */
  def read(p: Path): Either[String, Scope] =
    val fileName = Option(p.getFileName).fold(p.toString)(_.toString)
    if !Files.isRegularFile(p) then Left(s"--queue $fileName does not exist")
    else parse(fileName, Files.readString(p, StandardCharsets.UTF_8))
