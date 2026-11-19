package scholarchain.services

import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import scholarchain.storage.Sleeper
import TestSupport.*

// The circuit breaker, the retry policy, and the guard, on a settable clock.
class ResilienceSuite extends munit.FunSuite:

  test("circuit breaker opens after the threshold and recovers through half-open") {
    val clock = TestClock(0L)
    val b     = CircuitBreaker("p", 3, 1000L, 1, clock)
    (1 to 2).foreach { _ =>
      assertEquals(b.acquire(), Right(()))
      b.onFailure()
    }
    assertEquals(b.state, BreakerState.Closed, "below the threshold")
    assertEquals(b.acquire(), Right(()))
    b.onSuccess()
    (1 to 3).foreach { _ =>
      assertEquals(b.acquire(), Right(()))
      b.onFailure()
    }
    assertEquals(b.state, BreakerState.Open, "a success resets the count; three in a row open it")
    assertEquals(b.acquire(), Left(1000L))
    clock.advance(999L)
    assertEquals(b.acquire(), Left(1L))
    clock.advance(1L)
    assertEquals(b.state, BreakerState.HalfOpen)
    assertEquals(b.acquire(), Right(()), "one trial call")
    assert(b.acquire().isLeft, "only half-open-calls trials at a time")
    b.onSuccess()
    assertEquals(b.state, BreakerState.Closed)
    assertEquals(b.acquire(), Right(()))
  }

  test("circuit breaker: a failed half-open trial reopens it for the full open period") {
    val clock = TestClock(0L)
    val b     = CircuitBreaker("p", 1, 500L, 1, clock)
    b.acquire()
    b.onFailure()
    clock.advance(500L)
    assertEquals(b.acquire(), Right(()))
    b.onFailure()
    assertEquals(b.state, BreakerState.Open)
    assertEquals(b.acquire(), Left(500L))
  }

  test("retry policy: exponential backoff capped at the maximum delay") {
    val p = RetryPolicy(5, 100L, 300L)
    assertEquals((1 to 4).map(p.delay).toVector, Vector(100L, 200L, 300L, 300L))
  }

  test("guard: retries only retryable errors, within maxAttempts, sleeping the backoff") {
    val pool             = Executors.newFixedThreadPool(2)
    val sleeps           = scala.collection.mutable.ArrayBuffer.empty[Long]
    val sleeper: Sleeper = ms => sleeps.synchronized(sleeps += ms)
    try
      val m     = Metrics()
      val b     = CircuitBreaker("p", 100, 1000L, 1, TestClock(0L))
      val g     = Guard("p", b, RetryPolicy(3, 10L, 40L), 1000L, pool, sleeper, m)
      val calls = AtomicInteger(0)
      val out = g.call(() => { calls.incrementAndGet(); Left(DownstreamError.Retryable("p", "x")) })
      assertEquals(out, Left(DownstreamError.Retryable("p", "x")))
      assertEquals(calls.get(), 3)
      assertEquals(sleeps.toVector, Vector(10L, 20L))
      calls.set(0)
      assertEquals(
        g.call(() => { calls.incrementAndGet(); Left(DownstreamError.Final("p", "x")) }).isLeft,
        true
      )
      assertEquals(calls.get(), 1)
      assertEquals(g.call(() => Right(7)), Right(7))
      val slow = Guard("p", b, RetryPolicy(3, 10L, 40L), 50L, pool, sleeper, m)
      calls.set(0)
      val timed = slow.call(() => { calls.incrementAndGet(); Thread.sleep(500); Right(1) })
      assertEquals(timed, Left(DownstreamError.TimedOut("p", 50L)))
      assertEquals(calls.get(), 1, "a timed-out call is not retried")
    finally
      val _ = pool.shutdownNow()
  }
