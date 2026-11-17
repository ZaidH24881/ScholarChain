package scholarchain.entityresolution.policy

import scholarchain.core.*
import scholarchain.core.config.{
  AdjudicationBudget,
  AdjudicationConfig,
  AdjudicationProvider,
  EntityResolutionConfig
}
import scholarchain.entityresolution.{ErFixtures, ResearcherFeatures, WorkFeatures}

/** Candidate builders for policy tests. No gold labels are involved. */
object PolicyFixtures:
  /**
   * The packaged provisional values, written out so a test can vary one of them. Adjudication is
   * the packaged default: provider `none`, no budget.
   */
  val Cfg: EntityResolutionConfig =
    EntityResolutionConfig("er-v3", 0.93, 0.35, 0.65, 0.93, 0, None, AdjudicationConfig.Disabled)

  /** Name of the API-key variable in test configurations; tests never set it in the real env. */
  val TestKeyEnv: String = "SCHOLARCHAIN_TEST_ONLY_ADJ_KEY"

  /** A test budget: 3 and 15 USD per million input and output tokens, 256 output tokens. */
  def budget(maxRunUsd: BigDecimal = BigDecimal(5)): AdjudicationBudget =
    AdjudicationBudget(BigDecimal(3), BigDecimal(15), maxRunUsd, 256)

  /** `Cfg` with a provider, a model, a call limit, and a budget. */
  def adjudicationCfg(
      provider: AdjudicationProvider,
      model: String,
      maxCalls: Int,
      b: Option[AdjudicationBudget] = Some(budget())
  ): EntityResolutionConfig =
    Cfg.copy(
      llmMaxCalls = maxCalls,
      adjudicationModelId = Some(model),
      adjudication = AdjudicationConfig(provider, b)
    )

  val Ctx: DecisionContext = DecisionContext(ErFixtures.RunIdV, "2026-11-16T00:00:00Z")

  def researcherFeatures(overrides: (String, Double)*): Map[String, Double] =
    ResearcherFeatures.Names.map(_ -> 0.0).toMap ++ overrides

  def workFeatures(overrides: (String, Double)*): Map[String, Double] =
    WorkFeatures.Names.map(_ -> 0.0).toMap ++ overrides

  def mentionId(i: Int, source: SourceType = SourceType.Dblp): String =
    AuthorMentionId.derive(source, s"conf/x/A$i", 0)

  def candidate(
      entityType: MatchEntityType,
      a: String,
      b: String,
      features: Map[String, Double],
      leftSource: SourceType = SourceType.Dblp,
      rightSource: SourceType = SourceType.Dblp,
      featureSetVersion: Option[String] = None
  ): MatchCandidate =
    val fsv    = featureSetVersion.getOrElse(MatchPolicy.featureSetVersion(entityType))
    val (l, r) = if a.compareTo(b) < 0 then (a, b) else (b, a)
    val id = MatchCandidateId.derive(entityType, l, r, fsv, "hadoop-v1").fold(sys.error, identity)
    MatchCandidate(
      RecordKind.MatchCandidate.current,
      id,
      entityType,
      l,
      r,
      leftSource,
      rightSource,
      Vector("rbk-v2:sfi:wang|y"),
      features,
      fsv,
      Provenance(
        SourceType.ScholarChain,
        "crossref-2026-11-12_dblp-2026-11-01",
        id,
        ErFixtures.RunIdV,
        Some("hadoop-v1"),
        None,
        RecordKind.MatchCandidate.current
      )
    )

  def researcher(
      features: Map[String, Double],
      leftSource: SourceType = SourceType.Dblp,
      rightSource: SourceType = SourceType.Dblp
  ): MatchCandidate =
    candidate(
      MatchEntityType.AuthorMention,
      mentionId(1, leftSource),
      mentionId(2, rightSource),
      features,
      leftSource,
      rightSource
    )

  def work(features: Map[String, Double]): MatchCandidate =
    candidate(MatchEntityType.Work, "doi:10.1000/a", "doi:10.1000/b", features)

  import ResearcherFeatures as R

  /** Same full name on both sides, no context. */
  val sameFullName: Map[String, Double] = researcherFeatures(
    R.NamesPresent        -> 1.0,
    R.SurnameExact        -> 1.0,
    R.SurnameJaroWinkler  -> 1.0,
    R.FirstInitialMatch   -> 1.0,
    R.InitialsCompatible  -> 1.0,
    R.GivenNameExact      -> 1.0,
    R.NameTokenJaccard    -> 1.0,
    R.FullNameJaroWinkler -> 1.0,
    R.YearPresent         -> 1.0,
    R.YearGap             -> 2.0,
    R.VenuePresent        -> 1.0,
    R.SameVenue           -> 1.0,
    R.SameSourceDataset   -> 1.0
  )

  /** `Li X` against `Li Xiang`-style names whose full given names conflict. */
  val givenNameConflict: Map[String, Double] = sameFullName ++ Map(
    R.GivenNameExact      -> 0.0,
    R.GivenNameConflict   -> 1.0,
    R.NameTokenJaccard    -> (1.0 / 3.0),
    R.FullNameJaroWinkler -> 0.86,
    R.YearGap             -> 11.0
  )
