package scholarchain.storage

import scholarchain.core.*
import scholarchain.storage.fake.InMemoryKeyValueStore
import Fixtures.*

class RuntimeTablesSuite extends munit.FunSuite:
  private val T0    = 1_800_000_000_000L
  private def env() =
    val time  = FakeTime(T0)
    val store = InMemoryKeyValueStore(runtimeSchemas)
    (store, time, retrier(time))

  private val at1 = "2026-11-17T10:00:00Z"
  private val at2 = "2026-11-17T11:00:00Z"

  test(
    "RunLedger: run start is put-if-absent; a duplicate start of the same manifest is idempotent"
  ) {
    val (store, _, r) = env()
    val ledger        = RunLedger(store, names, r)
    val first         = ledger.start(runManifest, at1)
    assert(first.exists(_.isInstanceOf[StartOutcome.Started]))
    val again = ledger.start(runManifest, at2)
    again match
      case Right(StartOutcome.AlreadyStarted(e)) => assertEquals(e.startedAt, at1)
      case other                                 => fail(s"unexpected $other")
    assertEquals(store.puts, 1)
    val stored = ledger.get(RunId.derive(runManifest)).toOption.flatten.get
    assertEquals(stored.manifest, runManifest)
    assertEquals(RunLedgerEntry.fromItem(RunLedgerEntry.toItem(stored)), Right(stored))
  }

  test(
    "RunLedger: forward transitions, idempotent replay, and no regression from a terminal state"
  ) {
    val (store, _, r) = env()
    val ledger        = RunLedger(store, names, r)
    val runId         = RunId.derive(runManifest)
    ledger.start(runManifest, at1)
    assert(
      ledger
        .transition(runId, RunStatus.Started, RunStatus.Running, at2, None)
        .exists(_.isInstanceOf[TransitionOutcome.Transitioned])
    )
    assert(
      ledger
        .transition(runId, RunStatus.Running, RunStatus.Succeeded, at2, Some("ok"))
        .exists(_.isInstanceOf[TransitionOutcome.Transitioned])
    )
    assert(
      ledger
        .transition(runId, RunStatus.Running, RunStatus.Succeeded, at2, Some("ok"))
        .exists(_.isInstanceOf[TransitionOutcome.AlreadyInState])
    )
    // regression attempts
    assert(
      ledger
        .transition(runId, RunStatus.Succeeded, RunStatus.Running, at2, None)
        .left
        .exists(_.isInstanceOf[StorageError.Invalid])
    )
    assert(
      ledger
        .transition(runId, RunStatus.Running, RunStatus.Failed, at2, None)
        .left
        .exists(_.isInstanceOf[StorageError.Conflict])
    )
    val e = ledger.get(runId).toOption.flatten.get
    assertEquals(e.status, RunStatus.Succeeded)
    assertEquals(e.revision, 3L)
  }

  test("RunLedger: a concurrent status change between read and write is detected") {
    val (store, _, r) = env()
    val ledger        = RunLedger(store, names, r)
    val runId         = RunId.derive(runManifest)
    ledger.start(runManifest, at1)
    // another writer fails the run; our stale condition (STARTED, revision 1) no longer holds
    val other = ledger.get(runId).toOption.flatten.get.copy(status = RunStatus.Failed, revision = 2)
    store.put(physical("run-ledger"), RunLedgerEntry.toItem(other), None)
    assert(
      ledger
        .transition(runId, RunStatus.Started, RunStatus.Succeeded, at2, None)
        .left
        .exists(_.isInstanceOf[StorageError.Conflict])
    )
  }

  test(
    "ArtifactRegistry: a replay is a no-op; a conflicting CURRENT is reported, never overwritten"
  ) {
    val (store, _, r) = env()
    val reg           = ArtifactRegistry(store, names, r)
    val e1            = entry(components(component(R1, 2)))
    val rec           = TableLoadRecord("components", e1, "lm:" + "1" * 32, RunA, 1, 0, 0, at1, 0)
    assertEquals(reg.recordLoad(rec, None), Right(PutOnce.Written))
    assertEquals(reg.recordLoad(rec, None), Right(PutOnce.Unchanged))
    val cur = reg.current("components").toOption.flatten.get
    assertEquals(cur.revision, 1L)
    assertEquals(cur.entry, e1)
    val e2   = entry(components(component(R1, 3)))
    val rec2 = rec.copy(entry = e2, loadManifestId = "lm:" + "2" * 32)
    assert(reg.recordLoad(rec2, None).left.exists(_.isInstanceOf[StorageError.Conflict]))
    assertEquals(reg.current("components").toOption.flatten.get.entry, e1)
    assertEquals(reg.recordLoad(rec2, Some(1L)), Right(PutOnce.Written))
    assertEquals(reg.current("components").toOption.flatten.get.revision, 2L)
  }

  test(
    "EntityLinkCache: a replay is a no-op, a different decision is a conflict, expiry allows a rewrite"
  ) {
    val (store, time, r) = env()
    val cache            = EntityLinkCache(store, names, dynamo(), time, r)
    assertEquals(cache.put(Decision), Right(PutOnce.Written))
    assertEquals(cache.put(Decision), Right(PutOnce.Unchanged))
    val changed = Decision.copy(confidence = 0.5)
    assert(cache.put(changed).left.exists(_.isInstanceOf[StorageError.Conflict]))
    assertEquals(cache.resolve(Decision.sourceId, "er-v3", 10), Right(Vector(R1)))
    assertEquals(cache.resolve(Decision.sourceId, "er-v4", 10), Right(Vector.empty))
    time.advance((dynamo().entityLinkCacheTtlSeconds + 1) * 1000)
    assertEquals(cache.lookup(Decision.sourceId, "er-v3", 10), Right(Vector.empty))
    assertEquals(cache.put(changed), Right(PutOnce.Written))
  }

  test("EntityLinkCache: name lookup keys are the DBLP person join key") {
    assertEquals(EntityLinkCache.nameKey("  Ada   Lovelace "), Right("dblp-person:Ada%20Lovelace"))
  }

  test("QuerySession: plan once, answer once; a different answer is a conflict") {
    val (store, time, r) = env()
    val sessions         = QuerySessions(store, names, dynamo(), time, r)
    assertEquals(sessions.recordPlan("s-1", Plan, at1), Right(PutOnce.Written))
    assertEquals(sessions.recordPlan("s-1", Plan, at1), Right(PutOnce.Unchanged))
    assert(
      sessions
        .recordPlan("s-1", Plan.copy(topics = Vector("x")), at1)
        .left
        .exists(_.isInstanceOf[StorageError.Conflict])
    )
    assertEquals(sessions.recordAnswer("s-1", answer("one")), Right(PutOnce.Written))
    assertEquals(sessions.recordAnswer("s-1", answer("one")), Right(PutOnce.Unchanged))
    assert(
      sessions.recordAnswer("s-1", answer("two")).left.exists(_.isInstanceOf[StorageError.Conflict])
    )
    assertEquals(sessions.get("s-1", "q-1"), Right(Some((Plan, Some(answer("one"))))))
    assertEquals(sessions.queryIds("s-1", 10), Right(Vector("q-1")))
    val item = store.items(physical("query-session")).head
    assertEquals(item("expiresAt"), AttrValue.integer(T0 / 1000 + dynamo().querySessionTtlSeconds))
  }

  /** Applies the next `lost` successful puts, then reports a retryable timeout (B03-11). */
  private final class LostResponseStore(under: KeyValueStore) extends KeyValueStore:
    var lost: Int                                                    = 0
    var before: () => Any                                            = () => ()
    def put(table: String, item: Item, condition: Option[Condition]) =
      before()
      before = () => ()
      val r = under.put(table, item, condition)
      if r.isRight && lost > 0 then
        lost -= 1
        Left(StorageError.Timeout(Service.DynamoDb, "response lost after the write applied"))
      else r
    def queryIndex(table: String, q: IndexQuery)           = under.queryIndex(table, q)
    def get(table: String, key: Item, consistent: Boolean) = under.get(table, key, consistent)
    def batchWrite(table: String, items: Vector[Item])     = under.batchWrite(table, items)
    def batchGet(table: String, keys: Vector[Item], p: Vector[String]) =
      under.batchGet(table, keys, p)
    def query(t: String, p: (String, AttrValue), s: Option[Item], l: Int, c: Boolean) =
      under.query(t, p, s, l, c)

  test(
    "RunLedger: a progress write whose response was lost is the caller's own write, not a conflict"
  ) {
    val (under, _, r) = env()
    val store         = LostResponseStore(under)
    val ledger        = RunLedger(store, names, r)
    val runId         = RunId.derive(runManifest)
    ledger.start(runManifest, at1)
    store.lost = 1
    val out = ledger.recordProgress(runId, "{\"n\":1}", at2)
    assertEquals(out.map(e => (e.progress, e.revision)), Right((Some("{\"n\":1}"), 2L)))
    // a concurrent writer's change between read and write is still a conflict, and is kept
    val read  = ledger.get(runId).toOption.flatten.get
    val rival = read.copy(progress = Some("{\"n\":9}"), revision = read.revision + 1)
    store.before = () => under.put(physical("run-ledger"), RunLedgerEntry.toItem(rival), None)
    assert(
      ledger
        .recordProgress(runId, "{\"n\":2}", at2)
        .left
        .exists(_.isInstanceOf[StorageError.Conflict])
    )
    assertEquals(ledger.get(runId).map(_.flatMap(_.progress)), Right(Some("{\"n\":9}")))
  }

  test("QuerySession: a stored item without planHash gives an Invalid error, not an exception") {
    val (store, time, r) = env()
    val sessions         = QuerySessions(store, names, dynamo(), time, r)
    assertEquals(sessions.recordPlan("s-1", Plan, at1), Right(PutOnce.Written))
    val stored = store.items(physical("query-session")).head
    store.put(physical("query-session"), stored - "planHash", None)
    val out = scala.util.Try(sessions.recordAnswer("s-1", answer("one")))
    assert(out.isSuccess, s"recordAnswer threw ${out.failed.toOption}")
    assert(out.get.left.exists(_.isInstanceOf[StorageError.Invalid]), out.get.toString)
    assert(!store.items(physical("query-session")).head.contains("answerHash"))
  }

  test("EvidenceBundle: written once, read back exactly, oversized bundles refused") {
    val (store, _, r) = env()
    val bundles       = EvidenceBundles(store, names, dynamo(), r)
    assertEquals(bundles.put(Bundle), Right(PutOnce.Written))
    assertEquals(bundles.put(Bundle), Right(PutOnce.Unchanged))
    assertEquals(bundles.get("q-1", Bundle.bundleId), Right(Some(Bundle)))
    assertEquals(bundles.forQuery("q-1", 5), Right(Vector(Bundle)))
    val small = EvidenceBundles(store, names, dynamo(maxItemBytes = 200), r)
    assert(small.put(Bundle).left.exists(_.isInstanceOf[StorageError.ItemTooLarge]))
    assert(!store.items(physical("evidence-bundle")).head.contains("expiresAt"))
  }
