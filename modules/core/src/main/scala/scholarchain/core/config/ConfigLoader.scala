package scholarchain.core.config

import com.typesafe.config.{
  Config,
  ConfigException,
  ConfigFactory,
  ConfigParseOptions,
  ConfigRenderOptions,
  ConfigResolveOptions,
  ConfigValueType
}
import java.io.File
import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal
import scholarchain.core.YearWindow

/**
 * Layers ScholarChain configuration. Precedence, highest first:
 *
 *   1. explicit environment variables listed in [[ConfigLoader.EnvBindings]];
 *   2. the optional external HOCON file whose path is in `SCHOLARCHAIN_CONFIG_FILE`;
 *   3. the packaged, versioned defaults `scholarchain-reference.conf` (`config-version = 1`).
 *
 * The environment is injected as a `Map[String, String]`; the loader never reads the process
 * environment or JVM system properties itself (HOCON substitutions resolve with `noSystem`), so
 * tests are hermetic. A blank environment value counts as unset. The literal placeholder
 * `CHANGE_ME` counts as missing for required keys; on an optional key that is present it is
 * rejected as an invalid placeholder value. Every integer key is read strictly: a value must be
 * written as a decimal integer literal (`1.5`, `1.0`, and `1e3` are rejected, never truncated), and
 * a whole number that does not fit the key's type is a range error. The loader never reads secret
 * values.
 */
object ConfigLoader:

  val DefaultsResource: String = "scholarchain-reference.conf"
  val ConfigFileEnv: String    = "SCHOLARCHAIN_CONFIG_FILE"
  val Placeholder: String      = "CHANGE_ME"

  /** Config versions this loader understands. A new version needs a loader change and a test. */
  val SupportedConfigVersions: Set[Int] = Set(1)

  /** Environment variable to HOCON path. Lists (graph windows) are configured by file only. */
  val EnvBindings: Vector[(String, String)] = Vector(
    "SCHOLARCHAIN_ENVIRONMENT"                     -> "application.environment",
    "SCHOLARCHAIN_AWS_REGION"                      -> "aws.region",
    "SCHOLARCHAIN_AWS_ACCOUNT_ID"                  -> "aws.account-id",
    "SCHOLARCHAIN_RAW_BUCKET"                      -> "storage.raw-bucket",
    "SCHOLARCHAIN_CURATED_BUCKET"                  -> "storage.curated-bucket",
    "SCHOLARCHAIN_GRAPH_BUCKET"                    -> "storage.graph-bucket",
    "SCHOLARCHAIN_RAG_BUCKET"                      -> "storage.rag-bucket",
    "SCHOLARCHAIN_RAW_PREFIX"                      -> "storage.raw-prefix",
    "SCHOLARCHAIN_CURATED_PREFIX"                  -> "storage.curated-prefix",
    "SCHOLARCHAIN_GRAPH_PREFIX"                    -> "storage.graph-prefix",
    "SCHOLARCHAIN_RAG_PREFIX"                      -> "storage.rag-prefix",
    "SCHOLARCHAIN_NEPTUNE_ENDPOINT"                -> "neptune.endpoint",
    "SCHOLARCHAIN_NEPTUNE_PORT"                    -> "neptune.port",
    "SCHOLARCHAIN_NEPTUNE_QUERY_TIMEOUT_MS"        -> "neptune.query-timeout-ms",
    "SCHOLARCHAIN_DYNAMODB_TABLE_PREFIX"           -> "dynamodb.table-prefix",
    "SCHOLARCHAIN_VECTOR_BUCKET"                   -> "s3-vectors.vector-bucket",
    "SCHOLARCHAIN_VECTOR_INDEX_RESEARCHERS"        -> "s3-vectors.indexes.researchers",
    "SCHOLARCHAIN_VECTOR_INDEX_COMMUNITIES"        -> "s3-vectors.indexes.communities",
    "SCHOLARCHAIN_VECTOR_INDEX_ABSTRACTS"          -> "s3-vectors.indexes.abstracts",
    "SCHOLARCHAIN_VECTOR_INDEX_PATHS"              -> "s3-vectors.indexes.paths",
    "SCHOLARCHAIN_VECTOR_INDEX_TOPIC_INSTITUTIONS" -> "s3-vectors.indexes.topic-institutions",
    "SCHOLARCHAIN_OPENSEARCH_ENABLED"              -> "opensearch.enabled",
    "SCHOLARCHAIN_OPENSEARCH_ENDPOINT"             -> "opensearch.endpoint",
    "SCHOLARCHAIN_EMBEDDING_MODEL_ID"              -> "models.embedding-model-id",
    "SCHOLARCHAIN_SYNTHESIS_MODEL_ID"              -> "models.synthesis-model-id",
    "SCHOLARCHAIN_VERIFICATION_MODEL_ID"           -> "models.verification-model-id",
    "SCHOLARCHAIN_EXTERNAL_API_KEY_SECRET_ARN"     -> "secrets.external-api-key-secret-arn",
    "SCHOLARCHAIN_ER_POLICY_VERSION"               -> "entity-resolution.policy-version",
    "SCHOLARCHAIN_ER_ACCEPT_THRESHOLD"             -> "entity-resolution.accept-threshold",
    "SCHOLARCHAIN_ER_REJECT_THRESHOLD"             -> "entity-resolution.reject-threshold",
    "SCHOLARCHAIN_ER_LLM_BAND_MIN"                 -> "entity-resolution.llm-band-min",
    "SCHOLARCHAIN_ER_LLM_BAND_MAX"                 -> "entity-resolution.llm-band-max",
    "SCHOLARCHAIN_ER_LLM_MAX_CALLS"                -> "entity-resolution.llm-max-calls",
    "SCHOLARCHAIN_ER_ADJUDICATION_MODEL_ID"        -> "entity-resolution.adjudication-model-id",
    "SCHOLARCHAIN_GRAPH_POLICY_VERSION"            -> "graph.policy-version",
    "SCHOLARCHAIN_GRAPH_DEFAULT_WINDOW"            -> "graph.default-window",
    "SCHOLARCHAIN_BRIDGE_ALGORITHM"                -> "graph.bridge.algorithm",
    "SCHOLARCHAIN_BRIDGE_SAMPLE_SIZE"              -> "graph.bridge.sample-size",
    "SCHOLARCHAIN_BRIDGE_RANDOM_SEED"              -> "graph.bridge.random-seed",
    "SCHOLARCHAIN_COMMUNITY_ALGORITHM"             -> "graph.community.algorithm",
    "SCHOLARCHAIN_COMMUNITY_MAX_ITERATIONS"        -> "graph.community.max-iterations",
    "SCHOLARCHAIN_GRAPH_LIMIT"                     -> "retrieval.graph-limit",
    "SCHOLARCHAIN_VECTOR_LIMIT"                    -> "retrieval.vector-limit",
    "SCHOLARCHAIN_MAX_PATH_DEPTH"                  -> "retrieval.max-path-depth",
    "SCHOLARCHAIN_CONTEXT_TOKEN_BUDGET"            -> "retrieval.context-token-budget",
    "SCHOLARCHAIN_FUSION_POLICY_VERSION"           -> "retrieval.fusion-policy-version",
    "SCHOLARCHAIN_SYNC_DEADLINE_MS"                -> "operations.synchronous-deadline-ms",
    "SCHOLARCHAIN_DOWNSTREAM_TIMEOUT_MS"           -> "operations.downstream-timeout-ms",
    "SCHOLARCHAIN_MAX_WORKFLOW_RETRIES"            -> "operations.max-workflow-retries",
    "SCHOLARCHAIN_MAX_CONCURRENT_LLM_CALLS"        -> "operations.max-concurrent-llm-calls",
    "SCHOLARCHAIN_HADOOP_POLICY_VERSION"           -> "hadoop.policy-version",
    "SCHOLARCHAIN_HADOOP_MAX_BLOCK_SIZE"           -> "hadoop.blocking.max-block-size",
    "SCHOLARCHAIN_HADOOP_OVERSIZE_BLOCK_POLICY"    -> "hadoop.blocking.oversize-policy",
    "SCHOLARCHAIN_HADOOP_OVERSIZE_TEAM_THRESHOLD"  -> "hadoop.teams.oversize-team-threshold",
    "SCHOLARCHAIN_HADOOP_DEFAULT_REDUCERS"         -> "hadoop.reducers.default",
    "SCHOLARCHAIN_HADOOP_INTERMEDIATE_CODEC"       -> "hadoop.intermediate-compression-codec",
    "SCHOLARCHAIN_HADOOP_REJECT_MAX_EXCERPT_CHARS" -> "hadoop.rejects.max-excerpt-chars"
  )

  /** Keys with no packaged default; loading fails until they are supplied. */
  val RequiredKeys: Vector[String] = Vector(
    "application.environment",
    "aws.region",
    "aws.account-id",
    "storage.raw-bucket",
    "storage.curated-bucket",
    "storage.graph-bucket",
    "storage.rag-bucket",
    "neptune.endpoint",
    "dynamodb.table-prefix",
    "s3-vectors.vector-bucket",
    "models.embedding-model-id",
    "models.synthesis-model-id",
    "models.verification-model-id"
  )

  private val envFor: Map[String, String] = EnvBindings.map((e, p) => p -> e).toMap

  /** Convenience for entry points: load from the real process environment. */
  def loadFromProcessEnvironment(): Either[Vector[ConfigError], ScholarChainConfig] =
    load(sys.env)

  def load(env: Map[String, String]): Either[Vector[ConfigError], ScholarChainConfig] =
    load(env, DefaultsResource)

  def load(
      env: Map[String, String],
      defaultsResource: String
  ): Either[Vector[ConfigError], ScholarChainConfig] =
    layered(env, defaultsResource).flatMap(read)

  /**
   * Load only `config-version` and the `hadoop` section, with the same layering as [[load]]. This
   * is the only entry point that reads the `hadoop` section, and it requires that section: a
   * missing or malformed `hadoop` key fails here. [[load]] never reads the section, so services and
   * rag load without it and are not affected by `SCHOLARCHAIN_HADOOP_*` variables
   * (`docs/agent-runs/phase-04/rulings-04.md` item 3). A Hadoop job needs no bucket, endpoint,
   * Region, account, or model value to read its own bounds, so this does not require the keys in
   * [[RequiredKeys]].
   */
  def loadHadoop(env: Map[String, String]): Either[Vector[ConfigError], HadoopConfig] =
    loadHadoop(env, DefaultsResource)

  def loadHadoop(
      env: Map[String, String],
      defaultsResource: String
  ): Either[Vector[ConfigError], HadoopConfig] =
    layered(env, defaultsResource).flatMap { c =>
      val r = Reader(c)
      checkVersion(r, r.wholeInt("config-version"))
      val hadoop = readHadoop(r)
      val errs   = r.errors.distinct.toVector
      hadoop match
        case Some(h) if errs.isEmpty =>
          val rangeErrors = ConfigValidation.hadoopErrors(h)
          if rangeErrors.isEmpty then Right(h) else Left(rangeErrors)
        case _ => Left(errs)
    }

  /**
   * Load only `config-version` and the `entity-resolution` section, with the same layering as
   * [[load]]. It requires none of the keys in [[RequiredKeys]] (no bucket, endpoint, Region,
   * account, or cloud model value), so local queue generation and evaluation can run. It applies
   * the same read and validation rules to the keys it reads as [[load]] does
   * ([[ConfigValidation.entityResolutionErrors]]), so both loaders accept and reject the same
   * `entity-resolution` values. [[load]] is unchanged and still requires every cloud key.
   */
  def loadEntityResolution(
      env: Map[String, String]
  ): Either[Vector[ConfigError], EntityResolutionConfig] =
    loadEntityResolution(env, DefaultsResource)

  def loadEntityResolution(
      env: Map[String, String],
      defaultsResource: String
  ): Either[Vector[ConfigError], EntityResolutionConfig] =
    layered(env, defaultsResource).flatMap { c =>
      val r = Reader(c)
      checkVersion(r, r.wholeInt("config-version"))
      val er   = readEntityResolution(r)
      val errs = r.errors.distinct.toVector
      er match
        case Some(e) if errs.isEmpty =>
          val rangeErrors = ConfigValidation.entityResolutionErrors(e)
          if rangeErrors.isEmpty then Right(e) else Left(rangeErrors)
        case _ => Left(errs)
    }

  private def checkVersion(r: Reader, version: Option[Int]): Unit =
    version.foreach { v =>
      if !SupportedConfigVersions.contains(v) then
        r.fail(
          "config-version",
          s"Unsupported config-version $v; this loader supports ${SupportedConfigVersions.toSeq.sorted.mkString(", ")}"
        )
    }

  private def set(env: Map[String, String], name: String): Option[String] =
    env.get(name).map(_.trim).filter(_.nonEmpty)

  private def layered(
      env: Map[String, String],
      resource: String
  ): Either[Vector[ConfigError], Config] =
    try
      val strict   = ConfigParseOptions.defaults().setAllowMissing(false)
      val defaults = ConfigFactory.parseResources(getClass.getClassLoader, resource, strict)
      val file     = set(env, ConfigFileEnv) match
        case None       => Right(ConfigFactory.empty())
        case Some(path) =>
          val f = new File(path)
          if !f.isFile || !f.canRead then
            Left(
              Vector(
                ConfigError(
                  ConfigFileEnv,
                  s"$ConfigFileEnv names '$path', which is not a readable file; fix the path or unset it"
                )
              )
            )
          else Right(ConfigFactory.parseFile(f, strict))
      file.map { fileConf =>
        val overrides = EnvBindings.flatMap((name, path) => set(env, name).map(path -> _)).toMap
        ConfigFactory
          .parseMap(overrides.asJava, "environment variables")
          .withFallback(fileConf)
          .withFallback(defaults)
          .resolve(ConfigResolveOptions.noSystem())
      }
    catch case e: ConfigException => Left(Vector(ConfigError("(parse)", e.getMessage)))

  /** An optional minus sign followed by decimal digits only: no point, exponent, or plus sign. */
  private val IntegerLiteral = "^-?[0-9]+$".r

  // Accumulates every problem of one load call. The buffer is local to a single `read` invocation
  // and never shared between threads.
  private final class Reader(c: Config):
    val errors = scala.collection.mutable.ArrayBuffer.empty[ConfigError]

    private def hint(path: String): String =
      envFor.get(path) match
        case Some(e) =>
          s"set environment variable $e or define '$path' in the file named by $ConfigFileEnv"
        case None => s"define '$path' in the file named by $ConfigFileEnv"

    def fail(path: String, msg: String): Unit = errors += ConfigError(path, msg)

    def has(path: String): Boolean = c.hasPath(path)

    private def attempt[A](path: String)(f: => A): Option[A] =
      try Some(f)
      catch
        case _: ConfigException.Missing | _: ConfigException.Null =>
          fail(path, s"Missing required configuration '$path': ${hint(path)}")
          None
        case e: ConfigException.WrongType =>
          fail(path, s"Configuration '$path' has the wrong type: ${e.getMessage}")
          None
        case NonFatal(e) =>
          fail(path, s"Configuration '$path' is invalid: ${e.getMessage}")
          None

    def str(path: String): Option[String] =
      attempt(path)(c.getString(path)).flatMap { s =>
        if s.trim.isEmpty || s.trim == Placeholder then
          fail(
            path,
            s"Missing required configuration '$path' (blank or $Placeholder): ${hint(path)}"
          )
          None
        else Some(s.trim)
      }

    /**
     * An optional key. Absent (or `null`) is `Some(None)`. A key that is present but blank or set
     * to the placeholder `CHANGE_ME` is rejected as an invalid placeholder value, never silently
     * treated as absent, so a template value left in a file is caught. The message does not call
     * the key required, because it may be optional in the current configuration (for example
     * `entity-resolution.adjudication-model-id` while `llm-max-calls = 0`).
     */
    def optStr(path: String): Option[Option[String]] =
      if !c.hasPath(path) then Some(None)
      else
        attempt(path)(c.getString(path)).flatMap { s =>
          if s.trim.isEmpty || s.trim == Placeholder then
            fail(
              path,
              s"Configuration '$path' is set to a blank value or the placeholder $Placeholder, " +
                s"which is not a valid value: remove '$path' to leave it unset where it is " +
                s"optional, or ${hint(path)} with a real value"
            )
            None
          else Some(Some(s.trim))
        }

    /**
     * The integer text of a NUMBER or STRING value at `key` of `conf`, reported as `path`. It
     * rejects every value that is not written as a decimal integer literal (`1.5`, `1.0`, `1e3`,
     * `+1`, booleans, lists, objects, and non-integer strings) instead of truncating it as
     * `Config.getInt` and `Config.getLong` do.
     *
     * The check is on the value's text, not its unwrapped type: Typesafe Config parses a file
     * literal whose value is whole, such as `1.0` or `1e3`, into an integer value
     * (`ConfigNumber.newNumber` collapses a double equal to its long value) and keeps only the
     * original text, so `unwrapped` (and `render`, which prints `unwrapped`) would show `1.0` as
     * `1`. `Config.getString` on a number returns that original text, so it is used here.
     * Environment values arrive as strings and use the same rule.
     */
    private def wholeNumber(conf: Config, key: String, path: String): Option[BigInt] =
      attempt(path)(conf.getValue(key)).flatMap { v =>
        val text: Option[String] = v.valueType match
          case ConfigValueType.NUMBER | ConfigValueType.STRING => Some(conf.getString(key).trim)
          case _                                               => None
        text.filter(IntegerLiteral.matches) match
          case Some(digits) => Some(BigInt(digits))
          case None         =>
            val shown = text.getOrElse(v.render(ConfigRenderOptions.concise()))
            fail(
              path,
              s"Configuration '$path' must be a whole number (an integer literal without a " +
                s"decimal point or exponent), was '$shown'"
            )
            None
      }

    /** A whole number that does not fit the target type is a range error, not a format error. */
    private def fitting(path: String, n: BigInt, min: BigInt, max: BigInt): Option[BigInt] =
      if n >= min && n <= max then Some(n)
      else
        fail(path, s"Configuration '$path' is out of range: must be in [$min, $max], was $n")
        None

    private def strictInt(conf: Config, key: String, path: String): Option[Int] =
      wholeNumber(conf, key, path)
        .flatMap(fitting(path, _, BigInt(Int.MinValue), BigInt(Int.MaxValue)))
        .map(_.toInt)

    private def strictLong(conf: Config, key: String, path: String): Option[Long] =
      wholeNumber(conf, key, path)
        .flatMap(fitting(path, _, BigInt(Long.MinValue), BigInt(Long.MaxValue)))
        .map(_.toLong)

    /**
     * Strict Int reader used for every integer key. Key-specific range rules are applied later by
     * [[ConfigValidation]].
     */
    def wholeInt(path: String): Option[Int] = strictInt(c, path, path)

    /** Strict Long counterpart of [[wholeInt]]. */
    def wholeLong(path: String): Option[Long] = strictLong(c, path, path)

    def double(path: String): Option[Double] = attempt(path)(c.getDouble(path))
    def bool(path: String): Option[Boolean]  = attempt(path)(c.getBoolean(path))

    def strList(path: String): Option[Vector[String]] =
      attempt(path)(c.getStringList(path).asScala.toVector.map(_.trim))

    /**
     * An object whose values are all integers, for example `hadoop.reducers`. Each value is read
     * with the same strict rule as [[wholeInt]].
     */
    def intMap(path: String): Option[Map[String, Int]] =
      attempt(path)(c.getConfig(path)).flatMap { sub =>
        val keys    = sub.root().keySet().asScala.toVector.sorted
        val entries = keys.map { k =>
          // Quote the key so a job name containing '.' stays one path element.
          val quoted = com.typesafe.config.ConfigUtil.joinPath(k)
          strictInt(sub, quoted, s"$path.$k").map(k -> _)
        }
        if entries.forall(_.isDefined) then Some(entries.flatten.toMap) else None
      }

    def windows(path: String): Option[Vector[NamedWindow]] =
      attempt(path)(c.getConfigList(path).asScala.toVector).map { list =>
        list.zipWithIndex.flatMap { (w, i) =>
          val sub = Reader(w)
          val nw  = for
            name  <- sub.str("name")
            start <- sub.wholeInt("start-year")
            end   <- sub.wholeInt("end-year")
          yield NamedWindow(name, YearWindow(start, end))
          sub.errors.foreach(e => fail(s"$path[$i].${e.path}", e.message))
          nw
        }
      }

  private def read(c: Config): Either[Vector[ConfigError], ScholarChainConfig] =
    val r       = Reader(c)
    val version = r.wholeInt("config-version")
    checkVersion(r, version)
    // Every section is read before combining, so all missing keys are reported at once.
    val environmentO = r.str("application.environment")
    val regionO      = r.str("aws.region")
    val accountIdO   = r.str("aws.account-id")
    val storageO     = readStorage(r)
    val neptuneO     = readNeptune(r)
    val tablePrefixO = r.str("dynamodb.table-prefix")
    val vectorsO     = readVectors(r)
    val openSearchO  = readOpenSearch(r)
    val modelsO      = readModels(r)
    val secretArnO   = r.optStr("secrets.external-api-key-secret-arn")
    val erO          = readEntityResolution(r)
    val graphO       = readGraph(r)
    val retrievalO   = readRetrieval(r)
    val operationsO  = readOperations(r)
    val built        = for
      v           <- version
      environment <- environmentO
      region      <- regionO
      accountId   <- accountIdO
      storage     <- storageO
      neptune     <- neptuneO
      tablePrefix <- tablePrefixO
      vectors     <- vectorsO
      openSearch  <- openSearchO
      models      <- modelsO
      secretArn   <- secretArnO
      er          <- erO
      graph       <- graphO
      retrieval   <- retrievalO
      operations  <- operationsO
    yield ScholarChainConfig(
      v,
      ApplicationConfig(environment),
      AwsConfig(region, accountId),
      storage,
      neptune,
      DynamoDbConfig(tablePrefix),
      vectors,
      openSearch,
      models,
      SecretsConfig(secretArn),
      er,
      graph,
      retrieval,
      operations
    )
    val readErrors = r.errors.distinct.toVector
    built match
      case Some(cfg) if readErrors.isEmpty =>
        val rangeErrors = ConfigValidation.errors(cfg)
        if rangeErrors.isEmpty then Right(cfg) else Left(rangeErrors)
      case _ => Left(readErrors)

  // Each section reader evaluates every key before combining, so one load reports every problem.

  private def readStorage(r: Reader): Option[StorageConfig] =
    val raw      = r.str("storage.raw-bucket")
    val curated  = r.str("storage.curated-bucket")
    val graph    = r.str("storage.graph-bucket")
    val rag      = r.str("storage.rag-bucket")
    val rawP     = r.str("storage.raw-prefix")
    val curatedP = r.str("storage.curated-prefix")
    val graphP   = r.str("storage.graph-prefix")
    val ragP     = r.str("storage.rag-prefix")
    for
      a <- raw; b  <- curated; c  <- graph; d  <- rag
      e <- rawP; f <- curatedP; g <- graphP; h <- ragP
    yield StorageConfig(a, b, c, d, e, f, g, h)

  private def readNeptune(r: Reader): Option[NeptuneConfig] =
    val endpoint = r.str("neptune.endpoint")
    val port     = r.wholeInt("neptune.port")
    val timeout  = r.wholeInt("neptune.query-timeout-ms")
    for e <- endpoint; p <- port; t <- timeout yield NeptuneConfig(e, p, t)

  private def readVectors(r: Reader): Option[S3VectorsConfig] =
    val bucket      = r.str("s3-vectors.vector-bucket")
    val researchers = r.str("s3-vectors.indexes.researchers")
    val communities = r.str("s3-vectors.indexes.communities")
    val abstracts   = r.str("s3-vectors.indexes.abstracts")
    val paths       = r.str("s3-vectors.indexes.paths")
    val topicInst   = r.str("s3-vectors.indexes.topic-institutions")
    for b <- bucket; re <- researchers; c <- communities; a <- abstracts; p <- paths; t <- topicInst
    yield S3VectorsConfig(b, VectorIndexes(re, c, a, p, t))

  private def readOpenSearch(r: Reader): Option[OpenSearchConfig] =
    val enabled  = r.bool("opensearch.enabled")
    val endpoint = r.optStr("opensearch.endpoint")
    for e <- enabled; p <- endpoint yield OpenSearchConfig(e, p)

  private def readModels(r: Reader): Option[ModelsConfig] =
    val embedding    = r.str("models.embedding-model-id")
    val synthesis    = r.str("models.synthesis-model-id")
    val verification = r.str("models.verification-model-id")
    for e <- embedding; s <- synthesis; v <- verification yield ModelsConfig(e, s, v)

  private def readEntityResolution(r: Reader): Option[EntityResolutionConfig] =
    val policy  = r.str("entity-resolution.policy-version")
    val accept  = r.double("entity-resolution.accept-threshold")
    val reject  = r.double("entity-resolution.reject-threshold")
    val bandMin = r.double("entity-resolution.llm-band-min")
    val bandMax = r.double("entity-resolution.llm-band-max")
    val calls   = r.wholeInt("entity-resolution.llm-max-calls")
    val model   = r.optStr("entity-resolution.adjudication-model-id")
    for p <- policy; a <- accept; rj <- reject; lo <- bandMin; hi <- bandMax; n <- calls; m <- model
    yield EntityResolutionConfig(p, a, rj, lo, hi, n, m)

  private def readGraph(r: Reader): Option[GraphConfig] =
    val policy     = r.str("graph.policy-version")
    val windows    = r.windows("graph.windows")
    val default    = r.str("graph.default-window")
    val bAlgorithm = r.str("graph.bridge.algorithm")
    val bSample    = r.wholeInt("graph.bridge.sample-size")
    val bSeed      = r.wholeLong("graph.bridge.random-seed")
    val cAlgorithm = r.str("graph.community.algorithm")
    val cMaxIter   = r.wholeInt("graph.community.max-iterations")
    for
      p  <- policy; w      <- windows; d <- default; ba <- bAlgorithm; bs <- bSample; bseed <- bSeed
      ca <- cAlgorithm; ci <- cMaxIter
    yield GraphConfig(p, w, d, BridgeConfig(ba, bs, bseed), CommunityConfig(ca, ci))

  private def readRetrieval(r: Reader): Option[RetrievalConfig] =
    val graphLimit  = r.wholeInt("retrieval.graph-limit")
    val vectorLimit = r.wholeInt("retrieval.vector-limit")
    val depth       = r.wholeInt("retrieval.max-path-depth")
    val tokens      = r.wholeInt("retrieval.context-token-budget")
    val fusion      = r.str("retrieval.fusion-policy-version")
    for g <- graphLimit; v <- vectorLimit; d <- depth; t <- tokens; f <- fusion
    yield RetrievalConfig(g, v, d, t, f)

  private def readOperations(r: Reader): Option[OperationsConfig] =
    val deadline    = r.wholeInt("operations.synchronous-deadline-ms")
    val timeout     = r.wholeInt("operations.downstream-timeout-ms")
    val retries     = r.wholeInt("operations.max-workflow-retries")
    val concurrency = r.wholeInt("operations.max-concurrent-llm-calls")
    for d <- deadline; t <- timeout; rt <- retries; c <- concurrency
    yield OperationsConfig(d, t, rt, c)

  private def readHadoop(r: Reader): Option[HadoopConfig] =
    val policy       = r.str("hadoop.policy-version")
    val recordTypes  = r.strList("hadoop.dblp.record-types")
    val maxBlock     = r.wholeInt("hadoop.blocking.max-block-size")
    val blockPolicyS = r.str("hadoop.blocking.oversize-policy")
    val blockPolicy  = blockPolicyS.flatMap { s =>
      OversizeBlockPolicy.fromWire(s) match
        case Right(p)  => Some(p)
        case Left(msg) =>
          r.fail("hadoop.blocking.oversize-policy", s"'hadoop.blocking.oversize-policy' $msg")
          None
    }
    val oversizeTeam = r.wholeInt("hadoop.teams.oversize-team-threshold")
    TeamConfig.RemovedKeys.filter(r.has).foreach { k =>
      r.fail(
        k,
        s"'$k' was removed: every team of two or more authors is expanded into all " +
          "n(n-1)/2 pairs; 'hadoop.teams.oversize-team-threshold' only counts and reports " +
          "large teams. Delete the key."
      )
    }
    val reducers = r.intMap("hadoop.reducers")
    val codec    = r.str("hadoop.intermediate-compression-codec")
    val excerpt  = r.wholeInt("hadoop.rejects.max-excerpt-chars")
    for
      p  <- policy; rt   <- recordTypes; mb <- maxBlock; bp <- blockPolicy; ot <- oversizeTeam
      rd <- reducers; cd <- codec; ex       <- excerpt
    yield HadoopConfig(p, rt, BlockingConfig(mb, bp), TeamConfig(ot), rd, cd, RejectConfig(ex))

/** Range, format, and ordering rules for a loaded configuration. */
object ConfigValidation:
  private val Bucket      = "^[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]$".r
  private val Region      = "^[a-z]{2}(-[a-z]+)+-[0-9]+$".r
  private val AccountId   = "^[0-9]{12}$".r
  private val Environment = "^[a-z][a-z0-9-]*$".r
  private val IndexName   = "^[a-z0-9][a-z0-9-]*$".r
  private val NoSpace     = "^\\S+$".r
  private val SecretArn   = "^arn:aws[a-z-]*:secretsmanager:[a-z0-9-]+:[0-9]{12}:secret:\\S+$".r

  def errors(c: ScholarChainConfig): Vector[ConfigError] =
    val b                                                      = Vector.newBuilder[ConfigError]
    def req(cond: Boolean, path: String, msg: => String): Unit =
      if !cond then b += ConfigError(path, msg)
    def matches(re: scala.util.matching.Regex, value: String, path: String, what: String): Unit =
      req(re.matches(value), path, s"'$path' must be $what, was '$value'")
    def atLeast(n: Long, min: Long, path: String): Unit =
      req(n >= min, path, s"'$path' must be >= $min, was $n")
    def prefix(p: String, path: String): Unit =
      req(
        !p.startsWith("/") && p.endsWith("/") && NoSpace.matches(p),
        path,
        s"'$path' must end with '/', not start with '/', and contain no spaces, was '$p'"
      )

    matches(
      Environment,
      c.application.environment,
      "application.environment",
      "lower-case [a-z0-9-]"
    )
    matches(Region, c.aws.region, "aws.region", "an AWS Region code such as xx-region-1")
    matches(AccountId, c.aws.accountId, "aws.account-id", "a 12-digit AWS account ID")

    val s = c.storage
    Seq(
      "storage.raw-bucket"       -> s.rawBucket,
      "storage.curated-bucket"   -> s.curatedBucket,
      "storage.graph-bucket"     -> s.graphBucket,
      "storage.rag-bucket"       -> s.ragBucket,
      "s3-vectors.vector-bucket" -> c.s3Vectors.vectorBucket
    ).foreach((p, v) => matches(Bucket, v, p, "a valid S3 bucket name"))
    prefix(s.rawPrefix, "storage.raw-prefix")
    prefix(s.curatedPrefix, "storage.curated-prefix")
    prefix(s.graphPrefix, "storage.graph-prefix")
    prefix(s.ragPrefix, "storage.rag-prefix")

    matches(NoSpace, c.neptune.endpoint, "neptune.endpoint", "a host name without spaces")
    req(
      c.neptune.port >= 1 && c.neptune.port <= 65535,
      "neptune.port",
      s"'neptune.port' must be in [1, 65535], was ${c.neptune.port}"
    )
    atLeast(c.neptune.queryTimeoutMs, 1, "neptune.query-timeout-ms")
    matches(NoSpace, c.dynamoDb.tablePrefix, "dynamodb.table-prefix", "a name without spaces")

    val ix = c.s3Vectors.indexes
    Seq(
      "s3-vectors.indexes.researchers"        -> ix.researchers,
      "s3-vectors.indexes.communities"        -> ix.communities,
      "s3-vectors.indexes.abstracts"          -> ix.abstracts,
      "s3-vectors.indexes.paths"              -> ix.paths,
      "s3-vectors.indexes.topic-institutions" -> ix.topicInstitutions
    ).foreach((p, v) => matches(IndexName, v, p, "a lower-case index name"))

    req(
      !c.openSearch.enabled || c.openSearch.endpoint.nonEmpty,
      "opensearch.endpoint",
      "Missing required configuration 'opensearch.endpoint' because opensearch.enabled = true: " +
        "set environment variable SCHOLARCHAIN_OPENSEARCH_ENDPOINT"
    )
    c.openSearch.endpoint.foreach(e =>
      matches(NoSpace, e, "opensearch.endpoint", "a host name without spaces")
    )
    // The value is never echoed: a mistakenly pasted secret must not reach logs.
    c.secrets.externalApiKeySecretArn.foreach(a =>
      req(
        SecretArn.matches(a),
        "secrets.external-api-key-secret-arn",
        "'secrets.external-api-key-secret-arn' must be a Secrets Manager secret ARN " +
          "(arn:aws:secretsmanager:<region>:<account>:secret:<name>); the value is not shown"
      )
    )

    b ++= entityResolutionErrors(c.entityResolution)

    val g = c.graph
    req(g.windows.nonEmpty, "graph.windows", "'graph.windows' must define at least one window")
    g.windows.zipWithIndex.foreach { (w, i) =>
      req(
        w.window.startYear <= w.window.endYear,
        s"graph.windows[$i]",
        s"window '${w.name}' start year ${w.window.startYear} exceeds end year ${w.window.endYear}"
      )
    }
    req(
      g.windows.map(_.name).distinct.size == g.windows.size,
      "graph.windows",
      "graph window names must be unique"
    )
    req(
      g.window(g.defaultWindow).nonEmpty,
      "graph.default-window",
      s"'graph.default-window' '${g.defaultWindow}' does not name a window in graph.windows"
    )
    atLeast(g.bridge.sampleSize, 1, "graph.bridge.sample-size")
    atLeast(g.community.maxIterations, 1, "graph.community.max-iterations")

    val rt = c.retrieval
    atLeast(rt.graphLimit, 1, "retrieval.graph-limit")
    atLeast(rt.vectorLimit, 1, "retrieval.vector-limit")
    atLeast(rt.maxPathDepth, 1, "retrieval.max-path-depth")
    atLeast(rt.contextTokenBudget, 1, "retrieval.context-token-budget")

    val o = c.operations
    atLeast(o.synchronousDeadlineMs, 1, "operations.synchronous-deadline-ms")
    atLeast(o.downstreamTimeoutMs, 1, "operations.downstream-timeout-ms")
    atLeast(o.maxWorkflowRetries, 0, "operations.max-workflow-retries")
    atLeast(o.maxConcurrentLlmCalls, 1, "operations.max-concurrent-llm-calls")
    b.result()

  /**
   * Range and ordering rules for the `entity-resolution` section, shared by `ConfigLoader.load` and
   * `ConfigLoader.loadEntityResolution`. Enforced ordering:
   * `0 <= reject-threshold < llm-band-min <= llm-band-max <= accept-threshold <= 1`. Also
   * `llm-max-calls` in `[0, EntityResolutionConfig.MaxLlmCallsLimit]`, and `adjudication-model-id`
   * required when `llm-max-calls > 0`.
   */
  def entityResolutionErrors(er: EntityResolutionConfig): Vector[ConfigError] =
    val b                                                      = Vector.newBuilder[ConfigError]
    def req(cond: Boolean, path: String, msg: => String): Unit =
      if !cond then b += ConfigError(path, msg)
    def unit(d: Double, path: String): Unit = unitInterval(d, path, b)

    unit(er.acceptThreshold, "entity-resolution.accept-threshold")
    unit(er.rejectThreshold, "entity-resolution.reject-threshold")
    unit(er.llmBandMin, "entity-resolution.llm-band-min")
    unit(er.llmBandMax, "entity-resolution.llm-band-max")
    req(
      er.rejectThreshold < er.acceptThreshold,
      "entity-resolution",
      s"reject-threshold ${er.rejectThreshold} must be below accept-threshold ${er.acceptThreshold}"
    )
    req(
      er.rejectThreshold < er.llmBandMin && er.llmBandMin <= er.llmBandMax &&
        er.llmBandMax <= er.acceptThreshold,
      "entity-resolution",
      "thresholds must satisfy reject-threshold < llm-band-min <= llm-band-max <= accept-threshold"
    )
    req(
      er.llmMaxCalls >= 0 && er.llmMaxCalls <= EntityResolutionConfig.MaxLlmCallsLimit,
      "entity-resolution.llm-max-calls",
      s"'entity-resolution.llm-max-calls' must be in [0, ${EntityResolutionConfig.MaxLlmCallsLimit}], " +
        s"was ${er.llmMaxCalls}"
    )
    er.adjudicationModelId.foreach(m =>
      matches(
        NoSpace,
        m,
        "entity-resolution.adjudication-model-id",
        "a model ID without spaces",
        b
      )
    )
    req(
      er.llmMaxCalls == 0 || er.adjudicationModelId.nonEmpty,
      "entity-resolution.adjudication-model-id",
      "Missing required configuration 'entity-resolution.adjudication-model-id' because " +
        s"entity-resolution.llm-max-calls = ${er.llmMaxCalls} > 0: set environment variable " +
        "SCHOLARCHAIN_ER_ADJUDICATION_MODEL_ID, or set llm-max-calls = 0 to disable LLM calls"
    )
    b.result()

  /** The single [0, 1] rule for threshold values; NaN is rejected. */
  private def unitInterval(
      d: Double,
      path: String,
      b: scala.collection.mutable.Builder[ConfigError, Vector[ConfigError]]
  ): Unit =
    if d.isNaN || d < 0.0 || d > 1.0 then
      b += ConfigError(path, s"'$path' must be in [0, 1], was $d")

  private def matches(
      re: scala.util.matching.Regex,
      value: String,
      path: String,
      what: String,
      b: scala.collection.mutable.Builder[ConfigError, Vector[ConfigError]]
  ): Unit =
    if !re.matches(value) then b += ConfigError(path, s"'$path' must be $what, was '$value'")

  /**
   * Range and consistency rules for the `hadoop` section. Every numeric key has a lower bound and
   * an inclusive upper bound from [[HadoopConfig]] (`MaxBlockSizeLimit` and the others).
   */
  def hadoopErrors(h: HadoopConfig): Vector[ConfigError] =
    val b                                                      = Vector.newBuilder[ConfigError]
    def req(cond: Boolean, path: String, msg: => String): Unit =
      if !cond then b += ConfigError(path, msg)
    def within(n: Long, min: Long, max: Long, path: String): Unit =
      req(n >= min && n <= max, path, s"'$path' must be in [$min, $max], was $n")

    req(
      h.dblpRecordTypes.nonEmpty,
      "hadoop.dblp.record-types",
      "'hadoop.dblp.record-types' must select at least one DBLP record type"
    )
    req(
      h.dblpRecordTypes.distinct.size == h.dblpRecordTypes.size,
      "hadoop.dblp.record-types",
      "'hadoop.dblp.record-types' must not repeat a record type"
    )
    h.dblpRecordTypes.filterNot(HadoopConfig.KnownDblpRecordTypes.contains).foreach { t =>
      b += ConfigError(
        "hadoop.dblp.record-types",
        s"unknown DBLP record type '$t'; expected one of " +
          HadoopConfig.KnownDblpRecordTypes.toSeq.sorted.mkString(", ")
      )
    }
    within(
      h.blocking.maxBlockSize,
      2,
      HadoopConfig.MaxBlockSizeLimit,
      "hadoop.blocking.max-block-size"
    )
    within(
      h.teams.oversizeTeamThreshold,
      2,
      HadoopConfig.OversizeTeamThresholdLimit,
      "hadoop.teams.oversize-team-threshold"
    )
    req(
      h.reducers.contains(HadoopConfig.DefaultReducerKey),
      "hadoop.reducers.default",
      "Missing required configuration 'hadoop.reducers.default'"
    )
    h.reducers.toSeq
      .sortBy(_._1)
      .foreach((k, n) => within(n, 1, HadoopConfig.ReducersLimit, s"hadoop.reducers.$k"))
    req(
      HadoopConfig.CompressionCodecs.contains(h.intermediateCompressionCodec),
      "hadoop.intermediate-compression-codec",
      s"'hadoop.intermediate-compression-codec' must be one of " +
        s"${HadoopConfig.CompressionCodecs.toSeq.sorted.mkString(", ")}, " +
        s"was '${h.intermediateCompressionCodec}'"
    )
    within(
      h.rejects.maxExcerptChars,
      1,
      HadoopConfig.MaxExcerptCharsLimit,
      "hadoop.rejects.max-excerpt-chars"
    )
    b.result()
