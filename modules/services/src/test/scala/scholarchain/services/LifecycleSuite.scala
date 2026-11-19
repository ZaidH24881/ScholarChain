package scholarchain.services

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.time.Duration
import TestSupport.*

// The full query-to-evidence lifecycle through the real routes on a real loopback server, with the
// fixture graph, the production rag workflow, and the deterministic stub LLM.
class LifecycleSuite extends munit.FunSuite:
  private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()

  private def send(b: HttpRequest.Builder): HttpResponse[String] =
    client.send(b.timeout(Duration.ofSeconds(20)).build(), HttpResponse.BodyHandlers.ofString())

  private def get(base: String, path: String, key: Boolean = true) =
    val b = HttpRequest.newBuilder(URI.create(base + path)).GET()
    send(if key then b.header(KeyHeader, ApiKeyValue) else b)

  test("full query-to-evidence lifecycle: POST /v1/query, every evidence item, then explain") {
    val h      = harness()
    val server = HttpServer.start(h.app, "127.0.0.1", 0, 4, baseConfig.services.http.maxBodyBytes)
    try
      val base = s"http://127.0.0.1:${server.port}"
      assertEquals(get(base, "/healthz", key = false).statusCode(), 200)
      assertEquals(get(base, "/readyz", key = false).statusCode(), 200)
      val post = send(
        HttpRequest
          .newBuilder(URI.create(base + "/v1/query"))
          .header(KeyHeader, ApiKeyValue)
          .header("Content-Type", "application/json")
          .header("Idempotency-Key", "lifecycle-1")
          .header("X-Request-Id", "lifecycle-req")
          .POST(HttpRequest.BodyPublishers.ofString(queryBody("sync")))
      )
      assertEquals(post.statusCode(), 200, post.body())
      assertEquals(post.headers().firstValue("X-Request-Id").orElse(""), "lifecycle-req")
      assert(post.headers().firstValue("Content-Type").orElse("").startsWith("application/json"))
      val answer = ujson.read(post.body())
      assertEquals(answer("verificationStatus").str, "VERIFIED")
      val ids = answer("evidenceIds").arr.map(_.str).toVector
      assert(ids.nonEmpty)
      // every cited evidence ID of every claim is in the answer and resolves through the route
      val cited = answer("answer")("claims").arr.flatMap(_("evidenceIds").arr.map(_.str)).toSet
      assert(cited.nonEmpty && cited.subsetOf(ids.toSet), (cited, ids))
      ids.foreach { id =>
        val e = get(base, s"/v1/evidence/$id")
        assertEquals(e.statusCode(), 200, e.body())
        val js = ujson.read(e.body())
        assertEquals(js("evidenceId").str, id)
        assertEquals(js("queryId").str, answer("queryId").str)
        assertEquals(js("provenance")("runId").str, Fx.Run)
      }
      val ex = get(base, s"/v1/explain/${answer("queryId").str}")
      assertEquals(ex.statusCode(), 200, ex.body())
      val explain = ujson.read(ex.body())
      assertEquals(explain("evidenceIds").arr.map(_.str).toVector, ids)
      assertEquals(explain("verification")("answerStatus").str, "VERIFIED")
      assertEquals(explain("plan")("operation").str, "RESEARCHER_PROFILE")
      // the job behind the synchronous answer is recorded, and the result link serves the answer
      val job = ujson.read(get(base, answer("links")("job").str).body())
      assertEquals(job("state").str, "SUCCEEDED")
      val res = get(base, job("links")("result").str)
      assertEquals(ujson.read(res.body())("queryId").str, answer("queryId").str)
      // unauthenticated access to the same answer is refused
      assertEquals(
        get(base, s"/v1/explain/${answer("queryId").str}", key = false).statusCode(),
        401
      )
      // an oversized body is refused by the transport bound
      val big = send(
        HttpRequest
          .newBuilder(URI.create(base + "/v1/query"))
          .header(KeyHeader, ApiKeyValue)
          .header("Content-Type", "application/json")
          .POST(
            HttpRequest.BodyPublishers
              .ofString("x" * (baseConfig.services.http.maxBodyBytes.toInt + 1))
          )
      )
      assertEquals(big.statusCode(), 413)
      assertEquals(ujson.read(big.body())("error")("code").str, "PAYLOAD_TOO_LARGE")
      // an unknown path through the transport is the typed 404 with IDs
      val nf = get(base, "/v2/query", key = false)
      assertEquals(nf.statusCode(), 404)
      assert(ujson.read(nf.body())("error")("traceId").str.nonEmpty)
      // other methods also reach the typed pipeline (405 with Allow and the request IDs)
      val del = send(HttpRequest.newBuilder(URI.create(base + "/healthz")).DELETE())
      assertEquals(del.statusCode(), 405)
      assertEquals(ujson.read(del.body())("error")("code").str, "METHOD_NOT_ALLOWED")
      val options = HttpRequest
        .newBuilder(URI.create(base + "/healthz"))
        .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
      val opt = send(options)
      assertEquals(opt.statusCode(), 405)
      assert(opt.headers().firstValue("X-Request-Id").isPresent)
    finally
      server.stop()
      h.close()
  }
