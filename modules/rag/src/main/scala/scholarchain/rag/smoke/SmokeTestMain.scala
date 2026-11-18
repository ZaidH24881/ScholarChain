package scholarchain.rag.smoke

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import scala.util.control.NonFatal
import scholarchain.core.SummaryKind
import scholarchain.rag.chunking.Chunker
import scholarchain.rag.config.RagConfig
import scholarchain.rag.embedding.{EmbeddingModelSpec, Utf8UpperBoundEstimator}
import scholarchain.rag.ingest.*
import scholarchain.rag.templates.TemplateRegistry
import scholarchain.storage.*
import scholarchain.storage.local.LocalStandIn

/**
 * The human-run retrieval smoke test (Phase 8, work order 05;
 * `prompts/smoke/retrieval-smoke-spec-v1.md`). From the human's own terminal, after an executed
 * embedding run:
 * {{{
 *   sbt "rag/runMain scholarchain.rag.smoke.SmokeTestMain --run-root <spark run root>
 *        --store <local store dir> [--max-calls N] [--documents-only]
 *        [--provider voyage|bedrock-titan] [--config <file>] [--prompts-dir <dir>]"
 * }}}
 * It opens the existing local store (never creates one), loads its vectors into the in-memory
 * index, searches only each index's active run, and embeds the derived query set with
 * `input_type = query` under a hard call limit of at most the spec's 30 requests (`--max-calls` can
 * only lower it). `--documents-only` runs the checks that need no provider call and reads no key.
 */
object SmokeTestMain:
  private val Options = Set("run-root", "store", "max-calls", "provider", "config", "prompts-dir")
  private val Flags   = Set("documents-only")

  final case class Result(lines: Vector[String], json: ujson.Obj, path: Path, ok: Boolean)

  def main(args: Array[String]): Unit =
    run(args.toVector, IngestionMain.systemDeps, () => System.nanoTime()) match
      case Left(e) =>
        System.err.println(s"smoke test refused or failed: $e")
        sys.exit(1)
      case Right(r) =>
        r.lines.foreach(println)
        if !r.ok then sys.exit(1)

  private def joinErrs(e: Vector[String]): String = e.mkString("; ")

  def run(
      args: Vector[String],
      deps: IngestionMain.Deps,
      nanoTime: () => Long
  ): Either[String, Result] =
    for
      cli <- Cli.parse(args, Options, Flags)
      queries = !cli.flags("documents-only")
      runRoot  <- cli.path("run-root")
      store    <- cli.path("store")
      limitArg <- cli.int("max-calls")
      _        <- IngestionMain.wireLogCheck(queries, deps)
      loaded   <- RagConfig.load(cli.optPath("config")).left.map(joinErrs)
      cfg = cli
        .str("provider")
        .fold(loaded)(p => loaded.copy(embedding = loaded.embedding.copy(provider = p)))
      _    <- Either.cond(RagConfig.errors(cfg).isEmpty, (), joinErrs(RagConfig.errors(cfg)))
      spec <- EmbeddingModelSpec.of(cfg)
      estimator  = Utf8UpperBoundEstimator(cfg.embedding.perTextOverheadTokens)
      promptsDir = cli.optPath("prompts-dir").getOrElse(Paths.get("prompts"))
      smoke <- SmokeSpec.load(promptsDir)
      limit = math.min(limitArg.getOrElse(smoke.maxProviderCalls), smoke.maxProviderCalls)
      embedder <-
        if queries then IngestionMain.providerFor(cfg, spec, estimator, deps).map(Some(_))
        else Right(None)
      _ <- Either.cond(
        Files.isRegularFile(store.resolve("STANDIN.txt")),
        (),
        s"$store is not a local store; run the embedding with --execute first"
      )
      out <-
        try body(cfg, spec, smoke, limit, promptsDir, runRoot, store, embedder, deps, nanoTime)
        finally embedder.foreach(_._2())
    yield out

  private def body(
      cfg: RagConfig,
      spec: EmbeddingModelSpec,
      smoke: SmokeSpec,
      limit: Int,
      promptsDir: Path,
      runRoot: Path,
      store: Path,
      embedder: Option[(EmbeddingPort, () => Unit)],
      deps: IngestionMain.Deps,
      nanoTime: () => Long
  ): Either[String, Result] =
    try
      val estimator = Utf8UpperBoundEstimator(cfg.embedding.perTextOverheadTokens)
      for
        registry <- TemplateRegistry.load(promptsDir)
        vset     <- LocalSettings.vectors(cfg.vectors, spec).left.map(joinErrs)
        manifest <- Corpus.readManifest(runRoot)
        files = LocalExportFiles(runRoot.resolve("export"))
        scan <- Corpus.scan(
          manifest,
          files,
          registry,
          Chunker(cfg.chunking, estimator),
          estimator,
          spec.storageModel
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
        runner = SmokeRunner(smoke, vset, wiring.search(vset), wiring.pointers, nanoTime)
        memory = standIn.vectors.inMemory
        active <- SummaryKind.values.toVector
          .foldLeft[Either[StorageError, Vector[(SummaryKind, Vector[StoredUnit])]]](
            Right(Vector.empty)
          )((acc, k) => acc.flatMap(v => runner.activeUnits(memory, k).map(us => v :+ (k -> us))))
          .left
          .map(_.message)
        otherModel = active
          .flatMap(_._2)
          .count(_.metadata.embeddingModelVersion != spec.versionToken)
        _ <- Either.cond(
          otherModel == 0,
          (),
          s"$otherModel active vectors were embedded with another model version than ${spec.versionToken}"
        )
        activeKeys = active.flatMap(_._2.map(_.key)).toSet
        cases      = SmokeCases.derive(
          smoke,
          scan.units.map(_.summary).filter(u => activeKeys(u.summaryId))
        )
        limited = embedder.map((p, _) => CallLimitedPort(p, limit))
        results = limited.fold(Vector.empty[CaseResult])(p => runner.runCases(cases, p, retrier))
        self <- runner.selfChecks(memory).left.map(_.message)
        auc  <- runner.sameCommunity(memory).left.map(_.message)
        counts = active.map((k, us) =>
          val ix = VectorIndexSpecs.forKind(vset, k).indexName
          (ix, memory.keys(vset.vectorBucket, ix).size, us.size)
        )
        report = SmokeReport.json(
          smoke,
          spec.versionToken,
          results,
          self,
          auc,
          counts,
          limited.fold(0)(_.calls),
          embedder.isDefined
        )
        path <- write(store, report, deps.clock.nowMillis())
      yield
        val caseLines = results.map(r =>
          s"SMOKE-CASE ${r.c.name} rank=${r.rank.fold("none")(_.toString)} " +
            s"score=${r.score
                .fold("-")(s => String.format(java.util.Locale.ROOT, "%.4f", Double.box(s)))} " +
            s"passed=${r.passed} query=${ujson.write(ujson.Str(r.c.query))} expected=${r.c.expected.toVector.sorted.mkString(",")}" +
            r.error.fold("")(e => s" error=$e")
        )
        val kinds =
          report("kinds").arr.map(k => s"${k("case").str}=${k("passRate").num}").mkString(" ")
        val lat  = report("latency")
        val line =
          s"SMOKE spec=${smoke.specVersion} passed=${report("passed").bool} queries=${embedder.isDefined} " +
            s"$kinds self=${report("selfRetrieval")("passRate").num} " +
            s"mean_auc=${report("sameCommunity")("meanAuc").num} calls=${limited.fold(0)(_.calls)} " +
            s"latency_p50_ms=${lat("p50Ms").num} p95_ms=${lat("p95Ms").num} max_ms=${lat("maxMs").num} " +
            s"(${smoke.latencyLabel}) summary=$path"
        Result(caseLines :+ line, report, path, report("passed").bool)
    catch case NonFatal(e) => Left(s"unexpected ${e.getClass.getSimpleName}")

  private def write(store: Path, report: ujson.Obj, now: Long): Either[String, Path] =
    val dir  = store.resolve(IngestionMain.ReportDir)
    val path = dir.resolve(s"smoke-$now.json")
    try
      Files.createDirectories(dir)
      Files.write(path, ujson.write(report, indent = 2).getBytes(StandardCharsets.UTF_8))
      Right(path)
    catch case NonFatal(e) => Left(s"cannot write $path: ${e.getClass.getSimpleName}")
