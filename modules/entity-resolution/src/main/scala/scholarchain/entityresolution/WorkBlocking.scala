package scholarchain.entityresolution

import scholarchain.core.{IdentifierKind, IdentifierNormalizer, WorkRecord}

/**
 * Work blocking keys over work records, key set [[KeySetVersion]].
 *
 * Families (rendered `wbk-v2:<family>:<value>`). `wbk-v2` differs from `wbk-v1` only in that
 * [[TextFold.fold]] removes Unicode format characters (`Cf`) instead of treating them as
 * separators.
 *
 * | Family | Value                                          | Emitted when                        |                                      |
 * |:-------|:-----------------------------------------------|:------------------------------------|:-------------------------------------|
 * | `tpy`  | first 3 significant title tokens `             | ` year                              | title has a significant token, year  |
 * | `tpv`  | first 3 significant title tokens `             | ` venue ID                          | title has a significant token, venue |
 * | `tlt`  | the 2 longest significant title tokens, sorted | title has 2 or more distinct tokens |                                      |
 * | `xid`  | `doi:<doi>` or `arxiv:<id>` join key           | the work carries that identifier    |                                      |
 *
 * Significant title tokens are the folded tokens of the title ([[TextFold.fold]]) in title order,
 * without [[Stopwords]] and without one-code-point tokens. `tlt` carries no year, so a preprint and
 * its later publication meet even when their years differ. Ties in token length are broken by
 * ordinal order. Every work has at most 5 keys.
 *
 * The title comes from `title`; when that has no significant token, `normalizedTitle` is tried.
 */
object WorkBlocking:
  val KeySetVersion: String   = "wbk-v2"
  val TitlePrefixTokens: Int  = 3
  val LongestTitleTokens: Int = 2

  enum Family(val code: String):
    case TitlePrefixYear  extends Family("tpy")
    case TitlePrefixVenue extends Family("tpv")
    case LongestTokens    extends Family("tlt")
    case ExternalId       extends Family("xid")

  val FamilyCodes: Vector[String] = Family.values.toVector.map(_.code)

  /** English function words dropped from titles. Part of key set `wbk-v2`. */
  val Stopwords: Set[String] = Set(
    "a",
    "an",
    "and",
    "are",
    "as",
    "at",
    "by",
    "for",
    "from",
    "in",
    "into",
    "is",
    "it",
    "its",
    "of",
    "on",
    "or",
    "over",
    "the",
    "their",
    "this",
    "to",
    "towards",
    "toward",
    "under",
    "using",
    "via",
    "with",
    "without"
  )

  /** Significant folded tokens of a title, in title order (duplicates kept). */
  def significantTokens(title: String): Vector[String] =
    TextFold.tokens(title).filter(t => TextFold.codePointLength(t) > 1 && !Stopwords.contains(t))

  /** Significant tokens of a work: `title`, else `normalizedTitle`. */
  def titleTokensOf(work: WorkRecord): Vector[String] =
    if work == null then Vector.empty
    else
      val fromTitle = significantTokens(work.title)
      if fromTitle.nonEmpty then fromTitle else significantTokens(work.normalizedTitle)

  private def key(f: Family, value: String): BlockingKey =
    BlockingKey.of(KeySetVersion, f.code, value)

  def keys(work: WorkRecord): Vector[String] =
    if work == null then Vector.empty
    else
      val tokens = titleTokensOf(work)
      val prefix = tokens.take(TitlePrefixTokens).mkString("|")
      val tpy    =
        if tokens.isEmpty then Vector.empty
        else Option(work.year).flatten.toVector.map(y => key(Family.TitlePrefixYear, s"$prefix|$y"))
      val tpv =
        if tokens.isEmpty then Vector.empty
        else
          Option(work.venueId).flatten
            .filter(_.trim.nonEmpty)
            .toVector
            .map(v => key(Family.TitlePrefixVenue, s"$prefix|${v.trim}"))
      val distinct = tokens.distinct
      val tlt      =
        if distinct.size < LongestTitleTokens then Vector.empty
        else
          val longest = distinct
            .sortBy(t => (-TextFold.codePointLength(t), t))
            .take(LongestTitleTokens)
            .sorted
          Vector(key(Family.LongestTokens, longest.mkString("|")))
      val doi = Option(work.doi).flatten
        .filter(_.trim.nonEmpty)
        .map(d => key(Family.ExternalId, IdentifierNormalizer.joinKey(IdentifierKind.Doi, d.trim)))
      val arxiv = Option(work.arxivId).flatten
        .filter(_.trim.nonEmpty)
        .map(a =>
          key(Family.ExternalId, IdentifierNormalizer.joinKey(IdentifierKind.Arxiv, a.trim))
        )
      BlockingKey.canonical(tpy ++ tpv ++ tlt ++ doi.toVector ++ arxiv.toVector)
