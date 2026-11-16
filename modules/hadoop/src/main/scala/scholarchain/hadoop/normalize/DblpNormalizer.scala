package scholarchain.hadoop.normalize

import java.util.Locale
import scholarchain.core.*
import scholarchain.hadoop.*
import scholarchain.hadoop.dblp.DblpRecord

/** How an `ee` link was classified. */
enum EeLink:
  /** A DOI resolver link (`https://doi.org/...`, `http://dx.doi.org/...`). */
  case ResolverDoi(url: String, doi: String)

  /** An arXiv abstract link (`https://arxiv.org/abs/...`). */
  case Arxiv(url: String, id: String)

  /** A DOI embedded in another URL, for example a publisher landing page: a weaker signal. */
  case EmbeddedDoi(url: String, doi: String)

  case Other(url: String)

object EeLink:
  private val Resolvers =
    Seq("https://doi.org/", "http://doi.org/", "https://dx.doi.org/", "http://dx.doi.org/")
  private val ArxivAbs = Seq("https://arxiv.org/abs/", "http://arxiv.org/abs/")
  private val Embedded = "(10\\.[0-9]{4,9}/[^\\s?#&]+)".r

  def classify(url: String): EeLink =
    val lower = url.trim.toLowerCase(Locale.ROOT)
    if Resolvers.exists(lower.startsWith) then
      Doi.normalize(url).fold(_ => Other(url), d => ResolverDoi(url, d))
    else if ArxivAbs.exists(lower.startsWith) then
      ArxivId.normalize(url).fold(_ => Other(url), a => Arxiv(url, a))
    else
      Embedded.findFirstIn(url).flatMap(d => Doi.normalize(d).toOption) match
        case Some(d) => EmbeddedDoi(url, d)
        case None    => Other(url)

/**
 * Normalizes one parsed DBLP record (`datasets/schemas/dblp.md`) into a work, its author mentions,
 * identifier observations, and a venue.
 *
 *   - Work ID: `doi:` of the smallest resolver DOI in `ee`, else `arxiv:` of an arXiv `ee`, else
 *     `dblp:<key>` (`WorkId.derive`). A DOI found only inside another URL is never used as the work
 *     ID; it becomes a `URL_DERIVED` link, because such DOIs can point at a different item.
 *   - Venue ID: `dblp-venue:<key without its last segment>` (for example `dblp-venue:conf/sigmod`);
 *     the venue name is `journal`, else `booktitle`; the venue type is the kind of venue the record
 *     type implies ([[DblpNormalizer.venueType]]), never the record type itself.
 *   - Mentions: one per `author` in byline order. `rawName` keeps the homonym number; the
 *     normalized name folds the name without it. A valid `orcid` attribute becomes `orcid:<iD>` in
 *     `sourceResearcherIds`; an invalid one is dropped and counted.
 *   - Links: `DBLP_KEY` and each `ee` DOI or arXiv ID on the work, `ISBN`s on the work, and
 *     `DBLP_PERSON` and `ORCID` on each mention.
 */
final class DblpNormalizer(settings: TaskSettings):
  private val b      = RecordBuilders(settings)
  private val source = SourceType.Dblp

  /** True for `www` person records (title `Home Page`), which are profiles, not works. */
  def isPersonRecord(r: DblpRecord): Boolean =
    r.recordType == "www" && r.title.exists(_.trim.equalsIgnoreCase("Home Page"))

  def normalize(r: DblpRecord, raw: RawInput): Normalized =
    val notes  = NoteBuffer()
    val result = r.key.map(_.trim).filter(_.nonEmpty) match
      case None =>
        Left(NormalizeFailure(RejectReason.MissingKey, "record has no key attribute", None))
      case Some(rawKey) =>
        DblpKey.normalize(rawKey) match
          case Left(msg)  => Left(NormalizeFailure(RejectReason.MalformedKey, msg, Some(rawKey)))
          case Right(key) => build(key, r, raw, notes)
    Normalized(result, notes.result)

  private def build(
      key: String,
      r: DblpRecord,
      raw: RawInput,
      notes: NoteBuffer
  ): Either[NormalizeFailure, SourceEnvelope] =
    val srcId = Some(key)
    val title = r.title.map(_.trim).filter(_.nonEmpty)
    val year  = r.year.map(_.trim).filter(_.nonEmpty) match
      case None    => Right(None)
      case Some(y) =>
        y.toIntOption
          .filter(_ >= 0)
          .map(v => Right(Some(v)))
          .getOrElse(
            Left(
              NormalizeFailure(
                RejectReason.MalformedYear,
                s"year '$y' is not a non-negative integer",
                srcId
              )
            )
          )
    title match
      case None =>
        Left(NormalizeFailure(RejectReason.MissingTitle, "record has no title", srcId))
      case Some(_) if b.normalizedTitle(title.get).isEmpty =>
        Left(NormalizeFailure(RejectReason.MissingTitle, "title has no letters or digits", srcId))
      case Some(t) =>
        year.flatMap { y =>
          authors(key, r, notes).flatMap { (inputs, mentionLinks) =>
            val ees    = r.ees.map(EeLink.classify)
            val dois   = ees.collect { case EeLink.ResolverDoi(_, d) => d }.distinct.sorted
            val arxivs = ees.collect { case EeLink.Arxiv(_, a) => a }.distinct.sorted
            if dois.size > 1 then notes.note(Notes.MultipleSourceDois)
            val venueId = s"dblp-venue:${key.split('/').init.mkString("/")}"
            if inputs.isEmpty then notes.note(Notes.WorkWithoutAuthors)
            b.work(
              source,
              key,
              t,
              y,
              Some(venueId),
              dois.headOption,
              arxivs.headOption,
              inputs,
              None
            ).map { w =>
              val workLinks = workLinksOf(key, w.workId, ees, r.isbns, notes)
              val links     = workLinks ++ mentionLinks(w)
              val venue     = r.journal
                .orElse(r.booktitle)
                .flatMap(n =>
                  b.venue(source, key, venueId, n, DblpNormalizer.venueType(r.recordType))
                )
              b.envelope(
                source,
                key,
                Some(w),
                links,
                venue.toVector,
                Vector.empty,
                Vector.empty,
                raw
              )
            }
          }
        }

  private def authors(
      key: String,
      r: DblpRecord,
      notes: NoteBuffer
  ): Either[NormalizeFailure, (Vector[AuthorInput], WorkRecord => Vector[IdentifierLink])] =
    val parsed = r.authors.zipWithIndex.map { (a, i) =>
      DblpPersonName.normalize(a.name) match
        case Left(msg) =>
          Left(NormalizeFailure(RejectReason.InvalidAuthorName, s"author $i: $msg", Some(key)))
        case Right(n) =>
          val folded = b.normalizedName(n.baseName)
          if folded.isEmpty then
            Left(
              NormalizeFailure(
                RejectReason.InvalidAuthorName,
                s"author $i has no letters or digits",
                Some(key)
              )
            )
          else
            val orcid = a.orcid.flatMap { o =>
              Orcid.normalize(o) match
                case Right(v) => Some(v)
                case Left(_)  =>
                  notes.note(Notes.MalformedIdentifier)
                  None
            }
            Right(
              (
                a,
                n,
                AuthorInput(a.name, folded, orcid.map(v => s"orcid:$v").toVector, Vector.empty),
                orcid
              )
            )
    }
    parsed.collectFirst { case Left(f) => f } match
      case Some(f) => Left(f)
      case None    =>
        val ok      = parsed.collect { case Right(x) => x }
        val linksOf = (w: WorkRecord) =>
          ok.zip(w.authors).flatMap { case ((a, n, _, orcid), m) =>
            val person = b.link(
              source,
              key,
              LinkSubjectType.AuthorMention,
              m.mentionId,
              IdentifierKind.DblpPerson,
              a.name,
              a.name,
              IdentifierDerivation.SourceField
            )
            val orcidLink = orcid.map(_ =>
              b.link(
                source,
                key,
                LinkSubjectType.AuthorMention,
                m.mentionId,
                IdentifierKind.Orcid,
                a.orcid.get,
                a.orcid.get,
                IdentifierDerivation.SourceField
              )
            )
            (person +: orcidLink.toVector).flatMap(_.toOption)
          }
        Right((ok.map(_._3), linksOf))

  private def workLinksOf(
      key: String,
      workId: String,
      ees: Vector[EeLink],
      isbns: Vector[String],
      notes: NoteBuffer
  ): Vector[IdentifierLink] =
    def mk(kind: IdentifierKind, rawValue: String, value: String, d: IdentifierDerivation) =
      b.link(source, key, LinkSubjectType.Work, workId, kind, rawValue, value, d) match
        case Right(l) => Some(l)
        case Left(_)  =>
          notes.note(Notes.MalformedIdentifier)
          None
    val keyLink = mk(IdentifierKind.DblpKey, key, key, IdentifierDerivation.SourceField)
    val eeLinks = ees.flatMap {
      case EeLink.ResolverDoi(url, _) =>
        mk(IdentifierKind.Doi, url, url, IdentifierDerivation.SourceField)
      case EeLink.Arxiv(url, _) =>
        mk(IdentifierKind.Arxiv, url, url, IdentifierDerivation.SourceField)
      case EeLink.EmbeddedDoi(url, doi) =>
        notes.note(Notes.UrlDerivedDoi)
        mk(IdentifierKind.Doi, url, doi, IdentifierDerivation.UrlDerived)
      case EeLink.Other(_) => None
    }
    val isbnLinks =
      isbns.flatMap(i => mk(IdentifierKind.Isbn, i, i, IdentifierDerivation.SourceField))
    keyLink.toVector ++ eeLinks ++ isbnLinks

object DblpNormalizer:
  /**
   * Venue type of the venue a DBLP record appeared in, by record type: `article` appears in a
   * `journal`; `inproceedings` and `proceedings` in a `conference` (proceedings); `incollection`
   * and `book` in a `book`. Other record types (theses, `www`, `data`) name no venue type.
   */
  def venueType(recordType: String): Option[String] =
    recordType match
      case "article"                       => Some("journal")
      case "inproceedings" | "proceedings" => Some("conference")
      case "incollection" | "book"         => Some("book")
      case _                               => None
