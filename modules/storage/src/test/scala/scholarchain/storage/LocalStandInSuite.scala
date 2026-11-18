package scholarchain.storage

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scholarchain.core.*
import scholarchain.storage.local.LocalStandIn
import EmbeddingFixtures.*
import Fixtures.*

class LocalStandInSuite extends munit.FunSuite:

  private def ok[A](e: Either[StorageError, A]): A = e.fold(x => fail(x.message), identity)

  /** A fresh directory in the system temporary directory, removed after the test. */
  private val dir = FunFixture[Path](
    _ => Files.createTempDirectory("scholarchain-standin-test"),
    p =>
      val s = Files.walk(p)
      try s.iterator.asScala.toVector.reverse.foreach(Files.deleteIfExists)
      finally s.close()
  )

  private def open(root: Path): LocalStandIn =
    val st = ok(LocalStandIn.open(root.resolve("store"), runtimeSchemas))
    ok(st.ensureIndexes(vset))
    st

  private def envOn(st: LocalStandIn, time: FakeTime = FakeTime(1000)): Env =
    Env(objects = st.objects, kv = st.keyValues, vectorStore = Some(st.vectors), time = time)

  dir.test("the stand-in survives a restart; a second run skips everything unchanged") { root =>
    val records  = profiles(4)
    val m        = vectorManifest(records)
    val first    = envOn(open(root))
    val (r1, l1) = ok(first.ingestion.run(m, exportOf(records), request))
    assertEquals(r1.outcome, EmbeddingRunOutcome.Completed)
    assertEquals(l1.map(_.indexes.head.outcome), Some(IndexOutcome.Loaded))
    assertEquals(first.embedder.textsEmbedded, 4)

    // a new process: a new stand-in over the same directory
    val st2    = open(root)
    val second = envOn(st2)
    assertEquals(
      st2.vectors.inMemory.keys("sc-vectors", "researcher-profile-v1").toSet,
      records.map(_.summaryId).toSet
    )
    assertEquals(ok(second.ledger.get(r1.runId)).map(_.status), Some(RunStatus.Succeeded))
    // the same request resumes a finished run; a new request finds every text in the cache
    val (again, l2) = ok(second.ingestion.run(m, exportOf(records), request))
    assertEquals(again.callsThisInvocation, 0)
    assert(l2.exists(_.indexes.head.outcome.isInstanceOf[IndexOutcome.Skipped]), l2.toString)
    val fresh = second.run(records, request.copy(nonce = "embed-2"))
    assertEquals((fresh.callsThisInvocation, fresh.progress.cacheHits), (0, 4))
    assertEquals(second.embedder.calls, 0)

    // the reopened index answers a run-scoped search with the stored metadata and text reference
    val q    = second.embedder.vectorOf(records(1).text)
    val hits = ok(second.search.search(SummaryKind.ResearcherProfile, q, 2, None))
    assertEquals(hits.head.key, records(1).summaryId)
    assertEquals(ok(second.contexts.read(hits.head.metadata.textRef)).text, records(1).text)
  }

  dir.test("the stand-in refuses paths outside its directory") { root =>
    val st    = open(root)
    val bytes = "x".getBytes(StandardCharsets.UTF_8)
    for key <- Vector("../escape", "a/../../escape", "/abs", "a//b", "a/./b", "..")
    do
      assert(
        st.objects
          .putIfAbsent("rag-b", key, bytes, Map.empty)
          .left
          .exists(_.isInstanceOf[StorageError.Invalid]),
        key
      )
    assert(st.objects.putIfAbsent("..", "x", bytes, Map.empty).isLeft)
    assert(st.objects.get("../..", "x").isLeft)
    assert(st.objects.list("..", "", None, 10).isLeft)
    assertEquals(Files.exists(root.resolve("escape")), false)
    assertEquals(Files.exists(root.resolve("store").resolve("escape")), false)
    // a table outside the schemas, and an index name with a separator, are refused too
    assert(st.keyValues.put("../t", Map("runId" -> AttrValue.S("x")), None).isLeft)
    val spec = VectorIndexSpecs.forKind(vset, SummaryKind.ResearcherProfile)
    assert(st.vectors.createIndex("sc-vectors", spec.copy(indexName = "../x")).isLeft)
    // write-once objects: an existing key is a precondition failure, never overwritten
    ok(st.objects.putIfAbsent("rag-b", "a/b.json", bytes, Map("K" -> "v")))
    assertEquals(
      st.objects.putIfAbsent("rag-b", "a/b.json", "y".getBytes(StandardCharsets.UTF_8), Map.empty),
      Left(StorageError.PreconditionFailed("rag-b", "a/b.json"))
    )
    val got = ok(st.objects.get("rag-b", "a/b.json")).get
    assertEquals(
      (new String(got.bytes, StandardCharsets.UTF_8), got.metadata),
      ("x", Map("k" -> "v"))
    )
    // every file the stand-in wrote is inside its directory
    val s = Files.walk(root)
    try assert(s.iterator.asScala.forall(_.startsWith(root)))
    finally s.close()
  }

  dir.test("a directory with another marker is not opened as a stand-in") { root =>
    val d = Files.createDirectories(root.resolve("other"))
    Files.write(d.resolve("STANDIN.txt"), "something else".getBytes(StandardCharsets.UTF_8))
    assert(LocalStandIn.open(d, runtimeSchemas).isLeft)
  }
