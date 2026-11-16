package scholarchain.hadoop

import scholarchain.core.*
import scholarchain.hadoop.TestSupport.*
import scholarchain.hadoop.normalize.{AuthorInput, RecordBuilders}
import scholarchain.hadoop.teams.TeamExpansion

/** Publication teams, author-paper records, and full n(n-1)/2 pair expansion (J06). */
class PairGenerationSuite extends munit.FunSuite:
  private def workOf(n: Int, s: TaskSettings = settings()): WorkRecord =
    val b = RecordBuilders(s)
    b.work(
      SourceType.Dblp,
      s"journals/t/N$n",
      s"A Team of $n.",
      Some(2021),
      None,
      None,
      None,
      (0 until n).toVector
        .map(i => AuthorInput(s"Author Number$i", s"author number$i", Vector.empty, Vector.empty)),
      None
    ).fold(f => fail(f.toString), identity)

  for n <- Seq(0, 1, 2, 3, 5, 17, 150) do
    test(s"a team of $n yields exactly n(n-1)/2 = ${n.toLong * (n - 1) / 2} distinct valid pairs") {
      val s     = settings()
      val w     = workOf(n, s)
      val team  = validOrThrow(TeamExpansion.team(w, s))
      val pairs = TeamExpansion.pairs(w, s).toVector
      assertEquals(pairs.size.toLong, n.toLong * (n - 1) / 2)
      assertEquals(team.expectedPairCount, pairs.size.toLong)
      assertEquals(team.mentionIds, w.authors.map(_.mentionId))
      assertEquals(
        team.pairExpansion,
        if n >= 2 then PairExpansion.Full else PairExpansion.NotApplicable
      )
      assertEquals(pairs.map(p => (p.mentionA, p.mentionB)).distinct.size, pairs.size)
      val positions = w.authors.map(m => m.mentionId -> m.position).toMap
      pairs.foreach { p =>
        validOrThrow(p)
        assert(p.mentionA < p.mentionB)
        assertEquals(p.positionA, positions(p.mentionA))
        assertEquals(p.positionB, positions(p.mentionB))
        assertEquals(p.workId, w.workId)
        assertEquals(p.year, Some(2021))
        assertEquals(p.teamSize, n)
        assertEquals(p.provenance.sourceDataset, SourceType.Dblp)
        assertEquals(p.provenance.sourceRecordId, w.sourceRecordId)
        assertEquals(p.provenance.runId, s.runId)
      }
      val unordered = pairs.map(p => Set(p.positionA, p.positionB)).toSet
      assertEquals(unordered, (for i <- 0 until n; j <- i + 1 until n yield Set(i, j)).toSet)
      val aps = TeamExpansion.authorPapers(w, s)
      assertEquals(aps.map(_.position), (0 until n).toVector)
      aps.foreach(validOrThrow(_))
    }

  test("teams above the threshold are reported as oversize and still expanded in full") {
    val s       = settings(hadoopConfig("hadoop.teams.oversize-team-threshold = 10"))
    val big     = workOf(11, s)
    val atLimit = workOf(10, s)
    assert(TeamExpansion.isOversize(11, s))
    assert(!TeamExpansion.isOversize(10, s))
    assertEquals(TeamExpansion.pairs(big, s).size, 55)
    assertEquals(TeamExpansion.pairs(atLimit, s).size, 45)
    val r = TeamExpansion.oversizeReport(big, 55L, s)
    assertEquals(
      (r.teamSize, r.expectedPairCount, r.emittedPairCount, r.threshold),
      (11, 55L, 55L, 10)
    )
  }
