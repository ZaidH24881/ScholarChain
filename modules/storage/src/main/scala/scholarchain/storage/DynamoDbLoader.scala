package scholarchain.storage

import scholarchain.core.*

/** What happened to one manifest entry. */
enum TableOutcome:
  /** `ArtifactRegistry` already records the same logical content; nothing was read or written. */
  case Skipped(previousManifestId: String)
  case Loaded

  /**
   * Every valid line was written, but `rejectCount` lines (within `maxRejectsPerTable`) were
   * rejected. `CURRENT` is not advanced, so the next load attempts the table again; the items
   * written here are pure functions of their lines and stay valid.
   */
  case Partial(rejectCount: Int)

  /** The table failed; `CURRENT` is unchanged, so a rerun resumes it. */
  case Failed(reason: String)

final case class TableLoadResult(
    tableName: String,
    logicalTable: String,
    physicalTable: String,
    outcome: TableOutcome,
    linesRead: Long,
    itemsWritten: Long,
    itemsUnchanged: Long,
    writeBatches: Int,
    rejects: Vector[LoadReject]
)

final case class ManifestLoadResult(manifestId: String, tables: Vector[TableLoadResult]):
  /** No table failed; tables may be [[TableOutcome.Partial]] (rejects within the bound). */
  def succeeded: Boolean = tables.forall(t => !t.outcome.isInstanceOf[TableOutcome.Failed])

/**
 * Manifest-driven DynamoDB loader (prompt item 3, work order 04 item 5).
 *
 * For a valid `DYNAMODB` [[LoadManifest]], each entry is loaded on its own:
 *
 *   1. '''Skip.''' When `ArtifactRegistry` `CURRENT` of the logical table holds an entry with
 *      `sameLogicalContent` (logical hash and version; never the file hash), the table is skipped.
 *   2. '''Scan.''' Every `part-*.json` file under the entry path is read; partition directories
 *      must be the entry's `partitionColumns` (`windowName=<name>`). Each line is decoded strictly,
 *      keyed, validated, checked against its partition window, encoded, and size-checked
 *      ([[AnalyticsCodec.prepare]]); failures and duplicate keys are rejects (with file and line),
 *      never written. More than `maxRejectsPerTable` rejects fail the table. The line count must
 *      always equal the entry's `rowCount` (rejected lines are still lines), else the table fails
 *      before any write; this catches a missing or truncated part file even when rejects exist.
 *      When there are no rejects, the `LogicalTableHash` of the decoded records must equal the
 *      entry's `logicalContentHash`, else the table fails before any write. With rejects the hash
 *      of the accepted rows cannot match the manifest's hash of all rows, so it is not compared,
 *      and the entry is never recorded as `CURRENT` (step 4).
 *   3. '''Write changed items.''' Lines are re-read in chunks of `batchGetSize`; one `BatchGetItem`
 *      (projection: key attributes and `recordHash`) finds the stored hashes, and only new or
 *      changed items are written with `BatchWriteItem` in chunks of `batchWriteSize`.
 *      `UnprocessedKeys` and `UnprocessedItems` are retried under the retry policy.
 *   4. '''Record.''' Without rejects, `CURRENT` is compare-and-set to this entry, and a history
 *      item is written; the outcome is `Loaded`. With rejects, nothing is recorded and the outcome
 *      is [[TableOutcome.Partial]], so a later load never skips the table and retries the rejected
 *      lines.
 *
 * '''Idempotency without condition expressions.''' `BatchWriteItem` takes no conditions (D1). The
 * items of one entry are a pure function of its JSON lines, so writing one twice writes the same
 * value; the hash comparison avoids the write. A partly failed load leaves `CURRENT` unchanged, so
 * a rerun scans again and writes only the items still missing or different. The one race the hash
 * check cannot see is two loaders writing different manifests to one table at the same time; the
 * `CURRENT` compare-and-set detects it afterwards and fails the later loader (reported, never
 * overwritten). Loads of one table must therefore run one at a time (the bounded pipeline does).
 */
final class DynamoDbManifestLoader(
    store: KeyValueStore,
    registry: ArtifactRegistry,
    names: TableNames,
    settings: DynamoDbSettings,
    retrier: Retrier,
    clock: Clock
):
  private val PartFile = "^part-[^/]*\\.json$".r

  def load(manifest: LoadManifest, files: ExportFiles): Either[StorageError, ManifestLoadResult] =
    for
      m <- Validation
        .validate(manifest)
        .left
        .map(errs => StorageError.Invalid(errs.map(e => s"${e.path}: ${e.message}").mkString("; ")))
      _ <- Either.cond(
        m.target == LoadTarget.DynamoDb,
        (),
        StorageError.Invalid(s"a ${m.target.wire} manifest is not a DYNAMODB manifest")
      )
    yield ManifestLoadResult(m.manifestId, m.entries.map(e => loadEntry(m, e, files)))

  // Local control flow only: a table failure unwinds `loadEntry` and becomes TableOutcome.Failed.
  private final class TableFailure(val reason: String) extends Exception(reason, null, false, false)

  private def fail(reason: String): Nothing = throw TableFailure(reason)

  private def orFail[A](e: Either[StorageError, A]): A = e.fold(err => fail(err.message), identity)

  private def loadEntry(
      m: LoadManifest,
      e: LoadManifestEntry,
      files: ExportFiles
  ): TableLoadResult =
    val spec      = e.dynamoDb.get // present in every entry of a valid DYNAMODB manifest
    val physical  = names.physical(spec.logicalTable).getOrElse("")
    var linesRead = 0L
    var written   = 0L
    var unchanged = 0L
    var batches   = 0
    var rejects   = Vector.empty[LoadReject]
    def result(outcome: TableOutcome) =
      TableLoadResult(
        e.tableName,
        spec.logicalTable,
        physical,
        outcome,
        linesRead,
        written,
        unchanged,
        batches,
        rejects
      )
    try
      if physical.isEmpty then fail(names.physical(spec.logicalTable).left.getOrElse(""))
      val codec = AnalyticsCodecs
        .forFamily(e.recordKind)
        .getOrElse(fail(s"no DynamoDB codec for '${e.recordKind}'"))
      val schema   = codec.keySchema(spec).fold(fail, identity)
      val previous = orFail(registry.current(spec.logicalTable))
      previous match
        case Some(p) if e.sameLogicalContent(p.entry) =>
          result(TableOutcome.Skipped(p.loadManifestId))
        case _ =>
          val dataFiles =
            orFail(files.listFiles(e.path)).filter(f => PartFile.matches(f.split('/').last))
          if e.rowCount > 0 && dataFiles.isEmpty then
            fail(s"no part-*.json files under '${e.path}'")
          val windows = dataFiles.map(f => f -> partitionWindow(m, e, f)).toMap

          // Pass 1: scan, reject, verify.
          val seen     = scala.collection.mutable.HashSet.empty[Item]
          val rejected = scala.collection.mutable.HashSet.empty[(String, Long)]
          var partial  = LogicalTableHash.Partial.empty
          def reject(f: String, n: Long, r: RejectReason, d: String): Unit =
            rejects :+= LoadReject(e.tableName, f, n, r, d)
            rejected += ((f, n))
            if rejects.size > settings.maxRejectsPerTable then
              fail(
                s"${rejects.size} rejects exceed dynamodb.max-rejects-per-table ${settings.maxRejectsPerTable}"
              )
          dataFiles.foreach { f =>
            val lines = orFail(files.readLines(f))
            lines.zipWithIndex.foreach { (line, i) =>
              val n = i.toLong + 1L
              linesRead += 1
              windows(f) match
                case Left(msg) => reject(f, n, RejectReason.PartitionMismatch, msg)
                case Right(w)  =>
                  codec.prepare(line, spec, schema, m.manifestId, w, settings.maxItemBytes) match
                    case Left((r, d)) => reject(f, n, r, d)
                    case Right(p)     =>
                      if !seen.add(p.key) then
                        reject(f, n, RejectReason.DuplicateKey, s"key ${p.key} repeats")
                      else partial = partial ++ LogicalTableHash.Partial.ofRow(p.row)
            }
          }
          if linesRead != e.rowCount then
            fail(s"read $linesRead lines; the manifest says rowCount ${e.rowCount}")
          if rejects.isEmpty && partial.result != e.logicalContentHash then
            fail(
              s"logical hash ${partial.result} of the lines differs from the manifest's ${e.logicalContentHash}"
            )
          seen.clear()

          // Pass 2: write new or changed items only.
          val projection = schema.keyNames :+ ItemAttributes.RecordHash
          dataFiles.foreach { f =>
            if windows(f).isRight then
              val lines    = orFail(files.readLines(f))
              val prepared = lines.zipWithIndex.iterator.flatMap { (line, i) =>
                if rejected.contains((f, i.toLong + 1L)) then None
                else
                  codec
                    .prepare(
                      line,
                      spec,
                      schema,
                      m.manifestId,
                      windows(f).toOption.flatten,
                      settings.maxItemBytes
                    )
                    .toOption
              }
              prepared.grouped(settings.batchGetSize).foreach { chunk =>
                val stored  = orFail(storedHashes(physical, chunk.map(_.key).toVector, projection))
                val changed = chunk.filterNot(p => stored.get(p.key).contains(p.recordHash))
                unchanged += chunk.size - changed.size
                changed.grouped(settings.batchWriteSize).foreach { batch =>
                  batches += orFail(writeBatch(physical, batch.map(_.item).toVector))
                  written += batch.size
                }
              }
          }

          // A load with rejects is never recorded as CURRENT, so no later load skips it.
          if rejects.isEmpty then
            val record = TableLoadRecord(
              spec.logicalTable,
              e,
              m.manifestId,
              m.provenance.runId,
              written,
              unchanged,
              0L,
              java.time.Instant.ofEpochMilli(clock.nowMillis()).toString,
              0L
            )
            orFail(registry.recordLoad(record, previous.map(_.revision)))
          val count = rejects.size
          result(if count == 0 then TableOutcome.Loaded else TableOutcome.Partial(count))
    catch case f: TableFailure => result(TableOutcome.Failed(f.reason))

  /** The window named by the file's partition directories, checked against the manifest. */
  private def partitionWindow(
      m: LoadManifest,
      e: LoadManifestEntry,
      file: String
  ): Either[String, Option[YearWindow]] = ExportFiles.partitionWindow(m, e, file)

  /** Stored `recordHash` per key, retrying unprocessed keys. */
  private def storedHashes(
      table: String,
      keys: Vector[Item],
      projection: Vector[String]
  ): Either[StorageError, Map[Item, String]] =
    retrier.loop[(Vector[Item], Map[Item, String]), Map[Item, String]]((keys, Map.empty)) {
      (pending, acc) =>
        store.batchGet(table, pending, projection).map { r =>
          val names = projection.dropRight(1)
          val found = acc ++ r.items.flatMap(i =>
            i.get(ItemAttributes.RecordHash).collect { case AttrValue.S(h) =>
              i.view.filterKeys(names.contains).toMap -> h
            }
          )
          if r.unprocessedKeys.isEmpty then Step.Done(found)
          else
            Step.Continue(
              (r.unprocessedKeys, found),
              StorageError.Unprocessed(table, r.unprocessedKeys.size)
            )
        }
    }

  /** Write one batch; returns the number of `BatchWriteItem` calls it took. */
  private def writeBatch(table: String, items: Vector[Item]): Either[StorageError, Int] =
    retrier.loop[(Vector[Item], Int), Int]((items, 0)) { (pending, calls) =>
      store.batchWrite(table, pending).map { unprocessed =>
        if unprocessed.isEmpty then Step.Done(calls + 1)
        else
          Step.Continue((unprocessed, calls + 1), StorageError.Unprocessed(table, unprocessed.size))
      }
    }
