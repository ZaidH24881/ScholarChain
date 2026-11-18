package scholarchain.core

import upickle.default.{ReadWriter, macroRW}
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
// ---------------------------------------------------------------------------------------------

/**
 * A graph window by name. `name` is the window's configured name and the value of the `windowName`
 * partition column: lower-case `[a-z0-9][a-z0-9-]*` (for example `all-years`, `2015-2026`).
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
 *   attribute (record field) used as the partition key
 * @param sortKey
 *   attribute used as the sort key, when the table has one; differs from `partitionKey`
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
 * S3 Vectors load details of one [[SemanticSummary]] table. All field names are record field names
 * and pairwise distinct; the text field is never copied into metadata.
 *
 * @param summaryKind
 *   the kind of every summary in the table (one vector index per kind, chosen by configuration)
 * @param keyField
 *   field used as the vector key (normally `summaryId`)
 * @param textField
 *   field that is embedded (normally `text`)
 * @param contentHashField
 *   field holding the text's content hash (normally `contentHash`), so a loader can skip
 *   re-embedding unchanged text
 * @param metadataFields
 *   fields stored as filterable vector metadata, distinct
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
 *   file format; `CSV_NEPTUNE_OPENCYPHER` exactly for `NEPTUNE` manifests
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
)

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
    provenance: Provenance
) extends Versioned

object LoadManifest:
  given ReadWriter[LoadManifest] = JsonSupport.versioned(RecordKind.LoadManifest, macroRW)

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
    val formatErrs = consistent(
      (e.format == FileFormat.CsvNeptuneOpenCypher) == (target == LoadTarget.Neptune),
      at(p, "format"),
      s"${FileFormat.CsvNeptuneOpenCypher.wire} is the format of, and only of, NEPTUNE entries"
    )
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
        d.sortKey.fold(ok)(k =>
          token(at(p, "dynamoDb.sortKey"), k) ++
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

  given Validator[LoadManifest] = (m, p) =>
    val windowErrs = m.windows.zipWithIndex.flatMap { (w, i) =>
      pattern(at(p, s"windows[$i].name"), w.name, WindowName, "a window name") ++
        window(at(p, s"windows[$i].window"), w.window)
    }
    val entryErrs =
      m.entries.zipWithIndex.flatMap((e, i) => entryErrors(m.target, e, at(p, s"entries[$i]")))
    schema(p, RecordKind.LoadManifest, m.schemaVersion) ++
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
