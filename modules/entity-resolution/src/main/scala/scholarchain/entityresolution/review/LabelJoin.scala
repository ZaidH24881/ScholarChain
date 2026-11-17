package scholarchain.entityresolution.review

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}

/** A parsed TSV: header and rows, every row the header's width. */
final case class Tsv(header: Vector[String], rows: Vector[Vector[String]]):
  def col(name: String): Int = header.indexOf(name)

object Tsv:
  def parse(text: String, what: String): Either[String, Tsv] =
    val lines = Option(text).getOrElse("").split("\n", -1).toVector.filter(_.nonEmpty)
    if lines.isEmpty then Left(s"$what is empty")
    else
      val header = lines.head.split("\t", -1).toVector
      val rows   = lines.tail.map(_.split("\t", -1).toVector)
      val short  = rows.indexWhere(_.size != header.size)
      if short >= 0 then Left(s"$what line ${short + 2} has the wrong number of cells")
      else Right(Tsv(header, rows))

/**
 * Merges a human-labelled labelling copy back into the full review queue by `pair_id`.
 *
 * It refuses, without output (rulings-10 item 3):
 *
 *   - a full queue without the queue header, or one that already holds a label or note;
 *   - a labelling copy without the [[ReviewQueue.LabelingColumns]] header;
 *   - a duplicate `pair_id` in either file;
 *   - a `pair_id` of the copy that is not in the queue (unknown);
 *   - a `pair_id` of the queue that is not in the copy (missing);
 *   - any change to an evidence cell, that is, any copy cell other than `label` and `notes`;
 *   - a label other than empty, `same`, `different`, or `unsure`.
 *
 * The result is the full queue, in its own row order, with `label` and `notes` from the copy.
 *
 * It never writes a label of its own.
 */
object LabelJoin:

  private def duplicates(ids: Vector[String]): Vector[String] =
    ids.groupBy(identity).collect { case (k, v) if v.size > 1 => k }.toVector.sorted

  private def sample(ids: Vector[String]): String =
    ids.take(5).mkString(", ") + (if ids.size > 5 then s", and ${ids.size - 5} more" else "")

  private def checkHeaders(full: Tsv, copy: Tsv): Either[String, Unit] =
    if full.header != ReviewQueue.Columns then Left("the full queue has another header")
    else if copy.header != ReviewQueue.LabelingColumns then
      Left("the labelling copy header is not the labelling-copy header")
    else Right(())

  private def noLabels(fullText: String): Either[String, Unit] =
    ReviewQueue.checkNoLabels(fullText).left.map(_ => "the full queue already holds labels")

  private def checkIds(full: Tsv, copy: Tsv): Either[String, Unit] =
    val fullIds = full.rows.map(_(full.col("pair_id")))
    val copyIds = copy.rows.map(_(copy.col("pair_id")))
    val dupFull = duplicates(fullIds)
    val dupCopy = duplicates(copyIds)
    val unknown = copyIds.filterNot(fullIds.toSet.contains).sorted
    val missing = fullIds.filterNot(copyIds.toSet.contains).sorted
    if dupFull.nonEmpty then Left(s"duplicate pair_id in the full queue: ${sample(dupFull)}")
    else if dupCopy.nonEmpty then Left(s"duplicate pair_id in the copy: ${sample(dupCopy)}")
    else if unknown.nonEmpty then Left(s"unknown pair_id in the copy: ${sample(unknown)}")
    else if missing.nonEmpty then Left(s"pair_id missing from the copy: ${sample(missing)}")
    else Right(())

  private def checkCells(full: Tsv, copy: Tsv): Either[String, Unit] =
    val byId     = copy.rows.map(r => r(copy.col("pair_id")) -> r).toMap
    val evidence = ReviewQueue.LabelingColumns.filterNot(ReviewQueue.Editable.contains)

    val changed = full.rows.flatMap { r =>
      val pid   = r(full.col("pair_id"))
      val cells = byId(pid)
      evidence.filter(c => cells(copy.col(c)) != r(full.col(c))).map(c => s"$pid column $c")
    }

    val li      = copy.col(ReviewQueue.LabelColumn)
    val allowed = "" +: ReviewQueue.AllowedLabels
    val bad     = copy.rows.map(_(li)).filterNot(allowed.contains).distinct.sorted
    if changed.nonEmpty then Left(s"evidence cells changed: ${sample(changed)}")
    else if bad.nonEmpty then Left(s"bad label: ${sample(bad)}")
    else Right(())

  private def merge(full: Tsv, copy: Tsv): String =
    val byId = copy.rows.map(r => r(copy.col("pair_id")) -> r).toMap
    val pi   = full.col("pair_id")
    val fl   = full.col(ReviewQueue.LabelColumn)
    val fn   = full.col(ReviewQueue.NotesColumn)
    val cl   = copy.col(ReviewQueue.LabelColumn)
    val cn   = copy.col(ReviewQueue.NotesColumn)

    val rows = full.rows.map { r =>
      val c = byId(r(pi))
      r.updated(fl, c(cl)).updated(fn, c(cn))
    }

    ReviewQueue.render(rows)

  def join(fullText: String, labelledText: String): Either[String, String] =
    for
      full     <- Tsv.parse(fullText, "full queue")
      labelled <- Tsv.parse(labelledText, "labelling copy")
      _        <- checkHeaders(full, labelled)
      _        <- noLabels(fullText)
      _        <- checkIds(full, labelled)
      _        <- checkCells(full, labelled)
    yield merge(full, labelled)

/**
 * Joins a labelled labelling copy into the full queue (labelling use). Usage:
 *
 * {{{
 *   entityResolution/runMain scholarchain.entityresolution.review.LabelJoinMain \
 *     --queue <full queue TSV> --labelled <labelled copy TSV> --out <new file>
 * }}}
 *
 * The output file must not exist yet; the two inputs are never written.
 */
object LabelJoinMain:
  def main(args: Array[String]): Unit =
    def value(flag: String): Either[String, String] =
      val i = args.indexOf(flag)
      if i < 0 || i + 1 >= args.length then Left(s"missing $flag <path>") else Right(args(i + 1))
    def read(p: Path): Either[String, String] =
      if !Files.isRegularFile(p) then Left(s"$p does not exist")
      else Right(new String(Files.readAllBytes(p), StandardCharsets.UTF_8))
    val result = for
      q   <- value("--queue")
      l   <- value("--labelled")
      o   <- value("--out")
      _   <- Either.cond(!Files.exists(Paths.get(o)), (), s"$o exists; refusing to overwrite it")
      qt  <- read(Paths.get(q))
      lt  <- read(Paths.get(l))
      out <- LabelJoin.join(qt, lt)
    yield
      Files.write(Paths.get(o), out.getBytes(StandardCharsets.UTF_8))
      out
    result match
      case Left(e) =>
        System.err.println(s"label join failed: $e")
        sys.exit(1)
      case Right(out) =>
        println(s"LABEL_JOIN rows=${out.count(_ == '\n') - 1}")
