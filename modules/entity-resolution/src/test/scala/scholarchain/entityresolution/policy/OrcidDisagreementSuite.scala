package scholarchain.entityresolution.policy

import scholarchain.core.*
import scholarchain.core.config.ScoreBand
import scholarchain.entityresolution.{ErFixtures, MentionContext, ResearcherFeatures as R}
import scholarchain.entityresolution.adjudication.Adjudication
import PolicyFixtures.*

/**
 * Rulings-08 item 3: two mentions with different validated ORCIDs are REJECTED (strong negative
 * evidence, reason `ORCID_DISAGREEMENT`), and CONFLICT is reserved for authoritative identifiers
 * that contradict each other about one entity.
 */
class OrcidDisagreementSuite extends munit.FunSuite:

  private val OrcidA = "orcid:0000-0002-1825-0097"
  private val OrcidB = "orcid:0000-0001-5109-3700"

  private def scored(c: MatchCandidate, value: Double, supp: Map[String, Double] = Map.empty) =
    MatchPolicy
      .decideScored(c, supp, Score(value, 0.0, Vector.empty), Cfg, Ctx)
      .fold(e => fail(e), identity)

  /** Decide a real mention pair: Hadoop features plus the `sfx-v2` supplementary features. */
  private def decidePair(a: AuthorMention, b: AuthorMention): PolicyDecision =
    val f = R.compute(
      MentionContext(a, Vector.empty, Some(2020), None),
      MentionContext(b, Vector.empty, Some(2021), None)
    )
    assertEquals(f(R.SameWork), 0.0, "fixture mentions must be on different works")
    val supp = SupplementaryFeatures.mentions(a, Some(1), b, Some(1), None)
    val c    = candidate(
      MatchEntityType.AuthorMention,
      a.mentionId,
      b.mentionId,
      f,
      a.provenance.sourceDataset,
      b.provenance.sourceDataset
    )
    MatchPolicy.decide(c, supp, Cfg, Ctx).fold(e => fail(e), identity)

  /** A mention on its own work (distinct work IDs, so no same-work rule fires). */
  private def ada(source: SourceType, rec: String, ids: String*): AuthorMention =
    ErFixtures.mention(
      source,
      rec,
      0,
      "Ada Lovelace",
      workId = s"work:${source.wire}:$rec",
      researcherIds = ids.toVector
    )

  test("different ORCIDs with a score in the accept band are a reject with ORCID_DISAGREEMENT") {
    val d = scored(researcher(sameFullName + (R.OrcidConflict -> 1.0)), 0.99)
    assertEquals(d.band, ScoreBand.Accept)
    assertEquals(d.outcome, MatchOutcome.Rejected)
    assertEquals(d.path, MatchPath.ExactId)
    assertEquals(
      d.decision.reasonCodes.take(2),
      Vector("MATCH_PATH_EXACT_ID", "ORCID_DISAGREEMENT")
    )
    assertEquals(MatchPolicy.Rules.OrcidDisagreement, MatchPolicy.Rules.disagreement("ORCID"))
    assertEquals(d.decision.confidence, 1.0)
    // Ahead of a deterministic accept: the same DBLP person key with different ORCIDs. Only the
    // er-v2 reproduction has a researcher deterministic accept (er-v3 removed it).
    val det = MatchPolicy
      .decideScored(
        researcher(sameFullName ++ Map(R.HomonymPresent -> 1.0, R.OrcidConflict -> 1.0)),
        Map.empty,
        Score(0.99, 0.0, Vector.empty),
        Cfg,
        Ctx,
        PolicyVariant.ErV2
      )
      .fold(e => fail(e), identity)
    assertEquals(det.outcome, MatchOutcome.Rejected)
    assertEquals(det.path, MatchPath.ExactId)
    assert(det.decision.reasonCodes.contains("ORCID_DISAGREEMENT"))
    assert(det.decision.rulesFired.contains(MatchPolicy.Rules.DblpPersonKeyEqual))
  }

  test("different ORCIDs with a score in the LLM band are a reject, not adjudication-eligible") {
    val d = scored(researcher(sameFullName + (R.OrcidConflict -> 1.0)), 0.80)
    assertEquals(d.band, ScoreBand.LlmAdjudication)
    assertEquals(d.outcome, MatchOutcome.Rejected)
    assertEquals(d.path, MatchPath.ExactId)
    assert(d.decision.reasonCodes.contains("ORCID_DISAGREEMENT"))
    assert(!d.decision.reasonCodes.contains(MatchPolicy.Rules.LlmBandPending))
    assert(!Adjudication.eligible(d))
  }

  test("different ORCIDs on real mention records are a reject") {
    val d = decidePair(
      ada(SourceType.Dblp, "conf/a/1", OrcidA),
      ada(SourceType.Dblp, "conf/a/2", OrcidB)
    )
    assertEquals(d.outcome, MatchOutcome.Rejected)
    assertEquals(d.path, MatchPath.ExactId)
    assert(d.decision.reasonCodes.contains("ORCID_DISAGREEMENT"))
  }

  test("one mention carrying two ORCIDs is a conflict") {
    val two = ada(SourceType.OpenAlex, "W1", OrcidA, OrcidB)
    val one = ada(SourceType.Dblp, "conf/a/1", OrcidA)
    val d   = decidePair(two, one)
    assertEquals(d.outcome, MatchOutcome.Conflict)
    assertEquals(d.path, MatchPath.ExactId)
    assertEquals(d.exact.internal, Vector("ORCID"))
    assertEquals(
      d.decision.reasonCodes,
      Vector("MATCH_PATH_EXACT_ID", MatchPolicy.Rules.ExactIdInternalConflict)
    )
    assert(d.decision.rulesFired.contains("EXACT_ID_INTERNAL_CONFLICT:ORCID"))
    assertEquals(d.decision.features(SupplementaryFeatures.InternalOrcidConflict), 1.0)
    assertEquals(d.decision.confidence, 0.0)
    // Even against a mention with a third ORCID, the contradiction wins over the disagreement.
    val third =
      decidePair(two, ada(SourceType.Dblp, "conf/a/3", "orcid:0000-0003-1415-9269"))
    assertEquals(third.outcome, MatchOutcome.Conflict)
  }

  test("one ORCID mapped to two OpenAlex author IDs is a conflict") {
    // Across two mentions: the shared ORCID names one person, the OpenAlex IDs disagree.
    val across = decidePair(
      ada(SourceType.OpenAlex, "W1", OrcidA, "openalex:A111"),
      ada(SourceType.OpenAlex, "W2", OrcidA, "openalex:A222")
    )
    assertEquals(across.outcome, MatchOutcome.Conflict)
    assertEquals(across.path, MatchPath.ExactId)
    assert(across.decision.rulesFired.contains("EXACT_ID_CONFLICT:OPENALEX_AUTHOR"))
    // Within one mention: one ORCID carried with two OpenAlex author IDs.
    val within = decidePair(
      ada(SourceType.OpenAlex, "W3", OrcidA, "openalex:A111", "openalex:A222"),
      ada(SourceType.Dblp, "conf/a/1", OrcidA)
    )
    assertEquals(within.outcome, MatchOutcome.Conflict)
    assertEquals(within.exact.internal, Vector("OPENALEX_AUTHOR"))
  }

  test("a shared OpenAlex author ID with different ORCIDs is a conflict, not a reject") {
    val d = decidePair(
      ada(SourceType.OpenAlex, "W1", OrcidA, "openalex:A111"),
      ada(SourceType.OpenAlex, "W2", OrcidB, "openalex:A111")
    )
    assertEquals(d.outcome, MatchOutcome.Conflict)
    assert(d.decision.rulesFired.contains("EXACT_ID_CONFLICT:ORCID"))
  }

  test("a shared ORCID with no contradiction is still an accept") {
    val d = decidePair(
      ada(SourceType.Dblp, "conf/a/1", OrcidA),
      ada(SourceType.OpenAlex, "W1", OrcidA, "openalex:A111")
    )
    assertEquals(d.outcome, MatchOutcome.Accepted)
    assertEquals(d.path, MatchPath.ExactId)
    assertEquals(d.decision.confidence, 1.0)
    assertEquals(d.decision.features(SupplementaryFeatures.InternalOrcidConflict), 0.0)
    assertEquals(d.decision.features(SupplementaryFeatures.InternalOpenAlexConflict), 0.0)
  }
