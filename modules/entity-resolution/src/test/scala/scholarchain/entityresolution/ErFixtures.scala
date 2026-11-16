package scholarchain.entityresolution

import scholarchain.core.*

/** Builders for author mentions and works. Mention and work IDs follow the core derivations. */
object ErFixtures:
  val RunIdV: String = "run-d4b6708729fed006cdaf7665682d2c8f"

  def prov(source: SourceType, recordId: String, schema: String): Provenance =
    Provenance(source, "2026-11-01", recordId, RunIdV, None, None, schema)

  def mention(
      source: SourceType,
      recordId: String,
      position: Int,
      rawName: String,
      workId: String = "doi:10.1234/example",
      researcherIds: Vector[String] = Vector.empty,
      affiliations: Vector[String] = Vector.empty,
      normalizedName: String = "" // blank, so tests never hit the fallback by accident
  ): AuthorMention =
    AuthorMention(
      RecordKind.AuthorMention.current,
      AuthorMentionId.derive(source, recordId, position),
      workId,
      position,
      rawName,
      normalizedName,
      researcherIds,
      affiliations,
      prov(source, recordId, RecordKind.AuthorMention.current)
    )

  def work(
      source: SourceType,
      recordId: String,
      title: String,
      year: Option[Int],
      venueId: Option[String] = None,
      doi: Option[String] = None,
      arxivId: Option[String] = None,
      authorNames: Vector[String] = Vector.empty,
      normalizedTitle: String = "" // blank, so tests never hit the fallback by accident
  ): WorkRecord =
    val workId  = WorkId.derive(source, recordId, doi, arxivId).fold(e => sys.error(e), identity)
    val authors = authorNames.zipWithIndex.map { (n, i) =>
      mention(source, recordId, i, n, workId = workId)
    }
    WorkRecord(
      RecordKind.Work.current,
      workId,
      source,
      recordId,
      title,
      normalizedTitle,
      year,
      venueId,
      doi,
      arxivId,
      authors,
      None,
      prov(source, recordId, RecordKind.Work.current)
    )
