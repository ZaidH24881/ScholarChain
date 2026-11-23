package scholarchain.rag.ingest

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import java.util.Locale
import scala.util.control.NonFatal
import scholarchain.core.*
import scholarchain.rag.chunking.Chunker
import scholarchain.rag.config.RagConfig
import scholarchain.rag.embedding.*
import scholarchain.rag.templates.TemplateRegistry
import scholarchain.storage.*
import scholarchain.storage.local.LocalStandIn

/**
 * The human-run embedding entry point (Phase 8, work order 05), in the style of Phase 5's
 * `AdjudicationMain`. From the human's own terminal:
 * {{{
 *   sbt "rag/runMain scholarchain.rag.ingest.IngestionMain --run-root <spark run root>
 *        --store <local store dir> [--dry-run | --execute --nonce <nonce>]
 *        [--max-calls N] [--token-budget N] [--provider voyage|bedrock-titan]
 *        [--config <hocon file>] [--prompts-dir <dir>]"
 * }}}
 *
 *   - `--dry-run` (the default) makes no provider call and needs no key: it decodes and checks
 *     every unit against the template registry, plans the work manifest, applies the cache skip
 *     rule, and prints counts, batches, planned calls, estimated tokens, and the worst-case cost.
 *   - `--execute` refuses when a wire-logging property is set, then reads the key variable
 *     (`embedding.voyage.api-key-env`, `VOYAGE_API_KEY`) and refuses when it is unset or blank,
 *     both before any directory is created or any client is built. It then runs the bounded
 *     embedding run and, only when it completed, loads the vectors into the local stand-in.
 *
 * Both modes print one summary line and write a JSON summary under `<store>/rag-reports/`. The line
 * names `cache_hits` and `cache_misses` (unique texts with and without a cached vector at the start
 * of the run). A text with a cached vector never reaches the provider, and the vector load records
 * the `load-state` items and active-run pointers of the `S3_VECTORS` manifest and of each index. So
 * a store seeded with a copied embedding cache is rebuilt with no provider request (Phase 14, E1
 * point 4); `--token-budget 1` makes any miss stop the run before a request.
 */
object IngestionMain:
  val CodeVersion: String = "scholarchain-rag-embedding-v1"
  val ReportDir: String   = "rag-reports"

  private val Options =
    Set(
      "run-root",
      "store",
      "max-calls",
      "token-budget",
      "provider",
      "nonce",
      "config",
      "prompts-dir"
    )
  private val Flags = Set("dry-run", "execute")

  /** The process dependencies; tests pass stubs. */
  final case class Deps(
      env: String => Option[String],
      props: String => Option[String],
      clock: Clock,
      sleeper: Sleeper,
      transport: Long => HttpTransport
  )

  def systemDeps: Deps =
    Deps(
      k => sys.env.get(k),
      k => sys.props.get(k),
      Clock.system,
      Sleeper.thread,
      JdkHttpTransport(_)
    )

  def main(args: Array[String]): Unit =
    run(args.toVector, systemDeps) match
      case Left(e) =>
        System.err.println(s"embedding run refused or failed: $e")
        sys.exit(1)
      case Right(r) =>
        println(r.line)
        if !r.ok then sys.exit(1)

  /** The printed line, the JSON summary, its path, and whether the run ended cleanly. */
  final case class Result(line: String, json: ujson.Obj, path: Path, ok: Boolean)

  private def joinErrs(e: Vector[String]): String = e.mkString("; ")

  private[rag] def nonceOf(cli: Cli, execute: Boolean): Either[String, Option[String]] =
    val supplied = cli.str("nonce").filter(_.trim.nonEmpty)
    if execute && supplied.isEmpty then
      Left("--execute needs --nonce <nonce> (the same nonce resumes the same run)")
    else Right(supplied)

  private[rag] def wireLogCheck(execute: Boolean, deps: Deps): Either[String, Unit] =
    if !execute then Right(())
    else
      val ps = WireLogGuard.problems(deps.env, deps.props)
      if ps.isEmpty then Right(())
      else Left(s"wire logging could expose the key; unset it first: ${ps.mkString("; ")}")

  def run(args: Vector[String], deps: Deps): Either[String, Result] =
    val started = deps.clock.nowMillis()
    for
      cli <- Cli.parse(args, Options, Flags)
      _   <- Either.cond(
        !(cli.flags("dry-run") && cli.flags("execute")),
        (),
        "--dry-run and --execute exclude each other"
      )
      execute = cli.flags("execute")
      runRoot     <- cli.path("run-root")
      store       <- cli.path("store")
      maxCallsArg <- cli.int("max-calls")
      budgetArg   <- cli.long("token-budget")
      nonce       <- nonceOf(cli, execute)
      // 1. Wire logging would print the Authorization header: refused first.
      _      <- wireLogCheck(execute, deps)
      loaded <- RagConfig.load(cli.optPath("config")).left.map(joinErrs)
      cfg = cli
        .str("provider")
        .fold(loaded)(p => loaded.copy(embedding = loaded.embedding.copy(provider = p)))
      _    <- Either.cond(RagConfig.errors(cfg).isEmpty, (), joinErrs(RagConfig.errors(cfg)))
      spec <- EmbeddingModelSpec.of(cfg)
      estimator = Utf8UpperBoundEstimator(cfg.embedding.perTextOverheadTokens)
      // 2. The key (execute only), before any directory or client exists.
      embedder <-
        if execute then providerFor(cfg, spec, estimator, deps).map(Some(_)) else Right(None)
      result <- afterPreflight(
        cli,
        cfg,
        spec,
        estimator,
        runRoot,
        store,
        maxCallsArg.getOrElse(cfg.embedding.maxCallsPerRun),
        budgetArg.getOrElse(cfg.embedding.tokenBudgetPerRun),
        nonce,
        embedder,
        deps,
        started
      )
    yield result

  /** The provider adapter of `cfg.embedding.provider`, and how to release it. */
  private[rag] def providerFor(
      cfg: RagConfig,
      spec: EmbeddingModelSpec,
      estimator: TokenEstimator,
      deps: Deps
  ): Either[String, (EmbeddingPort, () => Unit)] =
    cfg.embedding.provider match
      case RagConfig.Voyage =>
        VoyageEmbedder
          .create(
            spec,
            cfg.voyage,
            deps.env,
            estimator,
            deps.clock,
            deps.transport(cfg.voyage.connectTimeoutMillis)
          )
          .map(e => (e, () => ()))
      case RagConfig.BedrockTitan =>
        TitanEmbedder.create(spec, cfg.titan, estimator).map((e, inv) => (e, () => inv.close()))
      case other => Left(s"unknown embedding provider '$other'")

  private def afterPreflight(
      cli: Cli,
      cfg: RagConfig,
      spec: EmbeddingModelSpec,
      estimator: TokenEstimator,
      runRoot: Path,
      store: Path,
      maxCalls: Int,
      budget: Long,
      nonce: Option[String],
      embedder: Option[(EmbeddingPort, () => Unit)],
      deps: Deps,
      started: Long
  ): Either[String, Result] =
    val promptsDir = cli.optPath("prompts-dir").getOrElse(Paths.get("prompts"))
    try
      for
        registry <- TemplateRegistry.load(promptsDir)
        _        <- Either.cond(
          registry.indexErrors(cfg.vectors.indexes).isEmpty,
          (),
          joinErrs(registry.indexErrors(cfg.vectors.indexes))
        )
        vset     <- LocalSettings.vectors(cfg.vectors, spec).left.map(joinErrs)
        eset     <- LocalSettings.embedding(vset, cfg, maxCalls, budget).left.map(joinErrs)
        manifest <- Corpus.readManifest(runRoot)
        files   = LocalExportFiles(runRoot.resolve("export"))
        chunker = Chunker(cfg.chunking, estimator)
        scan <- Corpus.scan(manifest, files, registry, chunker, estimator, spec.storageModel)
        _    <- Either.cond(
          embedder.isEmpty || scan.clean,
          (),
          s"${scan.registryRejects.size} registry rejects, ${scan.decodeFailures.size} decode " +
            s"failures, ${scan.chunkRefusals.size} chunk refusals; no provider call was made. " +
            "First: " +
            (scan.registryRejects ++ scan.decodeFailures ++ scan.chunkRefusals)
              .take(3)
              .mkString(" | ")
        )
        names = TableNames(cfg.store.tablePrefix)
        schemas <- LocalStandIn.runtimeSchemas(names).left.map(_.message)
        standIn <- LocalStandIn.open(store, schemas).left.map(_.message)
        retrier <- LocalSettings.retrier(cfg.store, deps.clock, deps.sleeper).left.map(joinErrs)
        wiring = StorageWiring(
          standIn.objects,
          standIn.keyValues,
          standIn.vectors,
          LocalSettings.s3(cfg.store),
          names,
          retrier,
          deps.clock,
          deps.sleeper
        )
        planner = wiring.planner(vset, eset, estimator)
        plan   <- planner.plan(manifest, files).left.map(_.message)
        cached <- planner.cached(plan).left.map(_.message)
        counts = planner.counts(plan, cached)
        base   = Summary.base(
          cfg,
          spec,
          estimator,
          registry,
          manifest,
          scan,
          plan,
          counts,
          vset,
          maxCalls,
          budget
        )
        out <- embedder match
          case None                  => Right(Summary.dryRun(base, counts, cfg))
          case Some((port, release)) =>
            try
              for
                _   <- standIn.ensureIndexes(vset).left.map(_.message)
                ran <- wiring
                  .ingestion(vset, eset, estimator, port)
                  .run(
                    manifest,
                    files,
                    EmbeddingRunRequest(CodeVersion, cfg.configVersion, nonce.get)
                  )
                  .left
                  .map(_.message)
              yield Summary.executed(base, ran._1, ran._2, port, cfg)
            finally release()
        result <- Summary.finish(
          out,
          store,
          deps.clock.nowMillis() - started,
          deps.clock.nowMillis()
        )
      yield result
    catch case NonFatal(e) => Left(s"unexpected ${e.getClass.getSimpleName}")

/** The run summary: one printed line and a JSON document (`rag-embedding-summary-v1`). */
object Summary:
  private def n(x: Long): ujson.Value         = ujson.Num(x.toDouble)
  private def str(s: String): ujson.Value     = ujson.Str(s)
  private def usd(x: BigDecimal): ujson.Value =
    ujson.Str(x.bigDecimal.stripTrailingZeros.toPlainString)

  /** Fields shared by both modes. */
  def base(
      cfg: RagConfig,
      spec: EmbeddingModelSpec,
      estimator: TokenEstimator,
      registry: TemplateRegistry,
      m: LoadManifest,
      scan: CorpusScan,
      plan: EmbeddingPlan,
      counts: EmbeddingDryRun,
      vset: S3VectorsSettings,
      maxCalls: Int,
      budget: Long
  ): ujson.Obj =
    val perIndex =
      plan.manifest.items.groupBy(_.indexName).view.mapValues(_.size).toVector.sortBy(_._1)
    val byReason =
      counts.rejects.groupBy(_.reason.wire).view.mapValues(_.size).toVector.sortBy(_._1)
    val firstRejects = (scan.registryRejects ++ scan.decodeFailures ++ scan.chunkRefusals ++
      counts.rejects.map(r => s"${r.file}:${r.line} ${r.reason.wire}: ${r.detail}")).take(10)
    ujson.Obj(
      "format"   -> str("rag-embedding-summary-v1"),
      "provider" -> str(spec.provider),
      "model"    -> ujson.Obj(
        "format"            -> str(EmbeddingModelSpec.Format),
        "modelId"           -> str(spec.modelId),
        "versionToken"      -> str(spec.versionToken),
        "outputDimension"   -> n(spec.outputDimension.toLong),
        "outputDtype"       -> str(spec.outputDtype),
        "documentInputType" -> str(spec.documentInputType),
        "queryInputType"    -> str(spec.queryInputType),
        "truncation"        -> ujson.Bool(spec.truncation)
      ),
      "tokenEstimatorId" -> str(estimator.estimatorId),
      "templateRegistry" -> str(registry.registryVersion),
      "chunkingPolicy"   -> str(cfg.chunking.policyVersion),
      "loadManifestId"   -> str(m.manifestId),
      "loadRunId"        -> str(m.provenance.runId),
      "workManifestId"   -> str(plan.manifest.workManifestId),
      "units"            -> n(counts.units.toLong),
      "unitsPerIndex"    -> ujson.Obj.from(perIndex.map((k, v) => k -> n(v.toLong))),
      "duplicates"       -> n(counts.duplicates.toLong),
      "uniqueTexts"      -> n(counts.uniqueTexts.toLong),
      "skipped"          -> n(counts.skipped.toLong),
      "toEmbed"          -> n(counts.toEmbed.toLong),
      // Phase 14 (E1 point 4): the cache check at the start of the run, per unique text. A
      // rebuild from a copied cache must show cacheMisses = 0 before and after --execute.
      "cacheHits"             -> n(counts.skipped.toLong),
      "cacheMisses"           -> n(counts.toEmbed.toLong),
      "planRejects"           -> n(counts.rejects.size.toLong),
      "planRejectsByReason"   -> ujson.Obj.from(byReason.map((k, v) => k -> n(v.toLong))),
      "batches"               -> n(counts.batches.toLong),
      "plannedCalls"          -> n(counts.calls.toLong),
      "estimatedTokens"       -> n(counts.estimatedTokens),
      "maxCallsPerRun"        -> n(maxCalls.toLong),
      "tokenBudgetPerRun"     -> n(budget),
      "registryRejects"       -> n(scan.registryRejects.size.toLong),
      "decodeFailures"        -> n(scan.decodeFailures.size.toLong),
      "chunkRefusals"         -> n(scan.chunkRefusals.size.toLong),
      "maxChunksPerUnit"      -> n(scan.maxChunksPerUnit.toLong),
      "longestMetadataList"   -> n(scan.longestMetadataList.toLong),
      "maxMetadataListValues" -> n(vset.maxMetadataListValues.toLong),
      "longestTextCodePoints" -> n(scan.longestTextCodePoints.toLong),
      "largestTokenEstimate"  -> n(scan.largestTokenEstimate.toLong),
      "firstRejects"          -> ujson.Arr.from(firstRejects.map(str))
    )

  private def cost(o: ujson.Obj, prefix: String, c: CostEstimate): Unit =
    o.value(s"${prefix}Tokens") = n(c.tokens)
    o.value(s"${prefix}Usd") = usd(c.usdWithoutAllowance)
    o.value(s"${prefix}UsdAfterFreeAllowance") = usd(c.usdWithAllowance)

  def dryRun(base: ujson.Obj, counts: EmbeddingDryRun, cfg: RagConfig): ujson.Obj =
    val o              = ujson.Obj.from(base.value)
    def num(k: String) = base.value(k).num
    o.value("mode") = str("dry-run")
    cost(o, "worstCase", CostEstimate.of(counts.estimatedTokens, cfg.cost))
    o.value("embedded") = n(0)
    o.value("calls") = n(0)
    o.value("limitReached") = str("none")
    o.value("failures") = n(0)
    o.value("ok") = ujson.Bool(
      num("registryRejects") == 0 && num("decodeFailures") == 0 && num("chunkRefusals") == 0 &&
        num("planRejects") == 0 && num("longestMetadataList") <= num("maxMetadataListValues")
    )
    o

  def executed(
      base: ujson.Obj,
      report: EmbeddingRunReport,
      load: Option[VectorLoadResult],
      port: EmbeddingPort,
      cfg: RagConfig
  ): ujson.Obj =
    val o        = ujson.Obj.from(base.value)
    val p        = report.progress
    val reported = p.batches.map(_.reportedTokens).sum
    val under    = p.batches.filter(b => b.reportedTokens > b.estimatedTokens).map(_.batchId)
    val limit    = report.outcome match
      case EmbeddingRunOutcome.Stopped(r, d) => s"${r.wire}: $d"
      case _                                 => "none"
    val outcome = report.outcome match
      case EmbeddingRunOutcome.Completed     => "COMPLETED"
      case EmbeddingRunOutcome.Stopped(r, _) => s"STOPPED_${r.wire}"
      case EmbeddingRunOutcome.Failed(why)   => s"FAILED: $why"
    val runFailed = report.outcome match
      case _: EmbeddingRunOutcome.Failed => 1
      case _                             => 0
    val loadRejects = load.toVector.flatMap(_.indexes.flatMap(_.rejects))
    val failed      = p.failedNow + p.invalid + runFailed +
      load.toVector.flatMap(_.indexes).count(_.outcome.isInstanceOf[IndexOutcome.Failed])
    o.value("mode") = str("execute")
    o.value("embeddingRunId") = str(report.runId)
    o.value("outcome") = str(outcome)
    o.value("embedded") = n(report.textsEmbeddedThisInvocation.toLong)
    o.value("embeddedInRun") = n(p.embedded.toLong)
    o.value("cacheHitsInRun") = n(p.cacheHits.toLong)
    o.value("calls") = n(report.callsThisInvocation.toLong)
    o.value("callsUsedInRun") = n(p.callsUsed.toLong)
    o.value("tokensUsedInRunEstimated") = n(p.tokensUsed)
    cost(o, "worstCase", CostEstimate.of(report.plan.estimatedTokens, cfg.cost))
    cost(o, "actual", CostEstimate.of(reported, cfg.cost))
    o.value("estimateUndercounts") = ujson.Arr.from(under.map(str))
    o.value("limitReached") = str(limit)
    o.value("invalidVectors") = n(p.invalid.toLong)
    o.value("failures") = n(failed.toLong)
    o.value("loadRejects") = n(loadRejects.size.toLong)
    o.value("load") = load.fold[ujson.Value](ujson.Null)(l =>
      ujson.Arr.from(
        l.indexes.map(i =>
          ujson.Obj(
            "indexName"        -> str(i.indexName),
            "outcome"          -> str(i.outcome.toString),
            "vectorsWritten"   -> n(i.vectorsWritten),
            "vectorsUnchanged" -> n(i.vectorsUnchanged),
            "vectorsRestamped" -> n(i.vectorsRestamped),
            "vectorsFromCache" -> n(i.vectorsFromCache),
            "replacements"     -> n(i.replacements.size.toLong),
            "rejects"          -> n(i.rejects.size.toLong),
            "pointer"          -> str(i.pointer.toString.take(300))
          )
        )
      )
    )
    port match
      case v: VoyageEmbedder =>
        o.value("providerCalls") = ujson.Arr.from(
          v.calls.map(c =>
            ujson.Obj(
              "texts"          -> n(c.texts.toLong),
              "status"         -> n(c.status.toLong),
              "reportedTokens" -> c.reportedTokens.fold[ujson.Value](ujson.Null)(t => n(t)),
              "latencyMs"      -> n(c.latencyMillis),
              "outcome"        -> str(c.outcome.take(300))
            )
          )
        )
      case _ => ()
    o.value("ok") = ujson.Bool(
      report.outcome == EmbeddingRunOutcome.Completed && failed == 0 && loadRejects.isEmpty &&
        load.exists(_.succeeded)
    )
    o

  private def fmt(d: Double): String = String.format(Locale.ROOT, "%.1f", Double.box(d))

  /** Text of a summary field for the line: strings as they are, numbers as whole numbers. */
  private def text(o: ujson.Obj, k: String): String =
    o.value.get(k) match
      case Some(ujson.Str(s)) => s
      case Some(ujson.Num(d)) => d.toLong.toString
      case Some(other)        => other.toString
      case None               => "-"

  /** Add elapsed time and throughput, write the JSON, build the line. */
  def finish(
      o: ujson.Obj,
      store: Path,
      elapsedMillis: Long,
      nowMillis: Long
  ): Either[String, IngestionMain.Result] =
    val secs = math.max(elapsedMillis, 1L).toDouble / 1000.0
    o.value("elapsedMs") = n(elapsedMillis)
    o.value("unitsPerSecond") = str(fmt(o.value("units").num / secs))
    o.value("embeddedPerSecond") = str(fmt(o.value("embedded").num / secs))
    val mode = o.value("mode").str
    val dir  = store.resolve(IngestionMain.ReportDir)
    val path = dir.resolve(s"embedding-$mode-$nowMillis.json")
    try
      Files.createDirectories(dir)
      Files.write(path, ujson.write(o, indent = 2).getBytes(StandardCharsets.UTF_8))
      val rejects =
        o.value("planRejects").num.toLong + o.value.get("loadRejects").fold(0L)(_.num.toLong)
      val line = Vector(
        s"EMBEDDING mode=$mode",
        s"provider=${text(o, "provider")}",
        s"model=${o.value("model")("modelId").str}",
        s"version=${o.value("model")("versionToken").str}",
        s"units=${text(o, "units")}",
        s"skipped=${text(o, "skipped")}",
        s"duplicates=${text(o, "duplicates")}",
        s"to_embed=${text(o, "toEmbed")}",
        s"cache_hits=${text(o, "cacheHits")}",
        s"cache_misses=${text(o, "cacheMisses")}",
        s"embedded=${text(o, "embedded")}",
        s"rejects=$rejects",
        s"batches=${text(o, "batches")}",
        s"planned_calls=${text(o, "plannedCalls")}",
        s"calls=${text(o, "calls")}",
        s"est_tokens=${text(o, "estimatedTokens")}",
        s"est_usd=${text(o, "worstCaseUsd")}",
        s"est_usd_after_free=${text(o, "worstCaseUsdAfterFreeAllowance")}",
        s"actual_tokens=${o.value.get("actualTokens").fold("0")(_.num.toLong.toString)}",
        s"actual_usd=${o.value.get("actualUsd").fold("0")(_.str)}",
        s"limit_reached=${text(o, "limitReached").takeWhile(_ != ':')}",
        s"failures=${text(o, "failures")}",
        s"elapsed_ms=$elapsedMillis",
        s"units_per_s=${text(o, "unitsPerSecond")}",
        s"longest_list=${text(o, "longestMetadataList")}/${text(o, "maxMetadataListValues")}",
        s"registry_rejects=${text(o, "registryRejects")}",
        s"summary=$path"
      ).mkString(" ")
      Right(IngestionMain.Result(line, o, path, o.value("ok").bool))
    catch
      case NonFatal(e) => Left(s"cannot write the summary under $dir: ${e.getClass.getSimpleName}")
