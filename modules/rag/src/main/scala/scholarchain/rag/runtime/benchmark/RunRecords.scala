package scholarchain.rag.runtime.benchmark

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.Using
import scala.util.control.NonFatal

// ---------------------------------------------------------------------------------------------
// The run's exported records, read directly by the benchmark generator (Phase 9 work order 06,
// M4 and rulings-04 item 3). The generator derives its expected candidate sets and rankings from
// these records with its own simple rules, never through `ResearcherResolver`, the storage rank
// indexes, or any workflow code, so the benchmark does not grade the code with its own output.
//
// Source files (the Spark run's `export/` directory, the same files the local runtime loads):
//   - `neptune/nodes/researcher/part-*.csv`: Neptune bulk-load CSV with the header columns `:ID`,
//     `name:String`, `normalizedName:String` (RFC 4180 quoting);
//   - `load/dynamodb/researcher-metrics/windowName=<window>/part-*.json` and
//     `load/dynamodb/researcher-bridges/windowName=<window>/part-*.json`: one JSON record per line,
//     with `researcherId` and the numeric attributes at the top level.
// ---------------------------------------------------------------------------------------------

// One exported Researcher node.
final case class ExportedResearcher(
    id: String,
    name: Option[String],
    normalizedName: Option[String]
)

// One exported metrics or bridge row: the researcher and its top-level numeric attributes.
final case class ExportedRow(researcherId: String, values: Map[String, Double])

trait RunRecords:
  def researchers: Either[String, Vector[ExportedResearcher]]

  // Rows of researcher-metrics in the named window.
  def metrics(window: String): Either[String, Vector[ExportedRow]]

  // Rows of researcher-bridges in the named window.
  def bridges(window: String): Either[String, Vector[ExportedRow]]

// The exported files of one Spark run (`<run root>/export`).
final class ExportRecords(exportDir: Path) extends RunRecords:
  private val ResearcherDir = Vector("neptune", "nodes", "researcher")

  private def dir(parts: Vector[String]): Path = parts.foldLeft(exportDir)(_.resolve(_))

  private def isPart(n: String, suffix: String): Boolean =
    n.startsWith("part-") && n.endsWith(suffix)

  private def parts(d: Path, suffix: String): Either[String, Vector[Path]] =
    try
      val all  = Using.resource(Files.list(d))(_.iterator.asScala.toVector)
      val kept = all.map(p => (p, p.getFileName.toString)).filter(x => isPart(x._2, suffix))
      Right(kept.sortBy(_._2).map(_._1))
    catch case NonFatal(e) => Left(s"cannot list $d: ${e.getClass.getSimpleName}")

  private def lines(p: Path): Either[String, Vector[String]] =
    try Right(Files.readAllLines(p, StandardCharsets.UTF_8).asScala.toVector)
    catch case NonFatal(e) => Left(s"cannot read $p: ${e.getClass.getSimpleName}")

  private def all[A](ps: Vector[Path])(f: Path => Either[String, Vector[A]]) =
    val start: Either[String, Vector[A]] = Right(Vector.empty)
    ps.foldLeft(start)((acc, p) => acc.flatMap(v => f(p).map(v ++ _)))

  private def col(r: Vector[String], i: Option[Int]): Option[String] =
    i.flatMap(r.lift).filter(_.nonEmpty)

  private def csvFile(p: Path): Either[String, Vector[ExportedResearcher]] =
    lines(p).flatMap { ls =>
      ls.headOption.map(Csv.split) match
        case None         => Right(Vector.empty)
        case Some(header) =>
          val ix = header.zipWithIndex.toMap
          ix.get(":ID").toRight(s"$p has no :ID column").map { id =>
            val name = ix.get("name:String")
            val norm = ix.get("normalizedName:String")
            val rows = ls.drop(1).filter(_.nonEmpty).map(Csv.split)
            rows.map(r => ExportedResearcher(r(id), col(r, name), col(r, norm)))
          }
    }

  def researchers: Either[String, Vector[ExportedResearcher]] =
    parts(dir(ResearcherDir), ".csv").flatMap(all(_)(csvFile))

  private def number(kv: (String, ujson.Value)): Option[(String, Double)] =
    kv._2.numOpt.map(n => (kv._1, n))

  private def row(line: String): Option[ExportedRow] =
    val o  = ujson.read(line).obj
    val id = o.get("researcherId").flatMap(_.strOpt)
    id.map(i => ExportedRow(i, o.toVector.flatMap(number).toMap))

  private def jsonFile(p: Path): Either[String, Vector[ExportedRow]] =
    lines(p).flatMap { ls =>
      try Right(ls.filter(_.trim.nonEmpty).flatMap(row))
      catch case NonFatal(e) => Left(s"cannot parse $p: ${e.getClass.getSimpleName}")
    }

  private def table(name: String, window: String): Either[String, Vector[ExportedRow]] =
    val d = dir(Vector("load", "dynamodb", name, s"windowName=$window"))
    parts(d, ".json").flatMap(all(_)(jsonFile))

  def metrics(window: String): Either[String, Vector[ExportedRow]] =
    table("researcher-metrics", window)

  def bridges(window: String): Either[String, Vector[ExportedRow]] =
    table("researcher-bridges", window)

// A minimal RFC 4180 field splitter for one CSV line (quoted fields, doubled quotes).
object Csv:
  def split(line: String): Vector[String] =
    val out   = Vector.newBuilder[String]
    val cur   = new java.lang.StringBuilder
    var quote = false
    var i     = 0
    while i < line.length do
      val ch = line.charAt(i)
      if quote then
        if ch == '"' && i + 1 < line.length && line.charAt(i + 1) == '"' then
          cur.append('"')
          i += 1
        else if ch == '"' then quote = false
        else cur.append(ch)
      else if ch == '"' then quote = true
      else if ch == ',' then
        out += cur.toString
        cur.setLength(0)
      else cur.append(ch)
      i += 1
    out += cur.toString
    out.result()
