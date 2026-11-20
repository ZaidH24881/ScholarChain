package scholarchain.services

import java.util.concurrent.atomic.AtomicInteger
import scholarchain.core.config.AuthConfig
import TestSupport.*

// API-key authentication: 401 without a hint, constant-time comparison wiring, no key in any
// response or log line, fail-closed startup, and the Secrets Manager cache.
class AuthSuite extends munit.FunSuite:

  test("unauthorized request: a missing or wrong key gets the same 401 with no hint") {
    val h = harness()
    try
      val missing = h.app.handle(request("POST", "/v1/query", Some(queryBody()), key = None))
      val wrong   =
        h.app.handle(request("POST", "/v1/query", Some(queryBody()), key = Some("sk-wrong")))
      val prefix =
        h.app.handle(request("GET", "/v1/jobs/job-1", key = Some(ApiKeyValue.dropRight(1))))
      Vector(missing, wrong, prefix).foreach { r =>
        assertEquals(r.status, 401)
        assertEquals(errorCode(r), "UNAUTHORIZED")
        assertEquals(json(r)("error")("message").str, "authentication required")
        assert(json(r)("error").obj.get("details").isEmpty)
        assert(
          json(r)("error")("requestId").str.nonEmpty && json(r)("error")("traceId").str.nonEmpty
        )
      }
      // an unauthenticated caller learns nothing about which /v1 routes exist
      assertEquals(h.app.handle(request("GET", "/v1/no-such-route", key = None)).status, 401)
      assertEquals(h.app.handle(request("GET", "/v1/no-such-route")).status, 404)
      // the right key passes
      assertEquals(h.app.handle(request("POST", "/v1/query", Some(queryBody()))).status, 200)
    finally h.close()
  }

  test("constant-time comparison wiring: MessageDigest-style equality on two 32-byte digests") {
    val seen  = scala.collection.mutable.ArrayBuffer.empty[(Int, Int)]
    val equal = (a: Array[Byte], b: Array[Byte]) =>
      seen.synchronized(seen += ((a.length, b.length)))
      java.security.MessageDigest.isEqual(a, b)
    val h = harness(equal = equal)
    try
      Vector("", "x", "much-longer-key-" * 20, ApiKeyValue).foreach { k =>
        h.app.handle(request("GET", "/v1/jobs/job-1", key = Some(k).filter(_.nonEmpty)))
      }
      assertEquals(seen.size, 4, "every request is compared, whatever the presented key")
      assert(seen.forall(_ == (32, 32)), seen)
    finally h.close()
  }

  test("no API key in logs or responses: responses, log lines, and metrics never carry it") {
    val h = harness()
    try
      val rs = Vector(
        h.app.handle(request("POST", "/v1/query", Some(queryBody()))),
        h.app.handle(request("POST", "/v1/query", Some("{bad"))),
        h.app.handle(request("GET", "/v1/evidence/ev:" + "0" * 32)),
        h.app.handle(request("GET", "/v1/jobs/job-1", key = Some(ApiKeyValue + "x"))),
        h.app.handle(request("GET", "/metrics")),
        h.app.handle(request("GET", "/readyz", key = None)),
        h.app.handle(request("GET", "/healthz", key = None))
      )
      assert(h.sink.lines.nonEmpty, "the requests were logged")
      val all = rs.flatMap(r => r.body +: r.headers.map((k, v) => s"$k: $v")) ++ h.sink.lines
      all.foreach(t => assert(!t.contains(ApiKeyValue), s"key leaked in: ${t.take(200)}"))
      assert(
        !h.sink.lines.exists(_.contains("collaboration profile of Ada")),
        "question text is not logged"
      )
      assert(h.sink.lines.exists(_.contains("questionHash")))
    finally h.close()
  }

  test("fail closed at startup: no Secrets Manager ARN and no key variable is refused") {
    val auth = AuthConfig("X-Api-Key", "SCHOLARCHAIN_API_KEY", None, 1000L)
    val none = ApiKeySources.fromConfig(
      auth,
      Map.empty[String, String].get,
      _ => Left("unused"),
      scholarchain.storage.Clock.system
    )
    assert(none.isLeft)
    assert(none.left.toOption.get.contains("SCHOLARCHAIN_API_KEY"))
    val placeholder = Map("SCHOLARCHAIN_API_KEY" -> "CHANGE_ME").get
    assert(
      ApiKeySources
        .fromConfig(auth, placeholder, _ => Left("unused"), scholarchain.storage.Clock.system)
        .isLeft
    )
    val set = ApiKeySources.fromConfig(
      auth,
      Map("SCHOLARCHAIN_API_KEY" -> ApiKeyValue).get,
      _ => Left("unused"),
      scholarchain.storage.Clock.system
    )
    assertEquals(set.map(_.kind), Right("environment"))
    val arn    = "arn:aws:secretsmanager:us-east-2:000000000000:secret:services-key-AbCdEf"
    val failed = ApiKeySources.fromConfig(
      auth.copy(apiKeySecretArn = Some(arn)),
      _ => None,
      _ => Left("AccessDenied"),
      scholarchain.storage.Clock.system
    )
    assert(failed.isLeft, "an unreadable secret is refused at startup")
    assert(!failed.left.toOption.get.contains(arn))
  }

  test("Secrets Manager source: read once per TTL, last good key kept on a failed refresh") {
    val calls                         = AtomicInteger(0)
    var value: Either[String, String] = Right(ApiKeyValue)
    val clock                         = TestClock(1000L)
    val src = SecretsManagerKeySource("arn:x", 500L, _ => { calls.incrementAndGet(); value }, clock)
    val auth = Authenticator(KeyHeader, src)
    val req  = request("GET", "/v1/jobs/j")
    assertEquals(auth.check(req), AuthOutcome.Allowed)
    assertEquals(auth.check(req), AuthOutcome.Allowed)
    assertEquals(calls.get(), 1, "cached within the TTL")
    clock.advance(600L)
    value = Left("Throttling")
    assertEquals(auth.check(req), AuthOutcome.Allowed, "the last good key stays in use")
    assertEquals(calls.get(), 2)
    clock.advance(600L)
    value = Right("rotated-key")
    assertEquals(auth.check(req), AuthOutcome.Denied, "the rotated key replaces the old one")
    val empty = SecretsManagerKeySource("arn:x", 500L, _ => Left("AccessDenied"), clock)
    assertEquals(Authenticator(KeyHeader, empty).check(req), AuthOutcome.Unavailable)
    assertEquals(src.toString.contains(ApiKeyValue), false)
    assertEquals(KeyDigest.of(ApiKeyValue).toString, "KeyDigest(<redacted>)")
  }
