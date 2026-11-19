package scholarchain.core

import java.time.Instant
import java.time.format.DateTimeParseException
import scholarchain.core.config.RejectConfig

/**
 * Machine-readable reason for a validation failure. `MalformedValue` (Phase 4) marks a non-blank
 * value that fails its required format, for example a reject `reasonCode` outside
 * `[A-Z][A-Z0-9_]*`; malformed identifiers keep `MalformedId`.
 */
enum ValidationCode:
  case MissingProvenanceField, BlankField, OutOfRange, UnsupportedSchemaVersion,
    SchemaVersionMismatch, MalformedId, UnorderedPair, SelfPair, InvertedWindow, MalformedHash,
    ContentHashMismatch, Inconsistent, Duplicate, MalformedTimestamp, Empty, MalformedValue

/** One validation failure. `path` is a JSON-style field path such as `provenance.runId`. */
final case class ValidationError(path: String, code: ValidationCode, message: String)

/** Accumulating validator: returns every problem, never throws. */
trait Validator[A]:
  def errors(a: A, path: String): Vector[ValidationError]

object Validation:

  /** Validate a record; `Left` holds every accumulated error. */
  def validate[A](a: A)(using v: Validator[A]): Either[Vector[ValidationError], A] =
    val errs = v.errors(a, "")
    if errs.isEmpty then Right(a) else Left(errs)

  /** Check plan bounds against configured maxima (for example `RetrievalConfig.maxBounds`). */
  def checkBounds(bounds: QueryBounds, max: QueryBounds): Vector[ValidationError] =
    Checks.positiveWithin("bounds.graphLimit", bounds.graphLimit, max.graphLimit) ++
      Checks.positiveWithin("bounds.vectorLimit", bounds.vectorLimit, max.vectorLimit) ++
      Checks.positiveWithin("bounds.maxPathDepth", bounds.maxPathDepth, max.maxPathDepth)

  /**
   * Check a reject excerpt against the configured bound (`HadoopConfig.rejects.maxExcerptChars`),
   * counted in Unicode code points. [[Validator.rejectRecord]] applies this check; it is exposed
   * for producers that bound an excerpt before building the record.
   */
  def checkExcerpt(r: RejectRecord, maxChars: Int): Vector[ValidationError] =
    Checks.excerptBound("excerpt", r.excerpt, maxChars)

/** Building blocks shared by the record validators. */
object Checks:
  import ValidationCode.*

  type Errs = Vector[ValidationError]
  val ok: Errs = Vector.empty

  def at(base: String, field: String): String = if base.isEmpty then field else s"$base.$field"

  def check(cond: Boolean, path: String, code: ValidationCode, msg: => String): Errs =
    if cond then ok else Vector(ValidationError(path, code, msg))

  def nonBlank(path: String, s: String): Errs =
    check(s != null && s.trim.nonEmpty, path, BlankField, s"$path must not be blank")

  def nonBlankOpt(path: String, s: Option[String]): Errs = s.fold(ok)(nonBlank(path, _))

  def nonEmpty[T](path: String, v: Seq[T]): Errs =
    check(v.nonEmpty, path, Empty, s"$path must not be empty")

  def distinct[T](path: String, v: Seq[T]): Errs =
    check(v.distinct.size == v.size, path, Duplicate, s"$path must not contain duplicates")

  /** Closed unit interval; NaN is rejected. */
  def unitInterval(path: String, d: Double): Errs =
    check(!d.isNaN && d >= 0.0 && d <= 1.0, path, OutOfRange, s"$path must be in [0, 1], was $d")

  def finiteNonNegative(path: String, d: Double): Errs =
    check(
      !d.isNaN && !d.isInfinite && d >= 0.0,
      path,
      OutOfRange,
      s"$path must be finite and >= 0, was $d"
    )

  def nonNegative(path: String, n: Long): Errs =
    check(n >= 0, path, OutOfRange, s"$path must be >= 0, was $n")

  def positiveWithin(path: String, n: Int, max: Int): Errs =
    check(n >= 1 && n <= max, path, OutOfRange, s"$path must be in [1, $max], was $n")

  /** An optional text of at most `maxChars` Unicode code points (a surrogate pair counts once). */
  def excerptBound(path: String, text: Option[String], maxChars: Int): Errs =
    text.filter(_ != null).fold(ok) { e =>
      val n = e.codePointCount(0, e.length)
      check(
        n <= maxChars,
        path,
        OutOfRange,
        s"$path has $n code points; the configured maximum is $maxChars"
      )
    }

  def id(path: String, s: String, validator: String => Either[String, String]): Errs =
    validator(s).fold(msg => Vector(ValidationError(path, MalformedId, msg)), _ => ok)

  def ids(path: String, v: Seq[String], validator: String => Either[String, String]): Errs =
    v.zipWithIndex.flatMap((s, i) => id(s"$path[$i]", s, validator)).toVector

  def schema(path: String, kind: RecordKind, version: String): Errs =
    check(
      kind.isSupported(version),
      at(path, "schemaVersion"),
      UnsupportedSchemaVersion,
      s"unsupported schemaVersion '$version' for $kind; supported: " +
        kind.supported.toSeq.sorted.mkString(", ")
    )

  def window(path: String, w: YearWindow): Errs =
    check(
      w.startYear <= w.endYear,
      path,
      InvertedWindow,
      s"$path start year ${w.startYear} exceeds end year ${w.endYear}"
    )

  /** Canonical undirected researcher pair: both IDs valid, distinct, and `a < b`. */
  def pair(path: String, aField: String, bField: String, a: String, b: String): Errs =
    orderedPair(path, aField, bField, a, b, ResearcherId.validate)

  /**
   * A mention ID that matches `AuthorMentionId.derive(source, sourceRecordId, position)` of the
   * record's provenance.
   */
  def mentionAt(path: String, mentionId: String, p: Provenance, position: Int): Errs =
    if p.sourceRecordId == null then ok // reported as MissingProvenanceField by provenance
    else
      val expected = AuthorMentionId.derive(p.sourceDataset, p.sourceRecordId, position)
      consistent(
        mentionId == expected,
        path,
        s"$path '$mentionId' is not the mention ID of position $position of " +
          s"${p.sourceDataset.wire} record '${p.sourceRecordId}': expected $expected"
      )

  /** Canonical undirected pair under any ID validator: both valid, distinct, and `a < b`. */
  def orderedPair(
      path: String,
      aField: String,
      bField: String,
      a: String,
      b: String,
      validator: String => Either[String, String]
  ): Errs =
    val idErrs    = id(at(path, aField), a, validator) ++ id(at(path, bField), b, validator)
    val orderErrs =
      if a == b then
        Vector(ValidationError(at(path, bField), SelfPair, s"self-pair: '$a' equals '$b'"))
      else
        check(
          a.compareTo(b) < 0,
          at(path, aField),
          UnorderedPair,
          s"undirected pair not canonically ordered: $aField '$a' must sort before $bField '$b'"
        )
    idErrs ++ orderErrs

  def timestamp(path: String, s: String): Errs =
    try
      Instant.parse(s)
      check(s.endsWith("Z"), path, MalformedTimestamp, s"$path must be a UTC instant ending in Z")
    catch
      case _: DateTimeParseException =>
        Vector(ValidationError(path, MalformedTimestamp, s"$path is not an ISO-8601 instant: '$s'"))

  /**
   * Provenance rules: every string field present and non-blank, a well-formed run ID, an optional
   * policy version that is non-blank when present (and required when `requirePolicy`), an optional
   * `sha256:` content hash (required when `requireHash`), and a schema version equal to the
   * enclosing record's.
   */
  def provenance(
      path: String,
      p: Provenance,
      recordVersion: String,
      requirePolicy: Boolean = false,
      requireHash: Boolean = false
  ): Errs =
    val base                                        = at(path, "provenance")
    def missing(field: String, value: String): Errs =
      check(
        value != null && value.trim.nonEmpty,
        at(base, field),
        MissingProvenanceField,
        s"provenance.$field is missing or blank"
      )
    val runIdErrs =
      if p.runId == null || p.runId.trim.isEmpty then missing("runId", p.runId)
      else id(at(base, "runId"), p.runId, RunId.validate)
    val policyErrs = p.policyVersion match
      case Some(v) => missing("policyVersion", v)
      case None    =>
        check(
          !requirePolicy,
          at(base, "policyVersion"),
          MissingProvenanceField,
          "provenance.policyVersion is required for this record"
        )
    val hashErrs = p.contentHash match
      case Some(h) =>
        check(
          StableHash.isContentHash(h),
          at(base, "contentHash"),
          MalformedHash,
          s"provenance.contentHash must be sha256:<64 lower-case hex>, was '$h'"
        )
      case None =>
        check(
          !requireHash,
          at(base, "contentHash"),
          MissingProvenanceField,
          "provenance.contentHash is required for a record that carries text"
        )
    val versionErrs =
      if p.schemaVersion == null || p.schemaVersion.trim.isEmpty then
        missing("schemaVersion", p.schemaVersion)
      else
        check(
          p.schemaVersion == recordVersion,
          at(base, "schemaVersion"),
          SchemaVersionMismatch,
          s"provenance.schemaVersion '${p.schemaVersion}' differs from record '$recordVersion'"
        )
    missing("snapshot", p.snapshot) ++ missing("sourceRecordId", p.sourceRecordId) ++
      runIdErrs ++ policyErrs ++ hashErrs ++ versionErrs

  def consistent(cond: Boolean, path: String, msg: => String): Errs =
    check(cond, path, Inconsistent, msg)

  def derivedId(path: String, actual: String, expected: Either[String, String]): Errs =
    expected match
      case Left(msg) => Vector(ValidationError(path, Inconsistent, s"cannot derive $path: $msg"))
      case Right(e)  => consistent(actual == e, path, s"$path '$actual' does not match formula: $e")

object Validator:
  import Checks.*

  given Validator[YearWindow] = (w, path) => window(path, w)

  given Validator[AuthorMention] = (m, p) =>
    schema(p, RecordKind.AuthorMention, m.schemaVersion) ++
      provenance(p, m.provenance, m.schemaVersion) ++
      id(at(p, "workId"), m.workId, WorkId.validate) ++
      check(
        m.position >= 0,
        at(p, "position"),
        ValidationCode.OutOfRange,
        "position must be >= 0"
      ) ++
      nonBlank(at(p, "rawName"), m.rawName) ++
      nonBlank(at(p, "normalizedName"), m.normalizedName) ++
      ids(at(p, "sourceResearcherIds"), m.sourceResearcherIds, ResearcherId.validate) ++
      ids(at(p, "affiliationIds"), m.affiliationIds, NamespacedId.validate) ++
      id(at(p, "mentionId"), m.mentionId, AuthorMentionId.validate) ++
      derivedId(
        at(p, "mentionId"),
        m.mentionId,
        Right(
          AuthorMentionId.derive(
            m.provenance.sourceDataset,
            m.provenance.sourceRecordId,
            m.position
          )
        )
      )

  given Validator[WorkRecord] = (w, p) =>
    val mentionErrs = w.authors.zipWithIndex.flatMap { (m, i) =>
      val mp = at(p, s"authors[$i]")
      summon[Validator[AuthorMention]].errors(m, mp) ++
        consistent(m.workId == w.workId, at(mp, "workId"), "mention workId differs from work") ++
        consistent(m.position == i, at(mp, "position"), s"mention position must be $i")
    }
    val hashErrs = w.provenance.contentHash.fold(ok) { h =>
      if !StableHash.isContentHash(h) then ok // reported as MalformedHash by provenance
      else
        val expected = WorkContentHash.compute(w)
        check(
          h == expected,
          at(p, "provenance.contentHash"),
          ValidationCode.ContentHashMismatch,
          s"provenance.contentHash must be the work content hash " +
            s"(${WorkContentHash.Domain}): expected $expected"
        )
    }
    schema(p, RecordKind.Work, w.schemaVersion) ++
      provenance(p, w.provenance, w.schemaVersion, requireHash = true) ++ hashErrs ++
      id(at(p, "workId"), w.workId, WorkId.validate) ++
      derivedId(
        at(p, "workId"),
        w.workId,
        WorkId.derive(w.source, w.sourceRecordId, w.doi, w.arxivId)
      ) ++
      nonBlank(at(p, "sourceRecordId"), w.sourceRecordId) ++
      nonBlank(at(p, "title"), w.title) ++
      nonBlank(at(p, "normalizedTitle"), w.normalizedTitle) ++
      w.venueId.fold(ok)(id(at(p, "venueId"), _, NamespacedId.validate)) ++
      w.doi.fold(ok)(d =>
        consistent(Doi.normalize(d) == Right(d), at(p, "doi"), s"doi '$d' is not normalized")
      ) ++
      w.arxivId.fold(ok)(a =>
        consistent(
          ArxivId.normalize(a) == Right(a),
          at(p, "arxivId"),
          s"arxivId '$a' not normalized"
        )
      ) ++
      nonBlankOpt(at(p, "abstractTextRef"), w.abstractTextRef) ++
      consistent(
        w.provenance.sourceDataset == w.source,
        at(p, "provenance.sourceDataset"),
        "provenance.sourceDataset must equal source"
      ) ++
      consistent(
        w.provenance.sourceRecordId == w.sourceRecordId,
        at(p, "provenance.sourceRecordId"),
        "provenance.sourceRecordId must equal sourceRecordId"
      ) ++ mentionErrs

  given Validator[CanonicalResearcher] = (r, p) =>
    val idErr =
      if ResearcherId.isScholarChain(r.researcherId) then
        derivedId(
          at(p, "researcherId"),
          r.researcherId,
          ResearcherId.scholarChain(r.memberMentionIds)
        )
      else
        consistent(
          r.externalIds.contains(r.researcherId),
          at(p, "researcherId"),
          "an external researcherId must appear in externalIds"
        )
    schema(p, RecordKind.CanonicalResearcher, r.schemaVersion) ++
      provenance(p, r.provenance, r.schemaVersion, requirePolicy = true) ++
      id(at(p, "researcherId"), r.researcherId, ResearcherId.validate) ++
      nonBlank(at(p, "displayName"), r.displayName) ++
      nonBlank(at(p, "normalizedName"), r.normalizedName) ++
      ids(at(p, "externalIds"), r.externalIds, ResearcherId.validate) ++
      nonEmpty(at(p, "memberMentionIds"), r.memberMentionIds) ++
      distinct(at(p, "memberMentionIds"), r.memberMentionIds) ++
      ids(at(p, "memberMentionIds"), r.memberMentionIds, AuthorMentionId.validate) ++
      ids(at(p, "institutionIds"), r.institutionIds, NamespacedId.validate) ++ idErr

  given Validator[AuthorshipRecord] = (a, p) =>
    schema(p, RecordKind.Authorship, a.schemaVersion) ++
      provenance(p, a.provenance, a.schemaVersion, requirePolicy = true) ++
      id(at(p, "workId"), a.workId, WorkId.validate) ++
      id(at(p, "researcherId"), a.researcherId, ResearcherId.validate) ++
      id(at(p, "mentionId"), a.mentionId, AuthorMentionId.validate) ++
      check(
        a.position >= 0,
        at(p, "position"),
        ValidationCode.OutOfRange,
        "position must be >= 0"
      ) ++
      unitInterval(at(p, "resolutionConfidence"), a.resolutionConfidence)

  given Validator[PublicationTeam] = (t, p) =>
    val sorted = t.researcherIds.sliding(2).forall {
      case Seq(x, y) => x.compareTo(y) < 0
      case _         => true
    }
    schema(p, RecordKind.PublicationTeam, t.schemaVersion) ++
      provenance(p, t.provenance, t.schemaVersion) ++
      id(at(p, "workId"), t.workId, WorkId.validate) ++
      nonEmpty(at(p, "researcherIds"), t.researcherIds) ++
      ids(at(p, "researcherIds"), t.researcherIds, ResearcherId.validate) ++
      check(
        sorted,
        at(p, "researcherIds"),
        ValidationCode.UnorderedPair,
        "researcherIds must be distinct and in canonical (ordinal) order"
      ) ++
      consistent(
        t.teamSize == t.researcherIds.size,
        at(p, "teamSize"),
        s"teamSize ${t.teamSize} must equal researcherIds size ${t.researcherIds.size}"
      )

  given Validator[CoauthorPairCandidate] = (c, p) =>
    schema(p, RecordKind.CoauthorPairCandidate, c.schemaVersion) ++
      provenance(p, c.provenance, c.schemaVersion) ++
      pair(p, "researcherA", "researcherB", c.researcherA, c.researcherB) ++
      id(at(p, "workId"), c.workId, WorkId.validate) ++
      check(c.teamSize >= 2, at(p, "teamSize"), ValidationCode.OutOfRange, "teamSize must be >= 2")

  given Validator[CoauthorEdge] = (e, p) =>
    val policy = e.provenance.policyVersion.getOrElse("")
    schema(p, RecordKind.CoauthorEdge, e.schemaVersion) ++
      provenance(p, e.provenance, e.schemaVersion, requirePolicy = true) ++
      pair(p, "researcherA", "researcherB", e.researcherA, e.researcherB) ++
      window(at(p, "window"), e.window) ++
      window(at(p, "collaborationSpan"), e.collaborationSpan) ++
      consistent(
        e.window.containsWindow(e.collaborationSpan),
        at(p, "collaborationSpan"),
        "collaborationSpan must lie inside window"
      ) ++
      check(
        e.jointPublicationCount >= 1,
        at(p, "jointPublicationCount"),
        ValidationCode.OutOfRange,
        "jointPublicationCount must be >= 1"
      ) ++
      finiteNonNegative(at(p, "weight"), e.weight) ++
      nonEmpty(at(p, "representativeWorkIds"), e.representativeWorkIds) ++
      ids(at(p, "representativeWorkIds"), e.representativeWorkIds, WorkId.validate) ++
      consistent(
        e.representativeWorkIds.size <= e.jointPublicationCount,
        at(p, "representativeWorkIds"),
        "more representative works than joint publications"
      ) ++
      id(at(p, "edgeId"), e.edgeId, CoauthorEdgeId.validate) ++
      derivedId(
        at(p, "edgeId"),
        e.edgeId,
        CoauthorEdgeId.derive(e.researcherA, e.researcherB, e.window, policy)
      )

  given Validator[ResearcherMetrics] = (m, p) =>
    schema(p, RecordKind.ResearcherMetrics, m.schemaVersion) ++
      provenance(p, m.provenance, m.schemaVersion, requirePolicy = true) ++
      id(at(p, "researcherId"), m.researcherId, ResearcherId.validate) ++
      window(at(p, "window"), m.window) ++
      nonNegative(at(p, "publicationCount"), m.publicationCount) ++
      nonNegative(at(p, "distinctCoauthorCount"), m.distinctCoauthorCount) ++
      nonNegative(at(p, "totalCoauthorOccurrences"), m.totalCoauthorOccurrences) ++
      nonNegative(at(p, "maximumCoauthorsOnOnePaper"), m.maximumCoauthorsOnOnePaper) ++
      consistent(
        m.distinctCoauthorCount <= m.totalCoauthorOccurrences,
        at(p, "distinctCoauthorCount"),
        "distinctCoauthorCount cannot exceed totalCoauthorOccurrences"
      ) ++
      consistent(
        m.maximumCoauthorsOnOnePaper <= m.totalCoauthorOccurrences,
        at(p, "maximumCoauthorsOnOnePaper"),
        "maximumCoauthorsOnOnePaper cannot exceed totalCoauthorOccurrences"
      ) ++
      finiteNonNegative(at(p, "averageCoauthorsPerPaper"), m.averageCoauthorsPerPaper) ++
      finiteNonNegative(at(p, "weightedDegree"), m.weightedDegree) ++
      ids(at(p, "maximumTeamWorkIds"), m.maximumTeamWorkIds, WorkId.validate) ++
      nonBlank(at(p, "componentId"), m.componentId) ++
      nonBlankOpt(at(p, "communityId"), m.communityId) ++
      m.bridge.fold(ok)(b =>
        nonBlank(at(p, "bridge.name"), b.name) ++
          finiteNonNegative(at(p, "bridge.value"), b.value)
      ) ++
      m.coreness.fold(ok)(c => nonNegative(at(p, "coreness"), c.toLong))

  given Validator[Venue] = (v, p) =>
    schema(p, RecordKind.Venue, v.schemaVersion) ++
      provenance(p, v.provenance, v.schemaVersion) ++
      id(at(p, "venueId"), v.venueId, NamespacedId.validate) ++
      nonBlank(at(p, "name"), v.name) ++ nonBlankOpt(at(p, "venueType"), v.venueType)

  given Validator[Institution] = (i, p) =>
    schema(p, RecordKind.Institution, i.schemaVersion) ++
      provenance(p, i.provenance, i.schemaVersion) ++
      id(at(p, "institutionId"), i.institutionId, NamespacedId.validate) ++
      nonBlank(at(p, "name"), i.name) ++
      i.countryCode.fold(ok)(c =>
        check(
          c.matches("^[A-Z]{2}$"),
          at(p, "countryCode"),
          ValidationCode.OutOfRange,
          "countryCode must be ISO 3166-1 alpha-2"
        )
      )

  given Validator[Topic] = (t, p) =>
    schema(p, RecordKind.Topic, t.schemaVersion) ++
      provenance(p, t.provenance, t.schemaVersion) ++
      id(at(p, "topicId"), t.topicId, NamespacedId.validate) ++
      nonBlank(at(p, "name"), t.name)

  given Validator[MatchDecision] = (d, p) =>
    val featureErrs = d.features.toSeq.sortBy(_._1).flatMap { (k, v) =>
      nonBlank(at(p, "features"), k) ++
        check(
          !v.isNaN && !v.isInfinite,
          at(p, s"features.$k"),
          ValidationCode.OutOfRange,
          s"feature '$k' must be finite, was $v"
        )
    }
    schema(p, RecordKind.MatchDecision, d.schemaVersion) ++
      provenance(p, d.provenance, d.schemaVersion, requirePolicy = true) ++
      id(at(p, "sourceId"), d.sourceId, NamespacedId.validate) ++
      id(at(p, "targetId"), d.targetId, NamespacedId.validate) ++
      check(
        d.sourceId != d.targetId,
        at(p, "targetId"),
        ValidationCode.SelfPair,
        "sourceId and targetId must differ"
      ) ++ featureErrs ++
      d.rulesFired.zipWithIndex.flatMap((r, i) => nonBlank(at(p, s"rulesFired[$i]"), r)) ++
      nonBlankOpt(at(p, "modelVersion"), d.modelVersion) ++
      nonBlankOpt(at(p, "promptVersion"), d.promptVersion) ++
      unitInterval(at(p, "confidence"), d.confidence) ++
      nonEmpty(at(p, "reasonCodes"), d.reasonCodes) ++
      d.reasonCodes.zipWithIndex.flatMap((r, i) => nonBlank(at(p, s"reasonCodes[$i]"), r)) ++
      timestamp(at(p, "decidedAt"), d.decidedAt)

  given Validator[GraphNode] = (n, p) =>
    schema(p, RecordKind.GraphNode, n.schemaVersion) ++
      provenance(p, n.provenance, n.schemaVersion) ++
      id(at(p, "nodeId"), n.nodeId, NamespacedId.validate) ++
      nonBlank(at(p, "label"), n.label) ++
      n.properties.keys.toSeq.sorted.flatMap(k => nonBlank(at(p, "properties"), k))

  given Validator[GraphEdge] = (e, p) =>
    val endpointErrs =
      if e.edgeType.undirected then pair(p, "fromId", "toId", e.fromId, e.toId)
      else
        id(at(p, "fromId"), e.fromId, NamespacedId.validate) ++
          id(at(p, "toId"), e.toId, NamespacedId.validate)
    schema(p, RecordKind.GraphEdge, e.schemaVersion) ++
      provenance(p, e.provenance, e.schemaVersion, requirePolicy = true) ++
      endpointErrs ++
      nonEmpty(at(p, "sourceEvidenceIds"), e.sourceEvidenceIds) ++
      e.sourceEvidenceIds.zipWithIndex.flatMap((s, i) =>
        nonBlank(at(p, s"sourceEvidenceIds[$i]"), s)
      ) ++
      e.properties.keys.toSeq.sorted.flatMap(k => nonBlank(at(p, "properties"), k)) ++
      id(at(p, "edgeId"), e.edgeId, GraphEdgeId.validate) ++
      derivedId(
        at(p, "edgeId"),
        e.edgeId,
        GraphEdgeId.derive(
          e.edgeType,
          e.fromId,
          e.toId,
          e.provenance.policyVersion.getOrElse(""),
          e.sourceEvidenceIds
        )
      )

  given Validator[EvidenceItem] = (e, p) =>
    val hash     = e.provenance.contentHash
    val textErrs = e.text.fold(ok) { t =>
      nonBlank(at(p, "text"), t) ++
        check(
          hash.contains(StableHash.contentHash(t)),
          at(p, "provenance.contentHash"),
          ValidationCode.ContentHashMismatch,
          "provenance.contentHash must be the SHA-256 of text"
        )
    }
    schema(p, RecordKind.EvidenceItem, e.schemaVersion) ++
      provenance(p, e.provenance, e.schemaVersion, requireHash = true) ++
      id(at(p, "entityId"), e.entityId, NamespacedId.validate) ++
      e.workId.fold(ok)(id(at(p, "workId"), _, WorkId.validate)) ++
      check(e.ordinal >= 0, at(p, "ordinal"), ValidationCode.OutOfRange, "ordinal must be >= 0") ++
      nonBlank(at(p, "sourceUri"), e.sourceUri) ++
      nonBlankOpt(at(p, "chunkId"), e.chunkId) ++
      e.graphPath.fold(ok)(gp =>
        nonEmpty(at(p, "graphPath"), gp) ++ ids(at(p, "graphPath"), gp, NamespacedId.validate)
      ) ++
      unitInterval(at(p, "score"), e.score) ++ textErrs ++
      id(at(p, "evidenceId"), e.evidenceId, EvidenceId.validate) ++
      hash.fold(ok)(h =>
        derivedId(
          at(p, "evidenceId"),
          e.evidenceId,
          Right(
            EvidenceId.derive(e.entityId, e.provenance.snapshot, e.evidenceType.wire, e.ordinal, h)
          )
        )
      )

  given Validator[EvidenceBundle] = (b, p) =>
    val itemV = summon[Validator[EvidenceItem]]
    val facts = b.graphFacts.zipWithIndex.flatMap { (e, i) =>
      val ep = at(p, s"graphFacts[$i]")
      itemV.errors(e, ep) ++
        consistent(
          e.evidenceType.isGraphFact,
          at(ep, "evidenceType"),
          s"${e.evidenceType.wire} is semantic context, not a graph fact"
        )
    }
    val context = b.semanticContext.zipWithIndex.flatMap { (e, i) =>
      val ep = at(p, s"semanticContext[$i]")
      itemV.errors(e, ep) ++
        consistent(
          !e.evidenceType.isGraphFact,
          at(ep, "evidenceType"),
          s"${e.evidenceType.wire} is a graph fact and belongs in graphFacts"
        )
    }
    val allIds = b.allItems.map(_.evidenceId)
    schema(p, RecordKind.EvidenceBundle, b.schemaVersion) ++
      provenance(p, b.provenance, b.schemaVersion) ++
      nonBlank(at(p, "queryId"), b.queryId) ++
      distinct(at(p, "evidenceIds"), allIds) ++ facts ++ context ++
      id(at(p, "bundleId"), b.bundleId, EvidenceBundleId.validate) ++
      derivedId(at(p, "bundleId"), b.bundleId, Right(EvidenceBundleId.derive(b.queryId, allIds)))

  given Validator[QueryPlan] = (q, p) =>
    schema(p, RecordKind.QueryPlan, q.schemaVersion) ++
      provenance(p, q.provenance, q.schemaVersion) ++
      nonBlank(at(p, "queryId"), q.queryId) ++
      window(at(p, "window"), q.window) ++
      ids(at(p, "researcherIds"), q.researcherIds, ResearcherId.validate) ++
      q.parameters.keys.toSeq.sorted.flatMap(k => nonBlank(at(p, "parameters"), k)) ++
      check(
        q.bounds.graphLimit >= 1 && q.bounds.vectorLimit >= 1 && q.bounds.maxPathDepth >= 1,
        at(p, "bounds"),
        ValidationCode.OutOfRange,
        "every bound must be >= 1"
      )

  given Validator[AnswerClaim] = (c, p) =>
    schema(p, RecordKind.AnswerClaim, c.schemaVersion) ++
      provenance(p, c.provenance, c.schemaVersion, requireHash = true) ++
      nonBlank(at(p, "claimId"), c.claimId) ++
      nonBlank(at(p, "text"), c.text) ++
      check(
        c.provenance.contentHash.contains(StableHash.contentHash(c.text)),
        at(p, "provenance.contentHash"),
        ValidationCode.ContentHashMismatch,
        "provenance.contentHash must be the SHA-256 of text"
      ) ++
      ids(at(p, "evidenceIds"), c.evidenceIds, EvidenceId.validate) ++
      distinct(at(p, "evidenceIds"), c.evidenceIds) ++
      consistent(
        c.verificationStatus != VerificationStatus.Verified || c.evidenceIds.nonEmpty,
        at(p, "evidenceIds"),
        "a VERIFIED claim must cite at least one evidence ID"
      ) ++
      consistent(
        c.verificationStatus == VerificationStatus.Verified || c.uncertainty.nonEmpty,
        at(p, "uncertainty"),
        "a PARTIALLY_SUPPORTED, UNSUPPORTED, or CONFLICTING claim must state its uncertainty"
      ) ++
      nonBlankOpt(at(p, "uncertainty"), c.uncertainty)

  given Validator[AnswerResponse] = (r, p) =>
    val claimV    = summon[Validator[AnswerClaim]]
    val claimIds  = r.claims.map(_.claimId).toSet
    val evidence  = r.evidenceIds.toSet
    val claimErrs = r.claims.zipWithIndex.flatMap { (c, i) =>
      val cp = at(p, s"claims[$i]")
      claimV.errors(c, cp) ++
        consistent(
          c.evidenceIds.forall(evidence.contains),
          at(cp, "evidenceIds"),
          "every claim evidence ID must be listed in the response evidenceIds"
        )
    }
    val rowErrs = r.researchers.zipWithIndex.flatMap { (s, i) =>
      val sp = at(p, s"researchers[$i]")
      id(at(sp, "researcherId"), s.researcherId, ResearcherId.validate) ++
        nonBlank(at(sp, "displayName"), s.displayName) ++
        nonNegative(at(sp, "publicationCount"), s.publicationCount) ++
        nonNegative(at(sp, "distinctCoauthorCount"), s.distinctCoauthorCount) ++
        nonNegative(at(sp, "maximumCoauthorsOnOnePaper"), s.maximumCoauthorsOnOnePaper) ++
        finiteNonNegative(at(sp, "weightedDegree"), s.weightedDegree) ++
        finiteNonNegative(at(sp, "averageCoauthorsPerPaper"), s.averageCoauthorsPerPaper) ++
        ids(at(sp, "maximumTeamWorkIds"), s.maximumTeamWorkIds, WorkId.validate) ++
        nonBlank(at(sp, "componentId"), s.componentId) ++
        consistent(
          s.claimIds.forall(claimIds.contains),
          at(sp, "claimIds"),
          "every researcher claim ID must name a claim in claims"
        )
    }
    schema(p, RecordKind.AnswerResponse, r.schemaVersion) ++
      provenance(p, r.provenance, r.schemaVersion, requireHash = true) ++
      nonBlank(at(p, "queryId"), r.queryId) ++
      nonBlank(at(p, "summary"), r.summary) ++
      r.provenance.contentHash.fold(ok)(h =>
        check(
          h == StableHash.contentHash(r.summary),
          at(p, "provenance.contentHash"),
          ValidationCode.ContentHashMismatch,
          "provenance.contentHash must be the SHA-256 of summary"
        )
      ) ++
      window(at(p, "window"), r.window) ++
      distinct(at(p, "claims.claimId"), r.claims.map(_.claimId)) ++
      ids(at(p, "evidenceIds"), r.evidenceIds, EvidenceId.validate) ++
      distinct(at(p, "evidenceIds"), r.evidenceIds) ++ claimErrs ++ rowErrs

  given Validator[RunManifest] = (m, p) =>
    schema(p, RecordKind.RunManifest, m.schemaVersion) ++
      nonBlank(at(p, "jobName"), m.jobName) ++
      nonBlank(at(p, "codeVersion"), m.codeVersion) ++
      nonBlank(at(p, "nonce"), m.nonce) ++
      check(
        m.configVersion >= 1,
        at(p, "configVersion"),
        ValidationCode.OutOfRange,
        "configVersion must be >= 1"
      ) ++
      m.inputs.zipWithIndex.flatMap((s, i) => nonBlank(at(p, s"inputs[$i]"), s))

  // Phase 4 additions.

  private def year(path: String, y: Option[Int]): Errs =
    y.fold(ok)(v => check(v >= 0, path, ValidationCode.OutOfRange, s"$path must be >= 0, was $v"))

  given Validator[MentionTeam] = (t, p) =>
    val n           = t.mentionIds.size
    val positionErr = t.mentionIds.zipWithIndex.flatMap { (m, i) =>
      val mp = at(p, s"mentionIds[$i]")
      val v  = id(mp, m, AuthorMentionId.validate)
      if v.nonEmpty then v else mentionAt(mp, m, t.provenance, i)
    }
    val expansionErr = t.pairExpansion match
      case PairExpansion.NotApplicable =>
        consistent(n < 2, at(p, "pairExpansion"), "NOT_APPLICABLE needs a team of fewer than 2")
      case PairExpansion.Full =>
        consistent(n >= 2, at(p, "pairExpansion"), "FULL needs a team of at least 2")
    schema(p, RecordKind.MentionTeam, t.schemaVersion) ++
      provenance(p, t.provenance, t.schemaVersion) ++
      id(at(p, "workId"), t.workId, WorkId.validate) ++
      year(at(p, "year"), t.year) ++
      distinct(at(p, "mentionIds"), t.mentionIds) ++ positionErr ++
      consistent(
        t.teamSize == n,
        at(p, "teamSize"),
        s"teamSize ${t.teamSize} must equal mentionIds size $n"
      ) ++
      consistent(
        t.expectedPairCount == MentionTeam.pairCount(n),
        at(p, "expectedPairCount"),
        s"expectedPairCount ${t.expectedPairCount} must be n * (n - 1) / 2 = " +
          MentionTeam.pairCount(n)
      ) ++ expansionErr

  given Validator[AuthorPaperRecord] = (a, p) =>
    val mentionErrs =
      val v = id(at(p, "mentionId"), a.mentionId, AuthorMentionId.validate)
      if v.nonEmpty then v else mentionAt(at(p, "mentionId"), a.mentionId, a.provenance, a.position)
    schema(p, RecordKind.AuthorPaper, a.schemaVersion) ++
      provenance(p, a.provenance, a.schemaVersion) ++
      id(at(p, "workId"), a.workId, WorkId.validate) ++
      year(at(p, "year"), a.year) ++
      check(
        a.teamSize >= 1,
        at(p, "teamSize"),
        ValidationCode.OutOfRange,
        "teamSize must be >= 1"
      ) ++
      check(
        a.position >= 0 && a.position < a.teamSize,
        at(p, "position"),
        ValidationCode.OutOfRange,
        s"position must be in [0, teamSize), was ${a.position}"
      ) ++ mentionErrs

  given Validator[MentionPairCandidate] = (c, p) =>
    def positionErrs(field: String, pos: Int): Errs =
      check(
        pos >= 0 && pos < c.teamSize,
        at(p, field),
        ValidationCode.OutOfRange,
        s"$field must be in [0, teamSize), was $pos"
      )
    val pairErrs =
      orderedPair(p, "mentionA", "mentionB", c.mentionA, c.mentionB, AuthorMentionId.validate)
    val derivedErrs =
      if pairErrs.exists(_.code == ValidationCode.MalformedId) then ok
      else
        mentionAt(at(p, "mentionA"), c.mentionA, c.provenance, c.positionA) ++
          mentionAt(at(p, "mentionB"), c.mentionB, c.provenance, c.positionB)
    schema(p, RecordKind.MentionPairCandidate, c.schemaVersion) ++
      provenance(p, c.provenance, c.schemaVersion) ++
      pairErrs ++
      id(at(p, "workId"), c.workId, WorkId.validate) ++
      year(at(p, "year"), c.year) ++
      check(
        c.teamSize >= 2,
        at(p, "teamSize"),
        ValidationCode.OutOfRange,
        "teamSize must be >= 2"
      ) ++
      positionErrs("positionA", c.positionA) ++ positionErrs("positionB", c.positionB) ++
      check(
        c.positionA != c.positionB,
        at(p, "positionB"),
        ValidationCode.SelfPair,
        "positionA and positionB must differ"
      ) ++ derivedErrs

  given Validator[MatchCandidate] = (c, p) =>
    val featureErrs = c.features.toSeq.sortBy(_._1).flatMap { (k, v) =>
      nonBlank(at(p, "features"), k) ++
        check(
          !v.isNaN && !v.isInfinite,
          at(p, s"features.$k"),
          ValidationCode.OutOfRange,
          s"feature '$k' must be finite, was $v"
        )
    }
    val sortedKeys = c.blockKeys.sliding(2).forall {
      case Seq(x, y) => x.compareTo(y) < 0
      case _         => true
    }
    schema(p, RecordKind.MatchCandidate, c.schemaVersion) ++
      provenance(p, c.provenance, c.schemaVersion, requirePolicy = true) ++
      orderedPair(
        p,
        "leftId",
        "rightId",
        c.leftId,
        c.rightId,
        MatchCandidateId.subjectValidator(c.entityType)
      ) ++
      nonEmpty(at(p, "blockKeys"), c.blockKeys) ++
      c.blockKeys.zipWithIndex.flatMap((k, i) => nonBlank(at(p, s"blockKeys[$i]"), k)) ++
      check(
        sortedKeys,
        at(p, "blockKeys"),
        ValidationCode.Duplicate,
        "blockKeys must be distinct and in ordinal order"
      ) ++
      nonEmpty(at(p, "features"), c.features.toSeq) ++ featureErrs ++
      nonBlank(at(p, "featureSetVersion"), c.featureSetVersion) ++
      id(at(p, "candidateId"), c.candidateId, MatchCandidateId.validate) ++
      derivedId(
        at(p, "candidateId"),
        c.candidateId,
        MatchCandidateId.derive(
          c.entityType,
          c.leftId,
          c.rightId,
          c.featureSetVersion,
          c.provenance.policyVersion.getOrElse("")
        )
      )

  given Validator[IdentifierLink] = (l, p) =>
    val valueErrs = IdentifierNormalizer.normalize(l.kind, l.normalizedValue) match
      case Left(msg) =>
        Vector(ValidationError(at(p, "normalizedValue"), ValidationCode.MalformedId, msg))
      case Right(n) =>
        consistent(
          n == l.normalizedValue,
          at(p, "normalizedValue"),
          s"normalizedValue '${l.normalizedValue}' is not in normalized ${l.kind.wire} form: $n"
        )
    schema(p, RecordKind.IdentifierLink, l.schemaVersion) ++
      provenance(p, l.provenance, l.schemaVersion) ++
      id(at(p, "subjectId"), l.subjectId, IdentifierLinkId.subjectValidator(l.subjectType)) ++
      valueErrs ++
      nonBlank(at(p, "rawValue"), l.rawValue) ++
      id(at(p, "linkId"), l.linkId, IdentifierLinkId.validate) ++
      // A null input is reported above (MalformedId, MissingProvenanceField); hashing it would throw.
      (if Seq(l.subjectId, l.normalizedValue, l.provenance.sourceRecordId).contains(null) then ok
       else
         derivedId(
           at(p, "linkId"),
           l.linkId,
           Right(
             IdentifierLinkId.derive(
               l.subjectType,
               l.subjectId,
               l.kind,
               l.normalizedValue,
               l.provenance.sourceDataset,
               l.provenance.sourceRecordId,
               l.derivation
             )
           )
         ))

  given Validator[WorkTopicLink] = (l, p) =>
    val scoreErrs = l.score.fold(ok)(s =>
      check(
        !s.isNaN && !s.isInfinite && s >= 0.0 && s <= 1.0,
        at(p, "score"),
        ValidationCode.OutOfRange,
        s"score must be finite and in [0, 1], was $s"
      )
    )
    val policyErrs = l.provenance.policyVersion.filter(v => v != null && v.trim.nonEmpty) match
      case Some(v) =>
        PolicyVersion
          .validate(v)
          .fold(
            msg =>
              Vector(
                ValidationError(
                  at(p, "provenance.policyVersion"),
                  ValidationCode.MalformedValue,
                  msg
                )
              ),
            _ => ok
          )
      case None => ok // reported as MissingProvenanceField by provenance
    schema(p, RecordKind.WorkTopicLink, l.schemaVersion) ++
      provenance(p, l.provenance, l.schemaVersion, requirePolicy = true) ++ policyErrs ++
      id(at(p, "workId"), l.workId, WorkId.validate) ++
      id(at(p, "topicId"), l.topicId, NamespacedId.validate) ++
      scoreErrs ++
      id(at(p, "linkId"), l.linkId, WorkTopicLinkId.validate) ++
      // A null input is reported above (MalformedId, MissingProvenanceField); hashing it would throw.
      (if Seq(l.workId, l.topicId, l.provenance.sourceRecordId).contains(null) then ok
       else
         derivedId(
           at(p, "linkId"),
           l.linkId,
           Right(
             WorkTopicLinkId.derive(
               l.workId,
               l.topicId,
               l.provenance.sourceDataset,
               l.provenance.sourceRecordId
             )
           )
         ))

  private val ReasonCode = "^[A-Z][A-Z0-9_]*$".r

  /**
   * The [[RejectRecord]] validator. It is built from the loaded `hadoop.rejects` configuration
   * (`ConfigLoader.loadHadoop(env).map(_.rejects)`), so the excerpt bound always comes from
   * configuration and never from a Scala literal; there is deliberately no unbounded given
   * instance. Bring it into scope with `given Validator[RejectRecord] = Validator.rejectRecord(c)`.
   */
  def rejectRecord(rejects: RejectConfig): Validator[RejectRecord] = (r, p) =>
    rejectBase(r, p) ++ excerptBound(at(p, "excerpt"), r.excerpt, rejects.maxExcerptChars)

  private def rejectBase(r: RejectRecord, p: String): Errs =
    val locator    = RejectId.locator(r.inputPath, r.sourceRecordId, r.byteOffset)
    val locatorErr = locator match
      case Left(msg) =>
        Vector(ValidationError(at(p, "sourceRecordId"), ValidationCode.MissingProvenanceField, msg))
      case Right(loc) =>
        consistent(
          r.provenance.sourceRecordId == loc,
          at(p, "provenance.sourceRecordId"),
          s"provenance.sourceRecordId must be the reject locator '$loc'"
        )
    schema(p, RecordKind.Reject, r.schemaVersion) ++
      provenance(p, r.provenance, r.schemaVersion, requireHash = true) ++
      nonBlank(at(p, "stage"), r.stage) ++
      (if r.reasonCode == null || r.reasonCode.trim.isEmpty then
         nonBlank(at(p, "reasonCode"), r.reasonCode)
       else
         check(
           ReasonCode.matches(r.reasonCode),
           at(p, "reasonCode"),
           ValidationCode.MalformedValue,
           s"reasonCode must match [A-Z][A-Z0-9_]*, was '${r.reasonCode}'"
         )) ++
      nonBlankOpt(at(p, "detail"), r.detail) ++
      nonBlank(at(p, "inputPath"), r.inputPath) ++
      nonBlankOpt(at(p, "sourceRecordId"), r.sourceRecordId) ++
      r.byteOffset.fold(ok)(o => nonNegative(at(p, "byteOffset"), o)) ++
      consistent(
        !r.excerptTruncated || r.excerpt.nonEmpty,
        at(p, "excerptTruncated"),
        "excerptTruncated needs an excerpt"
      ) ++
      r.excerpt.fold(ok)(e =>
        check(e.nonEmpty, at(p, "excerpt"), ValidationCode.BlankField, "excerpt must not be empty")
      ) ++ locatorErr ++
      id(at(p, "rejectId"), r.rejectId, RejectId.validate) ++
      locator.fold(
        _ => ok,
        loc =>
          // A null input is reported above; hashing it would throw.
          if Seq(r.stage, r.inputPath, r.reasonCode, r.provenance.snapshot, r.provenance.runId)
              .contains(null)
          then ok
          else
            derivedId(
              at(p, "rejectId"),
              r.rejectId,
              Right(
                RejectId.derive(
                  r.stage,
                  r.provenance.sourceDataset,
                  r.provenance.snapshot,
                  r.provenance.runId,
                  r.inputPath,
                  r.byteOffset,
                  loc,
                  r.reasonCode
                )
              )
            )
      )
