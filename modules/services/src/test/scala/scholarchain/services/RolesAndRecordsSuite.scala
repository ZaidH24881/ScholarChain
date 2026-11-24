package scholarchain.services

import java.util.concurrent.CountDownLatch
import scholarchain.core.config.ServiceRole
import scholarchain.rag.runtime.MessagesTransport
import scholarchain.storage.*
import scholarchain.storage.aws.StoreCommandRunner
import scholarchain.storage.fake.InMemoryKeyValueStore
import TestSupport.*

/** The shared request records over the in-memory DynamoDB fake. */
object RecordsFx:
  val Table = "example-query-records"

  def kv(): InMemoryKeyValueStore =
    InMemoryKeyValueStore(Map(Table -> RequestRecordStore.Spec.keySchema))

  def store(
      kv: KeyValueStore,
      clock: Clock = Clock.system,
      ttlSeconds: Long = 3600L,
      maxItemBytes: Long = RequestRecordSettings.MaxItemBytesLimit
  ): RequestRecordStore =
    RequestRecordStore(
      kv,
      TableNames("example-"),
      RequestRecordSettings(ttlSeconds, maxItemBytes),
      clock,
      Retrier(RetrySettings(2, 1L, 2L, 1000L), clock, Sleeper.thread, java.util.Random(1L))
    )

  def failure: StorageError =
    StorageError.ValidationFailed(Service.DynamoDb, "Validation", "injected")

// Phase 15, work order 09: the deployed role groups, the request records in DynamoDB, the store
// commands, and the reader roles without a model key.
class RolesAndRecordsSuite extends munit.FunSuite:
  private def using[A](h: Harness)(f: Harness => A): A =
    try f(h)
    finally h.close()

  // ---- item 1: roles --------------------------------------------------------------------------

  private val ops      = Set("healthz", "readyz", "metrics")
  private val jobs     = Set("job", "job-result")
  private val graph    = Set("graph-node", "graph-neighbors")
  private val expected = Map(
    ServiceRole.Query    -> (Set("query") ++ jobs),
    ServiceRole.Graph    -> graph,
    ServiceRole.Evidence -> Set("evidence", "explain"),
    ServiceRole.Jobs     -> jobs,
    ServiceRole.Explain  -> Set("explain"),
    ServiceRole.All      -> (Set("query", "evidence", "explain") ++ jobs ++ graph)
  )

  test("every role serves exactly its routes, plus health, readiness, and metrics") {
    assertEquals(expected.keySet, ServiceRole.values.toSet)
    ServiceRole.values.foreach { role =>
      val served = RouteTable.all.filter(RouteTable.serves(role, _)).map(_.name).toSet
      assertEquals(served, expected(role) ++ ops, role.wire)
    }
  }

  // One request per /v1 route; `code` is the error code that shows the route was reached.
  private val probes = Vector(
    ("query", request("POST", "/v1/query", Some("{}")), "INVALID_REQUEST"),
    ("job", request("GET", "/v1/jobs/job-x"), "JOB_NOT_FOUND"),
    ("job-result", request("GET", "/v1/jobs/job-x/result"), "JOB_NOT_FOUND"),
    ("evidence", request("GET", "/v1/evidence/ev:x"), "EVIDENCE_NOT_FOUND"),
    ("explain", request("GET", "/v1/explain/q-x"), "QUERY_NOT_FOUND"),
    ("graph-node", request("GET", "/v1/graph/nodes/openalex:X9"), "NODE_NOT_FOUND"),
    ("graph-neighbors", request("GET", "/v1/graph/nodes/openalex:X9/neighbors"), "NODE_NOT_FOUND")
  )

  test("the deployed roles answer their own routes and the typed 404 NOT_FOUND for the others") {
    Vector(ServiceRole.Query, ServiceRole.Graph, ServiceRole.Evidence).foreach { role =>
      using(harness(rc = config(role = role))) { h =>
        probes.foreach { (name, r, code) =>
          val out = h.app.handle(r)
          if expected(role)(name) then assertEquals(errorCode(out), code, (role, name))
          else
            assertEquals((out.status, errorCode(out)), (404, "NOT_FOUND"), (role, name))
            assert(json(out)("error")("requestId").str.nonEmpty)
            assert(json(out)("error")("traceId").str.nonEmpty)
        }
        assertEquals(h.app.handle(request("GET", "/healthz", key = None)).status, 200)
        assertEquals(h.app.handle(request("GET", "/readyz", key = None)).status, 200)
        assertEquals(h.app.handle(request("GET", "/metrics")).status, 200)
      }
    }
  }

  // ---- item 2: request records in DynamoDB ------------------------------------------------------

  private def queryTask(shared: SharedRecords, clock: Clock = Clock.system): Harness =
    harness(rc = config(role = ServiceRole.Query), clock = clock, shared = Some(shared))

  // An evidence task: no workflow, its own empty memory, and the shared records.
  private def evidenceTask(shared: Option[SharedRecords], clock: Clock = Clock.system): Harness =
    harness(
      rc = config(role = ServiceRole.Evidence),
      workflowOf = _ => None,
      clock = clock,
      shared = shared
    )

  private def answer(h: Harness): ujson.Value =
    val r = h.app.handle(request("POST", "/v1/query", Some(queryBody())))
    assertEquals(r.status, 200, r.body)
    val a = json(r)
    assertEquals(a("verificationStatus").str, "VERIFIED")
    assert(a("evidenceIds").arr.nonEmpty)
    a

  private def evidenceGet(h: Harness, id: String) =
    h.app.handle(request("GET", s"/v1/evidence/$id"))

  private def explainGet(h: Harness, id: String) = h.app.handle(request("GET", s"/v1/explain/$id"))

  test("lifecycle: an answer of the query task is evidenced and explained by the evidence task") {
    val kv = RecordsFx.kv()
    using(queryTask(SharedRecords(RecordsFx.store(kv)))) { q =>
      using(evidenceTask(Some(SharedRecords(RecordsFx.store(kv))))) { e =>
        val a   = answer(q)
        val ids = a("evidenceIds").arr.map(_.str).toVector
        ids.foreach { id =>
          val r = evidenceGet(e, id)
          assertEquals(r.status, 200, r.body)
          // byte for byte the body the query task's own memory holds (the API shape is unchanged)
          assertEquals(r.body, ujson.write(q.stores.evidence.get(id).toOption.flatten.get.json))
          assertEquals(json(r)("queryId").str, a("queryId").str)
        }
        val x = explainGet(e, a("queryId").str)
        assertEquals(x.status, 200, x.body)
        assertEquals(
          x.body,
          ujson.write(q.stores.records.get(a("queryId").str).toOption.flatten.get.explain)
        )
        assertEquals(json(x)("evidenceIds"), a("evidenceIds"))
        assert(
          json(q.app.handle(request("GET", "/metrics")))("counters")("records.written").num >= 2
        )
        // a record of no query is still the typed 404
        assertEquals(errorCode(evidenceGet(e, "ev:" + "0" * 32)), "EVIDENCE_NOT_FOUND")
        assertEquals(errorCode(explainGet(e, "q-none")), "QUERY_NOT_FOUND")
        // and the stored items carry the hash, the schema version, and the TTL attribute
        val items = kv.items(RecordsFx.Table)
        assert(items.nonEmpty)
        items.foreach { i =>
          assert(i.contains("recordHash") && i.contains("schemaVersion") && i.contains("expiresAt"))
        }
      }
    }
  }

  test("memory (the default): another task's evidence is unknown, as before") {
    using(harness(rc = config(role = ServiceRole.Query))) { q =>
      using(evidenceTask(None)) { e =>
        val a = answer(q)
        assertEquals(errorCode(evidenceGet(e, a("evidenceIds")(0).str)), "EVIDENCE_NOT_FOUND")
        assertEquals(errorCode(explainGet(e, a("queryId").str)), "QUERY_NOT_FOUND")
      }
    }
  }

  test("a failing write does not fail the answer; it is logged and counted; memory still serves") {
    val kv = RecordsFx.kv()
    kv.faults.inject("put", Vector.fill(50)(RecordsFx.failure)*)
    using(harness(shared = Some(SharedRecords(RecordsFx.store(kv))))) { h =>
      val a  = answer(h)
      val id = a("evidenceIds")(0).str
      assertEquals(kv.items(RecordsFx.Table), Vector.empty)
      val failed = h.sink.lines.filter(_.contains("records.write_failed"))
      assertEquals(failed.size, 1, h.sink.lines)
      assert(failed.head.contains("ValidationFailed") && failed.head.contains(a("queryId").str))
      val m = json(h.app.handle(request("GET", "/metrics")))("counters")
      assert(m("records.write_failed").num >= 2.0, m)
      assert(!m.obj.contains("records.written"), m)
      // the query-local copies serve
      assertEquals(evidenceGet(h, id).status, 200)
      assertEquals(explainGet(h, a("queryId").str).status, 200)
      assertEquals(h.app.handle(request("GET", s"/v1/jobs/${a("jobId").str}/result")).status, 200)
    }
  }

  test("an item above the bound is refused, logged, and skipped; the answer is returned") {
    // an unbounded run first: the sizes of the fixture's items (the largest is refused below)
    val full = RecordsFx.kv()
    using(queryTask(SharedRecords(RecordsFx.store(full))))(answer)
    val sizes = full.items(RecordsFx.Table).map(i => ItemSize.of(i).toLong).sorted
    val bound = (sizes.last + sizes(sizes.size - 2)) / 2L
    assert(sizes.last > bound + 16L && sizes(sizes.size - 2) < bound - 16L, sizes)

    val kv = RecordsFx.kv()
    using(queryTask(SharedRecords(RecordsFx.store(kv, maxItemBytes = bound)))) { q =>
      val _      = answer(q)
      val failed = q.sink.lines.filter(_.contains("records.write_failed"))
      assertEquals(failed.size, 1, q.sink.lines)
      assert(failed.head.contains("ItemTooLarge"), failed)
      // exactly the one oversized item is missing
      assertEquals(kv.items(RecordsFx.Table).size, sizes.size - 1)
    }
  }

  test("a hung write never holds a synchronous answer past its deadline") {
    val kv      = RecordsFx.kv()
    val release = CountDownLatch(1)
    // the record store reads its clock inside every write
    val hang: Clock = () =>
      release.await()
      0L
    val shared = SharedRecords(RecordsFx.store(kv, clock = hang))
    val rc     = config(deadlineMs = 2000)
    using(harness(rc = rc, shared = Some(shared))) { h =>
      try
        val started = System.currentTimeMillis()
        val a       = answer(h)
        assert(System.currentTimeMillis() - started < 2000L)
        assert(h.sink.lines.exists(_.contains("records.write_pending")), h.sink.lines)
        assertEquals(evidenceGet(h, a("evidenceIds")(0).str).status, 200)
      finally release.countDown()
    }
  }

  test("a DynamoDB error on a read is a typed 503 with request IDs; readiness is unaffected") {
    val kv = RecordsFx.kv()
    using(evidenceTask(Some(SharedRecords(RecordsFx.store(kv))))) { e =>
      kv.faults.inject("get", RecordsFx.failure, RecordsFx.failure)
      Vector(evidenceGet(e, "ev:" + "1" * 32), explainGet(e, "q-1")).foreach { r =>
        assertEquals((r.status, errorCode(r)), (503, "NOT_READY"), r.body)
        assertEquals(r.header("Retry-After"), Some("1"))
        assert(json(r)("error")("requestId").str.nonEmpty)
        assert(json(r)("error")("traceId").str.nonEmpty)
        assert(!r.body.contains("injected"), r.body)
      }
      assertEquals(e.app.handle(request("GET", "/readyz", key = None)).status, 200)
      // the store answers again: a miss is the typed 404
      assertEquals(errorCode(evidenceGet(e, "ev:" + "1" * 32)), "EVIDENCE_NOT_FOUND")
    }
  }

  test("a tampered stored record is the typed 503, never served") {
    val kv = RecordsFx.kv()
    using(queryTask(SharedRecords(RecordsFx.store(kv)))) { q =>
      using(evidenceTask(Some(SharedRecords(RecordsFx.store(kv))))) { e =>
        val id   = answer(q)("evidenceIds")(0).str
        val key  = AttrValue.S(s"evidence/$id")
        val item = kv.items(RecordsFx.Table).find(_.get("jobId").contains(key)).get
        val bad  = item + ("recordJson" -> AttrValue.S("{\"forged\":true}"))
        assertEquals(kv.put(RecordsFx.Table, bad, None), Right(()))
        val r = evidenceGet(e, id)
        assertEquals((r.status, errorCode(r)), (503, "NOT_READY"), r.body)
        assert(!r.body.contains("forged"))
      }
    }
  }

  test("a record past its TTL reads as absent") {
    val kv    = RecordsFx.kv()
    val clock = TestClock(1800000000000L)
    using(queryTask(SharedRecords(RecordsFx.store(kv, clock, 60L)), clock)) { q =>
      using(evidenceTask(Some(SharedRecords(RecordsFx.store(kv, clock, 60L))), clock)) { e =>
        val id = answer(q)("evidenceIds")(0).str
        assertEquals(evidenceGet(e, id).status, 200)
        clock.advance(61000L)
        assertEquals(errorCode(evidenceGet(e, id)), "EVIDENCE_NOT_FOUND")
      }
    }
  }

  // ---- item 6: the reader roles need no model key ------------------------------------------------

  test(
    "graph, evidence, and explain build no LLM client and read no key; the others refuse without"
  ) {
    val none = (_: String) => Option.empty[String]
    def llm(r: ServiceRole): Either[String, Option[MessagesTransport]] =
      RagRuntime.llmOf(r, ragCfg, Map.empty, none)
    Vector(ServiceRole.Graph, ServiceRole.Evidence, ServiceRole.Explain).foreach { r =>
      assertEquals(llm(r), Right(None), r.wire)
    }
    Vector(ServiceRole.Query, ServiceRole.Jobs, ServiceRole.All).foreach { r =>
      assert(llm(r).left.exists(_.contains("ANTHROPIC_API_KEY")), (r, llm(r)))
    }
  }

  test(
    "a reader role without a workflow is ready and serves; the query role is not ready without"
  ) {
    Vector(ServiceRole.Graph, ServiceRole.Evidence, ServiceRole.Explain, ServiceRole.Query)
      .foreach { role =>
        using(harness(rc = config(role = role), workflowOf = _ => None)) { h =>
          val ready = h.app.handle(request("GET", "/readyz", key = None)).status
          assertEquals(ready, if role == ServiceRole.Query then 503 else 200, role.wire)
          if role == ServiceRole.Graph then
            val n = h.app.handle(request("GET", s"/v1/graph/nodes/${Fx.Ada.id}"))
            assertEquals(n.status, 200, n.body)
        }
      }
  }

  // ---- item 4: store commands --------------------------------------------------------------------

  test(
    "load-stores and verify-stores are dispatched on the first argument, with their exit status"
  ) {
    val calls = scala.collection.mutable.ArrayBuffer.empty[(Seq[String], Map[String, String])]
    val lines = scala.collection.mutable.ArrayBuffer.empty[String]
    def run(code: Int)(a: Seq[String], e: Map[String, String], out: String => Unit): Int =
      calls += ((a, e))
      out("LOAD_RESULT status=COMPLETE")
      code
    val env = Map("A" -> "b")
    Vector(0, 1, 2, 4).foreach { code =>
      val args = Vector("load-stores", "--run-id", Fx.Run)
      assertEquals(Main.storeCommand(args, env, lines += _, run(code)), Some(code))
    }
    assertEquals(
      Main.storeCommand(Vector("verify-stores"), env, lines += _, run(0)),
      Some(0)
    )
    assertEquals(calls.size, 5)
    assertEquals(calls.head, (Vector("load-stores", "--run-id", Fx.Run), env))
    assertEquals(lines.toSet, Set("LOAD_RESULT status=COMPLETE"))
    // anything else takes the server path and runs no store command
    Vector(
      Vector.empty,
      Vector("--run-root", "load-stores"),
      Vector("--store", "x", "verify-stores"),
      Vector("load-store")
    ).foreach(a => assertEquals(Main.storeCommand(a, env, lines += _, run(0)), None))
    assertEquals(calls.size, 5)
  }

  test("the real runner: bad usage exits 2 and missing configuration 4, with no key or server") {
    val lines                            = scala.collection.mutable.ArrayBuffer.empty[String]
    def exit(args: String*): Option[Int] =
      lines.clear()
      Main.storeCommand(args.toVector, Map.empty, lines += _, StoreCommandRunner.run)
    assertEquals(exit("load-stores", "--nope", "x"), Some(2))
    assert(lines.exists(_.contains("usage: load-stores")), lines)
    assertEquals(exit("verify-stores"), Some(2))
    assertEquals(exit("verify-stores", "--run-id", Fx.Run), Some(4))
    assert(lines.nonEmpty && lines.forall(_.startsWith("CONFIG_ERROR ")), lines)
    assert(!lines.exists(_.contains("API_KEY")), lines)
  }
