package scholarchain.rag

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scholarchain.core.{LoadManifest, LoadRunStatus}
import scholarchain.rag.embedding.HttpReply
import scholarchain.rag.ingest.{IngestionMain, LocalSettings}
import scholarchain.storage.*
import scholarchain.storage.local.LocalStandIn
import RagTestSupport.*

/**
 * Phase 14, E1 point 4: the vector stand-in is rebuilt from a copy of an earlier store's embedding
 * cache with an invalid placeholder key. Every vector must come from the cache (no provider
 * request), the store must hold the `load-state` items and active-run pointers the services
 * readiness check needs, and a cache miss must stop before any request (or fail with an auth error
 * when no token budget stops it first) and load nothing.
 */
class StandInRebuildSuite extends munit.FunSuite:

  private val Placeholder = "invalid-cache-only"
  private val RealKey     = "vk-TEST-rebuild-key-5e1a"

  private val dir = FunFixture[Path](_ => Files.createTempDirectory("rag-rebuild-test"), deleteTree)

  /** A stub process; `unauthorized` makes every provider request answer 401, as Voyage would. */
  private final class Proc(key: String, unauthorized: Boolean):
    val stub = VoyageStub()
    if unauthorized then
      stub.reply = Some(_ => Right(HttpReply(401, """{"detail":"Provided API key is invalid."}""")))
    val time = FakeTime(1000)
    val deps = IngestionMain.Deps(
      Map("VOYAGE_API_KEY" -> key).get,
      _ => None,
      time,
      time,
      _ => stub
    )

  private def args(run: Path, store: Path, extra: String*): Vector[String] =
    Vector(
      "--run-root",
      run.toString,
      "--store",
      store.toString,
      "--prompts-dir",
      promptsDir.toString
    ) ++ extra

  private val Safe = Vector("--max-calls", "1", "--token-budget", "1")

  private def num(r: IngestionMain.Result, k: String): Long = r.json.value(k).num.toLong

  private def files(p: Path): Vector[Path] =
    val s = Files.walk(p)
    try s.iterator.asScala.filter(Files.isRegularFile(_)).toVector.sorted
    finally s.close()

  /** The embedding-cache directory of a store (one, under `objects/`). */
  private def cacheDir(store: Path): Path =
    val s = Files.walk(store.resolve("objects"))
    try
      val found = s.iterator.asScala
        .filter(p => Files.isDirectory(p) && p.getFileName.toString == "embedding-cache")
        .toVector
      assertEquals(found.size, 1, found.toString)
      found.head
    finally s.close()

  /** Copy `from`'s embedding cache into the same place under the fresh store `to`. */
  private def seedCache(from: Path, to: Path): Int =
    val src = cacheDir(from)
    val dst = to.resolve(from.relativize(src))
    val fs  = files(src)
    fs.foreach { f =>
      val t = dst.resolve(src.relativize(f))
      Files.createDirectories(t.getParent)
      Files.copy(f, t)
    }
    fs.size

  /** A run root and an earlier store whose cache holds every vector of the run. */
  private def earlier(root: Path): (Path, LoadManifest, Path) =
    val run = root.resolve("run")
    val m   = RunFixture.writeRunRoot(run, RunFixture.all, "spark-1")
    val p8  = root.resolve("store-p8")
    val p   = Proc(RealKey, unauthorized = false)
    val r   = ok(IngestionMain.run(args(run, p8, "--execute", "--nonce", "p8"), p.deps))
    assert(r.ok, r.line)
    assertEquals(p.stub.requests.size, 1)
    (run, m, p8)

  private def pointers(store: Path, time: FakeTime): ActiveRunPointers =
    val cfg     = ragConfig
    val names   = TableNames(cfg.store.tablePrefix)
    val schemas = LocalStandIn.runtimeSchemas(names).fold(e => fail(e.message), identity)
    val s       = LocalStandIn.open(store, schemas).fold(e => fail(e.message), identity)
    val retrier = ok(LocalSettings.retrier(cfg.store, time, time).left.map(_.mkString("; ")))
    ActiveRunPointers(s.keyValues, names, retrier, time)

  dir.test(
    "rebuild from a copied cache: placeholder key, no provider request, COMPLETE load states and pointers"
  ) { root =>
    val (run, m, p8) = earlier(root)
    val before       = files(p8).map(f => p8.relativize(f) -> Files.readAllBytes(f).toVector)
    val p14          = root.resolve("store-p14")
    assertEquals(seedCache(p8, p14), 15)

    val dry = ok(IngestionMain.run(args(run, p14), Proc(Placeholder, unauthorized = true).deps))
    assert(dry.ok, dry.line)
    assert(dry.line.contains(" cache_hits=15 cache_misses=0 "), dry.line)
    assertEquals((num(dry, "plannedCalls"), num(dry, "estimatedTokens")), (0L, 0L))

    val p = Proc(Placeholder, unauthorized = true)
    val r =
      ok(IngestionMain.run(args(run, p14, ("--execute" +: "--nonce" +: "p14" +: Safe)*), p.deps))
    assert(r.ok, ujson.write(r.json, indent = 2))
    assertEquals(p.stub.requests.size, 0)
    assertEquals(r.json.value("outcome").str, "COMPLETED")
    assertEquals(
      (num(r, "calls"), num(r, "embedded"), num(r, "cacheHits"), num(r, "cacheMisses")),
      (0L, 0L, 15L, 0L)
    )
    assertEquals(num(r, "cacheHitsInRun"), 15L)
    assertEquals(r.json.value("actualUsd").str, "0")
    assert(r.line.contains(" cache_hits=15 cache_misses=0 "), r.line)
    assert(r.line.contains(" calls=0 "), r.line)
    assert(!r.line.contains(Placeholder) && !ujson.write(r.json).contains(Placeholder))
    val loaded = r.json.value("load").arr.toVector
    assertEquals(loaded.map(_("outcome").str).toSet, Set("Loaded"))
    assertEquals(loaded.map(_("vectorsFromCache").num.toLong).sum, 15L)

    // The readiness inputs: the manifest-level state and every index state COMPLETE for the run,
    // and every index pointer on the run.
    val runId = m.provenance.runId
    val ptrs  = pointers(p14, p.time)
    val ms    = ptrs.states.get(RunTarget.VectorManifest).fold(e => fail(e.message), identity)
    assert(ms.exists(s => s.completeFor(runId) && s.loadedCount == 15L), ms.toString)
    assertEquals(
      ptrs.served(RunTarget.VectorManifest).map(_.runId).left.map(_.message),
      Right(runId)
    )
    val indexes = loaded.map(_("indexName").str)
    assertEquals(indexes.size, 5)
    indexes.foreach { i =>
      val t = RunTarget.vectorIndex(i)
      assertEquals(ptrs.served(t).map(_.runId).left.map(_.message), Right(runId), i)
      assert(
        ptrs.states.get(t).toOption.flatten.exists(_.status == LoadRunStatus.Complete),
        i
      )
    }

    // the earlier store is never modified
    assertEquals(files(p8).map(f => p8.relativize(f) -> Files.readAllBytes(f).toVector), before)
  }

  dir.test("a cache miss with the placeholder key stops before any request and loads nothing") {
    root =>
      val (run, _, p8) = earlier(root)
      val p14          = root.resolve("store-p14")
      seedCache(p8, p14)
      Files.delete(files(cacheDir(p14)).head)

      val dry = ok(IngestionMain.run(args(run, p14), Proc(Placeholder, unauthorized = true).deps))
      assert(dry.line.contains(" cache_hits=14 cache_misses=1 "), dry.line)

      val p = Proc(Placeholder, unauthorized = true)
      val r =
        ok(IngestionMain.run(args(run, p14, ("--execute" +: "--nonce" +: "p14" +: Safe)*), p.deps))
      assert(!r.ok, r.line)
      assertEquals(p.stub.requests.size, 0)
      assertEquals(r.json.value("outcome").str, "STOPPED_TOKEN_BUDGET")
      assertEquals((num(r, "calls"), num(r, "cacheMisses")), (0L, 1L))
      assert(r.line.contains(" cache_misses=1 "), r.line)
      assert(r.line.contains("limit_reached=TOKEN_BUDGET"), r.line)
      assertEquals(r.json.value("load"), ujson.Null)
      val ptrs = pointers(p14, p.time)
      assertEquals(ptrs.states.get(RunTarget.VectorManifest).map(_.isEmpty), Right(true))
      assert(ptrs.served(RunTarget.VectorManifest).isLeft)
  }

  dir.test("without the token budget, a miss reaches the provider once and fails with 401") {
    root =>
      val (run, _, p8) = earlier(root)
      val p14          = root.resolve("store-p14")
      seedCache(p8, p14)
      Files.delete(files(cacheDir(p14)).head)
      val p = Proc(Placeholder, unauthorized = true)
      val r = ok(
        IngestionMain
          .run(args(run, p14, "--execute", "--nonce", "p14", "--max-calls", "1"), p.deps)
      )
      assert(!r.ok, r.line)
      assertEquals(p.stub.requests.size, 1)
      assert(r.json.value("outcome").str.startsWith("FAILED"), r.json.value("outcome").str)
      assertEquals(r.json.value("load"), ujson.Null)
      assert(!r.line.contains(Placeholder) && !ujson.write(r.json).contains(Placeholder))
      assert(pointers(p14, p.time).served(RunTarget.VectorManifest).isLeft)
  }
