package scholarchain.storage

import java.nio.charset.StandardCharsets.UTF_8
import scholarchain.core.*
import scholarchain.storage.fake.InMemoryObjectStore
import Fixtures.*

class S3ObjectsSuite extends munit.FunSuite:
  private val buckets = S3Area.values.map(a => s3.location(a).bucket).toSet
  private val ref     = SourceRef(SourceType.Dblp, Snapshot, "conf/icse/Ä21 x", RunA)
  private val key     = ObjectKey(S3Area.Raw, "dblp/xml", Snapshot, RunA, "part-0.xml")

  private def setup() =
    val time  = FakeTime(0)
    val store = InMemoryObjectStore(buckets)
    (store, WriteOnceObjects(store, s3, retrier(time)), time)

  test("key grammar: render, parse, and reject malformed parts") {
    assertEquals(
      ObjectKey.resolve(s3, key),
      Right(("raw-b", s"raw/dblp/xml/snapshot=$Snapshot/run_id=$RunA/part-0.xml"))
    )
    assertEquals(
      ObjectKey.parse(s3, S3Area.Raw, s"raw/dblp/xml/snapshot=$Snapshot/run_id=$RunA/part-0.xml"),
      Right(key)
    )
    assert(ObjectKey.errors(key.copy(product = "Dblp")).nonEmpty)
    assert(ObjectKey.errors(key.copy(snapshot = "a/b")).nonEmpty)
    assert(ObjectKey.errors(key.copy(runId = "run-1")).nonEmpty)
    assert(ObjectKey.errors(key.copy(fileName = "..")).nonEmpty)
    assert(ObjectKey.parse(s3, S3Area.Curated, "raw/x").isLeft)
    val h = StableHash.contentHash("x")
    assertEquals(ObjectKey.contentFileName(h, "json"), Right(s"sha256-${h.drop(7)}.json"))
  }

  test("metadata round trip, including non-ASCII source record IDs") {
    val h  = StableHash.contentHash("body")
    val md = ObjectMetadata.encode(h, ref)
    assert(md.values.forall(_.forall(c => c >= 0x20 && c < 0x7f)), md.toString)
    assertEquals(ObjectMetadata.decode(md), Right((h, ref)))
    assertEquals(ObjectMetadata.decode(md.map((k, v) => k.toUpperCase -> v)), Right((h, ref)))
  }

  test("missing and malformed metadata are errors") {
    val md = ObjectMetadata.encode(StableHash.contentHash("b"), ref)
    assert(ObjectMetadata.decode(md - ObjectMetadata.HashKey).left.exists(_.contains("missing")))
    assert(ObjectMetadata.decode(md + (ObjectMetadata.HashKey -> "md5:1")).isLeft)
    assert(ObjectMetadata.decode(md + ("sc-extra" -> "1")).left.exists(_.contains("unknown")))
    assert(ObjectMetadata.decode(md + (ObjectMetadata.DatasetKey -> "NOPE")).isLeft)
    assert(ObjectMetadata.decode(md + (ObjectMetadata.SnapshotKey -> "%ZZ")).isLeft)
    assert(ObjectMetadata.decode(md + (ObjectMetadata.VersionKey -> "object-metadata-v0")).isLeft)
  }

  test("write-once: an identical replay is Unchanged and writes nothing") {
    val (store, objects, _) = setup()
    val body                = "hello".getBytes(UTF_8)
    assert(objects.put(key, body, ref).exists(_.isInstanceOf[WriteOutcome.Created]))
    assert(objects.put(key, body, ref).exists(_.isInstanceOf[WriteOutcome.Unchanged]))
    assertEquals(store.keys.size, 1)
    val read = objects.read(key).toOption.flatten.get
    assertEquals(new String(read.bytes, UTF_8), "hello")
    assertEquals(read.source, ref)
  }

  test("write-once: a different body under the same key is a conflict and is never overwritten") {
    val (_, objects, _) = setup()
    objects.put(key, "v1".getBytes(UTF_8), ref)
    assert(
      objects.put(key, "v2".getBytes(UTF_8), ref).left.exists(_.isInstanceOf[StorageError.Conflict])
    )
    assert(
      objects
        .put(key, "v1".getBytes(UTF_8), ref.copy(sourceRecordId = "other"))
        .left
        .exists(_.isInstanceOf[StorageError.Conflict])
    )
    assertEquals(new String(objects.read(key).toOption.flatten.get.bytes, UTF_8), "v1")
  }

  test("write-once: a 409 is retried, a 403 is not") {
    val (store, objects, time) = setup()
    store.faults.inject("put", StorageError.TransientConflict(Service.S3, "deleted"))
    assert(objects.put(key, "a".getBytes(UTF_8), ref).isRight)
    assertEquals(time.sleeps.size, 1)
    store.faults.inject("put", StorageError.AccessDenied(Service.S3, "AccessDenied", "no"))
    assert(
      objects
        .put(key.copy(fileName = "b"), "b".getBytes(UTF_8), ref)
        .left
        .exists(_.isInstanceOf[StorageError.AccessDenied])
    )
  }

  test("read detects a body that no longer matches its metadata hash") {
    val (store, objects, _) = setup()
    objects.put(key, "a".getBytes(UTF_8), ref)
    val (b, k) = ObjectKey.resolve(s3, key).toOption.get
    store.overwrite(
      b,
      k,
      StoredObject("tampered".getBytes(UTF_8), store.get(b, k).toOption.flatten.get.metadata)
    )
    assert(objects.read(key).isLeft)
  }

  test("the source reference must match the key and be complete") {
    val (_, objects, _) = setup()
    assert(objects.put(key, Array[Byte](1), ref.copy(runId = "run-" + "b" * 32)).isLeft)
    assert(objects.put(key, Array[Byte](1), ref.copy(snapshot = "2020")).isLeft)
    assert(objects.put(key, Array[Byte](1), ref.copy(sourceRecordId = " ")).isLeft)
  }

  test("metadata over the configured bound is refused, not truncated") {
    val store   = InMemoryObjectStore(buckets)
    val objects = WriteOnceObjects(store, s3.copy(maxMetadataBytes = 100), retrier(FakeTime(0)))
    assert(
      objects.put(key, Array[Byte](1), ref).left.exists(_.message.contains("max-metadata-bytes"))
    )
    assert(store.keys.isEmpty)
  }

  test("run manifests: stored once, hash equals RunManifestHash, decoded back exactly") {
    val (_, objects, _) = setup()
    val runs            = RunManifestStore(objects, S3Area.Curated)
    val runId           = RunId.derive(runManifest)
    assert(runs.put(runManifest, Snapshot).exists {
      case WriteOutcome.Created(_, k, h) =>
        h == RunManifestHash.compute(runManifest) && k.contains(runId)
      case _ => false
    })
    assert(runs.put(runManifest, Snapshot).exists(_.isInstanceOf[WriteOutcome.Unchanged]))
    assertEquals(runs.get(Snapshot, runId), Right(Some(runManifest)))
    assertEquals(runs.get(Snapshot, "run-" + "c" * 32), Right(None))
  }
