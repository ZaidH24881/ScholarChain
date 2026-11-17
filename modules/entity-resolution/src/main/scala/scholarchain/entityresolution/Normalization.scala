package scholarchain.entityresolution

import scholarchain.core.Doi

/**
 * Normalization entry points for entity resolution. Each one reuses the existing rule where one
 * exists, so blocking keys, features, and the policy never disagree on a normal form:
 *
 *   - Unicode, punctuation, and whitespace: [[TextFold.fold]] (NFKD, case folding, diacritics,
 *     format characters, joiners, punctuation to spaces, collapsed whitespace).
 *   - Names, initials, and name order: [[NameNormalizer.parse]] (inverted `Surname, Given` form,
 *     particles, suffixes, DBLP homonym numbers, initials).
 *   - DOI prefixes: `core` `Doi.normalize` (`https://doi.org/`, `dx.doi.org`, `doi:`, lower case).
 *   - Title markup: [[stripTitleMarkup]], then [[TextFold.fold]].
 */
object Normalization:

  private val Tag           = "<[^<>]{0,64}>".r
  private val LatexCommand  = "\\\\[A-Za-z]+\\*?".r
  private val NumericEntity = "&#([0-9]{1,7});".r
  private val HexEntity     = "&#[xX]([0-9A-Fa-f]{1,6});".r

  private val NamedEntities: Vector[(String, String)] = Vector(
    "&lt;"   -> "<",
    "&gt;"   -> ">",
    "&quot;" -> "\"",
    "&apos;" -> "'",
    "&nbsp;" -> " ",
    "&amp;"  -> "&" // last, so `&amp;lt;` decodes once, to the text `&lt;`
  )

  private def codePointText(cp: Int): String =
    if Character.isValidCodePoint(cp) && !Character.isISOControl(cp) then
      new String(Character.toChars(cp))
    else " "

  /**
   * Remove title markup and keep its text: XML or HTML tags (`<i>`, `</sub>`, `<mml:mi>`) are
   * removed without a space, so `H<sub>2</sub>O` gives `H2O`; numeric and the common named
   * character entities are decoded once; LaTeX commands (`\emph`, `\textit`, `\mathcal`) are
   * removed, then `$` and braces. `null` gives the empty string. The result is not folded.
   */
  def stripTitleMarkup(raw: String): String =
    if raw == null then ""
    else
      val noTags  = Tag.replaceAllIn(raw, "")
      val numeric = NumericEntity.replaceAllIn(
        noTags,
        m => scala.util.matching.Regex.quoteReplacement(codePointText(m.group(1).toInt))
      )
      val hex = HexEntity.replaceAllIn(
        numeric,
        m =>
          scala.util.matching.Regex
            .quoteReplacement(codePointText(Integer.parseInt(m.group(1), 16)))
      )
      val named   = NamedEntities.foldLeft(hex)((s, e) => s.replace(e._1, e._2))
      val noLatex = LatexCommand.replaceAllIn(named, "")
      noLatex.filterNot(c => c == '$' || c == '{' || c == '}')

  /** Folded title without markup. */
  def title(raw: String): String = TextFold.fold(stripTitleMarkup(raw))

  /** Parsed person name (order, initials, particles, suffixes, homonym number). */
  def name(raw: String): ParsedName = NameNormalizer.parse(raw)

  /** Normalized DOI with any resolver or `doi:` prefix removed. */
  def doi(raw: String): Either[String, String] =
    if raw == null then Left("null DOI") else Doi.normalize(raw)
