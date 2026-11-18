package scholarchain.storage

import Fixtures.*

class RetrySuite extends munit.FunSuite:
  private val throttle =
    StorageError.Throttled(Service.DynamoDb, "ThrottlingException", "slow down")

  test("a retryable error is retried until success; waits come from the injected sleeper") {
    val time  = FakeTime(0)
    var calls = 0
    val out   = retrier(time).run {
      calls += 1
      if calls < 3 then Left(throttle) else Right("ok")
    }
    assertEquals(out, Right("ok"))
    assertEquals(calls, 3)
    assertEquals(time.sleeps.size, 2)
  }

  test("the attempt bound stops after maxAttempts calls") {
    val time  = FakeTime(0)
    var calls = 0
    val out   = retrier(time).run { calls += 1; Left(throttle) }
    assertEquals(calls, retry.maxAttempts)
    out match
      case Left(StorageError.RetriesExhausted(last, n, reason)) =>
        assertEquals(last, throttle); assertEquals(n, retry.maxAttempts);
        assertEquals(reason, "max attempts")
      case other => fail(s"unexpected $other")
  }

  test("every wait is within [0, min(maxDelay, base * 2^(n-1))]") {
    val time = FakeTime(0)
    val r    = retrier(time, retry.copy(maxAttempts = 20, totalDeadlineMillis = Long.MaxValue / 4))
    (1 to 19).foreach { n =>
      val cap = math.min(retry.maxDelayMillis, retry.baseDelayMillis << (n - 1))
      assertEquals(r.backoffCap(n), cap)
      (1 to 20).foreach(_ => assert(r.delayFor(n) >= 0 && r.delayFor(n) <= cap))
    }
    assertEquals(r.backoffCap(200), retry.maxDelayMillis)
  }

  test("seeded jitter is deterministic") {
    val a = retrier(FakeTime(0)); val b = retrier(FakeTime(0))
    assertEquals((1 to 5).map(a.delayFor), (1 to 5).map(b.delayFor))
  }

  test("the total deadline stops before a wait that would pass it") {
    val time  = FakeTime(0)
    val r     = retrier(time, retry.copy(maxAttempts = 20, totalDeadlineMillis = 250))
    var calls = 0
    // each call takes 100 ms of (fake) time, so the third call already passes the 250 ms deadline
    val out = r.run { calls += 1; time.advance(100); Left(throttle) }
    out match
      case Left(StorageError.RetriesExhausted(_, n, reason)) =>
        assertEquals(reason, "deadline"); assert(n <= 3, s"attempts $n"); assertEquals(calls, n)
      case other => fail(s"unexpected $other")
    assert(time.nowMillis() - time.sleeps.sum <= 300)
  }

  test("a non-retryable error stops at once") {
    val time  = FakeTime(0)
    var calls = 0
    val out   = retrier(time).run {
      calls += 1; Left(StorageError.ValidationFailed(Service.DynamoDb, "Validation", "bad"))
    }
    assertEquals(calls, 1)
    assert(out.left.exists(_.isInstanceOf[StorageError.ValidationFailed]))
    assert(time.sleeps.isEmpty)
  }

  test("partial progress: each partial call consumes one attempt") {
    val time = FakeTime(0)
    val out  = retrier(time).loop[Int, String](3) { n =>
      Right(if n == 0 then Step.Done("done")
      else Step.Continue(n - 1, StorageError.Unprocessed("t", n)))
    }
    assertEquals(out, Right("done"))
    assertEquals(time.sleeps.size, 3)
  }

  test("classification: DynamoDB codes") {
    def c(status: Int, code: String) = ErrorClassifier.dynamoDb(status, code, "d", "t")
    assert(c(400, "ProvisionedThroughputExceededException").retryable)
    assert(c(400, "ProvisionedThroughputExceeded").retryable)
    assert(c(400, "ThrottlingException").retryable)
    assert(c(400, "RequestLimitExceeded").retryable)
    assert(c(500, "InternalServerError").retryable)
    assert(c(503, "ServiceUnavailable").retryable)
    assert(c(400, "ConditionalCheckFailedException").isInstanceOf[StorageError.ConditionFailed])
    assert(!c(400, "ConditionalCheckFailedException").retryable)
    assert(!c(400, "ValidationException").retryable)
    assert(c(400, "AccessDeniedException").isInstanceOf[StorageError.AccessDenied])
    assert(c(400, "ResourceNotFoundException").isInstanceOf[StorageError.NotFound])
  }

  test("classification: S3 statuses") {
    def c(status: Int, code: String, put: Boolean = true) =
      ErrorClassifier.s3(status, code, "d", "b", "k", put)
    assertEquals(c(412, "PreconditionFailed"), StorageError.PreconditionFailed("b", "k"))
    assert(!c(412, "PreconditionFailed").retryable)
    assert(c(409, "ConditionalRequestConflict").retryable)
    assert(!c(409, "OperationAborted", put = false).retryable)
    assert(c(503, "SlowDown").retryable)
    assert(c(500, "InternalError").retryable)
    assert(c(408, "RequestTimeout").retryable)
    assert(!c(403, "AccessDenied").retryable)
    assert(!c(404, "NoSuchBucket").retryable)
  }

  test("settings validation reports out-of-range retry values") {
    assert(RetrySettings.errors(retry, "r").isEmpty)
    assertEquals(RetrySettings.errors(RetrySettings(0, -1, -2, 0), "r").size, 4)
  }
