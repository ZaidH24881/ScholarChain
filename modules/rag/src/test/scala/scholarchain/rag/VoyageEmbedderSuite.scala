package scholarchain.rag

import scholarchain.rag.embedding.*
import scholarchain.storage.*
import RagTestSupport.*

class VoyageEmbedderSuite extends munit.FunSuite:

  private val cfg       = ragConfig
  private val spec      = EmbeddingModelSpec.voyage(cfg.voyage)
  private val estimator = Utf8UpperBoundEstimator(cfg.embedding.perTextOverheadTokens)
  private val Secret    = "vk-TEST-not-a-real-key-7f3a"
  private val env: String => Option[String] = Map(cfg.voyage.apiKeyEnv -> Secret).get

  private def embedder(stub: VoyageStub, time: FakeTime = FakeTime(0)): VoyageEmbedder =
    ok(VoyageEmbedder.create(spec, cfg.voyage, env, estimator, time, stub))

  private def leaks(s: String): Boolean = s.contains(Secret)

  test("the request is exactly the V2 body, sent to the V1 endpoint with a bearer key") {
    val stub = VoyageStub()
    val e    = embedder(stub)
    assert(e.embedBatch(Vector("alpha", "beta \"quoted\""), EmbeddingInputType.Document).isRight)
    val (uri, headers, body) = stub.requests.head
    assertEquals(uri, "https://api.voyageai.com/v1/embeddings")
    assertEquals(headers.toMap.get("Authorization"), Some(s"Bearer $Secret"))
    assertEquals(headers.toMap.get("Content-Type"), Some("application/json"))
    assertEquals(
      ujson.read(body),
      ujson.Obj(
        "input"            -> ujson.Arr("alpha", "beta \"quoted\""),
        "model"            -> "voyage-4-lite",
        "input_type"       -> "document",
        "truncation"       -> false,
        "output_dimension" -> 1024,
        "output_dtype"     -> "float"
      )
    )
    assert(e.embedQuery("who wrote it").isRight)
    assertEquals(ujson.read(stub.requests(1)._3)("input_type").str, "query")
  }

  test("results are mapped back by index; usage.total_tokens is recorded per call") {
    val stub  = VoyageStub()
    val e     = embedder(stub)
    val texts = Vector("first text", "second text here", "third")
    val r     = e.embedBatch(texts, EmbeddingInputType.Document).toOption.get
    // the stub lists the data in reverse order; the adapter restores input order
    assertEquals(r.vectors, texts.map(BagOfWords.vector(_, 1024)))
    assertEquals(r.reportedTokens, Some(6L))
    assertEquals(
      e.calls.map(c => (c.texts, c.status, c.reportedTokens, c.outcome)),
      Vector((3, 200, Some(6L), "ok"))
    )
  }

  test("a wrong count, a repeated index, a wrong dimension, or another model is refused") {
    def reply(f: ujson.Value => ujson.Value) = VoyageStub(reply = Some(body =>
      val good = ujson.read(VoyageStub.answer(body, None).body)
      Right(HttpReply(200, ujson.write(f(good))))
    ))
    val dropOne = reply { js => js("data") = ujson.Arr.from(js("data").arr.drop(1)); js }
    val repeat  = reply { js => js("data").arr.foreach(_("index") = 0); js }
    val narrow  = reply { js =>
      js("data").arr.foreach(d => d("embedding") = ujson.Arr.from(d("embedding").arr.take(512))); js
    }
    val other = reply { js => js("model") = "voyage-4"; js }
    for (stub, word) <- Vector(
        dropOne -> "embeddings for",
        repeat  -> "index",
        narrow  -> "output_dimension",
        other   -> "model"
      )
    do
      val got = embedder(stub).embedBatch(Vector("a", "b"), EmbeddingInputType.Document)
      got match
        case Left(err: StorageError.Unexpected) =>
          assert(err.message.contains(word), err.message)
          assert(!err.retryable)
        case otherResult => fail(s"expected a refusal, got $otherResult")
  }

  test("429 and 500 are retryable; 400 with detail is final; a timeout is retryable") {
    def status(s: Int, body: String) = VoyageStub(reply = Some(_ => Right(HttpReply(s, body))))
    val r429                         = embedder(status(429, """{"detail":"rate limited"}"""))
      .embedBatch(Vector("a"), EmbeddingInputType.Document)
    assert(
      r429.left.exists(e => e.isInstanceOf[StorageError.Throttled] && e.retryable),
      r429.toString
    )
    val r500 = embedder(status(500, "oops")).embedBatch(Vector("a"), EmbeddingInputType.Document)
    assert(
      r500.left.exists(e => e.isInstanceOf[StorageError.ServerError] && e.retryable),
      r500.toString
    )
    val r400 = embedder(status(400, """{"detail":"input too long and truncation is false"}"""))
      .embedBatch(Vector("a"), EmbeddingInputType.Document)
    r400 match
      case Left(e: StorageError.ValidationFailed) =>
        assert(!e.retryable)
        assert(e.message.contains("input too long"), e.message)
      case other => fail(other.toString)
    val timeout =
      VoyageStub(reply = Some(_ => Left(TransportFailure.TimedOut("HttpTimeoutException"))))
    val rt = embedder(timeout).embedBatch(Vector("a"), EmbeddingInputType.Document)
    assert(rt.left.exists(e => e.isInstanceOf[StorageError.Timeout] && e.retryable), rt.toString)
    val io = VoyageStub(reply = Some(_ => Left(TransportFailure.Io("ConnectException"))))
    assert(
      embedder(io).embedBatch(Vector("a"), EmbeddingInputType.Document).left.exists(_.retryable)
    )
  }

  test("the key never appears in an error, a call record, or a string form, even when echoed") {
    val echo =
      VoyageStub(reply = Some(_ => Right(HttpReply(401, s"""{"detail":"bad key $Secret"}"""))))
    val e   = embedder(echo)
    val got = e.embedBatch(Vector("a"), EmbeddingInputType.Document)
    assert(got.left.exists(_.isInstanceOf[StorageError.AccessDenied]))
    assert(!leaks(got.left.toOption.get.message), got.toString)
    assert(got.left.toOption.get.message.contains(ApiKey.Redacted))
    assert(!e.calls.exists(c => leaks(c.toString)), e.calls.toString)
    assert(!leaks(e.toString))
    assert(!leaks(ApiKey.forTesting(Secret).toString))
    val malformed = VoyageStub(reply = Some(_ => Right(HttpReply(200, s"""{"data":"$Secret"}"""))))
    val m         = embedder(malformed).embedBatch(Vector("a"), EmbeddingInputType.Document)
    assert(m.isLeft && !leaks(m.toString))
  }

  test(
    "a missing or blank key refuses before any transport is built; oversized batches are refused"
  ) {
    var built                 = 0
    def make(): HttpTransport =
      built += 1
      VoyageStub()
    for e <- Vector[String => Option[String]](_ => None, Map(cfg.voyage.apiKeyEnv -> "  ").get) do
      val r = VoyageEmbedder.create(spec, cfg.voyage, e, estimator, FakeTime(0), make())
      assert(r.left.exists(_.contains(cfg.voyage.apiKeyEnv)), r.toString)
    assertEquals(built, 0)
    val stub = VoyageStub()
    val e    = embedder(stub)
    val many =
      e.embedBatch(Vector.fill(cfg.voyage.maxTextsPerCall + 1)("x"), EmbeddingInputType.Document)
    assert(many.left.exists(m => m.message.contains("V2") && !m.retryable))
    val huge = e.embedBatch(Vector.fill(40)("y" * 30000), EmbeddingInputType.Document)
    assert(huge.left.exists(_.message.contains("V3")))
    assertEquals(stub.requests.size, 0)
  }

  test(
    "wire logging is detected from system properties and JVM option variables, naming no value"
  ) {
    val none = WireLogGuard.problems(_ => None, _ => None)
    assertEquals(none, Vector.empty)
    val props = WireLogGuard.problems(_ => None, Map("jdk.httpclient.HttpClient.log" -> "all").get)
    assertEquals(props, Vector("system property jdk.httpclient.HttpClient.log is set"))
    val env =
      WireLogGuard.problems(Map("JAVA_TOOL_OPTIONS" -> "-Djavax.net.debug=all").get, _ => None)
    assertEquals(env, Vector("environment variable JAVA_TOOL_OPTIONS sets a wire-logging property"))
  }

  test("Titan: one text per call, the isolated request codec, and mapped errors") {
    val titanCfg = cfg.titan
    val tspec    = EmbeddingModelSpec.titan(titanCfg)
    val bodies   = scala.collection.mutable.ArrayBuffer.empty[(String, String)]
    var answer: Either[StorageError, String] =
      Right(
        ujson.write(
          ujson.Obj(
            "embedding"           -> ujson.Arr.from(Vector.fill(1024)(ujson.Num(0.5))),
            "inputTextTokenCount" -> 3
          )
        )
      )
    val invoker = new TitanInvoker:
      def invoke(modelId: String, body: String) =
        bodies += ((modelId, body))
        answer
    val t = TitanEmbedder(tspec, titanCfg, invoker, estimator)
    val r = t.embedBatch(Vector("hello"), EmbeddingInputType.Document).toOption.get
    assertEquals((r.vectors.head.size, r.reportedTokens), (1024, Some(3L)))
    assertEquals(bodies.head._1, "amazon.titan-embed-text-v2:0")
    assertEquals(
      ujson.read(bodies.head._2),
      ujson.Obj("inputText" -> "hello", "dimensions" -> 1024, "normalize" -> true)
    )
    assert(
      t.embedBatch(Vector("a", "b"), EmbeddingInputType.Document)
        .left
        .exists(_.message.contains("T5"))
    )
    answer = Left(ErrorClassifier.embedding(429, "ThrottlingException", "slow down"))
    assert(t.embedBatch(Vector("a"), EmbeddingInputType.Document).left.exists(_.retryable))
    answer = Right("""{"embedding":[1,2]}""")
    assert(
      t.embedBatch(Vector("a"), EmbeddingInputType.Document)
        .left
        .exists(_.message.contains("dimensions"))
    )
    assertEquals(bodies.size, 3)
  }
