package scholarchain.tests.adversarial

import scala.concurrent.duration.*
import scholarchain.core.*
import scholarchain.core.config.HadoopConfig
import scholarchain.hadoop.*
import scholarchain.hadoop.jobs.JobSpecs
import scholarchain.tests.adversarial.Adv.*

/**
 * Work order 10, case 6: a 520-author work through the real J06 `TeamExpansionMapper` and
 * `TeamExpansionReducer` under LocalJobRunner.
 */
class GiantTeamAdversarialSuite extends munit.FunSuite:
  override val munitTimeout: Duration = 30.minutes

  private val Size    = 520
  private val Giant   = pairs(Size.toLong)
  private val Default = hadoopConfig()

  /** Distinct alphabetic names: index in base 26. */
  private def letters(i: Int): String =
    Iterator
      .iterate(i)(_ / 26)
      .takeWhile(_ > 0)
      .map(n => ('a' + n % 26).toChar)
      .mkString
      .reverse
      .capitalize

  private def fixture(h: HadoopConfig): Vector[WorkRecord] =
    val s = settings(h)
    Vector(
      crossrefWork(
        "10.5555/adv.giant",
        "Giant collaboration",
        (1 to Size).map(i => s"Given${letters(i)} Family${letters(i + 1000)}"),
        Some(2021),
        s
      ),
      crossrefWork("10.5555/adv.solo", "Solo work", Seq("Solo Author"), Some(2020), s),
      crossrefWork("10.5555/adv.trio", "Trio work", Seq("Ann One", "Bob Two", "Cat Three"), None, s)
    )

  private def run(h: HadoopConfig): (Steps, JobReport, Vector[WorkRecord]) =
    val ws  = fixture(h)
    val dir = tempDir("giant-team")
    writeWorks(dir, "works.jsonl", ws)
    val s = steps(h)
    (s, s.steps.teamExpansion(Seq(hpath(dir))), ws)

  private lazy val default = run(Default)

  test("fixture: the giant work has 520 distinct mentions") {
    val giant = fixture(Default).head
    assertEquals(giant.authors.size, Size)
    assertEquals(giant.authors.map(_.mentionId).distinct.size, Size)
    assertEquals(giant.authors.map(_.normalizedName).distinct.size, Size)
  }

  test(
    "EMITTED_PAIRS is exactly the sum of n(n-1)/2, and OVERSIZE_TEAMS counts the giant team once"
  ) {
    val (_, j, _) = default
    assertEquals(Giant, 134940L)
    assertEquals(j.pipeline(Counters.EmittedPairs), Giant + 0L + 3L)
    assertEquals(j.detail("EXPECTED_PAIRS"), Giant + 3L)
    assertEquals(j.pipeline(Counters.OversizeTeams), 1L)
    assertEquals(j.pipeline(Counters.Duplicate), 0L)
    assertEquals(j.pipeline(Counters.Conflict), 0L)
    assertEquals(j.pipeline(Counters.Input), 3L)
    // One team per work, one author-paper record per mention, one pair record per pair.
    assertEquals(j.pipeline(Counters.Accepted), 3L + (Size + 1 + 3).toLong + Giant + 3L)
  }

  test(
    "every pair of the giant team is written once and keeps work ID, year, positions, team size, and provenance"
  ) {
    val (s, _, ws) = default
    val giant      = ws.head
    val ps         = s.records[MentionPairCandidate](JobSpecs.TeamExpansion, Dirs.MentionPairs)
    assertEquals(ps.size.toLong, Giant + 3L)
    val gp = ps.filter(_.workId == giant.workId)
    assertEquals(gp.size.toLong, Giant)
    val position = giant.authors.map(m => m.mentionId -> m.position).toMap
    val keys     = gp.map(p => (p.mentionA, p.mentionB))
    assertEquals(keys.distinct.size.toLong, Giant, "duplicate pair records")
    val ids      = giant.authors.map(_.mentionId).sorted
    val expected = (for i <- ids.indices; k <- (i + 1) until ids.size yield (ids(i), ids(k))).toSet
    assertEquals(keys.toSet, expected)
    gp.foreach { p =>
      assert(p.mentionA < p.mentionB, p)
      assertEquals(p.positionA, position(p.mentionA))
      assertEquals(p.positionB, position(p.mentionB))
      assertEquals(p.year, Some(2021))
      assertEquals(p.teamSize, Size)
      assertEquals(p.provenance.sourceDataset, SourceType.Crossref)
      assertEquals(p.provenance.sourceRecordId, "10.5555/adv.giant")
      assertEquals(p.provenance.snapshot, Snapshots(SourceType.Crossref))
      assertEquals(p.provenance.runId, RunIdV)
      // The pipeline writes the composed record policy version (configured base plus the
      // entity-resolution and hadoop code versions), derived here by the same production function.
      assertEquals(
        p.provenance.policyVersion,
        Some(PipelineVersions.recordPolicyVersion(Default.policyVersion))
      )
      Validation.validate(p).fold(e => fail(s"invalid pair $p: $e"), _ => ())
    }
    val trio = ps.filter(_.workId == ws(2).workId)
    assertEquals(trio.size, 3)
    assert(trio.forall(p => p.year.isEmpty && p.teamSize == 3))
  }

  test("the giant team is reported as oversize and still fully expanded") {
    val (s, _, ws) = default
    val teams      = s.records[MentionTeam](JobSpecs.TeamExpansion, Dirs.MentionTeams)
    assertEquals(teams.size, 3)
    val g = teams.find(_.workId == ws.head.workId).get
    assertEquals(g.mentionIds, ws.head.authors.map(_.mentionId))
    assertEquals(g.teamSize, Size)
    assertEquals(g.expectedPairCount, Giant)
    assertEquals(g.pairExpansion, PairExpansion.Full)
    val reports = s.records[OversizeTeamReport](JobSpecs.TeamExpansion, Dirs.OversizeTeams)
    assertEquals(reports.size, 1)
    val r = reports.head
    assertEquals(
      (r.workId, r.teamSize, r.expectedPairCount, r.emittedPairCount, r.threshold),
      (ws.head.workId, Size, Giant, Giant, Default.teams.oversizeTeamThreshold)
    )
    val aps = s.records[AuthorPaperRecord](JobSpecs.TeamExpansion, Dirs.AuthorPapers)
    assertEquals(aps.count(_.workId == ws.head.workId), Size)
    val stats = s.records[StatRecord](JobSpecs.TeamExpansion, Dirs.Stats)
    assertEquals(stats.filter(_.stat == StatRecord.MaxTeamSize).map(_.value).max, Size.toLong)
    assertEquals(stats.filter(_.stat == StatRecord.MaxPairExpansion).map(_.value).max, Giant)
  }

  test(
    "the oversize threshold only changes reporting: at threshold 520 nothing is oversize and the pairs are identical"
  ) {
    val (s, j, _)  = run(hadoopConfig("hadoop.teams.oversize-team-threshold = 520"))
    val (d, jd, _) = default
    assertEquals(j.pipeline(Counters.OversizeTeams), 0L)
    assertEquals(j.pipeline(Counters.EmittedPairs), jd.pipeline(Counters.EmittedPairs))
    assertEquals(
      s.lines(JobSpecs.TeamExpansion, Dirs.MentionPairs).sorted,
      d.lines(JobSpecs.TeamExpansion, Dirs.MentionPairs).sorted
    )
  }
