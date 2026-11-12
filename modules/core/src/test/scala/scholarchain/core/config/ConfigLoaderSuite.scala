package scholarchain.core.config

import java.nio.file.{Files, Path}
import scholarchain.core.{QueryBounds, YearWindow}

class ConfigLoaderSuite extends munit.FunSuite:

  /** Synthetic placeholder values for every required key. Never real resources. */
  private val required: Map[String, String] = Map(
    "SCHOLARCHAIN_ENVIRONMENT"           -> "dev",
    "SCHOLARCHAIN_AWS_REGION"            -> "us-east-1",
    "SCHOLARCHAIN_AWS_ACCOUNT_ID"        -> "000000000000",
    "SCHOLARCHAIN_RAW_BUCKET"            -> "example-raw",
    "SCHOLARCHAIN_CURATED_BUCKET"        -> "example-curated",
    "SCHOLARCHAIN_GRAPH_BUCKET"          -> "example-graph",
    "SCHOLARCHAIN_RAG_BUCKET"            -> "example-rag",
    "SCHOLARCHAIN_NEPTUNE_ENDPOINT"      -> "neptune.example.invalid",
    "SCHOLARCHAIN_DYNAMODB_TABLE_PREFIX" -> "example-",
    "SCHOLARCHAIN_VECTOR_BUCKET"         -> "example-vectors",
    "SCHOLARCHAIN_EMBEDDING_MODEL_ID"    -> "example-embedding-model",
    "SCHOLARCHAIN_SYNTHESIS_MODEL_ID"    -> "example-synthesis-model",
    "SCHOLARCHAIN_VERIFICATION_MODEL_ID" -> "example-verification-model"
  )

  private def tempConf(body: String): Path =
    val f = Files.createTempFile("scholarchain-config-test", ".conf")
    f.toFile.deleteOnExit()
    Files.writeString(f, body)

  private def errorsOf(env: Map[String, String]): Vector[ConfigError] =
    ConfigLoader.load(env).left.toOption.getOrElse(fail("expected configuration errors"))

  private def loaded(env: Map[String, String]): ScholarChainConfig =
    ConfigLoader.load(env).fold(e => fail(s"unexpected errors: $e"), identity)

  test("packaged defaults plus required environment values load") {
    val c = loaded(required)
    assertEquals(c.configVersion, 1)
    assertEquals(c.storage.rawBucket, "example-raw")
    assertEquals(c.entityResolution.acceptThreshold, 0.93)
    assertEquals(c.graph.window(c.graph.defaultWindow), Some(YearWindow(2015, 2026)))
    assertEquals(c.retrieval.maxBounds, QueryBounds(100, 50, 6))
    assertEquals(c.secrets.externalApiKeySecretArn, None)
  }

  test("precedence: environment > external file > packaged defaults") {
    val file = tempConf(
      """retrieval { graph-limit = 40, vector-limit = 20 }
        |storage { raw-bucket = "file-raw" }
        |""".stripMargin
    )
    val env = required - "SCHOLARCHAIN_RAW_BUCKET" +
      ("SCHOLARCHAIN_CONFIG_FILE" -> file.toString) + ("SCHOLARCHAIN_GRAPH_LIMIT" -> "25")
    val c = loaded(env)
    assertEquals(c.retrieval.graphLimit, 25)      // env beats file
    assertEquals(c.retrieval.vectorLimit, 20)     // file beats defaults
    assertEquals(c.retrieval.maxPathDepth, 6)     // defaults when nothing overrides
    assertEquals(c.storage.rawBucket, "file-raw") // required value supplied by the file
    assertEquals(
      loaded(env + ("SCHOLARCHAIN_RAW_BUCKET" -> "env-raw")).storage.rawBucket,
      "env-raw"
    )
  }

  test("with an empty injected environment, every required key is reported at once") {
    val errs = errorsOf(Map.empty)
    assertEquals(errs.map(_.path).toSet, ConfigLoader.RequiredKeys.toSet)
  }

  test("a missing required value gives an actionable error naming the variable") {
    val errs = errorsOf(required - "SCHOLARCHAIN_GRAPH_BUCKET")
    assertEquals(errs.map(_.path), Vector("storage.graph-bucket"))
    val msg = errs.head.message
    assert(msg.contains("Missing required configuration 'storage.graph-bucket'"), msg)
    assert(msg.contains("SCHOLARCHAIN_GRAPH_BUCKET"), msg)
    assert(msg.contains("SCHOLARCHAIN_CONFIG_FILE"), msg)
  }

  test("blank and CHANGE_ME placeholder values count as missing") {
    assertEquals(
      errorsOf(required + ("SCHOLARCHAIN_RAW_BUCKET" -> "  ")).map(_.path),
      Vector("storage.raw-bucket")
    )
    val file = tempConf("models { synthesis-model-id = \"CHANGE_ME\" }")
    val errs = errorsOf(
      required - "SCHOLARCHAIN_SYNTHESIS_MODEL_ID" + ("SCHOLARCHAIN_CONFIG_FILE" -> file.toString)
    )
    assertEquals(errs.map(_.path), Vector("models.synthesis-model-id"))
  }

  test("packaged defaults hold no bucket, endpoint, Region, account, or model values") {
    val text = new String(
      getClass.getResourceAsStream("/" + ConfigLoader.DefaultsResource).readAllBytes(),
      "UTF-8"
    )
    val active = text.linesIterator.map(_.trim).filterNot(l => l.startsWith("#") || l.isEmpty).toSeq
    Seq("bucket", "endpoint", "region", "account-id", "model-id", "arn").foreach { k =>
      assert(!active.exists(_.startsWith(k)), s"packaged defaults must not set $k")
    }
    assert(active.contains("config-version = 1"))
  }

  test("out-of-range thresholds are rejected") {
    val errs = errorsOf(required + ("SCHOLARCHAIN_ER_ACCEPT_THRESHOLD" -> "1.5"))
    assert(errs.exists(_.path == "entity-resolution.accept-threshold"), errs)
    val nan = errorsOf(required + ("SCHOLARCHAIN_ER_REJECT_THRESHOLD" -> "NaN"))
    assert(nan.nonEmpty)
  }

  test("threshold ordering is enforced") {
    val errs = errorsOf(
      required + ("SCHOLARCHAIN_ER_REJECT_THRESHOLD" -> "0.95")
    )
    assert(errs.exists(_.message.contains("must be below accept-threshold")), errs)
    val band = errorsOf(required + ("SCHOLARCHAIN_ER_LLM_BAND_MIN" -> "0.2"))
    assert(band.exists(_.message.contains("reject-threshold <= llm-band-min")), band)
  }

  test("an inverted graph window is rejected") {
    val file = tempConf(
      """graph { windows = [ { name = "bad", start-year = 2026, end-year = 2015 } ], default-window = "bad" }"""
    )
    val errs = errorsOf(required + ("SCHOLARCHAIN_CONFIG_FILE" -> file.toString))
    assertEquals(errs.map(_.path), Vector("graph.windows[0]"))
    assert(errs.head.message.contains("start year 2026 exceeds end year 2015"))
  }

  test("a default window that names no window is rejected") {
    val errs = errorsOf(required + ("SCHOLARCHAIN_GRAPH_DEFAULT_WINDOW" -> "1999-2000"))
    assertEquals(errs.map(_.path), Vector("graph.default-window"))
  }

  test("an unsupported config-version is rejected") {
    val file = tempConf("config-version = 2")
    val errs = errorsOf(required + ("SCHOLARCHAIN_CONFIG_FILE" -> file.toString))
    assertEquals(errs.map(_.path), Vector("config-version"))
    assert(errs.head.message.contains("Unsupported config-version 2"))
  }

  test("an unreadable external file is reported, not ignored") {
    val errs = errorsOf(required + ("SCHOLARCHAIN_CONFIG_FILE" -> "/nonexistent/scholarchain.conf"))
    assertEquals(errs.map(_.path), Vector("SCHOLARCHAIN_CONFIG_FILE"))
  }

  test("format checks on required values") {
    val errs = errorsOf(
      required ++ Map(
        "SCHOLARCHAIN_AWS_ACCOUNT_ID" -> "1234",
        "SCHOLARCHAIN_RAW_BUCKET"     -> "Bad_Bucket",
        "SCHOLARCHAIN_AWS_REGION"     -> "nowhere"
      )
    )
    assertEquals(errs.map(_.path).toSet, Set("aws.account-id", "storage.raw-bucket", "aws.region"))
  }

  test("OpenSearch endpoint is required only when OpenSearch is enabled") {
    val errs = errorsOf(required + ("SCHOLARCHAIN_OPENSEARCH_ENABLED" -> "true"))
    assertEquals(errs.map(_.path), Vector("opensearch.endpoint"))
    val ok = loaded(
      required + ("SCHOLARCHAIN_OPENSEARCH_ENABLED" -> "true") +
        ("SCHOLARCHAIN_OPENSEARCH_ENDPOINT"         -> "search.example.invalid")
    )
    assertEquals(ok.openSearch.endpoint, Some("search.example.invalid"))
  }

  test("secrets are carried only as Secrets Manager ARNs") {
    val arn = "arn:aws:secretsmanager:us-east-1:000000000000:secret:example-AbCdEf"
    assertEquals(
      loaded(
        required + ("SCHOLARCHAIN_EXTERNAL_API_KEY_SECRET_ARN" -> arn)
      ).secrets.externalApiKeySecretArn,
      Some(arn)
    )
    val errs =
      errorsOf(required + ("SCHOLARCHAIN_EXTERNAL_API_KEY_SECRET_ARN" -> "plain-secret-value"))
    assertEquals(errs.map(_.path), Vector("secrets.external-api-key-secret-arn"))
    assert(!errs.head.message.contains("plain-secret-value"), errs.head.message)
  }

  test("every environment binding targets a distinct key, and every required key is bindable") {
    val paths = ConfigLoader.EnvBindings.map(_._2)
    assertEquals(paths.distinct.size, paths.size)
    assertEquals(ConfigLoader.EnvBindings.map(_._1).distinct.size, paths.size)
    ConfigLoader.RequiredKeys.foreach(k => assert(paths.contains(k), k))
  }
