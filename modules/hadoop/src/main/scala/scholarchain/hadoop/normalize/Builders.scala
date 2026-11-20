package scholarchain.hadoop.normalize

import scholarchain.core.*
import scholarchain.entityresolution.TextFold
import scholarchain.hadoop.*

/** Detail counter names raised by the normalizers (group [[Counters.Detail]]). */
object Notes:
  val MalformedIdentifier: String  = "MALFORMED_IDENTIFIER_DROPPED"
  val MultipleSourceDois: String   = "MULTIPLE_SOURCE_FIELD_DOIS"
  val AbstractReferenced: String   = "ABSTRACT_REFERENCED"
  val AbstractDropped: String      = "CROSSREF_ABSTRACT_DROPPED"
  val OrcidDroppedElements: String = "ORCID_INGESTION_DROPPED_ELEMENTS"
  val OrgWithoutId: String         = "ORGANIZATION_WITHOUT_SUPPORTED_ID"
  val UnsupportedOrgSource: String = "ORGANIZATION_ID_SOURCE_UNSUPPORTED"
  val UrlDerivedDoi: String        = "URL_DERIVED_DOI"
  val WorkWithoutAuthors: String   = "WORK_WITHOUT_AUTHORS"

  /** Work-topic links (rulings-10 item 1): why a topic assignment gave no link. */
  val TopicLinkMissingId: String   = "WORK_TOPIC_DROPPED_MISSING_ID"
  val TopicLinkMalformedId: String = "WORK_TOPIC_DROPPED_MALFORMED_ID"
  val TopicLinkInvalid: String     = "WORK_TOPIC_DROPPED_INVALID_LINK"

  /** A repeated assignment of one topic on one work record, collapsed into one link. */
  val TopicLinkDuplicate: String = "WORK_TOPIC_DUPLICATE_ON_RECORD_COLLAPSED"

  /** A topic score that is not a number in [0, 1]: the link is kept without a score. */
  val TopicScoreDropped: String = "WORK_TOPIC_SCORE_DROPPED_INVALID"

/** The outcome of normalizing one source record, with the detail notes to count. */
final case class Normalized(result: Either[NormalizeFailure, SourceEnvelope], notes: Vector[String])

/** One author as read from a source, before mention IDs are assigned. */
final case class AuthorInput(
    rawName: String,
    normalizedName: String,
    sourceResearcherIds: Vector[String],
    affiliationIds: Vector[String]
)

/** Collects notes and failures while one record is normalized. Local to one call. */
final class NoteBuffer:
  private val notes          = Vector.newBuilder[String]
  def note(n: String): Unit  = notes += n
  def result: Vector[String] = notes.result()

/** Builders shared by the source normalizers. */
final class RecordBuilders(settings: TaskSettings):

  def provenance(
      source: SourceType,
      sourceRecordId: String,
      schemaVersion: String,
      contentHash: Option[String] = None
  ): Provenance =
    Provenance(
      source,
      settings.snapshot(source),
      sourceRecordId,
      settings.runId,
      Some(settings.policyVersion),
      contentHash,
      schemaVersion
    )

  /** Normalized name of a mention: the entity-resolution text fold of the given name. */
  def normalizedName(name: String): String = TextFold.fold(name)

  /** Normalized title: the entity-resolution text fold of the title. */
  def normalizedTitle(title: String): String = TextFold.fold(title)

  /**
   * Assemble and validate a work with its mentions. Mention IDs follow
   * `AuthorMentionId.derive(source, sourceRecordId, position)`; the work's content hash follows
   * `WorkContentHash`. A work that fails core validation becomes one schema failure.
   */
  def work(
      source: SourceType,
      sourceRecordId: String,
      title: String,
      year: Option[Int],
      venueId: Option[String],
      doi: Option[String],
      arxivId: Option[String],
      authors: Vector[AuthorInput],
      abstractTextRef: Option[String]
  ): Either[NormalizeFailure, WorkRecord] =
    val srcId = Option(sourceRecordId).filter(_.trim.nonEmpty)
    WorkId.derive(source, sourceRecordId, doi, arxivId) match
      case Left(msg)     => Left(NormalizeFailure(RejectReason.MalformedKey, msg, srcId))
      case Right(workId) =>
        val mentions = authors.zipWithIndex.map { (a, i) =>
          AuthorMention(
            RecordKind.AuthorMention.current,
            AuthorMentionId.derive(source, sourceRecordId, i),
            workId,
            i,
            a.rawName,
            a.normalizedName,
            a.sourceResearcherIds.distinct,
            a.affiliationIds.distinct,
            provenance(
              source,
              sourceRecordId,
              RecordKind.AuthorMention.current,
              Some(StableHash.contentHash(a.rawName))
            )
          )
        }
        val draft = WorkRecord(
          RecordKind.Work.current,
          workId,
          source,
          sourceRecordId,
          title,
          normalizedTitle(title),
          year,
          venueId,
          doi,
          arxivId,
          mentions,
          abstractTextRef,
          provenance(source, sourceRecordId, RecordKind.Work.current)
        )
        val w = draft.copy(provenance =
          draft.provenance.copy(contentHash = Some(WorkContentHash.compute(draft)))
        )
        RecordGate.admit(w, srcId)

  /**
   * One identifier observation. `rawValue` is the value as found (for `URL_DERIVED`, the URL);
   * `value` is what is normalized (the identifier extracted from the URL, or `rawValue`).
   */
  def link(
      source: SourceType,
      sourceRecordId: String,
      subjectType: LinkSubjectType,
      subjectId: String,
      kind: IdentifierKind,
      rawValue: String,
      value: String,
      derivation: IdentifierDerivation
  ): Either[String, IdentifierLink] =
    IdentifierNormalizer.normalize(kind, value).flatMap { n =>
      val l = IdentifierLink(
        RecordKind.IdentifierLink.current,
        IdentifierLinkId
          .derive(subjectType, subjectId, kind, n, source, sourceRecordId, derivation),
        subjectType,
        subjectId,
        kind,
        n,
        rawValue,
        derivation,
        provenance(source, sourceRecordId, RecordKind.IdentifierLink.current)
      )
      Validation.validate(l).left.map(_.map(_.message).mkString("; "))
    }

  def venue(
      source: SourceType,
      sourceRecordId: String,
      venueId: String,
      name: String,
      venueType: Option[String]
  ): Option[Venue] =
    val v = Venue(
      RecordKind.Venue.current,
      venueId,
      name,
      venueType.map(_.trim).filter(_.nonEmpty),
      provenance(source, sourceRecordId, RecordKind.Venue.current)
    )
    Validation.validate(v).toOption

  def institution(
      source: SourceType,
      sourceRecordId: String,
      institutionId: String,
      name: String,
      countryCode: Option[String]
  ): Option[Institution] =
    val i = Institution(
      RecordKind.Institution.current,
      institutionId,
      name,
      countryCode.map(_.trim.toUpperCase(java.util.Locale.ROOT)).filter(_.matches("^[A-Z]{2}$")),
      provenance(source, sourceRecordId, RecordKind.Institution.current)
    )
    Validation.validate(i).toOption

  def topic(
      source: SourceType,
      sourceRecordId: String,
      topicId: String,
      name: String
  ): Option[Topic] =
    val t = Topic(
      RecordKind.Topic.current,
      topicId,
      name,
      provenance(source, sourceRecordId, RecordKind.Topic.current)
    )
    Validation.validate(t).toOption

  /**
   * One topic assignment of a work: a validated [[WorkTopicLink]] whose provenance names the source
   * work record, or `None` when core validation refuses it.
   */
  def workTopicLink(
      source: SourceType,
      sourceRecordId: String,
      workId: String,
      topicId: String,
      score: Option[Double]
  ): Option[WorkTopicLink] =
    val l = WorkTopicLink(
      RecordKind.WorkTopicLink.current,
      WorkTopicLinkId.derive(workId, topicId, source, sourceRecordId),
      workId,
      topicId,
      score,
      provenance(source, sourceRecordId, RecordKind.WorkTopicLink.current)
    )
    Validation.validate(l).toOption

  def envelope(
      source: SourceType,
      sourceRecordId: String,
      work: Option[WorkRecord],
      links: Vector[IdentifierLink],
      venues: Vector[Venue],
      institutions: Vector[Institution],
      topics: Vector[Topic],
      raw: RawInput,
      topicLinks: Vector[WorkTopicLink] = Vector.empty
  ): SourceEnvelope =
    SourceEnvelope(
      InternalSchemas.SourceEnvelope,
      source,
      sourceRecordId,
      work,
      links,
      venues.distinct,
      institutions.distinct,
      topics.distinct,
      topicLinks,
      RecordOrigin(
        raw.inputPath,
        raw.byteOffset,
        raw.contentHash,
        // Redacted before it is bounded (B02b-1): this excerpt becomes conflict-reject excerpts.
        ExcerptRedaction.excerpt(source, raw.text, settings.hadoop.rejects.maxExcerptChars)._1
      )
    )

/** Validation gate: a record that fails core validation becomes exactly one failure. */
object RecordGate:
  def admit[A](a: A, sourceRecordId: Option[String])(using
      v: Validator[A]
  ): Either[NormalizeFailure, A] =
    Validation.validate(a).left.map(errs => NormalizeFailure.schema(errs, sourceRecordId))

/** Small JSON accessors over `ujson.Value` that never throw. */
object JsonAccess:
  def obj(v: ujson.Value, key: String): Option[ujson.Value] =
    v.objOpt.flatMap(_.get(key)).filterNot(_.isNull)

  def str(v: ujson.Value, key: String): Option[String] =
    obj(v, key).flatMap(_.strOpt).map(_.trim).filter(_.nonEmpty)

  def arr(v: ujson.Value, key: String): Vector[ujson.Value] =
    obj(v, key).flatMap(_.arrOpt).map(_.toVector).getOrElse(Vector.empty)

  def int(v: ujson.Value, key: String): Option[Int] =
    obj(v, key).flatMap(_.numOpt).filter(d => d == math.floor(d) && !d.isInfinite).map(_.toInt)

  def strings(v: ujson.Value, key: String): Vector[String] =
    arr(v, key).flatMap(_.strOpt).map(_.trim).filter(_.nonEmpty)

/** Minimal HTML entity decoding for display strings that Crossref and OpenAlex deliver escaped. */
object Html:
  private val Named = Map("amp" -> "&", "lt" -> "<", "gt" -> ">", "quot" -> "\"", "apos" -> "'")
  private val Ref   = "&(#[0-9]{1,7}|#x[0-9a-fA-F]{1,6}|[a-z]+);".r

  def unescape(s: String): String =
    Ref.replaceAllIn(
      s,
      m =>
        val r       = m.group(1)
        val decoded =
          if r.startsWith("#x") then
            scala.util.Try(new String(Character.toChars(Integer.parseInt(r.drop(2), 16)))).toOption
          else if r.startsWith("#") then
            scala.util.Try(new String(Character.toChars(r.drop(1).toInt))).toOption
          else Named.get(r)
        scala.util.matching.Regex.quoteReplacement(decoded.getOrElse(m.matched))
    )
