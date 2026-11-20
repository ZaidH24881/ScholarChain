package scholarchain.hadoop

import java.nio.charset.StandardCharsets
import scholarchain.core.*

/** Reject reason codes of the Hadoop stage (`[A-Z][A-Z0-9_]*`). */
object RejectReason:
  val MissingKey: String           = "MISSING_KEY"
  val MalformedKey: String         = "MALFORMED_KEY"
  val MalformedXml: String         = "MALFORMED_XML"
  val MalformedJson: String        = "MALFORMED_JSON"
  val UnsupportedRecord: String    = "UNSUPPORTED_RECORD"
  val MissingTitle: String         = "MISSING_TITLE"
  val MalformedYear: String        = "MALFORMED_YEAR"
  val InvalidAuthorName: String    = "INVALID_AUTHOR_NAME"
  val SchemaValidation: String     = "SCHEMA_VALIDATION_FAILED"
  val ConflictingDuplicate: String = "CONFLICTING_DUPLICATE"

/** Stage names written to `RejectRecord.stage`. */
object Stage:
  val DblpExtract: String     = "J01-DblpExtractJob"
  val SourceNormalize: String = "J02-SourceNormalizeJob"

/**
 * One raw input record as read, before parsing.
 *
 * @param inputPath
 *   the recorded input path (see [[TaskSettings.recordedPath]])
 * @param byteOffset
 *   offset of the record in the input file, when the format has one
 * @param bytes
 *   the raw bytes exactly as read (hashed into the reject's content hash)
 * @param text
 *   the decoded text (source of the bounded excerpt)
 */
final case class RawInput(
    inputPath: String,
    byteOffset: Option[Long],
    bytes: Array[Byte],
    text: String,
    precomputedHash: Option[String] = None
):
  /** `StableHash.contentHash` of the raw bytes, or the hash recorded when the bytes were read. */
  def contentHash: String = precomputedHash.getOrElse(StableHash.contentHash(bytes))

object RawInputs:
  /** A raw input rebuilt from a record origin, after the raw bytes are gone (reduce side). */
  def fromOrigin(o: RecordOrigin): RawInput =
    RawInput(o.inputPath, o.byteOffset, Array.emptyByteArray, o.excerpt, Some(o.rawContentHash))

object RawInput:
  def utf8(inputPath: String, byteOffset: Option[Long], text: String): RawInput =
    RawInput(inputPath, byteOffset, text.getBytes(StandardCharsets.UTF_8), text)

/**
 * Why one source record could not become pipeline records. Exactly one failure exists per rejected
 * record, however many validation errors caused it, so the reject counters count records.
 */
final case class NormalizeFailure(reason: String, detail: String, sourceRecordId: Option[String])

object NormalizeFailure:
  /** One failure for a record whose built output failed core validation. */
  def schema(errors: Vector[ValidationError], sourceRecordId: Option[String]): NormalizeFailure =
    NormalizeFailure(
      RejectReason.SchemaValidation,
      s"${errors.size} validation error(s): " +
        errors.map(e => s"${e.path} ${e.code}: ${e.message}").mkString("; "),
      sourceRecordId.filter(_.trim.nonEmpty)
    )

/** Bounded text helpers shared by rejects and record origins. */
object Bounded:
  /** The first `max` code points of `s`, and whether anything was cut. */
  def codePoints(s: String, max: Int): (String, Boolean) =
    val n = s.codePointCount(0, s.length)
    if n <= max then (s, false) else (s.substring(0, s.offsetByCodePoints(0, max)), true)

/**
 * Builds validated [[RejectRecord]]s. The validator is
 * `Validator.rejectRecord(settings.hadoop.rejects)`, built from the loaded configuration; a reject
 * that fails it is a pipeline bug and fails the task.
 */
final class RejectFactory(settings: TaskSettings, stage: String):
  private given Validator[RejectRecord] = Validator.rejectRecord(settings.hadoop.rejects)
  private val max                       = settings.hadoop.rejects.maxExcerptChars
  private val schemaVersion             = RecordKind.Reject.current

  def build(source: SourceType, raw: RawInput, failure: NormalizeFailure): RejectRecord =
    val srcId   = failure.sourceRecordId.map(_.trim).filter(_.nonEmpty)
    val offset  = raw.byteOffset.orElse(if srcId.isEmpty then Some(0L) else None)
    val locator = RejectId
      .locator(raw.inputPath, srcId, offset)
      .fold(m => throw new IllegalStateException(m), identity)
    val snapshot = settings.snapshot(source)
    // Redacted before it is bounded (B02b-1); `cut` is also true when redaction changed the text.
    val (excerpt, cut) =
      if raw.text.isEmpty then ("", false) else ExcerptRedaction.excerpt(source, raw.text, max)
    val detail =
      Option(failure.detail).map(_.trim).filter(_.nonEmpty).map(d => Bounded.codePoints(d, max)._1)
    val r = RejectRecord(
      schemaVersion = schemaVersion,
      rejectId = RejectId.derive(
        stage,
        source,
        snapshot,
        settings.runId,
        raw.inputPath,
        offset,
        locator,
        failure.reason
      ),
      stage = stage,
      reasonCode = failure.reason,
      detail = detail,
      inputPath = raw.inputPath,
      sourceRecordId = srcId,
      byteOffset = offset,
      excerpt = Option(excerpt).filter(_.nonEmpty),
      excerptTruncated = cut,
      provenance = Provenance(
        source,
        snapshot,
        locator,
        settings.runId,
        Some(settings.policyVersion),
        Some(raw.contentHash),
        schemaVersion
      )
    )
    Validation.validate(r) match
      case Right(ok)  => ok
      case Left(errs) =>
        throw new IllegalStateException(
          s"internal error: reject record for ${failure.reason} failed validation: " +
            errs.map(e => s"${e.path}: ${e.message}").mkString("; ")
        )

/**
 * Writes rejects and counts them: one reject record and one `REJECTED_RECORDS` increment per
 * rejected source record, plus one increment of `<stage>.<reason>`, plus `SCHEMA_FAILURES` or
 * `MISSING_KEY` when the reason is one of those, plus one exclusive outcome: `REJECTED` by default,
 * `CONFLICT` for a conflicting duplicate.
 */
final class RejectSink(
    factory: RejectFactory,
    stage: String,
    counters: CounterSink,
    write: RejectRecord => Unit
):
  def reject(
      source: SourceType,
      raw: RawInput,
      failure: NormalizeFailure,
      outcome: String = Counters.Outcome.Rejected
  ): RejectRecord =
    val r = factory.build(source, raw, failure)
    write(r)
    counters.pipeline(Counters.Rejected)
    counters.outcome(outcome)
    counters.inc(Counters.RejectReasons, s"$stage.${failure.reason}")
    if failure.reason == RejectReason.SchemaValidation then
      counters.pipeline(Counters.SchemaFailures)
    if failure.reason == RejectReason.MissingKey then counters.pipeline(Counters.MissingKey)
    r
