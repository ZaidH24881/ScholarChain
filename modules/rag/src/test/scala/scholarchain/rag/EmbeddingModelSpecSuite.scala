package scholarchain.rag

import com.typesafe.config.ConfigFactory
import scholarchain.core.*
import scholarchain.rag.config.RagConfig
import scholarchain.rag.embedding.*
import scholarchain.rag.ingest.{CostEstimate, LocalSettings}
import scholarchain.storage.*
import RagTestSupport.*

class EmbeddingModelSpecSuite extends munit.FunSuite:

  private val cfg  = ragConfig
  private val spec = EmbeddingModelSpec.voyage(cfg.voyage)

  test(
    "the packaged configuration pins voyage-4-lite at 1024 float dimensions, documents and queries"
  ) {
    assertEquals(
      spec,
      EmbeddingModelSpec(
        "voyage",
        "voyage-4-lite",
        1024,
        "float",
        "document",
        "query",
        false,
        Map.empty
      )
    )
    assertEquals(EmbeddingModelSpec.errors(spec), Vector.empty)
    assert(spec.versionToken.matches("^ems1-[0-9a-f]{16}$"), spec.versionToken)
    assertEquals(
      spec.storageModel,
      EmbeddingModel("voyage", "voyage-4-lite", spec.versionToken, 1024)
    )
    assertEquals(spec.wireInputType(EmbeddingInputType.Document), "document")
    assertEquals(spec.wireInputType(EmbeddingInputType.Query), "query")
  }

  test("a change to any spec field changes the version token and so the cache key (re-embedding)") {
    val variants = Vector(
      spec.copy(provider = "voyage2"),
      spec.copy(modelId = "voyage-4"),
      spec.copy(outputDimension = 512),
      spec.copy(outputDtype = "int8"),
      spec.copy(documentInputType = "query"),
      spec.copy(queryInputType = "document"),
      spec.copy(truncation = true),
      spec.copy(options = Map("x" -> "y"))
    )
    val tokens = variants.map(_.versionToken)
    assertEquals(tokens.distinct.size, variants.size)
    assert(!tokens.contains(spec.versionToken))
    assertEquals(EmbeddingModelSpec.voyage(cfg.voyage).versionToken, spec.versionToken) // stable
    val hash = StableHash.contentHash("text")
    val keys = (spec +: variants).map(s =>
      EmbeddingCacheKey(hash, s.storageModel, EmbeddingInputType.Document).id
    )
    assertEquals(keys.distinct.size, keys.size)
    assert(EmbeddingModelSpec.errors(spec.copy(truncation = true)).exists(_.contains("truncation")))
    assert(EmbeddingModelSpec.errors(spec.copy(outputDtype = "int8")).exists(_.contains("float")))
  }

  test("Titan V2 is a configured alternative with its own token; it needs a configured Region") {
    val titan = EmbeddingModelSpec.titan(cfg.titan)
    assertEquals(
      (titan.provider, titan.modelId, titan.outputDimension),
      ("bedrock-titan", "amazon.titan-embed-text-v2:0", 1024)
    )
    assertNotEquals(titan.versionToken, spec.versionToken)
    assertEquals(cfg.titan.region, None)
    assert(
      TitanEmbedder
        .create(titan, cfg.titan, Utf8UpperBoundEstimator(0))
        .left
        .exists(_.contains("region"))
    )
    // the Voyage batch bounds do not fit Titan's one text per call
    val t  = cfg.copy(embedding = cfg.embedding.copy(provider = RagConfig.BedrockTitan))
    val vs = ok(LocalSettings.vectors(t.vectors, titan).left.map(_.mkString))
    assert(
      LocalSettings
        .embedding(vs, t, 10, 1000L)
        .left
        .exists(_.exists(_.contains("max-texts-per-batch")))
    )
  }

  test("configuration has no code defaults: a missing key is reported with its path") {
    val packaged = ConfigFactory.parseResources(RagConfig.Resource)
    val missing  = packaged.withoutPath("scholarchain-rag.embedding.voyage.model-id")
    val errs     = RagConfig.fromConfig(missing.resolve()).left.getOrElse(Vector.empty)
    assert(errs.exists(_.contains("embedding.voyage.model-id")), errs.toString)
    val bad = ConfigFactory
      .parseString("scholarchain-rag.embedding.voyage.max-texts-per-call = 5000")
      .withFallback(packaged)
    assert(RagConfig.fromConfig(bad.resolve()).left.exists(_.exists(_.contains("V2"))))
  }

  test(
    "the token estimate is an upper bound: UTF-8 bytes of the text or its NFKC form, plus overhead"
  ) {
    val est = Utf8UpperBoundEstimator(64)
    assertEquals(est.estimatorId, "utf8-nfkc-bytes-plus-64-v1")
    assertEquals(est.estimateTokens("abc"), 3 + 64)
    assertEquals(est.estimateTokens("é"), 2 + 64) // two UTF-8 bytes
    assert(est.estimateTokens("ﷺ") > 3 + 64)      // NFKC expands one character
    resource("fixtures/phase8-units.jsonl").split("\n").filter(_.nonEmpty).foreach { l =>
      val text = ok(Json.decode[SemanticSummary](l)).text
      // a byte-level tokenizer emits at most one content token per byte
      assert(est.estimateTokens(text) >= text.getBytes("UTF-8").length + 64)
      assert(est.estimateTokens(text) < 32000) // V4
    }
  }

  test("the worst-case cost uses the configured price, with and without the free allowance") {
    assertEquals(cfg.cost.usdPerMillionTokens, BigDecimal("0.02"))
    assertEquals(cfg.cost.freeAllowanceTokens, 200000000L)
    val small = CostEstimate.of(1000000L, cfg.cost)
    assertEquals(
      (small.usdWithoutAllowance, small.usdWithAllowance),
      (BigDecimal("0.02"), BigDecimal(0))
    )
    val big = CostEstimate.of(250000000L, cfg.cost)
    assertEquals((big.usdWithoutAllowance, big.usdWithAllowance), (BigDecimal(5), BigDecimal(1)))
  }
