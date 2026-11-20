package scholarchain.entityresolution.policy

import scholarchain.core.*
import scholarchain.core.config.ScoreBand
import scholarchain.entityresolution.{ResearcherFeatures as R, WorkFeatures as W}
import PolicyFixtures.*

class MatchPolicySuite extends munit.FunSuite:

  private def decide(
      c: MatchCandidate,
      cfg: scholarchain.core.config.EntityResolutionConfig = Cfg,
      supp: Map[String, Double] = Map.empty
  ) =
    MatchPolicy.decide(c, supp, cfg, Ctx).fold(e => fail(e), identity)

  /** Known, different author positions (`sfx-v3`). */
  private val distinctPositions = Map(SupplementaryFeatures.DistinctPositions -> 1.0)

  private def scored(c: MatchCandidate, value: Double) =
    MatchPolicy
      .decideScored(c, Map.empty, Score(value, 0.0, Vector.empty), Cfg, Ctx)
      .fold(e => fail(e), identity)

  test("a shared researcher ID is an exact-ID accept with full confidence") {
    val d = decide(researcher(sameFullName + (R.SharedResearcherIds -> 1.0)))
    assertEquals(d.outcome, MatchOutcome.Accepted)
    assertEquals(d.path, MatchPath.ExactId)
    assertEquals(d.decision.confidence, 1.0)
    assertEquals(d.decision.reasonCodes.head, "MATCH_PATH_EXACT_ID")
  }

  test("a shared ID together with a conflicting ID is a conflict, never a merge") {
    val d = decide(
      researcher(sameFullName ++ Map(R.SharedResearcherIds -> 1.0, R.OrcidConflict -> 1.0))
    )
    assertEquals(d.outcome, MatchOutcome.Conflict)
    assertEquals(d.path, MatchPath.ExactId)
    assert(
      d.decision.rulesFired.contains("EXACT_ID_CONFLICT:ORCID"),
      d.decision.rulesFired.toString
    )
    assertEquals(d.decision.confidence, 0.0)
  }

  test("a shared ID on two positions of one work in one dataset is a conflict") {
    val d = decide(
      researcher(sameFullName ++ Map(R.SharedResearcherIds -> 1.0, R.SameWork -> 1.0)),
      supp = distinctPositions
    )
    assertEquals(d.outcome, MatchOutcome.Conflict)
  }

  test("an ORCID disagreement is a reject with strong or weak other evidence, never a conflict") {
    val strong = decide(
      researcher(
        sameFullName ++ Map(
          R.OrcidConflict       -> 1.0,
          R.SharedCoauthorCount -> 2.0,
          R.CoauthorJaccard     -> 0.5
        )
      )
    )
    assertEquals(strong.band, ScoreBand.Accept)
    assertEquals(strong.outcome, MatchOutcome.Rejected)
    assertEquals(strong.path, MatchPath.ExactId)
    assertEquals(
      strong.decision.reasonCodes,
      Vector("MATCH_PATH_EXACT_ID", MatchPolicy.Rules.OrcidDisagreement, "SCORE_BAND_ACCEPT")
    )
    assertEquals(strong.decision.rulesFired, Vector("EXACT_ID_DISAGREEMENT:ORCID"))

    val weak = decide(researcher(givenNameConflict + (R.OrcidConflict -> 1.0)))
    assertEquals(weak.outcome, MatchOutcome.Rejected)
    assertEquals(weak.path, MatchPath.ExactId)
    assert(weak.decision.reasonCodes.contains(MatchPolicy.Rules.OrcidDisagreement))
  }

  test("two author positions of one work in one dataset are a deterministic reject") {
    val d = decide(researcher(sameFullName + (R.SameWork -> 1.0)), supp = distinctPositions)
    assertEquals(d.outcome, MatchOutcome.Rejected)
    assertEquals(d.path, MatchPath.DeterministicBibliographic)
    assertEquals(d.decision.rulesFired, Vector(MatchPolicy.Rules.SameWork))
  }

  test("er-v3: DBLP homonym numbers never decide a pair; the score does, as without them") {
    val rules        = MatchPolicy.Rules
    val homonymRules = Set(rules.DblpHomonymDistinct, rules.DblpPersonKeyEqual)
    val plain        = decide(researcher(sameFullName))
    val withNumbers  = Vector(
      sameFullName ++ Map(R.HomonymPresent -> 1.0, R.HomonymConflict -> 1.0),
      sameFullName + (R.HomonymPresent -> 1.0)
    )
    withNumbers.foreach { f =>
      val d = decide(researcher(f))
      assertEquals(d.path, MatchPath.Probabilistic)
      assertEquals((d.outcome, d.band, d.score), (plain.outcome, plain.band, plain.score))
      assert(!d.decision.rulesFired.exists(homonymRules.contains), d.toString)
      assert(!d.decision.reasonCodes.exists(homonymRules.contains), d.toString)
      assertEquals(MatchPolicy.deterministic(researcher(f), Map.empty), None)
    }
  }

  test("carry-over 1: an absent profile name is neither a match nor a mismatch") {
    // An ORCID or OpenAlex profile with no name: name.both_present = 0.
    val noName = researcherFeatures(R.YearPresent -> 1.0)
    val d      = decide(researcher(noName, leftSource = SourceType.Orcid))
    assertEquals(d.outcome, MatchOutcome.Unresolved)
    assertEquals(d.path, MatchPath.Probabilistic)
    assert(d.decision.reasonCodes.contains(MatchPolicy.Rules.EvidenceAbsent))
    // Linked only through the exact-ID path.
    val linked =
      decide(researcher(noName + (R.SharedResearcherIds -> 1.0), leftSource = SourceType.Orcid))
    assertEquals(linked.outcome, MatchOutcome.Accepted)
    assertEquals(linked.path, MatchPath.ExactId)
  }

  test("carry-over 2: exactly 0.93 is accepted and never in the LLM band") {
    val d = scored(researcher(sameFullName), 0.93)
    assertEquals(d.band, ScoreBand.Accept)
    assertEquals(d.outcome, MatchOutcome.Accepted)
    assertEquals(d.path, MatchPath.Probabilistic)
    assert(!scholarchain.entityresolution.adjudication.Adjudication.eligible(d))
    val below = scored(researcher(sameFullName), math.nextDown(0.93))
    assertEquals(below.band, ScoreBand.LlmAdjudication)
    assertEquals(below.outcome, MatchOutcome.Unresolved)
  }

  test("carry-over 2: exactly 0.35 is unresolved, 0.65 opens the LLM band, below 0.35 rejects") {
    val atReject = scored(researcher(sameFullName), 0.35)
    assertEquals(atReject.band, ScoreBand.Unresolved)
    assertEquals(atReject.outcome, MatchOutcome.Unresolved)
    assert(atReject.decision.reasonCodes.contains(MatchPolicy.Rules.ScoreUnresolved))

    val atBand = scored(researcher(sameFullName), 0.65)
    assertEquals(atBand.band, ScoreBand.LlmAdjudication)
    assert(atBand.decision.reasonCodes.contains(MatchPolicy.Rules.LlmBandPending))

    val below = scored(researcher(sameFullName), math.nextDown(0.35))
    assertEquals(below.outcome, MatchOutcome.Rejected)
  }

  test("thresholds come from configuration, not from the policy code") {
    val c       = researcher(sameFullName) // score about 0.87
    val default = decide(c)
    assertEquals(default.outcome, MatchOutcome.Unresolved)
    val lowered = decide(c, Cfg.copy(acceptThreshold = 0.80, llmBandMax = 0.80))
    assertEquals(lowered.outcome, MatchOutcome.Accepted)
    assertEquals(lowered.decision.confidence, lowered.score.value)
  }

  test("work pairs: a DOI disagreement is a reject, even against an identical record") {
    val identical = workFeatures(
      W.TitlesPresent        -> 1.0,
      W.TitleExact           -> 1.0,
      W.TitleTokenJaccard    -> 1.0,
      W.TitleLevenshtein     -> 1.0,
      W.AuthorSurnameJaccard -> 1.0,
      W.FirstAuthorSurname   -> 1.0,
      W.YearPresent          -> 1.0
    )
    // er-v4: the title rule needs the generic-title indicator present and 0 (ruling 1).
    val notGeneric = Map(SupplementaryFeatures.GenericTitle -> 0.0)
    val c          =
      decide(work(identical ++ Map(W.DoiPresent -> 1.0, W.DoiConflict -> 1.0)), supp = notGeneric)
    assertEquals(c.outcome, MatchOutcome.Rejected)
    assertEquals(c.path, MatchPath.ExactId)
    assert(c.decision.reasonCodes.contains("DOI_DISAGREEMENT"), c.decision.reasonCodes.toString)
    assert(
      c.decision.rulesFired.contains(MatchPolicy.Rules.WorkBibliographicEqual),
      "the overridden deterministic finding stays visible"
    )
    // A shared arXiv ID with a disagreeing DOI is one work's identifiers contradicting each other.
    val contradiction = decide(
      work(
        identical ++ Map(
          W.DoiPresent   -> 1.0,
          W.DoiConflict  -> 1.0,
          W.ArxivPresent -> 1.0,
          W.ArxivEqual   -> 1.0
        )
      ),
      supp = notGeneric
    )
    assertEquals(contradiction.outcome, MatchOutcome.Conflict)
    val r = decide(
      work(workFeatures(W.TitlesPresent -> 1.0, W.DoiPresent -> 1.0, W.DoiConflict -> 1.0))
    )
    assertEquals(r.outcome, MatchOutcome.Rejected)
    assertEquals(r.path, MatchPath.ExactId)
    val det = decide(work(identical), supp = notGeneric)
    assertEquals(det.outcome, MatchOutcome.Accepted)
    assertEquals(det.path, MatchPath.DeterministicBibliographic)
  }

  test("refuses a mismatched policy version, feature set, unknown feature, or bad value") {
    val c = researcher(sameFullName)
    assert(MatchPolicy.decide(c, Map.empty, Cfg.copy(policyVersion = "er-v1"), Ctx).isLeft)
    val oldSet = candidate(
      MatchEntityType.AuthorMention,
      mentionId(1),
      mentionId(2),
      sameFullName,
      featureSetVersion = Some("rft-v1")
    )
    assert(MatchPolicy.decide(oldSet, Map.empty, Cfg, Ctx).isLeft)
    assert(
      MatchPolicy.decide(researcher(sameFullName + ("x.y" -> 1.0)), Map.empty, Cfg, Ctx).isLeft
    )
    assert(
      MatchPolicy
        .decide(researcher(sameFullName + (R.SurnameJaroWinkler -> 1.5)), Map.empty, Cfg, Ctx)
        .isLeft
    )
    assert(MatchPolicy.decide(researcher(sameFullName - R.SameVenue), Map.empty, Cfg, Ctx).isLeft)
    val badSupp = Map(SupplementaryFeatures.CitationOverlap -> Double.NaN)
    assert(MatchPolicy.decide(c, badSupp, Cfg, Ctx).isLeft)
  }

  test("every decision is a valid core MatchDecision with policy version, path, and provenance") {
    val cases = Vector(
      researcher(sameFullName),
      researcher(givenNameConflict),
      researcher(sameFullName + (R.SharedResearcherIds -> 1.0)),
      researcher(sameFullName + (R.SameWork            -> 1.0)),
      work(workFeatures(W.TitlesPresent -> 1.0, W.DoiConflict -> 1.0, W.DoiPresent -> 1.0))
    )
    cases.foreach { c =>
      val d = decide(c)
      assertEquals(Validation.validate(d.decision), Right(d.decision))
      assertEquals(d.decision.provenance.policyVersion, Some("er-v4"))
      assertEquals(d.decision.provenance.sourceRecordId, c.candidateId)
      assertEquals(d.decision.provenance.runId, Ctx.runId)
      assertEquals(d.decision.sourceId, c.leftId)
      assertEquals(d.decision.targetId, c.rightId)
      assertEquals(MatchPath.fromReasonCodes(d.decision.reasonCodes), Some(d.path))
      assertEquals(d.decision.features(MatchPolicy.ScoreFeature), d.score.value)
      assertEquals(
        Json.decode[MatchDecision](Json.encode(d.decision)),
        Right(d.decision)
      )
    }
  }
