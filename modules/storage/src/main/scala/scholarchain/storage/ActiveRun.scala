package scholarchain.storage

import scholarchain.core.*

// ---------------------------------------------------------------------------------------------
// Active-run pointers (Phase 8, work order 02; Phase 7 carry-over 3). Loaders never delete, so
// rows, graph elements, and vectors of earlier runs stay in DynamoDB, Neptune, and S3 Vectors.
// Every loaded element therefore carries the run that last loaded it (its run stamp), and every
// runtime read is scoped to the run named by the target's active-run pointer. A read with no
// pointer fails closed (`StorageError.NoActiveRun`); it never falls back to all runs.
// ---------------------------------------------------------------------------------------------

/**
 * A deployment target with its own active-run pointer.
 *
 * Granularity (one pointer per target):
 *   - `dynamodb`: all analytics tables of one `DYNAMODB` manifest together, because a runtime
 *     answer joins them (metrics, coauthor edges, paths, hops) and must see one run;
 *   - `neptune`: the whole graph, because a template matches nodes and edges of several labels;
 *   - `s3-vectors/<indexName>`: one pointer per index, because each index is loaded by its own
 *     manifest entry and searched on its own, so one summary kind can be reloaded without the
 *     others.
 */
final case class RunTarget private (id: String)

object RunTarget:
  val DynamoDb: RunTarget                       = RunTarget("dynamodb")
  val Neptune: RunTarget                        = RunTarget("neptune")
  def vectorIndex(indexName: String): RunTarget = RunTarget(s"s3-vectors/$indexName")

/**
 * The run a read is scoped to. Only [[ActiveRunPointers.scope]] creates one outside tests (the
 * constructor is private to `storage`), so code in `rag` or `services` cannot widen a read to
 * another run or remove the run scope.
 */
final class RunScope private[storage] (val target: RunTarget, val runId: String):
  override def toString: String = s"RunScope(${target.id}, $runId)"

  /** `Right(runId)` when this scope belongs to `t`. */
  def runFor(t: RunTarget): Either[StorageError, String] =
    Either.cond(
      t == target,
      runId,
      StorageError.Invalid(s"a ${target.id} run scope cannot scope a ${t.id} read")
    )

enum PointerMove(val wire: String):
  /** A loader moved the pointer to a run that was never active on the target. */
  case Advance extends PointerMove("ADVANCE")

  /** An explicit, human-initiated move back to a run that was active before. */
  case Rollback extends PointerMove("ROLLBACK")

object PointerMove:
  def fromWire(s: String): Either[String, PointerMove] =
    values.find(_.wire == s).toRight(s"unknown pointer move '$s'")

/** The pointer of one target: the active run, where it came from, and how it got there. */
final case class ActiveRun(
    target: RunTarget,
    runId: String,
    loadManifestId: String,
    logicalHash: String,
    revision: Long,
    move: PointerMove,
    movedAt: String,
    actor: Option[String],
    reason: Option[String]
)

/**
 * One manifest entry whose completed load the pointer requires: the `ArtifactRegistry` namespace
 * and key of its `CURRENT`, and the logical content it must record.
 */
final case class LoadCompletion(
    namespace: String,
    registryKey: String,
    logicalContentHash: String,
    logicalHashVersion: String
)

object LoadCompletion:
  def of(namespace: String, registryKey: String, e: LoadManifestEntry): LoadCompletion =
    LoadCompletion(namespace, registryKey, e.logicalContentHash, e.logicalHashVersion)

  def toJson(cs: Vector[LoadCompletion]): String =
    ujson.write(
      ujson.Arr.from(
        cs.map(c =>
          ujson.Obj(
            "namespace"          -> c.namespace,
            "registryKey"        -> c.registryKey,
            "logicalContentHash" -> c.logicalContentHash,
            "logicalHashVersion" -> c.logicalHashVersion
          )
        )
      )
    )

  def fromJson(s: String): Either[String, Vector[LoadCompletion]] =
    scala.util
      .Try(ujson.read(s).arr.toVector.map { o =>
        LoadCompletion(
          o("namespace").str,
          o("registryKey").str,
          o("logicalContentHash").str,
          o("logicalHashVersion").str
        )
      })
      .toEither
      .left
      .map(e => s"completionsJson does not decode: ${e.getMessage}")

/**
 * A run a loader asks the pointer to advance to: its run ID, the manifest it was loaded from, and
 * the completed loads of every entry of that manifest for this target.
 */
final case class RunCandidate(
    runId: String,
    loadManifestId: String,
    completions: Vector[LoadCompletion]
):
  /**
   * The logical hash of the candidate: SHA-256 of the sorted `namespace/key TAB version TAB hash`
   * lines of its completions, so equal logical content gives an equal hash in every run.
   */
  def logicalHash: String =
    StableHash.contentHash(
      completions
        .map(c =>
          s"${c.namespace}/${c.registryKey}\t${c.logicalHashVersion}\t${c.logicalContentHash}"
        )
        .sorted
        .mkString("\n")
    )

/** What a pointer move did. */
enum PointerOutcome:
  case Advanced(active: ActiveRun)

  /** The pointer already names this run and manifest: a replay, nothing changed. */
  case Unchanged(active: ActiveRun)

  /** The pointer was not moved; `reason` says why (for example rejects or a needed rollback). */
  case NotMoved(reason: String)

/**
 * Active-run pointers, stored in the artifact-registry table (no new table).
 *
 * '''Keys.''' `artifactId = active-run/<target id>` with three kinds of entry:
 *   - `entryKey = ACTIVE`: the pointer. Attributes `target`, `runId`, `loadManifestId`,
 *     `logicalHash` (S), `revision` (N), `move` (S, `ADVANCE` or `ROLLBACK`), `movedAt` (S,
 *     ISO-8601 UTC), `actor`, `reason` (S, rollback only), `itemFormat`. Changed only by
 *     compare-and-set on `revision` (`attribute_not_exists(artifactId)` for the first move).
 *   - `entryKey = RUN#<runId>`: written once when a run first becomes active (`target`, `runId`,
 *     `loadManifestId`, `logicalHash`, `completionsJson`, `firstActiveAt`). Its existence makes a
 *     later move to that run a rollback.
 *   - `entryKey = MOVE#<revision, 12 digits>`: one write-once audit item per move, with the ACTIVE
 *     attributes of that revision.
 *
 * '''Rules.'''
 *   - [[advance]] moves forward only: to a run never active on the target, whose every manifest
 *     entry has a registry `CURRENT` recording that run, zero rejects, and the entry's logical hash
 *     and version (the Phase 7 `CURRENT` rule: counts and hashes verified, no rejects). A replay is
 *     [[PointerOutcome.Unchanged]]; a run that was active before is [[PointerOutcome.NotMoved]]
 *     (moving back is a rollback); a concurrent conflicting move is `StorageError.Conflict`, never
 *     overwritten.
 *   - [[rollback]] is the only way back to an earlier run. No loader calls it. It records who and
 *     why, and requires the earlier run's loads to be `CURRENT` again (the run was reloaded, so its
 *     rows carry its run stamp again).
 *   - [[scope]] is what every run-scoped reader calls; with no pointer it fails closed with
 *     `StorageError.NoActiveRun`.
 *
 * '''Cost.''' [[scope]] is one strongly consistent `GetItem` of a small item (1 RCU) per read call.
 */
final class ActiveRunPointers(
    store: KeyValueStore,
    names: TableNames,
    retrier: Retrier,
    clock: Clock
):
  private val support = TableSupport(store, retrier)
  private def table   = support.physical(names, RuntimeTableSpecs.ArtifactRegistry)
  val Active: String  = "ACTIVE"

  def artifactId(t: RunTarget): String = s"${ActiveRunPointers.Namespace}/${t.id}"

  private def key(t: RunTarget, entryKey: String): Item =
    Map("artifactId" -> AttrValue.S(artifactId(t)), "entryKey" -> AttrValue.S(entryKey))

  private def runKey(runId: String): String   = s"RUN#$runId"
  private def moveKey(revision: Long): String = f"MOVE#$revision%012d"
  private def now: String = java.time.Instant.ofEpochMilli(clock.nowMillis()).toString

  private def registry(namespace: String) = ArtifactRegistry(store, names, retrier, namespace)

  def toItem(a: ActiveRun, entryKey: String): Item =
    key(a.target, entryKey) ++ Map(
      "target"                  -> AttrValue.S(a.target.id),
      "runId"                   -> AttrValue.S(a.runId),
      "loadManifestId"          -> AttrValue.S(a.loadManifestId),
      "logicalHash"             -> AttrValue.S(a.logicalHash),
      "revision"                -> AttrValue.integer(a.revision),
      "move"                    -> AttrValue.S(a.move.wire),
      "movedAt"                 -> AttrValue.S(a.movedAt),
      ItemAttributes.ItemFormat -> AttrValue.S(ItemAttributes.FormatV1)
    ) ++ a.actor.map("actor" -> AttrValue.S(_)) ++ a.reason.map("reason" -> AttrValue.S(_))

  def fromItem(t: RunTarget, item: Item): Either[String, ActiveRun] =
    import ItemAttributes.{number, text}
    for
      tid  <- text(item, "target")
      _    <- Either.cond(tid == t.id, (), s"pointer item names target $tid, not ${t.id}")
      run  <- text(item, "runId").flatMap(RunId.validate)
      lm   <- text(item, "loadManifestId")
      lh   <- text(item, "logicalHash")
      rev  <- number(item, "revision")
      move <- text(item, "move").flatMap(PointerMove.fromWire)
      at   <- text(item, "movedAt")
    yield ActiveRun(
      t,
      run,
      lm,
      lh,
      rev,
      move,
      at,
      item.get("actor").collect { case AttrValue.S(s) => s },
      item.get("reason").collect { case AttrValue.S(s) => s }
    )

  /** The pointer of `t`, or `None` when no run was ever made active. */
  def active(t: RunTarget): Either[StorageError, Option[ActiveRun]] =
    for
      tbl <- table
      got <- support.get(tbl, key(t, Active))
      out <- got.fold(Right(None))(i =>
        fromItem(t, i).map(Some(_)).left.map(StorageError.Invalid(_))
      )
    yield out

  /** The scope of every run-scoped read of `t`; fails closed when no run is active. */
  def scope(t: RunTarget): Either[StorageError, RunScope] =
    active(t).flatMap {
      case Some(a) => Right(RunScope(t, a.runId))
      case None    => Left(StorageError.NoActiveRun(t.id))
    }

  /**
   * Why the registry does not show `runId` as completely loaded for `cs` (empty when it does): each
   * `CURRENT` must exist, record `runId`, have zero rejects, and the expected logical content.
   */
  def unverified(runId: String, cs: Vector[LoadCompletion]): Either[StorageError, Vector[String]] =
    cs.foldLeft[Either[StorageError, Vector[String]]](Right(Vector.empty)) { (acc, c) =>
      acc.flatMap { v =>
        registry(c.namespace).current(c.registryKey).map {
          case None    => v :+ s"${c.namespace}/${c.registryKey} has no completed load"
          case Some(r) =>
            v ++ Vector(
              Option.when(r.runId != runId)(
                s"${c.namespace}/${c.registryKey} CURRENT records run ${r.runId}, not $runId"
              ),
              Option.when(r.rejectCount != 0)(
                s"${c.namespace}/${c.registryKey} CURRENT has ${r.rejectCount} rejects"
              ),
              Option.when(
                r.entry.logicalContentHash != c.logicalContentHash ||
                  r.entry.logicalHashVersion != c.logicalHashVersion
              )(s"${c.namespace}/${c.registryKey} CURRENT holds other logical content")
            ).flatten
        }
      }
    }

  /**
   * Move `t` forward to `c` (see the class rules). Loaders call this only after a load with no
   * rejects; the pointer verifies the registry itself and does not trust the caller.
   */
  def advance(t: RunTarget, c: RunCandidate): Either[StorageError, PointerOutcome] =
    for
      tbl <- table
      _   <- RunId.validate(c.runId).left.map(StorageError.Invalid(_))
      _   <- Either.cond(
        c.completions.nonEmpty && Option(c.loadManifestId).exists(_.trim.nonEmpty),
        (),
        StorageError.Invalid("a run candidate needs a manifest ID and at least one completed load")
      )
      problems <- unverified(c.runId, c.completions)
      out      <-
        if problems.nonEmpty then
          Right(
            PointerOutcome.NotMoved(s"run ${c.runId} is not verified: ${problems.mkString("; ")}")
          )
        else
          active(t).flatMap {
            case Some(a) if a.runId == c.runId =>
              if a.loadManifestId == c.loadManifestId && a.logicalHash == c.logicalHash then
                record(tbl, a, Some(c)).map(_ => PointerOutcome.Unchanged(a))
              else
                Left(
                  StorageError.Conflict(
                    artifactId(t),
                    s"run ${c.runId} is active from manifest ${a.loadManifestId} " +
                      s"(${a.logicalHash}); refusing manifest ${c.loadManifestId} (${c.logicalHash})"
                  )
                )
            case cur =>
              support.get(tbl, key(t, runKey(c.runId))).flatMap {
                case Some(_) =>
                  Right(
                    PointerOutcome.NotMoved(
                      s"run ${c.runId} was active on ${t.id} before; moving back to it is an " +
                        "explicit rollback, never an advance"
                    )
                  )
                case None =>
                  val next = ActiveRun(
                    t,
                    c.runId,
                    c.loadManifestId,
                    c.logicalHash,
                    cur.fold(1L)(_.revision + 1L),
                    PointerMove.Advance,
                    now,
                    None,
                    None
                  )
                  cas(tbl, cur, next).flatMap {
                    case o @ PointerOutcome.Advanced(a)  => record(tbl, a, Some(c)).map(_ => o)
                    case o @ PointerOutcome.Unchanged(a) => record(tbl, a, Some(c)).map(_ => o)
                    case o                               => Right(o)
                  }
              }
          }
    yield out

  /**
   * Move `t` back to `runId`, a run that was active on `t` before. `actor` and `reason` are
   * required and recorded. Refused unless the run's loads are `CURRENT` again in the registry (the
   * earlier run was reloaded, so its elements carry its run stamp). No loader calls this.
   */
  def rollback(
      t: RunTarget,
      runId: String,
      actor: String,
      reason: String
  ): Either[StorageError, PointerOutcome] =
    for
      tbl <- table
      _   <- RunId.validate(runId).left.map(StorageError.Invalid(_))
      _   <- Either.cond(
        Option(actor).exists(_.trim.nonEmpty) && Option(reason).exists(_.trim.nonEmpty),
        (),
        StorageError.Invalid("a rollback records who and why: actor and reason must not be blank")
      )
      cur <- active(t).flatMap(_.toRight(StorageError.NoActiveRun(t.id)))
      out <-
        if cur.runId == runId then Right(PointerOutcome.Unchanged(cur))
        else
          support.get(tbl, key(t, runKey(runId))).flatMap {
            case None =>
              Left(
                StorageError.Invalid(
                  s"run $runId was never active on ${t.id}; a rollback only returns to an earlier active run"
                )
              )
            case Some(item) =>
              (for
                lm <- ItemAttributes.text(item, "loadManifestId")
                lh <- ItemAttributes.text(item, "logicalHash")
                cs <- ItemAttributes.text(item, "completionsJson").flatMap(LoadCompletion.fromJson)
              yield (lm, lh, cs)).left
                .map(StorageError.Invalid(_))
                .flatMap { (lm, lh, cs) =>
                  unverified(runId, cs).flatMap { problems =>
                    if problems.nonEmpty then
                      Right(
                        PointerOutcome.NotMoved(
                          s"reload run $runId before rolling back to it: ${problems.mkString("; ")}"
                        )
                      )
                    else
                      val next = ActiveRun(
                        t,
                        runId,
                        lm,
                        lh,
                        cur.revision + 1L,
                        PointerMove.Rollback,
                        now,
                        Some(actor),
                        Some(reason)
                      )
                      cas(tbl, Some(cur), next).flatMap {
                        case o @ PointerOutcome.Advanced(a) => record(tbl, a, None).map(_ => o)
                        case o                              => Right(o)
                      }
                  }
                }
          }
    yield out

  /** The moves of `t`, oldest first, at most `limit`. */
  def history(t: RunTarget, limit: Int): Either[StorageError, Vector[ActiveRun]] =
    for
      tbl <- table
      _   <- Either.cond(limit >= 1, (), StorageError.Invalid(s"limit must be >= 1, was $limit"))
      // sort key order: ACTIVE < MOVE#... < RUN#..., so ACTIVE plus `limit` moves come first
      items <- support.queryAll(tbl, "artifactId" -> AttrValue.S(artifactId(t)), limit + 1)
      moves = items.filter(_.get("entryKey").exists {
        case AttrValue.S(k) => k.startsWith("MOVE#"); case _ => false
      })
      out <- moves
        .take(limit)
        .foldLeft[Either[StorageError, Vector[ActiveRun]]](Right(Vector.empty))((acc, i) =>
          acc.flatMap(v => fromItem(t, i).map(v :+ _).left.map(StorageError.Invalid(_)))
        )
    yield out

  /** Compare-and-set ACTIVE from `cur` to `next`; a lost race to the same run is `Unchanged`. */
  private def cas(
      tbl: String,
      cur: Option[ActiveRun],
      next: ActiveRun
  ): Either[StorageError, PointerOutcome] =
    val cond = cur.fold(Condition.NotExists("artifactId"))(a =>
      Condition.Equals("revision", AttrValue.integer(a.revision))
    )
    retrier.run(store.put(tbl, toItem(next, Active), Some(cond))) match
      case Right(())                             => Right(PointerOutcome.Advanced(next))
      case Left(_: StorageError.ConditionFailed) =>
        active(next.target).flatMap {
          case Some(x)
              if x.runId == next.runId && x.loadManifestId == next.loadManifestId &&
                x.logicalHash == next.logicalHash =>
            Right(PointerOutcome.Unchanged(x))
          case Some(x) =>
            Left(
              StorageError.Conflict(
                artifactId(next.target),
                s"pointer moved concurrently to run ${x.runId} revision ${x.revision}; not overwritten"
              )
            )
          case None =>
            Left(StorageError.Conflict(artifactId(next.target), "pointer vanished during update"))
        }
      case Left(e) => Left(e)

  /** Write the run's first-active item (advance only) and the move's audit item, once each. */
  private def record(
      tbl: String,
      a: ActiveRun,
      c: Option[RunCandidate]
  ): Either[StorageError, Unit] =
    def once(item: Item, entryKey: String, same: Item => Boolean) =
      support.putOnce(
        tbl,
        item,
        key(a.target, entryKey),
        Condition.NotExists("artifactId"),
        {
          case Some(s) if same(s) => Right(PutOnce.Unchanged)
          case _                  =>
            Left(StorageError.Conflict(s"${artifactId(a.target)} $entryKey", "audit item differs"))
        }
      )
    val runItem = c.map(cand =>
      key(a.target, runKey(a.runId)) ++ Map(
        "target"                  -> AttrValue.S(a.target.id),
        "runId"                   -> AttrValue.S(a.runId),
        "loadManifestId"          -> AttrValue.S(a.loadManifestId),
        "logicalHash"             -> AttrValue.S(a.logicalHash),
        "completionsJson"         -> AttrValue.S(LoadCompletion.toJson(cand.completions)),
        "firstActiveAt"           -> AttrValue.S(a.movedAt),
        ItemAttributes.ItemFormat -> AttrValue.S(ItemAttributes.FormatV1)
      )
    )
    def sameRun(s: Item) =
      s.get("runId") == Some(AttrValue.S(a.runId)) &&
        s.get("loadManifestId") == Some(AttrValue.S(a.loadManifestId))
    def sameMove(s: Item) = fromItem(a.target, s).toOption.exists(x =>
      x.runId == a.runId && x.revision == a.revision && x.move == a.move
    )
    for
      _ <- runItem.fold[Either[StorageError, PutOnce]](Right(PutOnce.Unchanged))(i =>
        once(i, runKey(a.runId), sameRun)
      )
      _ <- once(toItem(a, moveKey(a.revision)), moveKey(a.revision), sameMove)
    yield ()

object ActiveRunPointers:
  /** `artifactId` namespace of the pointers in the artifact-registry table. */
  val Namespace: String = "active-run"
