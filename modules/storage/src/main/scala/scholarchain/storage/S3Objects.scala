package scholarchain.storage

import java.nio.charset.StandardCharsets
import scholarchain.core.{
  Json,
  RunId,
  RunManifest,
  RunManifestHash,
  SourceType,
  StableHash,
  Validation
}

/**
 * Source reference of one stored object: the provenance fields that tie it to its origin.
 * `snapshot` and `runId` must equal the object key's.
 */
final case class SourceRef(
    sourceDataset: SourceType,
    snapshot: String,
    sourceRecordId: String,
    runId: String
)

/**
 * A versioned object key.
 *
 * '''Grammar''' (the full key is the area prefix followed by this):
 * {{{
 *   <product>/snapshot=<snapshot>/run_id=<runId>/<fileName>
 *   product  = segment ( "/" segment )*        segment = [a-z0-9][a-z0-9-]*
 *   snapshot = [A-Za-z0-9][A-Za-z0-9._-]*      (a dataset snapshot or graph snapshot)
 *   runId    = run-<32 lower-case hex>         (core RunId)
 *   fileName = [A-Za-z0-9][A-Za-z0-9._-]*      (not "." or "..")
 * }}}
 * A content-derived file name is `sha256-<64 hex>.<ext>` ([[ObjectKey.contentFileName]]); a
 * run-derived name is fixed per product (for example `run-manifest.json`). `run_id=` follows the
 * core convention for run IDs in partition paths. Example:
 * `curated/run-manifests/snapshot=2026-11-01/run_id=run-0123.../run-manifest.json`.
 */
final case class ObjectKey(
    area: S3Area,
    product: String,
    snapshot: String,
    runId: String,
    fileName: String
):
  def relative: String = s"$product/snapshot=$snapshot/run_id=$runId/$fileName"

object ObjectKey:
  private val Product  = "^[a-z0-9][a-z0-9-]*(/[a-z0-9][a-z0-9-]*)*$".r
  private val Snapshot = "^[A-Za-z0-9][A-Za-z0-9._-]*$".r
  private val FileName = "^[A-Za-z0-9][A-Za-z0-9._-]*$".r
  private val Ext      = "^[a-z0-9]+$".r
  private val Relative =
    "^([a-z0-9][a-z0-9-]*(?:/[a-z0-9][a-z0-9-]*)*)/snapshot=([^/]+)/run_id=([^/]+)/([^/]+)$".r

  def errors(k: ObjectKey): Vector[String] =
    Vector(
      Option.when(k.product == null || !Product.matches(k.product))(
        s"product must be lower-case '/'-separated segments, was '${k.product}'"
      ),
      Option.when(k.snapshot == null || !Snapshot.matches(k.snapshot))(
        s"snapshot must match [A-Za-z0-9][A-Za-z0-9._-]*, was '${k.snapshot}'"
      ),
      Option.when(k.runId == null || RunId.validate(k.runId).isLeft)(
        s"runId must be a core run ID, was '${k.runId}'"
      ),
      Option.when(
        k.fileName == null || !FileName.matches(k.fileName) || k.fileName == "." ||
          k.fileName == ".."
      )(s"fileName must match [A-Za-z0-9][A-Za-z0-9._-]*, was '${k.fileName}'")
    ).flatten

  /** `sha256-<64 hex>.<ext>` for a content hash `sha256:<64 hex>`. */
  def contentFileName(contentHash: String, ext: String): Either[String, String] =
    if !StableHash.isContentHash(contentHash) then Left(s"not a content hash: '$contentHash'")
    else if !Ext.matches(ext) then Left(s"extension must be lower-case [a-z0-9]+, was '$ext'")
    else Right(s"sha256-${contentHash.stripPrefix(StableHash.ContentHashPrefix)}.$ext")

  /** The bucket and full key of `k`. */
  def resolve(settings: S3Settings, k: ObjectKey): Either[String, (String, String)] =
    val errs = errors(k)
    if errs.nonEmpty then Left(errs.mkString("; "))
    else
      val loc = settings.location(k.area)
      Right((loc.bucket, loc.prefix + k.relative))

  /** Parse a full key of `area` back into an [[ObjectKey]]. */
  def parse(settings: S3Settings, area: S3Area, fullKey: String): Either[String, ObjectKey] =
    val prefix = settings.location(area).prefix
    if fullKey == null || !fullKey.startsWith(prefix) then
      Left(s"key '$fullKey' is not under the ${area.wire} prefix '$prefix'")
    else
      fullKey.drop(prefix.length) match
        case Relative(p, s, r, f) =>
          val k    = ObjectKey(area, p, s, r, f)
          val errs = errors(k)
          if errs.isEmpty then Right(k) else Left(errs.mkString("; "))
        case other => Left(s"key '$other' does not follow the object key grammar")

/**
 * Object metadata format `object-metadata-v1`. The content hash and source reference are carried as
 * user-defined object metadata, not as a sidecar: they are written atomically with the body by the
 * same conditional `PutObject`, so an object can never exist without them and no second write-once
 * key can race. Values are US-ASCII: free-text fields (`snapshot`, `source-record-id`) are
 * percent-encoded UTF-8 (RFC 3986 unreserved characters kept). The total size is bounded by
 * configuration ([[S3Settings.maxMetadataBytes]]) and an object that would exceed it is refused,
 * never truncated.
 */
object ObjectMetadata:
  val Version: String     = "object-metadata-v1"
  val VersionKey: String  = "sc-metadata-version"
  val HashKey: String     = "sc-content-sha256"
  val DatasetKey: String  = "sc-source-dataset"
  val SnapshotKey: String = "sc-snapshot"
  val RecordIdKey: String = "sc-source-record-id"
  val RunIdKey: String    = "sc-run-id"
  val Keys: Set[String]   = Set(VersionKey, HashKey, DatasetKey, SnapshotKey, RecordIdKey, RunIdKey)
  private val Unreserved  = (('A' to 'Z') ++ ('a' to 'z') ++ ('0' to '9') ++ "-._~").toSet

  def percentEncode(s: String): String =
    val sb = new StringBuilder
    s.getBytes(StandardCharsets.UTF_8).foreach { b =>
      val c = (b & 0xff).toChar
      if b >= 0 && Unreserved.contains(c) then sb.append(c) else sb.append(f"%%${b & 0xff}%02X")
    }
    sb.toString

  def percentDecode(s: String): Either[String, String] =
    val out = new java.io.ByteArrayOutputStream()
    var i   = 0
    var err = Option.empty[String]
    while err.isEmpty && i < s.length do
      val c = s.charAt(i)
      if c == '%' then
        if i + 3 <= s.length then
          val hex = s.substring(i + 1, i + 3)
          if hex.forall(h => "0123456789ABCDEF".contains(h)) then
            out.write(Integer.parseInt(hex, 16))
            i += 3
          else err = Some(s"malformed percent escape '%$hex'")
        else err = Some("truncated percent escape")
      else if Unreserved.contains(c) then
        out.write(c.toInt)
        i += 1
      else err = Some(s"character '$c' must be percent-encoded")
    err.toLeft {
      val bytes   = out.toByteArray
      val decoder = StandardCharsets.UTF_8.newDecoder()
      scala.util
        .Try(decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString)
        .toEither
        .left
        .map(_ => "percent escapes are not UTF-8")
    }.flatten

  def encode(contentHash: String, ref: SourceRef): Map[String, String] =
    Map(
      VersionKey  -> Version,
      HashKey     -> contentHash,
      DatasetKey  -> ref.sourceDataset.wire,
      SnapshotKey -> percentEncode(ref.snapshot),
      RecordIdKey -> percentEncode(ref.sourceRecordId),
      RunIdKey    -> ref.runId
    )

  def sizeOf(m: Map[String, String]): Int =
    m.map((k, v) =>
      k.getBytes(StandardCharsets.UTF_8).length + v.getBytes(StandardCharsets.UTF_8).length
    ).sum

  /** Strict decoding: every key present, no unknown `sc-` key, well-formed values. */
  def decode(m: Map[String, String]): Either[String, (String, SourceRef)] =
    val lower   = m.map((k, v) => k.toLowerCase(java.util.Locale.ROOT) -> v)
    val unknown = lower.keySet.filter(_.startsWith("sc-")) -- Keys
    def need(k: String): Either[String, String] = lower.get(k).toRight(s"metadata '$k' is missing")
    for
      _ <- Either.cond(
        unknown.isEmpty,
        (),
        s"unknown metadata ${unknown.toSeq.sorted.mkString(", ")}"
      )
      version <- need(VersionKey)
      _       <- Either.cond(version == Version, (), s"unsupported metadata version '$version'")
      hash    <- need(HashKey)
      _       <- Either.cond(StableHash.isContentHash(hash), (), s"malformed content hash '$hash'")
      ds      <- need(DatasetKey).flatMap(SourceType.fromWire)
      snap    <- need(SnapshotKey).flatMap(percentDecode)
      _       <- Either.cond(snap.trim.nonEmpty, (), "metadata snapshot is blank")
      rec     <- need(RecordIdKey).flatMap(percentDecode)
      _       <- Either.cond(rec.trim.nonEmpty, (), "metadata source record ID is blank")
      run     <- need(RunIdKey).flatMap(RunId.validate)
    yield (hash, SourceRef(ds, snap, rec, run))

/** Outcome of a write-once put. */
enum WriteOutcome:
  case Created(bucket: String, key: String, contentHash: String)

  /** The same body and source reference were already stored: an idempotent replay. */
  case Unchanged(bucket: String, key: String, contentHash: String)

/** An object read back with its verified hash and source reference. */
final case class VerifiedObject(bytes: Array[Byte], contentHash: String, source: SourceRef)

/**
 * Write-once objects (prompt item 1; Phase 6 carry-over r2).
 *
 * `put` writes with `If-None-Match: *` (G1). On `412` it reads the current object: the same body
 * (SHA-256) and the same source reference are an idempotent success ([[WriteOutcome.Unchanged]]);
 * anything else is a `StorageError.Conflict`, and the stored object is never overwritten. A `409`
 * (concurrent delete, G1) is retried under the policy. If the object vanished between the 412 and
 * the read, the put is retried as one more attempt.
 *
 * Guarantees: through this class, a key never changes content once written; of concurrent writers
 * of one key, the first to finish wins (G1) and every other writer gets `Unchanged` or `Conflict`.
 * Not guaranteed: writers that do not send `If-None-Match` (IAM must deny them `s3:PutObject` on
 * these prefixes, or they must use this class); on a versioned bucket a delete marker counts as
 * absent (G1), so after a deletion a different body can be written under the same key; lifecycle
 * expiry is outside this class. Multipart uploads are not used.
 */
final class WriteOnceObjects(store: ObjectStore, settings: S3Settings, retrier: Retrier):

  def put(key: ObjectKey, bytes: Array[Byte], ref: SourceRef): Either[StorageError, WriteOutcome] =
    val hash = StableHash.contentHash(bytes)
    for
      loc <- ObjectKey.resolve(settings, key).left.map(StorageError.Invalid(_))
      _   <- refErrors(key, ref).left.map(StorageError.Invalid(_))
      md = ObjectMetadata.encode(hash, ref)
      _ <- Either.cond(
        ObjectMetadata.sizeOf(md) <= settings.maxMetadataBytes,
        (),
        StorageError.Invalid(
          s"metadata of ${ObjectMetadata.sizeOf(md)} bytes exceeds storage.s3.max-metadata-bytes " +
            s"${settings.maxMetadataBytes}"
        )
      )
      out <- retrier.loop[Unit, WriteOutcome](()) { _ =>
        store.putIfAbsent(loc._1, loc._2, bytes, md) match
          case Right(()) => Right(Step.Done(WriteOutcome.Created(loc._1, loc._2, hash)))
          case Left(StorageError.PreconditionFailed(b, k)) =>
            store.get(b, k).flatMap {
              case None =>
                Right(
                  Step.Continue(
                    (),
                    StorageError.TransientConflict(Service.S3, "object deleted after 412")
                  )
                )
              case Some(existing) => compare(b, k, hash, ref, existing).map(Step.Done(_))
            }
          case Left(other) => Left(other)
      }
    yield out

  private def compare(
      bucket: String,
      key: String,
      hash: String,
      ref: SourceRef,
      existing: StoredObject
  ): Either[StorageError, WriteOutcome] =
    val bodyHash = StableHash.contentHash(existing.bytes)
    ObjectMetadata.decode(existing.metadata) match
      case Left(msg) =>
        Left(
          StorageError.Conflict(
            s"s3://$bucket/$key",
            s"existing object has unusable metadata: $msg"
          )
        )
      case Right((mdHash, mdRef)) =>
        if bodyHash == hash && mdHash == hash && mdRef == ref then
          Right(WriteOutcome.Unchanged(bucket, key, hash))
        else
          Left(
            StorageError.Conflict(
              s"s3://$bucket/$key",
              s"stored body $bodyHash (metadata $mdHash, source $mdRef) differs from new body " +
                s"$hash (source $ref); the stored object is kept"
            )
          )

  private def refErrors(key: ObjectKey, ref: SourceRef): Either[String, Unit] =
    if ref.snapshot == null || ref.snapshot.trim.isEmpty then Left("source snapshot is blank")
    else if ref.sourceRecordId == null || ref.sourceRecordId.trim.isEmpty then
      Left("source record ID is blank")
    else if RunId.validate(ref.runId).isLeft then Left(s"source runId '${ref.runId}' is malformed")
    else if ref.runId != key.runId then Left("source runId must equal the key's run ID")
    else if ref.snapshot != key.snapshot then Left("source snapshot must equal the key's snapshot")
    else Right(())

  /** Read and verify: the body hash must equal the metadata hash. */
  def read(key: ObjectKey): Either[StorageError, Option[VerifiedObject]] =
    for
      loc <- ObjectKey.resolve(settings, key).left.map(StorageError.Invalid(_))
      got <- retrier.run(store.get(loc._1, loc._2))
      out <- got match
        case None    => Right(None)
        case Some(o) =>
          ObjectMetadata.decode(o.metadata) match
            case Left(msg)       => Left(StorageError.Invalid(s"s3://${loc._1}/${loc._2}: $msg"))
            case Right((h, ref)) =>
              val actual = StableHash.contentHash(o.bytes)
              if actual != h then
                Left(
                  StorageError.Invalid(
                    s"s3://${loc._1}/${loc._2}: body $actual does not match metadata $h"
                  )
                )
              else Right(Some(VerifiedObject(o.bytes, h, ref)))
    yield out

/**
 * Run manifests as write-once objects: product `run-manifests`, file `run-manifest.json`, body the
 * compact core JSON (`Json.encode`), so the object's SHA-256 equals `RunManifestHash.compute`.
 * Source reference: `SCHOLARCHAIN`, the caller's snapshot, source record ID = the job name, run ID =
 * `RunId.derive(manifest)`.
 */
final class RunManifestStore(objects: WriteOnceObjects, area: S3Area):
  val Product: String  = "run-manifests"
  val FileName: String = "run-manifest.json"

  def key(snapshot: String, runId: String): ObjectKey =
    ObjectKey(area, Product, snapshot, runId, FileName)

  def put(manifest: RunManifest, snapshot: String): Either[StorageError, WriteOutcome] =
    Validation.validate(manifest) match
      case Left(errs) => Left(StorageError.Invalid(errs.map(_.message).mkString("; ")))
      case Right(m)   =>
        val runId = RunId.derive(m)
        val body  = Json.encode(m).getBytes(StandardCharsets.UTF_8)
        objects.put(
          key(snapshot, runId),
          body,
          SourceRef(SourceType.ScholarChain, snapshot, m.jobName, runId)
        )

  /** The stored manifest, decoded strictly and checked against its run ID and hash. */
  def get(snapshot: String, runId: String): Either[StorageError, Option[RunManifest]] =
    objects.read(key(snapshot, runId)).flatMap {
      case None    => Right(None)
      case Some(v) =>
        Json.decode[RunManifest](new String(v.bytes, StandardCharsets.UTF_8)) match
          case Left(msg) => Left(StorageError.Invalid(s"stored run manifest does not decode: $msg"))
          case Right(m)  =>
            if RunId.derive(m) != runId then
              Left(
                StorageError.Invalid(s"stored run manifest derives ${RunId.derive(m)}, not $runId")
              )
            else if RunManifestHash.compute(m) != v.contentHash then
              Left(StorageError.Invalid("stored run manifest is not in compact core JSON"))
            else Right(Some(m))
    }
