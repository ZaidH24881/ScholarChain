package scholarchain.storage

import scholarchain.core.*

/** What happened to one manifest entry. */
enum TableOutcome:
  /**
   * `ArtifactRegistry` already records the same logical content '''loaded by the same run''', and
   * the `dynamodb` load state is `COMPLETE` for that run (B35b-1); nothing was read or written.
   */
  case Skipped(previousManifestId: String)
  case Loaded

  /**
   * `rejectCount` lines (within `maxRejectsPerTable`) were rejected, so '''nothing of the manifest
   * was written''' (Phase 8): a run with rejects can never become active, and writing its rows
   * would overwrite rows of the active run. `CURRENT` is not advanced, so the next load attempts
   * the table again.
   */
  case Partial(rejectCount: Int)

  /**
   * The table scanned clean, but another table of the same manifest has rejects or failed its scan,
   * so nothing of the manifest was written (`reason` names those tables).
   */
  case Deferred(reason: String)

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
    rejects: Vector[LoadReject],
    itemsRestamped: Long = 0L
)

/**
 * @param loadState
 *   the `dynamodb` load state this load recorded (Phase 11): `COMPLETE` or `INCOMPLETE`; `None`
 *   when the load wrote nothing and left the state as it was
 */
final case class ManifestLoadResult(
    manifestId: String,
    tables: Vector[TableLoadResult],
    pointer: PointerOutcome = PointerOutcome.NotMoved("not attempted"),
    loadState: Option[LoadState] = None
):
  /**
   * No table failed; tables may be [[TableOutcome.Partial]] or [[TableOutcome.Deferred]] (rejects
   * within the bound, nothing written).
   */
  def succeeded: Boolean = tables.forall(t => !t.outcome.isInstanceOf[TableOutcome.Failed])

/**
 * Manifest-driven DynamoDB loader (prompt item 3, work order 04 item 5; run stamps and the
 * active-run pointer, Phase 8 work order 02).
 *
 * For a valid `DYNAMODB` [[LoadManifest]] of run `R` (its `provenance.runId`):
 *
 *   1. '''Skip.''' When `ArtifactRegistry` `CURRENT` of a logical table records run `R` and an
 *      entry with `sameLogicalContent` (logical hash and version; never the file hash), '''and'''
 *      the `dynamodb` load state is `COMPLETE` for `R`, the table is skipped: every item already
 *      carries the run stamp `R`. Same content from another run is '''not''' skipped; it is
 *      re-stamped (step 4). When the load state is `LOADING` or `INCOMPLETE` (any run), missing, or
 *      `COMPLETE` for another run, a matching `CURRENT` does not prove the stamps (B35b-1, work
 *      order 36): a part-way load of another run may have rewritten or re-stamped items of the
 *      table without changing its `CURRENT`. The table is then scanned and compared (steps 2 to 4),
 *      which writes only the items whose hash or stamp differs; a table whose items all carry `R`
 *      writes nothing and keeps its `CURRENT`.
 *   2. '''Scan every table first.''' Every `part-*.json` file under each entry path is read;
 *      partition directories must be the entry's `partitionColumns` (`windowName=<name>`). Each
 *      line is decoded strictly, keyed, validated, checked against its partition window, encoded,
 *      and size-checked ([[AnalyticsCodec.prepare]]); failures and duplicate keys are rejects (with
 *      file and line). More than `maxRejectsPerTable` rejects fail the table. The line count must
 *      always equal the entry's `rowCount` (rejected lines are still lines). Without rejects, the
 *      `LogicalTableHash` of the decoded records must equal the entry's `logicalContentHash`. '''If
 *      any table has a reject or fails its scan, nothing of the manifest is written''': the
 *      rejected tables are [[TableOutcome.Partial]] or [[TableOutcome.Failed]], the clean ones
 *      [[TableOutcome.Deferred]]. A run with rejects can never become active, so writing any of its
 *      rows would only overwrite rows of the active run.
 *   3. '''Write changed items.''' Lines are re-read in chunks of `batchGetSize`; one `BatchGetItem`
 *      (projection: key attributes, `recordHash`, `loadRunId`) finds the stored state. New or
 *      changed items (by `recordHash`) are written with `BatchWriteItem` in chunks of
 *      `batchWriteSize`, stamped `loadRunId = R`. An item with the same hash and stamp `R` is
 *      unchanged; one with the same hash and another stamp is remembered for step 4.
 *   4. '''Re-stamp unchanged items.''' After step 3 of the table, the remembered items are written
 *      again with `loadRunId = R` (the same item; only the stamp and `loadManifestId` differ). This
 *      is what keeps an unchanged row readable under the new run. Deferring it keeps the previous
 *      run's unchanged rows of the table readable for as long as possible if the load fails midway.
 *   5. '''Record.''' `CURRENT` is compare-and-set to this entry, and a history item is written.
 *   6. '''Pointer.''' When every entry is `Loaded` or `Skipped`, the `dynamodb` active-run pointer
 *      is advanced to `R` ([[ActiveRunPointers.advance]], which verifies every `CURRENT` itself).
 *      Otherwise it stays where it was.
 *
 * '''Load gate and COMPLETE state''' (Phase 11, human rulings 3 and 4). Only a valid
 * `load-manifest-v3.1` manifest with `runId` and `expectedCounts` is loaded ([[LoadGate]]). Just
 * before the first write the `dynamodb` load state is set to `LOADING` for `R` ([[LoadStates]]),
 * which makes every read of the store fail closed until the load ends. At the end the state is
 * `COMPLETE` only when every table is loaded or skipped and the items recorded for `R` equal
 * `expectedCounts.dynamoDb`; otherwise `INCOMPLETE`. The pointer moves only to a COMPLETE run.
 * Because a table is skipped only while the state is already `COMPLETE` for `R`, a load that ends
 * `COMPLETE` has compared every table whose items could carry another stamp, so every item of the
 * run carries `R`. A reload that writes nothing against a state already `COMPLETE` for `R` writes
 * the same state, which is a replay and writes nothing (work order 34).
 *
 * `UnprocessedKeys` and `UnprocessedItems` are retried under the retry policy.
 *
 * '''Idempotency without condition expressions.''' `BatchWriteItem` takes no conditions (D1). The
 * items of one entry are a pure function of its JSON lines and the run, so writing one twice writes
 * the same value; the hash and stamp comparison avoids the write. A partly failed load leaves
 * `CURRENT` unchanged, so a rerun scans again and writes only the items still missing, different,
 * or stamped by another run. The one race the comparison cannot see is two loaders writing
 * different manifests to one table at the same time; the `CURRENT` compare-and-set detects it
 * afterwards and fails the later loader (reported, never overwritten). Loads of one table must
 * therefore run one at a time (the bounded pipeline does).
 *
 * '''What readers see while a load runs.''' Items are updated in place, so while a load of run `R2`
 * is writing (or after it failed during the write steps) the active run `R1` has lost the rows
 * already rewritten or re-stamped. Since Phase 11 the load state is then `LOADING` (or
 * `INCOMPLETE`) for `R2`, so every read fails closed with `StorageError.RunNotComplete` instead of
 * returning those fewer rows; it never returns rows of `R2` either. A load with rejects writes
 * nothing, leaves the state `COMPLETE` for `R1`, and so never interrupts reads. Reloading `R1`
 * after such a failure compares every table (step 1), re-stamps the items `R2` rewrote, and only
 * then records `COMPLETE` for `R1`.
 */
final class DynamoDbManifestLoader(
    store: KeyValueStore,
    registry: ArtifactRegistry,
    pointers: ActiveRunPointers,
    names: TableNames,
    settings: DynamoDbSettings,
    retrier: Retrier,
    clock: Clock
):
  private val PartFile = "^part-[^/]*\\.json$".r

  def load(manifest: LoadManifest, files: ExportFiles): Either[StorageError, ManifestLoadResult] =
    for gate <- LoadGate.check(manifest, LoadTarget.DynamoDb)
    yield
      val (m, expected) = gate
      val runId         = m.provenance.runId
      // B35b-1 (work order 36): a table may be skipped only while the store's load state is
      // COMPLETE for this run. After a part-way load of another run (INCOMPLETE or LOADING), or
      // while the store is COMPLETE for another run, CURRENT can still record this run although
      // items of the table carry another run's stamp, so the compare and re-stamp passes run.
      val skipAllowed =
        pointers.states.get(RunTarget.DynamoDb).map(_.exists(_.completeFor(runId)))
      val scanned = m.entries.map(e => scan(m, e, files, skipAllowed))
      val blocked = scanned.collect {
        case Left(r) if !r.outcome.isInstanceOf[TableOutcome.Skipped] => r.tableName
      }
      // LOADING is recorded once, immediately before the first actual write (a BatchWriteItem or
      // CURRENT; Phase 11, ruling 4; work order 34). A load that writes nothing (rejects, every
      // table skipped, or a compare read that fails before any write) leaves the store's state as
      // it was, so a COMPLETE run stays served.
      var began                                     = Option.empty[Either[StorageError, LoadState]]
      def beforeWrite(): Either[StorageError, Unit] =
        began
          .getOrElse {
            val b = pointers.states.begin(RunTarget.DynamoDb, runId, m.manifestId, expected)
            began = Some(b)
            b
          }
          .map(_ => ())
      val tables =
        if blocked.nonEmpty then
          scanned.map {
            case Left(r)  => r
            case Right(s) =>
              s.result(
                TableOutcome.Deferred(
                  s"nothing written: ${blocked.mkString(", ")} had rejects or failed"
                )
              )
          }
        else
          scanned.map {
            case Left(r)  => r
            case Right(s) => write(m, s, files, beforeWrite)
          }
      val state = finishState(m, expected, tables, began.exists(_.isRight))
      ManifestLoadResult(
        m.manifestId,
        tables,
        state.fold(
          e => PointerOutcome.NotMoved(s"load state: ${e.message}"),
          _ => movePointer(m, tables)
        ),
        state.toOption.flatten
      )

  private def notClean(tables: Vector[TableLoadResult]): Vector[TableLoadResult] =
    tables.filter(t =>
      t.outcome match
        case TableOutcome.Loaded | _: TableOutcome.Skipped => false
        case _                                             => true
    )

  /**
   * The store's load state after the tables (Phase 11, ruling 3). Clean tables: `COMPLETE` when the
   * items recorded for this run (registry `CURRENT` items written plus unchanged, per table of the
   * same run and content) equal the manifest's expected `dynamoDb` count, else `INCOMPLETE`. A load
   * that began writing and did not finish cleanly is `INCOMPLETE`. A load that wrote nothing and is
   * not clean leaves the state alone.
   */
  private def finishState(
      m: LoadManifest,
      expected: Long,
      tables: Vector[TableLoadResult],
      began: Boolean
  ): Either[StorageError, Option[LoadState]] =
    val runId = m.provenance.runId
    val bad   = notClean(tables)
    if bad.isEmpty then
      LoadCounts
        .recorded(registry, runId, m.entries.map(e => e.dynamoDb.get.logicalTable -> e))
        .flatMap(n =>
          pointers.states.finish(RunTarget.DynamoDb, runId, m.manifestId, expected, n, None)
        )
        .map(Some(_))
    else if began then
      LoadCounts
        .recorded(registry, runId, m.entries.map(e => e.dynamoDb.get.logicalTable -> e))
        .flatMap(n =>
          pointers.states.finish(
            RunTarget.DynamoDb,
            runId,
            m.manifestId,
            expected,
            n,
            Some(s"tables not loaded cleanly: ${bad.map(_.tableName).mkString(", ")}")
          )
        )
        .map(Some(_))
    else Right(None)

  private def movePointer(m: LoadManifest, tables: Vector[TableLoadResult]): PointerOutcome =
    val notClean = this.notClean(tables)
    if notClean.nonEmpty then
      PointerOutcome.NotMoved(
        s"tables not loaded cleanly: ${notClean.map(t => s"${t.tableName} ${t.outcome}").mkString(", ")}"
      )
    else
      val candidate = RunCandidate(
        m.provenance.runId,
        m.manifestId,
        m.entries.map(e => LoadCompletion.of(registry.namespace, e.dynamoDb.get.logicalTable, e))
      )
      pointers
        .advance(RunTarget.DynamoDb, candidate)
        .fold(err => PointerOutcome.NotMoved(err.message), identity)

  // Local control flow only: a table failure unwinds and becomes TableOutcome.Failed.
  private final class TableFailure(val reason: String) extends Exception(reason, null, false, false)

  private def fail(reason: String): Nothing = throw TableFailure(reason)

  private def orFail[A](e: Either[StorageError, A]): A = e.fold(err => fail(err.message), identity)

  /** A table that scanned clean and is ready to write. */
  private final case class Scanned(
      e: LoadManifestEntry,
      spec: DynamoDbLoadSpec,
      physical: String,
      codec: AnalyticsCodec[?],
      schema: KeySchema,
      previous: Option[TableLoadRecord],
      dataFiles: Vector[String],
      windows: Map[String, Either[String, Option[YearWindow]]],
      linesRead: Long
  ):
    def result(
        outcome: TableOutcome,
        written: Long = 0L,
        unchanged: Long = 0L,
        batches: Int = 0,
        restamped: Long = 0L
    ): TableLoadResult =
      TableLoadResult(
        e.tableName,
        spec.logicalTable,
        physical,
        outcome,
        linesRead,
        written,
        unchanged,
        batches,
        Vector.empty,
        restamped
      )

  /** Pass 1 of one entry: skip, or scan and verify; `Left` is a final result (no write). */
  private def scan(
      m: LoadManifest,
      e: LoadManifestEntry,
      files: ExportFiles,
      skipAllowed: Either[StorageError, Boolean]
  ): Either[TableLoadResult, Scanned] =
    val spec      = e.dynamoDb.get // present in every entry of a valid DYNAMODB manifest
    val runId     = m.provenance.runId
    val physical  = names.physical(spec.logicalTable).getOrElse("")
    var linesRead = 0L
    var rejects   = Vector.empty[LoadReject]
    def result(outcome: TableOutcome) =
      TableLoadResult(
        e.tableName,
        spec.logicalTable,
        physical,
        outcome,
        linesRead,
        0L,
        0L,
        0,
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
        case Some(p) if p.runId == runId && e.sameLogicalContent(p.entry) && orFail(skipAllowed) =>
          Left(result(TableOutcome.Skipped(p.loadManifestId)))
        case _ =>
          val dataFiles =
            orFail(files.listFiles(e.path)).filter(f => PartFile.matches(f.split('/').last))
          if e.rowCount > 0 && dataFiles.isEmpty then
            fail(s"no part-*.json files under '${e.path}'")
          val windows = dataFiles.map(f => f -> ExportFiles.partitionWindow(m, e, f)).toMap
          val seen    = scala.collection.mutable.HashSet.empty[Item]
          var partial = LogicalTableHash.Partial.empty
          def reject(f: String, n: Long, r: RejectReason, d: String): Unit =
            rejects :+= LoadReject(e.tableName, f, n, r, d)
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
                  codec.prepare(
                    line,
                    spec,
                    schema,
                    m.manifestId,
                    runId,
                    w,
                    settings.maxItemBytes
                  ) match
                    case Left((r, d)) => reject(f, n, r, d)
                    case Right(p)     =>
                      if !seen.add(p.key) then
                        reject(f, n, RejectReason.DuplicateKey, s"key ${p.key} repeats")
                      else partial = partial ++ LogicalTableHash.Partial.ofRow(p.row)
            }
          }
          if linesRead != e.rowCount then
            fail(s"read $linesRead lines; the manifest says rowCount ${e.rowCount}")
          if rejects.nonEmpty then Left(result(TableOutcome.Partial(rejects.size)))
          else if partial.result != e.logicalContentHash then
            fail(
              s"logical hash ${partial.result} of the lines differs from the manifest's ${e.logicalContentHash}"
            )
          else
            Right(
              Scanned(e, spec, physical, codec, schema, previous, dataFiles, windows, linesRead)
            )
    catch case f: TableFailure => Left(result(TableOutcome.Failed(f.reason)))

  /** Passes 2 and 3 of a clean table, then its `CURRENT`. */
  private def write(
      m: LoadManifest,
      s: Scanned,
      files: ExportFiles,
      beforeWrite: () => Either[StorageError, Unit]
  ): TableLoadResult =
    val runId                         = m.provenance.runId
    var written                       = 0L
    var unchanged                     = 0L
    var restamped                     = 0L
    var batches                       = 0
    def result(outcome: TableOutcome) = s.result(outcome, written, unchanged, batches, restamped)
    // the store's load state goes LOADING before this table's first write (work order 34)
    def loading(): Unit =
      beforeWrite().left.foreach(err => fail(s"load state not recorded: ${err.message}"))
    try
      def prepared(f: String): Iterator[(Long, PreparedItem)] =
        orFail(files.readLines(f)).zipWithIndex.iterator.flatMap { (line, i) =>
          s.codec
            .prepare(
              line,
              s.spec,
              s.schema,
              m.manifestId,
              runId,
              s.windows(f).toOption.flatten,
              settings.maxItemBytes
            )
            .toOption
            .map(p => (i.toLong + 1L) -> p)
        }

      // Pass 2: write new or changed items; remember unchanged items of another run.
      val toRestamp = scala.collection.mutable.HashSet.empty[(String, Long)]
      s.dataFiles.foreach { f =>
        prepared(f).grouped(settings.batchGetSize).foreach { chunk =>
          val stored =
            orFail(storedState(s.physical, chunk.map(_._2.key).toVector, s.schema.keyNames))
          val changed = chunk.filter { (n, p) =>
            stored.get(p.key) match
              case Some((h, run)) if h == p.recordHash =>
                if run.contains(runId) then unchanged += 1 else toRestamp += ((f, n))
                false
              case _ => true
          }
          changed.map(_._2).grouped(settings.batchWriteSize).foreach { batch =>
            loading()
            batches += orFail(writeBatch(s.physical, batch.map(_.item).toVector))
            written += batch.size
          }
        }
      }

      // Pass 3: re-stamp the unchanged items of another run (no content change).
      if toRestamp.nonEmpty then
        s.dataFiles.foreach { f =>
          prepared(f)
            .filter((n, _) => toRestamp.contains((f, n)))
            .map(_._2)
            .grouped(settings.batchWriteSize)
            .foreach { batch =>
              loading()
              batches += orFail(writeBatch(s.physical, batch.map(_.item).toVector))
              written += batch.size
              restamped += batch.size
            }
        }

      val record = TableLoadRecord(
        s.spec.logicalTable,
        s.e,
        m.manifestId,
        runId,
        written,
        unchanged,
        0L,
        java.time.Instant.ofEpochMilli(clock.nowMillis()).toString,
        0L
      )
      // A table compared only because the store was not COMPLETE for this run (B35b-1), whose
      // items all carried this run's stamp, keeps its CURRENT: it already records this run and
      // content, so nothing is written.
      val currentHolds = s.previous.exists(p => p.runId == runId && s.e.sameLogicalContent(p.entry))
      if !(written == 0L && currentHolds) then
        loading()
        orFail(registry.recordLoad(record, s.previous.map(_.revision)))
      result(TableOutcome.Loaded)
    catch case f: TableFailure => result(TableOutcome.Failed(f.reason))

  /** Stored `(recordHash, loadRunId)` per key, retrying unprocessed keys. */
  private def storedState(
      table: String,
      keys: Vector[Item],
      keyNames: Vector[String]
  ): Either[StorageError, Map[Item, (String, Option[String])]] =
    type State = Map[Item, (String, Option[String])]
    val projection = keyNames ++ Vector(ItemAttributes.RecordHash, ItemAttributes.LoadRunId)
    retrier.loop[(Vector[Item], State), State]((keys, Map.empty)) { (pending, acc) =>
      store.batchGet(table, pending, projection).map { r =>
        val found = acc ++ r.items.flatMap(i =>
          i.get(ItemAttributes.RecordHash).collect { case AttrValue.S(h) =>
            i.view.filterKeys(keyNames.contains).toMap -> (
              h,
              i.get(ItemAttributes.LoadRunId).collect { case AttrValue.S(run) => run }
            )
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

/**
 * Run-scoped reads of the analytics tables (Phase 8, work order 02). Every call first resolves the
 * `dynamodb` active-run pointer ([[ActiveRunPointers.scope]]); with no pointer it fails closed with
 * `StorageError.NoActiveRun`, and (Phase 11, ruling 4) unless the `dynamodb` load state is COMPLETE
 * for the pointer's run it fails closed with `StorageError.RunNotComplete`. After the read, an
 * unpinned call checks again that the store still serves that run at the same pointer and
 * load-state revisions ([[ActiveRunPointers.readServed]], B35b-2, work order 36) and fails closed
 * otherwise, so a load of another run that is in flight, failed part-way, or began between the
 * check and the read never yields a short or empty result. (A reader pinned by a composed read
 * leaves that check to [[CollaborationReads]].) Only items whose `loadRunId` is the active run are
 * returned; items of other runs (older rows that a later run no longer has, or rows of a run that
 * is loading) are never returned.
 *
 * '''Filter, not key.''' The run is a filter on the top-level `loadRunId` attribute, applied to
 * every item the table returns (the same billing as a DynamoDB `FilterExpression`, which also
 * charges for the items read before filtering). Keys stay the Spark identifiers, so one item per
 * key exists and is updated in place.
 *
 * '''Cost.''' Every unpinned call adds four strongly consistent `GetItem`s of small items (the
 * pointer and the load state, before and after the read; 1 RCU each). [[get]] is one `GetItem` as
 * before; a stale item costs the same and yields `None`. [[query]] also reads the stale items of
 * the partition (keys an earlier run had and the active run does not), which are read, billed, and
 * dropped; at most `maxQueryPages` pages are read, and a query that reaches that bound without
 * `limit` items of the active run fails instead of returning a silently short result.
 */
final class AnalyticsReader private[storage] (
    store: KeyValueStore,
    names: TableNames,
    private[storage] val pointers: ActiveRunPointers,
    retrier: Retrier,
    maxQueryPages: Int,
    pin: Option[RunScope]
):
  require(maxQueryPages >= 1, "maxQueryPages must be >= 1")

  /** A reader that resolves the `dynamodb` pointer (and its load state) on every call. */
  def this(
      store: KeyValueStore,
      names: TableNames,
      pointers: ActiveRunPointers,
      retrier: Retrier,
      maxQueryPages: Int
  ) = this(store, names, pointers, retrier, maxQueryPages, None)

  /**
   * The same reader pinned to one served run (Phase 11, B03-2): a composed read resolves the run
   * once, reads with this reader, and checks afterwards that the run is still served
   * ([[CollaborationReads]]).
   */
  private[storage] def pinnedTo(scope: RunScope): AnalyticsReader =
    new AnalyticsReader(store, names, pointers, retrier, maxQueryPages, Some(scope))

  private def stamped(runId: String)(item: Item): Boolean =
    item.get(ItemAttributes.LoadRunId).contains(AttrValue.S(runId))

  /**
   * Runs `read` with the physical table and the run: the pinned run of a composed read (whose
   * caller re-checks the run afterwards), or else the served run, re-checked after the read
   * ([[ActiveRunPointers.readServed]], B35b-2).
   */
  private def scoped[A](logicalTable: String)(
      read: (String, String) => Either[StorageError, A]
  ): Either[StorageError, A] =
    def in(scope: RunScope): Either[StorageError, A] =
      for
        run <- scope.runFor(RunTarget.DynamoDb)
        t   <- names.physical(logicalTable).left.map(StorageError.Invalid(_))
        out <- read(t, run)
      yield out
    pin.fold(pointers.readServed(RunTarget.DynamoDb)(in))(in)

  /** The item with `key` in `logicalTable`, when it belongs to the active run. */
  def get[A <: Product](
      codec: AnalyticsCodec[A],
      logicalTable: String,
      key: Item
  ): Either[StorageError, Option[A]] =
    scoped(logicalTable) { (t, run) =>
      retrier.run(store.get(t, key, consistent = true)).flatMap { got =>
        got
          .filter(stamped(run))
          .fold(Right(None))(i =>
            codec.decodeItem(i).map(Some(_)).left.map(m => StorageError.Invalid(s"$t: $m"))
          )
      }
    }

  /** At most `limit` items of the active run with partition key `partition`, in sort key order. */
  def query[A <: Product](
      codec: AnalyticsCodec[A],
      logicalTable: String,
      partition: (String, AttrValue),
      limit: Int
  ): Either[StorageError, Vector[A]] =
    val page: Page = (t, start) => store.query(t, partition, start, limit, consistent = true)
    paged(codec, logicalTable, limit, page).map(_._2.map(_._2))

  /**
   * At most `limit` items of the active run from the secondary index `indexName` of `logicalTable`
   * with index partition key `partition`, in index order (descending when `descending`), each with
   * the item as the index returned it (its projected attributes) and its decoded record. The same
   * active-run filter and page bound as [[query]] apply: stale items are read and dropped, and a
   * query that reaches `maxQueryPages` pages without `limit` items of the run fails. Returns the
   * active run as well.
   */
  def queryIndex[A <: Product](
      codec: AnalyticsCodec[A],
      logicalTable: String,
      indexName: String,
      partition: (String, AttrValue),
      descending: Boolean,
      limit: Int
  ): Either[StorageError, (String, Vector[(Item, A)])] =
    val page: Page = (t, start) =>
      store.queryIndex(t, IndexQuery(indexName, partition, !descending, limit, start))
    paged(codec, logicalTable, limit, page)

  /** One page read of a physical table, from an optional start key. */
  private type Page = (String, Option[Item]) => Either[StorageError, QueryPage]

  /** The paging loop of [[query]] and [[queryIndex]]: run filter, page bound, strict decoding. */
  private def paged[A <: Product](
      codec: AnalyticsCodec[A],
      logicalTable: String,
      limit: Int,
      page: Page
  ): Either[StorageError, (String, Vector[(Item, A)])] =
    @scala.annotation.tailrec
    def go(
        t: String,
        run: String,
        start: Option[Item],
        pages: Int,
        acc: Vector[Item]
    ): Either[StorageError, Vector[Item]] =
      retrier.run(page(t, start)) match
        case Left(e)  => Left(e)
        case Right(p) =>
          val all = acc ++ p.items.filter(stamped(run))
          if all.size >= limit || p.lastEvaluatedKey.isEmpty then Right(all.take(limit))
          else if pages + 1 >= maxQueryPages then
            Left(
              StorageError.Invalid(
                s"query of $t read $maxQueryPages page(s) and found ${all.size} of $limit items of " +
                  s"run $run; refusing a partial result"
              )
            )
          else go(t, run, p.lastEvaluatedKey, pages + 1, all)
    if limit < 1 then Left(StorageError.Invalid(s"limit must be >= 1, was $limit"))
    else
      scoped(logicalTable) { (t, run) =>
        go(t, run, None, 0, Vector.empty).flatMap(decodeAll(codec, t, _)).map(run -> _)
      }

  private def decodeAll[A <: Product](
      codec: AnalyticsCodec[A],
      t: String,
      items: Vector[Item]
  ): Either[StorageError, Vector[(Item, A)]] =
    items.foldLeft[Either[StorageError, Vector[(Item, A)]]](Right(Vector.empty))((acc, i) =>
      acc.flatMap(v =>
        codec.decodeItem(i).map(a => v :+ (i -> a)).left.map(m => StorageError.Invalid(s"$t: $m"))
      )
    )
