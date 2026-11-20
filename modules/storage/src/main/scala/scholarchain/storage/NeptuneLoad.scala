package scholarchain.storage

import scholarchain.core.*

// ---------------------------------------------------------------------------------------------
// Neptune bulk load (work order 05, prompt item 2). The Spark export writes openCypher CSV files
// (`docs/agent-runs/phase-07/work-order-03-report.md`); this file validates them against the N1
// rules and the expected headers, checks the coauthor edges against their evidence, and drives the
// bulk loader (N2) through a port. Nothing here deletes graph data: a bulk load only adds or
// updates, and deleting is a human-gated action.
// ---------------------------------------------------------------------------------------------

/**
 * One CSV field; `quoted` distinguishes `""` (an empty string) from an empty cell (no value, N1).
 */
final case class CsvField(value: String, quoted: Boolean)

/** One CSV record and the 1-based line on which it starts. */
final case class CsvRecord(line: Long, fields: Vector[CsvField])

/**
 * RFC 4180 parser (N1: "RFC 4180 CSV, UTF-8"): `,` separates fields, `"` quotes a field, `""`
 * inside a quoted field is one `"`, and a quoted field may hold `,`, CR, and LF. A record ends at
 * an unquoted LF or CRLF. Errors (an unterminated quote, text after a closing quote, a `"` inside
 * an unquoted field) name their line.
 */
object Csv:
  def parse(text: String): Either[(Long, String), Vector[CsvRecord]] =
    val out              = Vector.newBuilder[CsvRecord]
    val fields           = Vector.newBuilder[CsvField]
    val sb               = new java.lang.StringBuilder
    var line             = 1L
    var start            = 1L
    var i                = 0
    var quoted           = false // the current field started with a quote
    var inQuote          = false // inside the quotes of the current field
    var closed           = false // the current field's closing quote was seen
    var any              = false // the current record has content
    var err              = Option.empty[(Long, String)]
    def endField(): Unit =
      fields += CsvField(sb.toString, quoted)
      sb.setLength(0)
      quoted = false
      closed = false
    def endRecord(): Unit =
      endField()
      out += CsvRecord(start, fields.result())
      fields.clear()
      any = false
    val n = text.length
    while err.isEmpty && i < n do
      val c = text.charAt(i)
      if inQuote then
        if c == '"' then
          if i + 1 < n && text.charAt(i + 1) == '"' then
            sb.append('"')
            i += 1
          else
            inQuote = false
            closed = true
        else
          if c == '\n' then line += 1
          sb.append(c)
      else
        c match
          case ',' =>
            any = true
            endField()
          case '\n' =>
            endRecord()
            line += 1
            start = line
          case '\r' if i + 1 < n && text.charAt(i + 1) == '\n' =>
            () // the LF ends the record
          case '"' =>
            if sb.length == 0 && !quoted then
              quoted = true
              inQuote = true
              any = true
            else err = Some((line, "a quote inside an unquoted field or after a closing quote"))
          case other =>
            if closed then err = Some((line, "text after a closing quote"))
            else
              sb.append(other)
              any = true
      i += 1
    if err.isEmpty && inQuote then err = Some((start, "unterminated quoted field"))
    if err.isEmpty && (any || sb.length > 0 || quoted) then endRecord()
    err.toLeft(out.result())

/** Property value types of the openCypher load format (N1). */
enum CsvType(val wire: String):
  case Bool     extends CsvType("Bool")
  case Boolean  extends CsvType("Boolean")
  case Byte     extends CsvType("Byte")
  case Short    extends CsvType("Short")
  case Int      extends CsvType("Int")
  case Long     extends CsvType("Long")
  case Float    extends CsvType("Float")
  case Double   extends CsvType("Double")
  case String   extends CsvType("String")
  case DateTime extends CsvType("DateTime")

object CsvType:
  def fromWire(s: String): Option[CsvType] = values.find(_.wire == s)

/**
 * Header rules of the openCypher CSV format (N1). Node files start with `:ID` and `:LABEL`;
 * relationship files with `:ID` (required because `userProvidedEdgeIds` is true, N2), `:START_ID`,
 * `:END_ID`, and `:TYPE`. Every other column is `name:Type` with an N1 type. No header holds a
 * space, comma, CR, or LF. Names are distinct. ID spaces (`:ID(space)`) are not used by the export
 * and are refused.
 */
object NeptuneHeader:
  val NodeSystem: Vector[String] = Vector(":ID", ":LABEL")
  val EdgeSystem: Vector[String] = Vector(":ID", ":START_ID", ":END_ID", ":TYPE")
  private val PropertyName       = "^[A-Za-z][A-Za-z0-9_]*$".r

  /** `(name, type)` of a property header `name:Type`. */
  def property(h: String): Either[String, (String, CsvType)] =
    h.split(":", -1).toVector match
      case Vector(name, t) if PropertyName.matches(name) =>
        CsvType.fromWire(t).map(name -> _).toRight(s"header '$h': type '$t' is not an N1 type")
      case _ => Left(s"header '$h' is not name:Type")

  def errors(role: GraphElementRole, header: Vector[String]): Vector[String] =
    val system  = if role == GraphElementRole.Node then NodeSystem else EdgeSystem
    val illegal = header.filter(h => h.exists(c => c == ' ' || c == ',' || c == '\r' || c == '\n'))
    Vector(
      Option.when(illegal.nonEmpty)(
        s"headers ${illegal.map(h => s"'$h'").mkString(", ")} hold a space, comma, CR, or LF (N1)"
      ),
      Option.when(header.take(system.size) != system)(
        s"a ${role.wire} file starts with ${system.mkString(",")}, was ${header.take(system.size).mkString(",")}"
      ),
      Option.when(header.distinct.size != header.size)("header names repeat")
    ).flatten ++ header
      .drop(system.size)
      .filterNot(illegal.contains)
      .flatMap(h => property(h).left.toOption)

/**
 * The expected header of each label, mirroring `Export.neptune` in `modules/spark` (read only; no
 * compile-time dependency, per the module rules). Golden copies live in
 * `src/test/resources/neptune/headers/`; a test keeps the three in step.
 */
object NeptuneSchema:
  val Researcher: String     = "Researcher"
  val CoauthoredWith: String = "COAUTHORED_WITH"

  val expected: Map[String, (GraphElementRole, Vector[String])] = Map(
    Researcher -> (
      GraphElementRole.Node,
      Vector(
        ":ID",
        ":LABEL",
        "name:String",
        "normalizedName:String",
        "mentionCount:Int"
      )
    ),
    "Work" -> (
      GraphElementRole.Node,
      Vector(
        ":ID",
        ":LABEL",
        "name:String",
        "year:Int",
        "doi:String",
        "venueId:String"
      )
    ),
    "Venue" -> (GraphElementRole.Node, Vector(":ID", ":LABEL", "name:String", "venueType:String")),
    "Institution" -> (
      GraphElementRole.Node,
      Vector(
        ":ID",
        ":LABEL",
        "name:String",
        "countryCode:String"
      )
    ),
    "Topic"        -> (GraphElementRole.Node, Vector(":ID", ":LABEL", "name:String")),
    "AUTHORED"     -> (GraphElementRole.Edge, NeptuneHeader.EdgeSystem :+ "mentionCount:Int"),
    CoauthoredWith -> (
      GraphElementRole.Edge,
      NeptuneHeader.EdgeSystem ++ Vector(
        "window:String",
        "startYear:Int",
        "endYear:Int",
        "jointPublicationCount:Long",
        "weight:Double",
        "firstYear:Int",
        "lastYear:Int",
        "coauthorEdgeId:String"
      )
    ),
    "PUBLISHED_IN" -> (GraphElementRole.Edge, NeptuneHeader.EdgeSystem),
    "HAS_TOPIC"    -> (GraphElementRole.Edge, NeptuneHeader.EdgeSystem :+ "score:Double")
  )

  /** Load order of the node labels; nodes always precede edges. */
  val nodeOrder: Vector[String] = Vector(Researcher, "Work", "Venue", "Institution", "Topic")

  /**
   * The run-stamp property (Phase 8). Storage adds it while staging the bulk-load files
   * ([[NeptuneStaging]]), so the Spark export does not change: every node and edge Neptune loads
   * carries `runId` = the load manifest's run, and every read template filters on it.
   */
  val RunProperty: String = "runId"
  val RunColumn: String   = s"$RunProperty:String"

  /** The header of a staged file of `label`: the expected export header plus [[RunColumn]]. */
  def staged(label: String): Option[Vector[String]] = expected.get(label).map(_._2 :+ RunColumn)

/**
 * Staging of the bulk-load files (Phase 8). The validated export files are copied, one staged file
 * per export part file, to the graph area under `<graph prefix>neptune-staging/<label>-<12 hex of
 * the table name>/snapshot=<s>/run_id=<r>/<part file name>`, with one more column `runId:String`
 * holding the run, and loaded from there. The copy is RFC 4180 again: each field is written back
 * exactly as parsed (quoted fields stay quoted, with `""` for a quote), so the export values are
 * unchanged. Staged objects are write-once ([[WriteOnceObjects]]): a replay of the same run writes
 * nothing, and a different body under the same key is a conflict, never an overwrite. Only
 * `part-*.csv` files are staged, so the source prefix holds nothing else for Neptune to load (N1).
 */
object NeptuneStaging:
  val Product: String = "neptune-staging"
  val Domain: String  = "scholarchain/neptune-staging/v1"

  /** The product path of an entry's staged files. */
  def product(e: LoadManifestEntry): String =
    val label = e.neptune
      .map(_.label)
      .getOrElse("entry")
      .toLowerCase(java.util.Locale.ROOT)
      .map(c => if (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') then c else '-')
    s"$Product/$label-${StableHash.idHash(Domain, e.tableName).take(12)}"

  private def field(f: CsvField): String =
    if f.quoted then "\"" + f.value.replace("\"", "\"\"") + "\"" else f.value

  /** The staged text of one parsed export file (header first): every row gains `runId`. */
  def render(records: Vector[CsvRecord], runId: String): String =
    records.zipWithIndex
      .map((r, i) => (r.fields.map(field) :+ (if i == 0 then NeptuneSchema.RunColumn else runId)))
      .map(_.mkString(",") + "\n")
      .mkString

  /** Parse the staged text back: header `header`, `rows` rows, each ending in `runId`. */
  def check(text: String, header: Vector[String], rows: Int, runId: String): Either[String, Unit] =
    Csv.parse(text) match
      case Left((n, msg)) => Left(s"staged file does not parse at line $n: $msg")
      case Right(rs)      =>
        if rs.isEmpty || rs.head.fields.map(_.value) != header then
          Left("staged header differs from the expected staged header")
        else if rs.size - 1 != rows then Left(s"staged file has ${rs.size - 1} rows, not $rows")
        else if !rs.tail.forall(r => r.fields.size == header.size && r.fields.last.value == runId)
        then Left("a staged row lacks the run column")
        else Right(())

/** Why a graph file or row was refused. Any reject refuses the whole manifest load. */
enum GraphRejectReason(val wire: String):
  case BadHeader           extends GraphRejectReason("BAD_HEADER")
  case HeaderMismatch      extends GraphRejectReason("HEADER_MISMATCH")
  case ParseError          extends GraphRejectReason("CSV_PARSE_ERROR")
  case ColumnCount         extends GraphRejectReason("COLUMN_COUNT")
  case BadValue            extends GraphRejectReason("BAD_VALUE")
  case BlankId             extends GraphRejectReason("BLANK_ID")
  case WrongLabel          extends GraphRejectReason("WRONG_LABEL")
  case DuplicateId         extends GraphRejectReason("DUPLICATE_ID")
  case MissingEndpoint     extends GraphRejectReason("MISSING_ENDPOINT")
  case SelfLoop            extends GraphRejectReason("SELF_LOOP")
  case BadCount            extends GraphRejectReason("BAD_COUNT")
  case BadYears            extends GraphRejectReason("BAD_YEARS")
  case MissingEvidence     extends GraphRejectReason("MISSING_EVIDENCE")
  case MalformedEvidence   extends GraphRejectReason("MALFORMED_EVIDENCE")
  case EvidenceMismatch    extends GraphRejectReason("EVIDENCE_MISMATCH")
  case UnexpectedFile      extends GraphRejectReason("UNEXPECTED_FILE")
  case RowCountMismatch    extends GraphRejectReason("ROW_COUNT_MISMATCH")
  case LogicalHashMismatch extends GraphRejectReason("LOGICAL_HASH_MISMATCH")

/** One refused file or row, with its file and line (line 0: the whole file or entry). */
final case class GraphReject(
    tableName: String,
    file: String,
    line: Long,
    reason: GraphRejectReason,
    detail: String
)

/** Result of validating one manifest; `ignoredFiles` are `_`- or `.`-prefixed marker files. */
final case class NeptuneValidation(
    rejects: Vector[GraphReject],
    rowsRead: Map[String, Long],
    ignoredFiles: Vector[String],
    truncated: Boolean
):
  def ok: Boolean = rejects.isEmpty

/**
 * Header, row, and evidence validation of a `NEPTUNE` manifest before any load (work order 05 items
 * 2, 3, and 7).
 *
 * Per entry: the label is in [[NeptuneSchema]] with the entry's role; every file under the entry's
 * prefix is a `part-*.csv` data file or a marker file starting with `_` or `.` (reported in
 * `ignoredFiles`; anything else would also be loaded by Neptune, which reads every object under the
 * `source` prefix, N1); each data file's header passes [[NeptuneHeader]] and equals the expected
 * header; each row has one value per column, every typed value parses as its N1 type, system
 * columns are non-blank, `:LABEL` or `:TYPE` equals the entry label, and `:ID` is unique in the
 * entry (N2: duplicates are resolved non-deterministically, so they are refused). When an entry has
 * no rejects, its row count and its `LogicalTableHash` (each row the object from header name to
 * typed value, null for an empty cell, as the export computes it) must equal the manifest's.
 *
 * `COAUTHORED_WITH` rows also need: both endpoints are Researcher `:ID`s of the same manifest;
 * start differs from end; `jointPublicationCount >= 1`;
 * `startYear <= firstYear <= lastYear <= endYear`; `window` names a manifest window with those
 * bounds; `coauthorEdgeId` is a valid [[CoauthorEdgeId]] and, when the `DYNAMODB` manifest of the
 * same run is given, names a `coauthor-edge` record with the same endpoints and window and with
 * supporting works.
 *
 * Collection stops after `maxRejects` rejects (`truncated`). Memory: the Researcher ID set, the
 * `:ID` set of one entry, and the coauthor evidence map are held in memory, which suits the bounded
 * slices; a full-scale load needs an external check (recorded as a risk).
 */
final class NeptuneValidator(maxRejects: Int):
  private val PartFile = "^part-[^/]*\\.csv$".r

  private final class Enough extends Exception(null, null, false, false)

  def validate(
      m: LoadManifest,
      files: ExportFiles,
      dynamo: Option[(LoadManifest, ExportFiles)]
  ): Either[StorageError, NeptuneValidation] =
    for
      evidence <- dynamo.fold[Either[StorageError, Option[Map[String, CoauthorEdge]]]](Right(None))(
        (dm, df) => coauthorEvidence(m, dm, df).map(Some(_))
      )
      out <- run(m, files, evidence)
    yield out

  private def run(
      m: LoadManifest,
      files: ExportFiles,
      evidence: Option[Map[String, CoauthorEdge]]
  ): Either[StorageError, NeptuneValidation] =
    var rejects = Vector.empty[GraphReject]
    var ignored = Vector.empty[String]
    var rows    = Map.empty[String, Long]
    def reject(t: String, f: String, n: Long, r: GraphRejectReason, d: String): Unit =
      rejects :+= GraphReject(t, f, n, r, d)
      if rejects.size >= maxRejects then throw Enough()
    val entries   = ordered(m.entries)
    val labels    = m.entries.flatMap(_.neptune.map(_.label))
    var listError = Option.empty[StorageError]
    var researchers: Option[scala.collection.Set[String]] = None
    val truncated                                         =
      try
        if labels.contains(NeptuneSchema.CoauthoredWith) && !labels.contains(
            NeptuneSchema.Researcher
          )
        then
          reject(
            "",
            "",
            0,
            GraphRejectReason.MissingEndpoint,
            "a COAUTHORED_WITH entry needs the Researcher node entry of the same manifest"
          )
        entries.foreach { e =>
          if listError.isEmpty then
            entry(m, e, files, researchers, evidence, reject, f => ignored :+= f) match
              case Left(err)           => listError = Some(err)
              case Right((count, ids)) =>
                rows += e.tableName -> count
                if e.neptune.exists(_.label == NeptuneSchema.Researcher) then
                  researchers = Some(ids)
        }
        false
      catch case _: Enough => true
    listError.toLeft(NeptuneValidation(rejects, rows, ignored, truncated))

  /** Nodes in [[NeptuneSchema.nodeOrder]], then edges in manifest order. */
  def ordered(entries: Vector[LoadManifestEntry]): Vector[LoadManifestEntry] =
    val (nodes, edges) = entries.partition(_.neptune.exists(_.role == GraphElementRole.Node))
    val rank           = (e: LoadManifestEntry) =>
      e.neptune
        .map(n => NeptuneSchema.nodeOrder.indexOf(n.label))
        .filter(_ >= 0)
        .getOrElse(Int.MaxValue)
    nodes.sortBy(rank) ++ edges

  private def entry(
      m: LoadManifest,
      e: LoadManifestEntry,
      files: ExportFiles,
      researchers: Option[scala.collection.Set[String]],
      evidence: Option[Map[String, CoauthorEdge]],
      reject: (String, String, Long, GraphRejectReason, String) => Unit,
      ignore: String => Unit
  ): Either[StorageError, (Long, scala.collection.Set[String])] =
    val t    = e.tableName
    val spec = e.neptune.get // present in every entry of a valid NEPTUNE manifest
    var bad  = false
    def rej(f: String, n: Long, r: GraphRejectReason, d: String): Unit =
      bad = true
      reject(t, f, n, r, d)
    files.listFiles(e.path).map { all =>
      val ids     = scala.collection.mutable.HashMap.empty[String, (String, Long)]
      var count   = 0L
      var partial = LogicalTableHash.Partial.empty
      NeptuneSchema.expected.get(spec.label) match
        case None =>
          rej(
            "",
            0,
            GraphRejectReason.HeaderMismatch,
            s"label '${spec.label}' has no expected header"
          )
        case Some((role, _)) if role != spec.role =>
          rej("", 0, GraphRejectReason.HeaderMismatch, s"'${spec.label}' is a ${role.wire} label")
        case Some((role, expected)) =>
          all.foreach { f =>
            val name = ExportFiles.fileName(f)
            if PartFile.matches(name) then
              files.readLines(f) match
                case Left(err)    => rej(f, 0, GraphRejectReason.ParseError, err.message)
                case Right(lines) =>
                  Csv.parse(lines.mkString("\n")) match
                    case Left((n, msg)) => rej(f, n, GraphRejectReason.ParseError, msg)
                    case Right(records) if records.isEmpty =>
                      rej(f, 0, GraphRejectReason.BadHeader, "the file has no header line")
                    case Right(records) =>
                      val header = records.head.fields.map(_.value)
                      val herrs  = NeptuneHeader.errors(role, header)
                      if herrs.nonEmpty then
                        rej(f, records.head.line, GraphRejectReason.BadHeader, herrs.mkString("; "))
                      else if header != expected then
                        rej(
                          f,
                          records.head.line,
                          GraphRejectReason.HeaderMismatch,
                          s"header ${header.mkString(",")} differs from ${expected.mkString(",")}"
                        )
                      else
                        val cols = ColumnTypes(header)
                        records.tail.foreach { r =>
                          count += 1
                          row(m, spec, cols, f, r, ids, researchers, evidence, rej) match
                            case Some(v) => partial = partial ++ LogicalTableHash.Partial.ofRow(v)
                            case None    => ()
                        }
            else if name.startsWith("_") || name.startsWith(".") then ignore(f)
            else
              rej(
                f,
                0,
                GraphRejectReason.UnexpectedFile,
                "Neptune loads every object under the source prefix; only part-*.csv files belong there"
              )
          }
      if !bad then
        if count != e.rowCount then
          rej(
            "",
            0,
            GraphRejectReason.RowCountMismatch,
            s"read $count rows; the manifest says ${e.rowCount}"
          )
        else if partial.result != e.logicalContentHash then
          rej(
            "",
            0,
            GraphRejectReason.LogicalHashMismatch,
            s"logical hash ${partial.result} differs from the manifest's ${e.logicalContentHash}"
          )
      (count, ids.keySet)
    }

  /** Column names, types, and positions of one validated header. */
  private final case class ColumnTypes(header: Vector[String]):
    val names: Vector[String] =
      header.map(h => if h.startsWith(":") then h else h.takeWhile(_ != ':'))
    val types: Vector[Option[CsvType]] =
      header.map(h =>
        if h.startsWith(":") then None else NeptuneHeader.property(h).toOption.map(_._2)
      )
    def index(name: String): Int = names.indexOf(name)

  private def typed(t: Option[CsvType], f: CsvField): Either[String, RowValue] =
    if f.value.isEmpty && !f.quoted then Right(RowValue.Null) // N1: an empty cell is no value
    else
      t match
        case None | Some(CsvType.String) | Some(CsvType.DateTime) => Right(RowValue.Text(f.value))
        case Some(CsvType.Bool) | Some(CsvType.Boolean)           =>
          f.value.toLowerCase(java.util.Locale.ROOT) match
            case "true"  => Right(RowValue.Bool(true))
            case "false" => Right(RowValue.Bool(false))
            case other   => Left(s"'$other' is not a boolean")
        case Some(CsvType.Byte)  => int(f.value, Byte.MinValue.toLong, Byte.MaxValue.toLong)
        case Some(CsvType.Short) => int(f.value, Short.MinValue.toLong, Short.MaxValue.toLong)
        case Some(CsvType.Int)   => int(f.value, Int.MinValue.toLong, Int.MaxValue.toLong)
        case Some(CsvType.Long)  => int(f.value, Long.MinValue, Long.MaxValue)
        case Some(CsvType.Float) | Some(CsvType.Double) =>
          f.value.toDoubleOption.map(RowValue.Float64(_)).toRight(s"'${f.value}' is not a number")

  private def int(s: String, lo: Long, hi: Long): Either[String, RowValue] =
    s.toLongOption
      .filter(v => v >= lo && v <= hi)
      .map(RowValue.Int64(_))
      .toRight(
        s"'$s' is not an integer in [$lo, $hi]"
      )

  private def row(
      m: LoadManifest,
      spec: NeptuneLoadSpec,
      cols: ColumnTypes,
      f: String,
      r: CsvRecord,
      ids: scala.collection.mutable.HashMap[String, (String, Long)],
      researchers: Option[scala.collection.Set[String]],
      evidence: Option[Map[String, CoauthorEdge]],
      rej: (String, Long, GraphRejectReason, String) => Unit
  ): Option[RowValue] =
    val n = r.line
    if r.fields.size != cols.header.size then
      rej(
        f,
        n,
        GraphRejectReason.ColumnCount,
        s"${r.fields.size} values for ${cols.header.size} columns"
      )
      None
    else
      val values = cols.types.zip(r.fields).zip(cols.header).map { case ((t, v), h) =>
        typed(t, v).left.map(msg => s"$h: $msg")
      }
      values.collectFirst { case Left(msg) => msg } match
        case Some(msg) =>
          rej(f, n, GraphRejectReason.BadValue, msg)
          None
        case None =>
          val vs                 = values.collect { case Right(v) => v }
          def text(name: String) = vs(cols.index(name)) match
            case RowValue.Text(s) => Some(s)
            case _                => None
          def number(name: String) = vs(cols.index(name)) match
            case RowValue.Int64(x) => Some(x)
            case _                 => None
          val system = if spec.role == GraphElementRole.Node then Vector(":ID", ":LABEL")
          else Vector(":ID", ":START_ID", ":END_ID", ":TYPE")
          val blank = system.filter(s => text(s).forall(_.trim.isEmpty))
          val kind  = if spec.role == GraphElementRole.Node then ":LABEL" else ":TYPE"
          if blank.nonEmpty then
            rej(f, n, GraphRejectReason.BlankId, s"${blank.mkString(", ")} blank")
          else if !text(kind).contains(spec.label) then
            rej(
              f,
              n,
              GraphRejectReason.WrongLabel,
              s"$kind is '${text(kind).getOrElse("")}', not '${spec.label}'"
            )
          else
            val id = text(":ID").get
            ids.get(id) match
              case Some((pf, pl)) =>
                rej(
                  f,
                  n,
                  GraphRejectReason.DuplicateId,
                  s":ID '$id' repeats (first at $pf line $pl)"
                )
              case None =>
                ids(id) = (f, n)
                if spec.label == NeptuneSchema.CoauthoredWith then
                  coauthor(m, f, n, text, number, researchers, evidence, rej)
          Some(RowValue.Obj(cols.header.zip(vs)))

  private def coauthor(
      m: LoadManifest,
      f: String,
      n: Long,
      text: String => Option[String],
      number: String => Option[Long],
      researchers: Option[scala.collection.Set[String]],
      evidence: Option[Map[String, CoauthorEdge]],
      rej: (String, Long, GraphRejectReason, String) => Unit
  ): Unit =
    val start  = text(":START_ID").get
    val end    = text(":END_ID").get
    val known  = researchers.getOrElse(Set.empty[String])
    val years  = Vector("startYear", "firstYear", "lastYear", "endYear").map(number)
    val window = text("window")
    if !known.contains(start) || !known.contains(end) then
      rej(
        f,
        n,
        GraphRejectReason.MissingEndpoint,
        Vector(start, end).filterNot(known.contains).map(id => s"'$id'").mkString(", ") +
          " is not a Researcher :ID of this manifest"
      )
    else if start == end then
      rej(f, n, GraphRejectReason.SelfLoop, s"'$start' coauthors with itself")
    else if !number("jointPublicationCount").exists(_ >= 1) then
      rej(f, n, GraphRejectReason.BadCount, "jointPublicationCount must be >= 1")
    else if years.exists(_.isEmpty) || years.flatten.sliding(2).exists(p => p(0) > p(1)) then
      rej(
        f,
        n,
        GraphRejectReason.BadYears,
        s"need startYear <= firstYear <= lastYear <= endYear, were ${years.map(_.fold("-")(_.toString)).mkString(", ")}"
      )
    else if !window.exists(w =>
        m.windows.exists(x =>
          x.name == w && x.window.startYear.toLong == years(
            0
          ).get && x.window.endYear.toLong == years(3).get
        )
      )
    then
      rej(
        f,
        n,
        GraphRejectReason.BadYears,
        s"window '${window.getOrElse("")}' is not a manifest window with bounds ${years(0).get}-${years(3).get}"
      )
    else
      text("coauthorEdgeId").filter(_.trim.nonEmpty) match
        case None      => rej(f, n, GraphRejectReason.MissingEvidence, "coauthorEdgeId is blank")
        case Some(eid) =>
          CoauthorEdgeId.validate(eid) match
            case Left(msg) => rej(f, n, GraphRejectReason.MalformedEvidence, msg)
            case Right(_)  =>
              evidence.foreach { ev =>
                ev.get(eid) match
                  case None =>
                    rej(f, n, GraphRejectReason.EvidenceMismatch, s"no coauthor-edge record '$eid'")
                  case Some(c) =>
                    val w = YearWindow(years(0).get.toInt, years(3).get.toInt)
                    if Set(c.researcherA, c.researcherB) != Set(start, end) then
                      rej(
                        f,
                        n,
                        GraphRejectReason.EvidenceMismatch,
                        s"'$eid' joins ${c.researcherA} and ${c.researcherB}, not $start and $end"
                      )
                    else if c.window != w then
                      rej(
                        f,
                        n,
                        GraphRejectReason.EvidenceMismatch,
                        s"'$eid' has window ${c.window}, not $w"
                      )
                    else if c.representativeWorkIds.isEmpty then
                      rej(
                        f,
                        n,
                        GraphRejectReason.EvidenceMismatch,
                        s"'$eid' has no supporting works"
                      )
              }

  /** `edgeId -> CoauthorEdge` from the `coauthor-edge` entry of the run's `DYNAMODB` manifest. */
  private def coauthorEvidence(
      m: LoadManifest,
      dm: LoadManifest,
      df: ExportFiles
  ): Either[StorageError, Map[String, CoauthorEdge]] =
    for
      d <- Validation
        .validate(dm)
        .left
        .map(errs => StorageError.Invalid(errs.map(e => s"${e.path}: ${e.message}").mkString("; ")))
      _ <- Either.cond(
        d.target == LoadTarget.DynamoDb && d.provenance.runId == m.provenance.runId,
        (),
        StorageError.Invalid("the evidence manifest must be the DYNAMODB manifest of the same run")
      )
      e <- d.entries
        .find(_.recordKind == RecordKind.CoauthorEdge.family)
        .toRight(StorageError.Invalid("the DYNAMODB manifest has no coauthor-edge entry"))
      fs  <- df.listFiles(e.path)
      out <- fs
        .filter(f => ExportFiles.fileName(f).matches("^part-.*\\.json$"))
        .foldLeft[Either[StorageError, Map[String, CoauthorEdge]]](Right(Map.empty)) { (acc, f) =>
          for
            a     <- acc
            lines <- df.readLines(f)
          yield a ++ lines
            .flatMap(l => Json.decode[CoauthorEdge](l).toOption.map(c => c.edgeId -> c))
        }
    yield out

/**
 * One bulk-load request (N2), as the JSON body of `POST /loader`. Boolean options are the strings
 * `"TRUE"` and `"FALSE"`, as N2 writes them. `format` is always `opencypher`, `userProvidedEdgeIds`
 * always `TRUE` (the export carries stable edge IDs), and `mode` always `NEW`: every submission is
 * a fresh job, and idempotency comes from `ArtifactRegistry`, not from the loader resuming an
 * earlier job with the same `source` (which `AUTO` would do).
 */
final case class NeptuneLoadRequest(
    source: String,
    iamRoleArn: String,
    region: String,
    failOnError: Boolean,
    parallelism: LoadParallelism,
    updateSingleCardinalityProperties: Boolean,
    queueRequest: Boolean,
    dependencies: Vector[String]
):
  val format: String               = "opencypher"
  val mode: String                 = "NEW"
  val userProvidedEdgeIds: Boolean = true

  def toJson: ujson.Obj =
    def flag(b: Boolean) = ujson.Str(if b then "TRUE" else "FALSE")
    val o                = ujson.Obj(
      "source"                            -> source,
      "format"                            -> format,
      "iamRoleArn"                        -> iamRoleArn,
      "region"                            -> region,
      "mode"                              -> mode,
      "failOnError"                       -> flag(failOnError),
      "parallelism"                       -> parallelism.wire,
      "updateSingleCardinalityProperties" -> flag(updateSingleCardinalityProperties),
      "queueRequest"                      -> flag(queueRequest),
      "userProvidedEdgeIds"               -> flag(userProvidedEdgeIds)
    )
    if dependencies.nonEmpty then o("dependencies") = ujson.Arr.from(dependencies.map(ujson.Str(_)))
    o

/** A loader job's state, from the N2 status strings. */
enum LoaderJobState:
  case Pending(status: String)
  case Completed
  case Failed(status: String, detail: String)

object LoaderJobState:
  /**
   * `LOAD_COMPLETED` is success; `LOAD_NOT_STARTED`, `LOAD_IN_QUEUE`, and `LOAD_IN_PROGRESS` are
   * pending; every other status (for example `LOAD_FAILED`,
   * `LOAD_FAILED_BECAUSE_DEPENDENCY_NOT_SATISFIED`, `LOAD_DATA_DEADLOCK`, N2) is a failure. Only
   * the last two are named in `service-limits.md`; the others are an assumption to confirm in
   * `AwsLive`.
   */
  def fromStatus(status: String, detail: String): LoaderJobState = status match
    case "LOAD_COMPLETED"                                          => Completed
    case "LOAD_NOT_STARTED" | "LOAD_IN_QUEUE" | "LOAD_IN_PROGRESS" => Pending(status)
    case other                                                     => Failed(other, detail)

/**
 * The bulk-loader port: the loader role's `neptune-db:StartLoaderJob` and
 * `neptune-db:GetLoaderJobStatus` (N3). Runtime composition never receives it; runtime reads use
 * [[OpenCypherPort]] only. Single attempt per call; never throws.
 */
trait NeptuneBulkLoadPort:
  /** Submit one job; returns its `loadId`. */
  def startLoad(request: NeptuneLoadRequest): Either[StorageError, String]
  def loadStatus(loadId: String): Either[StorageError, LoaderJobState]

/** What happened to one entry. */
enum GraphLoadOutcome:
  /** `ArtifactRegistry` already records the same logical content. */
  case Skipped(previousManifestId: String)
  case Loaded(loadId: String)
  case Failed(reason: String)

  /** Not submitted, because validation refused the manifest or an earlier step failed. */
  case NotSubmitted(reason: String)

final case class GraphEntryResult(
    tableName: String,
    label: String,
    outcome: GraphLoadOutcome,
    request: Option[NeptuneLoadRequest]
)

/**
 * @param loadState
 *   the `neptune` load state this load recorded (Phase 11): `COMPLETE` or `INCOMPLETE`; `None` when
 *   nothing was submitted and the state was left as it was
 * @param stagedForCleanup
 *   B03-12: the `s3://` URIs of the staged CSV copies this load submitted, listed only when the
 *   graph's load state is `COMPLETE` (the copies are then no longer needed). The loader never
 *   deletes them (write-once objects; deleting S3 data is human-gated): the list feeds the cleanup
 *   inventory of `scripts/cleanup.sh`. Export files are never listed.
 */
final case class NeptuneLoadResult(
    manifestId: String,
    validation: NeptuneValidation,
    entries: Vector[GraphEntryResult],
    pointer: PointerOutcome = PointerOutcome.NotMoved("not attempted"),
    loadState: Option[LoadState] = None,
    stagedForCleanup: Vector[String] = Vector.empty
):
  def succeeded: Boolean = validation.ok && entries.forall(e =>
    e.outcome match
      case _: GraphLoadOutcome.Skipped | _: GraphLoadOutcome.Loaded => true
      case _                                                        => false
  )

/**
 * Manifest-driven Neptune bulk loader (work order 05 items 1 and 7).
 *
 *   1. The manifest must be a valid `NEPTUNE` manifest with at most `maxQueuedJobs` entries (N2: 64
 *      queued jobs), and `exportRoot` must be in the configured graph bucket and prefix.
 *   2. [[NeptuneValidator]] runs first. Any reject refuses the whole load: the bulk loader reads
 *      the files as they are, so a bad row cannot be left out.
 *   3. An entry whose `ArtifactRegistry` `CURRENT` records the '''same run''' and has
 *      `sameLogicalContent` (never the file hash) is skipped, '''but only while the `neptune` load
 *      state is `COMPLETE` for that run''': its elements then carry this run's stamp. Same content
 *      from another run is reloaded, which re-stamps every element. With any other load state
 *      (`LOADING` or `INCOMPLETE` of any run, none, or `COMPLETE` for another run) a part-way load
 *      of another run may have re-stamped elements of the entry without changing its `CURRENT`, and
 *      a bulk load cannot be compared element by element, so every entry is reloaded (B35b-1, work
 *      order 36).
 *   4. '''Staging.''' Each entry to load is staged ([[NeptuneStaging]]): its part files are copied
 *      to the graph area with the extra `runId:String` column, and the job's `source` is the staged
 *      prefix, never the export prefix.
 *   5. Node entries are submitted first, edge entries after them. With `queueRequest` the edge jobs
 *      list the node jobs of this manifest as `dependencies` (N2, FIFO queue); without it the
 *      loader waits for the node jobs before submitting edges.
 *   6. `updateSingleCardinalityProperties` is always `TRUE`, because a bulk load does not update
 *      property values of existing IDs by default (N2), and `TRUE` is harmless when the IDs are
 *      new. It never depends on registry state: data can be in Neptune with no registry `CURRENT`
 *      (a job that outlived `maxStatusPolls`, or a registry write that failed after completion),
 *      and a load sent with `FALSE` would then silently keep the old property values, including the
 *      old `runId`.
 *   7. Each job is polled at most `maxStatusPolls` times. `LOAD_COMPLETED` records the entry in the
 *      registry; any other end state fails it, and `CURRENT` stays unchanged so a rerun retries.
 *   8. '''Pointer.''' When every entry is loaded or skipped, the `neptune` active-run pointer is
 *      advanced to the manifest's run ([[ActiveRunPointers.advance]]); otherwise it stays.
 *
 * '''Not done, by design.''' Nodes and edges that disappear from a new export stay in the graph: a
 * bulk load never deletes, and deleting graph data is a human-gated data-destruction action
 * (`docs/agents.md`). They keep the `runId` of the last run that loaded them, so the read templates
 * ([[CypherQueries]]), which match only elements whose `runId` is the active run, never return
 * them. Window properties alone could not tell them apart (Phase 7 review minor 3).
 *
 * '''While a load runs''' elements are updated in place, so the active run has lost the elements
 * already re-stamped. Since Phase 11 (human rulings 3 and 4) the loader accepts only
 * `load-manifest-v3.1` manifests ([[LoadGate]]; the DynamoDB evidence manifest must be of the same
 * run with the same expected counts), records the `neptune` load state `LOADING` just before the
 * first job is submitted, so every graph read fails closed (`StorageError.RunNotComplete`) until
 * the load ends, and records `COMPLETE` only when every entry is loaded or skipped and the rows
 * recorded for the run equal `expectedCounts.neptune` (else `INCOMPLETE`). A validation reject
 * submits nothing and leaves the state as it was.
 *
 * '''What the loaded count is (B35b-3).''' The bulk loader port reports a job's end state, not its
 * row totals, so a completed entry is recorded with `itemsWritten =` the entry's manifest
 * `rowCount`. The graph's loaded count is therefore the sum of the manifest `rowCount`s of the
 * entries whose jobs reported `LOAD_COMPLETED` and whose `CURRENT` records this run; it is not an
 * independent count of elements in Neptune. It stands for the rows loaded only when the requests
 * carry `failOnError` (`NeptuneSettings.failOnError`), so that any failed row fails the job. The
 * check against `expectedCounts.neptune` proves that every entry of the manifest completed and that
 * the entries' row counts add up to the run's expected count, not that Neptune holds that many
 * elements.
 *
 * Port calls run under the [[Retrier]]. A retried `startLoad` after a timeout may submit a second
 * job for the same files; with stable IDs it loads the same values, so it is harmless.
 */
final class NeptuneBulkLoader(
    port: NeptuneBulkLoadPort,
    registry: ArtifactRegistry,
    pointers: ActiveRunPointers,
    staging: WriteOnceObjects,
    settings: NeptuneSettings,
    graph: S3Location,
    retrier: Retrier,
    clock: Clock,
    sleeper: Sleeper
):
  private val validator = NeptuneValidator(settings.maxRejects)
  private val PartFile  = "^part-[^/]*\\.csv$".r

  /** The request of one entry whose staged files are under `source`. */
  def request(source: String, dependencies: Vector[String]): NeptuneLoadRequest =
    NeptuneLoadRequest(
      source,
      settings.loaderRoleArn,
      settings.region,
      settings.failOnError,
      settings.parallelism,
      updateSingleCardinalityProperties = true,
      queueRequest = settings.queueRequest,
      dependencies = if settings.queueRequest then dependencies else Vector.empty
    )

  def load(
      manifest: LoadManifest,
      files: ExportFiles,
      exportRoot: S3Location,
      dynamo: Option[(LoadManifest, ExportFiles)]
  ): Either[StorageError, NeptuneLoadResult] =
    for
      gate <- LoadGate.check(manifest, LoadTarget.Neptune)
      (m, expected) = gate
      _ <- dynamo.fold[Either[StorageError, Unit]](Right(()))((dm, _) => LoadGate.sameRun(m, dm))
      _ <- Either.cond(
        m.entries.size <= settings.maxQueuedJobs,
        (),
        StorageError.Invalid(
          s"${m.entries.size} entries exceed neptune.loader.max-queued-jobs ${settings.maxQueuedJobs} (N2)"
        )
      )
      _ <- Either.cond(
        exportRoot.bucket == graph.bucket && exportRoot.prefix.startsWith(graph.prefix) &&
          (exportRoot.prefix.isEmpty || exportRoot.prefix.endsWith("/")),
        (),
        StorageError.Invalid(
          s"export root s3://${exportRoot.bucket}/${exportRoot.prefix} is not under the graph area " +
            s"s3://${graph.bucket}/${graph.prefix}"
        )
      )
      v   <- validator.validate(m, files, dynamo)
      out <-
        if !v.ok then
          Right(
            NeptuneLoadResult(
              m.manifestId,
              v,
              validator
                .ordered(m.entries)
                .map(e =>
                  GraphEntryResult(
                    e.tableName,
                    e.neptune.get.label,
                    GraphLoadOutcome
                      .NotSubmitted(s"validation refused the manifest (${v.rejects.size} rejects)"),
                    None
                  )
                ),
              PointerOutcome.NotMoved("validation refused the manifest")
            )
          )
        else submit(m, expected, v, files)
    yield out

  /**
   * Stage the part files of `e` with the run column; returns the `s3://` source prefix of the
   * staged files.
   */
  def stage(
      m: LoadManifest,
      e: LoadManifestEntry,
      files: ExportFiles
  ): Either[StorageError, String] = staged(m, e, files).map(_._1)

  /** [[stage]], also returning the `s3://` URI of every staged object. */
  private def staged(
      m: LoadManifest,
      e: LoadManifestEntry,
      files: ExportFiles
  ): Either[StorageError, (String, Vector[String])] =
    val runId = m.provenance.runId
    for
      header <- e.neptune
        .flatMap(n => NeptuneSchema.staged(n.label))
        .toRight(StorageError.Invalid(s"${e.tableName} has no expected header"))
      all <- files.listFiles(e.path)
      parts = all.filter(f => PartFile.matches(ExportFiles.fileName(f)))
      _ <- Either.cond(
        parts.nonEmpty,
        (),
        StorageError.Invalid(s"${e.tableName} has no part-*.csv file to stage")
      )
      written <- parts.foldLeft[Either[StorageError, Vector[WriteOutcome]]](Right(Vector.empty)) {
        (acc, f) =>
          for
            done    <- acc
            lines   <- files.readLines(f)
            records <- Csv
              .parse(lines.mkString("\n"))
              .left
              .map((n, msg) => StorageError.Invalid(s"$f line $n: $msg"))
            text = NeptuneStaging.render(records, runId)
            _ <- NeptuneStaging
              .check(text, header, records.size - 1, runId)
              .left
              .map(msg => StorageError.Invalid(s"$f: $msg"))
            out <- staging.put(
              ObjectKey(
                S3Area.Graph,
                NeptuneStaging.product(e),
                m.provenance.snapshot,
                runId,
                ExportFiles.fileName(f)
              ),
              text.getBytes(java.nio.charset.StandardCharsets.UTF_8),
              SourceRef(SourceType.ScholarChain, m.provenance.snapshot, e.tableName, runId)
            )
          yield done :+ out
      }
      uris = written.map {
        case WriteOutcome.Created(b, k, _)   => s"s3://$b/$k"
        case WriteOutcome.Unchanged(b, k, _) => s"s3://$b/$k"
      }
      source = uris.head.take(uris.head.lastIndexOf('/') + 1)
      _ <- Either.cond(
        source.startsWith(s"s3://${graph.bucket}/${graph.prefix}"),
        (),
        StorageError.Invalid(s"staged source $source is not under the graph area")
      )
    yield (source, uris)

  private def submit(
      m: LoadManifest,
      expected: Long,
      v: NeptuneValidation,
      files: ExportFiles
  ): Either[StorageError, NeptuneLoadResult] =
    val ordered = validator.ordered(m.entries)
    val runId   = m.provenance.runId
    for
      previous <- ordered.foldLeft[Either[StorageError, Map[String, Option[TableLoadRecord]]]](
        Right(Map.empty)
      )((acc, e) =>
        acc.flatMap(a => registry.current(e.tableName).map(p => a + (e.tableName -> p)))
      )
      // B35b-1 (work order 36): an entry is skipped only while the graph's load state is COMPLETE
      // for this run. A bulk load cannot be compared element by element, so after a part-way load
      // of another run (LOADING or INCOMPLETE), or while the graph is COMPLETE for another run,
      // every entry is reloaded, which re-stamps every element with this run.
      graphState <- pointers.states.get(RunTarget.Neptune)
      skipAllowed = graphState.exists(_.completeFor(runId))
    yield
      var results                     = Map.empty[String, GraphEntryResult]
      var jobs                        = Vector.empty[(LoadManifestEntry, String)]
      var stagedUris                  = Map.empty[String, Vector[String]]
      def label(e: LoadManifestEntry) = e.neptune.get.label
      // LOADING is recorded once, just before the first job is submitted (Phase 11, ruling 4)
      var began                                    = Option.empty[Either[StorageError, LoadState]]
      def begin(): Either[StorageError, LoadState] =
        began.getOrElse {
          val b = pointers.states.begin(RunTarget.Neptune, runId, m.manifestId, expected)
          began = Some(b)
          b
        }
      val todo = ordered.filter { e =>
        previous(e.tableName) match
          case Some(p) if skipAllowed && p.runId == runId && e.sameLogicalContent(p.entry) =>
            results += e.tableName -> GraphEntryResult(
              e.tableName,
              label(e),
              GraphLoadOutcome.Skipped(p.loadManifestId),
              None
            )
            false
          case _ => true
      }
      val (nodes, edges) = todo.partition(_.neptune.exists(_.role == GraphElementRole.Node))
      def start(e: LoadManifestEntry, deps: Vector[String]): Option[String] =
        staged(m, e, files).left
          .map(err => s"staging failed: ${err.message}")
          .flatMap(s =>
            begin().left.map(err => s"load state not recorded: ${err.message}").map(_ => s)
          ) match
          case Left(msg) =>
            results += e.tableName -> GraphEntryResult(
              e.tableName,
              label(e),
              GraphLoadOutcome.Failed(msg),
              None
            )
            None
          case Right((source, uris)) =>
            stagedUris += e.tableName -> uris
            val req = request(source, deps)
            retrier.run(port.startLoad(req)) match
              case Right(id) =>
                jobs :+= e             -> id
                results += e.tableName -> GraphEntryResult(
                  e.tableName,
                  label(e),
                  GraphLoadOutcome.Loaded(id),
                  Some(req)
                )
                Some(id)
              case Left(err) =>
                results += e.tableName -> GraphEntryResult(
                  e.tableName,
                  label(e),
                  GraphLoadOutcome.Failed(s"submit failed: ${err.message}"),
                  Some(req)
                )
                None
      val nodeIds = nodes.flatMap(start(_, Vector.empty))
      val nodesOk = nodeIds.size == nodes.size
      if !settings.queueRequest then
        jobs.foreach((e, id) => finish(m, e, id, results).foreach(r => results += r))
      val nodesDone =
        nodesOk && (settings.queueRequest || jobs.forall((e, _) =>
          results(e.tableName).outcome.isInstanceOf[GraphLoadOutcome.Loaded]
        ))
      val nodeJobs = jobs
      if nodesDone then edges.foreach(start(_, nodeIds))
      else
        edges.foreach(e =>
          results += e.tableName -> GraphEntryResult(
            e.tableName,
            label(e),
            GraphLoadOutcome.NotSubmitted("a node load of this manifest failed"),
            None
          )
        )
      val pending = if settings.queueRequest then jobs else jobs.drop(nodeJobs.size)
      pending.foreach((e, id) => finish(m, e, id, results).foreach(r => results += r))
      val loaded   = NeptuneLoadResult(m.manifestId, v, ordered.map(e => results(e.tableName)))
      val notClean = loaded.entries
        .filterNot(r =>
          r.outcome.isInstanceOf[GraphLoadOutcome.Loaded] ||
            r.outcome.isInstanceOf[GraphLoadOutcome.Skipped]
        )
        .map(r => s"${r.tableName} ${r.outcome}")
      // the graph's load state (Phase 11, ruling 3): COMPLETE only when every entry is loaded or
      // skipped and the rows recorded for the run equal expectedCounts.neptune
      val wrote                                          = began.exists(_.isRight)
      val state: Either[StorageError, Option[LoadState]] =
        if notClean.isEmpty || wrote then
          LoadCounts
            .recorded(registry, runId, m.entries.map(e => e.tableName -> e))
            .flatMap(n =>
              pointers.states.finish(
                RunTarget.Neptune,
                runId,
                m.manifestId,
                expected,
                n,
                Option.when(notClean.nonEmpty)(
                  s"entries not loaded cleanly: ${notClean.mkString(", ")}"
                )
              )
            )
            .map(Some(_))
        else Right(None)
      val pointer =
        if notClean.nonEmpty then
          PointerOutcome.NotMoved("entries not loaded cleanly: " + notClean.mkString(", "))
        else
          state match
            case Left(err) => PointerOutcome.NotMoved(s"load state: ${err.message}")
            case Right(_)  =>
              pointers
                .advance(
                  RunTarget.Neptune,
                  RunCandidate(
                    runId,
                    m.manifestId,
                    m.entries.map(e => LoadCompletion.of(registry.namespace, e.tableName, e))
                  )
                )
                .fold(err => PointerOutcome.NotMoved(err.message), identity)
      // B03-12: the staged copies are no longer needed once the run's graph load is COMPLETE. They
      // are write-once objects, and deleting S3 data is human-gated, so the loader lists them for
      // the cleanup inventory instead of deleting them.
      val cleanup =
        if state.toOption.flatten.exists(_.status == LoadRunStatus.Complete) then
          ordered.flatMap(e => stagedUris.getOrElse(e.tableName, Vector.empty))
        else Vector.empty
      loaded.copy(
        pointer = pointer,
        loadState = state.toOption.flatten,
        stagedForCleanup = cleanup
      )

  /** Poll one job to its end state and record a completed load; returns the updated result. */
  private def finish(
      m: LoadManifest,
      e: LoadManifestEntry,
      loadId: String,
      results: Map[String, GraphEntryResult]
  ): Option[(String, GraphEntryResult)] =
    val current = results(e.tableName)
    @scala.annotation.tailrec
    def poll(n: Int): Either[String, Unit] =
      retrier.run(port.loadStatus(loadId)) match
        case Left(err)                       => Left(s"status of $loadId failed: ${err.message}")
        case Right(LoaderJobState.Completed) => Right(())
        case Right(LoaderJobState.Failed(st, detail)) => Left(s"load $loadId ended $st: $detail")
        case Right(LoaderJobState.Pending(st))        =>
          if n >= settings.maxStatusPolls then
            Left(s"load $loadId still $st after ${settings.maxStatusPolls} status calls")
          else
            sleeper.sleep(settings.statusPollIntervalMillis)
            poll(n + 1)
    val outcome = poll(1).flatMap { _ =>
      val prev = registry.current(e.tableName).toOption.flatten
      registry
        .recordLoad(
          TableLoadRecord(
            e.tableName,
            e,
            m.manifestId,
            m.provenance.runId,
            e.rowCount,
            0L,
            0L,
            java.time.Instant.ofEpochMilli(clock.nowMillis()).toString,
            0L
          ),
          prev.map(_.revision)
        )
        .left
        .map(err => s"load $loadId completed but the registry update failed: ${err.message}")
    }
    outcome match
      case Right(_)  => None
      case Left(msg) => Some(e.tableName -> current.copy(outcome = GraphLoadOutcome.Failed(msg)))
