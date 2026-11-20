package scholarchain.tests.adversarial

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import scholarchain.core.*
import scholarchain.core.config.{ConfigLoader, HadoopConfig, OversizeBlockPolicy}
import scholarchain.entityresolution.{BlockingError, OversizeBlocks}
import scholarchain.hadoop.teams.TeamExpansion
import scholarchain.tests.adversarial.Adv.*

/**
 * Phase 11 work order 01, categories 5 and 9: very large blocking groups through the production
 * `OversizeBlocks.partition` (the function the J04 reducer calls), and large-team pair expansion
 * through the production `TeamExpansion` (the functions the J06 mapper calls), including the
 * configured team threshold, what happens above it, and the configuration limits.
 */
class TeamAndBlockingAdversarialSuite extends munit.FunSuite:

  private def loadHadoop(hocon: String) =
    val f = Files.createTempFile("scholarchain-adv-limits", ".conf")
    Files.writeString(f, hocon, StandardCharsets.UTF_8)
    f.toFile.deleteOnExit()
    ConfigLoader.loadHadoop(Map(ConfigLoader.ConfigFileEnv -> f.toString))

  private def ids(n: Int): Vector[String] = (0 until n).toVector.map(i => f"m$i%06d")

  // ---- 5. very large blocking groups ----------------------------------------------------------------

  test(
    "5. a 100001-member block at max 1000 splits into 101 balanced sub-blocks with exact pair counts"
  ) {
    val n        = 100001
    val members  = ids(n)
    val shuffled = new scala.util.Random(11L).shuffle(members)
    val p        = OversizeBlocks
      .partition("blk", shuffled, identity[String], 1000, OversizeBlockPolicy.Split)
      .fold(e => fail(e.message), identity)
    // k = ceil(100001 / 1000) = 101; base = 100001 / 101 = 990, extra = 100001 mod 101 = 11.
    assert(p.oversize)
    assertEquals(p.memberCount, n)
    assertEquals(p.blocks.size, 101)
    assertEquals(p.blocks.map(_.members.size), Vector.fill(11)(991) ++ Vector.fill(90)(990))
    assert(p.blocks.forall(_.members.size <= 1000))
    assertEquals(p.blocks.map(_.key), (1 to 101).map(i => s"blk#$i/101").toVector)
    // Every member exactly once, in contiguous runs of the ordinal order.
    assertEquals(p.blocks.flatMap(_.members), members)
    val compared = 11L * (991L * 990L / 2L) + 90L * (990L * 989L / 2L)
    assertEquals(p.comparedPairCount, compared)
    assertEquals(p.comparedPairCount + p.uncomparedPairCount, 100001L * 100000L / 2L)
    // The result depends only on the member set, never on arrival order.
    val again = OversizeBlocks
      .partition("blk", members.reverse, identity[String], 1000, OversizeBlockPolicy.Split)
      .fold(e => fail(e.message), identity)
    assertEquals(again, p)
  }

  test("5. a block of exactly max-block-size is not split; one more member splits it 501 and 500") {
    val atMax = OversizeBlocks
      .partition("k", ids(1000), identity[String], 1000, OversizeBlockPolicy.Split)
      .fold(e => fail(e.message), identity)
    assertEquals((atMax.oversize, atMax.blocks.size, atMax.blocks.head.key), (false, 1, "k"))
    assertEquals((atMax.comparedPairCount, atMax.uncomparedPairCount), (499500L, 0L))
    val over = OversizeBlocks
      .partition("k", ids(1001), identity[String], 1000, OversizeBlockPolicy.Split)
      .fold(e => fail(e.message), identity)
    assertEquals((over.oversize, over.blocks.map(_.members.size)), (true, Vector(501, 500)))
    // 501 * 500 = 250500 cross pairs are never compared, and that loss is counted.
    assertEquals(over.uncomparedPairCount, 501L * 500L)
  }

  test(
    "5. duplicate (also after trimming) and blank member IDs, out-of-range sizes, and TRUNCATE are typed errors"
  ) {
    def part(ms: Seq[String], max: Int = 10, pol: OversizeBlockPolicy = OversizeBlockPolicy.Split) =
      OversizeBlocks.partition("k", ms, identity[String], max, pol)
    assertEquals(part(Seq("a", "b", "a")), Left(BlockingError.DuplicateMemberId("a")))
    assertEquals(part(Seq("a", " a ", "b")), Left(BlockingError.DuplicateMemberId("a")))
    assertEquals(part(Seq("a", "  ", "b")), Left(BlockingError.MissingMemberId))
    assertEquals(part(Seq("a", null, "b")), Left(BlockingError.MissingMemberId))
    assertEquals(part(Seq("a", "b"), max = 1), Left(BlockingError.InvalidMaxBlockSize(1)))
    val over = HadoopConfig.MaxBlockSizeLimit + 1
    assertEquals(part(Seq("a", "b"), max = over), Left(BlockingError.InvalidMaxBlockSize(over)))
    // TRUNCATE is refused for a block of any size, never silently dropping members.
    assertEquals(
      part(Seq("a", "b"), pol = OversizeBlockPolicy.Truncate).left.map(_.code),
      Left("UNSUPPORTED_OVERSIZE_POLICY")
    )
  }

  test(
    "5. a max-block-size outside [2, MaxBlockSizeLimit] is a configuration error naming the key"
  ) {
    Seq(1, HadoopConfig.MaxBlockSizeLimit + 1).foreach { v =>
      val r = loadHadoop(s"hadoop.blocking.max-block-size = $v")
      assert(r.left.exists(_.exists(_.path == "hadoop.blocking.max-block-size")), s"$v: $r")
    }
  }

  // ---- 9. large-team pair expansion -----------------------------------------------------------------

  private def team(n: Int, s: scholarchain.hadoop.TaskSettings = settings()): WorkRecord =
    crossrefWork(
      s"10.5555/adv.team$n",
      s"Team of $n",
      (1 to n).map(i => s"Given${('a' + i % 26).toChar}$i Family$i"),
      Some(2022),
      s
    )

  test(
    "9. pair expansion emits exactly n(n-1)/2 distinct, ordered, provenance-carrying pairs for n = 0 to 7"
  ) {
    val st = settings()
    (0 to 7).foreach { n =>
      val w  = if n == 0 then team(1).copy(authors = Vector.empty) else team(n)
      val ps = TeamExpansion.pairs(w, st).toVector
      assertEquals(ps.size.toLong, MentionTeam.pairCount(n), s"n=$n")
      assertEquals(ps.size, n * (n - 1) / 2, s"n=$n")
      assertEquals(ps.map(p => (p.mentionA, p.mentionB)).distinct.size, ps.size, s"n=$n")
      assert(
        ps.forall(p => p.mentionA < p.mentionB && p.teamSize == n && p.workId == w.workId),
        s"n=$n"
      )
      assert(ps.forall(_.provenance.policyVersion.contains(st.policyVersion)), s"n=$n")
      val t = TeamExpansion.team(w, st)
      assertEquals(t.expectedPairCount, MentionTeam.pairCount(n))
      assertEquals(
        t.pairExpansion,
        if n >= 2 then PairExpansion.Full else PairExpansion.NotApplicable
      )
      assertEquals(TeamExpansion.authorPapers(w, st).size, n)
    }
  }

  test("9. the expected pair count is exact in Long arithmetic beyond the Int range") {
    assertEquals(MentionTeam.pairCount(65536), 2147450880L)
    assertEquals(MentionTeam.pairCount(65537), 2147516416L) // > Int.MaxValue
    assertEquals(MentionTeam.pairCount(HadoopConfig.OversizeTeamThresholdLimit), 4999950000L)
    assertEquals(
      MentionTeam.pairCount(Int.MaxValue),
      Int.MaxValue.toLong * (Int.MaxValue.toLong - 1L) / 2L
    )
    assertEquals(MentionTeam.pairCount(-3), 0L)
  }

  test(
    "9. at threshold 5 a team of 5 is not oversize, a team of 6 is, and both are fully expanded with a report"
  ) {
    val st  = settings(hadoopConfig("hadoop.teams.oversize-team-threshold = 5"))
    val at  = team(5, st)
    val big = team(6, st)
    assert(!TeamExpansion.isOversize(5, st))
    assert(TeamExpansion.isOversize(6, st))
    assertEquals(TeamExpansion.pairs(at, st).size, 10)
    assertEquals(TeamExpansion.pairs(big, st).size, 15)
    assertEquals(TeamExpansion.team(big, st).pairExpansion, PairExpansion.Full)
    val r = TeamExpansion.oversizeReport(big, 15L, st)
    assertEquals(
      (r.workId, r.teamSize, r.expectedPairCount, r.emittedPairCount, r.threshold),
      (big.workId, 6, 15L, 15L, 5)
    )
  }

  test(
    "9. a team threshold outside [2, OversizeTeamThresholdLimit] is a configuration error naming the key"
  ) {
    Seq(1, HadoopConfig.OversizeTeamThresholdLimit + 1).foreach { v =>
      val r = loadHadoop(s"hadoop.teams.oversize-team-threshold = $v")
      assert(r.left.exists(_.exists(_.path == "hadoop.teams.oversize-team-threshold")), s"$v: $r")
    }
    assert(
      loadHadoop(
        s"hadoop.teams.oversize-team-threshold = ${HadoopConfig.OversizeTeamThresholdLimit}"
      ).isRight
    )
  }
