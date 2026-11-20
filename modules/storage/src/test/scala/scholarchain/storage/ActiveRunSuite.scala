package scholarchain.storage

import scholarchain.core.*
import scholarchain.storage.fake.InMemoryKeyValueStore
import Fixtures.*

/** The active-run pointer: forward-only advance, replay, conflicts, and the explicit rollback. */
class ActiveRunSuite extends munit.FunSuite:
  private val RunC   = "run-" + "c" * 32
  private val target = RunTarget.DynamoDb
  private val e      = entry(components(component(R1, 2, "c/1")))

  /** A store that runs `race` once, just before the first write of an item with `entryKey`. */
  private final class RacingStore(inner: InMemoryKeyValueStore, entryKey: String = "ACTIVE")
      extends KeyValueStore:
    var race: Option[() => Unit]                                     = None
    def put(table: String, item: Item, condition: Option[Condition]) =
      if item.get("entryKey").contains(AttrValue.S(entryKey)) then
        val r = race
        race = None
        r.foreach(_())
      inner.put(table, item, condition)
    def get(table: String, key: Item, consistent: Boolean) = inner.get(table, key, consistent)
    def batchWrite(table: String, items: Vector[Item])     = inner.batchWrite(table, items)
    def batchGet(table: String, keys: Vector[Item], projection: Vector[String]) =
      inner.batchGet(table, keys, projection)
    def query(
        table: String,
        partition: (String, AttrValue),
        start: Option[Item],
        limit: Int,
        consistent: Boolean
    ) = inner.query(table, partition, start, limit, consistent)
    def queryIndex(table: String, q: IndexQuery) = inner.queryIndex(table, q)

  private final class Env:
    val time     = FakeTime(0)
    val inner    = InMemoryKeyValueStore(runtimeSchemas)
    val store    = RacingStore(inner)
    val registry = ArtifactRegistry(inner, names, retrier(time))
    val p        = pointers(store, time)
    val other    = pointers(inner, time) // a second writer on the same table

    /**
     * Record a completed load of the components table by `run` as its CURRENT, and (as a loader
     * does, Phase 11) the target's load state COMPLETE for that run.
     */
    def complete(run: String, lm: String, rejects: Long = 0L): Unit =
      val prev = registry.current("components").toOption.flatten
      val rec  =
        TableLoadRecord("components", e, lm, run, 1L, 0L, rejects, "2026-11-18T00:00:00Z", 0L)
      assert(registry.recordLoad(rec, prev.map(_.revision)).isRight)
      putState(inner, p, completeState(target, run, lm))

    def candidate(run: String, lm: String): RunCandidate =
      RunCandidate(run, lm, Vector(LoadCompletion.of(registry.namespace, "components", e)))

    def activeRun: Option[String] = p.active(target).toOption.flatten.map(_.runId)

  private def notMoved(o: Either[StorageError, PointerOutcome], hint: String): Unit =
    o match
      case Right(PointerOutcome.NotMoved(why)) => assert(why.contains(hint), why)
      case other                               => fail(s"expected NotMoved($hint), was $other")

  test("no pointer: the scope fails closed with a typed error") {
    val env = Env()
    assertEquals(env.p.scope(target), Left(StorageError.NoActiveRun("dynamodb")))
    assertEquals(env.p.active(target), Right(None))
    assertEquals(
      env.p.rollback(target, RunA, "alice", "why"),
      Left(StorageError.NoActiveRun("dynamodb"))
    )
  }

  test("advance needs a verified load of every entry; a replay is a no-op") {
    val env = Env()
    notMoved(env.p.advance(target, env.candidate(RunA, "lm:a")), "has no completed load")
    env.complete(RunB, "lm:b")
    notMoved(env.p.advance(target, env.candidate(RunA, "lm:a")), s"records run $RunB")
    env.complete(RunA, "lm:a", rejects = 1L)
    notMoved(env.p.advance(target, env.candidate(RunA, "lm:a")), "rejects")
    env.complete(RunA, "lm:a")
    val moved = env.p.advance(target, env.candidate(RunA, "lm:a"))
    moved match
      case Right(PointerOutcome.Advanced(a)) =>
        assertEquals(
          (a.runId, a.loadManifestId, a.revision, a.move),
          (RunA, "lm:a", 1L, PointerMove.Advance)
        )
        assertEquals(a.logicalHash, env.candidate(RunA, "lm:a").logicalHash)
      case other => fail(other.toString)
    assert(
      env.p
        .advance(target, env.candidate(RunA, "lm:a"))
        .exists(_.isInstanceOf[PointerOutcome.Unchanged])
    )
    assertEquals(env.p.history(target, 10).map(_.map(_.runId)), Right(Vector(RunA)))
    assertEquals(env.p.scope(target).map(_.runId), Right(RunA))
    // the same run from another manifest with other content is a conflict, never an overwrite
    assert(
      env.p
        .advance(target, env.candidate(RunA, "lm:a2"))
        .left
        .exists(_.isInstanceOf[StorageError.Conflict])
    )
  }

  test(
    "two writers: a lost race to the same move is a replay; a concurrent move elsewhere is a conflict"
  ) {
    val env = Env()
    env.complete(RunA, "lm:a")
    // the other writer makes the same move between our read and our compare-and-set
    env.store.race = Some { () =>
      val o = env.other.advance(target, env.candidate(RunA, "lm:a"))
      assert(o.exists(_.isInstanceOf[PointerOutcome.Advanced]), o.toString)
    }
    val lost = env.p.advance(target, env.candidate(RunA, "lm:a"))
    assert(lost.exists(_.isInstanceOf[PointerOutcome.Unchanged]), lost.toString)
    // we move to run B; between our read and our write the other writer moves to run C
    env.complete(RunB, "lm:b")
    env.store.race = Some { () =>
      env.complete(RunC, "lm:c")
      val o = env.other.advance(target, env.candidate(RunC, "lm:c"))
      assert(o.exists(_.isInstanceOf[PointerOutcome.Advanced]), o.toString)
    }
    val conflict = env.p.advance(target, env.candidate(RunB, "lm:b"))
    assert(conflict.left.exists(_.isInstanceOf[StorageError.Conflict]), conflict.toString)
    assertEquals(env.activeRun, Some(RunC)) // the other writer's move stands
    assertEquals(env.p.history(target, 10).map(_.map(_.runId)), Right(Vector(RunA, RunC)))
  }

  test("moving back is only an explicit rollback, which records who and why") {
    val env = Env()
    env.complete(RunA, "lm:a")
    assert(env.p.advance(target, env.candidate(RunA, "lm:a")).isRight)
    env.complete(RunB, "lm:b")
    assert(
      env.p
        .advance(target, env.candidate(RunB, "lm:b"))
        .exists(_.isInstanceOf[PointerOutcome.Advanced])
    )
    // run A's rows now carry run B's stamp: a rollback before reloading A is refused
    notMoved(env.p.rollback(target, RunA, "alice", "run B is wrong"), "reload run")
    // reload run A: the loader's advance refuses to move back
    env.complete(RunA, "lm:a")
    notMoved(env.p.advance(target, env.candidate(RunA, "lm:a")), "explicit rollback")
    assertEquals(env.activeRun, Some(RunB))
    // the rollback needs an actor and a reason, and an earlier active run
    assert(
      env.p.rollback(target, RunA, " ", "why").left.exists(_.isInstanceOf[StorageError.Invalid])
    )
    assert(
      env.p.rollback(target, RunA, "alice", "").left.exists(_.isInstanceOf[StorageError.Invalid])
    )
    assert(
      env.p.rollback(target, RunC, "alice", "why").left.exists(_.isInstanceOf[StorageError.Invalid])
    )
    env.p.rollback(target, RunA, "alice", "run B is wrong") match
      case Right(PointerOutcome.Advanced(a)) =>
        assertEquals(
          (a.runId, a.move, a.actor, a.reason, a.revision),
          (RunA, PointerMove.Rollback, Some("alice"), Some("run B is wrong"), 3L)
        )
      case other => fail(other.toString)
    assertEquals(
      env.p.history(target, 10).map(_.map(h => (h.runId, h.move))),
      Right(
        Vector(
          RunA -> PointerMove.Advance,
          RunB -> PointerMove.Advance,
          RunA -> PointerMove.Rollback
        )
      )
    )
    // a repeated rollback is a no-op
    assert(
      env.p
        .rollback(target, RunA, "alice", "again")
        .exists(_.isInstanceOf[PointerOutcome.Unchanged])
    )
  }

  test("ruling 3: the pointer moves only to a run whose load state is COMPLETE for it") {
    val env = Env()
    env.complete(RunA, "lm:a")
    // the registry verifies run A, but the load state says another load is in flight
    putState(
      env.inner,
      env.p,
      completeState(target, RunB, "lm:b").copy(status = LoadRunStatus.Loading)
    )
    notMoved(
      env.p.advance(target, env.candidate(RunA, "lm:a")),
      "load state of dynamodb is LOADING"
    )
    putState(
      env.inner,
      env.p,
      completeState(target, RunA, "lm:a").copy(status = LoadRunStatus.Incomplete)
    )
    notMoved(env.p.advance(target, env.candidate(RunA, "lm:a")), "INCOMPLETE")
    assertEquals(env.activeRun, None)
    putState(env.inner, env.p, completeState(target, RunA, "lm:a"))
    assert(
      env.p
        .advance(target, env.candidate(RunA, "lm:a"))
        .exists(_.isInstanceOf[PointerOutcome.Advanced])
    )
    // a rollback target must be COMPLETE again too
    env.complete(RunB, "lm:b")
    assert(
      env.p
        .advance(target, env.candidate(RunB, "lm:b"))
        .exists(_.isInstanceOf[PointerOutcome.Advanced])
    )
    val prev = env.registry.current("components").toOption.flatten
    val recA =
      TableLoadRecord("components", e, "lm:a", RunA, 1L, 0L, 0L, "2026-11-18T00:00:00Z", 0L)
    assert(env.registry.recordLoad(recA, prev.map(_.revision)).isRight) // A reloaded, state not
    notMoved(env.p.rollback(target, RunA, "alice", "why"), "not COMPLETE for run")
    assertEquals(env.activeRun, Some(RunB))
  }

  test("ruling 4: the scope serves the pointer's run only while its load state is COMPLETE") {
    val env = Env()
    env.complete(RunA, "lm:a")
    assert(env.p.advance(target, env.candidate(RunA, "lm:a")).isRight)
    assertEquals(env.p.scope(target).map(_.runId), Right(RunA))
    val served = env.p.served(target).toOption.get
    assertEquals((served.runId, served.pointerRevision, served.stateRevision), (RunA, 1L, 1L))
    // run B starts loading: run A's rows may be rewritten, so reads fail closed
    assert(env.p.states.begin(target, RunB, "lm:b", 1L).isRight)
    val loading =
      StorageError.RunNotComplete("dynamodb", Some(RunA), Some(RunB), Some("LOADING"))
    assertEquals(env.p.scope(target), Left(loading))
    assertEquals(loading.failClosedCode, Some(StorageError.RunNotCompleteCode))
    // run B fails part-way: still closed
    assert(env.p.states.finish(target, RunB, "lm:b", 1L, 0L, Some("throttled")).isRight)
    assertEquals(
      env.p.scope(target),
      Left(StorageError.RunNotComplete("dynamodb", Some(RunA), Some(RunB), Some("INCOMPLETE")))
    )
    // a pointer with no recorded load state is never served
    val other = RunTarget.Neptune
    assert(
      env.inner
        .put(
          physical("artifact-registry"),
          env.p
            .toItem(env.p.active(target).toOption.flatten.get.copy(target = other), env.p.Active),
          None
        )
        .isRight
    )
    assertEquals(
      env.p.scope(other),
      Left(StorageError.RunNotComplete("neptune", Some(RunA), None, None))
    )
  }

  test("load states: COMPLETE exactly at the expected count; replays write nothing; CAS") {
    val env = Env()
    val s   = env.p.states
    assertEquals(s.get(target), Right(None))
    val a = s.begin(target, RunA, "lm:a", 3L).toOption.get
    assertEquals((a.status, a.revision, a.loadedCount), (LoadRunStatus.Loading, 1L, 0L))
    assertEquals(s.begin(target, RunA, "lm:a", 3L).map(_.revision), Right(1L)) // replay
    val short = s.finish(target, RunA, "lm:a", 3L, 2L, None).toOption.get
    assertEquals(short.status, LoadRunStatus.Incomplete)
    assertEquals(short.detail, Some("loaded 2 of the expected 3"))
    val done = s.finish(target, RunA, "lm:a", 3L, 3L, None).toOption.get
    assertEquals((done.status, done.revision), (LoadRunStatus.Complete, 3L))
    assertEquals(
      s.finish(target, RunA, "lm:a", 3L, 3L, Some("x")).map(_.status),
      Right(LoadRunStatus.Incomplete)
    )
    // another loader writes between our read and our write: a conflict, never an overwrite
    val racing = RacingStore(env.inner, "STATE")
    val states = LoadStates(racing, names, retrier(env.time), env.time)
    racing.race = Some(() => assert(s.begin(target, RunC, "lm:c", 1L).isRight))
    val lost = states.begin(target, RunB, "lm:b", 1L)
    assert(lost.left.exists(_.isInstanceOf[StorageError.Conflict]), lost.toString)
    assertEquals(s.get(target).map(_.map(_.runId)), Right(Some(RunC)))
    assert(s.begin(target, RunA, "lm:a", -1L).left.exists(_.isInstanceOf[StorageError.Invalid]))
  }

  test("readiness: per-store served runs and the agreed run (work order 27)") {
    val env                                    = Env()
    val p                                      = env.p
    def point(t: RunTarget, run: String): Unit =
      val a =
        ActiveRun(t, run, "lm", "h", 1L, PointerMove.Advance, "2026-11-18T00:00:00Z", None, None)
      assert(env.inner.put(physical("artifact-registry"), p.toItem(a, p.Active), None).isRight)
      putState(env.inner, p, completeState(t, run, "lm"))
    val ix = Vector("researcher-profile-v1")
    // nothing loaded: every store reports a typed error, and nothing agrees
    val none = p.activeRunIds(ix).toOption.get
    assertEquals(none.graph, Left(StorageError.NoActiveRun("neptune")))
    assertEquals(none.vectorManifest, Left(StorageError.NoActiveRun("s3-vectors")))
    assertEquals(p.agreedRun(ix), Left(StorageError.NoActiveRun("neptune")))
    point(RunTarget.Neptune, RunA)
    point(RunTarget.DynamoDb, RunA)
    point(RunTarget.vectorIndex(ix.head), RunA)
    putState(env.inner, p, completeState(RunTarget.VectorManifest, RunA, "lm"))
    val ids = p.activeRunIds(ix).toOption.get
    assertEquals(
      ids.all.map((t, r) => t -> r.toOption),
      Vector(
        "neptune"                          -> Some(RunA),
        "dynamodb"                         -> Some(RunA),
        "s3-vectors"                       -> Some(RunA),
        "s3-vectors/researcher-profile-v1" -> Some(RunA)
      )
    )
    assertEquals(p.agreedRun(ix), Right(RunA))
    // the graph serves run B: the stores disagree
    point(RunTarget.Neptune, RunB)
    val mismatch = p.agreedRun(ix)
    assert(mismatch.left.exists(_.isInstanceOf[StorageError.RunMismatch]), mismatch.toString)
    assertEquals(mismatch.left.toOption.flatMap(_.failClosedCode), Some("RUN_MISMATCH"))
    assert(mismatch.left.exists(_.message.contains(s"neptune serves $RunB")), mismatch.toString)
    // DynamoDB loading another run: not complete
    point(RunTarget.Neptune, RunA)
    assert(p.states.begin(RunTarget.DynamoDb, RunB, "lm:b", 1L).isRight)
    assertEquals(
      p.agreedRun(ix),
      Left(StorageError.RunNotComplete("dynamodb", Some(RunA), Some(RunB), Some("LOADING")))
    )
  }

  test("pointers of different targets are independent") {
    val env = Env()
    env.complete(RunA, "lm:a")
    assert(env.p.advance(target, env.candidate(RunA, "lm:a")).isRight)
    assertEquals(env.p.active(RunTarget.Neptune), Right(None))
    assertEquals(
      env.p.scope(RunTarget.vectorIndex("researcher-profile-v1")),
      Left(StorageError.NoActiveRun("s3-vectors/researcher-profile-v1"))
    )
    // a scope of one target cannot scope another target's read
    val s = env.p.scope(target).toOption.get
    assert(s.runFor(RunTarget.Neptune).isLeft)
  }
