package scholarchain.core.config

import java.nio.file.{Files, Path}

/**
 * Phase 5 work order 30 (rulings-11 item 3, rulings-12, rulings-13): the adjudication-provider and
 * run-budget configuration contract. All values are synthetic.
 */
class AdjudicationConfigSuite extends munit.FunSuite:

  /** Synthetic placeholder values for every cloud key the full loader requires. */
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

  private val ProviderEnv  = "SCHOLARCHAIN_ER_ADJUDICATION_PROVIDER"
  private val KeyEnvEnv    = "SCHOLARCHAIN_ER_ANTHROPIC_API_KEY_ENV"
  private val RegionEnv    = "SCHOLARCHAIN_ER_BEDROCK_REGION"
  private val InEnv        = "SCHOLARCHAIN_ER_COST_INPUT_USD_PER_MTOK"
  private val OutEnv       = "SCHOLARCHAIN_ER_COST_OUTPUT_USD_PER_MTOK"
  private val MaxRunEnv    = "SCHOLARCHAIN_ER_COST_MAX_RUN_USD"
  private val TokensEnv    = "SCHOLARCHAIN_ER_COST_MAX_OUTPUT_TOKENS"
  private val CallsEnv     = "SCHOLARCHAIN_ER_LLM_MAX_CALLS"
  private val ModelEnv     = "SCHOLARCHAIN_ER_ADJUDICATION_MODEL_ID"
  private val FileEnv      = "SCHOLARCHAIN_CONFIG_FILE"
  private val ProviderPath = "entity-resolution.adjudication-provider"
  private val KeyEnvPath   = "entity-resolution.anthropic.api-key-env"
  private val RegionPath   = "entity-resolution.bedrock.region"
  private val InPath       = "entity-resolution.cost.input-usd-per-mtok"
  private val OutPath      = "entity-resolution.cost.output-usd-per-mtok"
  private val MaxRunPath   = "entity-resolution.cost.max-run-usd"
  private val TokensPath   = "entity-resolution.cost.max-output-tokens"

  private def usd(s: String): BigDecimal = BigDecimal(s)

  private val costs: Map[String, String] = Map(
    InEnv     -> "3",
    OutEnv    -> "15",
    MaxRunEnv -> "2.5",
    TokensEnv -> "512"
  )

  private val expectedBudget = AdjudicationBudget(usd("3"), usd("15"), usd("2.5"), 512)

  private val anthropicKeys: Map[String, String] = Map(
    ProviderEnv -> "anthropic",
    CallsEnv    -> "1",
    ModelEnv    -> "example-model"
  )

  /** A complete enabled Anthropic configuration with one allowed call. */
  private val anthropicOn: Map[String, String] = costs ++ anthropicKeys

  private def tempConf(body: String): Path =
    val f = Files.createTempFile("scholarchain-adjudication-config-test", ".conf")
    f.toFile.deleteOnExit()
    Files.writeString(f, body)

  private def withFile(body: String): Map[String, String] =
    Map(FileEnv -> tempConf(body).toString)

  private def section(env: Map[String, String]): EntityResolutionConfig =
    ConfigLoader.loadEntityResolution(env).fold(e => fail(s"unexpected errors: $e"), identity)

  private def full(env: Map[String, String]): ScholarChainConfig =
    ConfigLoader.load(env).fold(e => fail(s"unexpected errors: $e"), identity)

  private def provider(env: Map[String, String]): AdjudicationProvider =
    section(env).adjudication.provider

  /** Both loaders must reject the same input with the same errors. */
  private def bothReject(env: Map[String, String]): Vector[ConfigError] =
    val s = ConfigLoader.loadEntityResolution(env).left.toOption.getOrElse(fail(s"no error: $env"))
    val f = ConfigLoader.load(required ++ env).left.toOption.getOrElse(fail("expected errors"))
    assertEquals(f, s)
    s

  private def paths(env: Map[String, String]): Vector[String] = bothReject(env).map(_.path)

  // Defaults and source compatibility

  test("defaults: the packaged configuration loads exactly AdjudicationConfig.Disabled") {
    assertEquals(section(Map.empty).adjudication, AdjudicationConfig.Disabled)
    assertEquals(full(required).entityResolution.adjudication, AdjudicationConfig.Disabled)
    assertEquals(AdjudicationConfig.Disabled.provider, AdjudicationProvider.Disabled)
    assertEquals(AdjudicationConfig.Disabled.provider.wire, "none")
    assertEquals(AdjudicationConfig.Disabled.budget, None)
  }

  test("defaults: the test resource without a hadoop section also loads Disabled") {
    val er = ConfigLoader
      .loadEntityResolution(Map.empty, "scholarchain-no-hadoop.conf")
      .fold(e => fail(s"unexpected errors: $e"), identity)
    assertEquals(er.adjudication, AdjudicationConfig.Disabled)
  }

  test("source compatibility: the seven-argument constructor defaults to Disabled") {
    val cfg = EntityResolutionConfig("er-v4", 0.93, 0.35, 0.65, 0.93, 0, None)
    assertEquals(cfg.adjudication, AdjudicationConfig.Disabled)
    assertEquals(cfg, section(Map.empty))
    assertEquals(cfg.productArity, 8)
    assertEquals(cfg.productElementName(7), "adjudication")
  }

  test("the Scala default does not bypass validation: llm-max-calls > 0 needs a provider") {
    val cfg  = EntityResolutionConfig("er-v3", 0.93, 0.35, 0.65, 0.93, 5, Some("m"))
    val errs = ConfigValidation.entityResolutionErrors(cfg)
    assertEquals(errs.map(_.path), ProviderPath +: ConfigLoader.AdjudicationBudgetKeys)
  }

  test("config-version stays 1: the new keys are additive") {
    assertEquals(ConfigLoader.SupportedConfigVersions, Set(1))
    assertEquals(full(required ++ anthropicOn).configVersion, 1)
  }

  // Provider

  test("provider: anthropic from the environment, with the packaged api-key-env name") {
    val er = section(anthropicOn)
    assertEquals(er.adjudication.provider, AdjudicationProvider.Anthropic("ANTHROPIC_API_KEY"))
    assertEquals(er.adjudication.provider.wire, "anthropic")
    assertEquals(er.adjudication.budget, Some(expectedBudget))
    assertEquals(full(required ++ anthropicOn).entityResolution, er)
  }

  test("provider: bedrock from a file, the environment overrides the file") {
    val file = withFile(
      """entity-resolution { adjudication-provider = "bedrock", bedrock.region = "us-west-2" }"""
    )
    val env    = (file ++ costs).updated(CallsEnv, "2").updated(ModelEnv, "anthropic.example")
    val europe = env.updated(RegionEnv, "eu-central-1")
    assertEquals(provider(env), AdjudicationProvider.Bedrock("us-west-2"))
    assertEquals(provider(europe), AdjudicationProvider.Bedrock("eu-central-1"))
    assertEquals(
      provider(env.updated(ProviderEnv, "anthropic")),
      AdjudicationProvider.Anthropic("ANTHROPIC_API_KEY")
    )
    assertEquals(
      full(required ++ europe).entityResolution.adjudication.provider,
      AdjudicationProvider.Bedrock("eu-central-1")
    )
  }

  test("provider: a configured provider with llm-max-calls = 0 loads and allows no call") {
    val er = section(Map(ProviderEnv -> "bedrock", RegionEnv -> "us-east-2"))
    assertEquals(er.llmMaxCalls, 0)
    assertEquals(
      er.adjudication,
      AdjudicationConfig(AdjudicationProvider.Bedrock("us-east-2"), None)
    )
  }

  test("provider: unknown or differently cased values are rejected") {
    Seq("openai", "Bedrock", "NONE", "bedrock,anthropic").foreach { v =>
      val errs = bothReject(Map(ProviderEnv -> v))
      assertEquals(errs.map(_.path), Vector(ProviderPath), v)
      assert(errs.head.message.contains("none, bedrock, anthropic"), errs.head.message)
    }
    val placeholder = withFile(s"""$ProviderPath = "CHANGE_ME"""")
    assertEquals(paths(placeholder), Vector(ProviderPath))
    assertEquals(paths(withFile(s"$ProviderPath = null")), Vector(ProviderPath))
  }

  test("provider: llm-max-calls > 0 with provider none is rejected") {
    val errs = bothReject(anthropicOn.updated(ProviderEnv, "none"))
    assertEquals(errs.map(_.path), Vector(ProviderPath))
    assert(errs.head.message.contains("llm-max-calls = 1 > 0"), errs.head.message)
    assert(errs.head.message.contains(ProviderEnv), errs.head.message)
  }

  // Bedrock

  test("bedrock: region is required, with an actionable message") {
    val errs = bothReject(anthropicOn.updated(ProviderEnv, "bedrock"))
    assertEquals(errs.map(_.path), Vector(RegionPath))
    assert(errs.head.message.contains("Missing required"), errs.head.message)
    assert(errs.head.message.contains(s"$ProviderPath = bedrock"), errs.head.message)
    assert(errs.head.message.contains(RegionEnv), errs.head.message)
  }

  test("bedrock: malformed and placeholder regions are rejected") {
    val bedrockOn = anthropicOn.updated(ProviderEnv, "bedrock")
    Seq("US-EAST-2", "us east 2", "useast2", "us-east").foreach { v =>
      assertEquals(paths(bedrockOn.updated(RegionEnv, v)), Vector(RegionPath), v)
    }
    val errs = bothReject(withFile(s"""$RegionPath = "CHANGE_ME"""") ++ bedrockOn)
    assertEquals(errs.map(_.path), Vector(RegionPath))
    assert(errs.head.message.contains("placeholder CHANGE_ME"), errs.head.message)
  }

  // Anthropic

  test("anthropic: api-key-env overrides from a file and the environment, environment wins") {
    val file = withFile(s"""$KeyEnvPath = "FILE_KEY_VAR"""") ++ anthropicOn
    assertEquals(provider(file), AdjudicationProvider.Anthropic("FILE_KEY_VAR"))
    assertEquals(
      provider(file.updated(KeyEnvEnv, "ENV_KEY_VAR")),
      AdjudicationProvider.Anthropic("ENV_KEY_VAR")
    )
  }

  test("anthropic: names that are not environment-variable names are rejected without echo") {
    Seq("anthropic_api_key", "1KEY", "MY-KEY", "MY KEY", "sk-ant-example-0000").foreach { v =>
      val errs = bothReject(anthropicOn.updated(KeyEnvEnv, v))
      assertEquals(errs.map(_.path), Vector(KeyEnvPath), v)
      assert(errs.head.message.contains("name of an environment variable"), errs.head.message)
      assert(!errs.head.message.contains(v), errs.head.message)
    }
    val bodies = Seq(
      s"""$KeyEnvPath = "CHANGE_ME"""",
      s"""$KeyEnvPath = "  """",
      s"$KeyEnvPath = null"
    )
    bodies.foreach { body =>
      assertEquals(paths(withFile(body) ++ anthropicOn), Vector(KeyEnvPath), body)
    }
  }

  test("anthropic: the key value is never read, stored, shown, or echoed") {
    val sentinel = "sentinel-value-must-never-appear-4f1c9e"

    // The default name and a custom name both hold the sentinel in the injected environment.
    val secrets = Map("ANTHROPIC_API_KEY" -> sentinel, "SC_TEST_ADJ_KEY" -> sentinel)

    val base = anthropicOn ++ secrets
    val ok   = base.updated(KeyEnvEnv, "SC_TEST_ADJ_KEY")
    val er   = section(ok)
    assertEquals(er.adjudication.provider, AdjudicationProvider.Anthropic("SC_TEST_ADJ_KEY"))
    assert(!er.toString.contains(sentinel), er.toString)
    assert(!full(required ++ ok).toString.contains(sentinel))
    assert(!section(base).toString.contains(sentinel))
    // Failing loads, including one where the sentinel is pasted in place of a name.
    val failing = Seq(
      base.updated(KeyEnvEnv, sentinel),
      base.updated(InEnv, "abc"),
      base.updated(ProviderEnv, "bedrock"),
      base.updated(ProviderEnv, "none")
    )
    failing.foreach { env =>
      bothReject(env).foreach(e => assert(!e.toString.contains(sentinel), e.toString))
    }
    // The loader has no binding for the key variable itself.
    assert(!ConfigLoader.EnvBindings.exists((e, _) => e == "ANTHROPIC_API_KEY"))
  }

  test("unselected provider keys are not read") {
    val file = withFile(
      """entity-resolution { bedrock.region = "x y", anthropic.api-key-env = "bad-name" }"""
    )
    assertEquals(section(file).adjudication, AdjudicationConfig.Disabled)
    val bedrockOn = file.updated(ProviderEnv, "bedrock").updated(RegionEnv, "us-east-2")
    assertEquals(provider(bedrockOn), AdjudicationProvider.Bedrock("us-east-2"))
  }

  // Budget

  test("budget: no packaged defaults; required in full when llm-max-calls > 0") {
    val errs = bothReject(anthropicKeys.updated(CallsEnv, "3"))
    assertEquals(errs.map(_.path), ConfigLoader.AdjudicationBudgetKeys)
    assertEquals(
      ConfigLoader.AdjudicationBudgetKeys,
      Vector(InPath, OutPath, MaxRunPath, TokensPath)
    )
    errs.zip(Seq(InEnv, OutEnv, MaxRunEnv, TokensEnv)).foreach { (e, env) =>
      assert(e.message.contains("llm-max-calls = 3 > 0"), e.message)
      assert(e.message.contains("worst-case cost estimate"), e.message)
      assert(e.message.contains(env), e.message)
    }
  }

  test("budget: a partial set is rejected even with llm-max-calls = 0") {
    val errs = bothReject(costs.removedAll(Seq(OutEnv, TokensEnv)))
    assertEquals(errs.map(_.path), Vector(OutPath, TokensPath))
    assert(errs.forall(_.message.contains("set together")), errs)
    assert(errs.head.message.contains(OutEnv), errs.head.message)
  }

  test("budget: a complete set loads with llm-max-calls = 0 and from a file") {
    assertEquals(section(costs).adjudication.budget, Some(expectedBudget))
    val file = withFile(
      """entity-resolution.cost {
        |  input-usd-per-mtok = 0.25
        |  output-usd-per-mtok = "1.25"
        |  max-run-usd = 25
        |  max-output-tokens = 4096
        |}""".stripMargin
    )
    val fromFile = AdjudicationBudget(usd("0.25"), usd("1.25"), usd("25"), 4096)
    assertEquals(section(file).adjudication.budget, Some(fromFile))
    // The environment overrides the file.
    val overridden = section(file.updated(MaxRunEnv, "0.5")).adjudication.budget
    assertEquals(overridden, Some(fromFile.copy(maxRunUsd = usd("0.5"))))
  }

  test("budget: range boundaries are inclusive where documented") {
    val accepted = Seq(
      (InEnv, "0"),
      (InEnv, "1000"),
      (OutEnv, "0"),
      (OutEnv, "1000"),
      (MaxRunEnv, "0.01"),
      (MaxRunEnv, "25"),
      (MaxRunEnv, "25.00"),
      (TokensEnv, "1"),
      (TokensEnv, "4096")
    )
    accepted.foreach { (k, v) =>
      assert(section(costs.updated(k, v)).adjudication.budget.nonEmpty, s"$k=$v")
    }
    val rejected = Seq(
      (InEnv, "-0.01", InPath),
      (InEnv, "1000.01", InPath),
      (OutEnv, "-1", OutPath),
      (OutEnv, "1001", OutPath),
      (MaxRunEnv, "0", MaxRunPath),
      (MaxRunEnv, "-1", MaxRunPath),
      (MaxRunEnv, "25.01", MaxRunPath),
      (TokensEnv, "0", TokensPath),
      (TokensEnv, "4097", TokensPath)
    )
    rejected.foreach { (k, v, path) =>
      assertEquals(paths(costs.updated(k, v)), Vector(path), s"$k=$v")
    }
    val overCap = bothReject(costs.updated(MaxRunEnv, "26")).head.message
    assert(overCap.contains("project cost cap"), overCap)
    assertEquals(AdjudicationBudget.MaxRunUsdLimit, usd("25"))
    assertEquals(AdjudicationBudget.MaxOutputTokensLimit, 4096)
  }

  // Work order 35 (rulings-17 item 1): prices above 0 when calls are enabled.

  test("budget: with llm-max-calls > 0, a price of 0 is rejected by both loaders") {
    def rejected(env: Map[String, String], expected: Vector[String]): Unit =
      val errs = bothReject(env)
      assertEquals(errs.map(_.path), expected)
      errs.zip(expected).foreach { (e, path) =>
        assert(e.message.contains(s"'$path' must be greater than 0"), e.message)
        assert(e.message.contains("llm-max-calls = 1 > 0"), e.message)
        assert(e.message.contains("llm-max-calls = 0 to disable"), e.message)
      }
    rejected(anthropicOn.updated(InEnv, "0"), Vector(InPath))
    rejected(anthropicOn.updated(OutEnv, "0.00"), Vector(OutPath))
    rejected(anthropicOn.updated(InEnv, "0").updated(OutEnv, "0"), Vector(InPath, OutPath))
    // The same rule through the validator directly, on a bedrock configuration.
    val budget = expectedBudget.copy(inputUsdPerMtok = usd("0"))
    val adj    = AdjudicationConfig(AdjudicationProvider.Bedrock("us-east-2"), Some(budget))
    val cfg    = section(anthropicOn).copy(adjudication = adj)
    assertEquals(ConfigValidation.entityResolutionErrors(cfg).map(_.path), Vector(InPath))
  }

  test("budget: a zero-price error does not echo a secret value") {
    val sentinel = "sentinel-value-must-never-appear-7b2d0a"
    val zero     = anthropicOn.updated(InEnv, "0").updated(OutEnv, "0")
    val env      = zero.updated("ANTHROPIC_API_KEY", sentinel)
    bothReject(env).foreach(e => assert(!e.toString.contains(sentinel), e.toString))
  }

  test("budget: with llm-max-calls > 0, positive prices are accepted") {
    Seq(("0.01", "0.01"), ("3", "15"), ("1000", "1000")).foreach { (in, out) =>
      val env      = anthropicOn.updated(InEnv, in).updated(OutEnv, out)
      val expected = expectedBudget.copy(inputUsdPerMtok = usd(in), outputUsdPerMtok = usd(out))
      assertEquals(section(env).adjudication.budget, Some(expected))
      assertEquals(full(required ++ env).entityResolution.adjudication.budget, Some(expected))
    }
  }

  test("budget: with llm-max-calls = 0, a complete set with a price of 0 is accepted") {
    val zero = costs.updated(InEnv, "0").updated(OutEnv, "0")
    val off  = (anthropicOn ++ zero).updated(CallsEnv, "0")
    val zb   = expectedBudget.copy(inputUsdPerMtok = usd("0"), outputUsdPerMtok = usd("0"))
    assertEquals(section(zero).adjudication.budget, Some(zb))
    assertEquals(section(off).adjudication.budget, Some(zb))
    assertEquals(full(required ++ off).entityResolution.adjudication.budget, Some(zb))
    // The "complete set or none" rule still applies with a zero price.
    assertEquals(paths(zero.removed(MaxRunEnv)), Vector(MaxRunPath))
  }

  test("budget: decimal keys are strict; exponents, signs, NaN, and non-numbers are rejected") {
    Seq("1e1", "+1", "NaN", "Infinity", "abc", "true", "1.", ".5", "1,5").foreach { v =>
      val errs = bothReject(costs.updated(InEnv, v))
      assertEquals(errs.map(_.path), Vector(InPath), v)
      assert(errs.head.message.contains("must be a decimal number"), errs.head.message)
    }
    Seq("1e1", "2.5E0", "\"abc\"", "true", "[1]", "{ a = 1 }").foreach { v =>
      val errs = bothReject(withFile(s"$MaxRunPath = $v") ++ costs.removed(MaxRunEnv))
      assertEquals(errs.map(_.path), Vector(MaxRunPath), v)
      assert(errs.head.message.contains("must be a decimal number"), s"$v: ${errs.head.message}")
    }
  }

  test("budget: max-output-tokens is a strict whole number") {
    Seq("1.5", "256.0", "1e2", "abc").foreach { v =>
      val errs = bothReject(costs.updated(TokensEnv, v))
      assertEquals(errs.map(_.path), Vector(TokensPath), v)
      assert(errs.head.message.contains("must be a whole number"), errs.head.message)
    }
  }

  test("budget: placeholder and blank values are rejected, never treated as unset") {
    // The environment would win over the file, so the key under test is left out of it.
    val keys = Seq(
      (InPath, InEnv),
      (OutPath, OutEnv),
      (MaxRunPath, MaxRunEnv),
      (TokensPath, TokensEnv)
    )
    keys.foreach { (path, envName) =>
      Seq("\"CHANGE_ME\"", "\"\"").foreach { v =>
        val errs = bothReject(withFile(s"$path = $v") ++ anthropicOn.removed(envName))
        assertEquals(errs.map(_.path), Vector(path), s"$path=$v")
        assert(errs.head.message.contains("placeholder CHANGE_ME"), errs.head.message)
      }
    }
    val errs = bothReject(costs.updated(InEnv, "CHANGE_ME"))
    assertEquals(errs.map(_.path), Vector(InPath))
    assert(errs.head.message.contains("placeholder CHANGE_ME"), errs.head.message)
  }

  test("budget: callCostUsd is exact decimal arithmetic per million tokens") {
    assertEquals(expectedBudget.callCostUsd(1000000, 1000), Right(usd("3.015")))
    assertEquals(expectedBudget.callCostUsd(0, 512), Right(usd("0.00768")))
    assertEquals(expectedBudget.callCostUsd(0, 0), Right(usd("0")))
    assert(expectedBudget.callCostUsd(-1, 0).isLeft)
    assert(expectedBudget.callCostUsd(0, -1).isLeft)
  }

  test("environment bindings for the new keys follow the SCHOLARCHAIN_ER_ convention") {
    val bindings = ConfigLoader.EnvBindings.toMap
    val expected = Seq(
      ProviderEnv -> ProviderPath,
      KeyEnvEnv   -> KeyEnvPath,
      RegionEnv   -> RegionPath,
      InEnv       -> InPath,
      OutEnv      -> OutPath,
      MaxRunEnv   -> MaxRunPath,
      TokensEnv   -> TokensPath
    )
    expected.foreach((e, p) => assertEquals(bindings.get(e), Some(p), e))
    // None of the new keys is a cloud key that the full loader always requires.
    expected.foreach((_, p) => assert(!ConfigLoader.RequiredKeys.contains(p), p))
  }
