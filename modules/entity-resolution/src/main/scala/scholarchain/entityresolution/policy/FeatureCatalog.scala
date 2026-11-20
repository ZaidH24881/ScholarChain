package scholarchain.entityresolution.policy

import scholarchain.entityresolution.{ResearcherFeatures as R, WorkFeatures as W}

/**
 * Definition, range, and missing-value handling of one match feature.
 *
 * @param max
 *   inclusive upper bound, or `None` for an unbounded count or gap
 * @param missing
 *   what the value is when an input is absent on either side
 */
final case class FeatureSpec(
    name: String,
    definition: String,
    min: Double,
    max: Option[Double],
    missing: String
):
  def admits(v: Double): Boolean =
    !v.isNaN && !v.isInfinite && v >= min && max.forall(v <= _)

/**
 * The documented feature sets the policy reads, and their validation. Every feature in a candidate
 * must be listed here and lie in its range, or the policy refuses the candidate instead of scoring
 * garbage. The `rft-v2` and `wft-v2` features are computed by `ResearcherFeatures` and
 * `WorkFeatures` (the Hadoop stage writes them); the supplementary `sfx-v4` features are computed
 * by [[SupplementaryFeatures]] at decision time.
 *
 * Missing-value convention of `rft-v2` and `wft-v2`: a comparison that needs a value on both sides
 * is `0.0` when either side lacks it, and a `*_present` indicator says whether it could be made.
 * The scoring policy reads the indicator, so an absent value is never treated as a mismatch.
 * Supplementary features use the stronger convention: an absent value is an absent key, distinct
 * from `0.0`.
 *
 * Work identity. The definition of "same work" (rulings-10 item 2):
 *
 *   - a preprint and its published version are the same work;
 *   - a conference paper and its extended journal version are different works.
 *
 * The features here describe records, not that definition.
 *
 * `context.same_work` is equality of the two mentions' work IDs.
 *
 * The `wft-v2` identifier features compare the records' DOIs and arXiv IDs as written.
 *
 * Two versions of one work usually have two work IDs and may have two DOIs.
 *
 * See `MatchPolicy` for the known gaps.
 */
object FeatureCatalog:
  private val Indicator: Option[Double] = Some(1.0)
  private val UnitRange: Option[Double] = Some(1.0)
  private val Unbounded: Option[Double] = None

  private val ZeroIfEither = "0.0 when either side lacks the value"
  private val Zero         = "0.0"

  private def ind(name: String, definition: String, missing: String): FeatureSpec =
    FeatureSpec(name, definition, 0.0, Indicator, missing)

  private def unit(name: String, definition: String, missing: String): FeatureSpec =
    FeatureSpec(name, definition, 0.0, UnitRange, missing)

  private def count(name: String, definition: String, missing: String): FeatureSpec =
    FeatureSpec(name, definition, 0.0, Unbounded, missing)

  private val FullNamesOnly = "0.0 unless both first given names are full names"

  val Researcher: Vector[FeatureSpec] = Vector(
    ind(R.SurnameExact, "folded surnames are equal", ZeroIfEither),
    unit(R.SurnameJaroWinkler, "Jaro-Winkler of folded surnames", ZeroIfEither),
    ind(R.FirstInitialMatch, "first given initials are equal", ZeroIfEither),
    ind(R.InitialsCompatible, "one initials string is a prefix of the other", ZeroIfEither),
    ind(R.GivenNameExact, "first given names are equal full names", FullNamesOnly),
    ind(
      R.GivenNameConflict,
      "full first given names, neither a prefix of the other",
      FullNamesOnly
    ),
    unit(R.NameTokenJaccard, "Jaccard of folded name tokens", ZeroIfEither),
    unit(R.FullNameJaroWinkler, "Jaro-Winkler of folded full names", ZeroIfEither),
    ind(
      R.NamesPresent,
      "both names yield a surname; when 0, every name feature is absent, not a mismatch",
      "0.0 when either name (including an ORCID or OpenAlex profile name) is absent"
    ),
    ind(R.HomonymPresent, "both names carry a DBLP homonym number", Zero),
    ind(R.HomonymConflict, "both carry different DBLP homonym numbers", Zero),
    count(R.SharedResearcherIds, "shared ORCID or OpenAlex author IDs", "0.0 if either has none"),
    ind(R.OrcidConflict, "both hold ORCIDs and share none", ZeroIfEither),
    ind(R.OpenAlexConflict, "both hold OpenAlex author IDs and share none", ZeroIfEither),
    count(R.SharedCoauthorCount, "shared coauthor surname|initial keys", Zero),
    unit(R.CoauthorJaccard, "Jaccard of coauthor keys", Zero),
    count(R.SharedAffiliationCount, "shared affiliation IDs", Zero),
    ind(R.AffiliationsPresent, "both sides have affiliations", Zero),
    ind(R.SameWork, "both mentions' work IDs are equal (positions not compared)", Zero),
    ind(R.YearPresent, "both works have a year", Zero),
    count(R.YearGap, "absolute year difference", "0.0; read with year_both_present"),
    ind(R.VenuePresent, "both works have a venue", Zero),
    ind(R.SameVenue, "venue IDs are equal (venue compatibility)", ZeroIfEither),
    ind(R.SameSourceDataset, "both mentions come from one dataset", Zero)
  ).sortBy(_.name)

  val Work: Vector[FeatureSpec] = Vector(
    ind(W.TitleExact, "folded titles are equal", ZeroIfEither),
    unit(W.TitleTokenJaccard, "Jaccard of folded title tokens", ZeroIfEither),
    unit(W.TitleLevenshtein, "1 - edit distance / longer length, capped titles", ZeroIfEither),
    ind(W.TitlesPresent, "both titles are usable", Zero),
    ind(W.YearPresent, "both works have a year", Zero),
    count(W.YearGap, "absolute year difference", "0.0; read with year.both_present"),
    ind(W.VenuePresent, "both works have a venue", Zero),
    ind(W.SameVenue, "venue IDs are equal (venue compatibility)", ZeroIfEither),
    ind(W.DoiPresent, "both works have a DOI", Zero),
    ind(W.DoiEqual, "DOIs are equal", ZeroIfEither),
    ind(W.DoiConflict, "both have DOIs and they differ", ZeroIfEither),
    ind(W.ArxivPresent, "both works have an arXiv ID", Zero),
    ind(W.ArxivEqual, "arXiv IDs are equal", ZeroIfEither),
    ind(W.ArxivConflict, "both have arXiv IDs and they differ", ZeroIfEither),
    count(W.AuthorCountGap, "absolute difference of author counts", Zero),
    unit(W.AuthorSurnameJaccard, "Jaccard of author surnames", Zero),
    ind(W.FirstAuthorSurname, "first-author surnames are equal (author order)", ZeroIfEither),
    ind(W.SameSourceDataset, "both works come from one dataset", Zero)
  ).sortBy(_.name)

  val Supplementary: Vector[FeatureSpec] = Vector(
    ind(
      SupplementaryFeatures.BothFirstAuthor,
      "both mentions are at author position 0 (author order)",
      "absent key unless both positions are known"
    ),
    ind(
      SupplementaryFeatures.BothLastAuthor,
      "both mentions are the last author of a team of two or more (author order)",
      "absent key unless both positions and team sizes are known"
    ),
    unit(
      SupplementaryFeatures.CitationOverlap,
      "Jaccard of the two sides' citation neighborhoods",
      "absent key when no citation data is available; absent is not 0.0"
    ),
    unit(
      SupplementaryFeatures.MinSourceReliability,
      "the lower of the two sources' reliability priors (source reliability)",
      "never absent: every candidate names both sources"
    ),
    ind(
      SupplementaryFeatures.InternalOrcidConflict,
      "either mention by itself carries two or more distinct valid ORCIDs (exact ID)",
      "absent key unless both mentions were read; absent is no evidence of a contradiction"
    ),
    ind(
      SupplementaryFeatures.InternalOpenAlexConflict,
      "either mention by itself carries two or more distinct OpenAlex author IDs (exact ID)",
      "absent key unless both mentions were read; absent is no evidence of a contradiction"
    ),
    ind(
      SupplementaryFeatures.DistinctPositions,
      "the two mentions' author positions differ (rule evidence, no score term)",
      "absent key unless both mentions were read with valid positions; absent is no evidence"
    ),
    ind(
      SupplementaryFeatures.GenericTitle,
      "either work title is a listed generic or boilerplate title (rule evidence, no score term)",
      "absent key unless both work records were read; absent means generic is not ruled out"
    ),
    ind(
      SupplementaryFeatures.SourceKeyEqual,
      "both work records come from one dataset with the same source record key (rule evidence)",
      "absent key unless both work records were read; absent is no evidence"
    )
  ).sortBy(_.name)

  /**
   * Check that `features` holds exactly the names of `specs` and every value is in range. With
   * `allowSubset`, absent names are allowed (supplementary features).
   */
  def validate(
      specs: Vector[FeatureSpec],
      features: Map[String, Double],
      allowSubset: Boolean
  ): Either[String, Unit] =
    val byName  = specs.map(s => s.name -> s).toMap
    val unknown = features.keySet.diff(byName.keySet).toVector.sorted
    val absent  = byName.keySet.diff(features.keySet).toVector.sorted
    val bad     = features.toVector.sortBy(_._1).collect {
      case (k, v) if byName.get(k).exists(s => !s.admits(v)) => s"$k=$v"
    }
    if unknown.nonEmpty then Left(s"unknown features: ${unknown.mkString(", ")}")
    else if !allowSubset && absent.nonEmpty then Left(s"missing features: ${absent.mkString(", ")}")
    else if bad.nonEmpty then Left(s"features out of range: ${bad.mkString(", ")}")
    else Right(())
