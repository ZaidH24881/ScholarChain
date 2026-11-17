package scholarchain.entityresolution.evaluation

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scholarchain.entityresolution.review.Split

/**
 * One stratum of the queue's sampling design, as recorded in the queue provenance.
 *
 * `calibration` and `test` are the selected rows of the stratum in each split.
 *
 * They sum to `selected`.
 */
final case class StratumDesign(
    stratum: String,
    available: Int,
    selected: Int,
    calibration: Int,
    test: Int
):
  /** Selected rows of the stratum in `split`. */
  def selectedIn(split: Split): Int = split match
    case Split.Calibration => calibration
    case Split.Test        => test

  /**
   * Sampling weight of one row of `split`: available / selected-in-split.
   *
   * The rows of one split are the sample of that split's estimate.
   *
   * So each stands for `available / selectedIn(split)` candidates of the stratum.
   *
   * `None` when the split holds no row of the stratum.
   */
  def weightIn(split: Split): Option[Double] =
    val n = selectedIn(split)
    Option.when(n > 0)(available.toDouble / n.toDouble)

/**
 * A stratum with candidates in the input run but no row (or no decided label) in one split.
 *
 * The split's weighted estimate cannot represent it: its `available` candidates are excluded.
 *
 * It is never silently dropped: it is reported as `STRATUM_ABSENT_IN_SPLIT`.
 *
 * `reason` is set by [[SamplingDesign.decidedWeights]]: `no-decided-labels`.
 */
final case class AbsentStratum(
    stratum: String,
    split: Split,
    available: Int,
    reason: Option[String] = None
)

object AbsentStratum:
  /** The split holds no row of the stratum labelled `same` or `different`. */
  val NoDecidedLabels: String = "no-decided-labels"

/**
 * Label coverage of one stratum in one split.
 *
 * `selected` rows are in the queue; `labelled` of them carry a label (`same`, `different`, or
 * `unsure`); `decided` of them are `same` or `different`.
 */
final case class LabelCoverage(
    stratum: String,
    split: Option[Split],
    selected: Int,
    same: Int,
    different: Int,
    unsure: Int
):
  def labelled: Int = same + different + unsure

  def unlabelled: Int = selected - labelled

  def decided: Int = same + different

  def +(o: LabelCoverage): LabelCoverage =
    copy(
      selected = selected + o.selected,
      same = same + o.same,
      different = different + o.different,
      unsure = unsure + o.unsure
    )

/**
 * Per-split sampling weights, and the strata each split cannot represent.
 *
 * @param calibration
 *   stratum to available / selected-in-calibration
 * @param test
 *   stratum to available / selected-in-test
 * @param absent
 *   strata with `available > 0` and no row in a split, sorted by split and stratum
 */
final case class SplitWeights(
    calibration: Map[String, Double],
    test: Map[String, Double],
    absent: Vector[AbsentStratum] = Vector.empty
):
  def of(split: Split): Map[String, Double] = split match
    case Split.Calibration => calibration
    case Split.Test        => test

  def absentIn(split: Split): Vector[AbsentStratum] = absent.filter(_.split == split)

/**
 * The sampling design of a review queue, read from its provenance file.
 *
 * [[splitWeights]] weighs a row of split `s` in stratum `h` by `available_h / selected_{h,s}`.
 *
 * The evaluation uses [[decidedWeights]]: `available_h / decided_{h,s}` over the decided labels.
 *
 * A split's weighted metrics estimate the population of the strata with a row in that split.
 *
 * A stratum with candidates but no row in the split is excluded from that split's estimate.
 *
 * It is listed in [[SplitWeights.absent]].
 */
final case class SamplingDesign(
    queueVersion: String,
    policyVersion: String,
    strata: Map[String, StratumDesign]
):
  def splitWeights: SplitWeights =
    def of(split: Split): Map[String, Double] =
      strata.values.flatMap(s => s.weightIn(split).map(w => s.stratum -> w)).toMap
    val absent = for
      split <- Split.values.toVector
      s     <- strata.values.toVector.sortBy(_.stratum)
      if s.available > 0 && s.selectedIn(split) == 0
    yield AbsentStratum(s.stratum, split, s.available)
    SplitWeights(of(Split.Calibration), of(Split.Test), absent)

  /**
   * Label coverage of `gold` per split and stratum, sorted by split and stratum.
   *
   * `selected` is the design's count; [[check]] ties it to the gold file.
   */
  def coverage(gold: GoldSet): Vector[LabelCoverage] =
    def count(h: String, sp: Split, l: GoldLabel): Int =
      gold.rows.count(r => r.stratum == h && r.split == sp && r.label == l)
    def one(h: String, sp: Split, n: Int): LabelCoverage =
      val same      = count(h, sp, GoldLabel.Same)
      val different = count(h, sp, GoldLabel.Different)
      LabelCoverage(h, Some(sp), n, same, different, count(h, sp, GoldLabel.Unsure))
    for
      split <- Split.values.toVector
      s     <- strata.values.toVector.sortBy(_.stratum)
    yield one(s.stratum, split, s.selectedIn(split))

  /**
   * Per-split weights from the decided labels of `gold` (rulings-14, work order 31).
   *
   * A decided row (`same` or `different`) of split `s` in stratum `h` weighs `available_h /
   * decided_{h,s}`. Unlabelled and `unsure` rows carry no weight: they are treated as missing at
   * random within the stratum and split.
   *
   * A stratum with `available > 0` and no decided row in a split is absent from that split, with
   * reason `no-decided-labels`.
   *
   * With every selected row decided, this equals [[splitWeights]] apart from the reason.
   */
  def decidedWeights(gold: GoldSet): SplitWeights =
    val cov = coverage(gold)

    def of(split: Split): Map[String, Double] =
      val inSplit = cov.filter(c => c.split.contains(split) && c.decided > 0)
      inSplit.map(c => c.stratum -> strata(c.stratum).available.toDouble / c.decided).toMap
    val absent = for
      c     <- cov
      split <- c.split.toVector
      s     <- strata.get(c.stratum).toVector
      if s.available > 0 && c.decided == 0
    yield AbsentStratum(s.stratum, split, s.available, Some(AbsentStratum.NoDecidedLabels))
    SplitWeights(of(Split.Calibration), of(Split.Test), absent)

  /**
   * The gold file must be the queue this design describes.
   *
   * Every stratum's row count in the file (labeled or not) must equal its `selected`.
   *
   * Its row count in each split must equal that split's recorded count.
   *
   * No row may be in a stratum the design does not list.
   */
  def check(gold: GoldSet): Either[String, Unit] =
    val unknown = gold.strataRows.keySet.diff(strata.keySet).toVector.sorted
    val wrong   = strata.values.toVector.filter(mismatch(gold, _)).map(_.stratum).sorted
    val split   = strata.values.toVector.filter(splitMismatch(gold, _)).map(_.stratum).sorted
    if unknown.nonEmpty then Left(s"strata outside the design: ${unknown.mkString(", ")}")
    else if wrong.nonEmpty then Left(s"counts differ from the design: ${wrong.mkString(", ")}")
    else if split.nonEmpty then
      Left(s"split counts differ from the design: ${split.mkString(", ")}")
    else Right(())

  private def mismatch(gold: GoldSet, s: StratumDesign): Boolean =
    gold.strataRows.getOrElse(s.stratum, 0) != s.selected

  private def splitMismatch(gold: GoldSet, s: StratumDesign): Boolean =
    def rows(sp: Split): Int = gold.strataSplitRows.getOrElse((s.stratum, sp), 0)
    Split.values.exists(sp => rows(sp) != s.selectedIn(sp))

object SamplingDesign:
  private def str(o: ujson.Value, k: String): Option[String] =
    o.obj.get(k).collect { case ujson.Str(v) => v }

  private def int(o: ujson.Value, k: String): Option[Int] =
    o.obj.get(k).collect { case ujson.Num(v) if v == v.toInt.toDouble => v.toInt }

  private def stratum(o: ujson.Value): Either[String, StratumDesign] =
    val d = for
      s <- str(o, "stratum")
      a <- int(o, "available")
      n <- int(o, "selected")
      c <- int(o, Split.Calibration.wire)
      t <- int(o, Split.Test.wire)
      if a >= 0 && n >= 0 && n <= a && c >= 0 && t >= 0 && c + t == n
    yield StratumDesign(s, a, n, c, t)
    d.toRight(s"bad stratum entry in the provenance: ${ujson.write(o)}")

  private def all(items: Vector[ujson.Value]): Either[String, Vector[StratumDesign]] =
    val parsed = items.map(stratum)
    val ok     = parsed.collect { case Right(s) => s }
    val dup    = ok.map(_.stratum).distinct.size != ok.size
    val bad    = parsed.collectFirst { case Left(e) => e }
    if bad.nonEmpty then Left(bad.get)
    else if dup then Left("duplicate stratum in the provenance")
    else Right(ok)

  private def readJson(json: String): Either[String, ujson.Value] =
    try Right(ujson.read(json))
    catch case scala.util.control.NonFatal(e) => Left(s"unreadable provenance: ${e.getMessage}")

  private def text(js: ujson.Value, k: String): String = str(js, k).getOrElse("")

  def parse(json: String): Either[String, SamplingDesign] =
    for
      js     <- readJson(json)
      items  <- js.objOpt.flatMap(_.get("strata")).flatMap(_.arrOpt).toRight("no strata array")
      strata <- all(items.toVector)
    yield
      val byName = strata.map(s => s.stratum -> s).toMap
      SamplingDesign(text(js, "queueVersion"), text(js, "policyVersion"), byName)

  def read(path: Path): Either[String, SamplingDesign] =
    if !Files.isRegularFile(path) then Left(s"provenance file $path does not exist")
    else parse(new String(Files.readAllBytes(path), StandardCharsets.UTF_8))
