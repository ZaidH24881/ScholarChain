package scholarchain.core

// ---------------------------------------------------------------------------------------------
// Phase 6 additions (work order 04): identifiers and hashes of the Spark export contracts. Every
// function is pure and deterministic. Hashed IDs use `StableHash.idHash` like every other ID.
// ---------------------------------------------------------------------------------------------

/**
 * Anchored per-window graph-group ID: `<prefix><anchor researcher ID>`, where the anchor is the
 * smallest member researcher ID (ordinal `String.compareTo`). The ID always names a member, does
 * not depend on algorithm internals (such as which label won a propagation round), and is a valid
 * [[NamespacedId]]. It is unique only within one window of one run (the same ID in two windows may
 * name different member sets), so a group is keyed by `(window, id)` together with the run's
 * `provenance.policyVersion`.
 */
sealed abstract class AnchoredGroupId(val prefix: String, kind: String):

  /** The ID of a group with the given members: prefix + the smallest valid member ID. */
  def derive(memberResearcherIds: Iterable[String]): Either[String, String] =
    if memberResearcherIds.isEmpty then Left(s"a $kind ID needs at least one member")
    else
      val anchor = memberResearcherIds.min
      ResearcherId.validate(anchor).map(prefix + _)

  /** The anchor researcher ID of a well-formed ID. */
  def anchor(id: String): Either[String, String] = validate(id).map(_.drop(prefix.length))

  def validate(s: String): Either[String, String] =
    if s == null || !s.startsWith(prefix) then
      Left(s"malformed $kind ID '$s': expected $prefix<researcher ID>")
    else
      ResearcherId
        .validate(s.drop(prefix.length))
        .left
        .map(msg => s"malformed $kind ID '$s': $msg")
        .map(_ => s)

/**
 * Component ID: `component:` + the smallest member researcher ID (Spark job 4,
 * `ComponentAnalysis`).
 */
object ComponentId extends AnchoredGroupId("component:", "component")

/**
 * Community ID: `community:` + the smallest member researcher ID (Spark job 6,
 * `CommunityDetection`).
 */
object CommunityId extends AnchoredGroupId("community:", "community")

/**
 * Path result ID: `pr:` + idHash("scholarchain/path-result/v1", source, target, windowStart,
 * windowEnd, maxDepth, frontierCap, policyVersion).
 *
 * The pair is '''directed''': the search runs from `source` to `target`, and the stored path starts
 * at `source`. `(a, b)` and `(b, a)` are two results with two IDs, because the deterministic BFS
 * tie-break can return different shortest paths in the two directions. The search bounds are hashed
 * because a result is only a fact relative to them; the policy version is the record's
 * `provenance.policyVersion` (required). A self-pair (`source == target`) is allowed: it is the
 * length-0 path.
 */
object PathResultId:
  val Prefix: String = "pr:"
  val Domain: String = "scholarchain/path-result/v1"

  def derive(
      source: String,
      target: String,
      window: YearWindow,
      maxDepth: Int,
      frontierCap: Long,
      policyVersion: String
  ): Either[String, String] =
    for
      s <- ResearcherId.validate(source)
      t <- ResearcherId.validate(target)
    yield Prefix + StableHash.idHash(
      Domain,
      s,
      t,
      window.startYear.toString,
      window.endYear.toString,
      maxDepth.toString,
      frontierCap.toString,
      policyVersion
    )

  val validate: String => Either[String, String] =
    IdSupport.hashedValidator(Prefix, "path result ID")

/**
 * Semantic summary ID: `ss:` + idHash("scholarchain/semantic-summary/v1", summaryKind, <subject
 * count>, subjectId..., opt(window), templateVersion), where `opt(None) = "0"` and
 * `opt(Some(w)) = "1", startYear, endYear` (as in [[WorkContentHash]]).
 *
 * Subject order is significant and is hashed as given (for `COLLABORATION_PATH`: source, then
 * target). The ID names the subject, window, and template, not the text: a re-render of the same
 * subject under the same template keeps its ID (so a vector index upsert replaces the old vector),
 * and the text is identified by `contentHash`. The run's policy version is deliberately not hashed;
 * it is in `provenance.policyVersion`.
 */
object SemanticSummaryId:
  val Prefix: String = "ss:"
  val Domain: String = "scholarchain/semantic-summary/v1"

  def derive(
      kind: SummaryKind,
      subjectIds: Seq[String],
      window: Option[YearWindow],
      templateVersion: String
  ): String =
    val windowParts =
      window.fold(Seq("0"))(w => Seq("1", w.startYear.toString, w.endYear.toString))
    val parts =
      Seq(kind.wire, subjectIds.size.toString) ++ subjectIds ++ windowParts ++ Seq(templateVersion)
    Prefix + StableHash.idHash(Domain, parts*)

  val validate: String => Either[String, String] =
    IdSupport.hashedValidator(Prefix, "semantic summary ID")

/**
 * Load manifest ID: `lm:` + idHash("scholarchain/load-manifest/v1", target, runId, runManifestHash,
 * policyVersion). One manifest per target store and producing run; re-exporting the same run gives
 * the same ID, so a loader can treat a manifest load as idempotent.
 */
object LoadManifestId:
  val Prefix: String = "lm:"
  val Domain: String = "scholarchain/load-manifest/v1"

  def derive(
      target: LoadTarget,
      runId: String,
      runManifestHash: String,
      policyVersion: String
  ): String =
    Prefix + StableHash.idHash(Domain, target.wire, runId, runManifestHash, policyVersion)

  val validate: String => Either[String, String] =
    IdSupport.hashedValidator(Prefix, "load manifest ID")

/**
 * Run manifest hash: `StableHash.contentHash(Json.encode(manifest))`, the SHA-256 of the compact
 * JSON wire encoding (fields in declaration order, map keys sorted, so equal manifests always give
 * one hash). A change of the run-manifest wire format changes this hash; that needs a schema
 * version bump anyway.
 */
object RunManifestHash:
  def compute(manifest: RunManifest): String = StableHash.contentHash(Json.encode(manifest))

/**
 * Content hash of one exported table: `"sha256:" + hex(SHA-256(encode(parts)))` with `parts =
 * ["scholarchain/table-content/v1", <file count>, fileHash...]`, the file hashes (each the
 * `StableHash.contentHash` of one data file's bytes) sorted in ordinal order. The hash therefore
 * does not depend on listing order; duplicates are kept (two identical files count twice).
 *
 * This is a byte-level hash (`LoadManifestEntry.fileContentHash`). For Parquet it is
 * process-specific: footer metadata order varies between JVM processes, so equal rows can give
 * different file bytes. [[LogicalTableHash]] is the cross-run content hash.
 */
object TableContentHash:
  val Domain: String = "scholarchain/table-content/v1"

  def compute(fileHashes: Seq[String]): String =
    val sorted = fileHashes.sorted
    StableHash.ContentHashPrefix + StableHash.sha256Hex(
      StableHash.encode(Seq(Domain, sorted.size.toString) ++ sorted)
    )
