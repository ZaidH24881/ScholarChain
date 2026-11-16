package scholarchain.hadoop.normalize

import scala.util.control.NonFatal
import scholarchain.core.*
import scholarchain.hadoop.*
import scholarchain.hadoop.normalize.JsonAccess.*

/** OpenAlex IDs of the entity kinds that core has no normalizer for (sources, topics). */
object OpenAlexEntity:
  private val Prefixes = Seq("https://openalex.org/", "http://openalex.org/")

  /** `https://openalex.org/S123` gives `S123` when the letter matches. */
  def bare(raw: String, letter: Char): Option[String] =
    val t = raw.trim
    val b = Prefixes
      .find(p => t.toLowerCase(java.util.Locale.ROOT).startsWith(p))
      .fold(t)(p => t.drop(p.length))
    val u = b.headOption.map(_.toUpper).fold("")(h => s"$h${b.drop(1)}")
    if u.length > 1 && u.head == letter && u.drop(1).forall(_.isDigit) then Some(u) else None

/**
 * Normalizes OpenAlex API work and author objects (`datasets/schemas/openalex.md`).
 *
 * Works: source record ID `W<digits>`; work ID by `WorkId.derive` (DOI first). Mentions follow
 * `authorships[]` order; `rawName` is `raw_author_name`, else `author.display_name`. Researcher
 * IDs: `openalex:A...` and validated `orcid:` from `author.orcid` and `raw_orcid`. Affiliations:
 * `openalex:I...` of `institutions[]`, each also an [[Institution]] with its ROR as a link. Venue:
 * `openalex:S...` of `primary_location.source` (ISSN-L as a venue link). Topics: `topics[]`. A
 * non-null `abstract_inverted_index` (retained in the raw zone, ruling 6) is referenced, not
 * copied. Only the identifier kinds of core are extracted; other `ids` entries (for example `mag`,
 * `pmid`) are ignored, and Semantic Scholar is excluded from the project.
 *
 * Authors: researcher profiles `openalex:A...` with `OPENALEX_AUTHOR`, `ORCID`, and
 * `OPENALEX_INSTITUTION` links, plus institutions from `affiliations[]` and
 * `last_known_institutions[]`.
 */
final class OpenAlexNormalizer(settings: TaskSettings):
  private val b      = RecordBuilders(settings)
  private val source = SourceType.OpenAlex

  private def parse(raw: RawInput): Either[NormalizeFailure, ujson.Value] =
    try
      val v = ujson.read(raw.text)
      if v.objOpt.isEmpty then
        Left(NormalizeFailure(RejectReason.UnsupportedRecord, "line is not a JSON object", None))
      else Right(v)
    catch
      case NonFatal(e) =>
        Left(NormalizeFailure(RejectReason.MalformedJson, s"invalid JSON: ${e.getMessage}", None))

  private def recordId(v: ujson.Value, letter: Char): Either[NormalizeFailure, String] =
    str(v, "id") match
      case None     => Left(NormalizeFailure(RejectReason.MissingKey, "object has no id", None))
      case Some(id) =>
        val kind =
          if letter == 'W' then IdentifierKind.OpenAlexWork else IdentifierKind.OpenAlexAuthor
        IdentifierNormalizer
          .normalize(kind, id)
          .left
          .map(msg => NormalizeFailure(RejectReason.MalformedKey, msg, Some(id)))

  private def orcidId(raw: Option[String], notes: NoteBuffer): Option[String] =
    raw.flatMap { o =>
      ResearcherId.orcid(o) match
        case Right(id) => Some(id)
        case Left(_)   =>
          notes.note(Notes.MalformedIdentifier)
          None
    }

  private def institutionsOf(
      srcId: String,
      insts: Vector[ujson.Value],
      notes: NoteBuffer
  ): (Vector[(String, String)], Vector[Institution], Vector[IdentifierLink]) =
    val parsed = insts.flatMap { i =>
      str(i, "id").flatMap { raw =>
        IdentifierNormalizer
          .normalize(IdentifierKind.OpenAlexInstitution, raw)
          .toOption
          .map((raw, _))
      } match
        case None =>
          notes.note(Notes.OrgWithoutId)
          None
        case Some((raw, bare)) =>
          val id   = s"openalex:$bare"
          val inst = str(i, "display_name").flatMap(n =>
            b.institution(source, srcId, id, n, str(i, "country_code"))
          )
          val self = b.link(
            source,
            srcId,
            LinkSubjectType.Institution,
            id,
            IdentifierKind.OpenAlexInstitution,
            raw,
            raw,
            IdentifierDerivation.SourceField
          )
          val ror = str(i, "ror").map(r =>
            b.link(
              source,
              srcId,
              LinkSubjectType.Institution,
              id,
              IdentifierKind.Ror,
              r,
              r,
              IdentifierDerivation.SourceField
            )
          )
          val links = (self +: ror.toVector).flatMap {
            case Right(l) => Some(l)
            case Left(_)  =>
              notes.note(Notes.MalformedIdentifier)
              None
          }
          Some(((raw, id), inst, links))
    }
    (parsed.map(_._1), parsed.flatMap(_._2), parsed.flatMap(_._3))

  def normalizeWork(raw: RawInput): Normalized =
    val notes  = NoteBuffer()
    val result = for
      v   <- parse(raw)
      w   <- recordId(v, 'W')
      env <- work(v, w, raw, notes)
    yield env
    Normalized(result, notes.result)

  private def work(
      v: ujson.Value,
      w: String,
      raw: RawInput,
      notes: NoteBuffer
  ): Either[NormalizeFailure, SourceEnvelope] =
    val srcId = Some(w)
    val title = str(v, "title").orElse(str(v, "display_name"))
    title match
      case None => Left(NormalizeFailure(RejectReason.MissingTitle, "work has no title", srcId))
      case Some(t) if b.normalizedTitle(t).isEmpty =>
        Left(NormalizeFailure(RejectReason.MissingTitle, "title has no letters or digits", srcId))
      case Some(t) =>
        val rawDoi = str(v, "doi")
        val doi    = rawDoi.flatMap { d =>
          Doi.normalize(d) match
            case Right(n) => Some(n)
            case Left(_)  =>
              notes.note(Notes.MalformedIdentifier)
              None
        }
        val sourceObj   = obj(v, "primary_location").flatMap(obj(_, "source"))
        val venueBare   = sourceObj.flatMap(s => str(s, "id")).flatMap(OpenAlexEntity.bare(_, 'S'))
        val venueId     = venueBare.map(s => s"openalex:$s")
        val authorships = arr(v, "authorships")
        val perAuthor   = authorships.map { a =>
          val author = obj(a, "author")
          val name   = str(a, "raw_author_name").orElse(author.flatMap(str(_, "display_name")))
          val aid    = author.flatMap(str(_, "id"))
          val oaId   = aid.flatMap(id => ResearcherId.openAlex(id).toOption)
          val orcids = (author.flatMap(str(_, "orcid")).toVector ++ str(a, "raw_orcid").toVector)
          val ids    = oaId.toVector ++ orcids.flatMap(o => orcidId(Some(o), notes))
          val (affIds, insts, instLinks) = institutionsOf(w, arr(a, "institutions"), notes)
          (
            name,
            aid,
            orcids,
            AuthorInput(
              name.getOrElse(""),
              name.map(b.normalizedName).getOrElse(""),
              ids,
              affIds.map(_._2)
            ),
            insts,
            instLinks
          )
        }
        perAuthor.zipWithIndex.collectFirst {
          case ((name, _, _, in, _, _), i) if name.isEmpty || in.normalizedName.isEmpty => i
        } match
          case Some(i) =>
            Left(
              NormalizeFailure(
                RejectReason.InvalidAuthorName,
                s"authorship $i has no usable name",
                srcId
              )
            )
          case None =>
            if perAuthor.isEmpty then notes.note(Notes.WorkWithoutAuthors)
            val abstractRef =
              obj(v, "abstract_inverted_index").map { _ =>
                notes.note(Notes.AbstractReferenced)
                s"openalex:$w#abstract_inverted_index"
              }
            b.work(
              source,
              w,
              t,
              int(v, "publication_year").filter(_ >= 0),
              venueId,
              doi,
              None,
              perAuthor.map(_._4),
              abstractRef
            ).map { work =>
              def keep(e: Either[String, IdentifierLink]): Option[IdentifierLink] =
                e match
                  case Right(l) => Some(l)
                  case Left(_)  =>
                    notes.note(Notes.MalformedIdentifier)
                    None
              val workLinks =
                keep(
                  b.link(
                    source,
                    w,
                    LinkSubjectType.Work,
                    work.workId,
                    IdentifierKind.OpenAlexWork,
                    str(v, "id").get,
                    str(v, "id").get,
                    IdentifierDerivation.SourceField
                  )
                ).toVector ++
                  rawDoi.flatMap(d =>
                    keep(
                      b.link(
                        source,
                        w,
                        LinkSubjectType.Work,
                        work.workId,
                        IdentifierKind.Doi,
                        d,
                        d,
                        IdentifierDerivation.SourceField
                      )
                    )
                  )
              val mentionLinks =
                perAuthor.zip(work.authors).flatMap { case ((_, aid, orcids, _, _, _), m) =>
                  aid.toVector.flatMap(id =>
                    keep(
                      b.link(
                        source,
                        w,
                        LinkSubjectType.AuthorMention,
                        m.mentionId,
                        IdentifierKind.OpenAlexAuthor,
                        id,
                        id,
                        IdentifierDerivation.SourceField
                      )
                    )
                  ) ++ orcids.flatMap(o =>
                    b.link(
                      source,
                      w,
                      LinkSubjectType.AuthorMention,
                      m.mentionId,
                      IdentifierKind.Orcid,
                      o,
                      o,
                      IdentifierDerivation.SourceField
                    ).toOption
                  )
                }
              val venue = for
                s    <- sourceObj
                id   <- venueId
                name <- str(s, "display_name")
                ven  <- b.venue(source, w, id, Html.unescape(name), str(s, "type"))
              yield ven
              val venueLinks = for
                s    <- sourceObj.toVector
                id   <- venueId.toVector
                issn <- str(s, "issn_l").toVector
                l    <- keep(
                  b.link(
                    source,
                    w,
                    LinkSubjectType.Venue,
                    id,
                    IdentifierKind.Issn,
                    issn,
                    issn,
                    IdentifierDerivation.SourceField
                  )
                ).toVector
              yield l
              val topics = arr(v, "topics").flatMap { t =>
                for
                  raw  <- str(t, "id")
                  bare <- OpenAlexEntity.bare(raw, 'T')
                  name <- str(t, "display_name")
                  top  <- b.topic(source, w, s"openalex:$bare", name)
                yield top
              }
              b.envelope(
                source,
                w,
                Some(work),
                workLinks ++ mentionLinks ++ perAuthor.flatMap(_._6) ++ venueLinks,
                venue.toVector,
                perAuthor.flatMap(_._5),
                topics,
                raw,
                topicLinksOf(w, work.workId, arr(v, "topics"), notes)
              )
            }

  /**
   * The work's topic assignments (`topics[]`) as [[WorkTopicLink]]s, independent of whether the
   * topic entity itself is kept (a topic without `display_name` still links). Each assignment with
   * an `id` of the form `T<digits>` gives one link to `openalex:T<digits>`; `score` is kept when it
   * is a number in [0, 1]. Drops are counted by reason ([[Notes]]): no `id`, a malformed `id`, or a
   * link that core validation refuses; an invalid score is dropped from the link and counted. Two
   * assignments of one topic on one record share a link ID and collapse into one (counted): the one
   * with the larger score is kept, a present score before none. Links keep the order of first
   * appearance.
   */
  private def topicLinksOf(
      w: String,
      workId: String,
      topics: Vector[ujson.Value],
      notes: NoteBuffer
  ): Vector[WorkTopicLink] =
    val parsed = topics.flatMap { t =>
      str(t, "id") match
        case None =>
          notes.note(Notes.TopicLinkMissingId)
          None
        case Some(raw) =>
          OpenAlexEntity.bare(raw, 'T') match
            case None =>
              notes.note(Notes.TopicLinkMalformedId)
              None
            case Some(bare) =>
              val score = obj(t, "score").flatMap { s =>
                val ok = s.numOpt.filter(d => !d.isNaN && !d.isInfinite && d >= 0.0 && d <= 1.0)
                if ok.isEmpty then notes.note(Notes.TopicScoreDropped)
                ok
              }
              val link = b.workTopicLink(source, w, workId, s"openalex:$bare", score)
              if link.isEmpty then notes.note(Notes.TopicLinkInvalid)
              link
    }
    val byId = parsed.groupBy(_.linkId)
    (1 to parsed.size - byId.size).foreach(_ => notes.note(Notes.TopicLinkDuplicate))
    val rank = Ordering.Option(Ordering.Double.TotalOrdering)
    parsed
      .map(_.linkId)
      .distinct
      .map(id => byId(id).reduceLeft((a, c) => if rank.gt(c.score, a.score) then c else a))

  def normalizeAuthor(raw: RawInput): Normalized =
    val notes  = NoteBuffer()
    val result = for
      v   <- parse(raw)
      a   <- recordId(v, 'A')
      env <- author(v, a, raw, notes)
    yield env
    Normalized(result, notes.result)

  private def author(
      v: ujson.Value,
      a: String,
      raw: RawInput,
      notes: NoteBuffer
  ): Either[NormalizeFailure, SourceEnvelope] =
    val profile                                                         = s"openalex:$a"
    def keep(e: Either[String, IdentifierLink]): Option[IdentifierLink] =
      e match
        case Right(l) => Some(l)
        case Left(_)  =>
          notes.note(Notes.MalformedIdentifier)
          None
    val rawId = str(v, "id").get
    val self  = keep(
      b.link(
        source,
        a,
        LinkSubjectType.ResearcherProfile,
        profile,
        IdentifierKind.OpenAlexAuthor,
        rawId,
        rawId,
        IdentifierDerivation.SourceField
      )
    )
    val orcids     = str(v, "orcid").toVector ++ obj(v, "ids").flatMap(str(_, "orcid")).toVector
    val orcidLinks = orcids.flatMap(o =>
      keep(
        b.link(
          source,
          a,
          LinkSubjectType.ResearcherProfile,
          profile,
          IdentifierKind.Orcid,
          o,
          o,
          IdentifierDerivation.SourceField
        )
      )
    )
    val instObjs =
      arr(v, "affiliations").flatMap(obj(_, "institution")) ++ arr(v, "last_known_institutions")
    val (instIds, insts, instLinks) = institutionsOf(a, instObjs, notes)
    val affLinks                    = instIds.flatMap { (rawInst, _) =>
      keep(
        b.link(
          source,
          a,
          LinkSubjectType.ResearcherProfile,
          profile,
          IdentifierKind.OpenAlexInstitution,
          rawInst,
          rawInst,
          IdentifierDerivation.SourceField
        )
      )
    }
    val links = self.toVector ++ orcidLinks ++ affLinks ++ instLinks
    RecordGate
      .admit(profile, Some(a))(using (s, p) => Checks.id(p, s, ResearcherId.validate))
      .map(_ => b.envelope(source, a, None, links, Vector.empty, insts, Vector.empty, raw))
