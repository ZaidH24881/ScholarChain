package scholarchain.storage

import scholarchain.core.*

/** One valid vector unit of an `S3_VECTORS` entry: its line, summary, document, and metadata. */
final case class VectorUnit(
    file: String,
    line: Long,
    summary: SemanticSummary,
    sidecar: SidecarRef,
    metadata: VectorMetadata
):
  def key: String = summary.summaryId

/**
 * The scan of one entry: every valid, non-duplicate unit in file and line order, the rejects, and
 * the number of lines read.
 */
final case class VectorScan(
    units: Vector[VectorUnit],
    rejects: Vector[VectorReject],
    linesRead: Long
)

/**
 * The scan shared by [[VectorIndexLoader]] and [[EmbeddingWorkPlanner]], so both see the same units
 * and rejects. Every `part-*.json` line is decoded strictly, validated, checked against the entry's
 * kind and partition window, keyed by `summaryId` (at most 1,024 characters, S4), and its
 * filterable metadata is sized against `maxFilterableMetadataBytes` (at most 2 KB, S1) and its
 * lists against `maxMetadataListValues`. A key on more than one line rejects '''every''' such line
 * (never last-writer-wins). The line count must equal the manifest's `rowCount` (rejected lines are
 * still lines), and without rejects the `LogicalTableHash` must equal the manifest's.
 *
 * `Left` is a failure of the whole entry (missing files, wrong row count, wrong hash, unsupported
 * spec, or more rejects than `maxRejects`).
 */
object VectorUnits:
  private val PartFile = "^part-[^/]*\\.json$".r

  def scan(
      m: LoadManifest,
      e: LoadManifestEntry,
      files: ExportFiles,
      settings: S3VectorsSettings,
      contexts: SemanticContextStore
  ): Either[String, VectorScan] =
    val runId = m.provenance.runId
    val model = settings.embeddingModel
    e.s3Vectors match
      case None     => Left(s"entry ${e.tableName} has no s3Vectors spec")
      case Some(vs) =>
        if vs.keyField != "summaryId" || vs.textField != "text" ||
          vs.contentHashField != "contentHash"
        then
          Left(
            "only keyField summaryId, textField text, and contentHashField contentHash are supported"
          )
        else if vs.metadataFields.toSet != VectorMetadata.ManifestFields.toSet then
          Left(
            s"metadataFields ${vs.metadataFields.mkString(",")} differ from the supported " +
              VectorMetadata.ManifestFields.mkString(",")
          )
        else
          for
            listed <- files.listFiles(e.path).left.map(_.message)
            dataFiles = listed.filter(f => PartFile.matches(ExportFiles.fileName(f)))
            _ <- Either.cond(
              e.rowCount == 0 || dataFiles.nonEmpty,
              (),
              s"no part-*.json files under '${e.path}'"
            )
            out <- scanFiles(m, e, vs, dataFiles, files, settings, contexts, model, runId)
          yield out

  private def scanFiles(
      m: LoadManifest,
      e: LoadManifestEntry,
      vs: S3VectorsLoadSpec,
      dataFiles: Vector[String],
      files: ExportFiles,
      settings: S3VectorsSettings,
      contexts: SemanticContextStore,
      model: EmbeddingModel,
      runId: String
  ): Either[String, VectorScan] =
    val windows = dataFiles.map(f => f -> ExportFiles.partitionWindow(m, e, f)).toMap
    type Bad = (VectorRejectReason, Option[String], String)

    def prepare(f: String, n: Long, line: String): Either[Bad, VectorUnit] =
      for
        s <- Json
          .decode[SemanticSummary](line)
          .left
          .map(msg => (VectorRejectReason.DecodeFailed, None, msg))
        k = Some(s.summaryId)
        _ <- summon[Validator[SemanticSummary]].errors(s, "") match
          case errs if errs.isEmpty => Right(())
          case errs                 =>
            Left(
              (
                VectorRejectReason.InvalidRecord,
                k,
                errs.map(x => s"${x.path}: ${x.message}").mkString("; ")
              )
            )
        _ <- Either.cond(
          s.summaryKind == vs.summaryKind,
          (),
          (
            VectorRejectReason.WrongKind,
            k,
            s"a ${s.summaryKind.wire} summary in the ${vs.summaryKind.wire} table"
          )
        )
        _ <- windows(f) match
          case Left(msg) => Left((VectorRejectReason.PartitionMismatch, k, msg))
          case Right(Some(w)) if !s.window.contains(w) =>
            Left(
              (
                VectorRejectReason.PartitionMismatch,
                k,
                s"summary window ${s.window} differs from $w"
              )
            )
          case _ => Right(())
        _ <- Either.cond(
          s.summaryId.length <= ServiceLimits.VectorMaxKeyChars,
          (),
          (
            VectorRejectReason.KeyTooLong,
            k,
            s"key exceeds ${ServiceLimits.VectorMaxKeyChars} characters (S4)"
          )
        )
        ref <- contexts.refFor(s).left.map(msg => (VectorRejectReason.InvalidRecord, k, msg))
        md      = VectorMetadata.of(s, ref, model, EmbeddingInputType.Document, runId)
        longest = VectorMetadata.longestList(md)
        _ <- Either.cond(
          longest <= settings.maxMetadataListValues,
          (),
          (
            VectorRejectReason.MetadataTooLarge,
            k,
            s"a metadata list of $longest values exceeds s3-vectors.max-metadata-list-values " +
              s"${settings.maxMetadataListValues}"
          )
        )
        size = VectorMetadata.filterableBytes(md)
        _ <- Either.cond(
          size <= settings.maxFilterableMetadataBytes,
          (),
          (
            VectorRejectReason.MetadataTooLarge,
            k,
            s"filterable metadata of $size bytes exceeds s3-vectors.max-filterable-metadata-bytes " +
              s"${settings.maxFilterableMetadataBytes} (S1)"
          )
        )
      yield VectorUnit(f, n, s, ref, md)

    var rejects   = Vector.empty[VectorReject]
    var linesRead = 0L
    val units     = Vector.newBuilder[VectorUnit]
    val firstSeen = scala.collection.mutable.HashMap.empty[String, (String, Long)]
    val dupes     = scala.collection.mutable.LinkedHashMap.empty[String, Vector[(String, Long)]]
    var partial   = LogicalTableHash.Partial.empty
    var failure   = Option.empty[String]
    def reject(f: String, n: Long, key: Option[String], r: VectorRejectReason, d: String): Unit =
      rejects :+= VectorReject(e.tableName, f, n, key, r, d)
      if rejects.size > settings.maxRejects && failure.isEmpty then
        failure = Some(
          s"${rejects.size} rejects exceed s3-vectors.max-rejects ${settings.maxRejects}"
        )

    val it = dataFiles.iterator
    while failure.isEmpty && it.hasNext do
      val f = it.next()
      files.readLines(f) match
        case Left(err)  => failure = Some(err.message)
        case Right(all) =>
          all.zipWithIndex.foreach { (line, i) =>
            val n = i.toLong + 1L
            linesRead += 1
            prepare(f, n, line) match
              case Left((r, k, d)) => reject(f, n, k, r, d)
              case Right(u)        =>
                partial =
                  partial ++ LogicalTableHash.Partial.ofRow(LogicalRow.fromRecord(u.summary))
                units += u
                firstSeen.get(u.key) match
                  case None        => firstSeen(u.key) = (f, n)
                  case Some(first) =>
                    dupes(u.key) = dupes.getOrElse(u.key, Vector(first)) :+ ((f, n))
          }
    dupes.foreach((k, at) =>
      at.foreach((f, n) =>
        reject(f, n, Some(k), VectorRejectReason.DuplicateKey, s"key $k is on ${at.size} lines")
      )
    )
    failure match
      case Some(msg) => Left(msg)
      case None      =>
        if linesRead != e.rowCount then
          Left(s"read $linesRead lines; the manifest says rowCount ${e.rowCount}")
        else if rejects.isEmpty && partial.result != e.logicalContentHash then
          Left(
            s"logical hash ${partial.result} of the lines differs from the manifest's ${e.logicalContentHash}"
          )
        else
          val sorted = rejects.sortBy(r => (r.file, r.line))
          Right(VectorScan(units.result().filterNot(u => dupes.contains(u.key)), sorted, linesRead))
