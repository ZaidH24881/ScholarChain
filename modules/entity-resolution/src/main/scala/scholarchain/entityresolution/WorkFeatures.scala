package scholarchain.entityresolution

import scholarchain.core.WorkRecord

/**
 * Deterministic work-pair match features, feature set [[FeatureSetVersion]]. `compute(a, b)` always
 * returns exactly the names in [[Names]], and `compute(a, b) == compute(b, a)`. Indicator features
 * are 1.0 or 0.0; a comparison that needs a value on both sides is 0.0 when either side lacks it,
 * and a `*_present` indicator says whether it could be made.
 *
 * Titles are compared in folded form ([[TextFold.fold]] of `title`, else of `normalizedTitle`).
 * String similarities over titles use at most [[MaxTitleCodePoints]] code points of each folded
 * title, so a malformed very long title cannot make the quadratic edit distance unbounded.
 */
object WorkFeatures:
  /**
   * `wft-v2`: folded titles and author surnames now have format characters (`Cf`) removed
   * ([[TextFold.fold]]), which changes title and surname feature values for inputs that hold them.
   * Feature names and formulas are unchanged from `wft-v1`.
   */
  val FeatureSetVersion: String = "wft-v2"
  val MaxTitleCodePoints: Int   = 512

  val TitleExact           = "title.exact"
  val TitleTokenJaccard    = "title.token_jaccard"
  val TitleLevenshtein     = "title.levenshtein_similarity"
  val TitlesPresent        = "title.both_present"
  val YearPresent          = "year.both_present"
  val YearGap              = "year.gap"
  val VenuePresent         = "venue.both_present"
  val SameVenue            = "venue.same"
  val DoiPresent           = "id.doi_both_present"
  val DoiEqual             = "id.doi_equal"
  val DoiConflict          = "id.doi_conflict"
  val ArxivPresent         = "id.arxiv_both_present"
  val ArxivEqual           = "id.arxiv_equal"
  val ArxivConflict        = "id.arxiv_conflict"
  val AuthorCountGap       = "authors.count_gap"
  val AuthorSurnameJaccard = "authors.surname_jaccard"
  val FirstAuthorSurname   = "authors.first_surname_equal"
  val SameSourceDataset    = "source.same_dataset"

  val Names: Vector[String] = Vector(
    TitleExact,
    TitleTokenJaccard,
    TitleLevenshtein,
    TitlesPresent,
    YearPresent,
    YearGap,
    VenuePresent,
    SameVenue,
    DoiPresent,
    DoiEqual,
    DoiConflict,
    ArxivPresent,
    ArxivEqual,
    ArxivConflict,
    AuthorCountGap,
    AuthorSurnameJaccard,
    FirstAuthorSurname,
    SameSourceDataset
  ).sorted

  private def ind(b: Boolean): Double = if b then 1.0 else 0.0

  /** Folded title: `title`, else `normalizedTitle`; empty when neither is usable. */
  def foldedTitle(w: WorkRecord): String =
    if w == null then ""
    else
      val t = TextFold.fold(w.title)
      if t.nonEmpty then t else TextFold.fold(w.normalizedTitle)

  private def capped(s: String): String =
    if TextFold.codePointLength(s) <= MaxTitleCodePoints then s
    else s.substring(0, s.offsetByCodePoints(0, MaxTitleCodePoints))

  private def opt(o: Option[String]): Option[String] =
    Option(o).flatten.map(_.trim).filter(_.nonEmpty)

  private def surnames(w: WorkRecord): Vector[String] =
    Option(w)
      .flatMap(x => Option(x.authors))
      .getOrElse(Vector.empty)
      .map(ResearcherBlocking.nameOf)
      .map(_.surname)

  /** Equality and conflict of an optional identifier present on both sides. */
  private def idTriple(a: Option[String], b: Option[String]): (Double, Double, Double) =
    (a, b) match
      case (Some(x), Some(y)) => (1.0, ind(x == y), ind(x != y))
      case _                  => (0.0, 0.0, 0.0)

  def compute(a: WorkRecord, b: WorkRecord): Map[String, Double] =
    val ta                 = foldedTitle(a)
    val tb                 = foldedTitle(b)
    val both               = ta.nonEmpty && tb.nonEmpty
    val yearA              = Option(a).flatMap(x => Option(x.year).flatten)
    val yearB              = Option(b).flatMap(x => Option(x.year).flatten)
    val years              = for x <- yearA; y <- yearB yield math.abs(x.toLong - y.toLong).toDouble
    val venA               = Option(a).flatMap(x => opt(x.venueId))
    val venB               = Option(b).flatMap(x => opt(x.venueId))
    val (doiP, doiE, doiC) =
      idTriple(Option(a).flatMap(x => opt(x.doi)), Option(b).flatMap(x => opt(x.doi)))
    val (arxP, arxE, arxC) =
      idTriple(Option(a).flatMap(x => opt(x.arxivId)), Option(b).flatMap(x => opt(x.arxivId)))
    val sa         = surnames(a)
    val sb         = surnames(b)
    val firstA     = sa.headOption.filter(_.nonEmpty)
    val firstB     = sb.headOption.filter(_.nonEmpty)
    val sameSource = a != null && b != null && a.source == b.source

    Map(
      TitleExact        -> ind(both && ta == tb),
      TitleTokenJaccard -> Similarity
        .jaccard(ta.split(' ').filter(_.nonEmpty).toSet, tb.split(' ').filter(_.nonEmpty).toSet),
      TitleLevenshtein ->
        (if both then Similarity.levenshteinSimilarity(capped(ta), capped(tb)) else 0.0),
      TitlesPresent        -> ind(both),
      YearPresent          -> ind(years.isDefined),
      YearGap              -> years.getOrElse(0.0),
      VenuePresent         -> ind(venA.isDefined && venB.isDefined),
      SameVenue            -> ind(venA.isDefined && venA == venB),
      DoiPresent           -> doiP,
      DoiEqual             -> doiE,
      DoiConflict          -> doiC,
      ArxivPresent         -> arxP,
      ArxivEqual           -> arxE,
      ArxivConflict        -> arxC,
      AuthorCountGap       -> math.abs(sa.size - sb.size).toDouble,
      AuthorSurnameJaccard -> Similarity
        .jaccard(sa.filter(_.nonEmpty).toSet, sb.filter(_.nonEmpty).toSet),
      FirstAuthorSurname -> ind(firstA.isDefined && firstA == firstB),
      SameSourceDataset  -> ind(sameSource)
    )
