package scholarchain.entityresolution

import scholarchain.core.{AuthorMention, WorkRecord}

/**
 * An author mention with the work context that researcher features compare.
 *
 * @param mention
 *   the mention
 * @param coauthorNames
 *   raw names of the other authors of the same work, in any order
 * @param year
 *   publication year of the work
 * @param venueId
 *   venue ID of the work
 */
final case class MentionContext(
    mention: AuthorMention,
    coauthorNames: Vector[String],
    year: Option[Int],
    venueId: Option[String]
)

object MentionContext:

  /** Context of `mention` on `work`: every other author of the work is a coauthor. */
  def fromWork(work: WorkRecord, mention: AuthorMention): MentionContext =
    val others =
      if work == null || mention == null then Vector.empty
      else work.authors.filter(m => m != null && m.mentionId != mention.mentionId).map(_.rawName)
    MentionContext(
      mention,
      others,
      Option(work).flatMap(w => Option(w.year).flatten),
      Option(work).flatMap(w => Option(w.venueId).flatten)
    )

  /** Contexts of every author mention of a work, in author position order. */
  def allFromWork(work: WorkRecord): Vector[MentionContext] =
    if work == null then Vector.empty else work.authors.map(fromWork(work, _))

/**
 * Deterministic researcher-pair (author mention to author mention) match features, feature set
 * [[FeatureSetVersion]]. `compute(a, b)` always returns exactly the names in [[Names]], and
 * `compute(a, b) == compute(b, a)`. Features are evidence for the scoring policy; none of them is a
 * decision. Indicator features are 1.0 or 0.0. A comparison that needs a value on both sides is 0.0
 * when either side lacks it, and a `*_present` indicator says whether it could be made.
 *
 * Names come from [[ResearcherBlocking.nameOf]].
 */
object ResearcherFeatures:
  /**
   * `rft-v2`: names now come from [[TextFold.fold]] and [[NameNormalizer.parse]] with format
   * characters (`Cf`) removed, which changes name and coauthor feature values for inputs that hold
   * them. Feature names and formulas are unchanged from `rft-v1`.
   */
  val FeatureSetVersion: String = "rft-v2"

  val SurnameExact           = "name.surname_exact"
  val SurnameJaroWinkler     = "name.surname_jaro_winkler"
  val FirstInitialMatch      = "name.first_initial_match"
  val InitialsCompatible     = "name.initials_compatible"
  val GivenNameExact         = "name.given_name_exact"
  val GivenNameConflict      = "name.given_name_conflict"
  val NameTokenJaccard       = "name.token_jaccard"
  val FullNameJaroWinkler    = "name.full_jaro_winkler"
  val NamesPresent           = "name.both_present"
  val HomonymPresent         = "name.homonym_both_present"
  val HomonymConflict        = "name.homonym_conflict"
  val SharedResearcherIds    = "id.shared_researcher_id_count"
  val OrcidConflict          = "id.orcid_conflict"
  val OpenAlexConflict       = "id.openalex_author_conflict"
  val SharedCoauthorCount    = "context.shared_coauthor_count"
  val CoauthorJaccard        = "context.coauthor_jaccard"
  val SharedAffiliationCount = "context.shared_affiliation_count"
  val AffiliationsPresent    = "context.affiliations_both_present"
  val SameWork               = "context.same_work"
  val YearPresent            = "context.year_both_present"
  val YearGap                = "context.year_gap"
  val VenuePresent           = "context.venue_both_present"
  val SameVenue              = "context.same_venue"
  val SameSourceDataset      = "source.same_dataset"

  /** Every feature name of this feature set, sorted. */
  val Names: Vector[String] = Vector(
    SurnameExact,
    SurnameJaroWinkler,
    FirstInitialMatch,
    InitialsCompatible,
    GivenNameExact,
    GivenNameConflict,
    NameTokenJaccard,
    FullNameJaroWinkler,
    NamesPresent,
    HomonymPresent,
    HomonymConflict,
    SharedResearcherIds,
    OrcidConflict,
    OpenAlexConflict,
    SharedCoauthorCount,
    CoauthorJaccard,
    SharedAffiliationCount,
    AffiliationsPresent,
    SameWork,
    YearPresent,
    YearGap,
    VenuePresent,
    SameVenue,
    SameSourceDataset
  ).sorted

  private def ind(b: Boolean): Double = if b then 1.0 else 0.0

  private def ids(m: AuthorMention): Set[String] =
    Option(m)
      .flatMap(x => Option(x.sourceResearcherIds))
      .getOrElse(Vector.empty)
      .filter(s => s != null && s.trim.nonEmpty)
      .map(_.trim)
      .toSet

  private def affiliations(m: AuthorMention): Set[String] =
    Option(m)
      .flatMap(x => Option(x.affiliationIds))
      .getOrElse(Vector.empty)
      .filter(s => s != null && s.trim.nonEmpty)
      .map(_.trim)
      .toSet

  /** Both sides hold an ID with `prefix`, and no such ID is shared. */
  private def namespaceConflict(a: Set[String], b: Set[String], prefix: String): Boolean =
    val x = a.filter(_.startsWith(prefix))
    val y = b.filter(_.startsWith(prefix))
    x.nonEmpty && y.nonEmpty && (x intersect y).isEmpty

  /** One initials string is a prefix of the other (`j` and `jr`), both non-empty. */
  private def initialsCompatible(a: String, b: String): Boolean =
    a.nonEmpty && b.nonEmpty && (a.startsWith(b) || b.startsWith(a))

  /** Coauthor identities: `surname|firstInitial` of each usable coauthor name. */
  private def coauthorKeys(c: MentionContext): Set[String] =
    Option(c.coauthorNames)
      .getOrElse(Vector.empty)
      .map(NameNormalizer.parse)
      .filterNot(_.isEmpty)
      .map(_.surnameInitialKey)
      .toSet

  def compute(a: MentionContext, b: MentionContext): Map[String, Double] =
    val ma = Option(a).map(_.mention).orNull
    val mb = Option(b).map(_.mention).orNull
    val na = ResearcherBlocking.nameOf(ma)
    val nb = ResearcherBlocking.nameOf(mb)

    val bothNames     = !na.isEmpty && !nb.isEmpty
    val ga            = na.givenTokens.headOption.getOrElse("")
    val gb            = nb.givenTokens.headOption.getOrElse("")
    val fullA         = TextFold.codePointLength(ga) > 1
    val fullB         = TextFold.codePointLength(gb) > 1
    val givenBoth     = bothNames && fullA && fullB
    val givenConflict =
      givenBoth && ga != gb && !ga.startsWith(gb) && !gb.startsWith(ga)

    val idsA = ids(ma)
    val idsB = ids(mb)
    val affA = affiliations(ma)
    val affB = affiliations(mb)
    val coA  = if a == null then Set.empty[String] else coauthorKeys(a)
    val coB  = if b == null then Set.empty[String] else coauthorKeys(b)

    val yearA = Option(a).flatMap(x => Option(x.year).flatten)
    val yearB = Option(b).flatMap(x => Option(x.year).flatten)
    val venA  = Option(a).flatMap(x => Option(x.venueId).flatten).map(_.trim).filter(_.nonEmpty)
    val venB  = Option(b).flatMap(x => Option(x.venueId).flatten).map(_.trim).filter(_.nonEmpty)
    val years = for x <- yearA; y <- yearB yield math.abs(x.toLong - y.toLong).toDouble

    val sameWork =
      ma != null && mb != null && ma.workId != null && ma.workId == mb.workId
    val sameSource =
      ma != null && mb != null && ma.provenance != null && mb.provenance != null &&
        ma.provenance.sourceDataset == mb.provenance.sourceDataset

    Map(
      SurnameExact       -> ind(bothNames && na.surname == nb.surname),
      SurnameJaroWinkler -> (if bothNames then Similarity.jaroWinkler(na.surname, nb.surname)
                             else 0.0),
      FirstInitialMatch ->
        ind(bothNames && na.firstInitial.nonEmpty && na.firstInitial == nb.firstInitial),
      InitialsCompatible  -> ind(bothNames && initialsCompatible(na.initials, nb.initials)),
      GivenNameExact      -> ind(givenBoth && ga == gb),
      GivenNameConflict   -> ind(givenConflict),
      NameTokenJaccard    -> Similarity.jaccard(na.tokens.toSet, nb.tokens.toSet),
      FullNameJaroWinkler ->
        (if bothNames then Similarity.jaroWinkler(na.tokens.mkString(" "), nb.tokens.mkString(" "))
         else 0.0),
      NamesPresent    -> ind(bothNames),
      HomonymPresent  -> ind(na.homonym.isDefined && nb.homonym.isDefined),
      HomonymConflict ->
        ind(na.homonym.isDefined && nb.homonym.isDefined && na.homonym != nb.homonym),
      SharedResearcherIds    -> (idsA intersect idsB).size.toDouble,
      OrcidConflict          -> ind(namespaceConflict(idsA, idsB, "orcid:")),
      OpenAlexConflict       -> ind(namespaceConflict(idsA, idsB, "openalex:")),
      SharedCoauthorCount    -> (coA intersect coB).size.toDouble,
      CoauthorJaccard        -> Similarity.jaccard(coA, coB),
      SharedAffiliationCount -> (affA intersect affB).size.toDouble,
      AffiliationsPresent    -> ind(affA.nonEmpty && affB.nonEmpty),
      SameWork               -> ind(sameWork),
      YearPresent            -> ind(years.isDefined),
      YearGap                -> years.getOrElse(0.0),
      VenuePresent           -> ind(venA.isDefined && venB.isDefined),
      SameVenue              -> ind(venA.isDefined && venA == venB),
      SameSourceDataset      -> ind(sameSource)
    )
