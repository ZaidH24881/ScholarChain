package scholarchain.storage

import scholarchain.storage.fake.InMemoryKeyValueStore
import Fixtures.*

class RequestRecordsSuite extends munit.FunSuite:
  private val Table = physical("query-records")
  private val V     = "evidence-view-v1"

  private final class Env:
    val time  = FakeTime(1000000L)
    val kv    = InMemoryKeyValueStore(Map(Table -> RequestRecordStore.Spec.keySchema))
    val store = RequestRecordStore(
      kv,
      names,
      RequestRecordSettings(60, RequestRecordSettings.MaxItemBytesLimit),
      time,
      retrier(time)
    )

  private def ok[A](e: Either[StorageError, A]): A = e.fold(x => fail(x.message), identity)

  test("evidence and explain records round-trip under their own keys, outside the GSI") {
    val e = Env()
    assertEquals(
      ok(e.store.putEvidence("ev-1", V, "{\"a\":1}", 1000000L)),
      RequestRecordOutcome.Written
    )
    assertEquals(
      ok(e.store.putExplain("q-1", "explain-v1", "{}", 1000000L)),
      RequestRecordOutcome.Written
    )
    val r = ok(e.store.evidence("ev-1", V)).get
    assertEquals((r.key, r.recordJson, r.expiresAtSeconds), ("evidence/ev-1", "{\"a\":1}", 1060L))
    assertEquals(ok(e.store.explain("q-1", "explain-v1")).map(_.key), Some("explain/q-1"))
    assertEquals(ok(e.store.evidence("absent", V)), None)
    assert(e.kv.items(Table).forall(i => !i.contains("queryId") && !i.contains("finishedAt")))
  }

  test("the last writer by finish time wins; older and replayed writes keep the stored record") {
    val e = Env()
    ok(e.store.putExplain("q", V, "new", 2000000L))
    assertEquals(ok(e.store.putExplain("q", V, "old", 1999999L)), RequestRecordOutcome.Superseded)
    assertEquals(ok(e.store.putExplain("q", V, "tie", 2000000L)), RequestRecordOutcome.Superseded)
    assertEquals(ok(e.store.putExplain("q", V, "new", 2000000L)), RequestRecordOutcome.Unchanged)
    assertEquals(ok(e.store.explain("q", V)).map(_.recordJson), Some("new"))
    assertEquals(ok(e.store.putExplain("q", V, "newer", 2000001L)), RequestRecordOutcome.Written)
    assertEquals(ok(e.store.explain("q", V)).map(_.recordJson), Some("newer"))
  }

  test("an expired record reads as absent at its exact expiry second and may be replaced") {
    val e = Env()
    ok(e.store.putEvidence("x", V, "a", 1000000L)) // expires at second 1060
    e.time.advance(59999)
    assert(ok(e.store.evidence("x", V)).nonEmpty)
    e.time.advance(1)
    assertEquals(ok(e.store.evidence("x", V)), None)
    assertEquals(e.kv.items(Table).size, 1) // still stored: TTL deletion is not relied on
    assertEquals(ok(e.store.putEvidence("x", V, "b", 999999L)), RequestRecordOutcome.Written)
  }

  test("an item above the bound is a typed refusal and nothing is written") {
    val e = Env()
    e.store.putEvidence("big", V, "x" * (350 * 1024), 1000000L) match
      case Left(StorageError.ItemTooLarge(Table, n, l)) => assert(n > l)
      case other                                        => fail(other.toString)
    assertEquals(e.kv.items(Table), Vector.empty)
    assert(e.store.putEvidence(" ", V, "{}", 1L).isLeft)
    assert(e.store.putEvidence("k" * 2048, V, "{}", 1L).isLeft)
  }

  test("a tampered body or another schema version is an error, never a record") {
    val e = Env()
    ok(e.store.putEvidence("x", V, "a", 1000000L))
    assert(e.store.evidence("x", "evidence-view-v2").isLeft)
    val i = e.kv.items(Table).head
    ok(e.kv.put(Table, i + (ItemAttributes.RecordJson -> AttrValue.S("b")), None))
    assert(e.store.evidence("x", V).left.exists(_.message.contains("recordHash")))
  }

  test("retries are bounded, and an ambiguous write that applied is Unchanged") {
    val e        = Env()
    val throttle = StorageError.Throttled(Service.DynamoDb, "Throttling", "x")
    e.kv.faults.inject("put", Vector.fill(retry.maxAttempts)(throttle)*)
    assert(
      e.store
        .putEvidence("x", V, "a", 1000000L)
        .left
        .exists(_.isInstanceOf[StorageError.RetriesExhausted])
    )
    // a timed-out attempt whose write applied: the retry's condition fails on our own record
    ok(e.store.putEvidence("x", V, "a", 1000000L))
    e.kv.faults.inject("put", StorageError.Timeout(Service.DynamoDb, "x"))
    assertEquals(ok(e.store.putEvidence("x", V, "a", 1000000L)), RequestRecordOutcome.Unchanged)
  }
