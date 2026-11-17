package scholarchain.entityresolution.adjudication

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import scholarchain.core.Json
import scholarchain.core.config.{AdjudicationProvider, EntityResolutionConfig}
import scholarchain.entityresolution.policy.PolicyDecision

/**
 * Run orchestration of LLM adjudication: argument parsing, the dry run, and the executed run with
 * its output files. It reads no export and no label: the entry point that reads a Hadoop run's
 * export and calls this is `AdjudicationMain`, which lives beside the export reader.
 *
 *   - **Dry run** ([[dryRun]]) prints the eligible-pair count and the worst-case cost estimate and
 *     makes no call: it builds no client, reads no credential, and reads no API-key variable. It
 *     does not run [[checkEnvironment]].
 *   - **Execute** ([[execute]]) first runs [[checkEnvironment]], then refuses to start when the
 *     estimate exceeds `cost.max-run-usd`, adjudicates within the call limit and the budget, and
 *     writes [[SummaryFile]], [[CacheFile]], and [[DecisionsFile]]. It refuses to overwrite any of
 *     them.
 *   - **Scope.** A run may be limited to a plain set of candidate IDs ([[Eligible.restrictTo]]).
 *     Both modes print the scope and the count of in-scope eligible pairs.
 */
object AdjudicationRunner:
  val SummaryFile: String   = "adjudication-summary.json"
  val CacheFile: String     = "adjudication-cache.json"
  val DecisionsFile: String = "adjudication-decisions.jsonl"
  val Version: String       = "er-adjudicate-v1"

  /** The Anthropic SDK's logging switch; when set, the SDK may log requests and headers. */
  val SdkLogVariable: String = "ANTHROPIC_LOG"

  /** The scope of a run that is not limited to a candidate set. */
  val WholeRun: String = "run"

  enum Mode:
    case DryRun, Execute

  final case class Args(
      runRoot: Path,
      mode: Mode,
      outDir: Option[Path],
      cache: Option[Path],
      queue: Option[Path] = None
  )

  /**
   * `--run-root <path>`, exactly one of `--dry-run` and `--execute`, `--out-dir`, `--cache`, and
   * the optional `--queue <path>` scope.
   */
  def parseArgs(args: Seq[String]): Either[String, Args] =
    def value(flag: String): Either[String, Option[String]] =
      val i = args.indexOf(flag)
      if i < 0 then Right(None)
      else if i + 1 >= args.size then Left(s"missing value after $flag")
      else Right(Some(args(i + 1)))
    val dry  = args.contains("--dry-run")
    val exec = args.contains("--execute")
    for
      root  <- value("--run-root").flatMap(_.toRight("missing --run-root <path>"))
      out   <- value("--out-dir")
      cache <- value("--cache")
      queue <- value("--queue")
      mode  <-
        if dry == exec then Left("give exactly one of --dry-run and --execute")
        else Right(if dry then Mode.DryRun else Mode.Execute)
      _ <-
        if mode == Mode.Execute && out.isEmpty then Left("--execute needs --out-dir <path>")
        else Right(())
    yield Args(
      Paths.get(root),
      mode,
      out.map(Paths.get(_)),
      cache.map(Paths.get(_)),
      queue.map(Paths.get(_))
    )

  /**
   * Eligible decisions of a run, with their evidence requests by candidate ID.
   *
   * `scope` names what the run is limited to; `runEligible` is the run's eligible count before a
   * scope was applied (`None` when the whole run is in scope).
   */
  final case class Eligible(
      decisions: Vector[PolicyDecision],
      requests: Map[String, AdjudicationRequest],
      scope: String = WholeRun,
      runEligible: Option[Int] = None
  ):
    def requestFor(d: PolicyDecision): Option[AdjudicationRequest] =
      requests.get(d.candidate.candidateId)

    def inScopeEligible: Int = decisions.count(Adjudication.eligible)

    /** Keeps only the decisions and requests whose candidate ID is in `candidateIds`. */
    def restrictTo(name: String, candidateIds: Set[String]): Eligible =
      Eligible(
        decisions.filter(d => candidateIds.contains(d.candidate.candidateId)),
        requests.filter((id, _) => candidateIds.contains(id)),
        name,
        Some(runEligible.getOrElse(inScopeEligible))
      )

    /** The scope fields of the dry-run and execute lines. */
    def scopeLine: String =
      s"scope=$scope in_scope_eligible=$inScopeEligible" +
        runEligible.fold("")(n => s" run_eligible=$n")

  def readCache(p: Option[Path]): Either[String, AdjudicationCache] =
    p match
      case None                               => Right(AdjudicationCache.Empty)
      case Some(f) if !Files.isRegularFile(f) => Left(s"--cache ${f.getFileName} does not exist")
      case Some(f) => AdjudicationCache.fromJson(Files.readString(f, StandardCharsets.UTF_8))

  /** The dry-run report: provider, model, call limit, scope, and the estimate. Makes no call. */
  def dryRun(
      found: Eligible,
      cache: AdjudicationCache,
      cfg: EntityResolutionConfig
  ): Either[String, String] =
    for
      model <- cfg.adjudicationModelId.toRight("entity-resolution.adjudication-model-id is not set")
      est   <- Adjudication.estimate(found.decisions, found.requestFor, model, cache, cfg)
    yield s"ADJUDICATION_DRY_RUN provider=${cfg.adjudication.provider.wire} model=$model " +
      s"llm_max_calls=${cfg.llmMaxCalls} ${found.scopeLine} ${est.render}"

  def checkWritable(outDir: Path): Either[String, Unit] =
    val existing =
      Vector(SummaryFile, CacheFile, DecisionsFile).filter(f => Files.exists(outDir.resolve(f)))
    if existing.isEmpty then Right(())
    else Left(s"${existing.mkString(", ")} already exist in --out-dir; refusing to overwrite them")

  /** Whether `name` is present in `env` with a non-blank value. The value is not kept. */
  private def present(env: String => Option[String], name: String): Boolean =
    env(name).exists(v => !v.isBlank)

  /**
   * The environment checks of `--execute`, run before any output directory is created and before
   * any call is made:
   *
   *   - [[SdkLogVariable]] set to any non-empty value: refuse, so the SDK cannot log requests.
   *   - Provider `anthropic` and its `api-key-env` variable unset or blank: refuse.
   *
   * Only presence is checked; no value is stored, compared, or printed.
   */
  def checkEnvironment(
      cfg: EntityResolutionConfig,
      env: String => Option[String]
  ): Either[String, Unit] =
    if env(SdkLogVariable).exists(_.nonEmpty) then
      Left(
        s"$SdkLogVariable is set; unset it in this shell before --execute, " +
          "so the SDK cannot log requests or headers"
      )
    else
      cfg.adjudication.provider match
        case AdjudicationProvider.Anthropic(name) if !present(env, name) =>
          Left(s"environment variable $name is unset or blank; --execute needs it")
        case _ => Right(())

  /**
   * Adjudicate `found` with the configured provider and write the output files.
   *
   * [[checkEnvironment]] runs first. After that `env` is looked up only by the transport, at the
   * first call.
   */
  def execute(
      outDir: Path,
      found: Eligible,
      cache: AdjudicationCache,
      cfg: EntityResolutionConfig,
      env: String => Option[String],
      factory: TransportFactory
  ): Either[String, String] =
    for
      _   <- checkEnvironment(cfg, env)
      _   <- checkWritable(outDir)
      adj <- AdjudicatorSelection.select(cfg, env, factory)
      r   <-
        try Adjudication.run(found.decisions, found.requestFor, adj, cache, cfg)
        finally adj.foreach(_.close())
    yield
      Files.createDirectories(outDir)
      val json = r.summary.toJson
      json("scope") = found.scope
      json("inScopeEligible") = ujson.Num(found.inScopeEligible)
      json("runEligible") = found.runEligible.fold(ujson.Null: ujson.Value)(n => ujson.Num(n))
      val summary = ujson.write(json, indent = 2) + "\n"
      val lines   = r.decisions.map(d => Json.encode(d.decision)).mkString("", "\n", "\n")
      Files.write(outDir.resolve(SummaryFile), summary.getBytes(StandardCharsets.UTF_8))
      Files.write(outDir.resolve(CacheFile), r.cache.toJson.getBytes(StandardCharsets.UTF_8))
      Files.write(outDir.resolve(DecisionsFile), lines.getBytes(StandardCharsets.UTF_8))
      s"ADJUDICATION ${found.scopeLine} eligible=${r.eligible} calls=${r.callsMade} " +
        s"cache_hits=${r.cacheHits} " +
        s"call_limit_reached=${r.callLimitReached} cost_budget_reached=${r.costBudgetReached} " +
        s"failures=${r.callFailures} refusals=${r.refusals} incomplete=${r.incompleteReplies} " +
        s"input_tokens=${r.summary.inputTokens} output_tokens=${r.summary.outputTokens} " +
        s"actual_usd=${r.summary.actualUsd.fold("n/a")(_.bigDecimal.toPlainString)}"
