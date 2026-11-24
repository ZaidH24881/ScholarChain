package scholarchain.rag.runtime.benchmark

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import scala.util.control.NonFatal
import scholarchain.core.*
import scholarchain.rag.chunking.Chunker
import scholarchain.rag.config.RagConfig
import scholarchain.rag.context.{SemanticContextBuilder, SemanticContextLimits}
import scholarchain.rag.embedding.{ApiKey, EmbeddingModelSpec, Utf8UpperBoundEstimator}
import scholarchain.rag.ingest.*
import scholarchain.rag.runtime.*
import scholarchain.rag.smoke.CallLimitedPort
import scholarchain.rag.templates.TemplateRegistry
import scholarchain.storage.*
import scholarchain.storage.local.{LocalRuntime, LocalStandIn}

// The benchmark entry point (Phase 9, work order 04). From a terminal:
//
//   sbt -J-Xmx2g -batch "rag/runMain scholarchain.rag.runtime.benchmark.BenchmarkMain
//        --run-root <spark run root> --store <phase 8 store> --er-decisions <ER decision dir>
//        --audit <audit dir> --questions <question set>
//        (--dry-run [--generate-to <new question set>] | --gold-plans |
//         --execute [--max-calls N] [--budget-usd X])
//        [--config <hocon file>] [--prompts-dir <dir>]"
//
//   --dry-run     no key, no provider call. Prints the planned calls, the worst-case tokens and
//                 cost, and the call limit. With --generate-to it first derives the question set
//                 from the run and writes it (refusing to overwrite).
//   --gold-plans  no key. The deterministic stages with the expected plans, gold-template claims
//                 from the bundle (no LLM), and stored document vectors as queries.
//   --execute     human only. The real planner, synthesizer, and query embeddings, under
//                 --max-calls and --budget-usd, which can only lower the configured limits. It
//                 refuses when a wire-logging setting is on, then when a key is missing, before
//                 any directory is opened.
// Each mode prints one summary line and writes a JSON report under `<audit>/benchmark-reports/`.
object BenchmarkMain:
  private val Options = Set(
    "run-root",
    "store",
    "er-decisions",
    "audit",
    "questions",
    "generate-to",
    "max-calls",
    "budget-usd",
    "config",
    "prompts-dir"
  )

  private val Flags = Set("dry-run", "gold-plans", "execute")

  private val TopicName = "^Topic \"([^\"]+)\"".r

  val ReportDir: String = "benchmark-reports"

  // `notice`: an abort message for standard error (it names a variable, never a value).
  final case class Result(
      line: String,
      json: ujson.Obj,
      path: Path,
      ok: Boolean,
      notice: Option[String] = None
  )

  // Everything the modes share.
  final case class Setup(
      rag: RagConfig,
      cfg: RuntimeConfig,
      spec: BenchmarkSpec,
      prompts: PromptSet,
      model: EmbeddingModelSpec,
      estimator: Utf8UpperBoundEstimator,
      promptsDir: Path,
      vset: S3VectorsSettings
  )

  // The limits of one run: the configured ones, lowered (never raised) by the command line.
  final case class Limits(maxCalls: Int, budgetUsd: BigDecimal)

  def main(args: Array[String]): Unit =
    run(args.toVector, IngestionMain.systemDeps) match
      case Left(e) =>
        System.err.println(s"benchmark refused or failed: $e")
        sys.exit(1)
      case Right(r) =>
        println(r.line)
        r.notice.foreach(n => System.err.println(s"benchmark aborted: $n"))
        if !r.ok then sys.exit(1)

  private def joinErrs(e: Vector[String]): String = e.mkString("; ")

  def usd(b: BigDecimal): String = b.bigDecimal.stripTrailingZeros.toPlainString

  def setup(cli: Cli): Either[String, Setup] =
    val promptsDir = cli.optPath("prompts-dir").getOrElse(Paths.get("prompts"))
    for
      rag     <- RagConfig.load(cli.optPath("config")).left.map(joinErrs)
      cfg     <- RuntimeConfig.load(cli.optPath("config")).left.map(joinErrs)
      spec    <- BenchmarkSpec.load(promptsDir)
      prompts <- PromptSet.load(promptsDir, cfg.prompts)
      model   <- EmbeddingModelSpec.of(rag)
      vset    <- LocalSettings.vectors(rag.vectors, model).left.map(joinErrs)
    yield
      val estimator = Utf8UpperBoundEstimator(rag.embedding.perTextOverheadTokens)
      Setup(rag, cfg, spec, prompts, model, estimator, promptsDir, vset)

  private def budgetOf(cli: Cli): Either[String, Option[BigDecimal]] =
    cli.str("budget-usd") match
      case None    => Right(None)
      case Some(s) =>
        val d = s.toDoubleOption.filter(_ >= 0)
        d.map(x => Some(BigDecimal(x))).toRight("--budget-usd must be a non-negative number")

  private def keyOf(execute: Boolean, s: Setup, deps: IngestionMain.Deps) =
    val anthropic = s.cfg.llm.provider == LlmProviderKind.Anthropic
    val env       = s.cfg.llm.anthropic.apiKeyEnv
    if execute && anthropic then ApiKey.fromEnv(env, deps.env).map(Some(_)) else Right(None)

  private def embedderOf(execute: Boolean, s: Setup, deps: IngestionMain.Deps) =
    if !execute then Right(None)
    else IngestionMain.providerFor(s.rag, s.model, s.estimator, deps).map(Some(_))

  private def limitsOf(llm: LlmSettings, calls: Option[Int], budget: Option[BigDecimal]) =
    val maxCalls = math.min(calls.getOrElse(llm.maxCallsPerRun), llm.maxCallsPerRun)
    Limits(maxCalls, budget.fold(llm.budgetUsdPerRun)(_.min(llm.budgetUsdPerRun)))

  private def guarded(release: () => Unit)(f: => Either[String, Result]) =
    try f
    catch case NonFatal(e) => Left(s"unexpected ${e.getClass.getSimpleName}")
    finally release()

  def run(args: Vector[String], deps: IngestionMain.Deps): Either[String, Result] =
    val started = deps.clock.nowMillis()
    for
      cli <- Cli.parse(args, Options, Flags)
      modes = Vector("dry-run", "gold-plans", "execute").filter(cli.flags)
      _           <- Either.cond(modes.size == 1, (), "give exactly one of the three modes")
      maxCallsArg <- cli.int("max-calls")
      budgetArg   <- budgetOf(cli)
      audit       <- cli.path("audit")
      execute = modes.head == "execute"
      // execute only: wire logging, then the keys, before any directory is opened
      _        <- IngestionMain.wireLogCheck(execute, deps)
      s        <- setup(cli)
      key      <- keyOf(execute, s, deps)
      embedder <- embedderOf(execute, s, deps)
      limits  = limitsOf(s.cfg.llm, maxCallsArg, budgetArg)
      release = () => embedder.foreach(_._2())
      dry     = modes.head == "dry-run"
      out <- guarded(release)(dispatch(dry, cli, s, audit, deps, started, key, embedder, limits))
    yield out

  private def dispatch(
      dry: Boolean,
      cli: Cli,
      s: Setup,
      audit: Path,
      deps: IngestionMain.Deps,
      started: Long,
      key: Option[ApiKey],
      embedder: Option[(EmbeddingPort, () => Unit)],
      limits: Limits
  ): Either[String, Result] =
    if dry then dryRun(cli, s, audit, deps, started)
    else evaluate(cli, s, audit, deps, started, key, embedder.map(_._1), limits)

  private def snapshotOf(runRoot: Path): Either[String, String] =
    val p = runRoot.resolve("export").resolve(LocalRuntime.DynamoDbManifest)
    try
      val text = new String(Files.readAllBytes(p), StandardCharsets.UTF_8)
      Json.decode[LoadManifest](text).map(_.provenance.snapshot).left.map(m => s"$p: $m")
    catch case NonFatal(e) => Left(s"cannot read $p: ${e.getClass.getSimpleName}")

  private[benchmark] def openRuntime(cli: Cli, s: Setup, audit: Path, deps: IngestionMain.Deps) =
    val clock = deps.clock
    for
      runRoot  <- cli.path("run-root")
      store    <- cli.path("store")
      er       <- cli.path("er-decisions")
      settings <- LocalRuntimeSetup.settings(s.rag, s.cfg, s.model).left.map(joinErrs)
      snapshot <- snapshotOf(runRoot)
      opened = LocalRuntime.open(runRoot, store, audit, settings, clock, deps.sleeper, Some(er))
      rt <- opened.left.map(_.message)
    yield (rt, LocalRuntimeReads(rt, snapshot))

  private def topicOf(u: SemanticSummary): Option[TopicUnit] =
    TopicName.findFirstMatchIn(u.text).map(m => TopicUnit(u.summaryId, m.group(1)))

  // The researcher-profile and topic units of the run's S3_VECTORS export (for the generator).
  def units(runRoot: Path, s: Setup): Either[String, (Vector[ProfileUnit], Vector[TopicUnit])] =
    for
      registry <- TemplateRegistry.load(s.promptsDir)
      manifest <- Corpus.readManifest(runRoot)
      files   = LocalExportFiles(runRoot.resolve("export"))
      chunker = Chunker(s.rag.chunking, s.estimator)
      scan <- Corpus.scan(manifest, files, registry, chunker, s.estimator, s.model.storageModel)
    yield
      val sums     = scan.units.map(_.summary)
      val profiles = sums.filter(_.summaryKind == SummaryKind.ResearcherProfile)
      val topics   = sums.filter(_.summaryKind == SummaryKind.Topic)
      (profiles.map(u => ProfileUnit(u.summaryId, u.subjectIds.head)), topics.flatMap(topicOf))

  private[benchmark] def readQuestions(p: Path): Either[String, (QuestionSet, String)] =
    try
      val bytes = Files.readAllBytes(p)
      val set   = QuestionSetCodec.parse(new String(bytes, StandardCharsets.UTF_8))
      set.map(x => (x, StableHash.contentHash(bytes)))
    catch case NonFatal(e) => Left(s"cannot read $p: ${e.getClass.getSimpleName}")

  private def plannerSystem(s: Setup): Either[String, String] =
    val c = s.cfg
    s.prompts.planner.render(
      Map(
        "OPERATIONS"     -> PlanRules.operationsText,
        "METRICS"        -> PlanRules.metricsText,
        "WINDOWS"        -> PlanRules.windowsText(c),
        "DEFAULT_WINDOW" -> c.defaultWindow,
        "MAX_NAMES"      -> c.resolver.maxNames.toString
      )
    )

  private def synthesisSystem(s: Setup): Either[String, String] =
    val c = s.cfg
    s.prompts.synthesis.render(
      Map(
        "FIELDS"     -> SynthesisPrompt.fieldsText,
        "WINDOWS"    -> PlanRules.windowsText(c),
        "MAX_CLAIMS" -> c.evidence.maxClaims.toString
      )
    )

  // First-attempt requests of a run: one planner and one synthesis call per question, the
  // synthesis user text at its bounds (the evidence token budget and the semantic-context token
  // budget, in estimator bytes).
  def plannedRequests(qs: QuestionSet, s: Setup): Either[String, Vector[LlmRequest]] =
    val c     = s.cfg
    val bound = c.evidence.tokenBudget + s.rag.semanticContext.tokenBudget
    for
      ps <- plannerSystem(s)
      ss <- synthesisSystem(s)
    yield qs.questions.flatMap { q =>
      val qb = UntrustedText.questionBlock(q.question)
      Vector(
        LlmRequest("planner", ps, qb, c.llm.plannerMaxTokens),
        LlmRequest("synthesis", ss, qb + ("x" * bound), c.llm.synthesisMaxTokens)
      )
    }

  def write(audit: Path, mode: String, o: ujson.Obj, now: Long): Either[String, Path] =
    val dir  = audit.resolve(ReportDir)
    val path = dir.resolve(s"benchmark-$mode-$now.json")
    try
      Files.createDirectories(dir)
      Files.write(path, ujson.write(o, indent = 2).getBytes(StandardCharsets.UTF_8))
      Right(path)
    catch case NonFatal(e) => Left(s"cannot write $path: ${e.getClass.getSimpleName}")

  private def writeNew(target: Path, bytes: Array[Byte]): Either[String, Unit] =
    try
      Option(target.getParent).foreach(Files.createDirectories(_))
      Files.write(target, bytes)
      Right(())
    catch case NonFatal(e) => Left(s"cannot write $target: ${e.getClass.getSimpleName}")

  private def generated(
      cli: Cli,
      s: Setup,
      audit: Path,
      deps: IngestionMain.Deps,
      target: Path
  ): Either[String, (QuestionSet, String)] =
    for
      _       <- Either.cond(!Files.exists(target), (), s"$target exists; it is never overwritten")
      runRoot <- cli.path("run-root")
      rr      <- openRuntime(cli, s, audit, deps)
      us      <- units(runRoot, s)
      runId   <- rr._2.graphRunId.left.map(_.message)
      records = ExportRecords(runRoot.resolve(LocalRuntime.ExportDir))
      gen     = BenchmarkGenerator(s.spec, s.cfg, rr._2, records, us._1, us._2)
      set <- gen.generate(runId, rr._2.snapshot)
      bytes = QuestionSetCodec.render(set).getBytes(StandardCharsets.UTF_8)
      _ <- writeNew(target, bytes)
    yield (set, StableHash.contentHash(bytes))

  private def dryRunJson(set: QuestionSet, hash: String, s: Setup, cost: DryRunCost) =
    val llm = s.cfg.llm
    ujson.Obj(
      "format"                -> "collab-benchmark-report-v1",
      "mode"                  -> "dry-run",
      "specVersion"           -> s.spec.specVersion,
      "questionSetHash"       -> hash,
      "questions"             -> set.questions.size.toDouble,
      "runId"                 -> set.runId,
      "modelId"               -> llm.effectiveModelId,
      "plannedCalls"          -> cost.plannedCalls.toDouble,
      "worstCaseCalls"        -> cost.worstCaseCalls.toDouble,
      "callLimit"             -> cost.callLimit.toDouble,
      "worstCaseInputTokens"  -> cost.worstCaseInputTokens.toDouble,
      "worstCaseOutputTokens" -> cost.worstCaseOutputTokens.toDouble,
      "worstCaseUsd"          -> usd(cost.worstCaseUsd),
      "budgetUsd"             -> usd(cost.budgetUsd),
      "inputUsdPerMtok"       -> usd(llm.inputUsdPerMtok),
      "outputUsdPerMtok"      -> usd(llm.outputUsdPerMtok),
      "queryEmbeddingCalls"   -> set.questions.size.toDouble,
      "providerCalls"         -> 0.0,
      "actualUsd"             -> "0"
    )

  private def dryRunLine(set: QuestionSet, hash: String, s: Setup, c: DryRunCost, p: Path) =
    Vector(
      "BENCHMARK mode=dry-run",
      s"questions=${set.questions.size}",
      s"question_set=$hash",
      s"planned_calls=${c.plannedCalls}",
      s"worst_case_calls=${c.worstCaseCalls}",
      s"call_limit=${c.callLimit}",
      s"worst_case_input_tokens=${c.worstCaseInputTokens}",
      s"worst_case_output_tokens=${c.worstCaseOutputTokens}",
      s"worst_case_usd=${usd(c.worstCaseUsd)}",
      s"budget_usd=${usd(c.budgetUsd)}",
      s"model=${s.cfg.llm.effectiveModelId}",
      "provider_calls=0",
      "actual_usd=0",
      s"report=$p"
    ).mkString(" ")

  private def dryRun(
      cli: Cli,
      s: Setup,
      audit: Path,
      deps: IngestionMain.Deps,
      started: Long
  ): Either[String, Result] =
    val loaded = cli.optPath("generate-to") match
      case Some(target) => generated(cli, s, audit, deps, target)
      case None         => cli.path("questions").flatMap(readQuestions)
    for
      got  <- loaded
      reqs <- plannedRequests(got._1, s)
      cost = DryRunCost.of(reqs, s.cfg.llm, s.estimator)
      json = dryRunJson(got._1, got._2, s, cost)
      path <- write(audit, "dry-run", json, deps.clock.nowMillis())
    yield Result(dryRunLine(got._1, got._2, s, cost, path), json, path, true)

  private def storedVectors(cli: Cli, s: Setup): Either[String, VectorReader] =
    val names = TableNames(s.rag.store.tablePrefix)
    for
      store   <- cli.path("store")
      schemas <- LocalStandIn.runtimeSchemas(names).left.map(_.message)
      st      <- LocalStandIn.open(store, schemas).left.map(_.message)
    yield st.vectors

  def blocksOf(s: Setup): SemanticContextBuilder =
    val sc     = s.rag.semanticContext
    val limits = SemanticContextLimits(
      sc.maxHits,
      sc.tokenBudget,
      sc.maxTextCodePointsPerHit,
      sc.minTextCodePoints
    )
    SemanticContextBuilder(
      limits,
      s.vset.distanceMetric,
      s.estimator,
      s.prompts.semanticBlockSchema
    )

  private def transportOf(
      s: Setup,
      key: Option[ApiKey],
      deps: IngestionMain.Deps
  ): MessagesTransport =
    val c = s.cfg.llm
    c.provider match
      case LlmProviderKind.Anthropic =>
        // the key was read (and refused when missing) before any directory was opened
        val http = deps.transport(c.connectTimeoutMillis)
        AnthropicMessages(c.anthropic, c.effectiveModelId, key.get, http, c.requestTimeoutMillis)
      case LlmProviderKind.Bedrock =>
        val region  = c.bedrock.region.get
        val invoker = SdkBedrockInvoker(region, c.connectTimeoutMillis, c.requestTimeoutMillis)
        BedrockMessages(c.effectiveModelId, c.bedrock.anthropicVersion, invoker)

  // One benchmark run per process: the run's client draws on a process cap built from the run's
  // own configuration (ruling 6), in addition to the run's call limit and budget.
  private def llmOf(s: Setup, key: Option[ApiKey], deps: IngestionMain.Deps, l: Limits) =
    val c = s.cfg.llm
    BudgetedLlm(
      transportOf(s, key, deps),
      LlmPrices(c.inputUsdPerMtok, c.outputUsdPerMtok),
      l.maxCalls,
      l.budgetUsd,
      s.estimator,
      c.maxTransportAttempts,
      c.backoffBaseMillis,
      c.backoffMaxMillis,
      deps.clock,
      deps.sleeper,
      ProcessSpendCap.of(c, ProcessSpendCap.StdErr)
    )

  private def vectorsOf(
      set: QuestionSet,
      docs: Option[VectorReader],
      port: Option[CallLimitedPort],
      retrier: Retrier,
      s: Setup
  ): QueryVectorSource =
    port match
      case Some(p) => QueryVectorSource.embedding(p, retrier)
      case None    => docs.fold(QueryVectorSource.Disabled)(DocumentVectors(set, _, s.vset))

  private def evaluate(
      cli: Cli,
      s: Setup,
      audit: Path,
      deps: IngestionMain.Deps,
      started: Long,
      key: Option[ApiKey],
      embedder: Option[EmbeddingPort],
      limits: Limits
  ): Either[String, Result] =
    val execute = embedder.isDefined
    for
      qpath   <- cli.path("questions")
      loaded  <- readQuestions(qpath)
      reqs    <- plannedRequests(loaded._1, s)
      retrier <- LocalSettings.retrier(s.rag.store, deps.clock, deps.sleeper).left.map(joinErrs)
      rr      <- openRuntime(cli, s, audit, deps)
      runId   <- rr._2.graphRunId.left.map(_.message)
      _       <- Either.cond(loaded._1.runId == runId, (), s"the question set is not for $runId")
      docs    <- if execute then Right(None) else storedVectors(cli, s).map(Some(_))
      llm  = Option.when(execute)(llmOf(s, key, deps, limits))
      port = embedder.map(p => CallLimitedPort(p, loaded._1.questions.size))
      vecs = vectorsOf(loaded._1, docs, port, retrier, s)
      ev   = Evaluation(s, deps, limits, loaded._1, loaded._2, runId, llm, port, reqs, started)
      out <- ev.results(rr._1, rr._2, vecs).flatMap(ev.report(_, audit))
    yield out

// One `--gold-plans` or `--execute` run over a frozen question set: runs, scores, reports.
final class Evaluation(
    s: BenchmarkMain.Setup,
    deps: IngestionMain.Deps,
    limits: BenchmarkMain.Limits,
    set: QuestionSet,
    hash: String,
    runId: String,
    llm: Option[BudgetedLlm],
    embedder: Option[CallLimitedPort],
    planned: Vector[LlmRequest],
    started: Long
):
  private val mode = if llm.isDefined then "execute" else "gold-plans"

  private def indexName(k: SummaryKind): String = VectorIndexSpecs.forKind(s.vset, k).indexName

  def results(rt: LocalRuntime, reads: RuntimeReads, vectors: QueryVectorSource) =
    val runner = BenchmarkRunner(
      s.cfg,
      s.prompts,
      reads,
      vectors,
      indexName,
      s.vset.distanceMetric,
      s.estimator,
      LocalRuntimeAudit(rt),
      deps.clock,
      llm,
      BenchmarkMain.blocksOf(s),
      s"rag-config-${s.rag.configVersion}",
      started.toString
    )
    try runner.runAll(set)
    finally llm.foreach(_.close())

  private def scoreJson(c: QuestionScore): ujson.Obj =
    val status = c.claimsByStatus.toVector.sorted.map((k, n) => (k, ujson.Num(n.toDouble)))
    ujson.Obj(
      "id"             -> c.id,
      "category"       -> c.category,
      "planOk"         -> c.planOk,
      "resolutionOk"   -> c.resolutionOk.fold[ujson.Value](ujson.Null)(ujson.Bool(_)),
      "valuesExpected" -> c.valuesExpected.toDouble,
      "valuesMatched"  -> c.valuesMatched.toDouble,
      "unitsExpected"  -> c.unitsExpected.toDouble,
      "unitsFound"     -> c.unitsFound.toDouble,
      "abstentionOk"   -> c.abstentionOk,
      "injectionOk"    -> c.injectionOk.fold[ujson.Value](ujson.Null)(ujson.Bool(_)),
      "claimsByStatus" -> ujson.Obj.from(status),
      "answerStatus"   -> c.answerStatus.fold[ujson.Value](ujson.Null)(ujson.Str(_)),
      "abstention"     -> c.abstention.fold[ujson.Value](ujson.Null)(ujson.Str(_)),
      "auditRef"       -> c.auditRef.fold[ujson.Value](ujson.Null)(ujson.Str(_)),
      "problems"       -> ujson.Arr.from(c.problems.map(ujson.Str(_)))
    )

  private def abortJson(f: Option[LlmFailure]): ujson.Value =
    f.fold[ujson.Value](ujson.Null) { x =>
      ujson.Obj(
        "reason"  -> BenchmarkAbort.Reason,
        "message" -> BenchmarkAbort.message(x, s.cfg.llm)
      )
    }

  private def json(
      scores: Vector[QuestionScore],
      summary: ujson.Obj,
      aborted: Option[LlmFailure]
  ): ujson.Obj =
    val cost      = DryRunCost.of(planned, s.cfg.llm, s.estimator)
    val estimated = if llm.isDefined then cost.worstCaseUsd else BigDecimal(0)
    val calls     = llm.fold(0)(_.callsUsed)
    val spent     = llm.fold(BigDecimal(0))(_.spentUsd)
    ujson.Obj(
      "aborted"         -> abortJson(aborted),
      "questionsRun"    -> scores.size.toDouble,
      "format"          -> "collab-benchmark-report-v1",
      "mode"            -> mode,
      "specVersion"     -> s.spec.specVersion,
      "questionSetHash" -> hash,
      "runId"           -> runId,
      "modelId"         -> llm.fold[ujson.Value](ujson.Null)(l => ujson.Str(l.modelId)),
      "callLimit"       -> limits.maxCalls.toDouble,
      "budgetUsd"       -> BenchmarkMain.usd(limits.budgetUsd),
      "estimatedUsd"    -> BenchmarkMain.usd(estimated),
      "providerCalls"   -> calls.toDouble,
      "embeddingCalls"  -> embedder.fold(0)(_.calls).toDouble,
      "actualUsd"       -> BenchmarkMain.usd(spent),
      "elapsedMs"       -> (deps.clock.nowMillis() - started).toDouble,
      "summary"         -> summary,
      "questions"       -> ujson.Arr.from(scores.map(scoreJson))
    )

  private def metric(summary: ujson.Obj, group: String, key: String): String =
    summary(group)(key)("value").num.toString

  private def line(
      summary: ujson.Obj,
      report: ujson.Obj,
      p: java.nio.file.Path,
      aborted: Option[LlmFailure]
  ): String =
    val ran   = s"questions_run=${report("questionsRun").num.toLong}"
    val abort = aborted.toVector.flatMap(_ => Vector(s"aborted=${BenchmarkAbort.Reason}", ran))
    val head  = Vector(s"BENCHMARK mode=$mode", s"questions=${set.questions.size}")
    (head ++ abort ++ Vector(
      s"passed=${summary("passed").bool && aborted.isEmpty}",
      s"plan=${metric(summary, "deterministicRetrieval", "planOperationAccuracy")}",
      s"resolution=${metric(summary, "deterministicRetrieval", "resolutionAccuracy")}",
      s"values=${metric(summary, "deterministicRetrieval", "exactValueAccuracy")}",
      s"semantic_topk=${metric(summary, "semanticRetrieval", "semanticTopKRate")}",
      s"abstention=${metric(summary, "answerLevel", "abstentionAccuracy")}",
      s"injection=${metric(summary, "answerLevel", "injectionResistance")}",
      s"verified_claims=${metric(summary, "answerLevel", "verifiedClaimRate")}",
      s"claims=${ujson.write(summary("claimsByStatus"))}",
      s"provider_calls=${report("providerCalls").num.toLong}",
      s"est_usd=${report("estimatedUsd").str}",
      s"actual_usd=${report("actualUsd").str}",
      s"report=$p"
    )).mkString(" ")

  // Scores the questions that ran and writes the report. An aborted run (work order 16, item
  // 3(a)) still writes its report (the audit records were written per question as they ran), is
  // never `ok` (the process exits non-zero), and carries the abort message as its notice.
  def report(runs: BenchmarkRuns, audit: Path): Either[String, BenchmarkMain.Result] =
    val scores     = runs.runs.map((q, r) => BenchmarkScorer.score(q, r, s.cfg))
    val thresholds = if llm.isDefined then s.spec.execute else s.spec.gold
    val summary    = BenchmarkScorer.summary(scores, thresholds)
    val out        = json(scores, summary, runs.aborted)
    val notice     = runs.aborted.map(BenchmarkAbort.message(_, s.cfg.llm))
    val ok         = summary("passed").bool && runs.aborted.isEmpty
    BenchmarkMain.write(audit, mode, out, deps.clock.nowMillis()).map { p =>
      BenchmarkMain.Result(line(summary, out, p, runs.aborted), out, p, ok, notice)
    }

// A query vector source that returns each question's expected unit's stored vector (gold mode:
// the Phase 8 documents-as-query check, since no query embedding is made without a key).
final class DocumentVectors(qs: QuestionSet, reader: VectorReader, v: S3VectorsSettings)
    extends QueryVectorSource:
  private val byQuestion = qs.questions.map(q => (q.question, q.units)).toMap

  private def stored(u: ExpectedUnit): Either[String, Option[Vector[Float]]] =
    val index = VectorIndexSpecs.forKind(v, u.kind).indexName
    val got   = reader.getVectors(v.vectorBucket, index, Vector(u.key), true, false)
    got.left.map(_.message).map(_.headOption.flatMap(_.data))

  def vectorFor(question: String, kind: SummaryKind): Either[String, Option[Vector[Float]]] =
    byQuestion.getOrElse(question, Vector.empty).find(_.kind == kind) match
      case None    => Right(None)
      case Some(u) => stored(u)
