package scholarchain.entityresolution.policy

import scholarchain.core.*
import scholarchain.entityresolution.{ErFixtures, MentionContext, ResearcherFeatures as R}
import PolicyFixtures.*

/**
 * Rulings-09 item 1: `SAME_WORK_DISTINCT_POSITIONS` fires only for two mentions of one work from
 * the same source dataset at different, known author positions. Every case uses real mention
 * records, the Hadoop `rft-v2` features, and the `sfx-v3` supplementary features.
 */
class SameWorkPositionsSuite extends munit.FunSuite:

  private val Orcid = "orcid:0000-0002-1825-0097"
  private val Work  = "doi:10.1234/shared-work"

  private def mention(
      source: SourceType,
      rec: String,
      position: Int,
      name: String,
      ids: String*
  ): AuthorMention =
    ErFixtures.mention(source, rec, position, name, workId = Work, researcherIds = ids.toVector)

  private def candidateOf(a: AuthorMention, b: AuthorMention): MatchCandidate =
    val f = R.compute(
      MentionContext(a, Vector.empty, Some(2020), None),
      MentionContext(b, Vector.empty, Some(2020), None)
    )
    assertEquals(f(R.SameWork), 1.0, "fixture mentions must share a work ID")
    def src(m: AuthorMention): SourceType =
      Option(m.provenance).fold(SourceType.Dblp)(_.sourceDataset)
    candidate(MatchEntityType.AuthorMention, a.mentionId, b.mentionId, f, src(a), src(b))

  private def decidePair(a: AuthorMention, b: AuthorMention): PolicyDecision =
    val supp = SupplementaryFeatures.mentions(a, Some(3), b, Some(3), None)
    MatchPolicy.decide(candidateOf(a, b), supp, Cfg, Ctx).fold(e => fail(e), identity)

  test("OpenAlex and Crossref mentions of one DOI work at position 0 sharing an ORCID: accept") {
    val d = decidePair(
      mention(SourceType.OpenAlex, "W100", 0, "Ada Lovelace", Orcid),
      mention(SourceType.Crossref, "10.1234/shared-work", 0, "A. Lovelace", Orcid)
    )
    assertEquals(d.outcome, MatchOutcome.Accepted)
    assertEquals(d.path, MatchPath.ExactId)
    assertEquals(d.decision.reasonCodes, Vector("MATCH_PATH_EXACT_ID", "EXACT_ID_SHARED"))
    assert(!d.decision.rulesFired.contains(MatchPolicy.Rules.SameWork), d.decision.rulesFired)
    assertEquals(d.decision.confidence, 1.0)
  }

  test("one dataset, one work, different positions: still a deterministic reject") {
    val d = decidePair(
      mention(SourceType.Dblp, "conf/a/W1", 0, "Yi Wang"),
      mention(SourceType.Dblp, "conf/a/W1", 2, "Yan Wang")
    )
    assertEquals(d.outcome, MatchOutcome.Rejected)
    assertEquals(d.path, MatchPath.DeterministicBibliographic)
    assertEquals(d.decision.rulesFired, Vector(MatchPolicy.Rules.SameWork))
    // The decision records the real position evidence it relied on.
    assertEquals(d.decision.features(SupplementaryFeatures.DistinctPositions), 1.0)
    assertEquals(d.decision.features(R.SameSourceDataset), 1.0)
  }

  test("one dataset, one work, the same position: the rule does not fire") {
    // Two records of one dataset that place one name at the same position of one work.
    val d = decidePair(
      mention(SourceType.Dblp, "conf/a/W1", 1, "Yi Wang"),
      mention(SourceType.Dblp, "journals/a/W1", 1, "Yi Wang")
    )
    assertEquals(d.decision.features(SupplementaryFeatures.DistinctPositions), 0.0)
    assertNotEquals(d.path, MatchPath.DeterministicBibliographic)
    assert(!d.decision.rulesFired.contains(MatchPolicy.Rules.SameWork))
  }

  test("two datasets, one work, different positions: the rule does not fire; the score decides") {
    // Author order can differ between sources, so positions across datasets are no evidence of
    // two people. Without identifiers, the probabilistic score band decides.
    val d = decidePair(
      mention(SourceType.OpenAlex, "W100", 0, "Yi Wang"),
      mention(SourceType.Crossref, "10.1234/shared-work", 1, "Yi Wang")
    )
    assertEquals(d.decision.features(SupplementaryFeatures.DistinctPositions), 1.0)
    assertEquals(d.decision.features(R.SameSourceDataset), 0.0)
    assertEquals(d.path, MatchPath.Probabilistic)
    assert(!d.decision.rulesFired.contains(MatchPolicy.Rules.SameWork))
    // With a shared ORCID the exact-ID path accepts, with no conflict.
    val linked = decidePair(
      mention(SourceType.OpenAlex, "W100", 0, "Yi Wang", Orcid),
      mention(SourceType.Crossref, "10.1234/shared-work", 1, "Yi Wang", Orcid)
    )
    assertEquals(linked.outcome, MatchOutcome.Accepted)
    assertEquals(linked.path, MatchPath.ExactId)
  }

  test("a missing position or dataset is no evidence: the rule does not fire") {
    // Missing position: an invalid position leaves order.distinct_positions absent.
    val noPos = decidePair(
      mention(SourceType.Dblp, "conf/a/W1", 0, "Yi Wang"),
      mention(SourceType.Dblp, "conf/a/W1", 2, "Yan Wang").copy(position = -1)
    )
    assert(!noPos.decision.features.contains(SupplementaryFeatures.DistinctPositions))
    assertNotEquals(noPos.path, MatchPath.DeterministicBibliographic)

    // Missing dataset: a mention without provenance gives source.same_dataset = 0 and no
    // supplementary position evidence.
    val a      = mention(SourceType.Dblp, "conf/a/W1", 0, "Yi Wang")
    val b      = mention(SourceType.Dblp, "conf/a/W1", 2, "Yan Wang").copy(provenance = null)
    val noData = decidePair(a, b)
    assertEquals(noData.decision.features(R.SameSourceDataset), 0.0)
    assertNotEquals(noData.path, MatchPath.DeterministicBibliographic)

    // Source records not read at all: the candidate's features say same work and same dataset,
    // but no position evidence was supplied.
    val c = candidateOf(
      mention(SourceType.Dblp, "conf/a/W1", 0, "Yi Wang"),
      mention(SourceType.Dblp, "conf/a/W1", 2, "Yan Wang")
    )
    val notRead = MatchPolicy.decide(c, Map.empty, Cfg, Ctx).fold(e => fail(e), identity)
    assertEquals(notRead.decision.features(R.SameSourceDataset), 1.0)
    assertNotEquals(notRead.path, MatchPath.DeterministicBibliographic)
    assertEquals(MatchPolicy.sameWorkDistinctPositions(c, Map.empty), false)
  }
