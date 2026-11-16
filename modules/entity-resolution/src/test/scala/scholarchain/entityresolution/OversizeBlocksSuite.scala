package scholarchain.entityresolution

import scholarchain.core.config.{HadoopConfig, OversizeBlockPolicy}
import OversizeBlockPolicy.{Split, Truncate}

class OversizeBlocksSuite extends munit.FunSuite:

  private def ids(n: Int): Vector[String] = (0 until n).map(i => f"am:$i%04d").toVector

  /** A realistic block key of the current researcher key set, never an old version literal. */
  private val Key: String = s"${ResearcherBlocking.KeySetVersion}:sfi:wang|w"

  private def split(members: Seq[String], max: Int) =
    OversizeBlocks.partition(Key, members, identity[String], max, Split)

  test("separator and supported policies are pinned") {
    assertEquals(OversizeBlocks.SubBlockSeparator, "#")
    assert(OversizeBlocks.supports(Split))
    assert(!OversizeBlocks.supports(Truncate))
    assertEquals(OversizeBlocks.subBlockKey("k", 2, 3), "k#2/3")
  }

  test("a block within the limit is one sub-block with the original key, members sorted") {
    val p = split(Vector("am:c", "am:a", "am:b"), 3).toOption.get
    assertEquals(p.blocks.size, 1)
    assertEquals(p.blocks.head.key, Key)
    assertEquals(p.blocks.head.members, Vector("am:a", "am:b", "am:c"))
    assertEquals(
      (p.oversize, p.memberCount, p.comparedPairCount, p.uncomparedPairCount),
      (false, 3, 3L, 0L)
    )
  }

  test("known split: 10 members with max 4 give balanced sub-blocks 4, 3, 3") {
    val p = split(ids(10).reverse, 4).toOption.get
    assertEquals(p.blocks.map(_.members.size), Vector(4, 3, 3))
    assertEquals(p.blocks.map(_.key), Vector(1, 2, 3).map(i => s"$Key#$i/3"))
    assertEquals(p.blocks.head.members, Vector("am:0000", "am:0001", "am:0002", "am:0003"))
    assert(p.blocks.forall(b => b.parentKey == Key && b.count == 3))
    assertEquals(p.oversize, true)
    assertEquals(p.comparedPairCount, 6L + 3L + 3L)
    assertEquals(p.uncomparedPairCount, 45L - 12L)
  }

  test("every split respects the limit, keeps every member once, and is balanced") {
    for n <- Seq(0, 1, 2, 5, 17, 100, 1001); max <- Seq(2, 3, 7, 50, 1000) do
      val p     = split(ids(n), max).toOption.get
      val sizes = p.blocks.map(_.members.size)
      assert(sizes.forall(_ <= max), s"n=$n max=$max sizes=$sizes")
      assertEquals(p.blocks.flatMap(_.members), ids(n), s"n=$n max=$max")
      assert(sizes.max - sizes.min <= 1, s"unbalanced n=$n max=$max sizes=$sizes")
      assertEquals(p.blocks.size, if n <= max then 1 else (n + max - 1) / max)
      val all = n.toLong * (n - 1).max(0) / 2
      assertEquals(p.comparedPairCount + p.uncomparedPairCount, all)
  }

  test("the partition does not depend on input order") {
    val members  = ids(23)
    val shuffles = Seq(
      members,
      members.reverse,
      new scala.util.Random(7).shuffle(members),
      new scala.util.Random(11).shuffle(members)
    )
    val results = shuffles.map(s => split(s, 5))
    assertEquals(results.distinct.size, 1)
  }

  test("generic members are ordered by member ID") {
    final case class M(id: String, payload: Int)
    val ms = Vector(M("am:b", 1), M("am:a", 2), M("am:c", 3))
    val p  = OversizeBlocks.partition("k", ms, (m: M) => m.id, 2, Split).toOption.get
    assertEquals(p.blocks.map(_.members.map(_.id)), Vector(Vector("am:a", "am:b"), Vector("am:c")))
  }

  test("TRUNCATE is an explicit unsupported result for blocks of any size") {
    for n <- Seq(0, 2, 10) do
      val r = OversizeBlocks.partition("k", ids(n), identity[String], 4, Truncate)
      assertEquals(r, Left(BlockingError.UnsupportedPolicy(Truncate)))
      assertEquals(r.left.toOption.get.code, "UNSUPPORTED_OVERSIZE_POLICY")
    assertEquals(
      OversizeBlocks.validate(4, Truncate),
      Left(BlockingError.UnsupportedPolicy(Truncate))
    )
  }

  test("max-block-size outside [2, MaxBlockSizeLimit] is rejected") {
    for bad <- Seq(Int.MinValue, -1, 0, 1, HadoopConfig.MaxBlockSizeLimit + 1) do
      assertEquals(split(ids(3), bad), Left(BlockingError.InvalidMaxBlockSize(bad)))
    assertEquals(OversizeBlocks.validate(HadoopConfig.MaxBlockSizeLimit, Split), Right(()))
    assertEquals(OversizeBlocks.validate(2, Split), Right(()))
  }

  test("duplicate and blank member IDs are rejected, not silently resolved") {
    assertEquals(
      split(Vector("am:a", "am:b", "am:a"), 10),
      Left(BlockingError.DuplicateMemberId("am:a"))
    )
    assertEquals(split(Vector("am:a", " "), 10), Left(BlockingError.MissingMemberId))
    assertEquals(split(Vector("am:a", null), 10), Left(BlockingError.MissingMemberId))
  }
