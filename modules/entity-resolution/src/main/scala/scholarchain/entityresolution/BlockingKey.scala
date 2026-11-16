package scholarchain.entityresolution

/**
 * One blocking key: `<keySetVersion>:<family>:<value>`, for example `rbk-v2:sfi:smith|j`.
 *
 *   - `keySetVersion` names the complete key definition (families, token limits, particle and
 *     stopword lists). Any change to how a key is computed must bump it, so keys of two definitions
 *     never share a block.
 *   - `family` is a stable lower-case code naming what the key is built from.
 *   - `value` is built from folded text, so it holds only lower-case letters, digits, and `|`,
 *     except for exact-identifier families, whose value is a namespaced identifier. Every value is
 *     escaped by [[BlockingKey.escape]], so a rendered key never contains whitespace, control
 *     characters, or a tab, and it is capped at [[BlockingKey.MaxValueCodePoints]] code points.
 */
final case class BlockingKey(keySetVersion: String, family: String, value: String):
  def render: String = s"$keySetVersion:$family:$value"

object BlockingKey:

  /** Upper bound on the code points of a key value, part of every key-set definition. */
  val MaxValueCodePoints: Int = 256

  /**
   * Build a key, escaping and bounding the value: `%` becomes `%25`, and whitespace, control, and
   * separator characters become `%` plus their upper-case hex code point and `;` (`%20;`). The
   * escape is injective. A value longer than [[MaxValueCodePoints]] code points is cut at that
   * length; that can only merge blocks, never split one.
   */
  def of(keySetVersion: String, family: String, value: String): BlockingKey =
    BlockingKey(keySetVersion, family, bound(escape(value)))

  def escape(value: String): String =
    val out = new java.lang.StringBuilder(value.length)
    var i   = 0
    while i < value.length do
      val cp = value.codePointAt(i)
      i += Character.charCount(cp)
      if cp == '%' then out.append("%25")
      else if Character.isWhitespace(cp) || Character.isISOControl(cp) ||
        Character.isSpaceChar(cp)
      then
        out
          .append('%')
          .append(Integer.toHexString(cp).toUpperCase(java.util.Locale.ROOT))
          .append(';')
      else out.appendCodePoint(cp)
    out.toString

  private def bound(value: String): String =
    if TextFold.codePointLength(value) <= MaxValueCodePoints then value
    else value.substring(0, value.offsetByCodePoints(0, MaxValueCodePoints))

  /** Parse a rendered key back into its parts; `None` when it has fewer than three parts. */
  def parse(rendered: String): Option[BlockingKey] =
    if rendered == null then None
    else
      rendered.split(":", 3) match
        case Array(v, f, value) if v.nonEmpty && f.nonEmpty => Some(BlockingKey(v, f, value))
        case _                                              => None

  /** Sorted (ordinal), distinct rendered keys: the form `MatchCandidate.blockKeys` requires. */
  def canonical(keys: Iterable[BlockingKey]): Vector[String] =
    keys.iterator.map(_.render).toVector.distinct.sorted
