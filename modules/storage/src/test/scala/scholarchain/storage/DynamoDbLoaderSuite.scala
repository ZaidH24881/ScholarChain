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
    val loader   = DynamoDbManifestLoader(store, registry, names, settings, r, time)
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
    val writes = e.store.batchWriteSizes
    val r2     = e.load(m, f)
    assert(r2.tables.forall(_.outcome.isInstanceOf[TableOutcome.Skipped]), r2.toString)
    assertEquals(e.store.batchWriteSizes, writes)
    val stored = e.store
      .items(physical("components"))
      .map(i => AnalyticsCodecs.forFamily("component").get.decodeItem(i))
    assertEquals(stored.flatMap(_.toOption).toSet[Any], comps.records.toSet[Any])
  }

  test("a manifest with one changed table reloads only that table, and only its changed items") {
    val e = env(dynamo(), comps, mems)
    e.load(manifest(Vector(entry(comps), entry(mems))), comps.files ++ mems.files)
    val comps2 =
      components(component(R1, 2, "c/1"), component(R2, 5, "c/2"), component(R3, 1, "c/3"))
    val rm2    = runManifest.copy(nonce = "nonce-2")
    val before = e.store.batchWriteSizes.size
    val r = e.load(manifest(Vector(entry(comps2), entry(mems)), rm2), comps2.files ++ mems.files)
    val c = only(r, comps.name)
    assertEquals(c.outcome, TableOutcome.Loaded)
    assertEquals((c.itemsWritten, c.itemsUnchanged), (1L, 2L))
    assert(only(r, mems.name).outcome.isInstanceOf[TableOutcome.Skipped])
    assertEquals(e.store.batchWriteSizes.drop(before), Vector(1))
    assertEquals(e.registry.current("components").toOption.flatten.map(_.revision), Some(2L))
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
    assertEquals(r.itemsWritten, 1L)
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
    assertEquals(e.store.items(physical("components")).size, 1)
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
    val r1 = only(e.load(m, t.files), t.name)
    assertEquals(r1.outcome, TableOutcome.Partial(1), r1.toString)
    assertEquals(r1.itemsWritten, 3L)
    val r2 = only(e.load(m, t.files), t.name)
    assertEquals(r2.outcome, TableOutcome.Partial(1), r2.toString)
    assertEquals((r2.linesRead, r2.itemsWritten, r2.itemsUnchanged), (4L, 0L, 3L))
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

  test("a table without partition directories, or with an unknown window, rejects its lines") {
    val e   = env(dynamo(), comps)
    val bad =
      comps.files.map((k, v) => k.replace("windowName=2015-2026", "windowName=1999-2000") -> v)
    val r = only(e.load(manifest(Vector(entry(comps))), bad), comps.name)
    assertEquals(r.rejects.map(_.reason).distinct, Vector(RejectReason.PartitionMismatch))
  }
