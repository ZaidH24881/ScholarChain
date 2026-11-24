package scholarchain.rag.runtime

import com.typesafe.config.{Config, ConfigException, ConfigFactory}
import java.nio.file.{Files, Path}
import scala.collection.mutable.ArrayBuffer
import scala.jdk.CollectionConverters.*
import scholarchain.core.YearWindow
import scholarchain.storage.*

// ---------------------------------------------------------------------------------------------
// Configuration of the runtime collaboration-analysis workflow (Phase 9, work order 04): the
// section `scholarchain-rag.runtime` of the packaged `scholarchain-rag.conf`, overridden by an
// optional file. No case class field has a default and main code holds no literal default: model
// ID, prices, limits, windows, and bounds all come from HOCON.
// ---------------------------------------------------------------------------------------------

// One configured graph window: the name the planner may use and its year bounds.
final case class NamedWindow(name: String, window: YearWindow)

// Prompt and schema paths, relative to the prompts directory.
final case class PromptPaths(
    planner: String,
    plannerSchema: String,
    synthesis: String,
    synthesisSchema: String,
    auditSchema: String,
    semanticBlockSchema: String
)

// `llm.provider`: `anthropic` (Messages API over HTTP) or `bedrock` (InvokeModel).
enum LlmProviderKind(val wire: String):
  case Anthropic extends LlmProviderKind("anthropic")
  case Bedrock   extends LlmProviderKind("bedrock")

final case class AnthropicSettings(endpoint: String, apiVersion: String, apiKeyEnv: String)

final case class BedrockSettings(
    region: Option[String],
    modelId: Option[String],
    anthropicVersion: String
)

// LLM client settings and the hard limits of one benchmark run.
final case class LlmSettings(
    provider: LlmProviderKind,
    modelId: String,
    anthropic: AnthropicSettings,
    bedrock: BedrockSettings,
    connectTimeoutMillis: Long,
    requestTimeoutMillis: Long,
    plannerMaxTokens: Int,
    synthesisMaxTokens: Int,
    maxOutputAttempts: Int,
    maxTransportAttempts: Int,
    backoffBaseMillis: Long,
    backoffMaxMillis: Long,
    maxCallsPerRun: Int,
    budgetUsdPerRun: BigDecimal,
    // Phase 11 ruling 6: the cumulative cap of every LLM call of the process ([[ProcessSpendCap]]).
    maxTotalUsdPerProcess: BigDecimal,
    inputUsdPerMtok: BigDecimal,
    outputUsdPerMtok: BigDecimal,
    questionMaxCodePoints: Int
):
  // The model ID the selected provider is called with.
  def effectiveModelId: String = provider match
    case LlmProviderKind.Anthropic => modelId
    case LlmProviderKind.Bedrock   => bedrock.modelId.getOrElse(modelId)

// Per-stage retrieval bounds (each at most the storage bound it is passed to).
final case class RetrievalSettings(
    rankLimit: Int,
    coauthorLimit: Int,
    pathLimit: Int,
    pathDepth: Int,
    neighbourLimit: Int,
    vectorTopK: Int,
    worksLimit: Int,
    // The window of the researcher-profile units (documents-as-query keys), a `runtime.windows` name.
    profileWindow: String
)

final case class ResolverSettings(
    maxNames: Int,
    maxCandidates: Int,
    homonymProbeLimit: Int,
    coauthorContext: Int,
    decisionLimit: Int
)

final case class EvidenceSettings(
    maxGraphFacts: Int,
    maxSemanticItems: Int,
    tokenBudget: Int,
    maxClaims: Int
)

final case class VerificationSettings(minDoubleDecimals: Int)

// The local runtime stand-in's settings (`runtime.local-runtime`).
final case class LocalRuntimeConfig(
    awsRegion: String,
    apiCallTimeoutMillis: Long,
    apiCallAttemptTimeoutMillis: Long,
    connectionTimeoutMillis: Long,
    socketTimeoutMillis: Long,
    tablePrefix: String,
    indexPrefix: String,
    batchWriteSize: Int,
    batchGetSize: Int,
    maxRejectsPerTable: Int,
    querySessionTtlSeconds: Long,
    entityLinkCacheTtlSeconds: Long,
    neptune: NeptuneSettings,
    reads: RuntimeReadSettings,
    identity: IdentitySettings
)

final case class RuntimeConfig(
    workflowVersion: String,
    defaultWindow: String,
    windows: Vector[NamedWindow],
    prompts: PromptPaths,
    llm: LlmSettings,
    retrieval: RetrievalSettings,
    resolver: ResolverSettings,
    evidence: EvidenceSettings,
    verification: VerificationSettings,
    local: LocalRuntimeConfig
):
  def window(name: String): Option[NamedWindow] = windows.find(_.name == name)
  def defaultNamed: NamedWindow                 = window(defaultWindow).get
  def nameOf(w: YearWindow): Option[String]     = windows.find(_.window == w).map(_.name)

object RuntimeConfig:
  val Root: String     = "scholarchain-rag.runtime"
  val Resource: String = "scholarchain-rag.conf"

  // Proposed core configuration keys (rag key -> proposed core key) for domain-engineer. Until
  // they exist in `ScholarChainConfig`, rag reads them from its own file.
  val ProposedCoreKeys: Vector[(String, String)] = Vector(
    "runtime.llm.model-id"                     -> "models.synthesis-model-id",
    "runtime.llm.provider"                     -> "models.runtime-llm-provider",
    "runtime.llm.anthropic.*"                  -> "models.runtime-llm.anthropic.*",
    "runtime.llm.bedrock.*"                    -> "models.runtime-llm.bedrock.*",
    "runtime.llm.*-max-tokens"                 -> "retrieval.llm.*-max-tokens",
    "runtime.llm.max-output-attempts"          -> "operations.max-workflow-retries",
    "runtime.llm.max-transport-attempts"       -> "retrieval.llm.max-transport-attempts",
    "runtime.llm.max-calls-per-run"            -> "retrieval.benchmark.max-calls-per-run",
    "runtime.llm.budget-usd-per-run"           -> "retrieval.benchmark.budget-usd-per-run",
    "runtime.llm.max-total-usd-per-process"    -> "models.runtime-llm.max-total-usd-per-process",
    "runtime.llm.input-usd-per-mtok"           -> "models.runtime-llm.input-usd-per-mtok",
    "runtime.llm.output-usd-per-mtok"          -> "models.runtime-llm.output-usd-per-mtok",
    "runtime.windows"                          -> "graph.windows",
    "runtime.default-window"                   -> "graph.default-window",
    "runtime.retrieval.*"                      -> "retrieval.stage.*",
    "runtime.resolver.*"                       -> "retrieval.resolver.*",
    "runtime.evidence.token-budget"            -> "retrieval.context-token-budget",
    "runtime.evidence.max-*"                   -> "retrieval.evidence.max-*",
    "runtime.verification.min-double-decimals" -> "retrieval.verification.min-double-decimals"
  )

  // Phase 14, D11: the core key and environment variable the runtime LLM model ID is bound to.
  // The services pass `ScholarChainConfig.models.synthesisModelId` (core `models.synthesis-model-id`,
  // bound to `SCHOLARCHAIN_SYNTHESIS_MODEL_ID`, which Terraform sets) to [[load]]; it replaces
  // `runtime.llm.model-id` (packaged default `claude-haiku-5-5`). rag itself never reads the
  // process environment.
  val SynthesisModelCoreKey: String = "models.synthesis-model-id"
  val SynthesisModelEnv: String     = "SCHOLARCHAIN_SYNTHESIS_MODEL_ID"

  // The longest model ID accepted from the core value.
  val MaxModelIdLength: Int = 200

  // Why `id` cannot be the runtime model ID (empty when it can): not blank, at most
  // [[MaxModelIdLength]] characters, printable ASCII without whitespace or quotes.
  def modelIdErrors(id: String): Vector[String] =
    val where = s"$SynthesisModelCoreKey ($SynthesisModelEnv)"
    if id == null || id.isEmpty then Vector(s"$where must not be blank")
    else
      Vector(
        Option.when(id.length > MaxModelIdLength)(
          s"$where must be at most $MaxModelIdLength characters, was ${id.length}"
        ),
        Option.when(!id.forall(c => c > ' ' && c < 127 && c != '"' && c != '\'' && c != '\\'))(
          s"$where must be printable ASCII without whitespace, quotes, or backslashes"
        )
      ).flatten

  // The configuration with the runtime LLM model ID replaced by the core synthesis model ID (D11).
  // The bedrock-specific `runtime.llm.bedrock.model-id`, when set, still selects the Bedrock model
  // (`LlmSettings.effectiveModelId`).
  def withSynthesisModelId(c: RuntimeConfig, id: String): Either[Vector[String], RuntimeConfig] =
    modelIdErrors(id) match
      case errs if errs.nonEmpty => Left(errs)
      case _                     =>
        val next = c.copy(llm = c.llm.copy(modelId = id))
        errors(next) match
          case errs if errs.isEmpty => Right(next)
          case errs                 => Left(errs)

  // [[load]], then [[withSynthesisModelId]] when the core value is given (the services path).
  def load(
      overrideFile: Option[Path],
      synthesisModelId: Option[String]
  ): Either[Vector[String], RuntimeConfig] =
    load(overrideFile).flatMap(c => synthesisModelId.fold(Right(c))(withSynthesisModelId(c, _)))

  def load(overrideFile: Option[Path]): Either[Vector[String], RuntimeConfig] =
    val packaged =
      try Right(ConfigFactory.parseResources(getClass.getClassLoader, Resource))
      catch case e: ConfigException => Left(Vector(s"$Resource: ${e.getMessage}"))
    val withFile = packaged.flatMap { base =>
      overrideFile match
        case None    => Right(base)
        case Some(f) =>
          if !Files.isRegularFile(f) then Left(Vector(s"configuration file $f does not exist"))
          else
            try Right(ConfigFactory.parseFile(f.toFile).withFallback(base))
            catch case e: ConfigException => Left(Vector(s"$f: ${e.getMessage}"))
    }
    withFile.flatMap(c => fromConfig(c.resolve()))

  private def llm(r: Reader): LlmSettings =
    LlmSettings(
      provider = r.provider("llm.provider"),
      modelId = r.str("llm.model-id"),
      anthropic = AnthropicSettings(
        r.str("llm.anthropic.endpoint"),
        r.str("llm.anthropic.api-version"),
        r.str("llm.anthropic.api-key-env")
      ),
      bedrock = BedrockSettings(
        r.optStr("llm.bedrock.region"),
        r.optStr("llm.bedrock.model-id"),
        r.str("llm.bedrock.anthropic-version")
      ),
      connectTimeoutMillis = r.long("llm.connect-timeout-ms"),
      requestTimeoutMillis = r.long("llm.request-timeout-ms"),
      plannerMaxTokens = r.int("llm.planner-max-tokens"),
      synthesisMaxTokens = r.int("llm.synthesis-max-tokens"),
      maxOutputAttempts = r.int("llm.max-output-attempts"),
      maxTransportAttempts = r.int("llm.max-transport-attempts"),
      backoffBaseMillis = r.long("llm.backoff-base-ms"),
      backoffMaxMillis = r.long("llm.backoff-max-ms"),
      maxCallsPerRun = r.int("llm.max-calls-per-run"),
      budgetUsdPerRun = r.decimal("llm.budget-usd-per-run"),
      maxTotalUsdPerProcess = r.decimal("llm.max-total-usd-per-process"),
      inputUsdPerMtok = r.decimal("llm.input-usd-per-mtok"),
      outputUsdPerMtok = r.decimal("llm.output-usd-per-mtok"),
      questionMaxCodePoints = r.int("llm.question-max-code-points")
    )

  private def neptune(r: Reader): NeptuneSettings =
    val p = "local-runtime.neptune."
    NeptuneSettings(
      endpoint = r.str(p + "endpoint"),
      port = r.int(p + "port"),
      queryTimeoutMillis = r.int(p + "query-timeout-ms"),
      region = r.str("local-runtime.aws-region"),
      loaderRoleArn = r.str(p + "loader-role-arn"),
      failOnError = r.bool(p + "fail-on-error"),
      parallelism = r.parallelism(p + "parallelism"),
      queueRequest = r.bool(p + "queue-request"),
      maxQueuedJobs = r.int(p + "max-queued-jobs"),
      maxRejects = r.int(p + "max-rejects"),
      statusPollIntervalMillis = r.long(p + "status-poll-interval-ms"),
      maxStatusPolls = r.int(p + "max-status-polls"),
      graphLimit = r.int(p + "graph-limit"),
      maxPathDepth = r.int(p + "max-path-depth")
    )

  private def local(r: Reader): LocalRuntimeConfig =
    val d = "local-runtime.dynamodb."
    LocalRuntimeConfig(
      awsRegion = r.str("local-runtime.aws-region"),
      apiCallTimeoutMillis = r.long("local-runtime.api-call-timeout-ms"),
      apiCallAttemptTimeoutMillis = r.long("local-runtime.api-call-attempt-timeout-ms"),
      connectionTimeoutMillis = r.long("local-runtime.connection-timeout-ms"),
      socketTimeoutMillis = r.long("local-runtime.socket-timeout-ms"),
      tablePrefix = r.str(d + "table-prefix"),
      indexPrefix = r.str(d + "index-prefix"),
      batchWriteSize = r.int(d + "batch-write-size"),
      batchGetSize = r.int(d + "batch-get-size"),
      maxRejectsPerTable = r.int(d + "max-rejects-per-table"),
      querySessionTtlSeconds = r.long(d + "query-session-ttl-seconds"),
      entityLinkCacheTtlSeconds = r.long(d + "entity-link-cache-ttl-seconds"),
      neptune = neptune(r),
      reads = RuntimeReadSettings(
        r.int("local-runtime.reads.max-path-results"),
        r.int("local-runtime.reads.max-query-pages"),
        r.int("local-runtime.reads.max-windows-per-researcher"),
        r.int("local-runtime.reads.max-lookups-per-call"),
        r.int("local-runtime.reads.max-rank-results")
      ),
      identity = IdentitySettings(
        r.int("local-runtime.identity.max-mentions-per-researcher"),
        r.int("local-runtime.identity.max-decisions-per-call")
      )
    )

  def fromConfig(all: Config): Either[Vector[String], RuntimeConfig] =
    if !all.hasPath(Root) then Left(Vector(s"configuration has no '$Root' section"))
    else
      val r   = Reader(all.getConfig(Root))
      val cfg = RuntimeConfig(
        workflowVersion = r.str("workflow-version"),
        defaultWindow = r.str("default-window"),
        windows = r.windows("windows"),
        prompts = PromptPaths(
          r.str("prompts.planner"),
          r.str("prompts.planner-schema"),
          r.str("prompts.synthesis"),
          r.str("prompts.synthesis-schema"),
          r.str("prompts.audit-schema"),
          r.str("prompts.semantic-block-schema")
        ),
        llm = llm(r),
        retrieval = RetrievalSettings(
          r.int("retrieval.rank-limit"),
          r.int("retrieval.coauthor-limit"),
          r.int("retrieval.path-limit"),
          r.int("retrieval.path-depth"),
          r.int("retrieval.neighbour-limit"),
          r.int("retrieval.vector-top-k"),
          r.int("retrieval.works-limit"),
          r.str("retrieval.profile-window")
        ),
        resolver = ResolverSettings(
          r.int("resolver.max-names"),
          r.int("resolver.max-candidates"),
          r.int("resolver.homonym-probe-limit"),
          r.int("resolver.coauthor-context"),
          r.int("resolver.decision-limit")
        ),
        evidence = EvidenceSettings(
          r.int("evidence.max-graph-facts"),
          r.int("evidence.max-semantic-items"),
          r.int("evidence.token-budget"),
          r.int("evidence.max-claims")
        ),
        verification = VerificationSettings(r.int("verification.min-double-decimals")),
        local = local(r)
      )
      val errs = r.errors ++ (if r.errors.isEmpty then errors(cfg) else Vector.empty)
      if errs.isEmpty then Right(cfg) else Left(errs)

  private def outside(name: String, v: Long, lo: Long, hi: Long): Option[String] =
    Option.when(v < lo || v > hi)(s"$name must be in [$lo, $hi], was $v")

  // The full key of the runtime LLM request timeout, for the services startup fit check
  // (`RuntimeConfigValidation.requestPathFitErrors`, ruling 10, interpretation I-1).
  val RequestTimeoutKey: String = s"$Root.llm.request-timeout-ms"

  // The largest LLM request timeout validation accepts (as the storage per-call timeouts).
  val MaxRequestTimeoutMs: Long = 300000L

  // Largest link count of a read that makes one evidence read per link: storage
  // `CollaborationReads.directCoauthors` accepts at most min(graph-limit, max-lookups-per-call).
  def lookupBound(c: RuntimeConfig): Int =
    math.min(c.local.neptune.graphLimit, c.local.reads.maxLookupsPerCall)

  // Largest neighbour-community count: storage `neighbourCommunities` makes 2n + 1 reads and
  // accepts n <= min(graph-limit, (max-lookups-per-call - 1) / 2); the stage also keeps the
  // original rule of at most 3 lookups per neighbour (max-lookups-per-call / 3).
  def neighbourBound(c: RuntimeConfig): Int =
    val m = c.local.reads.maxLookupsPerCall
    Vector(c.local.neptune.graphLimit, (m - 1) / 2, m / 3).min

  // Range rules: every limit must be positive and each stage bound must fit its storage bound.
  def errors(c: RuntimeConfig): Vector[String] =
    val l   = c.llm
    val rt  = c.retrieval
    val n   = c.local.neptune
    val rd  = c.local.reads
    val rs  = c.resolver
    val big = Long.MaxValue
    Vector(
      Option.when(c.workflowVersion.trim.isEmpty)("runtime.workflow-version must be set"),
      Option.when(c.windows.isEmpty)("runtime.windows must name at least one window"),
      Option.when(c.windows.map(_.name).distinct.size != c.windows.size)(
        "runtime.windows names repeat"
      ),
      Option.when(c.windows.exists(w => w.window.startYear > w.window.endYear))(
        "runtime.windows has an inverted window"
      ),
      Option.when(c.window(c.defaultWindow).isEmpty)(
        s"runtime.default-window '${c.defaultWindow}' is not in runtime.windows"
      ),
      Option.when(c.window(rt.profileWindow).isEmpty)(
        s"runtime.retrieval.profile-window '${rt.profileWindow}' is not in runtime.windows"
      ),
      Option.when(l.modelId.trim.isEmpty)("runtime.llm.model-id must be set"),
      Option.when(l.provider == LlmProviderKind.Bedrock && l.bedrock.region.isEmpty)(
        "runtime.llm.bedrock.region is required when provider = bedrock"
      ),
      outside("runtime.llm.connect-timeout-ms", l.connectTimeoutMillis, 1, big),
      // Upper bound as for the storage per-call timeouts (ruling 10a). The services also check that
      // it fits the workflow bound with the storage call timeout (ruling 10, interpretation I-1).
      outside("runtime.llm.request-timeout-ms", l.requestTimeoutMillis, 1, MaxRequestTimeoutMs),
      outside("runtime.llm.planner-max-tokens", l.plannerMaxTokens, 1, 4096),
      outside("runtime.llm.synthesis-max-tokens", l.synthesisMaxTokens, 1, 4096),
      outside("runtime.llm.max-output-attempts", l.maxOutputAttempts, 1, 5),
      outside("runtime.llm.max-transport-attempts", l.maxTransportAttempts, 1, 5),
      outside("runtime.llm.backoff-base-ms", l.backoffBaseMillis, 0, l.backoffMaxMillis),
      outside("runtime.llm.max-calls-per-run", l.maxCallsPerRun, 0, 1000),
      Option.when(l.budgetUsdPerRun < 0 || l.budgetUsdPerRun > BigDecimal(25))(
        "runtime.llm.budget-usd-per-run must be in [0, 25] (the project cap)"
      ),
      Option.when(
        l.maxTotalUsdPerProcess <= 0 || l.maxTotalUsdPerProcess > ProcessSpendCap.MaxCapUsd
      )(
        "runtime.llm.max-total-usd-per-process must be > 0 and <= 25 (the project cap), was " +
          l.maxTotalUsdPerProcess.bigDecimal.toPlainString
      ),
      Option.when(l.inputUsdPerMtok <= 0 || l.outputUsdPerMtok <= 0)(
        "runtime.llm prices must be > 0 so the budget bounds calls"
      ),
      outside("runtime.llm.question-max-code-points", l.questionMaxCodePoints, 1, big),
      outside("runtime.retrieval.rank-limit", rt.rankLimit, 1, rd.maxRankResults),
      // B04b-4: every stage bound fits the storage bound of the read it is passed to, so no valid
      // configuration can ask storage for more than `max-lookups-per-call` evidence reads.
      // Direct coauthors: one evidence read per link (storage `directCoauthors`).
      outside("runtime.retrieval.coauthor-limit", rt.coauthorLimit, 1, lookupBound(c)),
      outside("runtime.retrieval.path-limit", rt.pathLimit, 1, rd.maxPathResults),
      outside("runtime.retrieval.path-depth", rt.pathDepth, 1, n.maxPathDepth),
      outside(
        "runtime.retrieval.path-depth x path-limit",
        rt.pathDepth.toLong * rt.pathLimit,
        1,
        rd.maxLookupsPerCall
      ),
      outside("runtime.retrieval.neighbour-limit", rt.neighbourLimit, 1, neighbourBound(c)),
      outside("runtime.retrieval.vector-top-k", rt.vectorTopK, 1, 100),
      outside("runtime.retrieval.works-limit", rt.worksLimit, 1, n.graphLimit),
      outside("runtime.resolver.max-names", rs.maxNames, 1, 5),
      outside("runtime.resolver.max-candidates", rs.maxCandidates, 2, n.graphLimit),
      outside("runtime.resolver.homonym-probe-limit", rs.homonymProbeLimit, 0, 99),
      outside("runtime.resolver.coauthor-context", rs.coauthorContext, 1, lookupBound(c)),
      outside(
        "runtime.resolver.decision-limit",
        rs.decisionLimit,
        1,
        c.local.identity.maxDecisionsPerCall
      ),
      outside("runtime.evidence.max-graph-facts", c.evidence.maxGraphFacts, 1, big),
      outside("runtime.evidence.max-semantic-items", c.evidence.maxSemanticItems, 1, big),
      outside("runtime.evidence.token-budget", c.evidence.tokenBudget, 1, big),
      outside("runtime.evidence.max-claims", c.evidence.maxClaims, 1, 20),
      outside(
        "runtime.verification.min-double-decimals",
        c.verification.minDoubleDecimals,
        0,
        12
      )
    ).flatten

  // Collects every missing or mistyped key instead of stopping at the first.
  private final class Reader(c: Config):
    private val errs                                      = ArrayBuffer.empty[String]
    def errors: Vector[String]                            = errs.toVector
    private def get[A](path: String, zero: A)(f: => A): A =
      try f
      catch
        case e: ConfigException =>
          errs += s"$Root.$path: ${e.getMessage}"
          zero
    def str(p: String): String            = get(p, "")(c.getString(p))
    def int(p: String): Int               = get(p, 0)(c.getInt(p))
    def long(p: String): Long             = get(p, 0L)(c.getLong(p))
    def bool(p: String): Boolean          = get(p, false)(c.getBoolean(p))
    def optStr(p: String): Option[String] =
      if c.hasPath(p) then Some(str(p)).filter(_.trim.nonEmpty) else None
    def decimal(p: String): BigDecimal =
      val s = str(p)
      try BigDecimal(s)
      catch
        case _: NumberFormatException =>
          if s.nonEmpty then errs += s"$Root.$p: '$s' is not a decimal number"
          BigDecimal(0)
    def provider(p: String): LlmProviderKind =
      val s = str(p)
      LlmProviderKind.values.find(_.wire == s).getOrElse {
        if s.nonEmpty then errs += s"$Root.$p must be anthropic or bedrock, was '$s'"
        LlmProviderKind.Anthropic
      }
    def parallelism(p: String): LoadParallelism =
      val s = str(p)
      LoadParallelism.fromWire(s) match
        case Right(v)  => v
        case Left(msg) =>
          if s.nonEmpty then errs += s"$Root.$p: $msg"
          LoadParallelism.Medium
    def windows(p: String): Vector[NamedWindow] =
      get(p, Vector.empty[NamedWindow])(c.getConfigList(p).asScala.toVector.map(window))
    private def window(w: Config): NamedWindow =
      NamedWindow(w.getString("name"), YearWindow(w.getInt("start-year"), w.getInt("end-year")))
