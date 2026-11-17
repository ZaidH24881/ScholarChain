package scholarchain.core.config

import java.nio.file.{Files, Path}
import scholarchain.core.YearWindow

/**
 * Phase 5 work order 11, item 4: every integer key is read strictly by every loader. A value must
 * be written as a decimal integer literal; `1.5`, `1.0`, and `1e3` are rejected rather than
 * truncated, and a whole number that does not fit the key's type is a range error. Key-specific
 * range rules are unchanged.
 */
class StrictIntegerConfigSuite extends munit.FunSuite:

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
    val f = Files.createTempFile("scholarchain-strict-int-test", ".conf")
    f.toFile.deleteOnExit()
    Files.writeString(f, body)

  private def withFile(body: String): Map[String, String] =
    Map("SCHOLARCHAIN_CONFIG_FILE" -> tempConf(body).toString)

  private def fullErrors(env: Map[String, String]): Vector[ConfigError] =
    ConfigLoader.load(required ++ env).left.toOption.getOrElse(fail(s"expected errors for $env"))

  private def full(env: Map[String, String]): ScholarChainConfig =
    ConfigLoader.load(required ++ env).fold(e => fail(s"unexpected errors: $e"), identity)

  private def hadoopErrors(env: Map[String, String]): Vector[ConfigError] =
    ConfigLoader.loadHadoop(env).left.toOption.getOrElse(fail(s"expected errors for $env"))

  private def hadoop(env: Map[String, String]): HadoopConfig =
    ConfigLoader.loadHadoop(env).fold(e => fail(s"unexpected errors: $e"), identity)

  private def erErrors(env: Map[String, String]): Vector[ConfigError] =
    ConfigLoader
      .loadEntityResolution(env)
      .left
      .toOption
      .getOrElse(fail(s"expected errors for $env"))

  private val NotWhole = Seq("1.5", "1.0", "1e3")

  private def assertFormatError(errs: Vector[ConfigError], path: String, clue: String): Unit =
    assertEquals(errs.map(_.path), Vector(path), clue)
    assert(errs.head.message.contains("must be a whole number"), s"$clue: ${errs.head.message}")

  // Integer keys read by ConfigLoader.load, with their environment variable where one exists.
  private val fullKeys: Seq[(String, Option[String])] = Seq(
    "neptune.port"                        -> Some("SCHOLARCHAIN_NEPTUNE_PORT"),
    "neptune.query-timeout-ms"            -> Some("SCHOLARCHAIN_NEPTUNE_QUERY_TIMEOUT_MS"),
    "graph.bridge.sample-size"            -> Some("SCHOLARCHAIN_BRIDGE_SAMPLE_SIZE"),
    "graph.bridge.random-seed"            -> Some("SCHOLARCHAIN_BRIDGE_RANDOM_SEED"),
    "graph.community.max-iterations"      -> Some("SCHOLARCHAIN_COMMUNITY_MAX_ITERATIONS"),
    "retrieval.graph-limit"               -> Some("SCHOLARCHAIN_GRAPH_LIMIT"),
    "retrieval.vector-limit"              -> Some("SCHOLARCHAIN_VECTOR_LIMIT"),
    "retrieval.max-path-depth"            -> Some("SCHOLARCHAIN_MAX_PATH_DEPTH"),
    "retrieval.context-token-budget"      -> Some("SCHOLARCHAIN_CONTEXT_TOKEN_BUDGET"),
    "operations.synchronous-deadline-ms"  -> Some("SCHOLARCHAIN_SYNC_DEADLINE_MS"),
    "operations.downstream-timeout-ms"    -> Some("SCHOLARCHAIN_DOWNSTREAM_TIMEOUT_MS"),
    "operations.max-workflow-retries"     -> Some("SCHOLARCHAIN_MAX_WORKFLOW_RETRIES"),
    "operations.max-concurrent-llm-calls" -> Some("SCHOLARCHAIN_MAX_CONCURRENT_LLM_CALLS")
  )

  // Integer keys read by ConfigLoader.loadHadoop.
  private val hadoopKeys: Seq[(String, Option[String])] = Seq(
    "hadoop.blocking.max-block-size"       -> Some("SCHOLARCHAIN_HADOOP_MAX_BLOCK_SIZE"),
    "hadoop.teams.oversize-team-threshold" -> Some("SCHOLARCHAIN_HADOOP_OVERSIZE_TEAM_THRESHOLD"),
    "hadoop.rejects.max-excerpt-chars"     -> Some("SCHOLARCHAIN_HADOOP_REJECT_MAX_EXCERPT_CHARS"),
    "hadoop.reducers.default"              -> Some("SCHOLARCHAIN_HADOOP_DEFAULT_REDUCERS"),
    "hadoop.reducers.blocking"             -> None
  )

  test("the environment variables used by this suite are the loader's bindings for those keys") {
    val bindings = ConfigLoader.EnvBindings.toMap
    (fullKeys ++ hadoopKeys).foreach { (path, envO) =>
      envO.foreach(env => assertEquals(bindings.get(env), Some(path), env))
      if envO.isEmpty then assert(!bindings.values.exists(_ == path), path)
    }
  }

  // config-version

  test("config-version = 1.5 is rejected by every loader, not loaded as 1") {
    val env = withFile("config-version = 1.5")
    assertFormatError(fullErrors(env), "config-version", "load")
    assertFormatError(hadoopErrors(env), "config-version", "loadHadoop")
    assertFormatError(erErrors(env), "config-version", "loadEntityResolution")
    assert(fullErrors(env).head.message.contains("'1.5'"), fullErrors(env).head.message)
  }

  test("config-version written as 1.0 or 1e0 in a file is rejected by every loader") {
    Seq("1.0", "1e0").foreach { v =>
      val env = withFile(s"config-version = $v")
      assertFormatError(fullErrors(env), "config-version", s"load $v")
      assertFormatError(hadoopErrors(env), "config-version", s"loadHadoop $v")
      assertFormatError(erErrors(env), "config-version", s"loadEntityResolution $v")
    }
  }

  test("config-version: a whole number too large for an Int is a range error") {
    val errs = fullErrors(withFile("config-version = 99999999999"))
    assertEquals(errs.map(_.path), Vector("config-version"))
    assert(errs.head.message.contains("out of range"), errs.head.message)
    assert(!errs.head.message.contains("whole number"), errs.head.message)
  }

  // Full-loader key families: neptune, graph.bridge, graph.community, retrieval, operations.

  test("full loader: each integer key rejects 1.5, 1.0, and 1e3 written in a file") {
    fullKeys.foreach { (path, _) =>
      NotWhole.foreach { v =>
        assertFormatError(fullErrors(withFile(s"$path = $v")), path, s"$path = $v")
      }
    }
  }

  test("full loader: each integer key rejects 1.5 and 1.0 from the environment") {
    fullKeys.foreach { (path, envO) =>
      val env = envO.getOrElse(fail(s"$path has no environment binding"))
      Seq("1.5", "1.0").foreach { v =>
        assertFormatError(fullErrors(Map(env -> v)), path, s"$env=$v")
      }
    }
  }

  test("full loader: graph window years reject 1.5 and 1.0 written in a file") {
    Seq("start-year", "end-year").foreach { field =>
      Seq("2015.5", "2015.0").foreach { v =>
        val start = if field == "start-year" then v else "2015"
        val end   = if field == "end-year" then v else "2026"
        val env   = withFile(
          s"""graph.windows = [ { name = "w", start-year = $start, end-year = $end } ]
             |graph.default-window = "w"
             |""".stripMargin
        )
        assertFormatError(fullErrors(env), s"graph.windows[0].$field", s"$field = $v")
      }
    }
  }

  test("full loader: whole values for every integer key still load") {
    val env = withFile(
      """config-version = 1
        |neptune { port = 8183, query-timeout-ms = 6000 }
        |graph {
        |  windows = [ { name = "w", start-year = 2010, end-year = 2020 } ]
        |  default-window = "w"
        |  bridge { sample-size = 128, random-seed = -7 }
        |  community { max-iterations = 30 }
        |}
        |retrieval { graph-limit = 90, vector-limit = 40, max-path-depth = 5, context-token-budget = 8000 }
        |operations {
        |  synchronous-deadline-ms = 14000
        |  downstream-timeout-ms = 4000
        |  max-workflow-retries = 0
        |  max-concurrent-llm-calls = 3
        |}
        |""".stripMargin
    )
    val c = full(env)
    assertEquals(c.configVersion, 1)
    assertEquals(c.neptune.port, 8183)
    assertEquals(c.neptune.queryTimeoutMs, 6000)
    assertEquals(c.graph.window("w"), Some(YearWindow(2010, 2020)))
    assertEquals(c.graph.bridge, BridgeConfig("approx-betweenness", 128, -7L))
    assertEquals(c.graph.community.maxIterations, 30)
    assertEquals(c.retrieval, RetrievalConfig(90, 40, 5, 8000, "fusion-v1"))
    assertEquals(c.operations, OperationsConfig(14000, 4000, 0, 3))
    // Environment strings with surrounding spaces are still whole numbers.
    val fromEnv = full(
      Map("SCHOLARCHAIN_NEPTUNE_PORT" -> " 8184 ", "SCHOLARCHAIN_BRIDGE_RANDOM_SEED" -> "-9")
    )
    assertEquals(fromEnv.neptune.port, 8184)
    assertEquals(fromEnv.graph.bridge.randomSeed, -9L)
  }

  test("full loader: existing range rules still apply to whole values") {
    assertEquals(
      fullErrors(Map("SCHOLARCHAIN_NEPTUNE_PORT" -> "0")).map(_.path),
      Vector("neptune.port")
    )
    assertEquals(
      fullErrors(Map("SCHOLARCHAIN_MAX_WORKFLOW_RETRIES" -> "-1")).map(_.path),
      Vector("operations.max-workflow-retries")
    )
  }

  test("full loader: an Int key out of the Int range, and the Long seed out of the Long range") {
    val tooBigInt = fullErrors(Map("SCHOLARCHAIN_GRAPH_LIMIT" -> "99999999999"))
    assertEquals(tooBigInt.map(_.path), Vector("retrieval.graph-limit"))
    assert(
      tooBigInt.head.message.contains(s"must be in [${Int.MinValue}, ${Int.MaxValue}]"),
      tooBigInt.head.message
    )
    // random-seed is a Long: a value beyond the Int range loads.
    assertEquals(
      full(Map("SCHOLARCHAIN_BRIDGE_RANDOM_SEED" -> "99999999999")).graph.bridge.randomSeed,
      99999999999L
    )
    val tooBigLong = fullErrors(Map("SCHOLARCHAIN_BRIDGE_RANDOM_SEED" -> "99999999999999999999"))
    assertEquals(tooBigLong.map(_.path), Vector("graph.bridge.random-seed"))
    assert(
      tooBigLong.head.message.contains(s"must be in [${Long.MinValue}, ${Long.MaxValue}]"),
      tooBigLong.head.message
    )
    assert(!tooBigLong.head.message.contains("whole number"), tooBigLong.head.message)
  }

  // Hadoop key families: blocking, teams, rejects, reducers (an integer map).

  test("hadoop loader: each integer key rejects 1.5, 1.0, and 1e3 written in a file") {
    hadoopKeys.foreach { (path, _) =>
      NotWhole.foreach { v =>
        assertFormatError(hadoopErrors(withFile(s"$path = $v")), path, s"$path = $v")
      }
    }
  }

  test("hadoop loader: each env-bound integer key rejects 1.5 and 1.0 from the environment") {
    hadoopKeys.collect { case (path, Some(env)) => (path, env) }.foreach { (path, env) =>
      Seq("1.5", "1.0").foreach { v =>
        assertFormatError(hadoopErrors(Map(env -> v)), path, s"$env=$v")
      }
    }
  }

  test("hadoop loader: whole values for every integer key still load") {
    val h = hadoop(
      withFile(
        """hadoop {
          |  blocking.max-block-size = 500
          |  teams.oversize-team-threshold = 50
          |  rejects.max-excerpt-chars = 256
          |  reducers { default = 6, blocking = 12, "dotted.job" = 3 }
          |}
          |""".stripMargin
      ) + ("SCHOLARCHAIN_HADOOP_DEFAULT_REDUCERS" -> "7")
    )
    assertEquals(h.blocking.maxBlockSize, 500)
    assertEquals(h.teams.oversizeTeamThreshold, 50)
    assertEquals(h.rejects.maxExcerptChars, 256)
    assertEquals(h.reducersFor("default"), 7)
    assertEquals(h.reducersFor("blocking"), 12)
    assertEquals(h.reducersFor("dotted.job"), 3)
  }

  test("hadoop loader: a reducer count too large for an Int is a range error") {
    val errs = hadoopErrors(withFile("hadoop.reducers.blocking = 99999999999"))
    assertEquals(errs.map(_.path), Vector("hadoop.reducers.blocking"))
    assert(errs.head.message.contains("out of range"), errs.head.message)
  }
