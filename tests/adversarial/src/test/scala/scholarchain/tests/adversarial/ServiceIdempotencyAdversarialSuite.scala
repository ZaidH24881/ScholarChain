package scholarchain.tests.adversarial

import scholarchain.services.*
import SvcAdv.*

/**
 * Work order 08, category 18: replayed workflow and idempotency, driven through the production
 * routes (`ServiceApp.handle`) over the production composition. The R5 carry-overs 2, 3, 4, and 6
 * (`work-order-04-report.md`) are asserted where the routes make them observable.
 */
class ServiceIdempotencyAdversarialSuite extends munit.FunSuite:

  private def gated(hold: String => Boolean = _ => false) = GatedWorkflow(ragWorkflow(), hold)

  test("18. the same key and body is replayed byte for byte and the workflow runs once") {
    val wf = gated()
    using(harness(workflow = Some(wf))) { h =>
      val body = queryBody()
      val a    = h.app.handle(post(body, Some("idem-same-1")))
      val b    = h.app.handle(post(body, Some("idem-same-1")))
      assertEquals(a.status, 200, a.body)
      assertEquals(b.status, 200, b.body)
      assertEquals(b.body, a.body)
      assertEquals(b.header("Idempotent-Replayed"), Some("true"))
      assertEquals(a.header("Idempotent-Replayed"), None)
      assertEquals(wf.runs(AdaQuestion), 1)
    }
  }

  test("18. the same key with a different body is 409 IDEMPOTENCY_CONFLICT and runs nothing") {
    val wf = gated()
    using(harness(workflow = Some(wf))) { h =>
      val a     = h.app.handle(post(queryBody(), Some("idem-diff-1")))
      val other = "Who are the coauthors of Ada Lovelace in 2015-2026?"
      val b     = h.app.handle(post(queryBody(question = other), Some("idem-diff-1")))
      assertEquals(a.status, 200, a.body)
      assertEquals(b.status, 409, b.body)
      assertEquals(errorCode(b), "IDEMPOTENCY_CONFLICT")
      assertEquals(wf.runs(other), 0)
      // A body that differs only in JSON white space is a different body (raw-byte hash).
      val spaced = queryBody().replace(": ", ":")
      val c      = h.app.handle(post(spaced, Some("idem-diff-1")))
      assertEquals(errorCode(c), "IDEMPOTENCY_CONFLICT")
      assertEquals(wf.runs(AdaQuestion), 1)
    }
  }

  test(
    "18. a concurrent duplicate POST is 409 IDEMPOTENCY_IN_PROGRESS and the workflow runs once"
  ) {
    val wf = gated(_ == AdaQuestion)
    using(harness(workflow = Some(wf))) { h =>
      val body  = queryBody()
      val first = Async(h.app.handle(post(body, Some("idem-conc-1"))))
      assert(wf.started.await(3, java.util.concurrent.TimeUnit.SECONDS), "workflow never started")
      val dup = h.app.handle(post(body, Some("idem-conc-1")))
      wf.release()
      val a = first.join(5000)
      assertEquals(dup.status, 409, dup.body)
      assertEquals(errorCode(dup), "IDEMPOTENCY_IN_PROGRESS")
      assertEquals(dup.header("Retry-After"), Some("1"))
      assertEquals(a.status, 200, a.body)
      val replay = h.app.handle(post(body, Some("idem-conc-1")))
      assertEquals(replay.body, a.body)
      assertEquals(wf.runs(AdaQuestion), 1)
    }
  }

  test("18. replay after failure: a failed run releases the key and the retry runs again") {
    val wf = gated()
    using(harness(workflow = Some(wf))) { h =>
      wf.failNext = Some(DownstreamError.Final("workflow", "planner budget exhausted"))
      val body = queryBody()
      val a    = h.app.handle(post(body, Some("idem-fail-1")))
      assertEquals(a.status, 502, a.body)
      assertEquals(errorCode(a), "DOWNSTREAM_FAILURE")
      val b = h.app.handle(post(body, Some("idem-fail-1")))
      assertEquals(b.status, 200, b.body)
      assertEquals(b.header("Idempotent-Replayed"), None)
      assertEquals(wf.runs(AdaQuestion), 2)
      // The successful retry is what the key now replays.
      val c = h.app.handle(post(body, Some("idem-fail-1")))
      assertEquals(c.body, b.body)
      assertEquals(wf.runs(AdaQuestion), 2)
    }
  }

  test("18. R5-4: an exception inside the run releases the reservation, so a retry is not stuck") {
    val wf = gated()
    using(harness(workflow = Some(wf))) { h =>
      val hs = Map(
        "X-Request-Id" -> "req-adv-r54",
        "traceparent"  -> "00-0123456789abcdef0123456789abcdef-0123456789abcdef-01"
      )
      val body = queryBody(session = Some("sess-r54"))
      h.ids.failJobIds.set(true)
      val a = h.app.handle(post(body, Some("idem-throw-1"), hs))
      h.ids.failJobIds.set(false)
      assertEquals(a.status, 500, a.body)
      assertEquals(errorCode(a), "INTERNAL_ERROR")
      val b = h.app.handle(post(body, Some("idem-throw-1"), hs))
      assertNotEquals(
        errorCode(b),
        "IDEMPOTENCY_IN_PROGRESS",
        "the key stays reserved for idempotency-ttl-seconds after a 500"
      )
      assertEquals(b.status, 200, b.body)
    }
  }

  test("18. R5-2: an in-progress reservation is never evicted by later keys") {
    val clock  = StepClock(1_790_000_000_000L, step = 1L)
    val rc     = config()
    val stores = Stores(
      InMemoryJobStore(1000, clock),
      InMemoryQueryRecords(1000, clock),
      InMemoryEvidence(10000, clock),
      // A capacity of 2 records: the production composition sizes this store from
      // `services.query.max-records` (Phase 11, ruling 10b; `Stores.inMemory`).
      InMemoryIdempotency(2, rc.services.query.idempotencyTtlSeconds * 1000L, clock)
    )
    val wf = gated(_ == AdaQuestion)
    using(harness(rc, workflow = Some(wf), clock = clock, stores = Some(stores))) { h =>
      val body  = queryBody()
      val first = Async(h.app.handle(post(body, Some("idem-evict-1"))))
      assert(wf.started.await(3, java.util.concurrent.TimeUnit.SECONDS), "workflow never started")
      val other = "Who are the coauthors of Ada Lovelace in 2015-2026?"
      val k2    = h.app.handle(post(queryBody("async", other, Some("s-2")), Some("idem-evict-2")))
      val k3    = h.app.handle(post(queryBody("async", other, Some("s-3")), Some("idem-evict-3")))
      assertEquals((k2.status, k3.status), (202, 202))
      val dup = h.app.handle(post(body, Some("idem-evict-1")))
      wf.release()
      val _ = first.join(5000)
      assertEquals(
        errorCode(dup),
        "IDEMPOTENCY_IN_PROGRESS",
        s"the running key was evicted; the duplicate POST got ${dup.status} and ran the workflow " +
          s"${wf.runs(AdaQuestion)} times"
      )
      assertEquals(wf.runs(AdaQuestion), 1)
    }
  }

  test("18. R5-3: a job's result is its own after a later job with the same session and question") {
    using(harness(workflow = Some(gated()))) { h =>
      val a = h.app.handle(post(queryBody(session = Some("sess-r53"))))
      val b = h.app.handle(
        post(
          queryBody(
            session = Some("sess-r53"),
            extra = """, "constraints": {"windowName": "all-years"}"""
          )
        )
      )
      assertEquals(a.status, 200, a.body)
      assertEquals(b.status, 200, b.body)
      val jobA = json(a)("jobId").str
      val jobB = json(b)("jobId").str
      assertNotEquals(jobA, jobB)
      assertEquals(json(b)("abstention")("code").str, "CONSTRAINT_NOT_SATISFIED")
      val again = h.app.handle(request("GET", s"/v1/jobs/$jobA/result"))
      assertEquals(again.status, 200, again.body)
      assertEquals(json(again)("jobId").str, jobA, again.body)
      assertEquals(json(again)("status").str, "ANSWERED", again.body)
    }
  }

  test("18. R5-6: a replayed 504 carries the replaying request's requestId and traceId") {
    val wf = gated(_ == AdaQuestion)
    using(harness(config(deadlineMs = 300), workflow = Some(wf))) { h =>
      val body  = queryBody()
      val first = h.app.handle(post(body, Some("idem-504-1"), Map("X-Request-Id" -> "req-first")))
      assertEquals(first.status, 504, first.body)
      assertEquals(errorCode(first), "DEADLINE_EXCEEDED")
      val trace = "fedcba9876543210fedcba9876543210"
      val again = h.app.handle(
        post(
          body,
          Some("idem-504-1"),
          Map("X-Request-Id" -> "req-second", "traceparent" -> s"00-$trace-0123456789abcdef-01")
        )
      )
      wf.release()
      assertEquals(again.status, 504, again.body)
      assertEquals(again.header("Idempotent-Replayed"), Some("true"))
      assertEquals(again.header("Location"), first.header("Location"))
      assertEquals(again.header("X-Request-Id"), Some("req-second"))
      val err = json(again)("error")
      assertEquals(err("requestId").str, "req-second", again.body)
      assertEquals(err("traceId").str, trace, again.body)
      assertEquals(wf.runs(AdaQuestion), 1)
    }
  }
