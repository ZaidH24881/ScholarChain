package scholarchain.hadoop.identifiers

import scholarchain.core.*
import scholarchain.hadoop.*

/**
 * Identifier-link consolidation (J03), as pure functions over the values of one reduce key.
 *
 * Same-record duplicates (carry-over item 1, rulings-05 item 2): observations with one `il:` ID
 * differ at most in `rawValue`. Exactly one link per ID is emitted, carrying the ordinally smallest
 * `rawValue`; every other observation is a collapsed duplicate and is counted. The choice depends
 * only on the set of observations, never on their arrival order.
 */
object IdentifierConsolidation:

  /** Kinds a subject may carry at most one value of. A second value is a conflict. */
  def singleValued(subject: LinkSubjectType, kind: IdentifierKind): Boolean =
    (subject, kind) match
      case (
            LinkSubjectType.Work,
            IdentifierKind.Doi | IdentifierKind.Arxiv | IdentifierKind.DblpKey |
            IdentifierKind.OpenAlexWork
          ) =>
        true
      case (
            LinkSubjectType.AuthorMention,
            IdentifierKind.Orcid | IdentifierKind.OpenAlexAuthor | IdentifierKind.DblpPerson
          ) =>
        true
      case (
            LinkSubjectType.ResearcherProfile,
            IdentifierKind.Orcid | IdentifierKind.OpenAlexAuthor
          ) =>
        true
      case (
            LinkSubjectType.Institution,
            IdentifierKind.Ror | IdentifierKind.Grid | IdentifierKind.OpenAlexInstitution |
            IdentifierKind.Ringgold
          ) =>
        true
      case _ => false

  /**
   * Collapse the observations of one link ID. Returns the emitted link and the number of collapsed
   * duplicates (`observations - 1`).
   */
  def collapse(observations: Seq[IdentifierLink]): (IdentifierLink, Int) =
    require(observations.nonEmpty, "collapse needs at least one observation")
    val ids = observations.map(_.linkId).distinct
    require(ids.size == 1, s"observations of different link IDs: ${ids.mkString(", ")}")
    val chosen = observations.minBy(l => (l.rawValue, Codec.encode(l)))(using
      Ordering.Tuple2(Ordering.String, Ordering.String)
    )
    (chosen, observations.size - 1)

  /** The join-key record for one join key: distinct subjects, sorted. */
  def joinKey(links: Seq[IdentifierLink]): IdentifierJoinKey =
    require(links.nonEmpty, "a join key needs at least one link")
    val subjects = links
      .map(l => JoinSubject(l.subjectType, l.subjectId, l.provenance.sourceDataset, l.linkId))
      .distinct
      .sortBy(s => (s.subjectType.wire, s.subjectId, s.sourceDataset.wire, s.linkId))
    val distinctSubjects = subjects.map(s => (s.subjectType, s.subjectId)).distinct.size
    IdentifierJoinKey(
      InternalSchemas.IdentifierJoinKey,
      links.head.joinKey,
      links.head.kind,
      distinctSubjects,
      subjects.toVector
    )

  /** A conflict when a single-valued kind has more than one distinct value on one subject. */
  def conflict(links: Seq[IdentifierLink]): Option[IdentifierConflict] =
    links.headOption.flatMap { h =>
      val values = links.map(_.normalizedValue).distinct.sorted
      if values.size > 1 && singleValued(h.subjectType, h.kind) then
        Some(
          IdentifierConflict(
            InternalSchemas.IdentifierConflict,
            h.subjectType,
            h.subjectId,
            h.kind,
            values.toVector,
            links.map(_.linkId).distinct.sorted.toVector
          )
        )
      else None
    }

  /** Map-output keys of one observation: by link ID, by join key, by subject and kind. */
  def keysOf(l: IdentifierLink): Vector[String] =
    Vector(
      s"L\t${l.linkId}",
      s"J\t${l.joinKey}",
      s"S\t${l.subjectType.wire}\t${l.subjectId}\t${l.kind.wire}"
    )
