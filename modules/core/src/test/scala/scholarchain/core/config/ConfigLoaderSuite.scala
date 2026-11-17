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

  /**
   * Every active (uncommented, non-null) key whose last path element ends in `model-id`, at any
   * depth. It walks the parsed HOCON tree, so keys inside blocks such as `models { ... }` or
   * `entity-resolution { ... }` are found; comments are not keys.
   */
  private def activeModelIdKeys(c: com.typesafe.config.Config): Vector[String] =
    import scala.jdk.CollectionConverters.*
    c.entrySet()
      .asScala
      .map(_.getKey)
      .filter(k => com.typesafe.config.ConfigUtil.splitPath(k).asScala.last.endsWith("model-id"))
      .toVector
      .sorted

  test("packaged defaults set no key ending in model-id at any depth (parsed, not text-matched)") {
    val ref = com.typesafe.config.ConfigFactory.parseResources(
      getClass.getClassLoader,
      ConfigLoader.DefaultsResource,
      com.typesafe.config.ConfigParseOptions.defaults().setAllowMissing(false)
    )
    assert(ref.hasPath("config-version"), "packaged defaults not found")
    assertEquals(activeModelIdKeys(ref), Vector.empty)
  }

  test("the model-id guard catches nested keys that a line-prefix check misses") {
    val text =
      """# models { embedding-model-id = "commented-out" }
        |model-id = "top"
        |models { embedding-model-id = "e" }
        |entity-resolution {
        |  adjudication-model-id = "a"
        |}
        |a.b.c.verification-model-id = "v"
        |models.synthesis-model-id = null
        |""".stripMargin
    val keys = activeModelIdKeys(com.typesafe.config.ConfigFactory.parseString(text))
    assertEquals(
      keys,
      Vector(
        "a.b.c.verification-model-id",
        "entity-resolution.adjudication-model-id",
        "model-id",
        "models.embedding-model-id"
      )
    )
    // The previous line-prefix check sees only the top-level key.
    val lines = text.linesIterator.map(_.trim).filterNot(l => l.startsWith("#") || l.isEmpty)
    assertEquals(lines.count(_.startsWith("model-id")), 1)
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
    assert(band.exists(_.message.contains("reject-threshold < llm-band-min")), band)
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

  // Phase 4: hadoop section.

  private def hadoopErrorsOf(env: Map[String, String]): Vector[ConfigError] =
    ConfigLoader.loadHadoop(env).left.toOption.getOrElse(fail("expected configuration errors"))

  test("hadoop section: packaged defaults load, with no cloud keys required") {
    val h = ConfigLoader.loadHadoop(Map.empty).fold(e => fail(s"unexpected errors: $e"), identity)
    assertEquals(h.policyVersion, "hadoop-v1")
    assertEquals(h.dblpRecordTypes, Vector("article", "inproceedings"))
    assertEquals(h.blocking, BlockingConfig(1000, OversizeBlockPolicy.Split))
    assertEquals(h.teams, TeamConfig(100))
    assertEquals(h.intermediateCompressionCodec, "deflate")
    assertEquals(h.rejects.maxExcerptChars, 512)
    assertEquals(h.reducersFor("blocking"), 8)
    assertEquals(h.reducersFor("no-such-job"), 4)
  }

  test("hadoop section: environment and file overrides") {
    val file = tempConf(
      """hadoop {
        |  dblp.record-types = ["article", "inproceedings", "proceedings"]
        |  reducers { team-expansion = 32 }
        |}""".stripMargin
    )
    val h = ConfigLoader
      .loadHadoop(
        Map(
          "SCHOLARCHAIN_CONFIG_FILE"                    -> file.toString,
          "SCHOLARCHAIN_HADOOP_MAX_BLOCK_SIZE"          -> "250",
          "SCHOLARCHAIN_HADOOP_OVERSIZE_BLOCK_POLICY"   -> "TRUNCATE",
          "SCHOLARCHAIN_HADOOP_OVERSIZE_TEAM_THRESHOLD" -> "2000",
          "SCHOLARCHAIN_HADOOP_DEFAULT_REDUCERS"        -> "16",
          "SCHOLARCHAIN_HADOOP_INTERMEDIATE_CODEC"      -> "snappy",
          "SCHOLARCHAIN_HADOOP_POLICY_VERSION"          -> "hadoop-v2"
        )
      )
      .fold(e => fail(s"unexpected errors: $e"), identity)
    assertEquals(h.dblpRecordTypes, Vector("article", "inproceedings", "proceedings"))
    assertEquals(h.blocking, BlockingConfig(250, OversizeBlockPolicy.Truncate))
    assertEquals(h.teams, TeamConfig(2000))
    assertEquals(h.reducersFor("team-expansion"), 32)
    assertEquals(h.reducersFor("unknown-job"), 16)
    assertEquals(h.intermediateCompressionCodec, "snappy")
    assertEquals(h.policyVersion, "hadoop-v2")
  }

  test("hadoop section: invalid values are rejected with their key paths") {
    val file = tempConf(
      """hadoop {
        |  dblp.record-types = ["article", "article", "thesis"]
        |  reducers { blocking = 0 }
        |}""".stripMargin
    )
    val errs = hadoopErrorsOf(
      Map(
        "SCHOLARCHAIN_CONFIG_FILE"                     -> file.toString,
        "SCHOLARCHAIN_HADOOP_MAX_BLOCK_SIZE"           -> "1",
        "SCHOLARCHAIN_HADOOP_OVERSIZE_TEAM_THRESHOLD"  -> "1",
        "SCHOLARCHAIN_HADOOP_INTERMEDIATE_CODEC"       -> "none",
        "SCHOLARCHAIN_HADOOP_REJECT_MAX_EXCERPT_CHARS" -> "0"
      )
    )
    assertEquals(
      errs.map(_.path).toSet,
      Set(
        "hadoop.dblp.record-types",
        "hadoop.blocking.max-block-size",
        "hadoop.teams.oversize-team-threshold",
        "hadoop.reducers.blocking",
        "hadoop.intermediate-compression-codec",
        "hadoop.rejects.max-excerpt-chars"
      )
    )
    assert(errs.exists(_.message.contains("unknown DBLP record type 'thesis'")), errs)
    assert(errs.exists(_.message.contains("must not repeat")), errs)
  }

  test("hadoop section (ruling 4): no configuration key can cap pair expansion") {
    // The removed cap has no environment binding and no packaged default.
    assert(
      !ConfigLoader.EnvBindings.exists((e, p) =>
        e.contains("MAX_PAIR_EXPANSION") || p.contains("max-pair-expansion")
      ),
      ConfigLoader.EnvBindings
    )
    val ref = new String(
      getClass.getClassLoader
        .getResourceAsStream(ConfigLoader.DefaultsResource)
        .readAllBytes(),
      java.nio.charset.StandardCharsets.UTF_8
    )
    assert(!ref.contains("max-pair-expansion-team-size"))
    // TeamConfig carries only the reporting threshold.
    assertEquals(TeamConfig(100).productArity, 1)
    assertEquals(TeamConfig(100).productElementName(0), "oversizeTeamThreshold")
    // A stale file that still sets the removed key is rejected, not silently ignored.
    val file = tempConf("hadoop.teams.max-pair-expansion-team-size = 500")
    val errs = hadoopErrorsOf(Map("SCHOLARCHAIN_CONFIG_FILE" -> file.toString))
    assertEquals(errs.map(_.path), Vector("hadoop.teams.max-pair-expansion-team-size"))
    assert(errs.head.message.contains("n(n-1)/2"), errs.head.message)
    // Ruling 3: the general loader never reads the hadoop section, so the stale key does not
    // affect services or rag; only the Hadoop loader rejects it.
    loaded(required + ("SCHOLARCHAIN_CONFIG_FILE" -> file.toString))
  }

  test("hadoop section: an unknown oversize-block policy is rejected") {
    val errs = hadoopErrorsOf(Map("SCHOLARCHAIN_HADOOP_OVERSIZE_BLOCK_POLICY" -> "DROP"))
    assertEquals(errs.map(_.path), Vector("hadoop.blocking.oversize-policy"))
    assert(errs.head.message.contains("SPLIT, TRUNCATE"), errs.head.message)
  }

  test("hadoop section: loadHadoop reports hadoop range errors") {
    val errs = hadoopErrorsOf(Map("SCHOLARCHAIN_HADOOP_INTERMEDIATE_CODEC" -> "lzo"))
    assertEquals(errs.map(_.path), Vector("hadoop.intermediate-compression-codec"))
  }

  // Ruling 3 (docs/agent-runs/phase-04/rulings-04.md item 3): the hadoop section is required only
  // by the Hadoop loader.

  private val NoHadoopResource = "scholarchain-no-hadoop.conf"

  test("ruling 3: the test resource really has no hadoop section") {
    val c =
      com.typesafe.config.ConfigFactory.parseResources(getClass.getClassLoader, NoHadoopResource)
    assert(c.hasPath("config-version"), "resource not found or empty")
    assert(!c.hasPath("hadoop"))
  }

  test("ruling 3: the general loader succeeds when the hadoop section is absent") {
    val c =
      ConfigLoader.load(required, NoHadoopResource).fold(e => fail(s"unexpected: $e"), identity)
    assertEquals(c, loaded(required))
    assert(!c.productElementNames.contains("hadoop"), c.productElementNames.toList)
  }

  test("ruling 3: the hadoop loader fails when the hadoop section is absent") {
    val errs = ConfigLoader
      .loadHadoop(Map.empty, NoHadoopResource)
      .left
      .toOption
      .getOrElse(fail("expected configuration errors"))
    assert(errs.nonEmpty)
    assert(errs.forall(_.path.startsWith("hadoop.")), errs)
    assert(errs.exists(_.path == "hadoop.policy-version"), errs)
    assert(errs.exists(_.path == "hadoop.rejects.max-excerpt-chars"), errs)
    assert(errs.exists(_.message.contains("Missing required configuration")), errs)
  }

  test("ruling 3: malformed SCHOLARCHAIN_HADOOP_* variables do not break the general loader") {
    val malformed = Map(
      "SCHOLARCHAIN_HADOOP_POLICY_VERSION"           -> "CHANGE_ME",
      "SCHOLARCHAIN_HADOOP_MAX_BLOCK_SIZE"           -> "not-a-number",
      "SCHOLARCHAIN_HADOOP_OVERSIZE_BLOCK_POLICY"    -> "DROP",
      "SCHOLARCHAIN_HADOOP_OVERSIZE_TEAM_THRESHOLD"  -> "-5",
      "SCHOLARCHAIN_HADOOP_DEFAULT_REDUCERS"         -> "many",
      "SCHOLARCHAIN_HADOOP_INTERMEDIATE_CODEC"       -> "lzo",
      "SCHOLARCHAIN_HADOOP_REJECT_MAX_EXCERPT_CHARS" -> "999999999999"
    )
    assertEquals(
      malformed.keySet,
      ConfigLoader.EnvBindings.map(_._1).filter(_.startsWith("SCHOLARCHAIN_HADOOP_")).toSet
    )
    assertEquals(loaded(required ++ malformed), loaded(required))
    assertEquals(
      ConfigLoader.load(required ++ malformed, NoHadoopResource),
      Right(loaded(required))
    )
    // The Hadoop loader still fails. It reports read errors (missing, wrong type, unknown policy)
    // first; range errors (the negative threshold, the unknown codec) follow once those are fixed.
    assertEquals(
      hadoopErrorsOf(malformed).map(_.path).toSet,
      Set(
        "hadoop.policy-version",
        "hadoop.blocking.max-block-size",
        "hadoop.blocking.oversize-policy",
        "hadoop.reducers.default",
        "hadoop.rejects.max-excerpt-chars"
      )
    )
    assertEquals(
      hadoopErrorsOf(
        Map(
          "SCHOLARCHAIN_HADOOP_OVERSIZE_TEAM_THRESHOLD" -> "-5",
          "SCHOLARCHAIN_HADOOP_INTERMEDIATE_CODEC"      -> "lzo"
        )
      ).map(_.path).toSet,
      Set("hadoop.teams.oversize-team-threshold", "hadoop.intermediate-compression-codec")
    )
  }

  // Finding 7: upper bounds on the numeric hadoop keys.

  private def hadoopWith(env: Map[String, String]): HadoopConfig =
    ConfigLoader.loadHadoop(env).fold(e => fail(s"unexpected errors: $e"), identity)

  test("finding 7: numeric hadoop keys at their upper limit load") {
    val file = tempConf(s"hadoop.reducers { blocking = ${HadoopConfig.ReducersLimit} }")
    val h    = hadoopWith(
      Map(
        "SCHOLARCHAIN_CONFIG_FILE"                    -> file.toString,
        "SCHOLARCHAIN_HADOOP_MAX_BLOCK_SIZE"          -> HadoopConfig.MaxBlockSizeLimit.toString,
        "SCHOLARCHAIN_HADOOP_OVERSIZE_TEAM_THRESHOLD" ->
          HadoopConfig.OversizeTeamThresholdLimit.toString,
        "SCHOLARCHAIN_HADOOP_DEFAULT_REDUCERS"         -> HadoopConfig.ReducersLimit.toString,
        "SCHOLARCHAIN_HADOOP_REJECT_MAX_EXCERPT_CHARS" -> HadoopConfig.MaxExcerptCharsLimit.toString
      )
    )
    assertEquals(h.blocking.maxBlockSize, HadoopConfig.MaxBlockSizeLimit)
    assertEquals(h.teams.oversizeTeamThreshold, HadoopConfig.OversizeTeamThresholdLimit)
    assertEquals(h.reducersFor("blocking"), HadoopConfig.ReducersLimit)
    assertEquals(h.reducersFor("default"), HadoopConfig.ReducersLimit)
    assertEquals(h.rejects.maxExcerptChars, HadoopConfig.MaxExcerptCharsLimit)
  }

  test("finding 7: each numeric hadoop key one over its upper limit is rejected") {
    Seq(
      (
        "SCHOLARCHAIN_HADOOP_MAX_BLOCK_SIZE",
        HadoopConfig.MaxBlockSizeLimit,
        "hadoop.blocking.max-block-size"
      ),
      (
        "SCHOLARCHAIN_HADOOP_OVERSIZE_TEAM_THRESHOLD",
        HadoopConfig.OversizeTeamThresholdLimit,
        "hadoop.teams.oversize-team-threshold"
      ),
      (
        "SCHOLARCHAIN_HADOOP_DEFAULT_REDUCERS",
        HadoopConfig.ReducersLimit,
        "hadoop.reducers.default"
      ),
      (
        "SCHOLARCHAIN_HADOOP_REJECT_MAX_EXCERPT_CHARS",
        HadoopConfig.MaxExcerptCharsLimit,
        "hadoop.rejects.max-excerpt-chars"
      )
    ).foreach { (env, limit, path) =>
      val errs = hadoopErrorsOf(Map(env -> (limit + 1).toString))
      assertEquals(errs.map(_.path), Vector(path), env)
      assert(errs.head.message.contains(s", $limit]"), errs.head.message)
    }
    val file = tempConf(s"hadoop.reducers { blocking = ${HadoopConfig.ReducersLimit + 1} }")
    assertEquals(
      hadoopErrorsOf(Map("SCHOLARCHAIN_CONFIG_FILE" -> file.toString)).map(_.path),
      Vector("hadoop.reducers.blocking")
    )
  }

  test("finding 7: the packaged hadoop defaults lie within the upper limits") {
    val h = hadoopWith(Map.empty)
    assert(h.blocking.maxBlockSize <= HadoopConfig.MaxBlockSizeLimit)
    assert(h.teams.oversizeTeamThreshold <= HadoopConfig.OversizeTeamThresholdLimit)
    assert(h.reducers.values.forall(_ <= HadoopConfig.ReducersLimit))
    assert(h.rejects.maxExcerptChars <= HadoopConfig.MaxExcerptCharsLimit)
  }

  test("hadoop section: loadHadoop still rejects an unsupported config-version") {
    val file = tempConf("config-version = 2")
    val errs = hadoopErrorsOf(Map("SCHOLARCHAIN_CONFIG_FILE" -> file.toString))
    assertEquals(errs.map(_.path), Vector("config-version"))
  }

  test("every environment binding targets a distinct key, and every required key is bindable") {
    val paths = ConfigLoader.EnvBindings.map(_._2)
    assertEquals(paths.distinct.size, paths.size)
    assertEquals(ConfigLoader.EnvBindings.map(_._1).distinct.size, paths.size)
    ConfigLoader.RequiredKeys.foreach(k => assert(paths.contains(k), k))
  }
