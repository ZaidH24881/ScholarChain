package scholarchain.hadoop

import java.util.regex.{Matcher, Pattern}
import scholarchain.core.SourceType
import scholarchain.hadoop.normalize.OrcidDrops

/**
 * Redaction of raw-text excerpts (B02b-1). Every excerpt that leaves a reader, the reject excerpt
 * ([[RejectFactory]]) and the record-origin excerpt (`RecordBuilders.envelope`, later copied into
 * `CONFLICTING_DUPLICATE` rejects), is redacted on the complete raw text first and bounded second,
 * so no excerpt length (`hadoop.rejects.max-excerpt-chars`, up to 65536) can expose what the
 * ingestion drops remove.
 *
 *   - ORCID: every element whose local name is an ingestion drop ([[OrcidDrops.Elements]]: emails,
 *     email, addresses, address, verified-email, verified-primary-email) keeps its tag name and
 *     loses its whole content, which becomes [[Marker]]. The match is textual, on the local name
 *     with any prefix and in any letter case, because a rejected record may not be well-formed XML.
 *     It is deliberately wider than the namespace-aware reader drop: an institution
 *     `common:address` is redacted in the excerpt too. An element whose end is missing is redacted
 *     to the end of the text.
 *   - Crossref: every string value of an `"abstract"` key becomes [[Marker]] (ruling 6). An
 *     unterminated value, or a value that is neither a string nor `null`, is redacted to the end of
 *     the text.
 *   - Every source: e-mail-shaped text (`local@domain.tld`) becomes [[Marker]].
 *
 * The functions are pure and deterministic, and redacting a redacted text changes nothing, so the
 * reduce-side rebuild of a reject from an origin excerpt gives the same excerpt.
 */
object ExcerptRedaction:
  /** Replacement text of a redacted value. */
  val Marker: String = "[REDACTED]"

  private val NameChars = "A-Za-z0-9_.:\\-"

  private val OrcidNames: Vector[String] =
    OrcidDrops.Elements.toVector.map(_._2).distinct.sortBy(n => (-n.length, n))

  private val OrcidStart: Pattern = Pattern.compile(
    "<((?:[A-Za-z_][A-Za-z0-9_.\\-]*:)?(?:" + OrcidNames.map(Pattern.quote).mkString("|") +
      s"))(?![$NameChars])",
    Pattern.CASE_INSENSITIVE
  )

  private val Email: Pattern = Pattern.compile(
    "[A-Za-z0-9._%+\\-]{1,64}@[A-Za-z0-9\\-]{1,63}(?:\\.[A-Za-z0-9\\-]{1,63})+"
  )

  private val AbstractKey: Pattern = Pattern.compile("\"abstract\"\\s*:\\s*")

  /**
   * The redacted excerpt of `text`, bounded to `max` code points, and whether it differs from it.
   */
  def excerpt(source: SourceType, text: String, max: Int): (String, Boolean) =
    val redacted     = redact(source, text)
    val (bound, cut) = Bounded.codePoints(redacted, max)
    (bound, cut || redacted != text)

  /** `text` with the personal-data elements and values of `source` redacted. */
  def redact(source: SourceType, text: String): String =
    if text == null || text.isEmpty then text
    else
      val structural = source match
        case SourceType.Orcid    => orcidElements(text)
        case SourceType.Crossref => crossrefAbstracts(text)
        case _                   => text
      emails(structural)

  /** E-mail-shaped text replaced by [[Marker]]. */
  def emails(text: String): String =
    Email.matcher(text).replaceAll(Matcher.quoteReplacement(Marker))

  private def orcidElements(text: String): String =
    val out  = new java.lang.StringBuilder(text.length)
    val m    = OrcidStart.matcher(text)
    var from = 0
    while from < text.length && m.find(from) do
      val qname = m.group(1)
      out.append(text, from, m.start)
      out.append('<').append(qname).append('>').append(Marker)
      out.append("</").append(qname).append('>')
      from = elementEnd(text, m.start, qname)
    if from < text.length then out.append(text, from, text.length)
    out.toString

  /** Index just after the element that starts at `start`, or the text length when it never ends. */
  private def elementEnd(text: String, start: Int, qname: String): Int =
    val startClose = text.indexOf('>', start)
    if startClose < 0 then text.length
    else if text.charAt(startClose - 1) == '/' then startClose + 1
    else
      val tags = Pattern.compile("<(/?)" + Pattern.quote(qname) + s"(?![$NameChars])").matcher(text)
      var depth = 1
      var pos   = startClose + 1
      var end   = -1
      while end < 0 && pos < text.length && tags.find(pos) do
        val close = text.indexOf('>', tags.end)
        if close < 0 then end = text.length
        else
          if tags.group(1).nonEmpty then depth -= 1
          else if text.charAt(close - 1) != '/' then depth += 1
          pos = close + 1
          if depth == 0 then end = pos
      if end < 0 then text.length else end

  private def crossrefAbstracts(text: String): String =
    val out  = new java.lang.StringBuilder(text.length)
    val m    = AbstractKey.matcher(text)
    var from = 0
    while from < text.length && m.find(from) do
      val v = m.end
      out.append(text, from, v)
      if v < text.length && text.charAt(v) == '"' then
        out.append('"').append(Marker).append('"')
        from = stringEnd(text, v)
      else if text.startsWith("null", v) then from = v
      else
        out.append(Marker)
        from = text.length
    if from < text.length then out.append(text, from, text.length)
    out.toString

  /**
   * Index just after the JSON string that opens at `open`, or the text length when unterminated.
   */
  private def stringEnd(text: String, open: Int): Int =
    var i = open + 1
    while i < text.length do
      text.charAt(i) match
        case '\\' => i += 2
        case '"'  => return i + 1
        case _    => i += 1
    text.length
