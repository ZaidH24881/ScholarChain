package scholarchain.entityresolution.policy

import scholarchain.core.MatchEntityType
import scholarchain.entityresolution.{ResearcherFeatures as R, WorkFeatures as W}
import SupplementaryFeatures as S

/** One additive term of a score: `value * weight` (plus `offset`, for centered terms). */
final case class ScoreTerm(name: String, value: Double, weight: Double, offset: Double):
  def contribution: Double = value * weight + offset

/**
 * A match score in `[0, 1]`: the logistic function of `bias + sum(contributions)`. `terms` lists
 * only the terms that applied, in a fixed order, so the score is explainable and deterministic.
 */
final case class Score(value: Double, logit: Double, terms: Vector[ScoreTerm])

/**
 * The versioned scoring policy, [[Version]]. It is a logistic model over the documented features
 * ([[FeatureCatalog]]). The weights below are '''provisional''': hand-set starting values that have
 * not been tuned, to be calibrated on the calibration split of the human gold set only. Decision
 * thresholds are not here: they come from `EntityResolutionConfig` (configuration).
 *
 * Missing values: a term that needs a comparison is applied only when its presence indicator says
 * the comparison could be made (`name.both_present`, `context.year_both_present`,
 * `title.both_present`, `year.both_present`), and a supplementary term only when its key is
 * present. An absent value therefore adds nothing, which is different from a value of 0: a present
 * citation overlap of 0 subtracts [[CitationOffset]].
 *
 * Counts and gaps are capped ([[CoauthorCap]], [[AffiliationCap]], [[ResearcherYearGapCap]],
 * [[WorkYearGapCap]], [[AuthorCountGapCap]]) so one unbounded feature cannot dominate.
 */
object ScoringPolicy:
  /**
   * Must equal the configured `entity-resolution.policy-version` (core). `er-v2` changed the match
   * rules only ([[MatchPolicy]]). `er-v3` (Phase 5 rulings-22) is homonym-free: the
   * `name.homonym_conflict` term leaves the score, and nothing else changes. `er-v4` (Phase 11
   * human rulings 1 and 2, 2026-11-20) adds the generic-title rule ([[MatchPolicy]]) and the
   * coauthor-collision gate ([[CoauthorCollisionUncorroborated]]); no weight changes. Every weight
   * below is the `er-v1` value.
   */
  val Version: String = "er-v4"

  /** The policy before `er-v4`. It is not reproduced by a variant; see `POLICY-AMENDMENTS.md`. */
  val ErV3Version: String = "er-v3"

  /**
   * Score gate of `er-v4` (Phase 11 human ruling 2). Every coauthor identity in `rft-v2` is a
   * `surname|firstInitial` key, so a shared coauthor is only a name collision: weak evidence. When
   * the pair has no independent signal ([[IndependentSignals]]: a shared affiliation, the same
   * venue, or a shared researcher ID), the coauthor terms (`context.shared_coauthor_count` and
   * `context.coauthor_jaccard`) contribute nothing, so a collision on its own can never push a pair
   * over any threshold. The terms stay in [[Score.terms]] with weight 0, and the gate is named in
   * the decision's `rulesFired` ([[MatchPolicy]]). Not applied by the `er-v2` reproduction.
   */
  val CoauthorCollisionUncorroborated: String = "COAUTHOR_COLLISION_UNCORROBORATED"

  /**
   * The independent signals that let the coauthor terms count (ruling 2): a shared affiliation ID,
   * the same venue, or a shared researcher ID (ORCID or OpenAlex). A shared researcher ID already
   * decides the pair on the exact-ID path; it is listed so the score stays consistent. `rft-v2` has
   * no resolved coauthor ID and no topic feature, so neither can be a signal here.
   */
  val IndependentSignals: Vector[String] =
    Vector(R.SharedAffiliationCount, R.SameVenue, R.SharedResearcherIds)

  /** The policy before `er-v3`; reproducible only through the `ErV2` [[PolicyVariant]]. */
  val ErV2Version: String = "er-v2"

  val ResearcherBias: Double       = -6.5
  val CoauthorCap: Double          = 3.0
  val AffiliationCap: Double       = 2.0
  val ResearcherYearGapCap: Double = 20.0

  val WorkBias: Double          = -6.0
  val WorkYearGapCap: Double    = 5.0
  val AuthorCountGapCap: Double = 5.0

  val CitationWeight: Double    = 2.0
  val CitationOffset: Double    = -0.5
  val ReliabilityWeight: Double = 2.0
  val ReliabilityCenter: Double = 0.8
  val AuthorOrderWeight: Double = 0.3

  /**
   * Weights of the researcher name terms, applied only when `name.both_present` is 1. No DBLP
   * homonym feature has a weight (`er-v3`).
   */
  val ResearcherNameWeights: Vector[(String, Double)] = Vector(
    R.SurnameExact        -> 2.5,
    R.FirstInitialMatch   -> 1.0,
    R.InitialsCompatible  -> 1.0,
    R.GivenNameExact      -> 1.5,
    R.GivenNameConflict   -> -3.0,
    R.FullNameJaroWinkler -> 2.0
  )

  /**
   * The `er-v2` weight of `name.homonym_conflict`. It is read only by the `er-v2` reproduction
   * ([[scoreErV2]]), never by the `er-v3` score.
   */
  val ErV2HomonymConflictWeight: Double = -4.0

  /** The `er-v2` name weights: [[ResearcherNameWeights]] then the homonym term, in that order. */
  val ErV2ResearcherNameWeights: Vector[(String, Double)] =
    ResearcherNameWeights :+ (R.HomonymConflict -> ErV2HomonymConflictWeight)

  val SharedCoauthorWeight: Double    = 1.2
  val CoauthorJaccardWeight: Double   = 1.0
  val SharedAffiliationWeight: Double = 1.0
  val ResearcherVenueWeight: Double   = 0.5
  val ResearcherYearGapWeight: Double = -0.15

  val TitleWeights: Vector[(String, Double)] = Vector(
    W.TitleLevenshtein  -> 3.0,
    W.TitleTokenJaccard -> 2.0,
    W.TitleExact        -> 1.5
  )

  val AuthorSurnameWeight: Double  = 1.5
  val FirstAuthorWeight: Double    = 1.0
  val AuthorCountGapWeight: Double = -0.5
  val WorkYearGapWeight: Double    = -0.8
  val WorkVenueWeight: Double      = 0.5

  private def sigmoid(z: Double): Double = 1.0 / (1.0 + math.exp(-z))

  private def get(f: Map[String, Double], name: String): Double = f.getOrElse(name, 0.0)

  private def term(name: String, value: Double, weight: Double): ScoreTerm =
    ScoreTerm(name, value, weight, 0.0)

  private def supplementaryTerms(s: Map[String, Double]): Vector[ScoreTerm] =
    Vector(
      s.get(S.BothFirstAuthor).map(term(S.BothFirstAuthor, _, AuthorOrderWeight)),
      s.get(S.BothLastAuthor).map(term(S.BothLastAuthor, _, AuthorOrderWeight)),
      s.get(S.CitationOverlap)
        .map(v => ScoreTerm(S.CitationOverlap, v, CitationWeight, CitationOffset)),
      s.get(S.MinSourceReliability)
        .map(v =>
          ScoreTerm(
            S.MinSourceReliability,
            v,
            ReliabilityWeight,
            -ReliabilityWeight * ReliabilityCenter
          )
        )
    ).flatten

  private def finish(bias: Double, terms: Vector[ScoreTerm]): Score =
    val logit = terms.foldLeft(bias)(_ + _.contribution)
    Score(sigmoid(logit), logit, terms)

  /**
   * Score of a researcher (author mention) pair from `rft-v2` and `sfx-v3` features. The `sfx-v3`
   * internal-contradiction indicators and `order.distinct_positions` are rule evidence and add no
   * score term.
   */
  def researcher(f: Map[String, Double], supplementary: Map[String, Double]): Score =
    researcherWith(ResearcherNameWeights, f, supplementary, collisionGate = true)

  /**
   * Whether the `er-v4` coauthor-collision gate applies: the pair shares at least one coauthor key
   * (always a `surname|firstInitial` collision in `rft-v2`) and has none of the
   * [[IndependentSignals]].
   */
  def collisionGated(f: Map[String, Double]): Boolean =
    get(f, R.SharedCoauthorCount) > 0.0 && !IndependentSignals.exists(get(f, _) > 0.0)

  private def researcherWith(
      nameWeights: Vector[(String, Double)],
      f: Map[String, Double],
      supplementary: Map[String, Double],
      collisionGate: Boolean
  ): Score =
    val names =
      if get(f, R.NamesPresent) > 0.0 then nameWeights.map((n, w) => term(n, get(f, n), w))
      else Vector.empty
    val gated                           = collisionGate && collisionGated(f)
    val (coauthorWeight, jaccardWeight) =
      if gated then (0.0, 0.0) else (SharedCoauthorWeight, CoauthorJaccardWeight)
    val context = Vector(
      term(
        R.SharedCoauthorCount,
        math.min(get(f, R.SharedCoauthorCount), CoauthorCap),
        coauthorWeight
      ),
      term(R.CoauthorJaccard, get(f, R.CoauthorJaccard), jaccardWeight),
      term(
        R.SharedAffiliationCount,
        math.min(get(f, R.SharedAffiliationCount), AffiliationCap),
        SharedAffiliationWeight
      ),
      term(R.SameVenue, get(f, R.SameVenue), ResearcherVenueWeight)
    )
    val years =
      if get(f, R.YearPresent) > 0.0 then
        Vector(
          term(
            R.YearGap,
            math.min(get(f, R.YearGap), ResearcherYearGapCap),
            ResearcherYearGapWeight
          )
        )
      else Vector.empty
    finish(ResearcherBias, names ++ context ++ years ++ supplementaryTerms(supplementary))

  /** Score of a work pair from `wft-v2` and `sfx-v3` features. */
  def work(f: Map[String, Double], supplementary: Map[String, Double]): Score =
    val titles =
      if get(f, W.TitlesPresent) > 0.0 then TitleWeights.map((n, w) => term(n, get(f, n), w))
      else Vector.empty
    val authors = Vector(
      term(W.AuthorSurnameJaccard, get(f, W.AuthorSurnameJaccard), AuthorSurnameWeight),
      term(W.FirstAuthorSurname, get(f, W.FirstAuthorSurname), FirstAuthorWeight),
      term(
        W.AuthorCountGap,
        math.min(get(f, W.AuthorCountGap), AuthorCountGapCap),
        AuthorCountGapWeight
      ),
      term(W.SameVenue, get(f, W.SameVenue), WorkVenueWeight)
    )
    val years =
      if get(f, W.YearPresent) > 0.0 then
        Vector(term(W.YearGap, math.min(get(f, W.YearGap), WorkYearGapCap), WorkYearGapWeight))
      else Vector.empty
    finish(WorkBias, titles ++ authors ++ years ++ supplementaryTerms(supplementary))

  def score(
      entityType: MatchEntityType,
      f: Map[String, Double],
      supplementary: Map[String, Double]
  ): Score =
    entityType match
      case MatchEntityType.AuthorMention => researcher(f, supplementary)
      case MatchEntityType.Work          => work(f, supplementary)

  /**
   * The `er-v2` score, kept so `er-v2` decisions stay reproducible: [[score]] plus the
   * `name.homonym_conflict` term (weight [[ErV2HomonymConflictWeight]]) after the other name terms.
   * Work scores are unchanged. Only the `ErV2` [[PolicyVariant]] reads it.
   */
  private[policy] def scoreErV2(
      entityType: MatchEntityType,
      f: Map[String, Double],
      supplementary: Map[String, Double]
  ): Score =
    entityType match
      case MatchEntityType.AuthorMention =>
        researcherWith(ErV2ResearcherNameWeights, f, supplementary, collisionGate = false)
      case MatchEntityType.Work => work(f, supplementary)
