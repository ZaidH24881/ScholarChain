package scholarchain.core.config

import java.nio.file.{Files, Path}

/**
 * Phase 5 work order 02: the entity-resolution configuration contract. New keys
 * `entity-resolution.llm-max-calls` and `entity-resolution.adjudication-model-id`, the section
 * loader `ConfigLoader.loadEntityResolution`, and the ratified score-band boundaries
 * (`docs/agent-runs/phase-05/rulings-01.md` item 1).
 */
class EntityResolutionConfigSuite extends munit.FunSuite:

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

  private val ModelEnv  = "SCHOLARCHAIN_ER_ADJUDICATION_MODEL_ID"
  private val CallsEnv  = "SCHOLARCHAIN_ER_LLM_MAX_CALLS"
  private val CallsPath = "entity-resolution.llm-max-calls"
  private val ModelPath = "entity-resolution.adjudication-model-id"

  /**
   * Work order 30: `llm-max-calls > 0` now also needs a provider and every cost-estimate key.
   * Synthetic values only; never real prices.
   */
  private val enabled: Map[String, String] = Map(
    "SCHOLARCHAIN_ER_ADJUDICATION_PROVIDER"    -> "anthropic",
    "SCHOLARCHAIN_ER_COST_INPUT_USD_PER_MTOK"  -> "1",
    "SCHOLARCHAIN_ER_COST_OUTPUT_USD_PER_MTOK" -> "2",
    "SCHOLARCHAIN_ER_COST_MAX_RUN_USD"         -> "1",
    "SCHOLARCHAIN_ER_COST_MAX_OUTPUT_TOKENS"   -> "256"
  )

  private def tempConf(body: String): Path =
    val f = Files.createTempFile("scholarchain-er-config-test", ".conf")
    f.toFile.deleteOnExit()
    Files.writeString(f, body)

  private def section(env: Map[String, String]): EntityResolutionConfig =
    ConfigLoader.loadEntityResolution(env).fold(e => fail(s"unexpected errors: $e"), identity)

  private def sectionErrors(env: Map[String, String]): Vector[ConfigError] =
    ConfigLoader
      .loadEntityResolution(env)
      .left
      .toOption
      .getOrElse(fail("expected configuration errors"))

  private def full(env: Map[String, String]): ScholarChainConfig =
    ConfigLoader.load(env).fold(e => fail(s"unexpected errors: $e"), identity)

  private def fullErrors(env: Map[String, String]): Vector[ConfigError] =
    ConfigLoader.load(env).left.toOption.getOrElse(fail("expected configuration errors"))

  /** Both loaders must reject the same invalid entity-resolution input at the same paths. */
  private def bothReject(env: Map[String, String]): Vector[ConfigError] =
    val s = sectionErrors(env)
    assertEquals(fullErrors(required ++ env), s)
    s

  // Key 1: entity-resolution.llm-max-calls

  test("llm-max-calls: packaged default is 0 (LLM calls disabled) in both loaders") {
    assertEquals(section(Map.empty).llmMaxCalls, 0)
    assertEquals(full(required).entityResolution.llmMaxCalls, 0)
  }

  test("llm-max-calls: environment and file overrides, environment wins") {
    val file =
      tempConf(s"""entity-resolution { llm-max-calls = 40, adjudication-model-id = "m" }""")
    val withFile = enabled + ("SCHOLARCHAIN_CONFIG_FILE" -> file.toString)
    assertEquals(section(withFile).llmMaxCalls, 40)
    assertEquals(section(withFile + (CallsEnv -> "25")).llmMaxCalls, 25)
    assertEquals(full(required ++ withFile + (CallsEnv -> "25")).entityResolution.llmMaxCalls, 25)
    // A quoted whole number in a file is accepted like an environment string.
    val quoted =
      tempConf("""entity-resolution { llm-max-calls = "7", adjudication-model-id = "m" }""")
    assertEquals(
      section(enabled + ("SCHOLARCHAIN_CONFIG_FILE" -> quoted.toString)).llmMaxCalls,
      7
    )
  }

  test("llm-max-calls: the upper limit loads; one over it, or a negative value, is rejected") {
    val limit = EntityResolutionConfig.MaxLlmCallsLimit
    assertEquals(limit, 10000)
    assertEquals(
      section(enabled ++ Map(CallsEnv -> limit.toString, ModelEnv -> "m")).llmMaxCalls,
      limit
    )
    Seq((limit + 1).toString, "-1").foreach { v =>
      val errs = bothReject(enabled ++ Map(CallsEnv -> v, ModelEnv -> "m"))
      assertEquals(errs.map(_.path), Vector(CallsPath), v)
      assert(errs.head.message.contains(s"must be in [0, $limit]"), errs.head.message)
    }
  }

  test("llm-max-calls: non-integer values are rejected, not truncated") {
    Seq("1.5", "abc", "1e3", "1.0", "true").foreach { v =>
      val errs = bothReject(Map(CallsEnv -> v, ModelEnv -> "m"))
      assertEquals(errs.map(_.path), Vector(CallsPath), v)
      assert(errs.head.message.contains("must be a whole number"), errs.head.message)
    }
    Seq("1.5", "1.0", "1e3", "2.0e1", "\"1.5\"", "\"abc\"", "true", "[1]").foreach { v =>
      val file =
        tempConf(s"""entity-resolution { llm-max-calls = $v, adjudication-model-id = "m" }""")
      val errs = bothReject(Map("SCHOLARCHAIN_CONFIG_FILE" -> file.toString))
      assertEquals(errs.map(_.path), Vector(CallsPath), v)
      assert(errs.head.message.contains("must be a whole number"), s"$v: ${errs.head.message}")
    }
  }

  // Typesafe Config stores a whole-valued decimal literal such as `1.0` or `1e3` as an integer
  // value (ConfigNumber.newNumber collapses doubles equal to their long value), keeping only the
  // original text. These two cases pin that a file value of `1.0` is still rejected.

  test("llm-max-calls: a file value of 1.0 is rejected by the section loader") {
    val file =
      tempConf("""entity-resolution { llm-max-calls = 1.0, adjudication-model-id = "m" }""")
    val errs = sectionErrors(Map("SCHOLARCHAIN_CONFIG_FILE" -> file.toString))
    assertEquals(errs.map(_.path), Vector(CallsPath))
    assert(errs.head.message.contains("must be a whole number"), errs.head.message)
    assert(errs.head.message.contains("1.0"), errs.head.message)
  }

  test("llm-max-calls: a file value of 1.0 is rejected by the full loader") {
    val file =
      tempConf("""entity-resolution { llm-max-calls = 1.0, adjudication-model-id = "m" }""")
    val errs = fullErrors(required + ("SCHOLARCHAIN_CONFIG_FILE" -> file.toString))
    assertEquals(errs.map(_.path), Vector(CallsPath))
    assert(errs.head.message.contains("must be a whole number"), errs.head.message)
    assert(errs.head.message.contains("1.0"), errs.head.message)
  }

  test("llm-max-calls: whole-number file literals still load in both loaders") {
    Seq("0" -> 0, "3" -> 3, "10000" -> 10000).foreach { (text, n) =>
      val file =
        tempConf(s"""entity-resolution { llm-max-calls = $text, adjudication-model-id = "m" }""")
      val env = enabled + ("SCHOLARCHAIN_CONFIG_FILE" -> file.toString)
      assertEquals(section(env).llmMaxCalls, n, text)
      assertEquals(full(required ++ env).entityResolution.llmMaxCalls, n, text)
    }
  }

  test("llm-max-calls: a configuration without the key is rejected") {
    val file = tempConf("entity-resolution.llm-max-calls = null")
    val errs = bothReject(Map("SCHOLARCHAIN_CONFIG_FILE" -> file.toString))
    assertEquals(errs.map(_.path), Vector(CallsPath))
    assert(errs.head.message.contains("SCHOLARCHAIN_ER_LLM_MAX_CALLS"), errs.head.message)
  }

  // Key 2: entity-resolution.adjudication-model-id

  test("adjudication-model-id: no packaged default; optional while llm-max-calls = 0") {
    assertEquals(section(Map.empty).adjudicationModelId, None)
    assertEquals(full(required).entityResolution.adjudicationModelId, None)
    // It is not one of the cloud keys the full loader always requires.
    assert(!ConfigLoader.RequiredKeys.contains(ModelPath))
  }

  test("adjudication-model-id: environment and file overrides, environment wins") {
    val file     = tempConf("""entity-resolution.adjudication-model-id = "file-adjudicator"""")
    val withFile = Map("SCHOLARCHAIN_CONFIG_FILE" -> file.toString)
    assertEquals(section(withFile).adjudicationModelId, Some("file-adjudicator"))
    assertEquals(
      section(withFile + (ModelEnv -> " env-adjudicator ")).adjudicationModelId,
      Some("env-adjudicator")
    )
    assertEquals(
      full(
        required ++ withFile + (ModelEnv -> "env-adjudicator")
      ).entityResolution.adjudicationModelId,
      Some("env-adjudicator")
    )
  }

  test("adjudication-model-id: required when llm-max-calls > 0") {
    val errs = bothReject(enabled + (CallsEnv -> "1"))
    assertEquals(errs.map(_.path), Vector(ModelPath))
    assert(errs.head.message.contains(ModelEnv), errs.head.message)
    assert(errs.head.message.contains("llm-max-calls = 0"), errs.head.message)
    assertEquals(
      section(enabled ++ Map(CallsEnv -> "1", ModelEnv -> "m")).adjudicationModelId,
      Some("m")
    )
  }

  test("adjudication-model-id: placeholder and malformed values are rejected") {
    val placeholder = tempConf("""entity-resolution.adjudication-model-id = "CHANGE_ME"""")
    assertEquals(
      bothReject(Map("SCHOLARCHAIN_CONFIG_FILE" -> placeholder.toString)).map(_.path),
      Vector(ModelPath)
    )
    assertEquals(bothReject(Map(ModelEnv -> "two words")).map(_.path), Vector(ModelPath))
  }

  // Work order 11, item 2(b): chosen behavior. A present but blank or CHANGE_ME
  // adjudication-model-id is rejected as an invalid placeholder value in every state, and the
  // message never calls the key required (it is optional while llm-max-calls = 0).

  test(
    "adjudication-model-id: CHANGE_ME or blank with llm-max-calls = 0 is an invalid placeholder"
  ) {
    val files = Seq(
      tempConf("""entity-resolution.adjudication-model-id = "CHANGE_ME""""),
      tempConf("""entity-resolution.adjudication-model-id = """""),
      tempConf("""entity-resolution.adjudication-model-id = "   """")
    ).map(f => Map("SCHOLARCHAIN_CONFIG_FILE" -> f.toString))
    (files :+ Map(ModelEnv -> "CHANGE_ME")).foreach { env =>
      val errs = bothReject(env)
      assertEquals(errs.map(_.path), Vector(ModelPath), env)
      val msg = errs.head.message
      assert(!msg.contains("Missing required"), msg)
      assert(msg.contains("placeholder CHANGE_ME"), msg)
      assert(msg.contains("not a valid value"), msg)
      assert(msg.contains(s"remove '$ModelPath'"), msg)
      assert(msg.contains(ModelEnv), msg)
    }
    // A blank environment value is unset, as for every key, so the key stays absent.
    assertEquals(section(Map(ModelEnv -> "  ")).adjudicationModelId, None)
  }

  // Work order 11, item 2(a): a whole number that does not fit an Int is a range error.

  test("llm-max-calls: a whole number too large for an Int is a range error, not a format error") {
    val file = tempConf(
      """entity-resolution { llm-max-calls = 99999999999, adjudication-model-id = "m" }"""
    )
    Seq(
      Map(CallsEnv                   -> "99999999999", ModelEnv -> "m"),
      Map("SCHOLARCHAIN_CONFIG_FILE" -> file.toString)
    ).foreach { env =>
      val errs = bothReject(env)
      assertEquals(errs.map(_.path), Vector(CallsPath), env)
      val msg = errs.head.message
      assert(!msg.contains("whole number"), msg)
      assert(msg.contains("out of range"), msg)
      assert(msg.contains(s"must be in [${Int.MinValue}, ${Int.MaxValue}]"), msg)
      assert(msg.contains("99999999999"), msg)
    }
  }

  // Item 3: the section loader needs no cloud key.

  test("section loader: succeeds with no cloud keys; the full loader still fails without them") {
    val er = section(Map.empty)
    assertEquals(er.policyVersion, "er-v3")
    assertEquals(er.acceptThreshold, 0.93)
    assertEquals(er.rejectThreshold, 0.35)
    assertEquals(er.llmBandMin, 0.65)
    assertEquals(er.llmBandMax, 0.93)
    val errs = fullErrors(Map.empty)
    assertEquals(errs.map(_.path).toSet, ConfigLoader.RequiredKeys.toSet)
  }

  test("section loader: returns the same section as the full loader") {
    val overrides = Map(
      "SCHOLARCHAIN_ER_ACCEPT_THRESHOLD" -> "0.9",
      "SCHOLARCHAIN_ER_LLM_BAND_MAX"     -> "0.85",
      CallsEnv                           -> "12",
      ModelEnv                           -> "example-adjudicator"
    )
    val env = enabled ++ overrides
    assertEquals(section(env), full(required ++ env).entityResolution)
    assertEquals(section(Map.empty), full(required).entityResolution)
  }

  test("section loader: ignores malformed cloud keys, which the full loader rejects") {
    val malformed = Map(
      "SCHOLARCHAIN_RAW_BUCKET"     -> "Bad_Bucket",
      "SCHOLARCHAIN_AWS_ACCOUNT_ID" -> "1234",
      "SCHOLARCHAIN_NEPTUNE_PORT"   -> "not-a-port"
    )
    assertEquals(section(malformed), section(Map.empty))
    assert(fullErrors(required ++ malformed).nonEmpty)
  }

  test("section loader: rejects an unsupported config-version and works without a hadoop section") {
    val file = tempConf("config-version = 2")
    val errs = sectionErrors(Map("SCHOLARCHAIN_CONFIG_FILE" -> file.toString))
    assertEquals(errs.map(_.path), Vector("config-version"))
    assertEquals(
      ConfigLoader.loadEntityResolution(Map.empty, "scholarchain-no-hadoop.conf"),
      Right(section(Map.empty))
    )
  }

  // Item 4: threshold ordering at its exact boundaries.

  private def thresholds(reject: String, min: String, max: String, accept: String) = Map(
    "SCHOLARCHAIN_ER_REJECT_THRESHOLD" -> reject,
    "SCHOLARCHAIN_ER_LLM_BAND_MIN"     -> min,
    "SCHOLARCHAIN_ER_LLM_BAND_MAX"     -> max,
    "SCHOLARCHAIN_ER_ACCEPT_THRESHOLD" -> accept
  )

  test("ordering: reject-threshold must be strictly below llm-band-min") {
    val errs = bothReject(thresholds("0.65", "0.65", "0.93", "0.93"))
    assertEquals(errs.map(_.path), Vector("entity-resolution"))
    assert(errs.head.message.contains("reject-threshold < llm-band-min"), errs.head.message)
    section(thresholds("0.64", "0.65", "0.93", "0.93"))
  }

  test("ordering: llm-band-min <= llm-band-max <= accept-threshold, equality allowed") {
    section(thresholds("0.35", "0.65", "0.65", "0.93")) // min == max
    section(thresholds("0.35", "0.65", "0.93", "0.93")) // max == accept
    section(thresholds("0.35", "0.93", "0.93", "0.93")) // min == max == accept: empty band
    section(thresholds("0.0", "0.5", "1.0", "1.0"))     // the [0, 1] ends
    assertEquals(
      bothReject(thresholds("0.35", "0.7", "0.69", "0.93")).map(_.path),
      Vector("entity-resolution")
    )
    assertEquals(
      bothReject(thresholds("0.35", "0.65", "0.94", "0.93")).map(_.path),
      Vector("entity-resolution")
    )
  }

  test("ordering: thresholds outside [0, 1] are rejected by the section loader too") {
    assert(
      bothReject(thresholds("-0.01", "0.65", "0.93", "0.93"))
        .exists(_.path == "entity-resolution.reject-threshold")
    )
    assert(
      bothReject(thresholds("0.35", "0.65", "0.93", "1.01"))
        .exists(_.path == "entity-resolution.accept-threshold")
    )
  }

  // Item 4: score-band semantics at the exact boundary values (packaged defaults
  // reject 0.35, band [0.65, 0.93], accept 0.93).

  private lazy val defaults = section(Map.empty)

  private def bandOf(er: EntityResolutionConfig, score: Double): ScoreBand =
    er.scoreBand(score).fold(e => fail(e), identity)

  test("score band: exactly accept-threshold is accepted, never adjudicated") {
    assertEquals(bandOf(defaults, 0.93), ScoreBand.Accept)
    assertEquals(bandOf(defaults, 1.0), ScoreBand.Accept)
    assertEquals(bandOf(defaults, Math.nextDown(0.93)), ScoreBand.LlmAdjudication)
  }

  test("score band: exactly llm-band-min is in the LLM band") {
    assertEquals(bandOf(defaults, 0.65), ScoreBand.LlmAdjudication)
    assertEquals(bandOf(defaults, Math.nextDown(0.65)), ScoreBand.Unresolved)
  }

  test("score band: exactly reject-threshold is unresolved, just below it is rejected") {
    assertEquals(bandOf(defaults, 0.35), ScoreBand.Unresolved)
    assertEquals(bandOf(defaults, Math.nextDown(0.35)), ScoreBand.Reject)
    assertEquals(bandOf(defaults, 0.0), ScoreBand.Reject)
  }

  test("score band: the effective LLM band is [llm-band-min, min(llm-band-max, accept))") {
    assertEquals(defaults.effectiveLlmBandMax, 0.93)
    val narrow = defaults.copy(llmBandMax = 0.8)
    assertEquals(narrow.effectiveLlmBandMax, 0.8)
    assertEquals(bandOf(narrow, 0.8), ScoreBand.Unresolved) // upper end is exclusive
    assertEquals(bandOf(narrow, Math.nextDown(0.8)), ScoreBand.LlmAdjudication)
    assertEquals(bandOf(narrow, Math.nextDown(0.93)), ScoreBand.Unresolved)
    assertEquals(bandOf(narrow, 0.93), ScoreBand.Accept)
    // Even an unvalidated llm-band-max above accept never pushes the band past accept.
    val wide = defaults.copy(llmBandMax = 0.99)
    assertEquals(wide.effectiveLlmBandMax, 0.93)
    assertEquals(bandOf(wide, 0.95), ScoreBand.Accept)
    // llm-band-min == accept leaves the band empty.
    val empty = section(thresholds("0.35", "0.93", "0.93", "0.93"))
    assertEquals(bandOf(empty, Math.nextDown(0.93)), ScoreBand.Unresolved)
    assertEquals(bandOf(empty, 0.93), ScoreBand.Accept)
  }

  test("score band: NaN and scores outside [0, 1] are refused") {
    Seq(Double.NaN, -0.01, 1.01, Double.PositiveInfinity).foreach { s =>
      assert(defaults.scoreBand(s).isLeft, s.toString)
    }
  }

  test("environment bindings for the new keys follow the SCHOLARCHAIN_ER_ convention") {
    val bindings = ConfigLoader.EnvBindings.toMap
    assertEquals(bindings.get(CallsEnv), Some(CallsPath))
    assertEquals(bindings.get(ModelEnv), Some(ModelPath))
  }
