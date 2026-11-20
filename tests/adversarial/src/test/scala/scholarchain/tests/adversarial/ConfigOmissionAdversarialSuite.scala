package scholarchain.tests.adversarial

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import scholarchain.core.config.{ConfigError, ConfigLoader, ScholarChainRuntimeConfig}
import scholarchain.services.Main
import SvcAdv.{required, CapturingLog}

/**
 * Work order 08, category 21: configuration omissions. Required keys that are missing, blank, or
 * the placeholder `CHANGE_ME`; bounds (B02b-10, `work-order-02b-report.md`); the region (R3,
 * asserted as documented current behaviour); and the services refusing to start without a usable
 * API key. Everything goes through the production `ConfigLoader.loadRuntime` and
 * `services.Main.start`.
 */
class ConfigOmissionAdversarialSuite extends munit.FunSuite:

  private def hoconFile(text: String): String =
    val f = Files.createTempFile("scholarchain-adv-runtime", ".conf")
    Files.writeString(f, text, StandardCharsets.UTF_8)
    f.toFile.deleteOnExit()
    f.toString

  private def load(
      env: Map[String, String] = required,
      hocon: String = ""
  ): Either[Vector[ConfigError], ScholarChainRuntimeConfig] =
    val file =
      if hocon.isEmpty then Map.empty else Map(ConfigLoader.ConfigFileEnv -> hoconFile(hocon))
    ConfigLoader.loadRuntime(env ++ file)

  private def paths(r: Either[Vector[ConfigError], ScholarChainRuntimeConfig]): Set[String] =
    r.left.toOption.toVector.flatten.map(_.path).toSet

  private val envOf: Map[String, String] = ConfigLoader.EnvBindings.map((e, p) => p -> e).toMap

  test("21. the fixture configuration loads, with the home region us-east-2") {
    val c = load().fold(e => fail(e.mkString("; ")), identity)
    assertEquals(c.core.aws.region, "us-east-2")
  }

  test("21. every required key that is missing, blank, or CHANGE_ME fails loading and is named") {
    val keys = ConfigLoader.RequiredKeys ++ ConfigLoader.RuntimeRequiredKeys
    assertEquals(keys.size, 17)
    val missed = keys.flatMap { key =>
      val env = envOf.getOrElse(key, fail(s"no environment binding for required key $key"))
      Vector(
        "missing"   -> (required - env),
        "blank"     -> (required + (env -> "   ")),
        "CHANGE_ME" -> (required + (env -> "CHANGE_ME"))
      )
        .flatMap((variant, e) => Option.when(!paths(load(e)).contains(key))(s"$key ($variant)"))
    }
    assertEquals(missed, Vector.empty[String])
  }

  test("21. CHANGE_ME in the configuration file is refused for required and optional keys alike") {
    val req =
      load(required - "SCHOLARCHAIN_REPORTS_BUCKET", """storage.reports-bucket = "CHANGE_ME"""")
    assert(paths(req).contains("storage.reports-bucket"), req)
    val arnEnv = load(required + ("SCHOLARCHAIN_API_KEY_SECRET_ARN" -> "CHANGE_ME"))
    assert(paths(arnEnv).contains("services.auth.api-key-secret-arn"), arnEnv)
    val arnFile = load(hocon = """services.auth.api-key-secret-arn = """"")
    assert(paths(arnFile).contains("services.auth.api-key-secret-arn"), arnFile)
    val endpoint = load(hocon = """storage.aws.endpoint-override = "CHANGE_ME"""")
    assert(paths(endpoint).contains("storage.aws.endpoint-override"), endpoint)
  }

  test("21. a secret pasted in place of a key name or ARN is refused and never echoed") {
    val secret = "sk-live-0f9e8d7c6b5a4321-SECRET"
    val cases  = Vector(
      "SCHOLARCHAIN_API_KEY_ENV"                 -> "services.auth.api-key-env",
      "SCHOLARCHAIN_API_KEY_SECRET_ARN"          -> "services.auth.api-key-secret-arn",
      "SCHOLARCHAIN_EXTERNAL_API_KEY_SECRET_ARN" -> "secrets.external-api-key-secret-arn"
    )
    cases.foreach { (env, path) =>
      val r = load(required + (env -> secret))
      assert(paths(r).contains(path), r)
      val text = r.left.toOption.toVector.flatten.map(e => e.path + " " + e.message).mkString("\n")
      assert(!text.contains(secret.drop(3).take(12)), text)
    }
  }

  test("21. B02b-10: storage client timeouts and retry delays have an upper bound") {
    val week = 7L * 24L * 3600L * 1000L
    val keys = Vector(
      "storage.aws.api-call-timeout-ms",
      "storage.aws.connection-timeout-ms",
      "storage.aws.socket-timeout-ms",
      "storage.retry.max-delay-ms",
      "storage.retry.total-deadline-ms"
    )
    val accepted = keys.filter(k => load(hocon = s"$k = $week").isRight)
    assertEquals(
      accepted,
      Vector.empty[String],
      s"these keys accept $week ms (7 days), so a storage call may be configured to hang for days"
    )
  }

  test("21. out-of-range services, operations, and Neptune values are refused and named") {
    val cases = Vector(
      "services.http.worker-threads"           -> "0",
      "services.http.port"                     -> "0",
      "services.http.max-body-bytes"           -> "100",
      "services.auth.header-name"              -> "\"X Api Key\"",
      "services.auth.secret-cache-ttl-ms"      -> "0",
      "services.query.async-workers"           -> "100",
      "services.query.idempotency-ttl-seconds" -> "10",
      "services.graph.timeout-ms"              -> "999999",
      "services.resilience.retry-max-attempts" -> "11",
      "operations.synchronous-deadline-ms"     -> "0",
      "neptune.query-timeout-ms"               -> "0",
      "services.query.max-question-chars"      -> "1.5"
    )
    val notRefused = cases.flatMap { (k, v) =>
      Option.when(!paths(load(hocon = s"$k = $v")).contains(k))(s"$k = $v")
    }
    assertEquals(notRefused, Vector.empty[String])
  }

  test(
    "21. R3 (documented current behaviour): the home region and any well-formed non-home region load"
  ) {
    def region(v: String) = load(required + ("SCHOLARCHAIN_AWS_REGION" -> v))
    // Current behaviour, asserted as documentation (R3, B02-5, carried forward to Phase 12): the
    // region is checked for shape only and is not pinned to the home region us-east-2, so the home
    // region and non-home regions such as us-west-2 load alike. Ruling 9a (work order 32): no
    // us-east-1 test value remains here.
    Vector("us-east-2", "us-west-2", "eu-central-1", "ap-southeast-2").foreach { v =>
      assert(region(v).isRight, s"$v: ${region(v)}")
    }
    Vector("US-EAST-2", "useast2", "us_east_2", "us-east-2a", "us-east").foreach { v =>
      assert(paths(region(v)).contains("aws.region"), s"$v: ${region(v)}")
    }
  }

  test("R10b. services.query.max-records outside 1..1000 fails loading and is named") {
    val key = "services.query.max-records"
    // the bounds themselves load, and the packaged default is 100
    Vector(1, 1000).foreach { v =>
      val c =
        load(hocon = s"$key = $v").fold(e => fail(s"$key = $v: ${e.mkString("; ")}"), identity)
      assertEquals(c.services.query.maxRecords, v)
    }
    assertEquals(load().map(_.services.query.maxRecords), Right(100))
    val bad        = Vector("0", "-1", "1001", "100000", "2147483648", "1.5", "\"many\"", "\"\"")
    val notRefused =
      bad.flatMap(v => Option.when(!paths(load(hocon = s"$key = $v")).contains(key))(v))
    assertEquals(notRefused, Vector.empty[String], s"$key values that load")
    // an out-of-range value keeps the services from starting
    val env = required ++ Map(
      "SCHOLARCHAIN_HTTP_BIND_HOST" -> "127.0.0.1",
      "SCHOLARCHAIN_HTTP_PORT"      -> "38919",
      "SCHOLARCHAIN_API_KEY_ENV"    -> "ADV_SERVICES_KEY",
      "ADV_SERVICES_KEY"            -> "adv-services-key-0123456789abcdef",
      ConfigLoader.ConfigFileEnv    -> hoconFile(s"$key = 1001")
    )
    Main.start(Vector.empty, env, _ => None, CapturingLog()) match
      case Left(msg)                    => assert(msg.contains(key), msg)
      case Right((server, composition)) =>
        server.stop()
        composition.close()
        fail(s"the services started with $key = 1001")
  }

  test(
    "21. SCHOLARCHAIN_CONFIG_FILE naming a missing file, and an unknown config-version, fail loading"
  ) {
    val missing = ConfigLoader.loadRuntime(
      required + (ConfigLoader.ConfigFileEnv -> "/nonexistent/scholarchain-adv.conf")
    )
    assert(paths(missing).contains(ConfigLoader.ConfigFileEnv), missing)
    val version = load(hocon = "config-version = 2")
    assert(paths(version).contains("config-version"), version)
  }

  test(
    "21. the services refuse to start when the API key variable is missing, blank, or CHANGE_ME"
  ) {
    val base = required ++ Map(
      "SCHOLARCHAIN_HTTP_BIND_HOST" -> "127.0.0.1",
      "SCHOLARCHAIN_HTTP_PORT"      -> "38917",
      "SCHOLARCHAIN_API_KEY_ENV"    -> "ADV_SERVICES_KEY"
    )
    val variants = Vector(
      "missing"   -> base,
      "blank"     -> (base + ("ADV_SERVICES_KEY" -> "  ")),
      "CHANGE_ME" -> (base + ("ADV_SERVICES_KEY" -> "CHANGE_ME")),
      "dots"      -> (base + ("ADV_SERVICES_KEY" -> "..."))
    )
    val started = variants.flatMap { (name, env) =>
      Main.start(Vector.empty, env, _ => None, CapturingLog()) match
        case Left(msg) =>
          assert(msg.contains("ADV_SERVICES_KEY"), msg)
          None
        case Right((server, composition)) =>
          server.stop()
          composition.close()
          Some(name)
    }
    assertEquals(started, Vector.empty[String])
  }
