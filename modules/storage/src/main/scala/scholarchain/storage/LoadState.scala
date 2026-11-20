package scholarchain.storage

import scholarchain.core.*

// ---------------------------------------------------------------------------------------------
// Per-store load state (Phase 11, human rulings 3 and 4). A store is served for a run only when
// its recorded load state is COMPLETE for that run: every loaded count equals the run's expected
// count from its `load-manifest-v3.1` manifest. A loader records LOADING before its first write to
// the store, so while another run's load rewrites rows in place (or after it failed part-way) the
// state names that run and every read of the store fails closed (`StorageError.RunNotComplete`)
// instead of returning a short or empty result.
// ---------------------------------------------------------------------------------------------

/**
 * The recorded load state of one store target.
 *
 * @param expectedCount
 *   the manifest's expected count of the target (`expectedCounts.forTarget`; for one vector index,
 *   the entry's `rowCount`)
 * @param loadedCount
 *   the count the loader verified as loaded (registry `CURRENT` items written plus unchanged of the
 *   run); 0 while LOADING
 */
final case class LoadState(
    target: RunTarget,
    runId: String,
    loadManifestId: String,
    status: LoadRunStatus,
    expectedCount: Long,
    loadedCount: Long,
    revision: Long,
    updatedAt: String,
    detail: Option[String]
):
  /** True when this state lets `runId` be served. */
  def completeFor(run: String): Boolean = status == LoadRunStatus.Complete && runId == run

/**
 * Load states, stored in the artifact-registry table (no new table).
 *
 * '''Key.''' `artifactId = load-state/<target id>`, `entryKey = STATE`. Attributes `target`,
 * `runId`, `loadManifestId`, `status` (S, `LOADING`, `COMPLETE`, or `INCOMPLETE`), `expectedCount`,
 * `loadedCount`, `revision` (N), `updatedAt` (S, ISO-8601 UTC), `detail` (S, optional),
 * `itemFormat`. Every write is a compare-and-set on `revision` (`attribute_not_exists(artifactId)`
 * for the first). This prevents lost updates: a write based on a revision that another writer has
 * already replaced fails with `StorageError.Conflict` and overwrites nothing. It does '''not'''
 * serialize loaders: [[begin]] is allowed from any state, so a second loader that reads the state
 * after the first one's write can take the target over with its own `begin`, and both loaders may
 * then write items. The control is operational: one loader at a time per target (the bounded
 * pipeline runs loads one at a time).
 *
 * '''Transitions.''' [[begin]] records `LOADING` for a run (from any state); [[finish]] records
 * `COMPLETE` exactly when the loaded count equals the expected count, else `INCOMPLETE`
 * ([[LoadRunStatus.afterLoad]] semantics for one store). A replay that would write the same state
 * writes nothing.
 */
final class LoadStates(store: KeyValueStore, names: TableNames, retrier: Retrier, clock: Clock):
  private val support = TableSupport(store, retrier)
  private def table   = support.physical(names, RuntimeTableSpecs.ArtifactRegistry)
  val State: String   = "STATE"

  def artifactId(t: RunTarget): String = s"${LoadStates.Namespace}/${t.id}"

  private def key(t: RunTarget): Item =
    Map("artifactId" -> AttrValue.S(artifactId(t)), "entryKey" -> AttrValue.S(State))

  private def now: String = java.time.Instant.ofEpochMilli(clock.nowMillis()).toString

  def toItem(s: LoadState): Item =
    key(s.target) ++ Map(
      "target"                  -> AttrValue.S(s.target.id),
      "runId"                   -> AttrValue.S(s.runId),
      "loadManifestId"          -> AttrValue.S(s.loadManifestId),
      "status"                  -> AttrValue.S(s.status.wire),
      "expectedCount"           -> AttrValue.integer(s.expectedCount),
      "loadedCount"             -> AttrValue.integer(s.loadedCount),
      "revision"                -> AttrValue.integer(s.revision),
      "updatedAt"               -> AttrValue.S(s.updatedAt),
      ItemAttributes.ItemFormat -> AttrValue.S(ItemAttributes.FormatV1)
    ) ++ s.detail.map("detail" -> AttrValue.S(_))

  def fromItem(t: RunTarget, item: Item): Either[String, LoadState] =
    import ItemAttributes.{number, text}
    for
      tid <- text(item, "target")
      _   <- Either.cond(tid == t.id, (), s"load state item names target $tid, not ${t.id}")
      run <- text(item, "runId").flatMap(RunId.validate)
      lm  <- text(item, "loadManifestId")
      st  <- text(item, "status").flatMap(LoadRunStatus.fromWire)
      exp <- number(item, "expectedCount")
      got <- number(item, "loadedCount")
      rev <- number(item, "revision")
      at  <- text(item, "updatedAt")
    yield LoadState(
      t,
      run,
      lm,
      st,
      exp,
      got,
      rev,
      at,
      item.get("detail").collect { case AttrValue.S(d) => d }
    )

  /** The state of `t`, or `None` when no load of `t` was ever recorded. */
  def get(t: RunTarget): Either[StorageError, Option[LoadState]] =
    for
      tbl <- table
      got <- support.get(tbl, key(t))
      out <- got.fold(Right(None))(i =>
        fromItem(t, i).map(Some(_)).left.map(StorageError.Invalid(_))
      )
    yield out

  /** Record `LOADING` of `runId` from `manifestId`, before the loader's first write to `t`. */
  def begin(
      t: RunTarget,
      runId: String,
      manifestId: String,
      expected: Long
  ): Either[StorageError, LoadState] =
    write(t, runId, manifestId, LoadRunStatus.Loading, expected, 0L, None)

  /**
   * Record the end of a load: `COMPLETE` when `loaded == expected` and `failure` is empty, else
   * `INCOMPLETE` with the reason.
   */
  def finish(
      t: RunTarget,
      runId: String,
      manifestId: String,
      expected: Long,
      loaded: Long,
      failure: Option[String]
  ): Either[StorageError, LoadState] =
    val status =
      if failure.isEmpty && loaded == expected then LoadRunStatus.Complete
      else LoadRunStatus.Incomplete
    val detail = failure.orElse(
      Option.when(loaded != expected)(s"loaded $loaded of the expected $expected")
    )
    write(t, runId, manifestId, status, expected, loaded, detail)

  private def write(
      t: RunTarget,
      runId: String,
      manifestId: String,
      status: LoadRunStatus,
      expected: Long,
      loaded: Long,
      detail: Option[String]
  ): Either[StorageError, LoadState] =
    for
      tbl <- table
      _   <- RunId.validate(runId).left.map(StorageError.Invalid(_))
      _   <- Either.cond(
        expected >= 0 && loaded >= 0,
        (),
        StorageError.Invalid(s"counts must be >= 0, were $expected and $loaded")
      )
      cur <- get(t)
      out <- cur match
        case Some(c)
            if c.runId == runId && c.loadManifestId == manifestId && c.status == status &&
              c.expectedCount == expected && c.loadedCount == loaded && c.detail == detail =>
          Right(c) // a replay: nothing to write
        case _ =>
          val next = LoadState(
            t,
            runId,
            manifestId,
            status,
            expected,
            loaded,
            cur.fold(1L)(_.revision + 1L),
            now,
            detail
          )
          val cond = cur.fold(Condition.NotExists("artifactId"))(c =>
            Condition.Equals("revision", AttrValue.integer(c.revision))
          )
          retrier.run(store.put(tbl, toItem(next), Some(cond))) match
            case Right(())                             => Right(next)
            case Left(_: StorageError.ConditionFailed) =>
              Left(
                StorageError.Conflict(
                  artifactId(t),
                  "the load state changed concurrently (another loader of this target); not overwritten"
                )
              )
            case Left(e) => Left(e)
    yield out

object LoadStates:
  /** `artifactId` namespace of the load states in the artifact-registry table. */
  val Namespace: String = "load-state"

/** The loaded counts a loader compares with the expected counts (Phase 11, ruling 3). */
object LoadCounts:
  /**
   * The rows recorded as loaded by `runId` for `entries` (registry key and manifest entry): for
   * each entry whose registry `CURRENT` records `runId`, no rejects, and the entry's logical
   * content, its items written plus unchanged; 0 for any other entry (which then shows as a
   * mismatch).
   */
  def recorded(
      registry: ArtifactRegistry,
      runId: String,
      entries: Vector[(String, LoadManifestEntry)]
  ): Either[StorageError, Long] =
    entries.foldLeft[Either[StorageError, Long]](Right(0L)) { case (acc, (key, e)) =>
      acc.flatMap(n =>
        registry.current(key).map {
          case Some(r) if r.runId == runId && r.rejectCount == 0 && e.sameLogicalContent(r.entry) =>
            n + r.itemsWritten + r.itemsUnchanged
          case _ => n
        }
      )
    }

/**
 * The load gate every loader applies before reading a manifest's files (Phase 11, ruling 3): the
 * manifest is valid, of the loader's target, and `load-manifest-v3.1` with a `runId` and
 * `expectedCounts`. A v3 manifest (or any manifest without expected counts) is not loadable: the
 * Spark job writes v3.1 manifests only for a run with no invariant failure (work order 24), so a
 * manifest without expected counts cannot prove its run is loadable. Returns the expected count of
 * the target.
 */
object LoadGate:
  def check(
      manifest: LoadManifest,
      target: LoadTarget
  ): Either[StorageError, (LoadManifest, Long)] =
    for
      m <- Validation
        .validate(manifest)
        .left
        .map(errs => StorageError.Invalid(errs.map(e => s"${e.path}: ${e.message}").mkString("; ")))
      _ <- Either.cond(
        m.target == target,
        (),
        StorageError.Invalid(s"a ${m.target.wire} manifest is not a ${target.wire} manifest")
      )
      _ <- Either.cond(
        m.schemaVersion == LoadManifest.V3_1,
        (),
        StorageError.Invalid(
          s"manifest ${m.manifestId} is ${m.schemaVersion}, not loadable: loaders accept only " +
            s"${LoadManifest.V3_1} manifests with runId and expectedCounts"
        )
      )
      counts <- m.expectedCounts.toRight(
        StorageError.Invalid(s"manifest ${m.manifestId} has no expectedCounts; not loadable")
      )
      expected <- counts
        .forTarget(target)
        .toRight(StorageError.Invalid(s"${target.wire} is not a serving store"))
    yield (m, expected)

  /**
   * The complete manifest set of one run ([[LoadManifest.runSetErrors]]): every manifest v3.1, one
   * per target, with one `runId`, `runManifestHash`, and `expectedCounts`, and a manifest for every
   * serving store that expects rows. Returns the run's expected counts.
   */
  def runSet(manifests: Seq[LoadManifest]): Either[StorageError, StoreCounts] =
    LoadManifest.runSetErrors(manifests) match
      case errs if errs.nonEmpty =>
        Left(StorageError.Invalid(errs.map(e => s"${e.path}: ${e.message}").mkString("; ")))
      case _ =>
        manifests.headOption
          .flatMap(_.expectedCounts)
          .toRight(StorageError.Invalid("the run set has no expectedCounts"))

  /**
   * The evidence manifest given to the Neptune loader must be the `DYNAMODB` manifest of the same
   * run with the same expected counts.
   */
  def sameRun(a: LoadManifest, b: LoadManifest): Either[StorageError, Unit] =
    Either.cond(
      a.runId.isDefined && a.runId == b.runId && a.runManifestHash == b.runManifestHash &&
        a.expectedCounts == b.expectedCounts,
      (),
      StorageError.Invalid(
        s"manifests ${a.manifestId} and ${b.manifestId} are not of one run with one set of " +
          "expected counts"
      )
    )
