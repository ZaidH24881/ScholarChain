package scholarchain.entityresolution

/**
 * A person name in blocking form. Every field is built from [[TextFold.fold]] output.
 *
 * @param tokens
 *   all folded name tokens in written order (given names, particles, surname), without suffixes
 *   (`jr`, `iii`, ...) and without digit-only tokens such as DBLP homonym numbers
 * @param givenTokens
 *   folded given-name tokens in order (may be empty, for example for a mononym)
 * @param surname
 *   folded surname with its particles concatenated without spaces (`van beethoven` gives
 *   `vanbeethoven`); empty when the name is unusable
 * @param homonym
 *   the four-digit DBLP homonym number (`0002` in `Ming Gu 0002`), when present
 */
final case class ParsedName(
    tokens: Vector[String],
    givenTokens: Vector[String],
    surname: String,
    homonym: Option[String]
):
  /** True when the name yields no surname, so no name key or name feature can be built. */
  def isEmpty: Boolean = surname.isEmpty

  /** First code point of each given token, concatenated (`jean pierre` gives `jp`). */
  def initials: String = givenTokens.map(TextFold.initial).mkString

  /** First given initial, or the empty string. */
  def firstInitial: String = givenTokens.headOption.map(TextFold.initial).getOrElse("")

  /** `surname|firstInitial`: the coarse identity of a name used by blocking and features. */
  def surnameInitialKey: String = s"$surname|$firstInitial"

object ParsedName:
  val Empty: ParsedName = ParsedName(Vector.empty, Vector.empty, "", None)

/**
 * Total, deterministic person-name parser. It never throws: `null`, blank, punctuation-only, and
 * digit-only input return [[ParsedName.Empty]].
 *
 * Rules, applied to the raw name:
 *   1. Format characters (`Cf`, [[TextFold.isFormat]]) are removed, as in [[TextFold.fold]], so an
 *      invisible mark next to a DBLP homonym number cannot hide it. ISO control characters become
 *      spaces. A trailing DBLP homonym number (a space and exactly four digits at the end, as in
 *      `Wei Wang 0001`) is removed and kept in `homonym`.
 *   2. Inverted form: when the name contains a comma, the text before the first comma is the
 *      surname part and the next non-empty, non-suffix segment is the given part (`Smith, John,
 *      Jr.`). Trailing particles of the given part move to the surname (`Beethoven, Ludwig van`).
 *   3. Written form (no comma): the last token is the surname. Particles ([[Particles]])
 *      immediately before it join the surname, but the first token is always a given name, so
 *      `Le Thanh` keeps `le` as a given name while `Thanh Le` has surname `le`.
 *   4. Suffix tokens ([[Suffixes]]) and digit-only tokens are dropped from both parts.
 *   5. Each part is folded with [[TextFold.fold]].
 */
object NameNormalizer:

  /** Lower-case surname particles absorbed into the surname. Part of key set `rbk-v2`. */
  val Particles: Set[String] = Set(
    "al",
    "bin",
    "da",
    "das",
    "de",
    "degli",
    "del",
    "della",
    "den",
    "der",
    "des",
    "di",
    "do",
    "dos",
    "du",
    "el",
    "ibn",
    "la",
    "le",
    "lo",
    "st",
    "te",
    "ten",
    "ter",
    "van",
    "vander",
    "vom",
    "von",
    "zu",
    "zur"
  )

  /** Lower-case generational and degree suffixes dropped from names. */
  val Suffixes: Set[String] = Set("jr", "sr", "ii", "iii", "iv", "v", "phd", "md")

  private val Homonym = "^(.*\\S)[\\s\\p{Z}]+([0-9]{4})[\\s\\p{Z}]*$".r
  private val Control = "\\p{Cc}".r

  /**
   * Rule 1 of [[parse]]: the raw name with format characters removed and control characters turned
   * into spaces, separated from its trailing DBLP homonym number, when it has one.
   */
  private def homonymParts(raw: String): (String, Option[String]) =
    Control.replaceAllIn(TextFold.removeFormat(raw), " ") match
      case Homonym(b, n) => (b, Some(n))
      case other         => (other, None)

  /**
   * The raw name without its trailing DBLP homonym number (`Wei Zhang 0001` gives `Wei Zhang`),
   * found by the same rule as [[parse]]. A name without one is returned unchanged; `null` stays
   * `null`. Only the one trailing number that [[parse]] recognises is removed.
   */
  def withoutHomonym(raw: String): String =
    if raw == null then raw
    else
      val (body, homonym) = homonymParts(raw)
      if homonym.isDefined then body else raw

  def parse(raw: String): ParsedName =
    if raw == null then ParsedName.Empty
    else
      val (body, homonym) = homonymParts(raw)
      val segments        = body.split(',').toVector.map(clean).filter(_.nonEmpty)
      val parsed          =
        if body.contains(',') && segments.size >= 2 then inverted(segments(0), segments(1))
        else written(segments.flatten)
      if parsed.isEmpty then ParsedName.Empty else parsed.copy(homonym = homonym)

  /** Folded, suffix-free, digit-free tokens of one segment. */
  private def clean(segment: String): Vector[String] =
    TextFold.tokens(segment).filterNot(t => Suffixes.contains(t) || t.forall(Character.isDigit))

  private def inverted(surnamePart: Vector[String], givenPart: Vector[String]): ParsedName =
    val trailing   = givenPart.reverse.takeWhile(Particles.contains).reverse
    val firstNames = givenPart.dropRight(trailing.size)
    build(firstNames, trailing ++ surnamePart)

  private def written(tokens: Vector[String]): ParsedName =
    if tokens.isEmpty then ParsedName.Empty
    else if tokens.size == 1 then build(Vector.empty, tokens)
    else
      val last      = tokens.last
      val before    = tokens.init
      val particles = before.drop(1).reverse.takeWhile(Particles.contains).reverse
      build(before.dropRight(particles.size), particles :+ last)

  private def build(firstNames: Vector[String], surnameTokens: Vector[String]): ParsedName =
    val surname = surnameTokens.mkString
    if surname.isEmpty then ParsedName.Empty
    else ParsedName(firstNames ++ surnameTokens, firstNames, surname, None)
