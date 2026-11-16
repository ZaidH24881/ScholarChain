package scholarchain.hadoop.normalize

import java.io.ByteArrayInputStream
import javax.xml.stream.{XMLInputFactory, XMLStreamConstants, XMLStreamException, XMLStreamReader}
import scala.util.control.NonFatal
import scholarchain.core.*
import scholarchain.hadoop.*

/**
 * The ORCID ingestion drops (`datasets/schemas/orcid.md`, "Ingestion drops"; rulings-03 ruling 5,
 * rulings-04 ruling 3), matched on namespace URI and local name, never on the prefix. Each element
 * is skipped with all its descendants before any field is read, so its content never reaches a
 * ScholarChain record. Institution addresses (`common:address` inside `common:organization`) are
 * kept (rulings-04 ruling 2).
 */
object OrcidDrops:
  val Email: String   = "http://www.orcid.org/ns/email"
  val Address: String = "http://www.orcid.org/ns/address"
  val History: String = "http://www.orcid.org/ns/history"

  val Elements: Set[(String, String)] = Set(
    (Email, "emails"),
    (Email, "email"),
    (Address, "addresses"),
    (Address, "address"),
    (History, "verified-email"),
    (History, "verified-primary-email")
  )

  def dropped(ns: String, local: String): Boolean =
    Elements.contains((Option(ns).getOrElse(""), local))

/** One organization of an affiliation summary. */
final case class OrcidOrganization(
    name: Option[String],
    country: Option[String],
    disambiguatedId: Option[String],
    disambiguationSource: Option[String]
)

/** The fields read from one ORCID record summary, after the ingestion drops. */
final case class OrcidSummary(
    orcidPath: Option[String],
    givenNames: Option[String],
    familyName: Option[String],
    selfDois: Vector[String],
    organizations: Vector[OrcidOrganization],
    droppedElements: Int
)

/**
 * Streaming reader of ORCID 3.0 record summaries. The drop filter runs inside the event loop: when
 * a dropped element starts, every event up to its matching end is skipped unread.
 */
object OrcidSummaryReader:
  private val Common   = "http://www.orcid.org/ns/common"
  private val Personal = "http://www.orcid.org/ns/personal-details"

  private val factory =
    val f = XMLInputFactory.newDefaultFactory()
    f.setProperty(XMLInputFactory.SUPPORT_DTD, false)
    f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
    f.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true)
    f

  private def skipSubtree(r: XMLStreamReader): Unit =
    var depth = 1
    while depth > 0 && r.hasNext do
      r.next() match
        case XMLStreamConstants.START_ELEMENT => depth += 1
        case XMLStreamConstants.END_ELEMENT   => depth -= 1
        case _                                => ()

  def read(bytes: Array[Byte]): Either[String, OrcidSummary] =
    val r =
      try factory.createXMLStreamReader(new ByteArrayInputStream(bytes))
      catch case e: XMLStreamException => return Left(s"XML error: ${e.getMessage}")
    try
      val stack                    = scala.collection.mutable.ArrayBuffer.empty[(String, String)]
      val text                     = new java.lang.StringBuilder()
      var path, givenNames, family = Option.empty[String]
      val dois                     = Vector.newBuilder[String]
      val orgs                     = Vector.newBuilder[OrcidOrganization]
      var dropped                  = 0
      // External ID under construction.
      var extType, extValue, extRel = Option.empty[String]
      // Organization under construction.
      var inOrg                                    = false
      var orgName, orgCountry, orgId, orgSource    = Option.empty[String]
      def parent(n: Int): Option[(String, String)] = stack.lift(stack.size - 1 - n)
      while r.hasNext do
        r.next() match
          case XMLStreamConstants.START_ELEMENT =>
            val ns    = Option(r.getNamespaceURI).getOrElse("")
            val local = r.getLocalName
            if OrcidDrops.dropped(ns, local) then
              dropped += 1
              skipSubtree(r)
            else
              stack += ((ns, local))
              text.setLength(0)
              if ns == Common && local == "external-id" then
                extType = None; extValue = None; extRel = None
              if ns == Common && local == "organization" then
                inOrg = true; orgName = None; orgCountry = None; orgId = None; orgSource = None
          case XMLStreamConstants.CHARACTERS | XMLStreamConstants.CDATA =>
            text.append(r.getText)
          case XMLStreamConstants.END_ELEMENT =>
            val (ns, local) = stack.last
            val value       = Option(text.toString.trim).filter(_.nonEmpty)
            val up          = parent(1).map(_._2)
            (ns, local) match
              case (Common, "path") if up.contains("orcid-identifier") && stack.size == 3 =>
                path = value
              case (Personal, "given-names") if up.contains("name") => givenNames = value
              case (Personal, "family-name") if up.contains("name") => family = value
              case (Common, "external-id-type")                     => extType = value
              case (Common, "external-id-value")                    => extValue = value
              case (Common, "external-id-relationship")             => extRel = value
              case (Common, "external-id")                          =>
                if extType.exists(_.equalsIgnoreCase("doi")) && extRel.exists(
                    _.equalsIgnoreCase("self")
                  )
                then extValue.foreach(dois += _)
              case (Common, "name") if inOrg && up.contains("organization")   => orgName = value
              case (Common, "country") if inOrg                               => orgCountry = value
              case (Common, "disambiguated-organization-identifier") if inOrg => orgId = value
              case (Common, "disambiguation-source") if inOrg                 => orgSource = value
              case (Common, "organization")                                   =>
                orgs += OrcidOrganization(orgName, orgCountry, orgId, orgSource)
                inOrg = false
              case _ => ()
            stack.remove(stack.size - 1)
            text.setLength(0)
          case _ => ()
      Right(OrcidSummary(path, givenNames, family, dois.result(), orgs.result(), dropped))
    catch
      case e: XMLStreamException => Left(s"XML error: ${e.getMessage}")
      case NonFatal(e)           => Left(s"XML error: ${e.getClass.getSimpleName}: ${e.getMessage}")
    finally r.close()

/**
 * Normalizes one ORCID record summary into a researcher profile `orcid:<iD>`: an `ORCID` link, a
 * `DOI` link per `self` DOI of its works, and an [[Institution]] plus an `ROR`, `GRID`, or
 * `RINGGOLD` link per disambiguated organization. Names are read but core has no profile record
 * that carries them (see the report), so they are not emitted.
 */
final class OrcidNormalizer(settings: TaskSettings):
  private val b      = RecordBuilders(settings)
  private val source = SourceType.Orcid

  def normalize(raw: RawInput): Normalized =
    val notes  = NoteBuffer()
    val result = OrcidSummaryReader.read(raw.bytes) match
      case Left(msg) => Left(NormalizeFailure(RejectReason.MalformedXml, msg, None))
      case Right(s)  =>
        (0 until s.droppedElements).foreach(_ => notes.note(Notes.OrcidDroppedElements))
        s.orcidPath match
          case None =>
            Left(NormalizeFailure(RejectReason.MissingKey, "summary has no ORCID iD", None))
          case Some(p) =>
            Orcid.normalize(p) match
              case Left(msg) => Left(NormalizeFailure(RejectReason.MalformedKey, msg, Some(p)))
              case Right(id) => Right(profile(id, p, s, raw, notes))
    Normalized(result, notes.result)

  private def profile(
      id: String,
      rawPath: String,
      s: OrcidSummary,
      raw: RawInput,
      notes: NoteBuffer
  ): SourceEnvelope =
    val subject                                                         = s"orcid:$id"
    def keep(e: Either[String, IdentifierLink]): Option[IdentifierLink] =
      e match
        case Right(l) => Some(l)
        case Left(_)  =>
          notes.note(Notes.MalformedIdentifier)
          None
    def link(kind: IdentifierKind, rawValue: String) =
      keep(
        b.link(
          source,
          id,
          LinkSubjectType.ResearcherProfile,
          subject,
          kind,
          rawValue,
          rawValue,
          IdentifierDerivation.SourceField
        )
      )
    val self = link(IdentifierKind.Orcid, rawPath)
    val dois = s.selfDois.flatMap(link(IdentifierKind.Doi, _))
    val orgs = s.organizations.flatMap { o =>
      val kind = o.disambiguationSource.map(_.trim.toUpperCase(java.util.Locale.ROOT)) match
        case Some("ROR")      => Some(IdentifierKind.Ror)
        case Some("GRID")     => Some(IdentifierKind.Grid)
        case Some("RINGGOLD") => Some(IdentifierKind.Ringgold)
        case Some(_)          =>
          notes.note(Notes.UnsupportedOrgSource)
          None
        case None =>
          notes.note(Notes.OrgWithoutId)
          None
      for
        k     <- kind
        rawId <- o.disambiguatedId
        l     <- link(k, rawId)
      yield
        val instId = IdentifierNormalizer.joinKey(k, l.normalizedValue)
        (l, o.name.flatMap(n => b.institution(source, id, instId, n, o.country)))
    }
    b.envelope(
      source,
      id,
      None,
      self.toVector ++ dois ++ orgs.map(_._1),
      Vector.empty,
      orgs.flatMap(_._2),
      Vector.empty,
      raw
    )
