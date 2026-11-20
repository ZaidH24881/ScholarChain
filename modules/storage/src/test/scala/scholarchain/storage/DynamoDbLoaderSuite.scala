package scholarchain.storage

import scholarchain.core.*
import scholarchain.storage.fake.{InMemoryExportFiles, InMemoryKeyValueStore}
import Fixtures.*

class DynamoDbLoaderSuite extends munit.FunSuite:

  private final case class Env(
      store: InMemoryKeyValueStore,
      time: FakeTime,
      settings: DynamoDbSettings
  ):
    val r        = retrier(time)
    val registry = ArtifactRegistry(store, names, r)
    val pointers = Fixtures.pointers(store, time)
    val loader   = DynamoDbManifestLoader(store, registry, pointers, names, settings, r, time)
    def load(m: LoadManifest, files: Map[String, String]): ManifestLoadResult =
      loader.load(m, InMemoryExportFiles(files)).fold(e => fail(e.message), identity)

  private def env(settings: DynamoDbSettings, ts: Table*) = Env(store(ts*), FakeTime(0), settings)

  private val comps =
    components(component(R1, 2, "c/1"), component(R2, 1, "c/2"), component(R3, 1, "c/3"))
  private val mems = memberships(membership(R1), membership(R2))

  private def only(r: ManifestLoadResult, name: String) = r.tables.find(_.tableName == name).get

  test("loading the same manifest twice writes nothing the second time") {
    val e  = env(dynamo(), comps, mems)
    val m  = manifest(Vector(entry(comps), entry(mems)))
    val f  = comps.files ++ mems.files
    val r1 = e.load(m, f)
    assert(r1.succeeded, r1.toString)
    assertEquals(r1.tables.map(_.itemsWritten), Vector(3L, 2L))
    assert(r1.pointer.isInstanceOf[PointerOutcome.Advanced], r1.pointer.toString)
    val writes = e.store.batchWriteSizes
    val r2     = e.load(m, f)
    assert(r2.tables.forall(_.outcome.isInstanceOf[TableOutcome.Skipped]), r2.toString)
    assertEquals(e.store.batchWriteSizes, writes)
    // the replay leaves the pointer where it is
    assert(r2.pointer.isInstanceOf[PointerOutcome.Unchanged], r2.pointer.toString)
    val stored = e.store
      .items(physical("components"))
      .map(i => AnalyticsCodecs.forFamily("component").get.decodeItem(i))
    assertEquals(stored.flatMap(_.toOption).toSet[Any], comps.records.toSet[Any])
  }

  test(
    "a new run writes its changed items first, then re-stamps the unchanged ones; the same run skips"
  ) {
    val e = env(dynamo(), comps, mems)
    e.load(manifest(Vector(entry(comps), entry(mems))), comps.files ++ mems.files)
    val comps2 =
      components(component(R1, 2, "c/1"), component(R2, 5, "c/2"), component(R3, 1, "c/3"))
    val rm2    = runManifest.copy(nonce = "nonce-2")
    val run2   = RunId.derive(rm2)
    val before = e.store.batchWriteSizes.size
    val m2     = manifest(Vector(entry(comps2), entry(mems)), rm2)
    val r      = e.load(m2, comps2.files ++ mems.files)
    val c      = only(r, comps.name)
    assertEquals(c.outcome, TableOutcome.Loaded)
    // one changed item, then two re-stamped items (same content, new run stamp)
    assertEquals((c.itemsWritten, c.itemsUnchanged, c.itemsRestamped), (3L, 0L, 2L))
    // an unchanged table of a new run is re-stamped, not skipped
    val mm = only(r, mems.name)
    assertEquals((mm.outcome, mm.itemsRestamped), (TableOutcome.Loaded, 2L))
    assertEquals(e.store.batchWriteSizes.drop(before), Vector(1, 2, 2))
    assert(
      e.store
        .items(physical("components"))
        .forall(_.get(ItemAttributes.LoadRunId).contains(AttrValue.S(run2)))
    )
    assertEquals(e.registry.current("components").toOption.flatten.map(_.revision), Some(2L))
    // the same run again: skipped, nothing written
    val writes = e.store.batchWriteSizes
    assert(
      e.load(m2, comps2.files ++ mems.files)
        .tables
        .forall(_.outcome.isInstanceOf[TableOutcome.Skipped])
    )
    assertEquals(e.store.batchWriteSizes, writes)
  }

  test("malformed line, unknown key, missing field, blank key, and oversized item become rejects") {
    val good  = Json.encode(component(R1, 2, "c/1"))
    val big   = Json.encode(component(R2, 1, "c/" + "x" * 3000))
    val lines = Vector(
      good,
      "{not json",
      good.dropRight(1) + ",\"extra\":1}",
      good.replace(",\"componentSize\":2", ""),
      good.replace("\"componentId\":\"component:openalex:A1\"", "\"componentId\":\" \""),
      big
    )
    val t = comps.copy(lines = lines, records = Vector(component(R1, 2, "c/1")))
    val e = env(dynamo(maxItemBytes = 2000), t)
    val r = only(e.load(manifest(Vector(entry(t))), t.files), t.name)
    assertEquals(r.outcome, TableOutcome.Partial(5), r.toString)
    // a load with rejects writes nothing (Phase 8: it can never become the active run)
    assertEquals(r.itemsWritten, 0L)
    assertEquals(
      r.rejects.map(j => (j.line, j.reason)),
      Vector(
        2L -> RejectReason.DecodeFailed,
        3L -> RejectReason.DecodeFailed,
        4L -> RejectReason.DecodeFailed,
        5L -> RejectReason.BlankKey,
        6L -> RejectReason.ItemTooLarge
      )
    )
    assert(r.rejects.forall(_.file.endsWith("part-00000-c000.json")))
    assert(
      r.rejects(1)
        .detail
        .toLowerCase
        .contains("extra") || r.rejects(1).detail.toLowerCase.contains("unknown"),
      r.rejects(1).detail
    )
    assertEquals(e.store.items(physical("components")).size, 0)
    // a load with rejects is reported partial and never recorded as CURRENT (repair 01, M1)
    assertEquals(e.registry.current("components"), Right(None))
  }

  test("a truncated part file plus one malformed line within max-rejects fails before any write") {
    // the manifest says 10 rows; the file holds 3 lines, one of them malformed
    val t = comps.copy(lines = Vector(comps.lines(0), "{not json", comps.lines(1)))
    val e = env(dynamo(), t)
    val r = only(e.load(manifest(Vector(entry(t, rowCountOverride = Some(10)))), t.files), t.name)
    assert(
      r.outcome.match {
        case TableOutcome.Failed(m) => m.contains("rowCount 10"); case _ => false
      },
      r.toString
    )
    assertEquals(e.store.batchWriteSizes, Vector.empty)
    assertEquals(e.registry.current("components"), Right(None))
  }

  test("a load with rejects is not skipped on reload: the same manifest attempts the table again") {
    val t  = comps.copy(lines = comps.lines :+ "{not json")
    val e  = env(dynamo(), t)
    val m  = manifest(Vector(entry(t)))
    val r1 = e.load(m, t.files)
    assertEquals(only(r1, t.name).outcome, TableOutcome.Partial(1), r1.toString)
    assertEquals(only(r1, t.name).itemsWritten, 0L)
    assert(r1.pointer.isInstanceOf[PointerOutcome.NotMoved], r1.pointer.toString)
    val r2 = only(e.load(m, t.files), t.name)
    assertEquals(r2.outcome, TableOutcome.Partial(1), r2.toString)
    assertEquals((r2.linesRead, r2.itemsWritten, r2.itemsUnchanged), (4L, 0L, 0L))
    // a repaired export of the same table then loads, is recorded, and is skipped afterwards
    val fixed = manifest(Vector(entry(comps)), runManifest.copy(nonce = "nonce-2"))
    assertEquals(only(e.load(fixed, comps.files), comps.name).outcome, TableOutcome.Loaded)
    assert(only(e.load(fixed, comps.files), comps.name).outcome.isInstanceOf[TableOutcome.Skipped])
  }

  test("the reject bound fails the table and records nothing in the registry") {
    val t = comps.copy(lines = Vector("x", "y", "z") ++ comps.lines)
    val e = env(dynamo(maxRejects = 2), t)
    val r = only(e.load(manifest(Vector(entry(t))), t.files), t.name)
    assert(r.outcome.isInstanceOf[TableOutcome.Failed], r.toString)
    assertEquals(r.rejects.size, 3)
    assertEquals(e.store.items(physical("components")), Vector.empty)
    assertEquals(e.registry.current("components"), Right(None))
  }

  test("duplicate keys and a record outside its partition window are rejects") {
    val other = component(R1, 2, "c/1").copy(window = YearWindow(2000, 2001))
    val t     = comps.copy(lines = comps.lines ++ Vector(comps.lines.head, Json.encode(other)))
    val e     = env(dynamo(), t)
    val r     = only(e.load(manifest(Vector(entry(t))), t.files), t.name)
    assertEquals(
      r.rejects.map(_.reason),
      Vector(RejectReason.DuplicateKey, RejectReason.PartitionMismatch)
    )
  }

  test(
    "without rejects, a line count or logical hash that differs from the manifest fails before any write"
  ) {
    val e = env(dynamo(), comps)
    val r = only(
      e.load(manifest(Vector(entry(comps, rowCountOverride = Some(4)))), comps.files),
      comps.name
    )
    assert(r.outcome.isInstanceOf[TableOutcome.Failed])
    val wrongHash =
      entry(comps).copy(logicalContentHash = LogicalTableHash.compute(Vector(component(R1, 9))))
    val r2 = only(e.load(manifest(Vector(wrongHash)), comps.files), comps.name)
    assert(
      r2.outcome.match {
        case TableOutcome.Failed(m) => m.contains("logical hash"); case _ => false
      },
      r2.toString
    )
    assertEquals(e.store.batchWriteSizes, Vector.empty)
  }

  test("26 items are written in two batches of 25 and 1") {
    val recs = (1 to 26).map(i => component(s"openalex:A$i", 1, s"c/$i"))
    val t    = components(recs*)
    val e    = env(dynamo(), t)
    val r    = only(e.load(manifest(Vector(entry(t))), t.files), t.name)
    assertEquals(r.itemsWritten, 26L)
    assertEquals(e.store.batchWriteSizes, Vector(25, 1))
    assertEquals(r.writeBatches, 2)
  }

  test("unprocessed items are retried until done") {
    val e = env(dynamo(), comps)
    e.store.leaveUnprocessed(2, 1)
    val r = only(e.load(manifest(Vector(entry(comps))), comps.files), comps.name)
    assertEquals(r.outcome, TableOutcome.Loaded)
    assertEquals(e.store.batchWriteSizes, Vector(3, 2, 1))
    assertEquals(e.store.items(physical("components")).size, 3)
    assertEquals(e.time.sleeps.size, 2)
  }

  test(
    "unprocessed items beyond the attempt bound fail the table; a rerun resumes with the missing items"
  ) {
    val e = env(dynamo(), comps)
    e.store.leaveUnprocessed(1, 1, 1, 1)
    val r = only(e.load(manifest(Vector(entry(comps))), comps.files), comps.name)
    assert(
      r.outcome.match {
        case TableOutcome.Failed(m) => m.contains("max attempts"); case _ => false
      },
      r.toString
    )
    assertEquals(e.store.items(physical("components")).size, 2)
    assertEquals(e.registry.current("components"), Right(None))
    val again = only(e.load(manifest(Vector(entry(comps))), comps.files), comps.name)
    assertEquals((again.itemsWritten, again.itemsUnchanged), (1L, 2L))
  }

  test("throttling followed by success; a non-retryable error stops at once") {
    val e = env(dynamo(), comps)
    e.store.faults
      .inject("batchWrite", StorageError.Throttled(Service.DynamoDb, "ThrottlingException", "slow"))
    assertEquals(
      only(e.load(manifest(Vector(entry(comps))), comps.files), comps.name).outcome,
      TableOutcome.Loaded
    )
    assertEquals(e.time.sleeps.size, 1)

    val e2 = env(dynamo(), comps)
    e2.store.faults
      .inject("batchWrite", StorageError.AccessDenied(Service.DynamoDb, "AccessDenied", "no"))
    val r = only(e2.load(manifest(Vector(entry(comps))), comps.files), comps.name)
    assert(r.outcome.isInstanceOf[TableOutcome.Failed])
    assertEquals(e2.store.batchWriteSizes, Vector.empty)
    assert(e2.time.sleeps.isEmpty)
  }

  test("unprocessed batch-get keys are retried") {
    val e = env(dynamo(), comps)
    e.store.leaveUnprocessedKeys(2)
    assertEquals(
      only(e.load(manifest(Vector(entry(comps))), comps.files), comps.name).itemsWritten,
      3L
    )
  }

  test("a non-DYNAMODB or invalid manifest is refused before any table") {
    val e = env(dynamo(), comps)
    val m = manifest(Vector(entry(comps)))
    assert(e.loader.load(m.copy(manifestId = "lm:bad"), InMemoryExportFiles(comps.files)).isLeft)
  }

  // ---- run-scoped reads (Phase 8) ------------------------------------------------------------

  private def compKey(anchor: String): Item =
    Map(
      "componentId" -> AttrValue.S(ComponentId.prefix + anchor),
      "windowKey"   -> AttrValue.S(WindowNm)
    )
  private def compPartition(anchor: String) =
    "componentId" -> AttrValue.S(ComponentId.prefix + anchor)
  private def memPartition(r: String) = "researcherId" -> AttrValue.S(r)
  private val rm2                     = runManifest.copy(nonce = "nonce-2")
  private val Run1                    = RunId.derive(runManifest)
  private val Run2                    = RunId.derive(rm2)
  // run 2: R1 unchanged, R2 changed, R3 gone; membership of R2 gone
  private val comps2 = components(component(R1, 2, "c/1"), component(R2, 5, "c/2"))
  private val mems2  = memberships(membership(R1))

  private def reader(e: Env, pages: Int = 5) =
    AnalyticsReader(e.store, names, e.pointers, e.r, maxQueryPages = pages)
  private def ok[A](x: Either[StorageError, A]): A = x.fold(err => fail(err.message), identity)

  test("no pointer: every analytics read fails closed") {
    val e = env(dynamo(), comps, mems)
    // a load with rejects writes nothing and sets no pointer
    val t = comps.copy(lines = comps.lines :+ "{not json")
    e.load(manifest(Vector(entry(t))), t.files)
    val none = Left(StorageError.NoActiveRun("dynamodb"))
    assertEquals(reader(e).get(AnalyticsCodecs.component, "components", compKey(R1)), none)
    assertEquals(
      reader(e)
        .query(AnalyticsCodecs.communityMembership, "community-membership", memPartition(R1), 5),
      none
    )
  }

  test("two runs: after the pointer moves, analytics reads return only run 2's items") {
    val e  = env(dynamo(), comps, mems)
    val r1 = e.load(manifest(Vector(entry(comps), entry(mems))), comps.files ++ mems.files)
    assert(r1.pointer.isInstanceOf[PointerOutcome.Advanced], r1.toString)
    assertEquals(
      ok(reader(e).get(AnalyticsCodecs.component, "components", compKey(R3))).map(_.componentSize),
      Some(1L)
    )

    val r2 = e.load(manifest(Vector(entry(comps2), entry(mems2)), rm2), comps2.files ++ mems2.files)
    assert(r2.pointer.isInstanceOf[PointerOutcome.Advanced], r2.toString)
    assertEquals(e.pointers.active(RunTarget.DynamoDb).map(_.map(_.runId)), Right(Some(Run2)))
    // R3's component and R2's membership are still stored (nothing is deleted) ...
    assertEquals(e.store.items(physical("components")).size, 3)
    assertEquals(e.store.items(physical("community-membership")).size, 2)
    // ... but never returned
    assertEquals(ok(reader(e).get(AnalyticsCodecs.component, "components", compKey(R3))), None)
    assertEquals(
      ok(reader(e).query(AnalyticsCodecs.component, "components", compPartition(R3), 5)),
      Vector.empty
    )
    assertEquals(
      ok(
        reader(e)
          .query(AnalyticsCodecs.communityMembership, "community-membership", memPartition(R2), 5)
      ),
      Vector.empty
    )
    // the unchanged key is returned under run 2, the changed key with run 2's content
    assertEquals(
      ok(reader(e).get(AnalyticsCodecs.component, "components", compKey(R1))),
      Some(component(R1, 2, "c/1"))
    )
    assertEquals(
      ok(reader(e).get(AnalyticsCodecs.component, "components", compKey(R2))).map(_.componentSize),
      Some(5L)
    )
    assertEquals(
      ok(
        reader(e)
          .query(AnalyticsCodecs.communityMembership, "community-membership", memPartition(R1), 5)
      ),
      Vector(membership(R1))
    )
  }

  test(
    "a run with rejects, or one that fails, does not move the pointer; reads keep returning the previous run"
  ) {
    val e = env(dynamo(), comps, mems)
    e.load(manifest(Vector(entry(comps), entry(mems))), comps.files ++ mems.files)
    val bad = comps2.copy(lines = comps2.lines :+ "{not json")
    val r2  = e.load(manifest(Vector(entry(bad), entry(mems2)), rm2), bad.files ++ mems2.files)
    assertEquals(only(r2, comps.name).outcome, TableOutcome.Partial(1))
    assert(r2.pointer.isInstanceOf[PointerOutcome.NotMoved], r2.pointer.toString)
    assertEquals(e.pointers.active(RunTarget.DynamoDb).map(_.map(_.runId)), Right(Some(Run1)))
    // the rejected table wrote nothing, so run 1 is fully readable there
    assertEquals(
      ok(reader(e).get(AnalyticsCodecs.component, "components", compKey(R2))).map(_.componentSize),
      Some(1L)
    )
    assertEquals(
      ok(reader(e).get(AnalyticsCodecs.component, "components", compKey(R3))).map(_.componentSize),
      Some(1L)
    )
    // a failed load (a throttled table beyond the retry bound) does not move it either
    e.store.leaveUnprocessed(1, 1, 1, 1)
    val r3 = e.load(manifest(Vector(entry(comps2)), rm2), comps2.files)
    assert(only(r3, comps.name).outcome.isInstanceOf[TableOutcome.Failed], r3.toString)
    assertEquals(e.pointers.active(RunTarget.DynamoDb).map(_.map(_.runId)), Right(Some(Run1)))
  }

  /**
   * A store whose `BatchWriteItem` on `failTable` is refused (a non-retryable error), after running
   * `during` once: a load that fails part-way, with a hook to read while it is in flight.
   */
  private final class FailingWrites(inner: InMemoryKeyValueStore, failTable: String)
      extends KeyValueStore:
    var during: Option[() => Unit]                                   = None
    def put(table: String, item: Item, condition: Option[Condition]) =
      inner.put(table, item, condition)
    def get(table: String, key: Item, consistent: Boolean) = inner.get(table, key, consistent)
    def batchWrite(table: String, items: Vector[Item])     =
      if table == failTable then
        val d = during
        during = None
        d.foreach(_())
        Left(StorageError.AccessDenied(Service.DynamoDb, "AccessDenied", "simulated"))
      else inner.batchWrite(table, items)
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

  test(
    "ruling 4: an R2 load failing part-way while R1 is active makes reads fail closed, never short"
  ) {
    val e  = env(dynamo(), comps, mems)
    val r1 = e.load(manifest(Vector(entry(comps), entry(mems))), comps.files ++ mems.files)
    assertEquals(
      r1.loadState.map(s => (s.runId, s.status, s.expectedCount, s.loadedCount)),
      Some((Run1, LoadRunStatus.Complete, 5L, 5L))
    )
    assertEquals(
      ok(reader(e).get(AnalyticsCodecs.component, "components", compKey(R2))).map(_.componentSize),
      Some(1L)
    )
    // run 2 rewrites the components table, then its membership write is refused
    val failing  = FailingWrites(e.store, physical("community-membership"))
    val inFlight =
      scala.collection.mutable.ArrayBuffer.empty[Either[StorageError, Option[ComponentRecord]]]
    failing.during =
      Some(() => inFlight += reader(e).get(AnalyticsCodecs.component, "components", compKey(R2)))
    val loader =
      DynamoDbManifestLoader(failing, e.registry, e.pointers, names, e.settings, e.r, e.time)
    val r2 = loader
      .load(
        manifest(Vector(entry(comps2), entry(mems2)), rm2),
        InMemoryExportFiles(comps2.files ++ mems2.files)
      )
      .fold(err => fail(err.message), identity)
    assertEquals(only(r2, comps.name).outcome, TableOutcome.Loaded)
    assert(only(r2, mems.name).outcome.isInstanceOf[TableOutcome.Failed], r2.toString)
    assert(r2.pointer.isInstanceOf[PointerOutcome.NotMoved], r2.pointer.toString)
    assertEquals(e.pointers.active(RunTarget.DynamoDb).map(_.map(_.runId)), Right(Some(Run1)))
    assertEquals(r2.loadState.map(s => (s.runId, s.status)), Some(Run2 -> LoadRunStatus.Incomplete))
    // the components rows of run 1 are already rewritten: without the load state, run 1 reads
    // would silently return None for R2 and drop rows; they fail closed instead
    assert(
      e.store
        .items(physical("components"))
        .exists(_.get(ItemAttributes.LoadRunId).contains(AttrValue.S(Run2)))
    )
    assertEquals(
      inFlight.toVector,
      Vector(Left(StorageError.RunNotComplete("dynamodb", Some(Run1), Some(Run2), Some("LOADING"))))
    )
    val closed = StorageError.RunNotComplete("dynamodb", Some(Run1), Some(Run2), Some("INCOMPLETE"))
    assertEquals(reader(e).get(AnalyticsCodecs.component, "components", compKey(R2)), Left(closed))
    assertEquals(reader(e).get(AnalyticsCodecs.component, "components", compKey(R1)), Left(closed))
    assertEquals(
      reader(e).query(AnalyticsCodecs.component, "components", compPartition(R3), 5),
      Left(closed)
    )
    assertEquals(
      reader(e)
        .query(AnalyticsCodecs.communityMembership, "community-membership", memPartition(R2), 5),
      Left(closed)
    )
    assertEquals(closed.failClosedCode, Some("RUN_NOT_COMPLETE"))
    // the rerun of run 2 completes, moves the pointer, and reads return run 2 again
    val r3 = e.load(manifest(Vector(entry(comps2), entry(mems2)), rm2), comps2.files ++ mems2.files)
    assert(r3.pointer.isInstanceOf[PointerOutcome.Advanced], r3.toString)
    assertEquals(r3.loadState.map(_.status), Some(LoadRunStatus.Complete))
    assertEquals(
      ok(reader(e).get(AnalyticsCodecs.component, "components", compKey(R2))).map(_.componentSize),
      Some(5L)
    )
  }

  test("ruling 3: only v3.1 manifests load; a replay keeps the COMPLETE state without a write") {
    val e  = env(dynamo(), comps)
    val m  = manifest(Vector(entry(comps)))
    val v3 = m.copy(
      schemaVersion = LoadManifest.V3,
      provenance = m.provenance.copy(schemaVersion = LoadManifest.V3),
      runId = None,
      expectedCounts = None
    )
    val refused = e.loader.load(v3, InMemoryExportFiles(comps.files))
    assert(refused.left.exists(_.message.contains("not loadable")), refused.toString)
    // expected counts that disagree with the entries are refused by validation
    val off = m.copy(expectedCounts = m.expectedCounts.map(_.copy(dynamoDb = 4L)))
    assert(e.loader.load(off, InMemoryExportFiles(comps.files)).isLeft)
    assertEquals(e.store.batchWriteSizes, Vector.empty)
    assertEquals(e.pointers.states.get(RunTarget.DynamoDb), Right(None))
    val r1 = e.load(m, comps.files)
    assertEquals(r1.loadState.map(s => (s.status, s.revision)), Some((LoadRunStatus.Complete, 2L)))
    val r2 = e.load(m, comps.files)
    assertEquals(r2.loadState.map(s => (s.status, s.revision)), Some((LoadRunStatus.Complete, 2L)))
    // a load with rejects of another run writes nothing and leaves the state COMPLETE
    val bad = comps2.copy(lines = comps2.lines :+ "{not json")
    val r3  = e.load(manifest(Vector(entry(bad)), rm2), bad.files)
    assertEquals(r3.loadState, None)
    assertEquals(e.pointers.scope(RunTarget.DynamoDb).map(_.runId), Right(Run1))
  }

  test(
    "work order 34: a reload whose compare read fails before any write leaves run 1 COMPLETE and served"
  ) {
    val e  = env(dynamo(), comps)
    val r1 = e.load(manifest(Vector(entry(comps))), comps.files)
    assertEquals(r1.loadState.map(s => (s.runId, s.status)), Some(Run1 -> LoadRunStatus.Complete))
    val before = e.pointers.states.get(RunTarget.DynamoDb)
    val writes = e.store.batchWriteSizes
    // run 2's BatchGetItem (the compare step) is refused: the table fails with nothing written
    e.store.faults
      .inject("batchGet", StorageError.AccessDenied(Service.DynamoDb, "AccessDenied", "simulated"))
    val r2 = e.load(manifest(Vector(entry(comps2)), rm2), comps2.files)
    assert(only(r2, comps.name).outcome.isInstanceOf[TableOutcome.Failed], r2.toString)
    assertEquals(e.store.batchWriteSizes, writes)
    assertEquals(r2.loadState, None)
    assert(r2.pointer.isInstanceOf[PointerOutcome.NotMoved], r2.pointer.toString)
    // the state is untouched (no LOADING, no INCOMPLETE), so run 1 is still served
    assertEquals(e.pointers.states.get(RunTarget.DynamoDb), before)
    assertEquals(e.pointers.scope(RunTarget.DynamoDb).map(_.runId), Right(Run1))
    assertEquals(
      ok(reader(e).get(AnalyticsCodecs.component, "components", compKey(R3))).map(_.componentSize),
      Some(1L)
    )
  }

  /** A store whose `n`-th `BatchWriteItem` on `failTable` (1-based) is refused, non-retryably. */
  private final class FailNthWrite(inner: InMemoryKeyValueStore, failTable: String, n: Int)
      extends KeyValueStore:
    private var seen                                                 = 0
    def put(table: String, item: Item, condition: Option[Condition]) =
      inner.put(table, item, condition)
    def get(table: String, key: Item, consistent: Boolean) = inner.get(table, key, consistent)
    def batchWrite(table: String, items: Vector[Item])     =
      if table == failTable then seen += 1
      if table == failTable && seen == n then
        Left(StorageError.AccessDenied(Service.DynamoDb, "AccessDenied", "simulated"))
      else inner.batchWrite(table, items)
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

  test(
    "B35b-1: after a partial R2 failure inside a table, an R1 reload re-stamps it before COMPLETE; every R1 row reads"
  ) {
    val e  = env(dynamo(), comps, mems)
    val m1 = manifest(Vector(entry(comps), entry(mems)))
    val r1 = e.load(m1, comps.files ++ mems.files)
    assertEquals(r1.loadState.map(s => (s.runId, s.status)), Some(Run1 -> LoadRunStatus.Complete))
    // run 2 writes R2's changed component (the first batch), then its re-stamp batch of the
    // components table is refused: some items carry run 2, but CURRENT(components) is still run 1
    val failing = FailNthWrite(e.store, physical("components"), 2)
    val r2 = DynamoDbManifestLoader(failing, e.registry, e.pointers, names, e.settings, e.r, e.time)
      .load(
        manifest(Vector(entry(comps2), entry(mems2)), rm2),
        InMemoryExportFiles(comps2.files ++ mems2.files)
      )
      .fold(err => fail(err.message), identity)
    assert(only(r2, comps.name).outcome.isInstanceOf[TableOutcome.Failed], r2.toString)
    assertEquals(r2.loadState.map(s => (s.runId, s.status)), Some(Run2 -> LoadRunStatus.Incomplete))
    assertEquals(e.registry.current("components").map(_.map(_.runId)), Right(Some(Run1)))
    assert(
      e.store
        .items(physical("components"))
        .exists(_.get(ItemAttributes.LoadRunId).contains(AttrValue.S(Run2)))
    )
    // the operator reloads run 1: the components table must not be skipped on its CURRENT alone
    val writes = e.store.batchWriteSizes.size
    val back   = e.load(m1, comps.files ++ mems.files)
    assertEquals(only(back, comps.name).outcome, TableOutcome.Loaded, back.toString)
    assertEquals(
      back.loadState.map(s => (s.runId, s.status, s.loadedCount)),
      Some((Run1, LoadRunStatus.Complete, 5L))
    )
    assert(e.store.batchWriteSizes.size > writes)
    assert(
      Vector("components", "community-membership").forall(t =>
        e.store
          .items(physical(t))
          .forall(_.get(ItemAttributes.LoadRunId).contains(AttrValue.S(Run1)))
      )
    )
    assertEquals(e.pointers.scope(RunTarget.DynamoDb).map(_.runId), Right(Run1))
    // every run 1 row is readable with run 1's content
    Vector(R1 -> 2L, R2 -> 1L, R3 -> 1L).foreach { (r, size) =>
      assertEquals(
        ok(reader(e).get(AnalyticsCodecs.component, "components", compKey(r))).map(_.componentSize),
        Some(size),
        r
      )
    }
    Vector(R1, R2).foreach(r =>
      assertEquals(
        ok(
          reader(e)
            .query(AnalyticsCodecs.communityMembership, "community-membership", memPartition(r), 5)
        ),
        Vector(membership(r)),
        r
      )
    )
    // now COMPLETE for run 1: a further reload skips every table and writes nothing (work order 34)
    val state = e.pointers.states.get(RunTarget.DynamoDb)
    val done  = e.store.batchWriteSizes
    val again = e.load(m1, comps.files ++ mems.files)
    assert(again.tables.forall(_.outcome.isInstanceOf[TableOutcome.Skipped]), again.toString)
    assertEquals(e.store.batchWriteSizes, done)
    assertEquals(e.pointers.states.get(RunTarget.DynamoDb), state)
  }

  test(
    "B35b-1: a reload of a run whose state is not COMPLETE compares every table and writes nothing when the stamps hold"
  ) {
    val e  = env(dynamo(), comps)
    val m1 = manifest(Vector(entry(comps)))
    e.load(m1, comps.files)
    // a run 2 load began (LOADING) but wrote nothing to the table before it stopped
    assert(e.pointers.states.begin(RunTarget.DynamoDb, Run2, "lm:other", 3L).isRight)
    val writes = e.store.batchWriteSizes
    val back   = e.load(m1, comps.files)
    val c      = only(back, comps.name)
    assertEquals(c.outcome, TableOutcome.Loaded, back.toString)
    assertEquals((c.itemsWritten, c.itemsUnchanged), (0L, 3L))
    assertEquals(e.store.batchWriteSizes, writes)
    assertEquals(back.loadState.map(s => (s.runId, s.status)), Some(Run1 -> LoadRunStatus.Complete))
    assertEquals(e.pointers.scope(RunTarget.DynamoDb).map(_.runId), Right(Run1))
  }

  /** A store that runs `hook` once, just before the first `GetItem` or `Query` of `table`. */
  private final class HookedReads(inner: InMemoryKeyValueStore, table: String)
      extends KeyValueStore:
    var hook: Option[() => Unit]      = None
    private def fire(t: String): Unit =
      if t == table then
        val h = hook
        hook = None
        h.foreach(_())
    def put(table: String, item: Item, condition: Option[Condition]) =
      inner.put(table, item, condition)
    def get(t: String, key: Item, consistent: Boolean) =
      fire(t)
      inner.get(t, key, consistent)
    def batchWrite(table: String, items: Vector[Item]) = inner.batchWrite(table, items)
    def batchGet(table: String, keys: Vector[Item], projection: Vector[String]) =
      inner.batchGet(table, keys, projection)
    def query(
        t: String,
        partition: (String, AttrValue),
        start: Option[Item],
        limit: Int,
        consistent: Boolean
    ) =
      fire(t)
      inner.query(t, partition, start, limit, consistent)
    def queryIndex(table: String, q: IndexQuery) = inner.queryIndex(table, q)

  test("B35b-2: a load that begins between the state check and the read fails the read closed") {
    val e = env(dynamo(), comps)
    e.load(manifest(Vector(entry(comps))), comps.files)
    val hooked  = HookedReads(e.store, physical("components"))
    val rd      = AnalyticsReader(hooked, names, e.pointers, e.r, maxQueryPages = 5)
    val loading =
      StorageError.RunNotComplete("dynamodb", Some(Run1), Some(Run2), Some("LOADING"))
    hooked.hook =
      Some(() => assert(e.pointers.states.begin(RunTarget.DynamoDb, Run2, "lm:x", 3L).isRight))
    assertEquals(rd.get(AnalyticsCodecs.component, "components", compKey(R1)), Left(loading))
    // the same for a query; and a load that begins and ends within the read changes the revision
    assert(
      e.pointers.states
        .finish(RunTarget.DynamoDb, Run1, manifest(Vector(entry(comps))).manifestId, 3L, 3L, None)
        .isRight
    )
    hooked.hook = Some(() =>
      assert(e.pointers.states.begin(RunTarget.DynamoDb, Run2, "lm:x", 3L).isRight)
      assert(
        e.pointers.states
          .finish(RunTarget.DynamoDb, Run1, manifest(Vector(entry(comps))).manifestId, 3L, 3L, None)
          .isRight
      )
    )
    val q = rd.query(AnalyticsCodecs.component, "components", compPartition(R1), 5)
    assert(q.left.exists(_.isInstanceOf[StorageError.RunMismatch]), q.toString)
    // without a load in between the read returns run 1's row
    assertEquals(
      ok(rd.get(AnalyticsCodecs.component, "components", compKey(R1))),
      Some(component(R1, 2, "c/1"))
    )
  }

  test("a query reads at most maxQueryPages pages and refuses a short result past the bound") {
    val e = env(dynamo(), comps)
    e.load(manifest(Vector(entry(comps))), comps.files)
    // two stale items of another run sort before R1's 2015-2026 item in the same partition
    Vector("2000-2001", "2001-2002").foreach(w =>
      assert(
        e.store
          .put(
            physical("components"),
            compKey(R1) ++ Map(
              "windowKey"              -> AttrValue.S(w),
              ItemAttributes.LoadRunId -> AttrValue.S("run-" + "f" * 32)
            ),
            None
          )
          .isRight
      )
    )
    assert(
      reader(e, pages = 2)
        .query(AnalyticsCodecs.component, "components", compPartition(R1), 1)
        .left
        .exists(_.message.contains("refusing a partial result"))
    )
    assertEquals(
      ok(reader(e, pages = 3).query(AnalyticsCodecs.component, "components", compPartition(R1), 1)),
      Vector(component(R1, 2, "c/1"))
    )
  }

  test("a table without partition directories, or with an unknown window, rejects its lines") {
    val e   = env(dynamo(), comps)
    val bad =
      comps.files.map((k, v) => k.replace("windowName=2015-2026", "windowName=1999-2000") -> v)
    val r = only(e.load(manifest(Vector(entry(comps))), bad), comps.name)
    assertEquals(r.rejects.map(_.reason).distinct, Vector(RejectReason.PartitionMismatch))
  }
