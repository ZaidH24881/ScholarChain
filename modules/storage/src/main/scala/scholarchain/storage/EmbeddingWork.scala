package scholarchain.storage

import java.nio.charset.StandardCharsets
import scholarchain.core.*

// ---------------------------------------------------------------------------------------------
// Manifest-driven embedding work queue (Phase 8, work order 03; no SQS). The planner turns an
// S3_VECTORS load manifest and its export files into an immutable, versioned work manifest; the
// runner executes it in bounded batches, checkpointing each batch in the RunLedger and storing
// every embedding in the cross-run [[EmbeddingCache]]; the loader then writes vectors from the
// cache. Facts V1 to V9 are rows of `docs/agent-runs/phase-08/embedding-provider-facts.md`.
// ---------------------------------------------------------------------------------------------

/** One vector unit of the work manifest. `cacheKey` is an [[EmbeddingCacheKey.id]]. */
final case class EmbeddingWorkItem(
    indexName: String,
    summaryKind: SummaryKind,
    vectorKey: String,
    contentHash: String,
    cacheKey: String,
    textRef: String,
    file: String,
    line: Long,
    estimatedTokens: Int
)

/** One provider request: the distinct cache keys it embeds, in plan order. */
final case class EmbeddingWorkBatch(
    batchNo: Int,
    batchId: String,
    cacheKeys: Vector[String],
    estimatedTokens: Long
)

/**
 * The embedding work manifest, format `embedding-work-manifest-v1`. A pure function of the load
 * manifest, the export lines, the model identity, the input type, the token estimator, and the
 * three batching bounds; it does not depend on the cache, so a resumed run plans the same bytes and
 * the same ID. The skip rule is applied when a batch runs (cached keys are not sent).
 *
 *   - `items`: one per valid unit, in entry order, then file and line order;
 *   - `rejects`: the scan rejects ([[VectorUnits.scan]]) and texts whose estimate exceeds
 *     `maxTokensPerText` (`TEXT_TOO_LONG`, V4; never truncated);
 *   - `batches`: the distinct cache keys of the items, in first-seen order, packed greedily: a
 *     batch closes before a text that would make it exceed `maxTextsPerBatch` texts (V2) or
 *     `maxTokensPerBatch` estimated tokens (V3).
 *
 * ID: `ewm-` + `StableHash.idHash("scholarchain/embedding-work-manifest/v1", <compact JSON without
 * the ID and the batch IDs>)`. Batch IDs: `<workManifestId>-b<5-digit batch number>`.
 */
final case class EmbeddingWorkManifest(
    workManifestId: String,
    loadManifestId: String,
    loadRunId: String,
    snapshot: String,
    model: EmbeddingModel,
    inputType: EmbeddingInputType,
    tokenEstimatorId: String,
    maxTextsPerBatch: Int,
    maxTokensPerBatch: Long,
    maxTokensPerText: Int,
    items: Vector[EmbeddingWorkItem],
    rejects: Vector[VectorReject],
    batches: Vector[EmbeddingWorkBatch]
):
  def uniqueTexts: Int = batches.map(_.cacheKeys.size).sum
  def duplicates: Int  = items.size - uniqueTexts

  /** The compact JSON body (the ID first). */
  def json: String = ujson.write(EmbeddingWorkManifest.toJson(this, withId = true))

object EmbeddingWorkManifest:
  val Format: String   = "embedding-work-manifest-v1"
  val Domain: String   = "scholarchain/embedding-work-manifest/v1"
  val IdPrefix: String = "ewm-"

  private def num(n: Long): ujson.Value = ujson.Num(n.toDouble)

  def rejectJson(r: VectorReject): ujson.Value =
    ujson.Obj(
      "tableName" -> r.tableName,
      "file"      -> r.file,
      "line"      -> num(r.line),
      "key"       -> r.key.fold[ujson.Value](ujson.Null)(ujson.Str(_)),
      "reason"    -> r.reason.wire,
      "detail"    -> r.detail
    )

  def toJson(m: EmbeddingWorkManifest, withId: Boolean): ujson.Value =
    val head =
      if withId then Vector("workManifestId" -> ujson.Str(m.workManifestId)) else Vector.empty
    ujson.Obj.from(
      head ++ Vector(
        "format"         -> ujson.Str(Format),
        "loadManifestId" -> ujson.Str(m.loadManifestId),
        "loadRunId"      -> ujson.Str(m.loadRunId),
        "snapshot"       -> ujson.Str(m.snapshot),
        "model"          -> ujson.Obj(
          "provider"        -> m.model.provider,
          "modelId"         -> m.model.modelId,
          "modelVersion"    -> m.model.modelVersion,
          "outputDimension" -> num(m.model.outputDimension.toLong)
        ),
        "inputType"         -> ujson.Str(m.inputType.wire),
        "tokenEstimatorId"  -> ujson.Str(m.tokenEstimatorId),
        "maxTextsPerBatch"  -> num(m.maxTextsPerBatch.toLong),
        "maxTokensPerBatch" -> num(m.maxTokensPerBatch),
        "maxTokensPerText"  -> num(m.maxTokensPerText.toLong),
        "counts"            -> ujson.Obj(
          "units"       -> num(m.items.size.toLong),
          "uniqueTexts" -> num(m.uniqueTexts.toLong),
          "duplicates"  -> num(m.duplicates.toLong),
          "rejects"     -> num(m.rejects.size.toLong),
          "batches"     -> num(m.batches.size.toLong)
        ),
        "items" -> ujson.Arr.from(
          m.items.map(i =>
            ujson.Obj(
              "indexName"       -> i.indexName,
              "summaryKind"     -> i.summaryKind.wire,
              "vectorKey"       -> i.vectorKey,
              "contentHash"     -> i.contentHash,
              "cacheKey"        -> i.cacheKey,
              "textRef"         -> i.textRef,
              "file"            -> i.file,
              "line"            -> num(i.line),
              "estimatedTokens" -> num(i.estimatedTokens.toLong)
            )
          )
        ),
        "rejects" -> ujson.Arr.from(m.rejects.map(rejectJson)),
        "batches" -> ujson.Arr.from(
          m.batches.map(b =>
            ujson.Obj.from(
              Vector("batchNo" -> num(b.batchNo.toLong)) ++
                // batch IDs embed the manifest ID, so they are not part of its preimage
                (if withId then Vector("batchId" -> ujson.Str(b.batchId)) else Vector.empty) ++
                Vector(
                  "estimatedTokens" -> num(b.estimatedTokens),
                  "cacheKeys"       -> ujson.Arr.from(b.cacheKeys.map(ujson.Str(_)))
                )
            )
          )
        )
      )
    )

  /** The ID of a manifest whose ID field is not yet set. */
  def deriveId(m: EmbeddingWorkManifest): String =
    IdPrefix + StableHash.idHash(Domain, ujson.write(toJson(m, withId = false)))

  def batchId(workManifestId: String, batchNo: Int): String = f"$workManifestId-b$batchNo%05d"

/** A plan: the manifest, plus the texts and keys the runner needs (never stored with it). */
final case class EmbeddingPlan(
    manifest: EmbeddingWorkManifest,
    keys: Map[String, EmbeddingCacheKey],
    texts: Map[String, String],
    tokens: Map[String, Int]
)

/**
 * Dry-run counts: `units` valid vector units; `rejects`; `duplicates` (units sharing a cache key
 * with an earlier unit: embedded once, reused); `uniqueTexts`; `skipped` (unique texts whose cache
 * key already has a vector: no call); `toEmbed` (unique texts without one); `batches` in the plan;
 * `calls` (batches holding at least one text to embed, so the provider requests of a run without
 * retries); `estimatedTokens` (of the texts to embed; rag-engineer turns it into cost, V8).
 */
final case class EmbeddingDryRun(
    workManifestId: String,
    units: Int,
    rejects: Vector[VectorReject],
    duplicates: Int,
    uniqueTexts: Int,
    skipped: Int,
    toEmbed: Int,
    batches: Int,
    calls: Int,
    estimatedTokens: Long
)

/**
 * Plans embedding work (no provider call, ever). `embedding.model` must equal the indexes' model
 * ([[S3VectorsSettings.embeddingModel]]).
 */
final class EmbeddingWorkPlanner(
    vectors: S3VectorsSettings,
    embedding: EmbeddingSettings,
    contexts: SemanticContextStore,
    estimator: TokenEstimator,
    cache: EmbeddingCache
):
  private def invalid(msg: String) = StorageError.Invalid(msg)

  def plan(m: LoadManifest, files: ExportFiles): Either[StorageError, EmbeddingPlan] =
    for
      lm <- Validation
        .validate(m)
        .left
        .map(errs => invalid(errs.map(e => s"${e.path}: ${e.message}").mkString("; ")))
      _ <- Either.cond(
        lm.target == LoadTarget.S3Vectors,
        (),
        invalid(s"a ${lm.target.wire} manifest is not an S3_VECTORS manifest")
      )
      kinds = lm.entries.flatMap(_.s3Vectors.map(_.summaryKind))
      _ <- Either.cond(
        kinds.distinct.size == kinds.size,
        (),
        invalid("two entries load the same summary kind (one index per kind)")
      )
      errs = GraphVectorSettings.s3VectorsErrors(vectors) ++ EmbeddingSettings.errors(embedding)
      _ <- Either.cond(errs.isEmpty, (), invalid(errs.mkString("; ")))
      _ <- Either.cond(
        embedding.model == vectors.embeddingModel,
        (),
        invalid(
          s"embedding model ${embedding.model.label} differs from the indexes' ${vectors.embeddingModel.label}"
        )
      )
      scans <- lm.entries.foldLeft[Either[StorageError, Vector[(String, String, VectorScan)]]](
        Right(Vector.empty)
      ) { (acc, e) =>
        acc.flatMap { v =>
          val spec = VectorIndexSpecs.forKind(vectors, e.s3Vectors.get.summaryKind)
          VectorUnits
            .scan(lm, e, files, vectors, contexts)
            .map(s => v :+ (spec.indexName, e.tableName, s))
            .left
            .map(msg => invalid(s"${e.tableName}: $msg"))
        }
      }
    yield build(lm, scans)

  private def build(m: LoadManifest, scans: Vector[(String, String, VectorScan)]): EmbeddingPlan =
    val inputType = EmbeddingInputType.Document
    val keys      = scala.collection.mutable.LinkedHashMap.empty[String, EmbeddingCacheKey]
    val texts     = scala.collection.mutable.HashMap.empty[String, String]
    val tokens    = scala.collection.mutable.HashMap.empty[String, Int]
    var items     = Vector.empty[EmbeddingWorkItem]
    var rejects   = Vector.empty[VectorReject]
    scans.foreach { (indexName, tableName, scan) =>
      rejects ++= scan.rejects
      scan.units.foreach { u =>
        val n = estimator.estimateTokens(u.summary.text)
        if n < 1 || n > embedding.maxTokensPerText then
          rejects :+= VectorReject(
            tableName,
            u.file,
            u.line,
            Some(u.key),
            VectorRejectReason.TextTooLong,
            s"estimated $n tokens; embedding.max-tokens-per-text is ${embedding.maxTokensPerText} " +
              "(V4); the text is never truncated"
          )
        else
          val k = EmbeddingCacheKey(u.summary.contentHash, embedding.model, inputType)
          if !keys.contains(k.id) then
            keys(k.id) = k
            texts(k.id) = u.summary.text
            tokens(k.id) = n
          items :+= EmbeddingWorkItem(
            indexName,
            u.summary.summaryKind,
            u.key,
            u.summary.contentHash,
            k.id,
            u.sidecar.uri,
            u.file,
            u.line,
            n
          )
      }
    }
    // Greedy packing in first-seen order.
    val packed = Vector.newBuilder[(Vector[String], Long)]
    var cur    = Vector.empty[String]
    var curTok = 0L
    keys.keysIterator.foreach { id =>
      val n = tokens(id).toLong
      if cur.nonEmpty &&
        (cur.size >= embedding.maxTextsPerBatch || curTok + n > embedding.maxTokensPerBatch)
      then
        packed += ((cur, curTok))
        cur = Vector.empty
        curTok = 0L
      cur :+= id
      curTok += n
    }
    if cur.nonEmpty then packed += ((cur, curTok))
    val draft = EmbeddingWorkManifest(
      "",
      m.manifestId,
      m.provenance.runId,
      m.provenance.snapshot,
      embedding.model,
      inputType,
      estimator.estimatorId,
      embedding.maxTextsPerBatch,
      embedding.maxTokensPerBatch,
      embedding.maxTokensPerText,
      items,
      rejects,
      packed.result().zipWithIndex.map { case ((ks, t), i) => EmbeddingWorkBatch(i + 1, "", ks, t) }
    )
    val id = EmbeddingWorkManifest.deriveId(draft)
    EmbeddingPlan(
      draft.copy(
        workManifestId = id,
        batches =
          draft.batches.map(b => b.copy(batchId = EmbeddingWorkManifest.batchId(id, b.batchNo)))
      ),
      keys.toMap,
      texts.toMap,
      tokens.toMap
    )

  /** The cache keys of `plan` that already have a vector (reads only). */
  def cached(plan: EmbeddingPlan): Either[StorageError, Set[String]] =
    plan.keys.toVector
      .sortBy(_._1)
      .foldLeft[Either[StorageError, Set[String]]](Right(Set.empty)) { case (acc, (id, k)) =>
        acc.flatMap(s => cache.get(k).map(v => if v.isDefined then s + id else s))
      }

  def counts(plan: EmbeddingPlan, cachedKeys: Set[String]): EmbeddingDryRun =
    val m       = plan.manifest
    val pending = plan.keys.keySet -- cachedKeys
    EmbeddingDryRun(
      m.workManifestId,
      m.items.size,
      m.rejects,
      m.duplicates,
      m.uniqueTexts,
      m.uniqueTexts - pending.size,
      pending.size,
      m.batches.size,
      m.batches.count(_.cacheKeys.exists(pending.contains)),
      pending.toVector.map(k => plan.tokens(k).toLong).sum
    )

  /** Plan, apply the skip rules, and count; never calls an embedding provider. */
  def dryRun(m: LoadManifest, files: ExportFiles): Either[StorageError, EmbeddingDryRun] =
    for
      p <- plan(m, files)
      c <- cached(p)
    yield counts(p, c)

// ---------------------------------------------------------------------------------------------
// Progress (the RunLedger checkpoint) and outcomes
// ---------------------------------------------------------------------------------------------

enum BatchStatus(val wire: String):
  case Pending extends BatchStatus("PENDING")
  case Done    extends BatchStatus("DONE")

  /** The last attempt failed; a resumed run retries the batch (unless the run itself failed). */
  case Failed extends BatchStatus("FAILED")

/**
 * One batch's checkpoint. Counts are set once, when the batch becomes `DONE`, so a resumed run
 * never counts a batch twice. `attempts` counts provider requests made for the batch over the whole
 * run (retries included); `invalid` lists the cache keys whose returned vector failed the checks,
 * with the reason (not cached; a later run retries them).
 */
final case class BatchProgress(
    batchId: String,
    status: BatchStatus,
    texts: Int,
    embedded: Int,
    cacheHits: Int,
    invalid: Vector[(String, String)],
    attempts: Int,
    estimatedTokens: Long,
    reportedTokens: Long,
    failure: Option[String]
)

/**
 * The embedding run's checkpoint document, format `embedding-run-progress-v1`, stored as the
 * RunLedger entry's `progressJson`: the work manifest, one [[BatchProgress]] per batch, the limits
 * reached (one line per stop), and the run totals `callsUsed` (provider requests, retries included)
 * and `tokensUsed` (estimated tokens of the embedded batches).
 */
final case class EmbeddingRunProgress(
    workManifestId: String,
    workManifestUri: String,
    batches: Vector[BatchProgress],
    limitsReached: Vector[String],
    callsUsed: Int,
    tokensUsed: Long
):
  def done: Int         = batches.count(_.status == BatchStatus.Done)
  def embedded: Int     = batches.map(_.embedded).sum
  def cacheHits: Int    = batches.map(_.cacheHits).sum
  def invalid: Int      = batches.map(_.invalid.size).sum
  def failedNow: Int    = batches.count(_.status == BatchStatus.Failed)
  def pending: Int      = batches.size - done
  def complete: Boolean = batches.forall(_.status == BatchStatus.Done)

  def json: String =
    def num(n: Long): ujson.Value = ujson.Num(n.toDouble)
    ujson.write(
      ujson.Obj(
        "format"          -> EmbeddingRunProgress.Format,
        "workManifestId"  -> workManifestId,
        "workManifestUri" -> workManifestUri,
        "callsUsed"       -> num(callsUsed.toLong),
        "tokensUsed"      -> num(tokensUsed),
        "limitsReached"   -> ujson.Arr.from(limitsReached.map(ujson.Str(_))),
        "batches"         -> ujson.Arr.from(
          batches.map(b =>
            ujson.Obj(
              "batchId"   -> b.batchId,
              "status"    -> b.status.wire,
              "texts"     -> num(b.texts.toLong),
              "embedded"  -> num(b.embedded.toLong),
              "cacheHits" -> num(b.cacheHits.toLong),
              "invalid"   -> ujson.Arr.from(
                b.invalid.map((k, r) => ujson.Obj("cacheKey" -> k, "reason" -> r))
              ),
              "attempts"        -> num(b.attempts.toLong),
              "estimatedTokens" -> num(b.estimatedTokens),
              "reportedTokens"  -> num(b.reportedTokens),
              "failure"         -> b.failure.fold[ujson.Value](ujson.Null)(ujson.Str(_))
            )
          )
        )
      )
    )

object EmbeddingRunProgress:
  val Format: String = "embedding-run-progress-v1"

  def initial(m: EmbeddingWorkManifest, uri: String): EmbeddingRunProgress =
    EmbeddingRunProgress(
      m.workManifestId,
      uri,
      m.batches.map(b =>
        BatchProgress(
          b.batchId,
          BatchStatus.Pending,
          b.cacheKeys.size,
          0,
          0,
          Vector.empty,
          0,
          0L,
          0L,
          None
        )
      ),
      Vector.empty,
      0,
      0L
    )

  def fromJson(s: String): Either[String, EmbeddingRunProgress] =
    scala.util
      .Try {
        val o = ujson.read(s).obj
        require(o("format").str == Format, s"unknown progress format ${o("format")}")
        EmbeddingRunProgress(
          o("workManifestId").str,
          o("workManifestUri").str,
          o("batches").arr.toVector.map { b =>
            BatchProgress(
              b("batchId").str,
              BatchStatus.values.find(_.wire == b("status").str).get,
              b("texts").num.toInt,
              b("embedded").num.toInt,
              b("cacheHits").num.toInt,
              b("invalid").arr.toVector.map(x => (x("cacheKey").str, x("reason").str)),
              b("attempts").num.toInt,
              b("estimatedTokens").num.toLong,
              b("reportedTokens").num.toLong,
              b("failure").strOpt
            )
          },
          o("limitsReached").arr.toVector.map(_.str),
          o("callsUsed").num.toInt,
          o("tokensUsed").num.toLong
        )
      }
      .toEither
      .left
      .map(e => s"malformed embedding run progress: ${e.getMessage}")

/** Why a run stopped before finishing (not terminal: the same run resumes). */
enum EmbeddingStop(val wire: String):
  /** `embedding.max-calls-per-run` reached. */
  case CallLimit extends EmbeddingStop("CALL_LIMIT")

  /** The next batch would exceed `embedding.token-budget-per-run`. */
  case TokenBudget extends EmbeddingStop("TOKEN_BUDGET")

  /** A batch kept failing with retryable errors (429, 5xx) until the retry policy gave up. */
  case RetriesExhausted extends EmbeddingStop("RETRIES_EXHAUSTED")

enum EmbeddingRunOutcome:
  /** Every batch is done; the RunLedger entry is `SUCCEEDED`. */
  case Completed

  /** Stopped cleanly; completed batches stay done, the rest pending; the entry stays `RUNNING`. */
  case Stopped(reason: EmbeddingStop, detail: String)

  /** A non-retryable failure; the RunLedger entry is `FAILED` (terminal). */
  case Failed(reason: String)

/** A caller's run request. The same request on the same inputs is the same run (resume). */
final case class EmbeddingRunRequest(codeVersion: String, configVersion: Int, nonce: String)

final case class EmbeddingRunReport(
    runId: String,
    workManifestId: String,
    workManifestUri: String,
    outcome: EmbeddingRunOutcome,
    plan: EmbeddingDryRun,
    progress: EmbeddingRunProgress,
    callsThisInvocation: Int,
    textsEmbeddedThisInvocation: Int
)

// ---------------------------------------------------------------------------------------------
// Runner
// ---------------------------------------------------------------------------------------------

/**
 * Executes an embedding work manifest with hard bounds.
 *
 *   - '''Run identity.''' The run manifest is `jobName = embedding-work`, the load manifest's
 *     `codeVersion` overridden by the request, inputs `[loadManifestId, workManifestId]`, the model
 *     identity as parameters, and the request's `nonce`; the run ID derives from it
 *     ([[RunId.derive]]). The same request on the same inputs is the same run: it resumes.
 *   - '''Start.''' The work manifest is written once (`<semantic-context>embedding-work/manifests/
 *     snapshot=<s>/run_id=<load run>/<id>.json`), then the RunLedger entry is put if absent
 *     (`STARTED`, then `RUNNING`). A `SUCCEEDED` or `FAILED` run returns its stored outcome without
 *     any call.
 *   - '''Skip.''' Each batch sends only its cache keys without a cached vector; a batch whose keys
 *     are all cached is `DONE` with no call (identical reruns make zero calls; across runs too).
 *   - '''Bounds.''' Before each provider request: the run's requests so far must be below
 *     `maxCallsPerRun` (retries count), and before each batch its estimated tokens must fit in what
 *     is left of `tokenBudgetPerRun`. Requests are at least `minCallIntervalMillis` apart.
 *     Retryable failures (429, 5xx, timeouts: V6) are retried under the [[Retrier]].
 *   - '''Checks.''' A wrong vector count fails the batch and the run (non-retryable). A vector with
 *     a wrong dimension, NaN or Infinity, or all zeros is not cached; it is listed in the batch's
 *     `invalid`, and the loader rejects its units (`NOT_EMBEDDED`).
 *   - '''Checkpoint.''' Valid vectors go to the cache first, then the batch's progress is written
 *     to the RunLedger (compare-and-set). A crash between the two only re-reads the cache on
 *     resume.
 *   - '''Stops.''' Call limit, token budget, or exhausted retries: the run stops cleanly, the stop
 *     is appended to `limitsReached`, the entry stays `RUNNING`, and the same request resumes. A
 *     non-retryable failure marks the batch `FAILED` with its reason and attempt count and moves
 *     the entry to `FAILED`.
 *
 * One runner instance is used by one thread (pacing state).
 */
final class EmbeddingWorkRunner(
    planner: EmbeddingWorkPlanner,
    embedder: EmbeddingPort,
    cache: EmbeddingCache,
    workManifests: WriteOnceObjects,
    ledger: RunLedger,
    settings: EmbeddingSettings,
    retrier: Retrier,
    clock: Clock,
    sleeper: Sleeper
):
  val JobName: String  = "embedding-work"
  val Product: String  = "embedding-work/manifests"
  private var lastCall = Option.empty[Long]

  private def now: String = java.time.Instant.ofEpochMilli(clock.nowMillis()).toString

  def runManifest(m: LoadManifest, w: EmbeddingWorkManifest, r: EmbeddingRunRequest): RunManifest =
    RunManifest(
      RecordKind.RunManifest.current,
      JobName,
      r.codeVersion,
      r.configVersion,
      Vector(m.manifestId, w.workManifestId),
      Map(
        "provider"        -> w.model.provider,
        "modelId"         -> w.model.modelId,
        "modelVersion"    -> w.model.modelVersion,
        "outputDimension" -> w.model.outputDimension.toString,
        "inputType"       -> w.inputType.wire
      ),
      r.nonce
    )

  private def storeManifest(w: EmbeddingWorkManifest): Either[StorageError, String] =
    val body = w.json.getBytes(StandardCharsets.UTF_8)
    val key  = ObjectKey(
      S3Area.SemanticContext,
      Product,
      w.snapshot,
      w.loadRunId,
      s"${w.workManifestId}.json"
    )
    workManifests
      .put(key, body, SourceRef(SourceType.ScholarChain, w.snapshot, w.loadManifestId, w.loadRunId))
      .map {
        case WriteOutcome.Created(b, k, _)   => s"s3://$b/$k"
        case WriteOutcome.Unchanged(b, k, _) => s"s3://$b/$k"
      }

  def run(
      m: LoadManifest,
      files: ExportFiles,
      request: EmbeddingRunRequest
  ): Either[StorageError, EmbeddingRunReport] =
    for
      _ <- Either.cond(
        embedder.model == settings.model,
        (),
        StorageError.Invalid(
          s"the embedder is ${embedder.model.label}; configuration says ${settings.model.label}"
        )
      )
      plan   <- planner.plan(m, files)
      cached <- planner.cached(plan)
      counts = planner.counts(plan, cached)
      uri     <- storeManifest(plan.manifest)
      started <- ledger.start(runManifest(m, plan.manifest, request), now)
      entry = started match
        case StartOutcome.Started(e)        => e
        case StartOutcome.AlreadyStarted(e) => e
      progress <- entry.progress match
        case None    => Right(EmbeddingRunProgress.initial(plan.manifest, uri))
        case Some(p) => EmbeddingRunProgress.fromJson(p).left.map(StorageError.Invalid(_))
      _ <- Either.cond(
        progress.workManifestId == plan.manifest.workManifestId &&
          progress.batches.map(_.batchId) == plan.manifest.batches.map(_.batchId),
        (),
        StorageError.Conflict(s"run ${entry.runId}", "stored progress is for another work manifest")
      )
      report <- entry.status match
        case RunStatus.Succeeded =>
          Right(report(entry.runId, uri, EmbeddingRunOutcome.Completed, counts, progress, 0, 0))
        case RunStatus.Failed =>
          val why = entry.statusDetail.getOrElse("failed")
          Right(report(entry.runId, uri, EmbeddingRunOutcome.Failed(why), counts, progress, 0, 0))
        case status =>
          for
            _ <-
              if status == RunStatus.Started then
                ledger.transition(entry.runId, RunStatus.Started, RunStatus.Running, now, None)
              else Right(())
            out <- execute(entry.runId, uri, plan, cached, counts, progress)
          yield out
    yield report

  private def report(
      runId: String,
      uri: String,
      o: EmbeddingRunOutcome,
      counts: EmbeddingDryRun,
      p: EmbeddingRunProgress,
      calls: Int,
      embedded: Int
  ) = EmbeddingRunReport(runId, counts.workManifestId, uri, o, counts, p, calls, embedded)

  private def pace(): Unit =
    lastCall.foreach { t =>
      val wait = t + settings.minCallIntervalMillis - clock.nowMillis()
      if wait > 0 then sleeper.sleep(wait)
    }
    lastCall = Some(clock.nowMillis())

  private def execute(
      runId: String,
      uri: String,
      plan: EmbeddingPlan,
      cachedAtStart: Set[String],
      counts: EmbeddingDryRun,
      start: EmbeddingRunProgress
  ): Either[StorageError, EmbeddingRunReport] =
    var progress  = start
    var callsNow  = 0
    var textsNow  = 0
    val dimension = settings.model.outputDimension

    def save(): Either[StorageError, Unit] =
      ledger.recordProgress(runId, progress.json, now).map(_ => ())
    def setBatch(i: Int, b: BatchProgress): Unit =
      progress = progress.copy(batches = progress.batches.updated(i, b))
    def done(o: EmbeddingRunOutcome) = report(runId, uri, o, counts, progress, callsNow, textsNow)
    def stop(why: EmbeddingStop, detail: String): Either[StorageError, EmbeddingRunReport] =
      progress = progress.copy(limitsReached = progress.limitsReached :+ s"${why.wire}: $detail")
      save().map(_ => done(EmbeddingRunOutcome.Stopped(why, detail)))
    def failRun(reason: String): Either[StorageError, EmbeddingRunReport] =
      for
        _ <- save()
        _ <- ledger.transition(runId, RunStatus.Running, RunStatus.Failed, now, Some(reason))
      yield done(EmbeddingRunOutcome.Failed(reason))

    @scala.annotation.tailrec
    def loop(i: Int): Either[StorageError, EmbeddingRunReport] =
      if i >= plan.manifest.batches.size then
        val detail =
          s"${progress.embedded} embedded, ${progress.cacheHits} cached, ${progress.invalid} invalid, " +
            s"${progress.callsUsed} calls"
        for
          _ <- save()
          _ <- ledger.transition(runId, RunStatus.Running, RunStatus.Succeeded, now, Some(detail))
        yield done(EmbeddingRunOutcome.Completed)
      else
        val batch = plan.manifest.batches(i)
        val bp    = progress.batches(i)
        if bp.status == BatchStatus.Done then loop(i + 1)
        else
          val uncached = batch.cacheKeys.filterNot(cachedAtStart.contains)
          if uncached.isEmpty then
            setBatch(
              i,
              bp.copy(status = BatchStatus.Done, cacheHits = batch.cacheKeys.size, failure = None)
            )
            save() match
              case Left(e)  => Left(e)
              case Right(_) => loop(i + 1)
          else
            val est = uncached.map(k => plan.tokens(k).toLong).sum
            if progress.callsUsed >= settings.maxCallsPerRun then
              stop(
                EmbeddingStop.CallLimit,
                s"${progress.callsUsed} provider calls reached embedding.max-calls-per-run " +
                  s"${settings.maxCallsPerRun} before ${batch.batchId}"
              )
            else if progress.tokensUsed + est > settings.tokenBudgetPerRun then
              stop(
                EmbeddingStop.TokenBudget,
                s"${batch.batchId} needs $est estimated tokens; ${progress.tokensUsed} of " +
                  s"embedding.token-budget-per-run ${settings.tokenBudgetPerRun} are used"
              )
            else
              var attempts = 0
              var limitHit = false
              val texts    = uncached.map(plan.texts)
              val result   = retrier.run {
                if progress.callsUsed + attempts >= settings.maxCallsPerRun then
                  limitHit = true
                  Left(StorageError.Invalid("embedding.max-calls-per-run reached"))
                else
                  pace()
                  attempts += 1
                  embedder.embedBatch(texts, EmbeddingInputType.Document)
              }
              callsNow += attempts
              progress = progress.copy(callsUsed = progress.callsUsed + attempts)
              val tried = bp.copy(attempts = bp.attempts + attempts)
              result match
                case Right(r) =>
                  EmbeddingChecks.resultErrors(r, uncached.size, dimension) match
                    case Left(msg) =>
                      setBatch(i, tried.copy(status = BatchStatus.Failed, failure = Some(msg)))
                      failRun(s"${batch.batchId}: $msg")
                    case Right(checks) =>
                      val stored = uncached
                        .zip(r.vectors)
                        .zip(checks)
                        .foldLeft[Either[StorageError, Vector[(String, String)]]](
                          Right(Vector.empty)
                        ) { case (acc, ((k, v), err)) =>
                          acc.flatMap(bad =>
                            err match
                              case Some(msg) => Right(bad :+ (k -> msg))
                              case None      => cache.put(plan.keys(k), v).map(_ => bad)
                          )
                        }
                      stored match
                        case Left(e)    => Left(e)
                        case Right(bad) =>
                          textsNow += uncached.size - bad.size
                          progress = progress.copy(tokensUsed = progress.tokensUsed + est)
                          setBatch(
                            i,
                            tried.copy(
                              status = BatchStatus.Done,
                              embedded = uncached.size - bad.size,
                              cacheHits = batch.cacheKeys.size - uncached.size,
                              invalid = bad,
                              estimatedTokens = est,
                              reportedTokens = r.reportedTokens.getOrElse(0L),
                              failure = None
                            )
                          )
                          save() match
                            case Left(e)  => Left(e)
                            case Right(_) => loop(i + 1)
                case Left(_) if limitHit =>
                  setBatch(i, tried)
                  stop(
                    EmbeddingStop.CallLimit,
                    s"${progress.callsUsed} provider calls reached embedding.max-calls-per-run " +
                      s"${settings.maxCallsPerRun} during ${batch.batchId}"
                  )
                case Left(e: StorageError.RetriesExhausted) =>
                  setBatch(i, tried.copy(status = BatchStatus.Failed, failure = Some(e.message)))
                  stop(EmbeddingStop.RetriesExhausted, s"${batch.batchId}: ${e.message}")
                case Left(e) =>
                  setBatch(i, tried.copy(status = BatchStatus.Failed, failure = Some(e.message)))
                  failRun(s"${batch.batchId}: ${e.message}")

    loop(0)

/**
 * The whole ingestion: the bounded embedding run, then, only when it completed, the vector load
 * from the cache. A stopped or failed run loads nothing.
 */
final class VectorIngestion(runner: EmbeddingWorkRunner, loader: VectorIndexLoader):
  def run(
      m: LoadManifest,
      files: ExportFiles,
      request: EmbeddingRunRequest
  ): Either[StorageError, (EmbeddingRunReport, Option[VectorLoadResult])] =
    runner.run(m, files, request).flatMap { r =>
      r.outcome match
        case EmbeddingRunOutcome.Completed => loader.load(m, files).map(l => (r, Some(l)))
        case _                             => Right((r, None))
    }
