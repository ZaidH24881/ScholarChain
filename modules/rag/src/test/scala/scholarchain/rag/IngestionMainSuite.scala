package scholarchain.rag

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scholarchain.rag.ingest.IngestionMain
import scholarchain.rag.smoke.SmokeTestMain
import RagTestSupport.*

class IngestionMainSuite extends munit.FunSuite:

  private val Secret = "vk-TEST-ingest-key-91c2"

  private val dir = FunFixture[Path](_ => Files.createTempDirectory("rag-ingest-test"), deleteTree)

  /**
   * A stub process: the key variable set, no wire logging, fake time, and a counted stub transport.
   */
  private final class Proc(
      env: Map[String, String] = Map("VOYAGE_API_KEY" -> Secret),
      props: Map[String, String] = Map.empty
  ):
    val stub  = VoyageStub()
    val time  = FakeTime(1000)
    var built = 0
    val deps  = IngestionMain.Deps(
      env.get,
      props.get,
      time,
      time,
      _ =>
        built += 1
        stub
    )

  private def args(root: Path, store: Path, extra: String*): Vector[String] =
    Vector(
      "--run-root",
      root.toString,
      "--store",
      store.toString,
      "--prompts-dir",
      promptsDir.toString
    ) ++ extra

  private def num(r: IngestionMain.Result, k: String): Long = r.json.value(k).num.toLong

  private def setUp(root: Path): (Path, Path) =
    val run = root.resolve("run")
    RunFixture.writeRunRoot(run, RunFixture.all, "spark-1")
    (run, root.resolve("store"))

  dir.test("dry run: no provider call, no key; counts, planned calls, and worst-case cost") {
    root =>
      val (run, store) = setUp(root)
      val p            = Proc(env = Map.empty)
      val r            = ok(IngestionMain.run(args(run, store), p.deps))
      assert(r.ok, r.line)
      assertEquals((p.built, p.stub.requests.size), (0, 0))
      assertEquals(r.json.value("mode").str, "dry-run")
      assertEquals(
        (num(r, "units"), num(r, "toEmbed"), num(r, "skipped"), num(r, "embedded")),
        (15L, 15L, 0L, 0L)
      )
      assertEquals((num(r, "batches"), num(r, "plannedCalls"), num(r, "calls")), (1L, 1L, 0L))
      assertEquals(
        (num(r, "registryRejects"), num(r, "planRejects"), num(r, "maxChunksPerUnit")),
        (0L, 0L, 1L)
      )
      assert(num(r, "longestMetadataList") <= num(r, "maxMetadataListValues"))
      assertEquals(r.json.value("unitsPerIndex").obj.size, 5)
      assert(BigDecimal(r.json.value("worstCaseUsd").str) > 0)
      assertEquals(r.json.value("worstCaseUsdAfterFreeAllowance").str, "0")
      assert(
        r.line.startsWith(
          "EMBEDDING mode=dry-run provider=voyage model=voyage-4-lite version=ems1-"
        ),
        r.line
      )
      assert(Files.isRegularFile(r.path))
  }

  dir.test("execute: embeds, loads every index, records tokens; a second run calls nothing") {
    root =>
      val (run, store) = setUp(root)
      val p            = Proc()
      val r = ok(IngestionMain.run(args(run, store, "--execute", "--nonce", "n1"), p.deps))
      assert(r.ok, ujson.write(r.json, indent = 2))
      assertEquals(r.json.value("outcome").str, "COMPLETED")
      assertEquals((num(r, "embedded"), num(r, "calls"), num(r, "failures")), (15L, 1L, 0L))
      assert(num(r, "actualTokens") > 0)
      assertEquals(r.json.value("load").arr.map(_("outcome").str).toSet, Set("Loaded"))
      assertEquals(p.stub.requests.size, 1)
      // the key is never in the line, the JSON, or the written summary
      assert(!r.line.contains(Secret) && !ujson.write(r.json).contains(Secret))
      assert(!new String(Files.readAllBytes(r.path), StandardCharsets.UTF_8).contains(Secret))
      val again = ok(IngestionMain.run(args(run, store, "--execute", "--nonce", "n2"), Proc().deps))
      assert(again.ok, again.line)
      assertEquals(
        (num(again, "calls"), num(again, "skipped"), num(again, "embedded")),
        (0L, 15L, 0L)
      )
      val dry = ok(IngestionMain.run(args(run, store), Proc(env = Map.empty).deps))
      assertEquals(
        (num(dry, "skipped"), num(dry, "toEmbed"), num(dry, "plannedCalls")),
        (15L, 0L, 0L)
      )
  }

  dir.test("execute refuses before creating anything: no key, wire logging, or no nonce") { root =>
    val (run, store) = setUp(root)
    val noKey        = Proc(env = Map.empty)
    val r1           = IngestionMain.run(args(run, store, "--execute", "--nonce", "n1"), noKey.deps)
    assert(r1.left.exists(_.contains("VOYAGE_API_KEY")), r1.toString)
    assertEquals(noKey.built, 0)
    val wire = Proc(props = Map("jdk.httpclient.HttpClient.log" -> "headers"))
    val r2   = IngestionMain.run(args(run, store, "--execute", "--nonce", "n1"), wire.deps)
    assert(r2.left.exists(_.contains("wire logging")), r2.toString)
    assertEquals(wire.built, 0)
    val r3 = IngestionMain.run(args(run, store, "--execute"), Proc().deps)
    assert(r3.left.exists(_.contains("--nonce")), r3.toString)
    assert(!Files.exists(store))
    assert(IngestionMain.run(args(run, store, "--dry-run", "--execute"), Proc().deps).isLeft)
    assert(IngestionMain.run(args(run, store, "--bogus", "x"), Proc().deps).isLeft)
  }

  dir.test("a unit outside the template registry refuses execute with no provider call") { root =>
    val run   = root.resolve("run")
    val store = root.resolve("store")
    val bad   = RunFixture.profile(RunFixture.people.head, template = "researcher-profile-v9")
    RunFixture.writeRunRoot(run, RunFixture.all.tail :+ bad, "spark-1")
    val p = Proc()
    val r = IngestionMain.run(args(run, store, "--execute", "--nonce", "n1"), p.deps)
    assert(r.left.exists(_.contains("1 registry rejects")), r.toString)
    assertEquals(p.stub.requests.size, 0)
    assert(!Files.exists(store))
    val dry = ok(IngestionMain.run(args(run, store), Proc(env = Map.empty).deps))
    assert(!dry.ok)
    assertEquals(num(dry, "registryRejects"), 1L)
  }

  dir.test(
    "the hard call limit stops a run cleanly; the same nonce with a higher limit resumes it"
  ) { root =>
    val (run, store) = setUp(root)
    val conf         = root.resolve("small-batches.conf")
    Files.writeString(conf, "scholarchain-rag.embedding.max-texts-per-batch = 4\n")
    val p     = Proc()
    val first = ok(
      IngestionMain.run(
        args(
          run,
          store,
          "--execute",
          "--nonce",
          "n1",
          "--max-calls",
          "2",
          "--config",
          conf.toString
        ),
        p.deps
      )
    )
    assert(!first.ok)
    assertEquals(first.json.value("outcome").str, "STOPPED_CALL_LIMIT")
    assert(first.json.value("limitReached").str.startsWith("CALL_LIMIT"))
    assertEquals((num(first, "calls"), num(first, "batches")), (2L, 4L))
    assertEquals(first.json.value("load"), ujson.Null)
    assert(first.line.contains("limit_reached=CALL_LIMIT"), first.line)
    val resumed = ok(
      IngestionMain.run(
        args(
          run,
          store,
          "--execute",
          "--nonce",
          "n1",
          "--max-calls",
          "10",
          "--config",
          conf.toString
        ),
        p.deps
      )
    )
    assert(resumed.ok, resumed.line)
    assertEquals(resumed.json.value("embeddingRunId").str, first.json.value("embeddingRunId").str)
    assertEquals(
      (num(resumed, "calls"), num(resumed, "callsUsedInRun"), num(resumed, "embeddedInRun")),
      (2L, 4L, 15L)
    )
  }

  dir.test("a provider token count above the estimate is reported as an estimate undercount") {
    root =>
      val (run, store) = setUp(root)
      val p            = Proc()
      p.stub.tokensPerText = Some(1000000L)
      val r = ok(IngestionMain.run(args(run, store, "--execute", "--nonce", "n1"), p.deps))
      assertEquals(r.json.value("estimateUndercounts").arr.size, 1)
  }

  dir.test(
    "the smoke-test main: run-scoped queries under the call limit, and documents-only without a key"
  ) { root =>
    val (run, store) = setUp(root)
    assert(
      SmokeTestMain
        .run(args(run, store), Proc().deps, () => 0L)
        .left
        .exists(_.contains("not a local store"))
    )
    val p = Proc()
    assert(ok(IngestionMain.run(args(run, store, "--execute", "--nonce", "n1"), p.deps)).ok)
    val q = Proc()
    val s = ok(SmokeTestMain.run(args(run, store), q.deps, () => 0L))
    assert(s.ok, s.lines.mkString("\n"))
    assertEquals(s.json("providerCalls").num.toInt, 13)
    assertEquals(q.stub.requests.size, 13)
    q.stub.requests.foreach(req => assertEquals(ujson.read(req._3)("input_type").str, "query"))
    assert(s.lines.last.startsWith("SMOKE spec=retrieval-smoke-v1 passed=true"), s.lines.last)
    assertEquals(s.json("indexCounts").arr.map(_("activeRunVectors").num.toInt).sum, 15)
    val limited = ok(SmokeTestMain.run(args(run, store, "--max-calls", "3"), Proc().deps, () => 0L))
    assertEquals(limited.json("providerCalls").num.toInt, 3)
    assert(!limited.ok)
    val docs = Proc(env = Map.empty)
    val d    = ok(SmokeTestMain.run(args(run, store, "--documents-only"), docs.deps, () => 0L))
    assert(d.ok, d.lines.mkString("\n"))
    assertEquals((docs.built, d.json("providerCalls").num.toInt), (0, 0))
  }
