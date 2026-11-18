package scholarchain.storage

import java.nio.charset.StandardCharsets
import scholarchain.core.*

/** Why a summary line was not written as a vector. */
enum VectorRejectReason(val wire: String):
  case DecodeFailed      extends VectorRejectReason("DECODE_FAILED")
  case InvalidRecord     extends VectorRejectReason("INVALID_RECORD")
  case WrongKind         extends VectorRejectReason("WRONG_KIND")
  case KeyTooLong        extends VectorRejectReason("KEY_TOO_LONG")
  case DuplicateKey      extends VectorRejectReason("DUPLICATE_KEY")
  case PartitionMismatch extends VectorRejectReason("PARTITION_MISMATCH")
  case MetadataTooLarge  extends VectorRejectReason("METADATA_TOO_LARGE")
  case EmbeddingInvalid  extends VectorRejectReason("EMBEDDING_INVALID")

  /** `PutVectors` refused this vector with a `ValidationException` (S3), after isolation. */
  case VectorRejected extends VectorRejectReason("VECTOR_REJECTED")

  /** The text's token estimate exceeds `embedding.max-tokens-per-text` (V4); never truncated. */
  case TextTooLong extends VectorRejectReason("TEXT_TOO_LONG")

  /** The embedding cache holds no vector for the unit (the embedding work did not embed it). */
  case NotEmbedded extends VectorRejectReason("NOT_EMBEDDED")

/** One rejected line, with its key when known and its source line reference. */
final case class VectorReject(
    tableName: String,
    file: String,
    line: Long,
    key: Option[String],
    reason: VectorRejectReason,
    detail: String
)

/** A key whose text (or embedding model) changed: re-embedded and replaced, recorded explicitly. */
final case class VectorReplacement(
    key: String,
    previousContentHash: Option[String],
    newContentHash: String,
    previousEmbeddingModel: Option[String],
    newEmbeddingModel: String,
    file: String,
    line: Long
)

enum IndexOutcome:
  case Skipped(previousManifestId: String)
  case Loaded

  /**
   * `rejectCount` lines were rejected, within `maxRejects`. Rejects found by the scan (step 2) stop
   * the load before any write; rejects found while writing (a missing or invalid embedding, a
   * vector refused by a `ValidationException`) leave the vectors written so far, and skip the
   * re-stamp step. `CURRENT` and the pointer are not advanced, so the next load retries.
   */
  case Partial(rejectCount: Int)
  case Failed(reason: String)

/**
 * @param vectorsFromCache
 *   vectors written with data read from the embedding cache (new keys, and keys whose text or model
 *   changed); the loader itself never calls an embedding provider
 */
final case class IndexLoadResult(
    tableName: String,
    indexName: String,
    outcome: IndexOutcome,
    linesRead: Long,
    vectorsWritten: Long,
    vectorsUnchanged: Long,
    vectorsFromCache: Long,
    putCalls: Int,
    replacements: Vector[VectorReplacement],
    replacementLog: Option[String],
    rejects: Vector[VectorReject],
    vectorsRestamped: Long = 0L,
    pointer: PointerOutcome = PointerOutcome.NotMoved("not attempted")
)

final case class VectorLoadResult(manifestId: String, indexes: Vector[IndexLoadResult]):
  /** No index failed; indexes may be [[IndexOutcome.Partial]] (rejects within the bound). */
  def succeeded: Boolean = indexes.forall(i => !i.outcome.isInstanceOf[IndexOutcome.Failed])

/**
 * Manifest-driven S3 Vectors loader (work order 05, prompt item 4; Phase 8 work order 03).
 *
 * The loader never calls an embedding provider: vector data comes from the [[EmbeddingCache]],
 * filled beforehand by the bounded [[EmbeddingWorkRunner]] (the manifest-driven work queue). For a
 * valid `S3_VECTORS` [[LoadManifest]] of run `R`, each entry loads the index of its summary kind,
 * and every vector it writes carries the filterable run stamp `runId = R`:
 *
 *   1. '''Skip.''' `ArtifactRegistry` (`s3-vectors-index/<indexName>`) `CURRENT` recording run `R`
 *      with `sameLogicalContent` '''and''' the configured embedding model
 *      ([[TableLoadRecord.embeddingModel]], `provider/modelId@modelVersion/dimension`) skips the
 *      entry; nothing is read or written. A model change for the same run is loaded: every stored
 *      vector of the old model is replaced from the cache (step 3) and read back (step 5). Same
 *      content from another run is re-stamped (step 3a).
 *   2. '''Scan.''' [[VectorUnits.scan]] (shared with the planner). '''Any scan reject stops the
 *      entry before any write''' ([[IndexOutcome.Partial]]): a run with rejects can never become
 *      active, and writing its vectors would overwrite vectors of the active run.
 *   3. '''Compare per key.''' Units are compared in chunks of `getBatchSize` (at most 100, S1)
 *      against the stored metadata (`GetVectors`). Unchanged text, model, metadata, and run:
 *      skipped (no write). Same text and model with other metadata: the stored vector data is
 *      reused. New key, or '''same key with different text or model''': the vector comes from the
 *      embedding cache (cache key of the unit's content hash and the configured model), and a
 *      replaced key is recorded as a [[VectorReplacement]], because `SemanticSummaryId` does not
 *      hash the text. A unit without a cache entry is rejected
 *      ([[VectorRejectReason.NotEmbedded]]). 3a. '''Re-stamp.''' Same text, model, and metadata but
 *      another run stamp: remembered, and only after every other write of the entry succeeded with
 *      no reject, re-put with the stored vector data and `runId = R` (keeping the stored text
 *      reference).
 *   4. '''Write.''' The semantic-context document is written once to ordinary S3 first, so a vector
 *      never points at a missing object. Vectors go out in `PutVectors` batches of at most
 *      `putBatchSize` (at most 500, S1) and an estimated JSON request of at most `maxRequestBytes`
 *      (at most 20 MiB, S1; [[PutVectorsRequestSize]]), at least `minPutIntervalMillis` apart (S1
 *      per-index rates). 429, 503, 408, and 500 are retried under the [[Retrier]]; a
 *      `ValidationException` (400) splits the batch in halves until the bad vectors are isolated
 *      and rejected alone.
 *   5. '''No silent drift.''' Whether `PutVectors` overwrites an existing key is unconfirmed (S7).
 *      So after every overwrite batch the loader reads the keys back: a key that still holds the
 *      old content hash fails the entry; it is never accepted as loaded.
 *   6. '''Record.''' Replacements are written once to the logs area (`vector-replacements/<kind>`);
 *      then, only when the entry has no rejects, `CURRENT` is compare-and-set and the outcome is
 *      `Loaded`. With rejects the outcome is [[IndexOutcome.Partial]] and nothing is recorded, so a
 *      reload attempts the index again. A failed entry also leaves `CURRENT` unchanged, so a rerun
 *      resumes: written keys compare as unchanged.
 *   7. '''Pointer.''' A `Loaded` or `Skipped` entry advances the index's active-run pointer
 *      (`s3-vectors/<indexName>`, [[ActiveRunPointers.advance]]); a partial or failed one leaves
 *      it.
 *
 * Nothing is deleted: a key that disappears from a later export stays in the index (deleting vector
 * data is human-gated). It keeps the run stamp of the last run that loaded it, so [[VectorSearch]],
 * which filters on the active run, never returns it.
 */
final class VectorIndexLoader(
    reader: VectorReader,
    writer: VectorWriter,
    cache: EmbeddingCache,
    contexts: SemanticContextStore,
    logs: WriteOnceObjects,
    registry: ArtifactRegistry,
    pointers: ActiveRunPointers,
    settings: S3VectorsSettings,
    retrier: Retrier,
    clock: Clock,
    sleeper: Sleeper
):
  private var lastPut = Option.empty[Long] // one loader instance is used by one thread

  private final class IndexFailure(val reason: String) extends Exception(reason, null, false, false)

  // Local control flow only: an entry that ends before any write with this outcome.
  private final class Early(val outcome: IndexOutcome) extends Exception(null, null, false, false)
  private def fail(reason: String): Nothing            = throw IndexFailure(reason)
  private def orFail[A](e: Either[StorageError, A]): A = e.fold(err => fail(err.message), identity)

  def load(manifest: LoadManifest, files: ExportFiles): Either[StorageError, VectorLoadResult] =
    for
      m <- Validation
        .validate(manifest)
        .left
        .map(errs => StorageError.Invalid(errs.map(e => s"${e.path}: ${e.message}").mkString("; ")))
      _ <- Either.cond(
        m.target == LoadTarget.S3Vectors,
        (),
        StorageError.Invalid(s"a ${m.target.wire} manifest is not an S3_VECTORS manifest")
      )
      kinds = m.entries.flatMap(_.s3Vectors.map(_.summaryKind))
      _ <- Either.cond(
        kinds.distinct.size == kinds.size,
        (),
        StorageError.Invalid("two entries load the same summary kind (one index per kind)")
      )
      _ <- GraphVectorSettings.s3VectorsErrors(settings) match
        case errs if errs.isEmpty => Right(())
        case errs                 => Left(StorageError.Invalid(errs.mkString("; ")))
    yield VectorLoadResult(
      m.manifestId,
      m.entries.map { e =>
        val r = loadEntry(m, e, files)
        r.outcome match
          case IndexOutcome.Loaded | _: IndexOutcome.Skipped =>
            val candidate = RunCandidate(
              m.provenance.runId,
              m.manifestId,
              Vector(LoadCompletion.of(registry.namespace, r.indexName, e))
            )
            r.copy(pointer =
              pointers
                .advance(RunTarget.vectorIndex(r.indexName), candidate)
                .fold(err => PointerOutcome.NotMoved(err.message), identity)
            )
          case other =>
            r.copy(pointer = PointerOutcome.NotMoved(s"index not loaded cleanly: $other"))
      }
    )

  /** A vector waiting for its `PutVectors` batch. */
  private final case class Pending(p: VectorUnit, put: PutVector, overwrite: Boolean):
    val bytes: Long = PutVectorsRequestSize.vector(put)

  private def loadEntry(
      m: LoadManifest,
      e: LoadManifestEntry,
      files: ExportFiles
  ): IndexLoadResult =
    val vs           = e.s3Vectors.get // present in every entry of a valid S3_VECTORS manifest
    val spec         = VectorIndexSpecs.forKind(settings, vs.summaryKind)
    val envelope     = PutVectorsRequestSize.envelope(settings.vectorBucket, spec.indexName)
    var linesRead    = 0L
    var written      = 0L
    var unchanged    = 0L
    var restamped    = 0L
    var fromCache    = 0L
    var putCalls     = 0
    var replacements = Vector.empty[VectorReplacement]
    var replLog      = Option.empty[String]
    var rejects      = Vector.empty[VectorReject]
    def result(o: IndexOutcome) =
      IndexLoadResult(
        e.tableName,
        spec.indexName,
        o,
        linesRead,
        written,
        unchanged,
        fromCache,
        putCalls,
        replacements,
        replLog,
        rejects,
        restamped
      )
    def reject(p: VectorUnit, r: VectorRejectReason, d: String): Unit =
      rejects :+= VectorReject(e.tableName, p.file, p.line, Some(p.key), r, d)
      if rejects.size > settings.maxRejects then
        fail(s"${rejects.size} rejects exceed s3-vectors.max-rejects ${settings.maxRejects}")
    // The model identity recorded in CURRENT (work order 07): a model change for the same run and
    // content is never skipped, so every vector is replaced by the new model's.
    val model = settings.embeddingModel.label
    try
      val previous = orFail(registry.current(spec.indexName))
      previous match
        case Some(p)
            if p.runId == m.provenance.runId && e.sameLogicalContent(p.entry) &&
              p.embeddingModel.contains(model) =>
          result(IndexOutcome.Skipped(p.loadManifestId))
        case _ =>
          // Pass 1: the shared scan. A run with scan rejects can never become active.
          val scan = VectorUnits.scan(m, e, files, settings, contexts).fold(fail, identity)
          linesRead = scan.linesRead
          rejects = scan.rejects
          if rejects.nonEmpty then throw Early(IndexOutcome.Partial(rejects.size))

          // Pass 2: compare, take vectors from the cache, write; remember re-stamps.
          val toRestamp     = scala.collection.mutable.HashSet.empty[String]
          var batch         = Vector.empty[Pending]
          var batchBytes    = 0L
          def flush(): Unit =
            if batch.nonEmpty then
              val sent = batch
              batch = Vector.empty
              batchBytes = 0L
              val ok =
                put(spec, sent, (p, msg) => reject(p.p, VectorRejectReason.VectorRejected, msg))
              putCalls += ok._2
              written += ok._1.size
              verifyOverwrites(spec, ok._1.filter(_.overwrite))
          def enqueue(x: Pending): Unit =
            if batch.nonEmpty &&
              (batch.size >= settings.putBatchSize ||
                envelope + batchBytes + x.bytes > settings.maxRequestBytes)
            then flush()
            batch :+= x
            batchBytes += x.bytes

          scan.units.grouped(settings.getBatchSize).foreach { chunk =>
            val stored = orFail(
              retrier.run(
                reader.getVectors(
                  settings.vectorBucket,
                  spec.indexName,
                  chunk.map(_.key),
                  false,
                  true
                )
              )
            ).map(s => s.key -> s).toMap
            val reuse = scala.collection.mutable.ArrayBuffer.empty[VectorUnit]
            chunk.foreach { p =>
              val prev   = stored.get(p.key).flatMap(_.metadata).map(VectorMetadata.fromMap)
              val prevOk = prev.flatMap(_.toOption)
              prevOk match
                case Some(old)
                    if old.contentHash == p.metadata.contentHash && old.embeddingModel == p.metadata.embeddingModel =>
                  val kept = p.metadata.copy(textRef = old.textRef, evidenceRef = old.evidenceRef)
                  if old.sidecarHash == kept.sidecarHash && old == kept then unchanged += 1
                  else if old == kept.copy(runId = old.runId) then toRestamp += p.key
                  else reuse += p
                case _ =>
                  if stored.contains(p.key) then
                    replacements :+= VectorReplacement(
                      p.key,
                      prevOk.map(_.contentHash),
                      p.metadata.contentHash,
                      prevOk.map(_.embeddingModel),
                      p.metadata.embeddingModel,
                      p.file,
                      p.line
                    )
                  if fromCacheAndEnqueue(spec, p, stored.contains(p.key), enqueue, reject) then
                    fromCache += 1
            }
            if reuse.nonEmpty then
              val data = orFail(
                retrier.run(
                  reader.getVectors(
                    settings.vectorBucket,
                    spec.indexName,
                    reuse.map(_.key).toVector,
                    true,
                    false
                  )
                )
              ).flatMap(s => s.data.map(s.key -> _)).toMap
              reuse.foreach { p =>
                data.get(p.key) match
                  case Some(d) =>
                    orFail(contexts.put(p.summary))
                    enqueue(
                      Pending(
                        p,
                        PutVector(p.key, d, VectorMetadata.toMap(p.metadata)),
                        overwrite = true
                      )
                    )
                  case None =>
                    if fromCacheAndEnqueue(spec, p, true, enqueue, reject) then fromCache += 1
              }
          }
          flush()

          // Pass 3: re-stamp unchanged vectors of another run, only after a clean pass 2. The
          // stored data is re-put with the new run stamp; nothing is embedded.
          if rejects.isEmpty && toRestamp.nonEmpty then
            scan.units
              .filter(u => toRestamp.contains(u.key))
              .grouped(settings.getBatchSize)
              .foreach { chunk =>
                val stored = orFail(
                  retrier.run(
                    reader.getVectors(
                      settings.vectorBucket,
                      spec.indexName,
                      chunk.map(_.key),
                      true,
                      true
                    )
                  )
                ).map(s => s.key -> s).toMap
                chunk.foreach { p =>
                  val old = stored
                    .get(p.key)
                    .flatMap(s => s.data.zip(s.metadata.map(VectorMetadata.fromMap)))
                  old match
                    case Some((d, Right(md)))
                        if md.contentHash == p.metadata.contentHash &&
                          md.embeddingModel == p.metadata.embeddingModel =>
                      val kept =
                        p.metadata.copy(textRef = md.textRef, evidenceRef = md.evidenceRef)
                      enqueue(
                        Pending(
                          p.copy(metadata = kept),
                          PutVector(p.key, d, VectorMetadata.toMap(kept)),
                          overwrite = true
                        )
                      )
                      restamped += 1
                    case _ =>
                      fail(s"vector ${p.key} changed during the load; refusing to re-stamp it")
                }
              }
            flush()

          if replacements.nonEmpty then
            replLog = Some(orFail(recordReplacements(m, spec, replacements)))
          // A load with rejects (scan, embedding, or PutVectors validation) is never recorded as
          // CURRENT, so it can never make a later load skip the index.
          if rejects.isEmpty then
            val record = TableLoadRecord(
              spec.indexName,
              e,
              m.manifestId,
              m.provenance.runId,
              written,
              unchanged,
              0L,
              java.time.Instant.ofEpochMilli(clock.nowMillis()).toString,
              0L,
              Some(model)
            )
            orFail(registry.recordLoad(record, previous.map(_.revision)))
          val count = rejects.size
          result(if count == 0 then IndexOutcome.Loaded else IndexOutcome.Partial(count))
    catch
      case x: IndexFailure => result(IndexOutcome.Failed(x.reason))
      case x: Early        => result(x.outcome)

  /**
   * Write the document, read the vector from the embedding cache, check it, and enqueue; `true`
   * when a cached vector was enqueued. A missing or invalid cache entry rejects the unit.
   */
  private def fromCacheAndEnqueue(
      spec: VectorIndexSpec,
      p: VectorUnit,
      overwrite: Boolean,
      enqueue: Pending => Unit,
      reject: (VectorUnit, VectorRejectReason, String) => Unit
  ): Boolean =
    cache.get(p.metadata.cacheKey) match
      case Left(err) =>
        reject(p, VectorRejectReason.EmbeddingInvalid, err.message)
        false
      case Right(None) =>
        reject(
          p,
          VectorRejectReason.NotEmbedded,
          s"no ${p.metadata.embeddingModel} embedding of ${p.metadata.contentHash} in the cache; " +
            "run the embedding work first"
        )
        false
      case Right(Some(v)) =>
        VectorChecks.errors(v, spec.dimension, spec.distanceMetric) match
          case Some(msg) =>
            reject(p, VectorRejectReason.EmbeddingInvalid, msg)
            false
          case None =>
            orFail(contexts.put(p.summary))
            enqueue(Pending(p, PutVector(p.key, v, VectorMetadata.toMap(p.metadata)), overwrite))
            true

  /**
   * Paced, retried `PutVectors`; a `ValidationException` is isolated by halving. Returns the
   * written vectors and the calls made.
   */
  private def put(
      spec: VectorIndexSpec,
      vs: Vector[Pending],
      rejectOne: (Pending, String) => Unit
  ): (Vector[Pending], Int) =
    var calls        = 0
    def pace(): Unit =
      val now = clock.nowMillis()
      lastPut.foreach { t =>
        val wait = t + settings.minPutIntervalMillis - now
        if wait > 0 then sleeper.sleep(wait)
      }
      lastPut = Some(clock.nowMillis())
    def go(xs: Vector[Pending]): Vector[Pending] =
      pace()
      calls += 1
      retrier.run(writer.putVectors(settings.vectorBucket, spec.indexName, xs.map(_.put))) match
        case Right(())                                                         => xs
        case Left(StorageError.ValidationFailed(Service.S3Vectors, _, detail)) =>
          if xs.size == 1 then
            rejectOne(xs.head, s"PutVectors ValidationException: $detail")
            Vector.empty
          else
            val (a, b) = xs.splitAt(xs.size / 2)
            go(a) ++ go(b)
        case Left(err) => fail(err.message)
    val out = go(vs)
    (out, calls)

  /**
   * Read overwritten keys back; a key still holding other content fails the entry (S7 unconfirmed).
   */
  private def verifyOverwrites(spec: VectorIndexSpec, vs: Vector[Pending]): Unit =
    vs.grouped(settings.getBatchSize).foreach { chunk =>
      val got = orFail(
        retrier.run(
          reader.getVectors(settings.vectorBucket, spec.indexName, chunk.map(_.p.key), false, true)
        )
      ).map(s => s.key -> s.metadata.map(VectorMetadata.fromMap)).toMap
      chunk.foreach { x =>
        got.get(x.p.key).flatten match
          case Some(Right(md))
              if md.contentHash == x.p.metadata.contentHash &&
                md.sidecarHash == x.p.metadata.sidecarHash &&
                md.embeddingModel == x.p.metadata.embeddingModel && md.runId == x.p.metadata.runId =>
            ()
          case other =>
            fail(
              s"PutVectors did not replace key ${x.p.key} (stored ${other.map(_.map(_.contentHash))}); " +
                "refusing silent text drift (S7: overwrite behaviour unconfirmed)"
            )
      }
    }

  /** Write the replacement record once to the logs area; returns its `s3://` URI. */
  private def recordReplacements(
      m: LoadManifest,
      spec: VectorIndexSpec,
      rs: Vector[VectorReplacement]
  ): Either[StorageError, String] =
    val body = ujson
      .write(
        ujson.Obj(
          "format"       -> "vector-replacement-v1",
          "manifestId"   -> m.manifestId,
          "indexName"    -> spec.indexName,
          "summaryKind"  -> spec.summaryKind.wire,
          "replacements" -> ujson.Arr.from(
            rs.map(r =>
              ujson.Obj(
                "key"                 -> r.key,
                "previousContentHash" -> r.previousContentHash
                  .fold[ujson.Value](ujson.Null)(ujson.Str(_)),
                "newContentHash"         -> r.newContentHash,
                "previousEmbeddingModel" -> r.previousEmbeddingModel
                  .fold[ujson.Value](ujson.Null)(ujson.Str(_)),
                "newEmbeddingModel" -> r.newEmbeddingModel,
                "file"              -> r.file,
                "line"              -> r.line.toDouble
              )
            )
          )
        )
      )
      .getBytes(StandardCharsets.UTF_8)
    val hash = StableHash.contentHash(body)
    for
      name <- ObjectKey.contentFileName(hash, "json").left.map(StorageError.Invalid(_))
      key = ObjectKey(
        S3Area.Logs,
        s"vector-replacements/${contexts.kindSegment(spec.summaryKind)}",
        m.provenance.snapshot,
        m.provenance.runId,
        name
      )
      out <- logs.put(
        key,
        body,
        SourceRef(SourceType.ScholarChain, m.provenance.snapshot, m.manifestId, m.provenance.runId)
      )
    yield out match
      case WriteOutcome.Created(b, k, _)   => s"s3://$b/$k"
      case WriteOutcome.Unchanged(b, k, _) => s"s3://$b/$k"

/** One search result: its key, distance, decoded metadata (with the text reference). */
final case class VectorHit(key: String, distance: Option[Double], metadata: VectorMetadata)

/**
 * Runtime vector search (read port only). `topK` is bounded by `retrieval.vector-limit` (at most
 * 100, the S1 results-per-page limit); the filter is compiled and bounded by
 * [[VectorFilterCompiler]]; metadata is always returned and decoded strictly, so results carry
 * their `textRef`. Fetching text is a separate bounded call ([[SemanticContextStore.read]]). With a
 * filter or metadata, the runtime role needs `s3vectors:GetVectors` as well as `QueryVectors` (S7).
 * The query vector comes from [[EmbeddingPort.embedQuery]] of the model the index was loaded with
 * (`VectorFilter.EmbeddingModelIs` can require it).
 *
 * '''Run scope.''' Every search resolves the index's active-run pointer (`s3-vectors/<indexName>`,
 * one `GetItem`); with no pointer it fails closed with `StorageError.NoActiveRun` and sends no
 * query. The run clause `runId = <active run>` is merged into the caller's filter as a top-level
 * conjunct ([[VectorFilterCompiler.scoped]]), so a caller cannot widen or remove it. As a second
 * check, a hit whose stored `runId` is another run fails the search (it would mean the service
 * ignored the filter); it is never returned.
 *
 * '''Model check''' (work order 07). A hit whose stored embedding provider, model ID, version, or
 * dimension differs from the configured [[S3VectorsSettings.embeddingModel]] fails the search with
 * `StorageError.EmbeddingModelMismatch`: its similarity to the query vector is meaningless.
 */
final class VectorSearch(
    reader: VectorReader,
    settings: S3VectorsSettings,
    pointers: ActiveRunPointers,
    retrier: Retrier
):
  val compiler = VectorFilterCompiler(settings.maxInValues, settings.maxFilterConstraints)

  def search(
      kind: SummaryKind,
      vector: Vector[Float],
      topK: Int,
      filter: Option[VectorFilter]
  ): Either[StorageError, Vector[VectorHit]] =
    val spec = VectorIndexSpecs.forKind(settings, kind)
    for
      _ <- Either.cond(
        topK >= 1 && topK <= settings.maxTopK,
        (),
        StorageError.Invalid(s"topK must be in [1, ${settings.maxTopK}], was $topK")
      )
      _ <- VectorChecks
        .errors(vector, spec.dimension, spec.distanceMetric)
        .map(StorageError.Invalid(_))
        .toLeft(())
      caller <- filter.fold[Either[StorageError, Option[CompiledFilter]]](Right(None))(x =>
        compiler.compile(x).map(Some(_)).left.map(StorageError.Invalid(_))
      )
      target = RunTarget.vectorIndex(spec.indexName)
      scope <- pointers.scope(target)
      run   <- scope.runFor(target)
      f     <- compiler.scoped(run, caller).left.map(StorageError.Invalid(_))
      ms    <- retrier.run(
        reader.queryVectors(settings.vectorBucket, spec.indexName, vector, topK, Some(f.json), true)
      )
      out <- ms.take(topK).foldLeft[Either[StorageError, Vector[VectorHit]]](Right(Vector.empty)) {
        (acc, m) =>
          acc.flatMap(v =>
            m.metadata
              .toRight("no metadata returned")
              .flatMap(VectorMetadata.fromMap)
              .filterOrElse(
                _.runId == run,
                s"belongs to another run than the active run $run; the run filter was not applied"
              )
              .left
              .map(msg => StorageError.Invalid(s"vector ${m.key}: $msg"))
              .flatMap(md => sameModel(m.key, md).map(_ => v :+ VectorHit(m.key, m.distance, md)))
          )
      }
    yield out

  /**
   * Second line of defence (work order 07): a hit embedded by another provider, model ID, version,
   * or dimension than [[S3VectorsSettings.embeddingModel]], the model the query vector comes from,
   * fails the search; it is never returned.
   */
  private def sameModel(key: String, md: VectorMetadata): Either[StorageError, Unit] =
    val expected = settings.embeddingModel
    val found    = EmbeddingModel(
      md.embeddingProvider,
      md.embeddingModelId,
      md.embeddingModelVersion,
      md.embeddingDimension
    )
    Either.cond(
      found == expected,
      (),
      StorageError.EmbeddingModelMismatch(s"vector $key", expected.label, found.label)
    )

/**
 * Read-only check that the live indexes match their specifications (`GetIndex`), for deploy checks
 * and `AwsLive`.
 */
final class VectorIndexVerifier(
    reader: VectorReader,
    settings: S3VectorsSettings,
    retrier: Retrier
):
  def verify(): Either[StorageError, Vector[String]] =
    VectorIndexSpecs
      .all(settings)
      .foldLeft[Either[StorageError, Vector[String]]](Right(Vector.empty)) { (acc, s) =>
        acc.flatMap(v =>
          retrier
            .run(reader.getIndex(settings.vectorBucket, s.indexName))
            .map(live => v ++ VectorIndexSpecs.verify(s, live))
        )
      }
