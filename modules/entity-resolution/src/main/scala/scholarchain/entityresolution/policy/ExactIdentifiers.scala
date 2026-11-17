package scholarchain.entityresolution.policy

import java.util.Locale
import scholarchain.core.{
  ArxivId,
  AuthorMention,
  Doi,
  MatchEntityType,
  OpenAlexId,
  Orcid,
  SourceType,
  WorkRecord
}
import scholarchain.entityresolution.{ResearcherFeatures, WorkFeatures}

/**
 * Authoritative identifier kinds used by the exact-ID path. Semantic Scholar IDs are excluded
 * (Phase 3 ruling): no kind exists for them, and an `s2:` or any other unknown namespace on a
 * mention is ignored, never compared.
 */
enum ExactIdKind(val wire: String):
  case Doi            extends ExactIdKind("DOI")
  case Arxiv          extends ExactIdKind("ARXIV")
  case Orcid          extends ExactIdKind("ORCID")
  case OpenAlexAuthor extends ExactIdKind("OPENALEX_AUTHOR")
  case OpenAlexWork   extends ExactIdKind("OPENALEX_WORK")
  case RepositoryUrl  extends ExactIdKind("REPOSITORY_URL")

/**
 * What the authoritative identifiers of a pair say.
 *
 * @param shared
 *   identifier codes (an [[ExactIdKind]] wire string, or [[ExactIdentifiers.AnyResearcherId]]) for
 *   which both sides hold a value and at least one value is shared
 * @param conflicting
 *   codes for which both sides hold values of that kind and none is shared: a disagreement between
 *   two records, which is evidence that they are different entities
 * @param internal
 *   codes of single-valued kinds for which one record by itself holds two or more distinct values
 *   (for example one author mention carrying two ORCIDs): a contradiction within one entity
 */
final case class ExactIdEvidence(
    shared: Vector[String],
    conflicting: Vector[String],
    internal: Vector[String] = Vector.empty
):
  def hasShared: Boolean   = shared.nonEmpty
  def hasConflict: Boolean = conflicting.nonEmpty
  def hasInternal: Boolean = internal.nonEmpty

object ExactIdEvidence:
  val Empty: ExactIdEvidence = ExactIdEvidence(Vector.empty, Vector.empty)

/**
 * Exact identifier normalization and comparison. Normalizers reuse the `core` identifier contracts
 * (DOI resolver and `doi:` prefixes, arXiv versions, the ORCID checksum, OpenAlex URL forms), so a
 * value is compared only in its normalized form. A value that fails normalization is dropped and
 * never compared: a malformed identifier is not evidence.
 */
object ExactIdentifiers:

  /** Code for "a shared source researcher ID of any namespace" from the `rft-v2` features. */
  val AnyResearcherId: String = "RESEARCHER_ID"

  /**
   * Repository URL normalization: trim; lower-case; strip `http://` or `https://`, a leading
   * `www.`, a query, a fragment, trailing slashes, and a trailing `.git`. The result must be
   * `<host>/<path>` where the host holds a dot and the path is non-empty, for example
   * `https://GitHub.com/Org/Repo.git` gives `github.com/org/repo`.
   */
  def normalizeRepositoryUrl(raw: String): Either[String, String] =
    if raw == null then Left("null repository URL")
    else
      val lower    = raw.trim.toLowerCase(Locale.ROOT)
      val noScheme =
        Seq("https://", "http://").find(lower.startsWith).fold(lower)(p => lower.drop(p.length))
      val noWww     = if noScheme.startsWith("www.") then noScheme.drop(4) else noScheme
      val noQuery   = noWww.takeWhile(c => c != '?' && c != '#')
      val noSlashes = noQuery.reverse.dropWhile(_ == '/').reverse
      val bare      = if noSlashes.endsWith(".git") then noSlashes.dropRight(4) else noSlashes
      val slash     = bare.indexOf('/')
      if bare.exists(Character.isWhitespace) then Left(s"malformed repository URL '$raw'")
      else if slash <= 0 || slash == bare.length - 1 then
        Left(s"malformed repository URL '$raw': expected <host>/<path>")
      else if !bare.take(slash).contains('.') then
        Left(s"malformed repository URL '$raw': host has no dot")
      else Right(bare)

  def normalize(kind: ExactIdKind, raw: String): Either[String, String] =
    if raw == null then Left(s"null ${kind.wire} value")
    else
      kind match
        case ExactIdKind.Doi            => Doi.normalize(raw)
        case ExactIdKind.Arxiv          => ArxivId.normalize(raw)
        case ExactIdKind.Orcid          => Orcid.normalize(raw)
        case ExactIdKind.OpenAlexAuthor => OpenAlexId.normalize(raw, 'A')
        case ExactIdKind.OpenAlexWork   => OpenAlexId.normalize(raw, 'W')
        case ExactIdKind.RepositoryUrl  => normalizeRepositoryUrl(raw)

  type IdSets = Map[ExactIdKind, Set[String]]

  private def add(m: IdSets, kind: ExactIdKind, raw: String): IdSets =
    normalize(kind, raw) match
      case Right(v) => m.updated(kind, m.getOrElse(kind, Set.empty) + v)
      case Left(_)  => m

  /**
   * Identifiers of an author mention from its namespaced `sourceResearcherIds`: `orcid:` values and
   * `openalex:A` values. Every other namespace is ignored.
   */
  def ofMention(m: AuthorMention): IdSets =
    Option(m)
      .flatMap(x => Option(x.sourceResearcherIds))
      .getOrElse(Vector.empty)
      .filter(_ != null)
      .map(_.trim)
      .foldLeft(Map.empty: IdSets) { (acc, id) =>
        if id.startsWith("orcid:") then add(acc, ExactIdKind.Orcid, id.drop(6))
        else if id.startsWith("openalex:A") then add(acc, ExactIdKind.OpenAlexAuthor, id.drop(9))
        else acc
      }

  /**
   * Identifiers of a work: its DOI and arXiv ID, the OpenAlex work ID of an OpenAlex record, and
   * any repository URLs the caller supplies (no `core` record carries one today).
   */
  def ofWork(w: WorkRecord, repositoryUrls: Seq[String] = Seq.empty): IdSets =
    if w == null then Map.empty
    else
      val withDoi =
        Option(w.doi).flatten.fold(Map.empty: IdSets)(add(Map.empty, ExactIdKind.Doi, _))
      val withArxiv = Option(w.arxivId).flatten.fold(withDoi)(add(withDoi, ExactIdKind.Arxiv, _))
      val withOa    =
        if w.source == SourceType.OpenAlex && w.sourceRecordId != null then
          add(withArxiv, ExactIdKind.OpenAlexWork, w.sourceRecordId)
        else withArxiv
      repositoryUrls.foldLeft(withOa)((acc, u) => add(acc, ExactIdKind.RepositoryUrl, u))

  /**
   * Kinds of which one author mention can hold at most one value: one author position is one
   * person, who has one ORCID iD and one OpenAlex author ID.
   */
  val SingleValued: Vector[ExactIdKind] = Vector(ExactIdKind.Orcid, ExactIdKind.OpenAlexAuthor)

  /**
   * The single-valued kinds for which one mention's identifier set holds two or more distinct
   * normalized values, in [[ExactIdKind]] order. A non-empty result is an internal contradiction.
   */
  def internalContradictions(ids: IdSets): Vector[ExactIdKind] =
    SingleValued.filter(k => ids.getOrElse(k, Set.empty).size > 1)

  /** Compare two identifier sets kind by kind, in [[ExactIdKind]] order. */
  def compare(a: IdSets, b: IdSets): ExactIdEvidence =
    val kinds = ExactIdKind.values.toVector.filter(k =>
      a.getOrElse(k, Set.empty).nonEmpty && b.getOrElse(k, Set.empty).nonEmpty
    )
    val (shared, conflicting) =
      kinds.partition(k => (a(k) intersect b(k)).nonEmpty)
    ExactIdEvidence(shared.map(_.wire), conflicting.map(_.wire))

  /**
   * Exact-ID evidence from the deterministic candidate features and the supplementary features, so
   * a candidate written by the Hadoop stage can be decided without re-reading its source records.
   *
   *   - researchers (`rft-v2`): `id.shared_researcher_id_count > 0` is shared [[AnyResearcherId]];
   *     `id.orcid_conflict` and `id.openalex_author_conflict` are conflicts.
   *   - works (`wft-v2`): `id.doi_equal` and `id.arxiv_equal` are shared; `id.doi_conflict` and
   *     `id.arxiv_conflict` are conflicts.
   *   - internal contradictions of researchers: see [[internalFromSupplementary]].
   *   - a `WorkRecord` holds one DOI and one arXiv ID, so a work cannot contradict itself.
   */
  def fromFeatures(
      entityType: MatchEntityType,
      f: Map[String, Double],
      supplementary: Map[String, Double]
  ): ExactIdEvidence =
    val base = fromFeatures(entityType, f)
    if entityType == MatchEntityType.Work then base
    else base.copy(internal = internalFromSupplementary(supplementary))

  private val InternalIndicators: Vector[(String, ExactIdKind)] = Vector(
    SupplementaryFeatures.InternalOrcidConflict    -> ExactIdKind.Orcid,
    SupplementaryFeatures.InternalOpenAlexConflict -> ExactIdKind.OpenAlexAuthor
  )

  /**
   * Internal-contradiction codes from the supplementary `sfx-v2` indicators.
   *
   * An absent indicator (the source mentions were not read) is no evidence of a contradiction.
   */
  def internalFromSupplementary(supplementary: Map[String, Double]): Vector[String] =
    InternalIndicators.filter(p => supplementary.getOrElse(p._1, 0.0) > 0.0).map(_._2.wire)

  /**
   * Pair evidence from the Hadoop features only, without the `sfx-v2` internal-contradiction
   * indicators (see the three-argument form).
   */
  def fromFeatures(entityType: MatchEntityType, f: Map[String, Double]): ExactIdEvidence =
    def on(name: String): Boolean = f.getOrElse(name, 0.0) > 0.0
    entityType match
      case MatchEntityType.AuthorMention =>
        ExactIdEvidence(
          if on(ResearcherFeatures.SharedResearcherIds) then Vector(AnyResearcherId)
          else Vector.empty,
          Vector(
            Option.when(on(ResearcherFeatures.OrcidConflict))(ExactIdKind.Orcid.wire),
            Option.when(on(ResearcherFeatures.OpenAlexConflict))(ExactIdKind.OpenAlexAuthor.wire)
          ).flatten
        )
      case MatchEntityType.Work =>
        ExactIdEvidence(
          Vector(
            Option.when(on(WorkFeatures.DoiEqual))(ExactIdKind.Doi.wire),
            Option.when(on(WorkFeatures.ArxivEqual))(ExactIdKind.Arxiv.wire)
          ).flatten,
          Vector(
            Option.when(on(WorkFeatures.DoiConflict))(ExactIdKind.Doi.wire),
            Option.when(on(WorkFeatures.ArxivConflict))(ExactIdKind.Arxiv.wire)
          ).flatten
        )
