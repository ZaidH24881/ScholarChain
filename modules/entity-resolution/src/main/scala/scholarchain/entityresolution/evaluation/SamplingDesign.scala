package scholarchain.entityresolution.evaluation

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}

/** One stratum of the queue's sampling design, as recorded in the queue provenance. */
final case class StratumDesign(stratum: String, available: Int, selected: Int):
  /** Sampling weight of one selected row: available / selected; `None` when none was selected. */
  def weight: Option[Double] = Option.when(selected > 0)(available.toDouble / selected.toDouble)

/**
 * The sampling design of a review queue, read from its provenance file.
 *
 * Each gold row is weighted by available / selected of its stratum.
 *
 * Weighted metrics then estimate the input run's candidate population, not the queue mix.
 */
final case class SamplingDesign(
    queueVersion: String,
    policyVersion: String,
    strata: Map[String, StratumDesign]
):
  def weights: Map[String, Double] =
    strata.values.flatMap(s => s.weight.map(w => s.stratum -> w)).toMap

  /**
   * The gold file must be the queue this design describes.
   *
   * Every stratum's row count in the file (labeled or not) must equal its `selected`.
   *
   * No row may be in a stratum the design does not list.
   */
  def check(gold: GoldSet): Either[String, Unit] =
    val unknown = gold.strataRows.keySet.diff(strata.keySet).toVector.sorted
    val wrong   = strata.values.toVector.filter(mismatch(gold, _)).map(_.stratum).sorted
    if unknown.nonEmpty then Left(s"strata outside the design: ${unknown.mkString(", ")}")
    else if wrong.nonEmpty then Left(s"counts differ from the design: ${wrong.mkString(", ")}")
    else Right(())

  private def mismatch(gold: GoldSet, s: StratumDesign): Boolean =
    gold.strataRows.getOrElse(s.stratum, 0) != s.selected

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
      if a >= 0 && n >= 0 && n <= a
    yield StratumDesign(s, a, n)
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
