package scholarchain.hadoop.normalize

import scala.util.control.NonFatal
import scholarchain.core.*
import scholarchain.hadoop.*
import scholarchain.hadoop.normalize.JsonAccess.*

/**
 * Normalizes Crossref REST API work messages (`datasets/schemas/crossref.md`).
 *
 *   - Source record ID and work ID: the normalized `DOI` (`doi:<doi>`).
 *   - Title: `title[0]` with HTML entities decoded. Year: the first `date-parts` year of `issued`,
 *     else `published-print`, `published-online`, `published`.
 *   - Venue: `issn:<smallest valid ISSN>` named by `container-title[0]`; ISSNs and ISBNs are work
 *     links.
 *   - Mentions: `author[]` in order, named `given family` or `name`; a deposited `ORCID` becomes
 *     `orcid:<iD>`; affiliation IDs of type ROR become `ror:<id>` affiliations.
 *   - The `abstract` field is never read (ruling 6: abstracts are excluded at ingestion); its
 *     presence is only counted.
 */
final class CrossrefNormalizer(settings: TaskSettings):
  private val b      = RecordBuilders(settings)
  private val source = SourceType.Crossref

  private def year(v: ujson.Value): Option[Int] =
    Seq("issued", "published-print", "published-online", "published").view
      .flatMap(k => obj(v, k))
      .flatMap(d =>
        arr(d, "date-parts").headOption.flatMap(_.arrOpt).flatMap(_.headOption).flatMap(_.numOpt)
      )
      .map(_.toInt)
      .find(_ >= 0)

  def normalize(raw: RawInput): Normalized =
    val notes  = NoteBuffer()
    val parsed =
      try
        val v = ujson.read(raw.text)
        if v.objOpt.isEmpty then
          Left(NormalizeFailure(RejectReason.UnsupportedRecord, "line is not a JSON object", None))
        else Right(v)
      catch
        case NonFatal(e) =>
          Left(NormalizeFailure(RejectReason.MalformedJson, s"invalid JSON: ${e.getMessage}", None))
    val result = parsed.flatMap { v =>
      str(v, "DOI") match
        case None => Left(NormalizeFailure(RejectReason.MissingKey, "message has no DOI", None))
        case Some(rawDoi) =>
          Doi.normalize(rawDoi) match
            case Left(msg)  => Left(NormalizeFailure(RejectReason.MalformedKey, msg, Some(rawDoi)))
            case Right(doi) => work(v, rawDoi, doi, raw, notes)
    }
    Normalized(result, notes.result)

  private def work(
      v: ujson.Value,
      rawDoi: String,
      doi: String,
      raw: RawInput,
      notes: NoteBuffer
  ): Either[NormalizeFailure, SourceEnvelope] =
    if v.obj.contains("abstract") then notes.note(Notes.AbstractDropped)
    val srcId = Some(doi)
    strings(v, "title").headOption.map(Html.unescape) match
      case None => Left(NormalizeFailure(RejectReason.MissingTitle, "message has no title", srcId))
      case Some(t) if b.normalizedTitle(t).isEmpty =>
        Left(NormalizeFailure(RejectReason.MissingTitle, "title has no letters or digits", srcId))
      case Some(t) =>
        def keep(e: Either[String, IdentifierLink]): Option[IdentifierLink] =
          e match
            case Right(l) => Some(l)
            case Left(_)  =>
              notes.note(Notes.MalformedIdentifier)
              None
        val issns      = strings(v, "ISSN")
        val validIssns = issns.flatMap(i => Issn.normalize(i).toOption).distinct.sorted
        val venueId    = validIssns.headOption.map(i => s"issn:$i")
        val authors    = arr(v, "author").map { a =>
          val name =
            (str(a, "given").toVector ++ str(a, "family").toVector).mkString(" ").trim match
              case "" => str(a, "name").getOrElse("")
              case n  => n
          val orcidRaw = str(a, "ORCID")
          val orcid    = orcidRaw.flatMap { o =>
            ResearcherId.orcid(o) match
              case Right(id) => Some(id)
              case Left(_)   =>
                notes.note(Notes.MalformedIdentifier)
                None
          }
          val rors = arr(a, "affiliation").flatMap(af => arr(af, "id")).flatMap { id =>
            val tpe = str(id, "id-type").map(_.toUpperCase(java.util.Locale.ROOT))
            if tpe.contains("ROR") then
              str(id, "id").flatMap(r => Ror.normalize(r).toOption).map(r => s"ror:$r")
            else None
          }
          (
            name,
            orcidRaw.filter(_ => orcid.isDefined),
            AuthorInput(name, b.normalizedName(name), orcid.toVector, rors)
          )
        }
        authors.zipWithIndex.collectFirst {
          case ((n, _, in), i) if n.isEmpty || in.normalizedName.isEmpty => i
        } match
          case Some(i) =>
            Left(
              NormalizeFailure(
                RejectReason.InvalidAuthorName,
                s"author $i has no usable name",
                srcId
              )
            )
          case None =>
            if authors.isEmpty then notes.note(Notes.WorkWithoutAuthors)
            b.work(source, doi, t, year(v), venueId, Some(doi), None, authors.map(_._3), None).map {
              w =>
                val workLinks =
                  keep(
                    b.link(
                      source,
                      doi,
                      LinkSubjectType.Work,
                      w.workId,
                      IdentifierKind.Doi,
                      rawDoi,
                      rawDoi,
                      IdentifierDerivation.SourceField
                    )
                  ).toVector ++
                    issns.flatMap(i =>
                      keep(
                        b.link(
                          source,
                          doi,
                          LinkSubjectType.Work,
                          w.workId,
                          IdentifierKind.Issn,
                          i,
                          i,
                          IdentifierDerivation.SourceField
                        )
                      )
                    ) ++
                    strings(v, "ISBN").flatMap(i =>
                      keep(
                        b.link(
                          source,
                          doi,
                          LinkSubjectType.Work,
                          w.workId,
                          IdentifierKind.Isbn,
                          i,
                          i,
                          IdentifierDerivation.SourceField
                        )
                      )
                    )
                val mentionLinks = authors.zip(w.authors).flatMap { case ((_, orcidRaw, _), m) =>
                  orcidRaw.toVector.flatMap(o =>
                    keep(
                      b.link(
                        source,
                        doi,
                        LinkSubjectType.AuthorMention,
                        m.mentionId,
                        IdentifierKind.Orcid,
                        o,
                        o,
                        IdentifierDerivation.SourceField
                      )
                    )
                  )
                }
                val venue = for
                  id   <- venueId
                  name <- strings(v, "container-title").headOption.orElse(
                    strings(v, "short-container-title").headOption
                  )
                  ven <- b.venue(source, doi, id, Html.unescape(name), str(v, "type"))
                yield ven
                b.envelope(
                  source,
                  doi,
                  Some(w),
                  workLinks ++ mentionLinks,
                  venue.toVector,
                  Vector.empty,
                  Vector.empty,
                  raw
                )
            }
