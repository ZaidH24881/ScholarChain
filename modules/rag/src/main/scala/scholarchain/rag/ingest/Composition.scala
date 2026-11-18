package scholarchain.rag.ingest

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scala.util.control.NonFatal
import scholarchain.core.*
import scholarchain.rag.chunking.{ChunkSource, Chunker, TextLicense}
import scholarchain.rag.config.*
import scholarchain.rag.embedding.EmbeddingModelSpec
import scholarchain.rag.templates.TemplateRegistry
import scholarchain.storage.*

// ---------------------------------------------------------------------------------------------
// Composition of the storage factories for the local embedding run (Phase 8, work order 05). rag
// uses storage only through its ports (ObjectStore, KeyValueStore, VectorReader, VectorWriter,
// EmbeddingPort, TokenEstimator, EmbeddingCache) and the factories the work order 03 report names.
// ---------------------------------------------------------------------------------------------

/** Storage settings derived from the rag configuration and the embedding model spec. */
object LocalSettings:
  def s3(c: LocalStoreConfig): S3Settings =
    def loc(a: AreaConfig) = S3Location(a.bucket, a.prefix)
    S3Settings(
      loc(c.raw),
      loc(c.curated),
      loc(c.graph),
      loc(c.semanticContext),
      loc(c.reports),
      loc(c.logs),
      c.maxMetadataBytes,
      c.listPageSize
    )

  /**
   * The vector settings. The index dimension is the spec's output dimension, and the indexes' model
   * is the spec's model (version token included), so one index never holds two models.
   */
  def vectors(
      c: VectorConfig,
      spec: EmbeddingModelSpec
  ): Either[Vector[String], S3VectorsSettings] =
    val s = S3VectorsSettings(
      vectorBucket = c.vectorBucket,
      indexes = c.indexes,
      dimension = spec.outputDimension,
      distanceMetric = c.distanceMetric,
      putBatchSize = c.putBatchSize,
      maxRequestBytes = c.maxRequestBytes,
      getBatchSize = c.getBatchSize,
      minPutIntervalMillis = c.minPutIntervalMillis,
      maxFilterableMetadataBytes = c.maxFilterableMetadataBytes,
      maxInValues = c.maxInValues,
      maxFilterConstraints = c.maxFilterConstraints,
      maxTopK = c.maxTopK,
      maxRejects = c.maxRejects,
      embeddingModelId = spec.modelId,
      embeddingModelVersion = spec.versionToken,
      embeddingProvider = spec.provider,
      maxMetadataListValues = c.maxMetadataListValues
    )
    val errs = GraphVectorSettings.s3VectorsErrors(s) ++ EmbeddingModelSpec.errors(spec)
    if errs.isEmpty then Right(s) else Left(errs)

  /** Provider request bounds: texts and tokens per call, tokens per text. */
  final case class ProviderBounds(
      maxTextsPerCall: Int,
      maxTokensPerCall: Long,
      maxTokensPerText: Int
  )

  def bounds(c: RagConfig): ProviderBounds =
    if c.embedding.provider == RagConfig.BedrockTitan then
      ProviderBounds(c.titan.maxTextsPerCall, c.titan.maxTokensPerCall, c.titan.maxTokensPerText)
    else
      ProviderBounds(c.voyage.maxTextsPerCall, c.voyage.maxTokensPerCall, c.voyage.maxTokensPerText)

  /**
   * The embedding settings, with the run's call limit and token budget (command-line overrides of
   * `embedding.max-calls-per-run` and `embedding.token-budget-per-run`). The batch bounds must fit
   * the selected provider's request bounds.
   */
  def embedding(
      v: S3VectorsSettings,
      c: RagConfig,
      maxCalls: Int,
      tokenBudget: Long
  ): Either[Vector[String], EmbeddingSettings] =
    val e            = c.embedding
    val b            = bounds(c)
    val providerErrs = Vector(
      Option.when(e.maxTextsPerBatch > b.maxTextsPerCall)(
        s"embedding.max-texts-per-batch ${e.maxTextsPerBatch} exceeds the ${e.provider} limit ${b.maxTextsPerCall}"
      ),
      Option.when(e.maxTokensPerBatch > b.maxTokensPerCall)(
        s"embedding.max-tokens-per-batch ${e.maxTokensPerBatch} exceeds the ${e.provider} limit ${b.maxTokensPerCall}"
      ),
      Option.when(e.maxTokensPerText > b.maxTokensPerText)(
        s"embedding.max-tokens-per-text ${e.maxTokensPerText} exceeds the ${e.provider} limit ${b.maxTokensPerText}"
      )
    ).flatten
    EmbeddingSettings
      .from(
        v,
        EmbeddingExtraKeys(
          e.maxTextsPerBatch,
          e.maxTokensPerBatch,
          e.maxTokensPerText,
          maxCalls,
          tokenBudget,
          e.minCallIntervalMillis
        )
      ) match
      case Right(s) if providerErrs.isEmpty => Right(s)
      case Right(_)                         => Left(providerErrs)
      case Left(errs)                       => Left(errs ++ providerErrs)

  def retrier(
      c: LocalStoreConfig,
      clock: Clock,
      sleeper: Sleeper
  ): Either[Vector[String], Retrier] =
    RetrySettings.errors(c.retry, "local-store.retry") match
      case errs if errs.isEmpty =>
        Right(Retrier(c.retry, clock, sleeper, java.util.Random(c.jitterSeed)))
      case errs => Left(errs)

/**
 * The storage components over one set of ports (the local stand-in, or fakes in tests), built only
 * through the storage factories.
 */
final class StorageWiring(
    objects: ObjectStore,
    keyValues: KeyValueStore,
    val vectorStore: VectorReader & VectorWriter,
    s3: S3Settings,
    names: TableNames,
    val retrier: Retrier,
    clock: Clock,
    sleeper: Sleeper
):
  val once: WriteOnceObjects           = WriteOnceObjects(objects, s3, retrier)
  val contexts: SemanticContextStore   = SemanticContextStore(once, s3)
  val cache: ObjectStoreEmbeddingCache =
    ObjectStoreEmbeddingCache(objects, s3.location(S3Area.SemanticContext), retrier)
  val registry: ArtifactRegistry =
    ArtifactRegistry(keyValues, names, retrier, ArtifactRegistry.VectorIndexNamespace)
  val pointers: ActiveRunPointers = ActiveRunPointers(keyValues, names, retrier, clock)
  val ledger: RunLedger           = RunLedger(keyValues, names, retrier)

  def planner(v: S3VectorsSettings, e: EmbeddingSettings, estimator: TokenEstimator) =
    EmbeddingWorkPlanner(v, e, contexts, estimator, cache)

  def ingestion(
      v: S3VectorsSettings,
      e: EmbeddingSettings,
      estimator: TokenEstimator,
      embedder: EmbeddingPort
  ): VectorIngestion =
    val runner = EmbeddingWorkRunner(
      planner(v, e, estimator),
      embedder,
      cache,
      once,
      ledger,
      e,
      retrier,
      clock,
      sleeper
    )
    val loader = VectorIndexLoader(
      vectorStore,
      vectorStore,
      cache,
      contexts,
      once,
      registry,
      pointers,
      v,
      retrier,
      clock,
      sleeper
    )
    VectorIngestion(runner, loader)

  def search(v: S3VectorsSettings): VectorSearch = VectorSearch(vectorStore, v, pointers, retrier)

/** One decoded unit of the `S3_VECTORS` manifest. */
final case class CorpusUnit(file: String, line: Long, summary: SemanticSummary)

/**
 * The rag-side scan of the units before any embedding: decode, registry check, chunk count, longest
 * metadata list, longest text, largest token estimate. It reads the same files as the storage
 * planner, so a reject here refuses the run before the planner sees it.
 */
final case class CorpusScan(
    units: Vector[CorpusUnit],
    decodeFailures: Vector[String],
    registryRejects: Vector[String],
    chunkRefusals: Vector[String],
    maxChunksPerUnit: Int,
    longestMetadataList: Int,
    longestTextCodePoints: Int,
    largestTokenEstimate: Int
):
  def unitsPerKind: Map[SummaryKind, Int] =
    units.groupBy(_.summary.summaryKind).view.mapValues(_.size).toMap
  def clean: Boolean = decodeFailures.isEmpty && registryRejects.isEmpty && chunkRefusals.isEmpty

object Corpus:
  private val PartFile = "^part-[^/]*\\.json$".r

  /** The `S3_VECTORS` manifest of a Spark run root (`<root>/export/manifests/s3-vectors.json`). */
  def readManifest(runRoot: Path): Either[String, LoadManifest] =
    val p = runRoot.resolve("export").resolve("manifests").resolve("s3-vectors.json")
    try
      Json
        .decode[LoadManifest](new String(Files.readAllBytes(p), StandardCharsets.UTF_8))
        .left
        .map(m => s"$p does not decode: $m")
    catch case NonFatal(e) => Left(s"cannot read $p: ${e.getClass.getSimpleName}")

  /**
   * Every unit of every entry, decoded and checked. Spark summaries are derived texts of at most
   * 4,096 code points, so they pass the chunking license gate as derived ScholarChain text.
   */
  def scan(
      m: LoadManifest,
      files: ExportFiles,
      registry: TemplateRegistry,
      chunker: Chunker,
      estimator: TokenEstimator,
      model: EmbeddingModel
  ): Either[String, CorpusScan] =
    val entries = m.entries.filter(_.s3Vectors.isDefined)
    entries
      .foldLeft[Either[String, Vector[(String, Long, String)]]](Right(Vector.empty)) { (acc, e) =>
        acc.flatMap { got =>
          files.listFiles(e.path).left.map(_.message).flatMap { listed =>
            listed
              .filter(f => PartFile.matches(ExportFiles.fileName(f)))
              .foldLeft[Either[String, Vector[(String, Long, String)]]](Right(got)) { (a, f) =>
                a.flatMap(v =>
                  files
                    .readLines(f)
                    .left
                    .map(_.message)
                    .map(ls => v ++ ls.zipWithIndex.map((l, i) => (f, i.toLong + 1L, l)))
                )
              }
          }
        }
      }
      .map { lines =>
        val decoded = lines.map((f, n, l) =>
          Json.decode[SemanticSummary](l).left.map(msg => s"$f:$n: $msg").map(CorpusUnit(f, n, _))
        )
        val units   = decoded.collect { case Right(u) => u }
        val rejects = units.flatMap(u =>
          registry.check(u.summary).left.toOption.map(msg => s"${u.file}:${u.line}: $msg")
        )
        val chunks = units.map(u =>
          u -> chunker.chunk(
            ChunkSource(
              u.summary.summaryId,
              u.summary.text,
              TextLicense.Permitted(SourceType.ScholarChain.wire, Corpus.DerivedTextLicense)
            )
          )
        )
        val lists = units.map(u =>
          VectorMetadata.longestList(
            VectorMetadata.of(
              u.summary,
              SidecarRef("", ""),
              model,
              EmbeddingInputType.Document,
              m.provenance.runId
            )
          )
        )
        CorpusScan(
          units,
          decoded.collect { case Left(msg) => msg },
          rejects,
          chunks.collect { case (u, Left(r)) => s"${u.summary.summaryId}: ${r.wire}" },
          chunks.collect { case (_, Right(cs)) => cs.size }.maxOption.getOrElse(0),
          lists.maxOption.getOrElse(0),
          units
            .map(u => u.summary.text.codePointCount(0, u.summary.text.length))
            .maxOption
            .getOrElse(0),
          units.map(u => estimator.estimateTokens(u.summary.text)).maxOption.getOrElse(0)
        )
      }

  /** The license label of ScholarChain's own derived summary text (no third-party long text). */
  val DerivedTextLicense: String = "scholarchain-derived-summary"

/** A worst-case cost at the configured price (V8), with and without the free allowance. */
final case class CostEstimate(
    tokens: Long,
    usdWithoutAllowance: BigDecimal,
    usdWithAllowance: BigDecimal
)

object CostEstimate:
  private val Million = BigDecimal(1000000)

  def of(tokens: Long, c: CostConfig): CostEstimate =
    val t = math.max(0L, tokens)
    CostEstimate(
      t,
      BigDecimal(t) * c.usdPerMillionTokens / Million,
      BigDecimal(math.max(0L, t - c.freeAllowanceTokens)) * c.usdPerMillionTokens / Million
    )
