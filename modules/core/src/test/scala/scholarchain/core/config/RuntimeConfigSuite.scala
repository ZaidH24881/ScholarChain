package scholarchain.core.config

import java.nio.file.{Files, Path}
import scholarchain.core.EdgeType

/**
 * Phase 10 work order 01: the Phase 7 and Phase 9 carry-over keys and the `services` section, read
 * by `ConfigLoader.loadRuntime`. Every value here is synthetic; no real resource is named.
 */
class RuntimeConfigSuite extends munit.FunSuite:

  private val required: Map[String, String] = Map(
    "SCHOLARCHAIN_ENVIRONMENT"           -> "dev",
    "SCHOLARCHAIN_AWS_REGION"            -> "us-east-2",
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

  private val runtimeRequired: Map[String, String] = required ++ Map(
    "SCHOLARCHAIN_REPORTS_BUCKET"          -> "example-reports",
    "SCHOLARCHAIN_LOGS_BUCKET"             -> "example-logs",
    "SCHOLARCHAIN_EMBEDDING_MODEL_VERSION" -> "example-embedding-v1",
    "SCHOLARCHAIN_EMBEDDING_PROVIDER"      -> "example-provider"
  )

  private def tempConf(body: String): Path =
    val f = Files.createTempFile("scholarchain-runtime-config-test", ".conf")
    f.toFile.deleteOnExit()
    Files.writeString(f, body)

  private def withFile(body: String): Map[String, String] =
    runtimeRequired + ("SCHOLARCHAIN_CONFIG_FILE" -> tempConf(body).toString)

  private def loaded(env: Map[String, String]): ScholarChainRuntimeConfig =
    ConfigLoader.loadRuntime(env).fold(e => fail(s"unexpected errors: $e"), identity)

  private def errorsOf(env: Map[String, String]): Vector[ConfigError] =
    ConfigLoader.loadRuntime(env).left.toOption.getOrElse(fail("expected configuration errors"))

  /** The single error of `env`, which must be on `path` and mention every `fragments` entry. */
  private def assertOnly(env: Map[String, String], path: String, fragments: String*): ConfigError =
    val errs = errorsOf(env)
    assertEquals(errs.map(_.path), Vector(path), errs)
    fragments.foreach(f => assert(errs.head.message.contains(f), errs.head.message))
    errs.head

  // ---- Defaults ---------------------------------------------------------------------------------

  test("Phase 7 storage keys (work order 04): packaged defaults load") {
    val c = loaded(runtimeRequired)
    assertEquals(
      c.storage,
      StorageRuntimeConfig(
        "semantic-context/",
        "example-reports",
        "reports/",
        "example-logs",
        "logs/",
        S3ClientConfig(2048, 1000),
        AwsClientConfig(None, 10000L, 10000L, 10000L, 10000L),
        StorageRetryConfig(5, 1000L, 20000L, 120000L)
      )
    )
    assertEquals(c.dynamoDb, DynamoDbRuntimeConfig(25, 100, 409600L, 0, 3600L, 7200L, ""))
  }

  // ---- Phase 15 work order 06 ---------------------------------------------------------------------

  test("P15: dynamodb.index-prefix loads from a file and the environment; empty is allowed") {
    val d    = loaded(runtimeRequired).dynamoDb
    val file = withFile("dynamodb.index-prefix = \"file-\"")
    assertEquals(loaded(file).dynamoDb, d.copy(indexPrefix = "file-"))
    assertEquals(
      loaded(file + ("SCHOLARCHAIN_DYNAMODB_INDEX_PREFIX" -> "Ix_1.a-")).dynamoDb,
      d.copy(indexPrefix = "Ix_1.a-")
    )
    assertEquals(
      loaded(runtimeRequired + ("SCHOLARCHAIN_DYNAMODB_INDEX_PREFIX" -> " ")).dynamoDb,
      d
    )
  }

  test("P15: dynamodb.index-prefix refuses characters DynamoDB names cannot hold") {
    Seq("a b", "a/", "idx:", "é").foreach { v =>
      assertOnly(
        runtimeRequired + ("SCHOLARCHAIN_DYNAMODB_INDEX_PREFIX" -> v),
        "dynamodb.index-prefix",
        "A-Z a-z 0-9 _ - .",
        s"'$v'"
      )
    }
    assertOnly(
      runtimeRequired + ("SCHOLARCHAIN_DYNAMODB_INDEX_PREFIX" -> "CHANGE_ME"),
      "dynamodb.index-prefix",
      "CHANGE_ME"
    )
  }

  test("P15: the Neptune loader poll keys load from the environment with their existing bounds") {
    val base = loaded(runtimeRequired).neptuneLoader
    val c    = loaded(
      runtimeRequired ++ Map(
        "SCHOLARCHAIN_NEPTUNE_LOADER_POLL_INTERVAL_MS" -> "5000",
        "SCHOLARCHAIN_NEPTUNE_LOADER_MAX_STATUS_POLLS" -> "360"
      )
    )
    assertEquals(
      c.neptuneLoader,
      base.copy(statusPollIntervalMs = 5000L, maxStatusPolls = 360)
    )
    assertOnly(
      runtimeRequired + ("SCHOLARCHAIN_NEPTUNE_LOADER_POLL_INTERVAL_MS" -> "-1"),
      "neptune.loader.status-poll-interval-ms"
    )
    Seq("0", "10001").foreach { v =>
      assertOnly(
        runtimeRequired + ("SCHOLARCHAIN_NEPTUNE_LOADER_MAX_STATUS_POLLS" -> v),
        "neptune.loader.max-status-polls",
        "[1, 10000]"
      )
    }
  }

  test("Phase 7 graph and vector keys (work order 05): packaged defaults load") {
    val c = loaded(runtimeRequired)
    assertEquals(
      c.neptuneLoader,
      NeptuneLoaderConfig(None, true, "MEDIUM", true, 64, 50, 0L, 5)
    )
    assertEquals(
      c.s3Vectors,
      S3VectorsRuntimeConfig(1024, "cosine", 500, 20000000L, 100, 200L, 2048, 10, 100, 100, 10)
    )
    assertEquals(c.embedding, EmbeddingModelConfig("example-provider", "example-embedding-v1"))
  }

  test("Phase 9 read keys: packaged defaults load") {
    assertEquals(loaded(runtimeRequired).reads, RuntimeReadLimits(5, 5, 10, 50, 20))
  }

  test("services section: packaged defaults load") {
    val s = loaded(runtimeRequired).services
    assertEquals(s.role, ServiceRole.All)
    assertEquals(s.http, HttpConfig("0.0.0.0", 8080, 65536L, 16, 10000L))
    assertEquals(s.auth, AuthConfig("X-Api-Key", "SCHOLARCHAIN_API_KEY", None, 300000L))
    assertEquals(s.query, QueryServiceConfig(1000, 100, 2, 3600L, 86400L, 100))
    assertEquals(
      s.graph,
      GraphServiceConfig(4, 20, 100, 5000L, Vector(EdgeType.CoauthoredWith, EdgeType.Authored))
    )
    assertEquals(s.resilience, ResilienceConfig(3, 100L, 2000L, 5, 30000L, 1))
    assertEquals(s.metrics, MetricsConfig(true))
  }

  test("the core part equals ConfigLoader.load, which is unchanged and reads no Phase 10 key") {
    val core = ConfigLoader.load(required).fold(e => fail(s"unexpected: $e"), identity)
    assertEquals(loaded(runtimeRequired).core, core)
    // load needs none of the runtime-required keys and ignores malformed Phase 10 values.
    val malformed = required ++ Map(
      "SCHOLARCHAIN_SERVICE_ROLE"       -> "admin",
      "SCHOLARCHAIN_HTTP_PORT"          -> "not-a-port",
      "SCHOLARCHAIN_API_KEY_SECRET_ARN" -> "not-an-arn",
      "SCHOLARCHAIN_MAX_PATH_RESULTS"   -> "-1"
    )
    assertEquals(ConfigLoader.load(malformed), Right(core))
  }

  test(
    "every runtime key is accounted for: 41 + 2 Phase 7/8 keys, 4 + 1 read keys, 26 + 2 services"
  ) {
    val keys = ConfigLoader.RuntimeKeys
    assertEquals(keys.distinct.size, keys.size)
    // Plus dynamodb.index-prefix (Phase 15 work order 06).
    assertEquals(keys.size, 77)
    assert(keys.contains("dynamodb.index-prefix"))
    assertEquals(keys.count(_.startsWith("services.")), 28)
    // Phase 11 work order 23 (ruling 10b and 10c).
    assert(keys.contains("services.query.max-records"))
    assert(keys.contains("services.http.read-timeout-ms"))
    val phase9 = Vector(
      "retrieval.max-path-results",
      "retrieval.analytics-max-query-pages",
      "retrieval.max-windows-per-researcher",
      "retrieval.max-lookups-per-call"
    )
    phase9.foreach(k => assert(keys.contains(k), k))
    // Each key has a packaged default, or is required by loadRuntime, or is optional.
    val ref = com.typesafe.config.ConfigFactory.parseResources(
      getClass.getClassLoader,
      ConfigLoader.DefaultsResource
    )
    val optional = Set(
      "storage.aws.endpoint-override",
      "neptune.loader.iam-role-arn",
      "services.auth.api-key-secret-arn"
    )
    keys.foreach { k =>
      val accounted =
        ref.hasPath(k) || ConfigLoader.RuntimeRequiredKeys.contains(k) || optional.contains(k)
      assert(accounted, k)
    }
    // No bucket, ARN, endpoint, or model version has a packaged value.
    (ConfigLoader.RuntimeRequiredKeys ++ optional).foreach(k => assert(!ref.hasPath(k), k))
  }

  // ---- Required and optional keys ---------------------------------------------------------------

  test("each runtime-required key is reported with its environment variable") {
    Seq(
      "SCHOLARCHAIN_REPORTS_BUCKET"          -> "storage.reports-bucket",
      "SCHOLARCHAIN_LOGS_BUCKET"             -> "storage.logs-bucket",
      "SCHOLARCHAIN_EMBEDDING_MODEL_VERSION" -> "models.embedding-model-version",
      "SCHOLARCHAIN_EMBEDDING_PROVIDER"      -> "models.embedding-provider"
    ).foreach { (env, path) =>
      assertOnly(runtimeRequired - env, path, s"Missing required configuration '$path'", env)
    }
  }

  test("with an empty environment, every core and runtime required key is reported at once") {
    assertEquals(
      errorsOf(Map.empty).map(_.path).toSet,
      (ConfigLoader.RequiredKeys ++ ConfigLoader.RuntimeRequiredKeys).toSet
    )
  }

  test("every new environment binding targets a Phase 10 key") {
    val bindings = ConfigLoader.EnvBindings.toMap
    Seq(
      "SCHOLARCHAIN_SERVICE_ROLE"       -> "services.role",
      "SCHOLARCHAIN_HTTP_PORT"          -> "services.http.port",
      "SCHOLARCHAIN_API_KEY_SECRET_ARN" -> "services.auth.api-key-secret-arn",
      "SCHOLARCHAIN_REPORTS_BUCKET"     -> "storage.reports-bucket"
    ).foreach((e, p) => assertEquals(bindings.get(e), Some(p), e))
    ConfigLoader.RuntimeRequiredKeys.foreach(k => assert(bindings.values.exists(_ == k), k))
  }

  test("optional endpoint override and loader role: absent is None, present is validated") {
    val c = loaded(
      runtimeRequired ++ Map(
        "SCHOLARCHAIN_AWS_ENDPOINT_OVERRIDE"   -> "http://localhost:4566",
        "SCHOLARCHAIN_NEPTUNE_LOADER_ROLE_ARN" -> "arn:aws:iam::000000000000:role/example-load"
      )
    )
    assertEquals(c.storage.aws.endpointOverride, Some("http://localhost:4566"))
    assertEquals(c.neptuneLoader.iamRoleArn, Some("arn:aws:iam::000000000000:role/example-load"))
    assertOnly(
      runtimeRequired + ("SCHOLARCHAIN_AWS_ENDPOINT_OVERRIDE" -> "localhost:4566"),
      "storage.aws.endpoint-override",
      "http:// or https://"
    )
    val e = assertOnly(
      runtimeRequired + ("SCHOLARCHAIN_NEPTUNE_LOADER_ROLE_ARN" -> "role-example-load"),
      "neptune.loader.iam-role-arn",
      "IAM role ARN"
    )
    assert(!e.message.contains("role-example-load"), e.message)
  }

  // ---- services.role and port --------------------------------------------------------------------

  test("services.role: every documented value loads from SCHOLARCHAIN_SERVICE_ROLE") {
    assertEquals(
      ServiceRole.WireValues,
      Vector("query", "jobs", "evidence", "graph", "explain", "all")
    )
    ServiceRole.values.foreach { role =>
      val c = loaded(runtimeRequired + ("SCHOLARCHAIN_SERVICE_ROLE" -> role.wire))
      assertEquals(c.services.role, role)
    }
  }

  test("services.role: any other value is rejected with the accepted values") {
    Seq("admin", "ALL", "query,graph").foreach { bad =>
      assertOnly(
        runtimeRequired + ("SCHOLARCHAIN_SERVICE_ROLE" -> bad),
        "services.role",
        "query, jobs, evidence, graph, explain, all",
        s"'$bad'",
        "SCHOLARCHAIN_SERVICE_ROLE"
      )
    }
  }

  test("services.http.port: environment beats file beats packaged default") {
    val file = tempConf("services.http.port = 9000")
    val env  = runtimeRequired + ("SCHOLARCHAIN_CONFIG_FILE" -> file.toString)
    assertEquals(loaded(env).services.http.port, 9000)
    assertEquals(loaded(env + ("SCHOLARCHAIN_HTTP_PORT" -> "9100")).services.http.port, 9100)
  }

  test("services.http.port: out of range and non-integer values are rejected") {
    Seq("0", "65536").foreach { p =>
      assertOnly(
        runtimeRequired + ("SCHOLARCHAIN_HTTP_PORT" -> p),
        "services.http.port",
        "[1, 65535]"
      )
    }
    assertOnly(
      runtimeRequired + ("SCHOLARCHAIN_HTTP_PORT" -> "8080.0"),
      "services.http.port",
      "whole number"
    )
  }

  // ---- Secrets -----------------------------------------------------------------------------------

  test("services.auth.api-key-secret-arn is optional and only shape-checked; never echoed") {
    assertEquals(loaded(runtimeRequired).services.auth.apiKeySecretArn, None)
    val arn = "arn:aws:secretsmanager:us-east-2:000000000000:secret:example-api-key"
    assertEquals(
      loaded(
        runtimeRequired + ("SCHOLARCHAIN_API_KEY_SECRET_ARN" -> arn)
      ).services.auth.apiKeySecretArn,
      Some(arn)
    )
    val pasted = "pasted-secret-value-123"
    val e      = assertOnly(
      runtimeRequired + ("SCHOLARCHAIN_API_KEY_SECRET_ARN" -> pasted),
      "services.auth.api-key-secret-arn",
      "Secrets Manager secret ARN",
      "the value is not shown"
    )
    assert(!e.message.contains(pasted), e.message)
    assertOnly(
      withFile("services.auth.api-key-secret-arn = \"CHANGE_ME\""),
      "services.auth.api-key-secret-arn",
      "CHANGE_ME"
    )
  }

  test("core never reads the API key: only the variable name is configured") {
    val secret  = "local-api-key-value-never-read"
    val withKey = runtimeRequired + ("SCHOLARCHAIN_API_KEY" -> secret)
    val c       = loaded(withKey)
    assertEquals(c, loaded(runtimeRequired))
    assertEquals(c.services.auth.apiKeyEnv, "SCHOLARCHAIN_API_KEY")
    assert(!c.toString.contains(secret))
    assert(!ConfigLoader.EnvBindings.exists((e, _) => e == "SCHOLARCHAIN_API_KEY"))
    // A key pasted where the variable name belongs is rejected without being echoed.
    val e = assertOnly(
      runtimeRequired + ("SCHOLARCHAIN_API_KEY_ENV" -> "sk-pasted-key"),
      "services.auth.api-key-env",
      "the value is not shown"
    )
    assert(!e.message.contains("sk-pasted-key"), e.message)
    assertEquals(
      loaded(
        runtimeRequired + ("SCHOLARCHAIN_API_KEY_ENV" -> "OTHER_KEY_VAR")
      ).services.auth.apiKeyEnv,
      "OTHER_KEY_VAR"
    )
  }

  // ---- Bounds ------------------------------------------------------------------------------------

  test("storage bounds are rejected with their key paths") {
    assertOnly(
      withFile("storage.s3.list-page-size = 1001"),
      "storage.s3.list-page-size",
      "[1, 1000]"
    )
    assertOnly(
      withFile("storage.s3.max-metadata-bytes = 2049"),
      "storage.s3.max-metadata-bytes",
      "[1, 2048]"
    )
    assertOnly(
      withFile("storage.aws { api-call-timeout-ms = 1000, api-call-attempt-timeout-ms = 1001 }"),
      "storage.aws.api-call-attempt-timeout-ms",
      "[1, 1000]"
    )
    assertOnly(withFile("storage.retry.max-attempts = 21"), "storage.retry.max-attempts", "[1, 20]")
    assertOnly(
      withFile("storage.retry { base-delay-ms = 500, max-delay-ms = 100 }"),
      "storage.retry.max-delay-ms",
      ">= storage.retry.base-delay-ms"
    )
    assertOnly(
      runtimeRequired + ("SCHOLARCHAIN_REPORTS_PREFIX" -> "/reports/"),
      "storage.reports-prefix",
      "not start with '/'"
    )
    assertOnly(
      runtimeRequired + ("SCHOLARCHAIN_LOGS_BUCKET" -> "Bad_Bucket"),
      "storage.logs-bucket",
      "valid S3 bucket name"
    )
    // Storage semantics: an empty prefix is accepted.
    assertEquals(loaded(withFile("storage.logs-prefix = \"\"")).storage.logsPrefix, "")
  }

  test("dynamodb and neptune.loader bounds are rejected with their key paths") {
    assertOnly(withFile("dynamodb.batch-write-size = 26"), "dynamodb.batch-write-size", "[1, 25]")
    assertOnly(withFile("dynamodb.batch-get-size = 101"), "dynamodb.batch-get-size", "[1, 100]")
    assertOnly(
      withFile("dynamodb.max-item-bytes = 409601"),
      "dynamodb.max-item-bytes",
      "[1, 409600]"
    )
    assertOnly(
      withFile("dynamodb.query-session-ttl-seconds = 0"),
      "dynamodb.query-session-ttl-seconds",
      "[1, "
    )
    assertOnly(
      withFile("neptune.loader.parallelism = \"FAST\""),
      "neptune.loader.parallelism",
      "LOW, MEDIUM, HIGH, OVERSUBSCRIBE"
    )
    assertOnly(
      withFile("neptune.loader.max-queued-jobs = 65"),
      "neptune.loader.max-queued-jobs",
      "[1, 64]"
    )
    assertOnly(
      withFile("neptune.loader.max-status-polls = 0"),
      "neptune.loader.max-status-polls",
      "[1, 10000]"
    )
  }

  test("s3-vectors and models bounds are rejected with their key paths") {
    assertOnly(
      runtimeRequired + ("SCHOLARCHAIN_VECTOR_DIMENSION" -> "4097"),
      "s3-vectors.dimension",
      "[1, 4096]"
    )
    assertOnly(
      withFile("s3-vectors.distance-metric = \"dot\""),
      "s3-vectors.distance-metric",
      "cosine, euclidean"
    )
    assertOnly(
      withFile("s3-vectors { put-batch-size = 501, min-put-interval-ms = 1000 }"),
      "s3-vectors.put-batch-size",
      "[1, 500]"
    )
    assertOnly(
      withFile("s3-vectors.min-put-interval-ms = 199"),
      "s3-vectors.min-put-interval-ms",
      ">= 200"
    )
    assertOnly(
      withFile("s3-vectors.max-filter-constraints = 101"),
      "s3-vectors.max-filter-constraints",
      "[1, 100]"
    )
    assertOnly(
      withFile("s3-vectors.max-metadata-list-values = 51"),
      "s3-vectors.max-metadata-list-values",
      "[1, 50]"
    )
    assertOnly(
      runtimeRequired + ("SCHOLARCHAIN_EMBEDDING_PROVIDER" -> "Voyage AI"),
      "models.embedding-provider",
      "lower-case"
    )
  }

  test("read bounds: max-path-results is bounded by retrieval.graph-limit") {
    assertEquals(
      loaded(runtimeRequired + ("SCHOLARCHAIN_MAX_PATH_RESULTS" -> "100")).reads.maxPathResults,
      100
    )
    assertOnly(
      runtimeRequired + ("SCHOLARCHAIN_MAX_PATH_RESULTS" -> "101"),
      "retrieval.max-path-results",
      "[1, 100]"
    )
    assertOnly(
      withFile("services.graph.max-page-size = 20") ++
        Map("SCHOLARCHAIN_MAX_PATH_RESULTS" -> "30", "SCHOLARCHAIN_GRAPH_LIMIT" -> "20"),
      "retrieval.max-path-results",
      "[1, 20]"
    )
    assertOnly(
      withFile("retrieval.max-lookups-per-call = 1"),
      "retrieval.max-lookups-per-call",
      "[2, 1000]"
    )
    assertOnly(
      withFile("retrieval.analytics-max-query-pages = 0"),
      "retrieval.analytics-max-query-pages",
      "[1, 1000]"
    )
    assertOnly(
      withFile("retrieval.max-rank-results = 101"),
      "retrieval.max-rank-results",
      "[1, 100]"
    )
  }

  test("services.graph bounds follow retrieval and operations") {
    assertOnly(
      withFile("services.graph.max-depth = 7"),
      "services.graph.max-depth",
      "[1, 6]"
    )
    assertOnly(
      runtimeRequired + ("SCHOLARCHAIN_GRAPH_LIMIT" -> "50"),
      "services.graph.max-page-size",
      "[1, 50]"
    )
    assertOnly(
      withFile("services.graph { default-page-size = 30, max-page-size = 25 }"),
      "services.graph.default-page-size",
      "services.graph.max-page-size (25)"
    )
    assertOnly(
      withFile("services.graph.timeout-ms = 15001"),
      "services.graph.timeout-ms",
      "[1, 15000]"
    )
    assertOnly(
      withFile("services.graph.allowed-edge-types = [\"COAUTHORED_WITH\", \"KNOWS\"]"),
      "services.graph.allowed-edge-types",
      "KNOWS",
      "COAUTHORED_WITH"
    )
    assertOnly(
      withFile("services.graph.allowed-edge-types = []"),
      "services.graph.allowed-edge-types",
      "at least one"
    )
    assertOnly(
      withFile("services.graph.allowed-edge-types = [\"AUTHORED\", \"AUTHORED\"]"),
      "services.graph.allowed-edge-types",
      "must not repeat"
    )
    assertEquals(
      loaded(
        withFile("services.graph.allowed-edge-types = [\"HAS_TOPIC\"]")
      ).services.graph.allowedEdgeTypes,
      Vector(EdgeType.HasTopic)
    )
  }

  test("services http, query, auth, and resilience bounds are rejected with their key paths") {
    assertOnly(
      withFile("services.http.max-body-bytes = 3999"),
      "services.http.max-body-bytes",
      "[4000, 10485760]"
    )
    assertOnly(
      withFile("services.http.worker-threads = 0"),
      "services.http.worker-threads",
      "[1, 256]"
    )
    assertOnly(
      withFile("services.auth.header-name = \"X Api Key\""),
      "services.auth.header-name",
      "HTTP header name"
    )
    assertOnly(
      withFile("services.query.async-workers = 9"),
      "services.query.async-workers",
      "[1, 8]",
      "operations.max-concurrent-llm-calls"
    )
    assertOnly(
      withFile("services.query { job-ttl-seconds = 7200, idempotency-ttl-seconds = 3600 }"),
      "services.query.idempotency-ttl-seconds",
      "services.query.job-ttl-seconds (7200)"
    )
    assertOnly(
      withFile("services.query.async-queue-capacity = 0"),
      "services.query.async-queue-capacity",
      "[1, 10000]"
    )
    assertOnly(
      withFile("services.resilience { retry-base-delay-ms = 500, retry-max-delay-ms = 100 }"),
      "services.resilience.retry-max-delay-ms",
      "retry-base-delay-ms (500)"
    )
    assertOnly(
      withFile("services.resilience.retry-max-delay-ms = 15001"),
      "services.resilience.retry-max-delay-ms",
      "operations.synchronous-deadline-ms (15000)"
    )
    assertOnly(
      withFile("services.resilience.retry-max-attempts = 11"),
      "services.resilience.retry-max-attempts",
      "[1, 10]"
    )
    assertOnly(
      withFile("services.resilience.circuit-breaker-half-open-calls = 0"),
      "services.resilience.circuit-breaker-half-open-calls",
      "[1, 100]"
    )
    assertEquals(
      loaded(runtimeRequired + ("SCHOLARCHAIN_METRICS_ENABLED" -> "false")).services.metrics,
      MetricsConfig(false)
    )
  }

  test("several problems are reported in one load") {
    val errs = errorsOf(
      runtimeRequired - "SCHOLARCHAIN_LOGS_BUCKET" + ("SCHOLARCHAIN_SERVICE_ROLE" -> "admin") +
        ("SCHOLARCHAIN_HTTP_PORT"                                                 -> "x")
    )
    assertEquals(
      errs.map(_.path).toSet,
      Set("storage.logs-bucket", "services.role", "services.http.port")
    )
  }

  // ---- Phase 11 work order 23 (human ruling 10) ---------------------------------------------------

  test("ruling 10a: the five storage timeouts load at their upper bounds") {
    val wide = runtimeRequired + ("SCHOLARCHAIN_SYNC_DEADLINE_MS" -> "200000")
    val c    = loaded(
      wide + ("SCHOLARCHAIN_CONFIG_FILE" -> tempConf(
        """storage.aws {
          |  api-call-timeout-ms = 300000
          |  connection-timeout-ms = 300000
          |  socket-timeout-ms = 300000
          |}
          |storage.retry { max-delay-ms = 60000, total-deadline-ms = 3600000 }
          |""".stripMargin
      ).toString)
    )
    assertEquals(c.storage.aws.apiCallTimeoutMs, 300000L)
    assertEquals(c.storage.aws.connectionTimeoutMs, 300000L)
    assertEquals(c.storage.aws.socketTimeoutMs, 300000L)
    assertEquals(c.storage.retry.maxDelayMs, 60000L)
    assertEquals(c.storage.retry.totalDeadlineMs, 3600000L)
    assertEquals(StorageRuntimeConfig.ClientTimeoutMsLimit, 300000L)
    assertEquals(StorageRuntimeConfig.RetryMaxDelayMsLimit, 60000L)
    assertEquals(StorageRuntimeConfig.RetryTotalDeadlineMsLimit, 3600000L)
  }

  test("ruling 10a: a storage timeout above its upper bound fails loading, naming the key") {
    def wide(body: String): Map[String, String] =
      withFile(body) + ("SCHOLARCHAIN_SYNC_DEADLINE_MS" -> "200000")
    assertOnly(
      wide("storage.aws.api-call-timeout-ms = 300001"),
      "storage.aws.api-call-timeout-ms",
      "[1, 300000]"
    )
    assertOnly(
      withFile("storage.aws.connection-timeout-ms = 300001"),
      "storage.aws.connection-timeout-ms",
      "[1, 300000]"
    )
    assertOnly(
      withFile("storage.aws.socket-timeout-ms = 300001"),
      "storage.aws.socket-timeout-ms",
      "[1, 300000]"
    )
    assertOnly(
      withFile("storage.retry.max-delay-ms = 60001"),
      "storage.retry.max-delay-ms",
      "<= 60000"
    )
    assertOnly(
      withFile("storage.retry.total-deadline-ms = 3600001"),
      "storage.retry.total-deadline-ms",
      "[1, 3600000]"
    )
    // Seven days, the adversarial B02b-10 value, is refused for every one of the five keys.
    val week = 7L * 24L * 3600L * 1000L
    Seq(
      "storage.aws.api-call-timeout-ms",
      "storage.aws.connection-timeout-ms",
      "storage.aws.socket-timeout-ms",
      "storage.retry.max-delay-ms",
      "storage.retry.total-deadline-ms"
    ).foreach { k =>
      assert(errorsOf(wide(s"$k = $week")).exists(_.path == k), k)
    }
  }

  test("ruling 10a: api-call-timeout-ms must fit inside the per-query workflow bound") {
    // Defaults: 15000 x (2 + 1) = 45000.
    assertEquals(loaded(runtimeRequired).core.operations.workflowBoundMs, 45000L)
    assertEquals(
      loaded(withFile("storage.aws.api-call-timeout-ms = 45000")).storage.aws.apiCallTimeoutMs,
      45000L
    )
    assertOnly(
      withFile("storage.aws.api-call-timeout-ms = 45001"),
      "storage.aws.api-call-timeout-ms",
      "[1, 45000]",
      "operations.max-workflow-retries + 1) = 45000"
    )
    // With no workflow retries the bound is the synchronous deadline itself.
    assertOnly(
      withFile("storage.aws.api-call-timeout-ms = 15001") +
        ("SCHOLARCHAIN_MAX_WORKFLOW_RETRIES" -> "0"),
      "storage.aws.api-call-timeout-ms",
      "[1, 15000]"
    )
  }

  test(
    "ruling 10a: OperationsConfig.workflowBoundMs is deadline x (retries + 1), without overflow"
  ) {
    assertEquals(OperationsConfig(15000, 5000, 2, 8).workflowBoundMs, 45000L)
    assertEquals(OperationsConfig(15000, 5000, 0, 8).workflowBoundMs, 15000L)
    assertEquals(
      OperationsConfig(Int.MaxValue, 1, Int.MaxValue, 1).workflowBoundMs,
      Int.MaxValue.toLong * (Int.MaxValue.toLong + 1L)
    )
  }

  test("ruling 10: requestPathFitErrors checks storage + LLM timeouts against the workflow bound") {
    val c   = loaded(runtimeRequired)
    val key = "scholarchain-rag.runtime.llm.request-timeout-ms"
    assertEquals(RuntimeConfigValidation.requestPathFitErrors(c, 30000L, key), Vector.empty)
    // 10000 + 35000 = 45000: exactly the bound is accepted.
    assertEquals(RuntimeConfigValidation.requestPathFitErrors(c, 35000L, key), Vector.empty)
    Seq(35001L, 60000L, 0L, -1L).foreach { llm =>
      val errs = RuntimeConfigValidation.requestPathFitErrors(c, llm, key)
      assertEquals(errs.map(_.path), Vector(key), llm)
      Seq("storage.aws.api-call-timeout-ms (10000)", "(45000)", s"($llm)").foreach(f =>
        assert(errs.head.message.contains(f), errs.head.message)
      )
    }
    // loadRuntime itself never runs it: core has no LLM timeout.
    assert(ConfigLoader.loadRuntime(runtimeRequired).isRight)
  }

  test("ruling 10b: services.query.max-records defaults to 100, in [1, 1000]") {
    assertEquals(loaded(runtimeRequired).services.query.maxRecords, 100)
    Seq(1, 1000).foreach { n =>
      assertEquals(
        loaded(withFile(s"services.query.max-records = $n")).services.query.maxRecords,
        n
      )
    }
    Seq("0", "1001", "-1").foreach { v =>
      assertOnly(
        withFile(s"services.query.max-records = $v"),
        "services.query.max-records",
        "[1, 1000]"
      )
    }
    assertOnly(
      withFile("services.query.max-records = 1.5"),
      "services.query.max-records",
      "whole number"
    )
    assertEquals(ServicesConfig.MaxRecordsLimit, 1000)
  }

  test(
    "ruling 10c: services.http.read-timeout-ms defaults to 10000, at most the request deadline"
  ) {
    assertEquals(loaded(runtimeRequired).services.http.readTimeoutMs, 10000L)
    assertEquals(
      loaded(withFile("services.http.read-timeout-ms = 15000")).services.http.readTimeoutMs,
      15000L
    )
    Seq("0", "15001").foreach { v =>
      assertOnly(
        withFile(s"services.http.read-timeout-ms = $v"),
        "services.http.read-timeout-ms",
        "[1, operations.synchronous-deadline-ms (15000)]"
      )
    }
    // The bound follows the configured deadline.
    val longer = withFile("services.http.read-timeout-ms = 20000") +
      ("SCHOLARCHAIN_SYNC_DEADLINE_MS" -> "20000")
    assertEquals(loaded(longer).services.http.readTimeoutMs, 20000L)
    assertOnly(
      withFile("services.http.read-timeout-ms = 1e4"),
      "services.http.read-timeout-ms",
      "whole number"
    )
  }

  test("core errors and runtime read errors are reported together") {
    val errs =
      errorsOf(runtimeRequired - "SCHOLARCHAIN_RAW_BUCKET" + ("SCHOLARCHAIN_SERVICE_ROLE" -> "x"))
    assertEquals(errs.map(_.path).toSet, Set("storage.raw-bucket", "services.role"))
  }
