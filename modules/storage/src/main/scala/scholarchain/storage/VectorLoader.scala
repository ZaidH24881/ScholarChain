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
   * Every valid vector was written, but `rejectCount` lines were rejected, within `maxRejects`
   * (vectors refused by a `ValidationException` included). `CURRENT` is not advanced, so the next
   * load retries them; written vectors stay valid.
   */
  case Partial(rejectCount: Int)
  case Failed(reason: String)

final case class IndexLoadResult(
    tableName: String,
    indexName: String,
    outcome: IndexOutcome,
    linesRead: Long,
    vectorsWritten: Long,
    vectorsUnchanged: Long,
    embeddings: Long,
    putCalls: Int,
    replacements: Vector[VectorReplacement],
    replacementLog: Option[String],
    rejects: Vector[VectorReject]
)

final case class VectorLoadResult(manifestId: String, indexes: Vector[IndexLoadResult]):
  /** No index failed; indexes may be [[IndexOutcome.Partial]] (rejects within the bound). */
  def succeeded: Boolean = indexes.forall(i => !i.outcome.isInstanceOf[IndexOutcome.Failed])

/**
 * Manifest-driven S3 Vectors loader (work order 05, prompt item 4).
 *
 * For a valid `S3_VECTORS` [[LoadManifest]], each entry loads the index of its summary kind:
 *
 *   1. '''Skip.''' `ArtifactRegistry` (`s3-vectors-index/<indexName>`) `CURRENT` with
 *      `sameLogicalContent` skips the entry; nothing is read, embedded, or written.
 *   2. '''Scan.''' Every `part-*.json` line is decoded strictly, validated, checked against the
 *      entry's kind and partition window, keyed by `summaryId` (at most 1,024 characters, S4), and
 *      its filterable metadata is sized against `maxFilterableMetadataBytes` (at most 2 KB, S1). A
 *      key on more than one line rejects '''every''' such line (never last-writer-wins). The line
 *      count must always equal the manifest's `rowCount` (rejected lines are still lines), so a
 *      missing or truncated part file fails the entry before any write. Without rejects, the
 *      `LogicalTableHash` must also equal the manifest's; with rejects the hash of the accepted
 *      rows cannot match, so it is not compared and the entry is never recorded (step 6).
 *   3. '''Compare per key.''' Valid lines are re-read in chunks of `getBatchSize` (at most 100, S1)
 *      and the stored metadata is fetched with `GetVectors`. Unchanged text, model, and metadata:
 *      skipped (no embedding, no write). Same text and model with other metadata: the stored vector
 *      data is reused (no embedding). New key: embedded. '''Same key, different text or model''':
 *      re-embedded and recorded as a [[VectorReplacement]], because `SemanticSummaryId` does not
 *      hash the text.
 *   4. '''Write.''' The semantic-context document is written once to ordinary S3 first, so a vector
 *      never points at a missing object. Vectors go out in `PutVectors` batches of at most
 *      `putBatchSize` (at most 500, S1) and `maxRequestBytes` (at most 20 MiB, S1), at least
 *      `minPutIntervalMillis` apart (S1 per-index rates). 429, 503, 408, and 500 are retried under
 *      the [[Retrier]]; a `ValidationException` (400) splits the batch in halves until the bad
 *      vectors are isolated and rejected alone.
 *   5. '''No silent drift.''' Whether `PutVectors` overwrites an existing key is unconfirmed (S7).
 *      So after every overwrite batch the loader reads the keys back: a key that still holds the
 *      old content hash fails the entry; it is never accepted as loaded.
 *   6. '''Record.''' Replacements are written once to the logs area (`vector-replacements/<kind>`);
 *      then, only when the entry has no rejects (from the scan, the embedding checks, or
 *      `ValidationException` isolation), `CURRENT` is compare-and-set and the outcome is `Loaded`.
 *      With rejects the outcome is [[IndexOutcome.Partial]] and nothing is recorded, so a reload
 *      attempts the index again and retries the rejected vectors. A failed entry also leaves
 *      `CURRENT` unchanged, so a rerun resumes: written keys compare as unchanged.
 *
 * Nothing is deleted: a key that disappears from a later export stays in the index (deleting vector
 * data is human-gated).
 */
final class VectorIndexLoader(
    reader: VectorReader,
    writer: VectorWriter,
    embedder: EmbeddingPort,
    contexts: SemanticContextStore,
    logs: WriteOnceObjects,
    registry: ArtifactRegistry,
    settings: S3VectorsSettings,
    retrier: Retrier,
    clock: Clock,
    sleeper: Sleeper
):
  private val PartFile = "^part-[^/]*\\.json$".r
  private var lastPut  = Option.empty[Long] // one loader instance is used by one thread

  private final class IndexFailure(val reason: String) extends Exception(reason, null, false, false)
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
      _ <- Either.cond(
        embedder.modelId == settings.embeddingModelId &&
          embedder.modelVersion == settings.embeddingModelVersion,
        (),
        StorageError.Invalid(
          s"the embedder is ${embedder.modelId}@${embedder.modelVersion}; configuration says " +
            s"${settings.embeddingModelId}@${settings.embeddingModelVersion}"
        )
      )
    yield VectorLoadResult(m.manifestId, m.entries.map(e => loadEntry(m, e, files)))

  /** One valid line, ready to compare and write. */
  private final case class Prepared(
      file: String,
      line: Long,
      summary: SemanticSummary,
      sidecar: SidecarRef,
      metadata: VectorMetadata
  ):
    def key: String = summary.summaryId

  /** A vector waiting for its `PutVectors` batch. */
  private final case class Pending(p: Prepared, put: PutVector, overwrite: Boolean):
    def bytes: Long =
      // key, 4 bytes per float32 value, the metadata JSON, and a small framing allowance
      p.key.length.toLong + 4L * put.data.size + MetaValue.json(put.metadata).length.toLong + 64L

  private def loadEntry(
      m: LoadManifest,
      e: LoadManifestEntry,
      files: ExportFiles
  ): IndexLoadResult =
    val vs           = e.s3Vectors.get // present in every entry of a valid S3_VECTORS manifest
    val spec         = VectorIndexSpecs.forKind(settings, vs.summaryKind)
    var linesRead    = 0L
    var written      = 0L
    var unchanged    = 0L
    var embeddings   = 0L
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
        embeddings,
        putCalls,
        replacements,
        replLog,
        rejects
      )
    val rejected = scala.collection.mutable.HashSet.empty[(String, Long)]
    def reject(f: String, n: Long, key: Option[String], r: VectorRejectReason, d: String): Unit =
      if rejected.add((f, n)) then
        rejects :+= VectorReject(e.tableName, f, n, key, r, d)
        if rejects.size > settings.maxRejects then
          fail(s"${rejects.size} rejects exceed s3-vectors.max-rejects ${settings.maxRejects}")
    try
      if vs.keyField != "summaryId" || vs.textField != "text" || vs.contentHashField != "contentHash"
      then
        fail(
          "only keyField summaryId, textField text, and contentHashField contentHash are supported"
        )
      if vs.metadataFields.toSet != VectorMetadata.ManifestFields.toSet then
        fail(
          s"metadataFields ${vs.metadataFields.mkString(",")} differ from the supported " +
            VectorMetadata.ManifestFields.mkString(",")
        )
      val previous = orFail(registry.current(spec.indexName))
      previous match
        case Some(p) if e.sameLogicalContent(p.entry) =>
          result(IndexOutcome.Skipped(p.loadManifestId))
        case _ =>
          val dataFiles =
            orFail(files.listFiles(e.path)).filter(f => PartFile.matches(ExportFiles.fileName(f)))
          if e.rowCount > 0 && dataFiles.isEmpty then
            fail(s"no part-*.json files under '${e.path}'")
          val windows = dataFiles.map(f => f -> ExportFiles.partitionWindow(m, e, f)).toMap

          def prepare(
              f: String,
              n: Long,
              line: String
          ): Either[(VectorRejectReason, Option[String], String), Prepared] =
            for
              s <- Json
                .decode[SemanticSummary](line)
                .left
                .map(msg => (VectorRejectReason.DecodeFailed, None, msg))
              k = Some(s.summaryId)
              _ <- summon[Validator[SemanticSummary]].errors(s, "") match
                case errs if errs.isEmpty => Right(())
                case errs                 =>
                  Left(
                    (
                      VectorRejectReason.InvalidRecord,
                      k,
                      errs.map(x => s"${x.path}: ${x.message}").mkString("; ")
                    )
                  )
              _ <- Either.cond(
                s.summaryKind == vs.summaryKind,
                (),
                (
                  VectorRejectReason.WrongKind,
                  k,
                  s"a ${s.summaryKind.wire} summary in the ${vs.summaryKind.wire} table"
                )
              )
              _ <- windows(f) match
                case Left(msg) => Left((VectorRejectReason.PartitionMismatch, k, msg))
                case Right(Some(w)) if !s.window.contains(w) =>
                  Left(
                    (
                      VectorRejectReason.PartitionMismatch,
                      k,
                      s"summary window ${s.window} differs from $w"
                    )
                  )
                case _ => Right(())
              _ <- Either.cond(
                s.summaryId.length <= ServiceLimits.VectorMaxKeyChars,
                (),
                (
                  VectorRejectReason.KeyTooLong,
                  k,
                  s"key exceeds ${ServiceLimits.VectorMaxKeyChars} characters (S4)"
                )
              )
              ref <- contexts.refFor(s).left.map(msg => (VectorRejectReason.InvalidRecord, k, msg))
              md = VectorMetadata.of(
                s,
                ref,
                settings.embeddingModelId,
                settings.embeddingModelVersion
              )
              size = VectorMetadata.filterableBytes(md)
              _ <- Either.cond(
                size <= settings.maxFilterableMetadataBytes,
                (),
                (
                  VectorRejectReason.MetadataTooLarge,
                  k,
                  s"filterable metadata of $size bytes exceeds s3-vectors.max-filterable-metadata-bytes " +
                    s"${settings.maxFilterableMetadataBytes} (S1)"
                )
              )
            yield Prepared(f, n, s, ref, md)

          // Pass 1: scan, reject, find duplicate keys, verify.
          val firstSeen = scala.collection.mutable.HashMap.empty[String, (String, Long)]
          val dupes   = scala.collection.mutable.LinkedHashMap.empty[String, Vector[(String, Long)]]
          var partial = LogicalTableHash.Partial.empty
          dataFiles.foreach { f =>
            orFail(files.readLines(f)).zipWithIndex.foreach { (line, i) =>
              val n = i.toLong + 1L
              linesRead += 1
              prepare(f, n, line) match
                case Left((r, k, d)) => reject(f, n, k, r, d)
                case Right(p)        =>
                  partial =
                    partial ++ LogicalTableHash.Partial.ofRow(LogicalRow.fromRecord(p.summary))
                  firstSeen.get(p.key) match
                    case None        => firstSeen(p.key) = (f, n)
                    case Some(first) =>
                      dupes(p.key) = dupes.getOrElse(p.key, Vector(first)) :+ ((f, n))
            }
          }
          dupes.foreach((k, at) =>
            at.foreach((f, n) =>
              reject(
                f,
                n,
                Some(k),
                VectorRejectReason.DuplicateKey,
                s"key $k is on ${at.size} lines"
              )
            )
          )
          if linesRead != e.rowCount then
            fail(s"read $linesRead lines; the manifest says rowCount ${e.rowCount}")
          if rejects.isEmpty && partial.result != e.logicalContentHash then
            fail(
              s"logical hash ${partial.result} of the lines differs from the manifest's ${e.logicalContentHash}"
            )
          firstSeen.clear()

          // Pass 2: compare, embed, write.
          var batch         = Vector.empty[Pending]
          def flush(): Unit =
            if batch.nonEmpty then
              val sent = batch
              batch = Vector.empty
              val ok = put(
                spec,
                sent,
                (p, msg) =>
                  reject(p.p.file, p.p.line, Some(p.p.key), VectorRejectReason.VectorRejected, msg)
              )
              putCalls += ok._2
              written += ok._1.size
              verifyOverwrites(spec, ok._1.filter(_.overwrite))
          def enqueue(x: Pending): Unit =
            if batch.nonEmpty &&
              (batch.size >= settings.putBatchSize || batch
                .map(_.bytes)
                .sum + x.bytes > settings.maxRequestBytes)
            then flush()
            batch :+= x

          dataFiles.foreach { f =>
            val valid = orFail(files.readLines(f)).zipWithIndex.iterator.flatMap { (line, i) =>
              val n = i.toLong + 1L
              if rejected.contains((f, n)) then None else prepare(f, n, line).toOption
            }
            valid.grouped(settings.getBatchSize).foreach { chunk =>
              val stored = orFail(
                retrier.run(
                  reader.getVectors(
                    settings.vectorBucket,
                    spec.indexName,
                    chunk.map(_.key).toVector,
                    false,
                    true
                  )
                )
              ).map(s => s.key -> s).toMap
              val reuse = scala.collection.mutable.ArrayBuffer.empty[Prepared]
              chunk.foreach { p =>
                val prev   = stored.get(p.key).flatMap(_.metadata).map(VectorMetadata.fromMap)
                val prevOk = prev.flatMap(_.toOption)
                prevOk match
                  case Some(old)
                      if old.contentHash == p.metadata.contentHash && old.embeddingModel == p.metadata.embeddingModel =>
                    val kept = p.metadata.copy(textRef = old.textRef, evidenceRef = old.evidenceRef)
                    if old.sidecarHash == kept.sidecarHash && old == kept then unchanged += 1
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
                    embedAndEnqueue(spec, p, stored.contains(p.key), enqueue, reject)
                      .foreach(_ => embeddings += 1)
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
                      embedAndEnqueue(spec, p, true, enqueue, reject).foreach(_ => embeddings += 1)
                }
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
              0L
            )
            orFail(registry.recordLoad(record, previous.map(_.revision)))
          val count = rejects.size
          result(if count == 0 then IndexOutcome.Loaded else IndexOutcome.Partial(count))
    catch case x: IndexFailure => result(IndexOutcome.Failed(x.reason))

  /** Write the document, embed, check, and enqueue; `Some(())` when an embedding call was made. */
  private def embedAndEnqueue(
      spec: VectorIndexSpec,
      p: Prepared,
      overwrite: Boolean,
      enqueue: Pending => Unit,
      reject: (String, Long, Option[String], VectorRejectReason, String) => Unit
  ): Option[Unit] =
    orFail(contexts.put(p.summary))
    val v = orFail(retrier.run(embedder.embed(p.summary.text)))
    VectorChecks.errors(v, spec.dimension, spec.distanceMetric) match
      case Some(msg) =>
        reject(p.file, p.line, Some(p.key), VectorRejectReason.EmbeddingInvalid, msg)
      case None =>
        enqueue(Pending(p, PutVector(p.key, v, VectorMetadata.toMap(p.metadata)), overwrite))
    Some(())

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
                md.sidecarHash == x.p.metadata.sidecarHash && md.embeddingModel == x.p.metadata.embeddingModel =>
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
 */
final class VectorSearch(reader: VectorReader, settings: S3VectorsSettings, retrier: Retrier):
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
      f <- filter.fold[Either[StorageError, Option[ujson.Value]]](Right(None))(x =>
        compiler.compile(x).map(c => Some(c.json)).left.map(StorageError.Invalid(_))
      )
      ms <- retrier.run(
        reader.queryVectors(settings.vectorBucket, spec.indexName, vector, topK, f, true)
      )
      out <- ms.take(topK).foldLeft[Either[StorageError, Vector[VectorHit]]](Right(Vector.empty)) {
        (acc, m) =>
          acc.flatMap(v =>
            m.metadata
              .toRight("no metadata returned")
              .flatMap(VectorMetadata.fromMap)
              .map(md => v :+ VectorHit(m.key, m.distance, md))
              .left
              .map(msg => StorageError.Invalid(s"vector ${m.key}: $msg"))
          )
      }
    yield out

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
