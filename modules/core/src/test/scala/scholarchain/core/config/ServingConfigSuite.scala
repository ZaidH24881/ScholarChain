package scholarchain.core.config

import java.nio.file.{Files, Path}

/**
 * Phase 14 work order 05: the serving configuration (`services.runtime.*`,
 * `docs/agent-runs/phase-14/prep-interfaces.md` section 4) and the D11 synthesis model binding.
 * Every value here is synthetic; no real resource is named.
 */
class ServingConfigSuite extends munit.FunSuite:

  private val runtimeRequired: Map[String, String] = Map(
    "SCHOLARCHAIN_ENVIRONMENT"             -> "dev",
    "SCHOLARCHAIN_AWS_REGION"              -> "us-east-2",
    "SCHOLARCHAIN_AWS_ACCOUNT_ID"          -> "000000000000",
    "SCHOLARCHAIN_RAW_BUCKET"              -> "example-raw",
    "SCHOLARCHAIN_CURATED_BUCKET"          -> "example-curated",
    "SCHOLARCHAIN_GRAPH_BUCKET"            -> "example-graph",
    "SCHOLARCHAIN_RAG_BUCKET"              -> "example-rag",
    "SCHOLARCHAIN_NEPTUNE_ENDPOINT"        -> "neptune.example.invalid",
    "SCHOLARCHAIN_DYNAMODB_TABLE_PREFIX"   -> "example-",
    "SCHOLARCHAIN_VECTOR_BUCKET"           -> "example-vectors",
    "SCHOLARCHAIN_EMBEDDING_MODEL_ID"      -> "example-embedding-model",
    "SCHOLARCHAIN_SYNTHESIS_MODEL_ID"      -> "example-synthesis-model",
    "SCHOLARCHAIN_VERIFICATION_MODEL_ID"   -> "example-verification-model",
    "SCHOLARCHAIN_REPORTS_BUCKET"          -> "example-reports",
    "SCHOLARCHAIN_LOGS_BUCKET"             -> "example-logs",
    "SCHOLARCHAIN_EMBEDDING_MODEL_VERSION" -> "example-embedding-v1",
    "SCHOLARCHAIN_EMBEDDING_PROVIDER"      -> "example-provider"
  )

  private val B  = ServingConfigValidation.BackendPath
  private val D  = ServingConfigValidation.DataRootPath
  private val A  = ServingConfigValidation.AuditRootPath
  private val P  = ServingConfigValidation.PromptsDirPath
  private val MF = ServingConfigValidation.MaxFilesPath
  private val MB = ServingConfigValidation.MaxTotalBytesPath

  private def tempConf(body: String): Path =
    val f = Files.createTempFile("scholarchain-serving-config-test", ".conf")
    f.toFile.deleteOnExit()
    Files.writeString(f, body)

  private def serving(env: Map[String, String]): ServingConfig =
    ConfigLoader.loadServing(env).fold(e => fail(s"unexpected errors: $e"), identity)

  private def servingErrors(env: Map[String, String]): Vector[ConfigError] =
    ConfigLoader.loadServing(env).left.toOption.getOrElse(fail("expected configuration errors"))

  private def assertOnly(env: Map[String, String], path: String, fragments: String*): Unit =
    val errs = servingErrors(env)
    assertEquals(errs.map(_.path), Vector(path), errs)
    fragments.foreach(f => assert(errs.head.message.contains(f), errs.head.message))

  // ---- Defaults ---------------------------------------------------------------------------------

  test("packaged defaults: image-standin, baked data root, /tmp audit root, local prompts") {
    assertEquals(
      serving(Map.empty),
      ServingConfig(
        ServingBackend.ImageStandin,
        ImageStandinConfig(
          "/opt/scholarchain/data",
          "/tmp/scholarchain/audit",
          200000,
          4294967296L
        ),
        "prompts",
        RequestRecords.Memory,
        SemanticQueryVectors.Disabled
      )
    )
  }

  test("loadServing needs none of the cloud keys; loadRuntime still loads with the defaults") {
    assert(ConfigLoader.loadServing(Map.empty).isRight)
    assert(ConfigLoader.loadRuntime(runtimeRequired).isRight)
  }

  test("every serving key has a packaged default and exactly one environment binding") {
    val ref = com.typesafe.config.ConfigFactory.parseResources(
      getClass.getClassLoader,
      ConfigLoader.DefaultsResource
    )
    val expected = Vector(
      "SCHOLARCHAIN_SERVING_BACKEND"        -> "services.runtime.serving-backend",
      "SCHOLARCHAIN_DATA_ROOT"              -> "services.runtime.image-standin.data-root",
      "SCHOLARCHAIN_AUDIT_ROOT"             -> "services.runtime.image-standin.audit-root",
      "SCHOLARCHAIN_PROMPTS_DIR"            -> "services.runtime.prompts-dir",
      "SCHOLARCHAIN_DATA_MAX_FILES"         -> "services.runtime.image-standin.max-files",
      "SCHOLARCHAIN_DATA_MAX_TOTAL_BYTES"   -> "services.runtime.image-standin.max-total-bytes",
      "SCHOLARCHAIN_REQUEST_RECORDS"        -> "services.runtime.request-records",
      "SCHOLARCHAIN_SEMANTIC_QUERY_VECTORS" -> "services.runtime.semantic-query-vectors"
    )
    assertEquals(ConfigLoader.ServingKeys, expected.map(_._2))
    expected.foreach { (e, p) =>
      assert(ref.hasPath(p), p)
      assertEquals(ConfigLoader.EnvBindings.filter(_._2 == p), Vector(e -> p), p)
    }
    // The serving keys are not counted among the frozen Phase 10 and 11 runtime keys.
    ConfigLoader.ServingKeys.foreach(k => assert(!ConfigLoader.RuntimeKeys.contains(k), k))
  }

  // ---- Environment overrides --------------------------------------------------------------------

  test("environment overrides every serving key") {
    val c = serving(
      Map(
        "SCHOLARCHAIN_SERVING_BACKEND"        -> "aws",
        "SCHOLARCHAIN_DATA_ROOT"              -> "/srv/data",
        "SCHOLARCHAIN_AUDIT_ROOT"             -> "/var/audit",
        "SCHOLARCHAIN_PROMPTS_DIR"            -> "/opt/scholarchain/prompts",
        "SCHOLARCHAIN_DATA_MAX_FILES"         -> "12",
        "SCHOLARCHAIN_DATA_MAX_TOTAL_BYTES"   -> "8589934592",
        "SCHOLARCHAIN_REQUEST_RECORDS"        -> "dynamodb",
        "SCHOLARCHAIN_SEMANTIC_QUERY_VECTORS" -> "stored-document"
      )
    )
    assertEquals(
      c,
      ServingConfig(
        ServingBackend.Aws,
        ImageStandinConfig("/srv/data", "/var/audit", 12, 8589934592L),
        "/opt/scholarchain/prompts",
        RequestRecords.DynamoDb,
        SemanticQueryVectors.StoredDocument
      )
    )
  }

  // ---- Phase 15 work order 06 ---------------------------------------------------------------------

  test("P15: request-records accepts exactly memory and dynamodb, independently of the backend") {
    assertEquals(RequestRecords.WireValues, Vector("memory", "dynamodb"))
    RequestRecords.values.foreach { v =>
      val c = serving(Map("SCHOLARCHAIN_REQUEST_RECORDS" -> v.wire))
      assertEquals(c, serving(Map.empty).copy(requestRecords = v))
    }
    Seq("DynamoDB", "s3", "memory,dynamodb").foreach { v =>
      assertOnly(
        Map("SCHOLARCHAIN_REQUEST_RECORDS" -> v),
        ServingConfigValidation.RequestRecordsPath,
        "must be one of memory, dynamodb",
        s"was '$v'",
        "SCHOLARCHAIN_REQUEST_RECORDS"
      )
    }
    assertOnly(
      Map("SCHOLARCHAIN_REQUEST_RECORDS" -> "CHANGE_ME"),
      ServingConfigValidation.RequestRecordsPath
    )
  }

  test("P15: semantic-query-vectors accepts exactly disabled and stored-document") {
    assertEquals(SemanticQueryVectors.WireValues, Vector("disabled", "stored-document"))
    SemanticQueryVectors.values.foreach { v =>
      val c = serving(Map("SCHOLARCHAIN_SEMANTIC_QUERY_VECTORS" -> v.wire))
      assertEquals(c, serving(Map.empty).copy(semanticQueryVectors = v))
    }
    Seq("Disabled", "voyage", "stored_document").foreach { v =>
      assertOnly(
        Map("SCHOLARCHAIN_SEMANTIC_QUERY_VECTORS" -> v),
        ServingConfigValidation.SemanticQueryVectorsPath,
        "must be one of disabled, stored-document",
        s"was '$v'",
        "SCHOLARCHAIN_SEMANTIC_QUERY_VECTORS"
      )
    }
  }

  test("P15: a file sets both keys, the environment wins, and blank counts as unset") {
    val f = tempConf(
      """services.runtime.request-records = "dynamodb"
        |services.runtime.semantic-query-vectors = "stored-document"""".stripMargin
    )
    val file = Map("SCHOLARCHAIN_CONFIG_FILE" -> f.toString)
    assertEquals(serving(file).requestRecords, RequestRecords.DynamoDb)
    assertEquals(serving(file).semanticQueryVectors, SemanticQueryVectors.StoredDocument)
    val both = serving(
      file ++ Map(
        "SCHOLARCHAIN_REQUEST_RECORDS"        -> "memory",
        "SCHOLARCHAIN_SEMANTIC_QUERY_VECTORS" -> "disabled"
      )
    )
    assertEquals(both, serving(Map.empty))
    assertEquals(
      serving(Map("SCHOLARCHAIN_REQUEST_RECORDS" -> " ")).requestRecords,
      RequestRecords.Memory
    )
  }

  test("P15: both unknown values are reported at once, also by loadRuntime") {
    val bad = Map(
      "SCHOLARCHAIN_REQUEST_RECORDS"        -> "s3",
      "SCHOLARCHAIN_SEMANTIC_QUERY_VECTORS" -> "voyage"
    )
    val expected = Vector(
      ServingConfigValidation.RequestRecordsPath,
      ServingConfigValidation.SemanticQueryVectorsPath
    )
    assertEquals(servingErrors(bad).map(_.path), expected)
    assertEquals(
      ConfigLoader.loadRuntime(runtimeRequired ++ bad).left.map(_.map(_.path)),
      Left(expected)
    )
  }

  // ---- Data tree bounds (repair round 1, finding P14-1-7) ----------------------------------------

  test("P14-1-7: max-files and max-total-bytes default to 200000 and 4294967296") {
    val s = serving(Map.empty).imageStandin
    assertEquals(s.maxFiles, 200000)
    assertEquals(s.maxTotalBytes, 4294967296L)
  }

  test("P14-1-7: each bound is overridden by its environment variable alone") {
    assertEquals(serving(Map("SCHOLARCHAIN_DATA_MAX_FILES" -> "1")).imageStandin.maxFiles, 1)
    assertEquals(
      serving(Map("SCHOLARCHAIN_DATA_MAX_TOTAL_BYTES" -> "1")).imageStandin.maxTotalBytes,
      1L
    )
  }

  test("P14-1-7: zero and negative bounds are refused, naming the key") {
    Seq("0", "-1").foreach { v =>
      assertOnly(Map("SCHOLARCHAIN_DATA_MAX_FILES" -> v), MF, "must be >= 1", s"was $v")
      assertOnly(Map("SCHOLARCHAIN_DATA_MAX_TOTAL_BYTES" -> v), MB, "must be >= 1", s"was $v")
    }
  }

  test("P14-1-7: bounds are whole numbers that fit their type") {
    assertOnly(Map("SCHOLARCHAIN_DATA_MAX_FILES" -> "1.5"), MF, "whole number")
    assertOnly(Map("SCHOLARCHAIN_DATA_MAX_FILES" -> "2147483648"), MF, "out of range")
    assertOnly(Map("SCHOLARCHAIN_DATA_MAX_TOTAL_BYTES" -> "1e9"), MB, "whole number")
  }

  test("P14-1-7: loadRuntime also refuses a non-positive bound") {
    val errs = ConfigLoader
      .loadRuntime(runtimeRequired + ("SCHOLARCHAIN_DATA_MAX_TOTAL_BYTES" -> "0"))
      .left
      .toOption
      .getOrElse(fail("expected configuration errors"))
    assertEquals(errs.map(_.path), Vector(MB), errs)
  }

  test("a file overrides the defaults and the environment overrides the file") {
    val f = tempConf(
      """services.runtime {
        |  serving-backend = "aws"
        |  prompts-dir = "conf/prompts"
        |  image-standin.data-root = "/file/data"
        |}""".stripMargin
    )
    val fileOnly = serving(Map("SCHOLARCHAIN_CONFIG_FILE" -> f.toString))
    assertEquals(fileOnly.backend, ServingBackend.Aws)
    assertEquals(fileOnly.promptsDir, "conf/prompts")
    assertEquals(fileOnly.imageStandin.dataRoot, "/file/data")
    val both = serving(
      Map(
        "SCHOLARCHAIN_CONFIG_FILE"     -> f.toString,
        "SCHOLARCHAIN_SERVING_BACKEND" -> "image-standin"
      )
    )
    assertEquals(both.backend, ServingBackend.ImageStandin)
  }

  test("a blank environment value counts as unset") {
    assertEquals(
      serving(Map("SCHOLARCHAIN_SERVING_BACKEND" -> "  ")).backend,
      ServingBackend.ImageStandin
    )
  }

  // ---- Invalid values ---------------------------------------------------------------------------

  test("serving-backend accepts only image-standin or aws") {
    Seq("s3-standin", "AWS", "image_standin", "local").foreach { v =>
      assertOnly(
        Map("SCHOLARCHAIN_SERVING_BACKEND" -> v),
        B,
        "must be one of image-standin, aws",
        s"was '$v'",
        "SCHOLARCHAIN_SERVING_BACKEND"
      )
    }
    assertOnly(Map("SCHOLARCHAIN_SERVING_BACKEND" -> "CHANGE_ME"), B)
  }

  test("loadRuntime also refuses an invalid serving backend, naming the key") {
    val errs = ConfigLoader
      .loadRuntime(runtimeRequired + ("SCHOLARCHAIN_SERVING_BACKEND" -> "s3-standin"))
      .left
      .toOption
      .getOrElse(fail("expected configuration errors"))
    assertEquals(errs.map(_.path), Vector(B), errs)
  }

  test("loadRuntime also refuses an invalid serving path") {
    val errs = ConfigLoader
      .loadRuntime(runtimeRequired + ("SCHOLARCHAIN_DATA_ROOT" -> "data"))
      .left
      .toOption
      .getOrElse(fail("expected configuration errors"))
    assertEquals(errs.map(_.path), Vector(D), errs)
  }

  test("a path set from the environment must be absolute") {
    assertOnly(Map("SCHOLARCHAIN_DATA_ROOT" -> "opt/data"), D, "absolute path")
    assertOnly(Map("SCHOLARCHAIN_AUDIT_ROOT" -> "audit"), A, "absolute path")
    assertOnly(
      Map("SCHOLARCHAIN_PROMPTS_DIR" -> "prompts"),
      P,
      "absolute path",
      "set from an environment variable"
    )
  }

  test(
    "data-root and audit-root are absolute even from a file; prompts-dir may be relative there"
  ) {
    val f = tempConf(
      """services.runtime.image-standin.data-root = "data"
        |services.runtime.prompts-dir = "local/prompts"""".stripMargin
    )
    val errs = servingErrors(Map("SCHOLARCHAIN_CONFIG_FILE" -> f.toString))
    assertEquals(errs.map(_.path), Vector(D), errs)
    assert(errs.head.message.contains("container path"), errs.head.message)
  }

  test("paths must be normalized and never the file-system root") {
    Seq("/opt/../etc", "/opt/./data", "/opt//data", "/opt/data/", "/opt/da\tta").foreach { v =>
      assertOnly(Map("SCHOLARCHAIN_DATA_ROOT" -> v), D, "normalized path")
    }
    // '/' as data root is refused, and every audit root then lies inside it.
    val root = servingErrors(Map("SCHOLARCHAIN_DATA_ROOT" -> "/"))
    assertEquals(root.map(_.path), Vector(D, A), root)
    assert(root.head.message.contains("file-system root"), root.head.message)
    assertOnly(Map("SCHOLARCHAIN_PROMPTS_DIR" -> "/opt/prompts/.."), P, "normalized path")
  }

  test("audit-root must not be equal to, inside, or above data-root") {
    Seq("/opt/scholarchain/data", "/opt/scholarchain/data/audit", "/opt/scholarchain").foreach {
      v => assertOnly(Map("SCHOLARCHAIN_AUDIT_ROOT" -> v), A, "must not be equal to, inside")
    }
    // A sibling whose name merely starts with the data root is fine.
    assertEquals(
      serving(
        Map("SCHOLARCHAIN_AUDIT_ROOT" -> "/opt/scholarchain/data-audit")
      ).imageStandin.auditRoot,
      "/opt/scholarchain/data-audit"
    )
  }

  test("an unsupported config-version is refused by loadServing") {
    val f    = tempConf("config-version = 2")
    val errs = servingErrors(Map("SCHOLARCHAIN_CONFIG_FILE" -> f.toString))
    assertEquals(errs.map(_.path), Vector("config-version"), errs)
  }

  // ---- D11: synthesis model ---------------------------------------------------------------------

  test("D11: SCHOLARCHAIN_SYNTHESIS_MODEL_ID sets models.synthesis-model-id in loadRuntime") {
    assertEquals(
      ConfigLoader.EnvBindings.filter(_._1 == "SCHOLARCHAIN_SYNTHESIS_MODEL_ID"),
      Vector("SCHOLARCHAIN_SYNTHESIS_MODEL_ID" -> "models.synthesis-model-id")
    )
    val c = ConfigLoader
      .loadRuntime(runtimeRequired + ("SCHOLARCHAIN_SYNTHESIS_MODEL_ID" -> "claude-haiku-5-5"))
      .fold(e => fail(s"unexpected errors: $e"), identity)
    assertEquals(c.core.models.synthesisModelId, "claude-haiku-5-5")
  }
