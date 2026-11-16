package scholarchain.entityresolution

import java.text.Normalizer
import java.util.Locale

/**
 * Deterministic, total text folding shared by blocking keys and match features.
 *
 * `fold(s)`:
 *   1. `null` becomes the empty string.
 *   2. Unicode NFKD (compatibility decomposition, so fullwidth and ligature forms become their
 *      plain letters), then full case folding by upper-casing and lower-casing in `Locale.ROOT` (so
 *      `ß` becomes `ss` and final sigma becomes `σ`), then NFKD again.
 *   3. Combining marks (`\p{M}`) are removed, which folds diacritics (`é` to `e`, `İ` to `i`).
 *   4. Format characters (general category `Cf`, see [[isFormat]]) are removed without leaving a
 *      space, so they never split a token and never appear in one (`W` U+200B `ei` gives `wei`).
 *      This covers every `Cf` code point of the running JDK's Unicode tables, among them the zero
 *      width space U+200B, zero width non-joiner U+200C, zero width joiner U+200D, left-to-right
 *      and right-to-left marks U+200E and U+200F, bidi embeddings and overrides U+202A to U+202E,
 *      word joiner and invisible operators U+2060 to U+2064, bidi isolates U+2066 to U+2069, the
 *      deprecated format controls U+206A to U+206F, the byte order mark U+FEFF, the soft hyphen
 *      U+00AD, the Arabic letter mark U+061C, the Mongolian vowel separator U+180E, interlinear
 *      annotation controls U+FFF9 to U+FFFB, and tag characters U+E0001 and U+E0020 to U+E007F. A
 *      format character next to a real separator leaves that separator in place. Rule of key sets
 *      `rbk-v2` and `wbk-v2` (Phase 4 rulings-07 item 1).
 *   5. Letters with no decomposition are mapped by [[SpecialLetters]] (`ø` to `o`, `ł` to `l`, `æ`
 *      to `ae`, `þ` to `th`, and others).
 *   6. Joiners ([[Joiners]]: hyphens and apostrophes) are deleted, so `García-López` and `O'Brien`
 *      give `garcialopez` and `obrien`.
 *   7. Every other non-letter, non-digit code point becomes a space; runs of spaces collapse and
 *      the result is trimmed. This includes control characters (`Cc`), unpaired surrogates, and
 *      Unicode spaces (`Zs`, `Zl`, `Zp`), which are not format characters.
 *
 * The output contains only lower-case letters, digits, and single ASCII spaces. Folding is
 * idempotent: `fold(fold(s)) == fold(s)`.
 */
object TextFold:

  /** Letters that NFKD does not decompose, with their folded spelling (input is lower case). */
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

  /** Code points deleted without leaving a space: hyphens and apostrophes. */
  val Joiners: Set[Int] = Set(
    '-'.toInt,
    '\''.toInt,
    0x2010, // hyphen
    0x2011, // non-breaking hyphen
    0x2019, // right single quotation mark, used as an apostrophe
    0x02bc, // modifier letter apostrophe
    0x00ad  // soft hyphen (also a format character, so rule 4 already removes it)
  )

  /** True for a Unicode format character (general category `Cf`), which folding removes. */
  def isFormat(cp: Int): Boolean = Character.getType(cp) == Character.FORMAT

  /** `s` without its format characters (`Cf`); `null` becomes the empty string. */
  def removeFormat(s: String): String =
    if s == null || s.isEmpty then ""
    else
      val out = new java.lang.StringBuilder(s.length)
      var i   = 0
      while i < s.length do
        val cp = s.codePointAt(i)
        i += Character.charCount(cp)
        if !isFormat(cp) then out.appendCodePoint(cp)
      out.toString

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

  /** Folded tokens, split on single spaces; empty for unusable input. */
  def tokens(s: String): Vector[String] =
    val f = fold(s)
    if f.isEmpty then Vector.empty else f.split(' ').toVector

  /** First code point of a non-empty token, as a string. */
  def initial(token: String): String =
    if token == null || token.isEmpty then ""
    else new String(Character.toChars(token.codePointAt(0)))

  /** Number of Unicode code points. */
  def codePointLength(s: String): Int = s.codePointCount(0, s.length)
