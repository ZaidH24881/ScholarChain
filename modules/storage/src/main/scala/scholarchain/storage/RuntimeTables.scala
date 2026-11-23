package scholarchain.storage

import scholarchain.core.*
import upickle.default.ReadWriter

/** Key schema and TTL attribute of one table, for Terraform (infra-engineer) and for the fakes. */
final case class TableSpec(logical: String, keySchema: KeySchema, ttlAttribute: Option[String])

/**
 * The five runtime tables. Logical names are code contracts; physical names are
 * `dynamodb.table-prefix + logical` ([[TableNames]]). No table has an LSI. Since Phase 9 the
 * entity-link cache has one global secondary index, [[EntityLinkCache.byTarget]] (see the work
 * order 04 report of Phase 7 for the other access patterns).
 */
object RuntimeTableSpecs:
  val RunLedger: TableSpec =
    TableSpec("run-ledger", KeySchema("runId", KeyType.S, None), None)
  val EntityLinkCache: TableSpec = TableSpec(
    "entity-link-cache",
    KeySchema("lookupKey", KeyType.S, Some("linkKey" -> KeyType.S)),
    Some("expiresAt")
  )
  val QuerySession: TableSpec = TableSpec(
    "query-session",
    KeySchema("sessionId", KeyType.S, Some("queryId" -> KeyType.S)),
    Some("expiresAt")
  )
  val EvidenceBundle: TableSpec = TableSpec(
    "evidence-bundle",
    KeySchema("queryId", KeyType.S, Some("bundleId" -> KeyType.S)),
    None
  )
  val ArtifactRegistry: TableSpec = TableSpec(
    "artifact-registry",
    KeySchema("artifactId", KeyType.S, Some("entryKey" -> KeyType.S)),
    None
  )
  val all: Vector[TableSpec] =
    Vector(RunLedger, EntityLinkCache, QuerySession, EvidenceBundle, ArtifactRegistry)

/** Outcome of a write that must happen once. */
enum PutOnce:
  case Written

  /** The same content was already stored: an idempotent replay, nothing written. */
  case Unchanged

/** Shared helpers of the runtime tables. */
private[storage] final class TableSupport(store: KeyValueStore, retrier: Retrier):
  def physical(names: TableNames, spec: TableSpec): Either[StorageError, String] =
    names.physical(spec.logical).left.map(StorageError.Invalid(_))

  def get(table: String, key: Item): Either[StorageError, Option[Item]] =
    retrier.run(store.get(table, key, consistent = true))

  /**
   * Put `item` when `condition` holds. On a condition failure, read the stored item and let `judge`
   * decide: `Right(Unchanged)` for a replay, `Left(Conflict)` otherwise.
   */
  def putOnce(
      table: String,
      item: Item,
      key: Item,
      condition: Condition,
      judge: Option[Item] => Either[StorageError, PutOnce]
  ): Either[StorageError, PutOnce] =
    if ItemSize.of(item) > ServiceLimits.DynamoDbMaxItemBytes then
      Left(StorageError.ItemTooLarge(table, ItemSize.of(item), ServiceLimits.DynamoDbMaxItemBytes))
    else
      retrier.run(store.put(table, item, Some(condition))) match
        case Right(())                             => Right(PutOnce.Written)
        case Left(_: StorageError.ConditionFailed) => get(table, key).flatMap(judge)
        case Left(e)                               => Left(e)

  def sameHash(newItem: Item, what: String)(stored: Option[Item]): Either[StorageError, PutOnce] =
    val h = newItem.get(ItemAttributes.RecordHash)
    stored match
      case Some(s) if h.nonEmpty && s.get(ItemAttributes.RecordHash) == h =>
        Right(PutOnce.Unchanged)
      case Some(s) =>
        Left(
          StorageError.Conflict(
            what,
            s"stored recordHash ${s.get(ItemAttributes.RecordHash)} differs from $h; kept the stored item"
          )
        )
      case None => Left(StorageError.Conflict(what, "condition failed but no item is stored"))

  def queryAll(
      table: String,
      partition: (String, AttrValue),
      limit: Int
  ): Either[StorageError, Vector[Item]] =
    @scala.annotation.tailrec
    def go(start: Option[Item], acc: Vector[Item]): Either[StorageError, Vector[Item]] =
      if acc.size >= limit then Right(acc.take(limit))
      else
        retrier.run(store.query(table, partition, start, limit - acc.size, consistent = true)) match
          case Left(e)                             => Left(e)
          case Right(QueryPage(items, None))       => Right((acc ++ items).take(limit))
          case Right(QueryPage(items, Some(next))) => go(Some(next), acc ++ items)
    if limit < 1 then Left(StorageError.Invalid(s"query limit must be >= 1, was $limit"))
    else go(None, Vector.empty)

private[storage] object Records:
  def validated[A](a: A)(using v: Validator[A]): Either[StorageError, A] =
    Validation
      .validate(a)
      .left
      .map(errs => StorageError.Invalid(errs.map(e => s"${e.path}: ${e.message}").mkString("; ")))

  def json[A: ReadWriter](a: A): (String, String) =
    val js = Json.encode(a)
    (js, StableHash.contentHash(js))

  def timestamp(path: String, s: String): Either[StorageError, String] =
    if s == null then Left(StorageError.Invalid(s"$path is missing"))
    else
      Checks
        .timestamp(path, s)
        .headOption
        .fold(Right(s))(e => Left(StorageError.Invalid(e.message)))

// ---------------------------------------------------------------------------------------------
// RunLedger
// ---------------------------------------------------------------------------------------------

/** Run status. `SUCCEEDED` and `FAILED` are terminal: nothing leaves them. */
enum RunStatus(val wire: String):
  case Started   extends RunStatus("STARTED")
  case Running   extends RunStatus("RUNNING")
  case Succeeded extends RunStatus("SUCCEEDED")
  case Failed    extends RunStatus("FAILED")

  def terminal: Boolean = this == Succeeded || this == Failed

  def allowedNext: Set[RunStatus] = this match
    case Started            => Set(Running, Succeeded, Failed)
    case Running            => Set(Succeeded, Failed)
    case Succeeded | Failed => Set.empty

object RunStatus:
  def fromWire(s: String): Either[String, RunStatus] =
    values.find(_.wire == s).toRight(s"unknown run status '$s'")

/**
 * One `RunLedger` item. Key: `runId` (S). Attributes: `jobName`, `codeVersion`, `runManifestHash`
 * (S), `runManifestJson` (S, the compact core `RunManifest`), `status` (S), `startedAt`,
 * `updatedAt` (S, ISO-8601 UTC, caller-supplied), `statusDetail` (S, optional), `revision` (N), and
 * (Phase 8) `progressJson` (S, optional): the job's own checkpoint document, for example the
 * embedding run's `embedding-run-progress-v1` ([[EmbeddingRunProgress]]), with `progressHash` (S,
 * its SHA-256). No TTL: the ledger is audit evidence.
 */
final case class RunLedgerEntry(
    runId: String,
    manifest: RunManifest,
    runManifestHash: String,
    status: RunStatus,
    startedAt: String,
    updatedAt: String,
    statusDetail: Option[String],
    revision: Long,
    progress: Option[String] = None
)

object RunLedgerEntry:
  def toItem(e: RunLedgerEntry): Item =
    Map(
      "runId"                   -> AttrValue.S(e.runId),
      "jobName"                 -> AttrValue.S(e.manifest.jobName),
      "codeVersion"             -> AttrValue.S(e.manifest.codeVersion),
      "runManifestHash"         -> AttrValue.S(e.runManifestHash),
      "runManifestJson"         -> AttrValue.S(Json.encode(e.manifest)),
      "status"                  -> AttrValue.S(e.status.wire),
      "startedAt"               -> AttrValue.S(e.startedAt),
      "updatedAt"               -> AttrValue.S(e.updatedAt),
      "revision"                -> AttrValue.integer(e.revision),
      ItemAttributes.ItemFormat -> AttrValue.S(ItemAttributes.FormatV1)
    ) ++ e.statusDetail.map(d => "statusDetail" -> AttrValue.S(d)) ++
      e.progress.toVector.flatMap(p =>
        Vector(
          "progressJson" -> AttrValue.S(p),
          "progressHash" -> AttrValue.S(StableHash.contentHash(p))
        )
      )

  def fromItem(item: Item): Either[String, RunLedgerEntry] =
    import ItemAttributes.{number, text}
    for
      runId    <- text(item, "runId")
      mjson    <- text(item, "runManifestJson")
      manifest <- Json.decode[RunManifest](mjson)
      hash     <- text(item, "runManifestHash")
      _ <- Either.cond(RunManifestHash.compute(manifest) == hash, (), "runManifestHash mismatch")
      _ <- Either.cond(
        RunId.derive(manifest) == runId,
        (),
        "runId does not derive from the manifest"
      )
      status   <- text(item, "status").flatMap(RunStatus.fromWire)
      started  <- text(item, "startedAt")
      updated  <- text(item, "updatedAt")
      revision <- number(item, "revision")
      progress = item.get("progressJson").collect { case AttrValue.S(s) => s }
      _ <- Either.cond(
        progress.forall(p =>
          item.get("progressHash").contains(AttrValue.S(StableHash.contentHash(p)))
        ),
        (),
        "progressHash mismatch"
      )
    yield RunLedgerEntry(
      runId,
      manifest,
      hash,
      status,
      started,
      updated,
      item.get("statusDetail").collect { case AttrValue.S(s) => s },
      revision,
      progress
    )

enum StartOutcome:
  case Started(entry: RunLedgerEntry)

  /** The same manifest was already started: idempotent; the stored entry is returned. */
  case AlreadyStarted(entry: RunLedgerEntry)

enum TransitionOutcome:
  case Transitioned(entry: RunLedgerEntry)

  /** The run is already in the requested state: an idempotent replay. */
  case AlreadyInState(entry: RunLedgerEntry)

/**
 * Run ledger. Access patterns: get a run by `runId`; start a run once; move its status forward.
 *
 * Start is put-if-absent (`attribute_not_exists(runId)`); a replay with the same manifest is
 * [[StartOutcome.AlreadyStarted]]. A status change reads the entry and puts the new one on
 * condition `status = :expected AND revision = :read`, so concurrent writers cannot lose an update
 * and nothing leaves a terminal state.
 */
final class RunLedger(store: KeyValueStore, names: TableNames, retrier: Retrier):
  private val support = TableSupport(store, retrier)
  private def table   = support.physical(names, RuntimeTableSpecs.RunLedger)

  private def key(runId: String): Item = Map("runId" -> AttrValue.S(runId))

  def get(runId: String): Either[StorageError, Option[RunLedgerEntry]] =
    for
      t   <- table
      got <- support.get(t, key(runId))
      out <- got match
        case None    => Right(None)
        case Some(i) => RunLedgerEntry.fromItem(i).map(Some(_)).left.map(StorageError.Invalid(_))
    yield out

  def start(manifest: RunManifest, at: String): Either[StorageError, StartOutcome] =
    for
      t  <- table
      m  <- Records.validated(manifest)
      ts <- Records.timestamp("startedAt", at)
      entry = RunLedgerEntry(
        RunId.derive(m),
        m,
        RunManifestHash.compute(m),
        RunStatus.Started,
        ts,
        ts,
        None,
        1L
      )
      out <- retrier.run(
        store.put(t, RunLedgerEntry.toItem(entry), Some(Condition.NotExists("runId")))
      ) match
        case Right(())                             => Right(StartOutcome.Started(entry))
        case Left(_: StorageError.ConditionFailed) =>
          get(entry.runId).flatMap {
            case Some(stored) if stored.runManifestHash == entry.runManifestHash =>
              Right(StartOutcome.AlreadyStarted(stored))
            case Some(stored) =>
              Left(
                StorageError.Conflict(
                  s"run ${entry.runId}",
                  s"stored manifest ${stored.runManifestHash} differs"
                )
              )
            case None =>
              Left(StorageError.Conflict(s"run ${entry.runId}", "condition failed but no item"))
          }
        case Left(e) => Left(e)
    yield out

  def transition(
      runId: String,
      from: RunStatus,
      to: RunStatus,
      at: String,
      detail: Option[String]
  ): Either[StorageError, TransitionOutcome] =
    def judge(stored: RunLedgerEntry): Either[StorageError, TransitionOutcome] =
      if stored.status == to then Right(TransitionOutcome.AlreadyInState(stored))
      else
        Left(
          StorageError.Conflict(
            s"run $runId",
            s"run is ${stored.status.wire}, not ${from.wire}; ${from.wire} -> ${to.wire} refused"
          )
        )
    for
      t <- table
      _ <- Either.cond(
        from.allowedNext.contains(to),
        (),
        StorageError.Invalid(s"illegal transition ${from.wire} -> ${to.wire}")
      )
      ts     <- Records.timestamp("updatedAt", at)
      stored <- get(runId).flatMap(
        _.toRight(StorageError.NotFound(Service.DynamoDb, "NoRun", runId))
      )
      out <-
        if stored.status != from then judge(stored)
        else
          val next = stored.copy(
            status = to,
            updatedAt = ts,
            statusDetail = detail,
            revision = stored.revision + 1
          )
          val cond = Condition.And(
            Condition.Equals("status", AttrValue.S(from.wire)),
            Condition.Equals("revision", AttrValue.integer(stored.revision))
          )
          retrier.run(store.put(t, RunLedgerEntry.toItem(next), Some(cond))) match
            case Right(()) => Right(TransitionOutcome.Transitioned(next))
            case Left(_: StorageError.ConditionFailed) =>
              get(runId)
                .flatMap(_.toRight(StorageError.NotFound(Service.DynamoDb, "NoRun", runId)))
                .flatMap(judge)
            case Left(e) => Left(e)
    yield out

  /**
   * Replace the progress document of a non-terminal run (Phase 8), keeping its status: a put on
   * condition `status = :read AND revision = :read`, so a concurrent writer's update is detected
   * ([[StorageError.Conflict]]), never lost. The same progress again is a no-op. The item bound
   * (400 KB, D1) applies; a larger document is refused.
   */
  def recordProgress(
      runId: String,
      progressJson: String,
      at: String
  ): Either[StorageError, RunLedgerEntry] =
    for
      t      <- table
      ts     <- Records.timestamp("updatedAt", at)
      stored <- get(runId).flatMap(
        _.toRight(StorageError.NotFound(Service.DynamoDb, "NoRun", runId))
      )
      _ <- Either.cond(
        !stored.status.terminal,
        (),
        StorageError.Conflict(s"run $runId", s"run is ${stored.status.wire}; progress is final")
      )
      out <-
        if stored.progress.contains(progressJson) then Right(stored)
        else
          val next = stored.copy(
            updatedAt = ts,
            progress = Some(progressJson),
            revision = stored.revision + 1
          )
          val item = RunLedgerEntry.toItem(next)
          val cond = Condition.And(
            Condition.Equals("status", AttrValue.S(stored.status.wire)),
            Condition.Equals("revision", AttrValue.integer(stored.revision))
          )
          if ItemSize.of(item) > ServiceLimits.DynamoDbMaxItemBytes then
            Left(
              StorageError.ItemTooLarge(t, ItemSize.of(item), ServiceLimits.DynamoDbMaxItemBytes)
            )
          else
            retrier.run(store.put(t, item, Some(cond))) match
              case Right(())                             => Right(next)
              case Left(_: StorageError.ConditionFailed) =>
                // An ambiguous attempt (a timeout whose write applied) makes the retry fail its
                // condition on the caller's own write (B03-11): the stored entry then holds this
                // progress at exactly the next revision and the same status. Anything else is a
                // concurrent writer's change.
                get(runId).flatMap {
                  case Some(now)
                      if now.revision == next.revision && now.status == next.status &&
                        now.progress == next.progress =>
                    Right(now)
                  case _ =>
                    Left(StorageError.Conflict(s"run $runId", "the run changed during the update"))
                }
              case Left(e) => Left(e)
    yield out

// ---------------------------------------------------------------------------------------------
// EntityLinkCache
// ---------------------------------------------------------------------------------------------

/**
 * Entity link cache: runtime resolution of a name or identifier to canonical researcher IDs
 * (rulings-01 item 2: Researcher and Work stay out of the DynamoDB manifest; runtime name
 * resolution uses Neptune or this cache).
 *
 * Key: `lookupKey` (S) = the `MatchDecision.sourceId`, a namespaced join key such as
 * `orcid:0000-0002-1825-0097` or `dblp-person:Ming%20Gu%200002` ([[EntityLinkCache.nameKey]]);
 * `linkKey` (S) = `<policyVersion>#<targetId>`. Attributes: `targetId` (S, the canonical researcher
 * ID), `decision` (S), `confidence` (N), `policyVersion` (S), `decidedAt` (S), `recordJson`,
 * `recordHash`, `recordRunId`, `itemFormat`, and the TTL attribute `expiresAt` (N, epoch seconds).
 *
 * Access pattern: Query `lookupKey = :k` (one name or identifier), keep the `ACCEPTED` links of the
 * wanted policy version. TTL is justified: every entry is a copy of an entity-resolution decision
 * whose durable record is the entity-resolution output in S3, so an expired entry is recomputed,
 * never lost. Writes are once per key: a replay of the same decision is a no-op, a different
 * decision under the same key is a conflict, and an expired (but not yet deleted) entry may be
 * replaced (`attribute_not_exists(lookupKey) OR expiresAt < :now`).
 */
final class EntityLinkCache(
    store: KeyValueStore,
    names: TableNames,
    settings: DynamoDbSettings,
    clock: Clock,
    retrier: Retrier,
    targetIndex: Option[String] = None
):
  private val support = TableSupport(store, retrier)
  private def table   = support.physical(names, RuntimeTableSpecs.EntityLinkCache)
  private def now     = clock.nowMillis() / 1000L

  def linkKey(policyVersion: String, targetId: String): String = s"$policyVersion#$targetId"

  def toItem(d: MatchDecision, expiresAt: Long): Item =
    val (js, hash) = Records.json(d)
    val policy     = d.provenance.policyVersion.getOrElse("")
    Map(
      "lookupKey"                -> AttrValue.S(d.sourceId),
      "linkKey"                  -> AttrValue.S(linkKey(policy, d.targetId)),
      "targetId"                 -> AttrValue.S(d.targetId),
      "decision"                 -> AttrValue.S(d.decision.wire),
      "confidence"               -> AttrValue.decimal(d.confidence).getOrElse(AttrValue.N("0")),
      "policyVersion"            -> AttrValue.S(policy),
      "decidedAt"                -> AttrValue.S(d.decidedAt),
      "expiresAt"                -> AttrValue.integer(expiresAt),
      ItemAttributes.RecordJson  -> AttrValue.S(js),
      ItemAttributes.RecordHash  -> AttrValue.S(hash),
      ItemAttributes.RecordRunId -> AttrValue.S(d.provenance.runId),
      ItemAttributes.ItemFormat  -> AttrValue.S(ItemAttributes.FormatV1)
    )

  def put(d: MatchDecision): Either[StorageError, PutOnce] =
    for
      t <- table
      v <- Records.validated(d)
      item = toItem(v, now + settings.entityLinkCacheTtlSeconds)
      cond = Condition.Or(
        Condition.NotExists("lookupKey"),
        Condition.LessThan("expiresAt", AttrValue.integer(now))
      )
      out <- support.putOnce(
        t,
        item,
        Map("lookupKey" -> item("lookupKey"), "linkKey" -> item("linkKey")),
        cond,
        support.sameHash(item, s"entity link ${v.sourceId} -> ${v.targetId}")
      )
    yield out

  /** The live (unexpired) decisions for `lookupKey` under `policyVersion`, at most `limit`. */
  def lookup(
      lookupKey: String,
      policyVersion: String,
      limit: Int
  ): Either[StorageError, Vector[MatchDecision]] =
    for
      t     <- table
      items <- support.queryAll(t, "lookupKey" -> AttrValue.S(lookupKey), limit)
      out   <- live(items, policyVersion)
    yield out

  private def live(
      items: Vector[Item],
      policyVersion: String
  ): Either[StorageError, Vector[MatchDecision]] =
    items
      .filter(i =>
        i.get("expiresAt").collect { case AttrValue.N(n) => n.toLong >= now }.getOrElse(false) &&
          i.get("policyVersion").contains(AttrValue.S(policyVersion))
      )
      .foldLeft[Either[StorageError, Vector[MatchDecision]]](Right(Vector.empty)) { (acc, i) =>
        acc.flatMap(v =>
          ItemAttributes.record[MatchDecision](i).map(v :+ _).left.map(StorageError.Invalid(_))
        )
      }

  /**
   * The live decisions whose `targetId` is `targetId` under `policyVersion`, at most `limit` (Phase
   * 9): a Query of the GSI `entity-link-by-target` (the logical name
   * [[EntityLinkCache.ByTargetIndex]]; physical name `dynamodb.index-prefix` + that name), in
   * `lookupKey` order. Together with [[lookup]] it gives every decision an identifier takes part
   * in, on either side. A cache without a configured index refuses with
   * [[StorageError.Unavailable]].
   */
  def lookupByTarget(
      targetId: String,
      policyVersion: String,
      limit: Int
  ): Either[StorageError, Vector[MatchDecision]] =
    @scala.annotation.tailrec
    def go(
        t: String,
        ix: String,
        start: Option[Item],
        acc: Vector[Item]
    ): Either[StorageError, Vector[Item]] =
      if acc.size >= limit then Right(acc.take(limit))
      else
        val q = IndexQuery(ix, "targetId" -> AttrValue.S(targetId), true, limit - acc.size, start)
        retrier.run(store.queryIndex(t, q)) match
          case Left(e)                             => Left(e)
          case Right(QueryPage(items, None))       => Right((acc ++ items).take(limit))
          case Right(QueryPage(items, Some(next))) => go(t, ix, Some(next), acc ++ items)
    for
      t  <- table
      ix <- targetIndex.toRight(
        StorageError.Unavailable("the entity-link by-target index", "no index name is configured")
      )
      _     <- Bounds.check("limit", limit, Int.MaxValue)
      items <- go(t, ix, None, Vector.empty)
      out   <- live(items, policyVersion)
    yield out

  /** The canonical researcher IDs that `lookupKey` resolves to (accepted decisions only). */
  def resolve(
      lookupKey: String,
      policyVersion: String,
      limit: Int
  ): Either[StorageError, Vector[String]] =
    lookup(lookupKey, policyVersion, limit).map(
      _.filter(_.decision == MatchOutcome.Accepted).map(_.targetId)
    )

object EntityLinkCache:
  /** Logical name of the reverse index (physical: `dynamodb.index-prefix` + this name). */
  val ByTargetIndex: String = "entity-link-by-target"

  /**
   * The reverse index of the cache (Phase 9): partition `targetId` (S), sort `lookupKey` (S),
   * projecting what [[EntityLinkCache.lookupByTarget]] reads. Every cache item holds both keys.
   */
  def byTarget(physicalName: String): SecondaryIndex =
    SecondaryIndex(
      physicalName,
      "targetId"  -> KeyType.S,
      "lookupKey" -> KeyType.S,
      Vector(
        "decision",
        "policyVersion",
        "expiresAt",
        ItemAttributes.RecordJson,
        ItemAttributes.RecordHash
      )
    )

  /** The lookup key of a DBLP person name: its `IdentifierNormalizer.joinKey`. */
  def nameKey(rawName: String): Either[String, String] =
    DblpPersonName
      .normalize(rawName)
      .map(n => IdentifierNormalizer.joinKey(IdentifierKind.DblpPerson, n.key))

// ---------------------------------------------------------------------------------------------
// QuerySession
// ---------------------------------------------------------------------------------------------

/**
 * Query sessions. Key: `sessionId` (S), `queryId` (S). Attributes: `planJson`, `planHash` (S),
 * `answerJson`, `answerHash` (S, once answered), `createdAt` (S), `expiresAt` (N, TTL),
 * `itemFormat`. Access patterns: get one query of a session; list a session's queries (Query on
 * `sessionId`). TTL is justified: a session is a disposable conversation cache; the durable
 * evidence of an answer is its `EvidenceBundle` item and the run records.
 */
final class QuerySessions(
    store: KeyValueStore,
    names: TableNames,
    settings: DynamoDbSettings,
    clock: Clock,
    retrier: Retrier
):
  private val support   = TableSupport(store, retrier)
  private def table     = support.physical(names, RuntimeTableSpecs.QuerySession)
  private val SessionId = "^[A-Za-z0-9][A-Za-z0-9._:-]{0,255}$".r

  private def key(sessionId: String, queryId: String): Item =
    Map("sessionId" -> AttrValue.S(sessionId), "queryId" -> AttrValue.S(queryId))

  def recordPlan(
      sessionId: String,
      plan: QueryPlan,
      createdAt: String
  ): Either[StorageError, PutOnce] =
    for
      t <- table
      _ <- Either.cond(
        SessionId.matches(Option(sessionId).getOrElse("")),
        (),
        StorageError.Invalid(s"malformed sessionId '$sessionId'")
      )
      p  <- Records.validated(plan)
      ts <- Records.timestamp("createdAt", createdAt)
      (js, hash) = Records.json(p)
      item       = key(sessionId, p.queryId) ++ Map(
        "planJson"  -> AttrValue.S(js),
        "planHash"  -> AttrValue.S(hash),
        "createdAt" -> AttrValue.S(ts),
        "expiresAt" -> AttrValue.integer(
          clock.nowMillis() / 1000L + settings.querySessionTtlSeconds
        ),
        ItemAttributes.ItemFormat -> AttrValue.S(ItemAttributes.FormatV1)
      )
      out <- support.putOnce(
        t,
        item,
        key(sessionId, p.queryId),
        Condition.NotExists("sessionId"),
        {
          case Some(s) if s.get("planHash") == item.get("planHash") => Right(PutOnce.Unchanged)
          case _                                                    =>
            Left(
              StorageError
                .Conflict(s"session $sessionId query ${p.queryId}", "a different plan is stored")
            )
        }
      )
    yield out

  /** Attach the answer once; the same answer again is a no-op, a different one a conflict. */
  def recordAnswer(sessionId: String, answer: AnswerResponse): Either[StorageError, PutOnce] =
    for
      t      <- table
      a      <- Records.validated(answer)
      stored <- support
        .get(t, key(sessionId, a.queryId))
        .flatMap(
          _.toRight(StorageError.NotFound(Service.DynamoDb, "NoQuery", s"$sessionId/${a.queryId}"))
        )
      (js, hash) = Records.json(a)
      out <- stored.get("answerHash") match
        case Some(AttrValue.S(h)) if h == hash => Right(PutOnce.Unchanged)
        case Some(_)                           =>
          Left(
            StorageError.Conflict(
              s"session $sessionId query ${a.queryId}",
              "a different answer is stored"
            )
          )
        case None =>
          stored.get("planHash") match
            case Some(planHash @ AttrValue.S(_)) =>
              putAnswer(t, sessionId, a.queryId, stored, planHash, js, hash)
            case _ =>
              // B03-11: a malformed stored item is an error value, never an exception.
              Left(
                StorageError.Invalid(
                  s"session $sessionId query ${a.queryId}: the stored item has no planHash"
                )
              )
    yield out

  private def putAnswer(
      t: String,
      sessionId: String,
      queryId: String,
      stored: Item,
      planHash: AttrValue,
      js: String,
      hash: String
  ): Either[StorageError, PutOnce] =
    val item =
      stored ++ Map("answerJson" -> AttrValue.S(js), "answerHash" -> AttrValue.S(hash))
    val cond = Condition.And(
      Condition.Equals("planHash", planHash),
      Condition.NotExists("answerHash")
    )
    support.putOnce(
      t,
      item,
      key(sessionId, queryId),
      cond,
      {
        case Some(s) if s.get("answerHash").contains(AttrValue.S(hash)) =>
          Right(PutOnce.Unchanged)
        case _ =>
          Left(
            StorageError.Conflict(
              s"session $sessionId query $queryId",
              "a different answer is stored"
            )
          )
      }
    )

  def get(
      sessionId: String,
      queryId: String
  ): Either[StorageError, Option[(QueryPlan, Option[AnswerResponse])]] =
    for
      t   <- table
      got <- support.get(t, key(sessionId, queryId))
      out <- got match
        case None    => Right(None)
        case Some(i) =>
          (for
            pj   <- ItemAttributes.text(i, "planJson")
            plan <- Json.decode[QueryPlan](pj)
            ans  <- i.get("answerJson") match
              case Some(AttrValue.S(aj)) => Json.decode[AnswerResponse](aj).map(Some(_))
              case _                     => Right(None)
          yield Some((plan, ans))).left.map(StorageError.Invalid(_))
    yield out

  def queryIds(sessionId: String, limit: Int): Either[StorageError, Vector[String]] =
    for
      t     <- table
      items <- support.queryAll(t, "sessionId" -> AttrValue.S(sessionId), limit)
    yield items.flatMap(_.get("queryId").collect { case AttrValue.S(q) => q })

// ---------------------------------------------------------------------------------------------
// EvidenceBundle
// ---------------------------------------------------------------------------------------------

/**
 * Evidence bundles. Key: `queryId` (S), `bundleId` (S). Attributes: `recordJson`, `recordHash`,
 * `recordRunId`, `graphFactCount` (N), `semanticContextCount` (N), `itemFormat`. Access patterns:
 * get the bundle of an answer (`queryId` + `bundleId`); list a query's bundles (Query on
 * `queryId`). No TTL: bundles are the audit evidence of answers. Writes are once per key. A bundle
 * over the item bound is refused (`ItemTooLarge`), never truncated.
 */
final class EvidenceBundles(
    store: KeyValueStore,
    names: TableNames,
    settings: DynamoDbSettings,
    retrier: Retrier
):
  private val support = TableSupport(store, retrier)
  private def table   = support.physical(names, RuntimeTableSpecs.EvidenceBundle)

  def toItem(b: EvidenceBundle): Item =
    val (js, hash) = Records.json(b)
    Map(
      "queryId"                  -> AttrValue.S(b.queryId),
      "bundleId"                 -> AttrValue.S(b.bundleId),
      "graphFactCount"           -> AttrValue.integer(b.graphFacts.size.toLong),
      "semanticContextCount"     -> AttrValue.integer(b.semanticContext.size.toLong),
      ItemAttributes.RecordJson  -> AttrValue.S(js),
      ItemAttributes.RecordHash  -> AttrValue.S(hash),
      ItemAttributes.RecordRunId -> AttrValue.S(b.provenance.runId),
      ItemAttributes.ItemFormat  -> AttrValue.S(ItemAttributes.FormatV1)
    )

  def put(bundle: EvidenceBundle): Either[StorageError, PutOnce] =
    for
      t <- table
      b <- Records.validated(bundle)
      item = toItem(b)
      _ <- Either.cond(
        ItemSize.of(item) <= settings.maxItemBytes,
        (),
        StorageError.ItemTooLarge(t, ItemSize.of(item), settings.maxItemBytes)
      )
      out <- support.putOnce(
        t,
        item,
        Map("queryId" -> item("queryId"), "bundleId" -> item("bundleId")),
        Condition.NotExists("queryId"),
        support.sameHash(item, s"evidence bundle ${b.bundleId}")
      )
    yield out

  def get(queryId: String, bundleId: String): Either[StorageError, Option[EvidenceBundle]] =
    for
      t   <- table
      got <- support.get(
        t,
        Map("queryId" -> AttrValue.S(queryId), "bundleId" -> AttrValue.S(bundleId))
      )
      out <- got.fold(Right(None))(i =>
        ItemAttributes.record[EvidenceBundle](i).map(Some(_)).left.map(StorageError.Invalid(_))
      )
    yield out

  def forQuery(queryId: String, limit: Int): Either[StorageError, Vector[EvidenceBundle]] =
    for
      t     <- table
      items <- support.queryAll(t, "queryId" -> AttrValue.S(queryId), limit)
      out   <- items.foldLeft[Either[StorageError, Vector[EvidenceBundle]]](Right(Vector.empty)) {
        (acc, i) =>
          acc.flatMap(v =>
            ItemAttributes.record[EvidenceBundle](i).map(v :+ _).left.map(StorageError.Invalid(_))
          )
      }
    yield out

// ---------------------------------------------------------------------------------------------
// ArtifactRegistry
// ---------------------------------------------------------------------------------------------

/**
 * One completed table load. `entry` is the manifest entry that was loaded; its logical hash and
 * version decide whether a later manifest's entry is the same content.
 *
 * @param embeddingModel
 *   S3 Vectors loads only (Phase 8, work order 07): the [[EmbeddingModel.label]]
 *   (`provider/modelId@modelVersion/dimension`) of the model whose vectors the load wrote. A later
 *   load of the same run and logical content is skipped only when this also matches, so a model
 *   change always reloads. `None` for DynamoDB and Neptune loads.
 */
final case class TableLoadRecord(
    logicalTable: String,
    entry: LoadManifestEntry,
    loadManifestId: String,
    runId: String,
    itemsWritten: Long,
    itemsUnchanged: Long,
    rejectCount: Long,
    completedAt: String,
    revision: Long,
    embeddingModel: Option[String] = None
)

/**
 * Artifact registry. Key: `artifactId` (S), `entryKey` (S). For a DynamoDB logical table,
 * `artifactId = dynamodb-table/<logicalTable>` with two kinds of entry:
 *
 *   - `entryKey = CURRENT`: the last completed load. Attributes `logicalContentHash`,
 *     `logicalHashVersion`, `loadManifestId`, `runId` (S), `entryJson` (S, the core
 *     `LoadManifestEntry`), `itemsWritten`, `itemsUnchanged`, `rejectCount`, `revision` (N),
 *     `completedAt` (S). Updated by compare-and-set on `revision`, so a concurrent loader's update
 *     is detected and reported, never overwritten.
 *   - `entryKey = LOAD#<loadManifestId>`: one history item per manifest, written once. A record
 *     with an `embeddingModel` (S3 Vectors) uses `LOAD#<loadManifestId>#MODEL#<embeddingModel>`, so
 *     a reload of the same manifest with another model gets its own history item.
 *
 * Optional attribute `embeddingModel` (S): present only on S3 Vectors records
 * ([[TableLoadRecord.embeddingModel]]).
 *
 * No TTL and no deletes: the registry is audit evidence.
 *
 * '''Namespaces''' (work order 05). One registry table holds the loads of every target; the
 * `namespace` separates them: `dynamodb-table/<logicalTable>` (the default, work order 04),
 * `neptune-load/<manifest tableName>` ([[ArtifactRegistry.NeptuneNamespace]]), and
 * `s3-vectors-index/<indexName>` ([[ArtifactRegistry.VectorIndexNamespace]]). For the other
 * namespaces the `logicalTable` field holds the Neptune table name or the index name. The same
 * table also holds the active-run pointers (`active-run/<target>`, [[ActiveRunPointers]]).
 *
 * '''CURRENT and runs''' (Phase 8). A later load of the same logical content is skipped only when
 * `CURRENT` also records the same `runId`: a new run reloads (and so re-stamps) every element, so
 * that every element of the active run carries its run stamp.
 */
final class ArtifactRegistry(
    store: KeyValueStore,
    names: TableNames,
    retrier: Retrier,
    val namespace: String = ArtifactRegistry.DynamoDbNamespace
):
  private val support = TableSupport(store, retrier)
  private def table   = support.physical(names, RuntimeTableSpecs.ArtifactRegistry)
  val Current: String = "CURRENT"

  def artifactId(logicalTable: String): String = s"$namespace/$logicalTable"

  private def key(logicalTable: String, entryKey: String): Item =
    Map("artifactId" -> AttrValue.S(artifactId(logicalTable)), "entryKey" -> AttrValue.S(entryKey))

  def toItem(r: TableLoadRecord, entryKey: String): Item =
    key(r.logicalTable, entryKey) ++ Map(
      "logicalTable"            -> AttrValue.S(r.logicalTable),
      "logicalContentHash"      -> AttrValue.S(r.entry.logicalContentHash),
      "logicalHashVersion"      -> AttrValue.S(r.entry.logicalHashVersion),
      "loadManifestId"          -> AttrValue.S(r.loadManifestId),
      "runId"                   -> AttrValue.S(r.runId),
      "entryJson"               -> AttrValue.S(Json.encode(r.entry)),
      "itemsWritten"            -> AttrValue.integer(r.itemsWritten),
      "itemsUnchanged"          -> AttrValue.integer(r.itemsUnchanged),
      "rejectCount"             -> AttrValue.integer(r.rejectCount),
      "completedAt"             -> AttrValue.S(r.completedAt),
      "revision"                -> AttrValue.integer(r.revision),
      ItemAttributes.ItemFormat -> AttrValue.S(ItemAttributes.FormatV1)
    ) ++ r.embeddingModel.map(m => "embeddingModel" -> AttrValue.S(m))

  def fromItem(item: Item): Either[String, TableLoadRecord] =
    import ItemAttributes.{number, text}
    for
      lt    <- text(item, "logicalTable")
      ej    <- text(item, "entryJson")
      entry <- Json.decode[LoadManifestEntry](ej)
      lm    <- text(item, "loadManifestId")
      run   <- text(item, "runId")
      w     <- number(item, "itemsWritten")
      u     <- number(item, "itemsUnchanged")
      r     <- number(item, "rejectCount")
      at    <- text(item, "completedAt")
      rev   <- number(item, "revision")
      model <- item.get("embeddingModel") match
        case None                 => Right(None)
        case Some(AttrValue.S(s)) => Right(Some(s))
        case Some(other) => Left(s"attribute 'embeddingModel' must be a string, was $other")
      _ <- Either.cond(
        item.get("logicalContentHash").contains(AttrValue.S(entry.logicalContentHash)),
        (),
        "logicalContentHash differs from entryJson"
      )
    yield TableLoadRecord(lt, entry, lm, run, w, u, r, at, rev, model)

  def current(logicalTable: String): Either[StorageError, Option[TableLoadRecord]] =
    for
      t   <- table
      got <- support.get(t, key(logicalTable, Current))
      out <- got.fold(Right(None))(i => fromItem(i).map(Some(_)).left.map(StorageError.Invalid(_)))
    yield out

  /**
   * Record a completed load: compare-and-set `CURRENT` from `expectedRevision` (`None`: no
   * `CURRENT` yet) to `expectedRevision + 1`, then write the history item once. A replay of the
   * same manifest and content is [[PutOnce.Unchanged]]; anything else is a conflict.
   */
  def recordLoad(
      r: TableLoadRecord,
      expectedRevision: Option[Long]
  ): Either[StorageError, PutOnce] =
    def same(s: TableLoadRecord): Boolean =
      s.loadManifestId == r.loadManifestId && r.entry.sameLogicalContent(s.entry) &&
        s.embeddingModel == r.embeddingModel
    val rec  = r.copy(revision = expectedRevision.getOrElse(0L) + 1L)
    val cond = expectedRevision.fold(Condition.NotExists("artifactId"))(rv =>
      Condition.Equals("revision", AttrValue.integer(rv))
    )
    for
      t   <- table
      cur <- support.putOnce(
        t,
        toItem(rec, Current),
        key(r.logicalTable, Current),
        cond,
        {
          case Some(i) =>
            fromItem(i) match
              case Right(s) if same(s) => Right(PutOnce.Unchanged)
              case Right(s)            =>
                Left(
                  StorageError.Conflict(
                    artifactId(r.logicalTable),
                    s"CURRENT moved to manifest ${s.loadManifestId} revision ${s.revision}; not overwritten"
                  )
                )
              case Left(msg) => Left(StorageError.Invalid(msg))
          case None =>
            Left(
              StorageError.Conflict(artifactId(r.logicalTable), "CURRENT vanished during update")
            )
        }
      )
      hist = s"LOAD#${r.loadManifestId}" + r.embeddingModel.fold("")(m => s"#MODEL#$m")
      _ <- support.putOnce(
        t,
        toItem(rec, hist),
        key(r.logicalTable, hist),
        Condition.NotExists("artifactId"),
        {
          case Some(i) =>
            fromItem(i) match
              case Right(s) if same(s) => Right(PutOnce.Unchanged)
              case _                   =>
                Left(
                  StorageError
                    .Conflict(s"${artifactId(r.logicalTable)} $hist", "history item differs")
                )
          case None =>
            Left(
              StorageError
                .Conflict(s"${artifactId(r.logicalTable)} $hist", "condition failed but no item")
            )
        }
      )
    yield cur

object ArtifactRegistry:
  val DynamoDbNamespace: String    = "dynamodb-table"
  val NeptuneNamespace: String     = "neptune-load"
  val VectorIndexNamespace: String = "s3-vectors-index"
