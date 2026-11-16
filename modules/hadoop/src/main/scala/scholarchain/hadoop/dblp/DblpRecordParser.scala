package scholarchain.hadoop.dblp

import java.io.StringReader
import java.nio.charset.Charset
import javax.xml.stream.{XMLInputFactory, XMLStreamConstants, XMLStreamException}
import scala.util.control.NonFatal

/** One `author` element: its text and optional `orcid` attribute. */
final case class DblpAuthor(name: String, orcid: Option[String])

/** The fields of one DBLP record that ScholarChain uses (`datasets/schemas/dblp.md`). */
final case class DblpRecord(
    recordType: String,
    key: Option[String],
    mdate: Option[String],
    publtype: Option[String],
    authors: Vector[DblpAuthor],
    title: Option[String],
    year: Option[String],
    journal: Option[String],
    booktitle: Option[String],
    ees: Vector[String],
    urls: Vector[String],
    crossref: Option[String],
    isbns: Vector[String]
)

/**
 * The general entities of the DBLP DTD (for example `ouml` for `&ouml;`). Only `<!ENTITY name
 * "value">` declarations are read; parameter entities (`<!ENTITY % ...>`) are ignored. The parser
 * declares them in an internal DTD subset, so it never loads an external DTD or entity.
 */
final case class DblpEntities(declarations: Vector[(String, String)]):
  def internalSubset: String =
    declarations.map((n, v) => s"""<!ENTITY $n "$v">""").mkString("\n")

object DblpEntities:
  private val General = "<!ENTITY\\s+([A-Za-z][A-Za-z0-9._-]*)\\s+\"([^\"]*)\"\\s*>".r

  def fromDtd(dtd: String): DblpEntities =
    DblpEntities(General.findAllMatchIn(dtd).map(m => (m.group(1), m.group(2))).toVector)

/** The encoding named in an XML declaration; UTF-8 when there is none (XML 1.0 section 4.3.3). */
object XmlDeclaration:
  private val Encoding = "<\\?xml[^>]*encoding\\s*=\\s*[\"']([A-Za-z][A-Za-z0-9._-]*)[\"']".r

  def charset(head: Array[Byte]): Charset =
    val ascii = new String(head, java.nio.charset.StandardCharsets.ISO_8859_1)
    Encoding
      .findFirstMatchIn(ascii)
      .map(m => Charset.forName(m.group(1)))
      .getOrElse(
        java.nio.charset.StandardCharsets.UTF_8
      )

/**
 * Parses one DBLP record (the text of one element such as `<article ...>...</article>`) with the
 * JDK's StAX parser, wrapped in a minimal document whose internal DTD subset declares the DBLP
 * character entities. External entities are disabled. Titles keep their text content with markup
 * (`sub`, `sup`, `i`, `tt`, `ref`) removed and white space collapsed.
 */
final class DblpRecordParser(entities: DblpEntities):
  private val factory =
    val f = XMLInputFactory.newDefaultFactory()
    f.setProperty(XMLInputFactory.SUPPORT_DTD, true)
    f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
    f.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, true)
    f.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, false)
    f

  private val prefix = s"<!DOCTYPE dblp [\n${entities.internalSubset}\n]>\n<dblp>"
  private val suffix = "</dblp>"

  private def collapse(s: String): String = s.trim.replaceAll("\\s+", " ")

  def parse(record: String): Either[String, DblpRecord] =
    val reader =
      try factory.createXMLStreamReader(new StringReader(prefix + record + suffix))
      catch case e: XMLStreamException => return Left(s"XML error: ${e.getMessage}")
    try
      var depth                                     = 0
      var recordType                                = ""
      var key, mdate, publtype                      = Option.empty[String]
      val authors                                   = Vector.newBuilder[DblpAuthor]
      var title, year, journal, booktitle, crossref = Option.empty[String]
      val ees, urls, isbns                          = Vector.newBuilder[String]
      var field                                     = ""
      var authorOrcid                               = Option.empty[String]
      val text                                      = new java.lang.StringBuilder()
      var records                                   = 0
      while reader.hasNext do
        reader.next() match
          case XMLStreamConstants.START_ELEMENT =>
            depth += 1
            val name = reader.getLocalName
            if depth == 2 then
              records += 1
              recordType = name
              key = Option(reader.getAttributeValue(null, "key"))
              mdate = Option(reader.getAttributeValue(null, "mdate"))
              publtype = Option(reader.getAttributeValue(null, "publtype"))
            else if depth == 3 then
              field = name
              text.setLength(0)
              if name == "author" then authorOrcid = Option(reader.getAttributeValue(null, "orcid"))
          case XMLStreamConstants.CHARACTERS | XMLStreamConstants.CDATA |
              XMLStreamConstants.SPACE =>
            if depth >= 3 then text.append(reader.getText)
          case XMLStreamConstants.END_ELEMENT =>
            if depth == 3 then
              val v = collapse(text.toString)
              field match
                case "author" =>
                  authors += DblpAuthor(v, authorOrcid.map(_.trim).filter(_.nonEmpty))
                case "title"     => title = Some(v)
                case "year"      => year = Some(v)
                case "journal"   => journal = Some(v).filter(_.nonEmpty)
                case "booktitle" => booktitle = Some(v).filter(_.nonEmpty)
                case "ee"        => if v.nonEmpty then ees += v
                case "url"       => if v.nonEmpty then urls += v
                case "crossref"  => crossref = Some(v).filter(_.nonEmpty)
                case "isbn"      => if v.nonEmpty then isbns += v
                case _           => ()
              field = ""
            depth -= 1
          case _ => ()
      if records != 1 then Left(s"expected exactly one record element, found $records")
      else
        Right(
          DblpRecord(
            recordType,
            key,
            mdate,
            publtype,
            authors.result(),
            title,
            year,
            journal,
            booktitle,
            ees.result(),
            urls.result(),
            crossref,
            isbns.result()
          )
        )
    catch
      case e: XMLStreamException => Left(s"XML error: ${e.getMessage}")
      case NonFatal(e)           => Left(s"XML error: ${e.getClass.getSimpleName}: ${e.getMessage}")
    finally reader.close()
