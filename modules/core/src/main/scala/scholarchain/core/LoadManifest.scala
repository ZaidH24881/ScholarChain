package scholarchain.core

import upickle.default.{ReadWriter, macroRW, read, readwriter, writeJs}
import upickle.implicits.allowUnknownKeys
import Checks.*
import ExportChecks.*

// ---------------------------------------------------------------------------------------------
// Phase 6 additions (work order 04): load manifests. One manifest per target store and producing
// Spark run describes the exported tables a loader reads. A manifest holds only logical names and
// paths relative to the run's export root; bucket names, ARNs, endpoints, table names, and index
// names are physical locations that configuration supplies at load time, so they never appear here.
//
// Repair 03 (review M1): `load-manifest-v2` replaces the never-released `load-manifest-v1`. Each
// entry's byte-level hash is renamed `fileContentHash` (process-specific for Parquet), and the
// entry gains `logicalContentHash` and `logicalHashVersion` ([[LogicalTableHash]]).
//
// Phase 7 (work order 02, Phase 6 carry-over m4): `load-manifest-v3` replaces `load-manifest-v2`,
// which no loader ever consumed. The wire shape is unchanged, but v3 rejects manifests that v2
// accepted: DynamoDB keys and S3 Vectors fields must name [[LoadableAttributes]] (never a struct
// such as `window`), every `DYNAMODB` and `S3_VECTORS` entry is loader-ready JSON Lines, and every
// manifest window has a [[WindowKey]].
//
// Phase 11 (work order 23, human ruling 3): `load-manifest-v3.1` is an additive minor version. It
// adds two top-level fields after `provenance`: `runId` (the producing run, equal to
// `provenance.runId`) and `expectedCounts` ([[StoreCounts]], the run's expected rows per serving
// store, identical in every manifest of the run). A loader marks a run COMPLETE
// ([[LoadRunStatus]]) only when every store's loaded count equals its expected count. v3 documents
// still decode and validate unchanged: the two keys are absent from the JSON and decode to `None`.
// In v3.1 both keys are required. `LoadManifest.runSetErrors` checks the manifests of one run
// against each other.
// ---------------------------------------------------------------------------------------------

/**
 * Row counts of one producing run per serving store: the graph (`NEPTUNE`), `DYNAMODB`, and the
 * vector store (`S3_VECTORS`). Ordinary `S3` exports are not a serving store and have no count.
 *
 * In a `load-manifest-v3.1` manifest these are the '''expected''' counts: for each store, the sum
 * of `rowCount` over the entries of that store's manifest of the same run. Every manifest of the
 * run carries the same value, so any one of them tells a loader what every store must hold. A
 * loader compares them with the counts it actually loaded ([[mismatches]],
 * [[LoadRunStatus.afterLoad]]).
 *
 * @param neptune
 *   rows (nodes plus edges) loaded into the graph, >= 0
 * @param dynamoDb
 *   items loaded into DynamoDB, >= 0
 * @param s3Vectors
 *   vectors loaded into S3 Vectors (one per [[SemanticSummary]] row), >= 0
 */
@allowUnknownKeys(false)
final case class StoreCounts(neptune: Long, dynamoDb: Long, s3Vectors: Long):
  /** The count of `target`; `None` for `S3`, which is not a serving store. */
  def forTarget(target: LoadTarget): Option[Long] = target match
    case LoadTarget.Neptune   => Some(neptune)
    case LoadTarget.DynamoDb  => Some(dynamoDb)
    case LoadTarget.S3Vectors => Some(s3Vectors)
    case LoadTarget.S3        => None

  /** The serving stores whose count differs between this (expected) and `loaded`, in order. */
  def mismatches(loaded: StoreCounts): Vector[LoadTarget] =
    StoreCounts.ServingStores.filter(t => forTarget(t) != loaded.forTarget(t))

object StoreCounts:
  given ReadWriter[StoreCounts] = macroRW

  /** The stores a run must load before it is COMPLETE, in wire order. */
  val ServingStores: Vector[LoadTarget] =
    Vector(LoadTarget.Neptune, LoadTarget.DynamoDb, LoadTarget.S3Vectors)

  given Validator[StoreCounts] = (c, p) =>
    Checks.nonNegative(Checks.at(p, "neptune"), c.neptune) ++
      Checks.nonNegative(Checks.at(p, "dynamoDb"), c.dynamoDb) ++
      Checks.nonNegative(Checks.at(p, "s3Vectors"), c.s3Vectors)

/**
 * A graph window by name. `name` is the window's configured name and the value of the `windowName`
 * partition column: lower-case `[a-z0-9][a-z0-9-]*` (for example `all-years`, `2015-2026`).
 * `window` has a [[WindowKey]] (years in `[0, 9999]`), the scalar that loaders store in place of
 * the struct.
 */
@allowUnknownKeys(false)
final case class NamedYearWindow(name: String, window: YearWindow)

object NamedYearWindow:
  given ReadWriter[NamedYearWindow] = macroRW

/**
 * Neptune bulk-load details of one table.
 *
 * @param role
 *   whether the file holds nodes or edges
 * @param label
 *   the openCypher node label or relationship type, `[A-Za-z][A-Za-z0-9_]*` (for example
 *   `Researcher`, `COAUTHORED_WITH`)
 */
@allowUnknownKeys(false)
final case class NeptuneLoadSpec(role: GraphElementRole, label: String)

object NeptuneLoadSpec:
  given ReadWriter[NeptuneLoadSpec] = macroRW

/**
 * DynamoDB load details of one table.
 *
 * @param logicalTable
 *   logical table name, `[a-z0-9][a-z0-9-]*`; configuration maps it to the physical table (for
 *   example through `dynamodb.table-prefix`)
 * @param partitionKey
 *   attribute used as the partition key: a key-eligible [[LoadableAttribute]] of the entry's record
 *   kind ([[LoadableAttribute.isKeyEligible]]: a required string or integer, own or derived; never
 *   a struct, list, map, boolean, decimal, or optional field)
 * @param sortKey
 *   attribute used as the sort key, when the table has one; key-eligible like `partitionKey`, and
 *   different from it. Window-scoped tables use the derived `windowKey` ([[WindowKey]]).
 */
@allowUnknownKeys(false)
final case class DynamoDbLoadSpec(
    logicalTable: String,
    partitionKey: String,
    sortKey: Option[String]
)

object DynamoDbLoadSpec:
  given ReadWriter[DynamoDbLoadSpec] = macroRW

/**
 * S3 Vectors load details of one [[SemanticSummary]] table. All names are [[LoadableAttributes]] of
 * [[SemanticSummary]] and pairwise distinct; the text field and the content-hash field are never
 * copied into metadata.
 *
 * @param summaryKind
 *   the kind of every summary in the table (one vector index per kind, chosen by configuration)
 * @param keyField
 *   field used as the vector key (normally `summaryId`): a required string attribute
 * @param textField
 *   field that is embedded (normally `text`): a required string attribute
 * @param contentHashField
 *   field holding the text's content hash (normally `contentHash`), so a loader can skip
 *   re-embedding unchanged text: a required string attribute
 * @param metadataFields
 *   attributes stored as vector metadata, distinct: own scalar or string-list fields (for example
 *   `subjectIds`) or derived attributes (for example `windowKey`, absent when the summary has no
 *   window); never `window` or `provenance`
 */
@allowUnknownKeys(false)
final case class S3VectorsLoadSpec(
    summaryKind: SummaryKind,
    keyField: String,
    textField: String,
    contentHashField: String,
    metadataFields: Vector[String]
)

object S3VectorsLoadSpec:
  given ReadWriter[S3VectorsLoadSpec] = macroRW

/**
 * One exported table.
 *
 * @param tableName
 *   logical table name, unique in the manifest: lower-case segments `[a-z0-9][a-z0-9-]*` joined by
 *   `/` (for example `communities/membership`)
 * @param recordKind
 *   the record family ([[RecordKind.family]], for example `community-membership`)
 * @param recordSchemaVersion
 *   the schema version of every row; supported by the kind named by `recordKind`
 * @param format
 *   file format: `CSV_NEPTUNE_OPENCYPHER` for `NEPTUNE` manifests; `JSONL` for `DYNAMODB` and
 *   `S3_VECTORS` manifests (loader-ready JSON Lines: one compact core-JSON record per line,
 *   decodable with the record kind's `ReadWriter`); `PARQUET` or `JSONL` for `S3` manifests
 * @param path
 *   path or prefix relative to the run's export root: non-empty `/`-separated segments without
 *   white space, `:`, `\`, `.` or `..` segments, and no leading `/`; a trailing `/` marks a prefix.
 *   Unique in the manifest.
 * @param partitionColumns
 *   Hive-style partition columns of the files under `path` (for example `windowName`), distinct
 * @param rowCount
 *   rows in the table (>= 0)
 * @param fileCount
 *   data files in the table (>= 0); 0 only when `rowCount` is 0
 * @param fileContentHash
 *   [[TableContentHash]] over the content hashes of the table's data files (a byte-level hash). It
 *   identifies these exact files, for example to check a copy. It is '''process-specific for
 *   Parquet''': Parquet footers are not byte-stable across JVM processes, so the same rows written
 *   by two runs of the same run manifest can give different values. Use `logicalContentHash` to
 *   compare table contents across runs.
 * @param logicalContentHash
 *   [[LogicalTableHash]] of the table's rows, in the version `logicalHashVersion`: independent of
 *   file format, file layout, partitioning, and row order; equal rows give equal hashes on every
 *   run. Equals [[LogicalTableHash.Empty]] exactly when `rowCount` is 0.
 * @param logicalHashVersion
 *   version of the row encoding and combine scheme of `logicalContentHash`; one of
 *   [[LogicalTableHash.Supported]] (currently `logical-table-v1`)
 * @param neptune
 *   present exactly in `NEPTUNE` manifests
 * @param dynamoDb
 *   present exactly in `DYNAMODB` manifests
 * @param s3Vectors
 *   present exactly in `S3_VECTORS` manifests; the table's records are [[SemanticSummary]]s
 *
 * '''Deciding "changed".''' A loader decides whether a table changed since a previous load by
 * `logicalContentHash` together with `logicalHashVersion` ([[sameLogicalContent]]), never by
 * `fileContentHash`: the file hash is process-specific for Parquet, so equal rows can give
 * different file hashes. Entries whose logical hash versions differ are treated as changed.
 */
@allowUnknownKeys(false)
final case class LoadManifestEntry(
    tableName: String,
    recordKind: String,
    recordSchemaVersion: String,
    format: FileFormat,
    path: String,
    partitionColumns: Vector[String],
    rowCount: Long,
    fileCount: Long,
    fileContentHash: String,
    logicalContentHash: String,
    logicalHashVersion: String,
    neptune: Option[NeptuneLoadSpec],
    dynamoDb: Option[DynamoDbLoadSpec],
    s3Vectors: Option[S3VectorsLoadSpec]
):
  /**
   * True when `previous` describes the same logical table content as this entry: equal
   * `logicalHashVersion` and equal `logicalContentHash`. `fileContentHash`, paths, file counts, and
   * formats are deliberately not compared. A loader skips a table exactly when this is true for the
   * entry of the same table in the last loaded manifest.
   */
  def sameLogicalContent(previous: LoadManifestEntry): Boolean =
    previous != null && logicalHashVersion == previous.logicalHashVersion &&
      logicalContentHash == previous.logicalContentHash

object LoadManifestEntry:
  given ReadWriter[LoadManifestEntry] = macroRW

/**
 * Load manifest of one target store for one producing Spark run.
 *
 * @param manifestId
 *   [[LoadManifestId]] over target, `provenance.runId`, `runManifestHash`, and
 *   `provenance.policyVersion`
 * @param target
 *   the store this manifest loads
 * @param runManifestHash
 *   [[RunManifestHash]] of the producing run's manifest
 * @param codeVersion
 *   code version of the producing job
 * @param windows
 *   the run's graph windows: non-empty, distinct names
 * @param entries
 *   the tables to load: non-empty
 * @param provenance
 *   `sourceDataset` is `SCHOLARCHAIN`; `sourceRecordId` names the producing run manifest (for
 *   example its relative path); `runId` is the producing run (`RunId.derive` of its manifest);
 *   `policyVersion` (required) is the record policy version of every exported row
 * @param runId
 *   `load-manifest-v3.1` only (required there, `None` and absent from the JSON in v3): the
 *   producing run, equal to `provenance.runId`. It is the run ID that loaders record per store and
 *   that the services compare across stores before serving.
 * @param expectedCounts
 *   `load-manifest-v3.1` only (required there, `None` and absent from the JSON in v3): the run's
 *   expected rows per serving store, identical in every manifest of the run; the count of this
 *   manifest's own target (unless it is `S3`) equals the sum of its entries' `rowCount`
 *
 * Construct a v3.1 manifest with all ten fields. The eight-argument `LoadManifest.apply` builds the
 * v3 shape (both new fields `None`) and is kept so that existing positional callers compile; a v3.1
 * manifest built with it fails validation until both fields are set.
 */
@allowUnknownKeys(false)
final case class LoadManifest(
    schemaVersion: String,
    manifestId: String,
    target: LoadTarget,
    runManifestHash: String,
    codeVersion: String,
    windows: Vector[NamedYearWindow],
    entries: Vector[LoadManifestEntry],
    provenance: Provenance,
    runId: Option[String],
    expectedCounts: Option[StoreCounts]
) extends Versioned

object LoadManifest:
  /** The original version, without `runId` and `expectedCounts`. Still decoded and validated. */
  val V3: String = "load-manifest-v3"

  /** The additive minor version (Phase 11, ruling 3); `RecordKind.LoadManifest.current`. */
  val V3_1: String = "load-manifest-v3.1"

  /** The top-level keys that v3.1 adds; required in v3.1 and absent in v3. */
  val V3_1Fields: Vector[String] = Vector("runId", "expectedCounts")

  /** The v3 shape: both v3.1 fields `None`. Kept for source compatibility of positional callers. */
  def apply(
      schemaVersion: String,
      manifestId: String,
      target: LoadTarget,
      runManifestHash: String,
      codeVersion: String,
      windows: Vector[NamedYearWindow],
      entries: Vector[LoadManifestEntry],
      provenance: Provenance
  ): LoadManifest =
    new LoadManifest(
      schemaVersion,
      manifestId,
      target,
      runManifestHash,
      codeVersion,
      windows,
      entries,
      provenance,
      None,
      None
    )

  private val derived: ReadWriter[LoadManifest] = macroRW

  /**
   * Version-aware codec. Writing a v3 manifest whose new fields are `None` omits both keys, so the
   * output is the v3 wire shape; every other manifest is written with every key (a `None` as
   * `null`). Reading checks the version first: an unsupported version fails; a v3 document must not
   * contain either new key (unknown keys fail, as in every record) and decodes them as `None`; a
   * v3.1 document must contain both keys.
   */
  given ReadWriter[LoadManifest] = readwriter[ujson.Value].bimap[LoadManifest](
    m =>
      val js = writeJs(m)(using derived)
      if m.schemaVersion == V3 && m.runId.isEmpty && m.expectedCounts.isEmpty then
        V3_1Fields.foreach(k => js.obj.remove(k))
      js
    ,
    js =>
      val obj     = js.obj
      val version = obj.get("schemaVersion").flatMap(_.strOpt)
      version match
        case Some(v) if !RecordKind.LoadManifest.isSupported(v) =>
          throw upickle.core.Abort(
            s"unsupported schemaVersion '$v' for ${RecordKind.LoadManifest}; supported: " +
              RecordKind.LoadManifest.supported.toSeq.sorted.mkString(", ")
          )
        case Some(V3) =>
          val present = V3_1Fields.filter(obj.contains)
          if present.nonEmpty then
            throw upickle.core.Abort(
              s"unknown key(s) ${present.mkString(", ")} in a $V3 load manifest; they belong to $V3_1"
            )
          read[LoadManifest](ujson.Obj.from(obj.toSeq ++ V3_1Fields.map(_ -> ujson.Null)))(using
            derived
          )
        case _ => read[LoadManifest](js)(using derived)
  )

  private val WindowName   = "^[a-z0-9][a-z0-9-]*$".r
  private val TableName    = "^[a-z0-9][a-z0-9-]*(/[a-z0-9][a-z0-9-]*)*$".r
  private val Label        = "^[A-Za-z][A-Za-z0-9_]*$".r
  private val LogicalTable = "^[a-z0-9][a-z0-9-]*$".r
  private val Segment      = "^[^\\s\\p{Z}:\\\\/]+$".r

  private def pattern(path: String, s: String, re: scala.util.matching.Regex, what: String): Errs =
    if s == null || s.trim.isEmpty then nonBlank(path, s)
    else check(re.matches(s), path, ValidationCode.MalformedValue, s"$path must be $what, was '$s'")

  /** A path relative to the export root; see [[LoadManifestEntry.path]]. */
  def relativePathErrors(path: String, s: String): Errs =
    if s == null || s.trim.isEmpty then nonBlank(path, s)
    else
      val body     = s.stripSuffix("/")
      val segments = body.split("/", -1).toVector
      check(
        !s.startsWith("/") && body.nonEmpty &&
          segments.forall(seg => Segment.matches(seg) && seg != "." && seg != ".."),
        path,
        ValidationCode.MalformedValue,
        s"$path must be a relative path of non-empty segments without white space, ':', '\\', " +
          s"'.', or '..', was '$s'"
      )

  private def entryErrors(target: LoadTarget, e: LoadManifestEntry, p: String): Errs =
    val kindErrs = RecordKind.forVersion(e.recordSchemaVersion) match
      case None =>
        Vector(
          ValidationError(
            at(p, "recordSchemaVersion"),
            ValidationCode.UnsupportedSchemaVersion,
            s"no record kind supports schema version '${e.recordSchemaVersion}'"
          )
        )
      case Some(k) =>
        consistent(
          k.family == e.recordKind,
          at(p, "recordKind"),
          s"recordKind '${e.recordKind}' does not match '${e.recordSchemaVersion}' (${k.family})"
        )
    val formatErrs = target match
      case LoadTarget.Neptune | LoadTarget.S3 =>
        consistent(
          (e.format == FileFormat.CsvNeptuneOpenCypher) == (target == LoadTarget.Neptune),
          at(p, "format"),
          s"${FileFormat.CsvNeptuneOpenCypher.wire} is the format of, and only of, NEPTUNE entries"
        )
      case LoadTarget.DynamoDb | LoadTarget.S3Vectors =>
        consistent(
          e.format == FileFormat.JsonLines,
          at(p, "format"),
          s"${target.wire} entries are loader-ready ${FileFormat.JsonLines.wire}, was " +
            Option(e.format).fold("null")(_.wire)
        )
    val kind = RecordKind.forVersion(e.recordSchemaVersion)
    // A named loadable attribute of `k` that satisfies `accept`; checked only for a well-formed token of a
    // known record kind, so a malformed name or an unsupported version reports one error.
    def attribute(
        field: String,
        name: String,
        k: RecordKind,
        accept: LoadableAttribute => Boolean,
        what: String
    ): Errs =
      if token(at(p, field), name).nonEmpty then ok
      else
        LoadableAttributes.find(k, name) match
          case Some(a) if accept(a) => ok
          case Some(a)              =>
            consistent(
              false,
              at(p, field),
              s"$field '$name' of ${k.family} is a ${if a.optional then "optional " else ""}" +
                s"${a.loadableType.wire} attribute, not $what"
            )
          case None =>
            consistent(
              false,
              at(p, field),
              s"$field '$name' is not a loadable attribute of ${k.family}; loadable: " +
                LoadableAttributes.forKind(k).map(_.name).mkString(", ")
            )
    // Attribute rules apply in the owning target's manifests; elsewhere the presence rule reports
    // the misplaced load details once.
    def key(field: String, name: String): Errs =
      if target != LoadTarget.DynamoDb then ok
      else
        kind.fold(ok)(k =>
          attribute(field, name, k, _.isKeyEligible, "a required string or integer key")
        )
    def summaryField(field: String, name: String, accept: LoadableAttribute => Boolean): Errs =
      if target != LoadTarget.S3Vectors then ok
      else attribute(field, name, RecordKind.SemanticSummary, accept, "a required string")
    val requiredText: LoadableAttribute => Boolean =
      a => !a.optional && a.loadableType == LoadableType.Text
    def presence(field: String, present: Boolean, owner: LoadTarget): Errs =
      consistent(
        present == (target == owner),
        at(p, field),
        s"$field is present exactly in ${owner.wire} manifests"
      )
    val neptuneErrs =
      e.neptune.fold(ok)(n => pattern(at(p, "neptune.label"), n.label, Label, "a label"))
    val dynamoErrs = e.dynamoDb.fold(ok) { d =>
      pattern(at(p, "dynamoDb.logicalTable"), d.logicalTable, LogicalTable, "a logical name") ++
        token(at(p, "dynamoDb.partitionKey"), d.partitionKey) ++
        key("dynamoDb.partitionKey", d.partitionKey) ++
        d.sortKey.fold(ok)(k =>
          token(at(p, "dynamoDb.sortKey"), k) ++
            key("dynamoDb.sortKey", k) ++
            consistent(
              k != d.partitionKey,
              at(p, "dynamoDb.sortKey"),
              "sortKey must differ from partitionKey"
            )
        )
    }
    val vectorErrs = e.s3Vectors.fold(ok) { v =>
      val fields = Vector(v.keyField, v.textField, v.contentHashField) ++ v.metadataFields
      token(at(p, "s3Vectors.keyField"), v.keyField) ++
        token(at(p, "s3Vectors.textField"), v.textField) ++
        token(at(p, "s3Vectors.contentHashField"), v.contentHashField) ++
        tokens(at(p, "s3Vectors.metadataFields"), v.metadataFields) ++
        summaryField("s3Vectors.keyField", v.keyField, requiredText) ++
        summaryField("s3Vectors.textField", v.textField, requiredText) ++
        summaryField("s3Vectors.contentHashField", v.contentHashField, requiredText) ++
        v.metadataFields.zipWithIndex.flatMap((f, i) =>
          summaryField(s"s3Vectors.metadataFields[$i]", f, _ => true)
        ) ++
        distinct(at(p, "s3Vectors.fields"), fields) ++
        consistent(
          e.recordKind == RecordKind.SemanticSummary.family,
          at(p, "recordKind"),
          s"an S3_VECTORS entry loads ${RecordKind.SemanticSummary.family} records"
        )
    }
    pattern(at(p, "tableName"), e.tableName, TableName, "a logical table name") ++
      nonBlank(at(p, "recordKind"), e.recordKind) ++ kindErrs ++ formatErrs ++
      relativePathErrors(at(p, "path"), e.path) ++
      tokens(at(p, "partitionColumns"), e.partitionColumns) ++
      distinct(at(p, "partitionColumns"), e.partitionColumns) ++
      nonNegative(at(p, "rowCount"), e.rowCount) ++
      nonNegative(at(p, "fileCount"), e.fileCount) ++
      consistent(
        e.fileCount > 0 || e.rowCount == 0,
        at(p, "fileCount"),
        "a table with rows has at least one file"
      ) ++
      check(
        StableHash.isContentHash(e.fileContentHash),
        at(p, "fileContentHash"),
        ValidationCode.MalformedHash,
        s"fileContentHash must be sha256:<64 lower-case hex>, was '${e.fileContentHash}'"
      ) ++
      consistent(
        e.fileCount != 0 || e.fileContentHash == TableContentHash.compute(Nil),
        at(p, "fileContentHash"),
        "a table without files has the file content hash of no files"
      ) ++
      check(
        StableHash.isContentHash(e.logicalContentHash),
        at(p, "logicalContentHash"),
        ValidationCode.MalformedHash,
        s"logicalContentHash must be sha256:<64 lower-case hex>, was '${e.logicalContentHash}'"
      ) ++
      check(
        LogicalTableHash.Supported.contains(e.logicalHashVersion),
        at(p, "logicalHashVersion"),
        ValidationCode.UnsupportedSchemaVersion,
        s"unsupported logicalHashVersion '${e.logicalHashVersion}'; supported: " +
          LogicalTableHash.Supported.toSeq.sorted.mkString(", ")
      ) ++
      consistent(
        (e.rowCount == 0) == (e.logicalContentHash == LogicalTableHash.Empty),
        at(p, "logicalContentHash"),
        "logicalContentHash is the logical hash of no rows exactly when rowCount is 0"
      ) ++
      presence("neptune", e.neptune.isDefined, LoadTarget.Neptune) ++
      presence("dynamoDb", e.dynamoDb.isDefined, LoadTarget.DynamoDb) ++
      presence("s3Vectors", e.s3Vectors.isDefined, LoadTarget.S3Vectors) ++
      neptuneErrs ++ dynamoErrs ++ vectorErrs

  /**
   * The v3.1 fields. In v3 both must be `None`. In v3.1 both are required: `runId` is non-blank and
   * equals `provenance.runId`; every count is >= 0; and the count of the manifest's own serving
   * store equals the sum of its entries' `rowCount`.
   */
  private def runFieldErrors(m: LoadManifest, p: String): Errs =
    def absent(field: String, present: Boolean): Errs =
      check(
        !present,
        at(p, field),
        ValidationCode.SchemaVersionMismatch,
        s"$field is not part of $V3; it needs schemaVersion $V3_1"
      )
    def required(field: String): Errs =
      Vector(
        ValidationError(
          at(p, field),
          ValidationCode.SchemaVersionMismatch,
          s"$field is required in $V3_1"
        )
      )
    m.schemaVersion match
      case V3 =>
        absent("runId", m.runId.isDefined) ++ absent("expectedCounts", m.expectedCounts.isDefined)
      case V3_1 =>
        val runIdErrs = m.runId match
          case None    => required("runId")
          case Some(r) =>
            nonBlank(at(p, "runId"), r) ++
              consistent(
                r == m.provenance.runId,
                at(p, "runId"),
                s"runId '$r' must equal provenance.runId '${m.provenance.runId}'"
              )
        val countErrs = m.expectedCounts match
          case None    => required("expectedCounts")
          case Some(c) =>
            val rows = m.entries.iterator.map(_.rowCount).sum
            summon[Validator[StoreCounts]].errors(c, at(p, "expectedCounts")) ++
              c.forTarget(m.target)
                .fold(ok)(n =>
                  consistent(
                    n == rows,
                    at(p, s"expectedCounts.${countField(m.target)}"),
                    s"the expected ${m.target.wire} count $n must equal the sum of this " +
                      s"manifest's entry rowCount values, $rows"
                  )
                )
        runIdErrs ++ countErrs
      case _ => ok // reported by `schema`

  private def countField(t: LoadTarget): String = t match
    case LoadTarget.Neptune   => "neptune"
    case LoadTarget.DynamoDb  => "dynamoDb"
    case LoadTarget.S3Vectors => "s3Vectors"
    case LoadTarget.S3        => "s3"

  /**
   * Cross-manifest rules for the complete manifest set of one producing run (each manifest is
   * validated on its own by the `Validator`): the set is non-empty; every manifest is
   * `load-manifest-v3.1`; targets are distinct; every manifest has the same `runId`,
   * `runManifestHash`, and `expectedCounts` as the first; and every serving store whose expected
   * count is above 0 has its manifest in the set. Paths are `manifests[i].<field>`.
   */
  def runSetErrors(manifests: Seq[LoadManifest]): Errs =
    val ms = manifests.toVector
    if ms.isEmpty then nonEmpty("manifests", ms)
    else
      val first = ms.head
      val each  = ms.zipWithIndex.flatMap { (m, i) =>
        val mp = s"manifests[$i]"
        check(
          m.schemaVersion == V3_1,
          at(mp, "schemaVersion"),
          ValidationCode.UnsupportedSchemaVersion,
          s"a run set needs $V3_1 manifests, was '${m.schemaVersion}'"
        ) ++
          consistent(m.runId == first.runId, at(mp, "runId"), "runId differs from manifests[0]") ++
          consistent(
            m.runManifestHash == first.runManifestHash,
            at(mp, "runManifestHash"),
            "runManifestHash differs from manifests[0]"
          ) ++
          consistent(
            m.expectedCounts == first.expectedCounts,
            at(mp, "expectedCounts"),
            "expectedCounts differs from manifests[0]"
          )
      }
      val targets = ms.map(_.target)
      val missing = first.expectedCounts.fold(Vector.empty[LoadTarget])(c =>
        StoreCounts.ServingStores.filter(t => c.forTarget(t).exists(_ > 0) && !targets.contains(t))
      )
      each ++ distinct("manifests.target", targets) ++
        missing.flatMap(t =>
          consistent(
            false,
            "manifests.target",
            s"the run expects ${first.expectedCounts.flatMap(_.forTarget(t)).getOrElse(0L)} " +
              s"${t.wire} rows but has no ${t.wire} manifest"
          )
        )

  given Validator[LoadManifest] = (m, p) =>
    val windowErrs = m.windows.zipWithIndex.flatMap { (w, i) =>
      val yearsInRange = Seq(w.window.startYear, w.window.endYear).forall(y =>
        y >= WindowKey.MinYear && y <= WindowKey.MaxYear
      )
      pattern(at(p, s"windows[$i].name"), w.name, WindowName, "a window name") ++
        window(at(p, s"windows[$i].window"), w.window) ++
        check(
          yearsInRange,
          at(p, s"windows[$i].window"),
          ValidationCode.OutOfRange,
          s"windows[$i].window years must be in [${WindowKey.MinYear}, ${WindowKey.MaxYear}] " +
            "to have a window key"
        )
    }
    val entryErrs =
      m.entries.zipWithIndex.flatMap((e, i) => entryErrors(m.target, e, at(p, s"entries[$i]")))
    schema(p, RecordKind.LoadManifest, m.schemaVersion) ++ runFieldErrors(m, p) ++
      provenance(p, m.provenance, m.schemaVersion, requirePolicy = true) ++
      consistent(
        m.provenance.sourceDataset == SourceType.ScholarChain,
        at(p, "provenance.sourceDataset"),
        "a load manifest is derived by ScholarChain"
      ) ++
      check(
        StableHash.isContentHash(m.runManifestHash),
        at(p, "runManifestHash"),
        ValidationCode.MalformedHash,
        s"runManifestHash must be sha256:<64 lower-case hex>, was '${m.runManifestHash}'"
      ) ++
      nonBlank(at(p, "codeVersion"), m.codeVersion) ++
      nonEmpty(at(p, "windows"), m.windows) ++ windowErrs ++
      distinct(at(p, "windows.name"), m.windows.map(_.name)) ++
      nonEmpty(at(p, "entries"), m.entries) ++ entryErrs ++
      distinct(at(p, "entries.tableName"), m.entries.map(_.tableName)) ++
      distinct(at(p, "entries.path"), m.entries.map(_.path)) ++
      id(at(p, "manifestId"), m.manifestId, LoadManifestId.validate) ++
      (if Seq(m.provenance.runId, m.runManifestHash).contains(null) then ok
       else
         derivedId(
           at(p, "manifestId"),
           m.manifestId,
           Right(
             LoadManifestId.derive(
               m.target,
               m.provenance.runId,
               m.runManifestHash,
               policy(m.provenance)
             )
           )
         ))
