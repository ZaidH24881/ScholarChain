package scholarchain.hadoop

import org.apache.hadoop.io.Text
import scholarchain.core.*
import scholarchain.core.config.{BlockingConfig, OversizeBlockPolicy}
import scholarchain.entityresolution.{
  OversizeBlocks,
  ResearcherBlocking,
  ResearcherFeatures,
  WorkBlocking,
  WorkFeatures
}
import scholarchain.hadoop.TestSupport.*
import scholarchain.hadoop.blocking.{Blocking, BlockSortKey, SplitPlan, StreamingSplit}
import scholarchain.hadoop.features.CandidateFeatures
import scholarchain.hadoop.normalize.{AuthorInput, RecordBuilders}

/** Blocking keys, the partition strategy, oversize blocks, and candidate features (J04, J05). */
class BlockingAndFeaturesSuite extends munit.FunSuite:
  private val s = settings()
  private val b = RecordBuilders(s)

  private def work(
      source: SourceType,
      id: String,
      title: String,
      names: Seq[String],
      doi: Option[String] = None
  ): WorkRecord =
    b.work(
      source,
      id,
      title,
      Some(2020),
      Some("dblp-venue:conf/x"),
      doi,
      None,
      names.toVector.map(n => AuthorInput(n, b.normalizedName(n), Vector.empty, Vector.empty)),
      None
    ).fold(f => fail(f.toString), identity)

  private val w1 = work(
    SourceType.Dblp,
    "conf/x/A20",
    "Scalable Graph Mining Systems.",
    Seq("Ann Smith", "Bo Li", "Carla Diaz")
  )
  private val w2 =
    work(SourceType.Dblp, "conf/x/B20", "Scalable Graph Mining Engines.", Seq("A. Smith", "Bo Li"))

  test("blocking keys are exactly the entity-resolution keys, per mention and per work") {
    val e         = Blocking.emissions(w1)
    val byMention = ResearcherBlocking.keysByMention(w1)
    w1.authors.foreach { m =>
      val got = e.pairs.collect {
        case (MatchEntityType.AuthorMention, k, mm) if mm.memberId == m.mentionId => k
      }
      assertEquals(got, byMention(m.mentionId))
    }
    assertEquals(e.pairs.collect { case (MatchEntityType.Work, k, _) => k }, WorkBlocking.keys(w1))
    assert(!e.workWithoutKey)
    assertEquals(e.mentionsWithoutKey, 0)
  }

  test("members carry the mention context of entity resolution and unique member IDs") {
    val mm = Blocking.mentionMember(w1, w1.authors(1)).mention.get
    assertEquals(mm.coauthorNames.sorted, Vector("Ann Smith", "Carla Diaz"))
    assertEquals(mm.year, Some(2020))
    assertEquals(Blocking.workMember(w1).memberId, "DBLP|conf/x/A20")
    assertEquals(Blocking.workMember(w1).entityId, w1.workId)
  }

  private val rbk = ResearcherBlocking.KeySetVersion
  private val wbk = WorkBlocking.KeySetVersion

  test("map keys round-trip and the partitioner is a stable function of the key bytes") {
    val k = Blocking.mapKey(MatchEntityType.AuthorMention, s"$rbk:sfi:smith|a")
    assertEquals(Blocking.parseMapKey(k), (MatchEntityType.AuthorMention, s"$rbk:sfi:smith|a"))
    val t = new Text(k)
    val p = (1 to 5).map(_ => StablePartitioner.partition(t, 8)).distinct
    assertEquals(p.size, 1)
    assert(p.head >= 0 && p.head < 8)
    val crc = new java.util.zip.CRC32()
    crc.update(k.getBytes("UTF-8"))
    assertEquals(p.head, (crc.getValue % 8).toInt)
  }

  test("an oversize block is split by the entity-resolution SPLIT policy, with the loss counted") {
    val members = (1 to 5)
      .map(i =>
        Blocking.workMember(work(SourceType.Dblp, s"conf/x/W$i", s"Title $i.", Seq("Ann Smith")))
      )
      .toVector
    val (p, blocks) = Blocking.partition(
      MatchEntityType.Work,
      s"$wbk:tlt:x",
      members,
      BlockingConfig(2, OversizeBlockPolicy.Split)
    )
    assert(p.oversize)
    assertEquals(p.memberCount, 5)
    assertEquals(p.blocks.size, 3)
    assertEquals(p.comparedPairCount + p.uncomparedPairCount, 10L)
    assert(blocks.forall(b => b.members.size >= 2 && b.members.size <= 2))
    assertEquals(blocks.map(_.parentKey).distinct, Vector(s"$wbk:tlt:x"))
  }

  /** Stream `ids` (any order) through a [[StreamingSplit]] in sorted order. */
  private def streamed(key: String, ids: Seq[String], max: Int) =
    val plan  = SplitPlan.of(key, ids.size.toLong, BlockingConfig(max, OversizeBlockPolicy.Split))
    val split = new StreamingSplit[String](plan)
    val subs  = ids.sorted.flatMap(id => split.add(id, id)).toVector
    split.finish()
    (plan, subs)

  test(
    "streaming SPLIT gives exactly the sub-blocks and pair counts of OversizeBlocks.partition"
  ) {
    for
      max <- Seq(2, 3, 4, 7, 10, 50)
      n   <- 1 to 130
    do
      // Unsorted, non-padded IDs: the order must come from the member IDs, as in partition.
      val ids = (0 until n).map(i => s"m$i").toVector.sortBy(_.reverse)
      val ref = OversizeBlocks
        .partition(s"$rbk:sfi:wang|w", ids, identity[String], max, OversizeBlockPolicy.Split)
        .fold(e => fail(e.message), identity)
      val (plan, subs) = streamed(s"$rbk:sfi:wang|w", ids.reverse, max)
      val clue         = s"n=$n max=$max"
      assertEquals(subs, ref.blocks, clue)
      assertEquals(plan.oversize, ref.oversize, clue)
      assertEquals(plan.memberCount, ref.memberCount, clue)
      assertEquals(plan.count, ref.blocks.size, clue)
      assertEquals(plan.comparedPairCount, ref.comparedPairCount, clue)
      assertEquals(plan.uncomparedPairCount, ref.uncomparedPairCount, clue)
  }

  test("streaming SPLIT refuses blank, repeated, unsorted, and miscounted members") {
    val cfg  = BlockingConfig(2, OversizeBlockPolicy.Split)
    def plan = SplitPlan.of("k", 3L, cfg)
    def msg(f: StreamingSplit[String] => Unit): String =
      intercept[IllegalStateException](f(new StreamingSplit[String](plan))).getMessage
    assert(msg(_.add(" ", "x")).contains("MISSING_MEMBER_ID"))
    assert(msg { s => s.add("a", "a"); s.add("a", "a") }.contains("DUPLICATE_MEMBER_ID"))
    assert(msg { s => s.add("b", "b"); s.add("a", "a") }.contains("must be sorted"))
    assert(msg { s => s.add("a", "a"); s.finish() }.contains("received 1 of 3"))
    assert(
      intercept[IllegalStateException](
        SplitPlan.of("k", 3L, BlockingConfig(2, OversizeBlockPolicy.Truncate))
      ).getMessage.contains("UNSUPPORTED_OVERSIZE_POLICY")
    )
  }

  test(
    "J04 sort keys: block group by bytes (the old key order), markers first, then member IDs"
  ) {
    import scholarchain.hadoop.jobs.{
      BlockGroupPartitioner,
      BlockGroupingComparator,
      BlockSortComparator
    }
    val g1   = Blocking.mapKey(MatchEntityType.AuthorMention, s"$rbk:sfi:wang|w")
    val g2   = Blocking.mapKey(MatchEntityType.AuthorMention, s"$rbk:sfi:wang|wa")
    val keys = Vector(
      BlockSortKey.member(g2, "am:1"),
      BlockSortKey.member(g1, "am:b"),
      BlockSortKey.count(g2),
      BlockSortKey.member(g1, " am:a "),
      BlockSortKey.count(g1)
    ).map(new Text(_))
    def raw(t: Text): Array[Byte] =
      val out = new java.io.ByteArrayOutputStream()
      t.write(new java.io.DataOutputStream(out))
      out.toByteArray
    val sort      = new BlockSortComparator
    val rawSorted = keys.sortWith { (a, b) =>
      val (x, y) = (raw(a), raw(b))
      sort.compare(x, 0, x.length, y, 0, y.length) < 0
    }
    assertEquals(
      rawSorted.map(_.toString),
      Vector(
        BlockSortKey.count(g1),
        BlockSortKey.member(g1, "am:a"),
        BlockSortKey.member(g1, "am:b"),
        BlockSortKey.count(g2),
        BlockSortKey.member(g2, "am:1")
      )
    )
    assertEquals(keys.sortWith((a, b) => sort.compare(a, b) < 0), rawSorted)
    val group = new BlockGroupingComparator
    assertEquals(group.compare(keys(1), keys(4)), 0)
    assert(group.compare(keys(1), keys(0)) < 0)
    assertEquals(BlockSortKey.parse(keys(3).toString), (g1, BlockSortKey.MemberTag, "am:a"))
    // Every record of a block goes to the reducer the old `<entityType>\t<key>` key went to.
    val p = new BlockGroupPartitioner
    keys.foreach { k =>
      val (g, _, _) = BlockSortKey.parse(k.toString)
      assertEquals(p.getPartition(k, new Text(""), 8), StablePartitioner.partition(new Text(g), 8))
    }
    intercept[IllegalStateException](BlockSortKey.count(s"a${BlockSortKey.Separator}b"))
  }

  test("TRUNCATE fails with UNSUPPORTED_OVERSIZE_POLICY; there is no fallback") {
    val members = Vector(Blocking.workMember(w1), Blocking.workMember(w2))
    val e       = intercept[IllegalStateException](
      Blocking.partition(
        MatchEntityType.Work,
        "k",
        members,
        BlockingConfig(2, OversizeBlockPolicy.Truncate)
      )
    )
    assert(e.getMessage.contains("UNSUPPORTED_OVERSIZE_POLICY"), e.getMessage)
  }

  private def block(members: Vector[BlockMember], key: String) =
    CandidateBlock(
      InternalSchemas.CandidateBlock,
      members.head.entityType,
      key,
      key,
      1,
      1,
      members.size,
      members
    )

  test("within-block pairs are ordered by entity ID; equal work IDs are not candidates") {
    val dup = work(SourceType.Crossref, "10.1234/a", "Same.", Seq("X Y"), Some("10.1234/a"))
    val oa  = work(SourceType.OpenAlex, "W1", "Same.", Seq("X Y"), Some("10.1234/a"))
    assertEquals(dup.workId, oa.workId)
    val ps = CandidateFeatures
      .pairs(
        block(
          Vector(Blocking.workMember(dup), Blocking.workMember(oa), Blocking.workMember(w1)),
          "k"
        )
      )
      .toVector
    assertEquals(ps.count(_.isLeft), 1)
    ps.collect { case Right(p) => p }.foreach(p => assert(p.leftId < p.rightId))
  }

  test("pair observations carry member IDs and features, never the members' work records") {
    val obs = CandidateFeatures
      .pairs(block(Vector(Blocking.workMember(w1), Blocking.workMember(w2)), s"$wbk:tlt:x"))
      .collect { case Right(p) => p }
      .toVector
    assertEquals(obs.size, 1)
    val p    = obs.head
    val json = Codec.encode(p)
    assert(!json.contains("Scalable Graph Mining") && !json.contains("Ann Smith"), json)
    assertEquals(Set(p.leftMemberId, p.rightMemberId), Set("DBLP|conf/x/A20", "DBLP|conf/x/B20"))
    val (l, r) = if w1.workId < w2.workId then (w1, w2) else (w2, w1)
    assertEquals(p.features, WorkFeatures.compute(l, r))
    assertEquals(Codec.decode[PairObservation](json, "pair"), p)
  }

  test(
    "candidates use the entity-resolution features and version, with sorted distinct block keys"
  ) {
    val a   = Blocking.mentionMember(w1, w1.authors(0))
    val c   = Blocking.mentionMember(w2, w2.authors(0))
    val obs = Seq(s"$rbk:sfi:smith|a", s"$rbk:coa:smith|a|li|b", s"$rbk:sfi:smith|a").flatMap { k =>
      CandidateFeatures.pairs(block(Vector(a, c), k)).collect { case Right(p) => p }
    }
    val cand  = validOrThrow(CandidateFeatures.candidate(obs, s))
    val again = CandidateFeatures.candidate(obs.reverse, s)
    assertEquals(cand, again)
    assertEquals(cand.featureSetVersion, ResearcherFeatures.FeatureSetVersion)
    assertEquals(cand.blockKeys, Vector(s"$rbk:coa:smith|a|li|b", s"$rbk:sfi:smith|a"))
    val (l, r) = if a.entityId < c.entityId then (a, c) else (c, a)
    val ctx    = (m: BlockMember) =>
      val mm = m.mention.get
      scholarchain.entityresolution.MentionContext(
        mm.mention,
        mm.coauthorNames,
        mm.year,
        mm.venueId
      )
    assertEquals(cand.features, ResearcherFeatures.compute(ctx(l), ctx(r)))
    assertEquals(cand.provenance.policyVersion, Some(s.policyVersion))

    val wc = validOrThrow(
      CandidateFeatures.candidate(
        CandidateFeatures
          .pairs(block(Vector(Blocking.workMember(w1), Blocking.workMember(w2)), s"$wbk:tlt:x"))
          .collect { case Right(p) => p }
          .toSeq,
        s
      )
    )
    assertEquals(wc.featureSetVersion, WorkFeatures.FeatureSetVersion)
    assertEquals(wc.features.keySet, WorkFeatures.Names.toSet)
  }

  test("the candidate comes from the observation with the smallest member IDs, in any order") {
    // Two work records of one work ID meet a third work in two blocks: the observations differ in
    // members (and so in features); the one with the smallest member IDs supplies the features.
    val crossref =
      work(SourceType.Crossref, "10.1234/b", "Graph Mining.", Seq("Bo Li"), Some("10.1234/b"))
    val openalex =
      work(SourceType.OpenAlex, "W7", "Graph mining", Seq("B. Li", "Z. Q"), Some("10.1234/b"))
    assertEquals(crossref.workId, openalex.workId)
    val obs = Vector(
      CandidateFeatures.pairs(
        block(Vector(Blocking.workMember(w1), Blocking.workMember(openalex)), s"$wbk:tlt:b")
      ),
      CandidateFeatures.pairs(
        block(Vector(Blocking.workMember(w1), Blocking.workMember(crossref)), s"$wbk:tlt:a")
      )
    ).flatMap(_.collect { case Right(p) => p })
    assertEquals(obs.size, 2)
    assertNotEquals(obs(0).features, obs(1).features)
    val chosen = obs.minBy(o => (o.leftMemberId, o.rightMemberId))
    obs.permutations.foreach { order =>
      val c = CandidateFeatures.candidate(order, s)
      assertEquals(c.features, chosen.features)
      assertEquals(c.blockKeys, Vector(s"$wbk:tlt:a", s"$wbk:tlt:b"))
    }
  }

  test("records carry the composed policy version naming every entity-resolution version") {
    val v = s.policyVersion
    assertEquals(PolicyVersion.validate(v), Right(v))
    val (base, components) = PolicyVersion.parse(v).fold(fail(_), identity)
    assertEquals(base, s.hadoop.policyVersion)
    assertEquals(
      components.toSet,
      Set(
        ResearcherBlocking.KeySetVersion,
        WorkBlocking.KeySetVersion,
        ResearcherFeatures.FeatureSetVersion,
        WorkFeatures.FeatureSetVersion,
        PipelineVersions.CodeVersion
      )
    )
    assertEquals(w1.provenance.policyVersion, Some(v))
    assertEquals(w1.authors.head.provenance.policyVersion, Some(v))
  }
