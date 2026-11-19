package scholarchain.rag.runtime

import java.text.Normalizer
import java.util.Locale

/**
 * The name normalization of the Spark `normalizedName` property of `Researcher` nodes.
 *
 * Definition chain: Spark copies `normalizedName` from the author-mention group
 * (`modules/spark/.../CanonicalBuilder.scala`); Hadoop sets each mention's `normalizedName` with
 * `Builders.normalizedName(name) = TextFold.fold(name)`
 * (`modules/hadoop/.../normalize/Builders.scala`); `TextFold.fold` is defined in
 * `modules/entity-resolution/.../TextFold.scala`. `rag` may not depend on `entityResolution`, so
 * this object repeats `TextFold.fold` exactly (NFKD, full case fold in `Locale.ROOT`, NFKD again,
 * marks and format characters removed, the same special letters and joiners, every other
 * non-letter-or-digit becomes one space, trimmed). A cross-module drift test belongs in the `tests`
 * tree (test-engineer).
 */
object NameFold:
  val SpecialLetters: Map[Int, String] = Map(
    'ø'.toInt -> "o",
    'ł'.toInt -> "l",
    'đ'.toInt -> "d",
    'ð'.toInt -> "d",
    'ħ'.toInt -> "h",
    'ı'.toInt -> "i",
    'ŀ'.toInt -> "l",
    'æ'.toInt -> "ae",
    'œ'.toInt -> "oe",
    'þ'.toInt -> "th",
    'ŋ'.toInt -> "n",
    'ſ'.toInt -> "s",
    'ς'.toInt -> "σ"
  )

  val Joiners: Set[Int] = Set('-'.toInt, '\''.toInt, 0x2010, 0x2011, 0x2019, 0x02bc, 0x00ad)

  def fold(s: String): String =
    if s == null || s.isEmpty then ""
    else
      val decomposed = Normalizer.normalize(s, Normalizer.Form.NFKD)
      val cased      = decomposed.toUpperCase(Locale.ROOT).toLowerCase(Locale.ROOT)
      val again      = Normalizer.normalize(cased, Normalizer.Form.NFKD)
      val out        = new java.lang.StringBuilder(again.length)
      var pendingSp  = false
      var i          = 0
      while i < again.length do
        val cp = again.codePointAt(i)
        i += Character.charCount(cp)
        val tpe    = Character.getType(cp)
        val isMark =
          tpe == Character.NON_SPACING_MARK || tpe == Character.ENCLOSING_MARK ||
            tpe == Character.COMBINING_SPACING_MARK
        if isMark || tpe == Character.FORMAT || Joiners.contains(cp) then ()
        else
          val mapped = SpecialLetters.get(cp)
          if mapped.isDefined || Character.isLetterOrDigit(cp) then
            if pendingSp && out.length > 0 then out.append(' ')
            pendingSp = false
            mapped match
              case Some(m) => out.append(m)
              case None    => out.appendCodePoint(Character.toLowerCase(cp))
          else pendingSp = true
      out.toString

  private val Numbered = "^(.*\\S) ([0-9]{4})$".r

  /** The DBLP homonym number of a folded name (`wen chen 0016` gives `0016`), if any. */
  def homonymNumber(folded: String): Option[String] = folded match
    case Numbered(_, n) => Some(n)
    case _              => None
