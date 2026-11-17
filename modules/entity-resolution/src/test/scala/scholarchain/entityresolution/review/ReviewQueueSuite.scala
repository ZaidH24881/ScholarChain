package scholarchain.entityresolution.review

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scholarchain.core.*
import scholarchain.core.config.ScoreBand
import scholarchain.entityresolution.policy.{MatchPath, MatchPolicy, PolicyFixtures}

class ReviewQueueSuite extends munit.FunSuite:

  test("pair IDs are symmetric and version-independent; the split rule is pinned") {
    val a = PolicyFixtures.mentionId(1)
    val b = PolicyFixtures.mentionId(2)
    assertEquals(
      SplitRule.pairId(MatchEntityType.AuthorMention, a, b),
      SplitRule.pairId(MatchEntityType.AuthorMention, b, a)
    )
    assertNotEquals(
      SplitRule.pairId(MatchEntityType.AuthorMention, a, b),
      SplitRule.pairId(MatchEntityType.Work, a, b)
    )
    assertEquals(SplitRule.Version, "er-split-v1")
  }

  test("golden values: pair IDs and splits of fixed synthetic inputs are pinned literally") {
    // Fails if PairDomain, PairPrefix, the entity-type wire form, the ID encoding, SplitDomain, or
    // the split rule changes: every frozen queue's pair IDs and splits depend on them.
    val AM     = MatchEntityType.AuthorMention
    val WK     = MatchEntityType.Work
    val inputs = Vector(
      (AM, "mention-a", "mention-b"),
      (AM, "mention-b", "mention-a"),
      (WK, "mention-a", "mention-b"),
      (WK, "conf/a/W1", "conf/a/W2"),
      (WK, "doi:10.1234/w1", "doi:10.1234/w2"),
      (AM, "m:0001", "m:0002")
    )
    val actual = inputs.map { (t, a, b) =>
      val id = SplitRule.pairId(t, a, b)
      (id, SplitRule.assign(id).wire)
    }
    assertEquals(
      actual,
      Vector(
        ("erp:90ec1762f6accbff2be23da18269ab01", "test"),
        ("erp:90ec1762f6accbff2be23da18269ab01", "test"),
        ("erp:2d8ee37d577a8a23e29ef25627aea0b9", "calibration"),
        ("erp:046b37d61eab9e303185aae4f486ae13", "test"),
        ("erp:0e7347f15c42dfafe92d4370ceb47d95", "test"),
        ("erp:0b87eab838ffea04d61456ba048168b2", "calibration")
      )
    )
    // The split of literal pair IDs, independent of the pair-ID derivation.
    val literal = Vector("erp:fixture0", "erp:fixture1", "erp:fixture2", "erp:fixture3")
    assertEquals(
      literal.map(SplitRule.assign(_).wire),
      Vector("calibration", "test", "calibration", "test")
    )
    // The constants themselves, so a change that happens to keep these few parities still fails.
    assertEquals(SplitRule.PairDomain, "scholarchain/er/pair/v1")
    assertEquals(SplitRule.SplitDomain, "scholarchain/er/split/v1")
    assertEquals(SplitRule.PairPrefix, "erp:")
    assertEquals((AM.wire, WK.wire), ("AUTHOR_MENTION", "WORK"))
  }

  test("the split is a pure function of the pair ID and close to 50/50 over many IDs") {
    val ids =
      (1 to 2000).map(i => SplitRule.pairId(MatchEntityType.Work, s"doi:10.1/$i", "doi:10.1/x"))
    val cal = ids.count(SplitRule.assign(_) == Split.Calibration)
    assert(cal > 900 && cal < 1100, cal.toString)
    val expected = ids.map { id =>
      val h = StableHash.idHash(SplitRule.SplitDomain, id)
      if Character.digit(h.last, 16) % 2 == 0 then Split.Calibration else Split.Test
    }
    assertEquals(ids.map(SplitRule.assign), expected)
  }

  private def entries(stratum: Stratum, n: Int, tag: String): Vector[QueueEntry] =
    (1 to n).toVector.map { i =>
      val pid = s"erp:$tag$i"
      QueueEntry(s"mc:$tag$i", pid, stratum, ReviewQueue.sampleKey(pid))
    }

  test("selection follows quotas, sample-key order, and is independent of input order") {
    val all = entries(Stratum.RLlmBand, 100, "a") ++ entries(Stratum.WConflict, 3, "b") ++
      entries(Stratum.RProbReject, 400, "c") ++ entries(Stratum.RUnresolved, 400, "d") ++
      entries(Stratum.RNameCollision, 400, "e") ++ entries(Stratum.RProbAccept, 400, "f")
    val s1 = ReviewQueue.select(all)
    val s2 = ReviewQueue.select(all.reverse)
    assertEquals(s1, s2)
    assertEquals(s1.taken(Stratum.WConflict), 3)
    assertEquals(s1.available(Stratum.RLlmBand), 100)
    val llm = s1.selected.filter(_.stratum == Stratum.RLlmBand)
    assertEquals(
      llm.map(_.sampleKey),
      all.filter(_.stratum == Stratum.RLlmBand).map(_.sampleKey).sorted.take(llm.size)
    )
    // Quotas give 35 + 3 + 15 + 25 + 25 + 25 = 128 < 250, so backfill reaches the target.
    assertEquals(s1.selected.size, ReviewQueue.BackfillTarget)
    assertEquals(s1.taken(Stratum.RLlmBand), 100) // first in the backfill order, all taken
    assertEquals(s1.backfill(Stratum.RLlmBand), 65)
    assertEquals(s1.backfill.values.sum, ReviewQueue.BackfillTarget - 128)
    assertEquals(s1.selected.map(_.candidateId).distinct.size, s1.selected.size)
  }

  test("queue v4 supplemental strata never change the v3 strata's selection or backfill") {
    val legacy = Vector(
      entries(Stratum.RLlmBand, 100, "a"),
      entries(Stratum.RProbReject, 400, "c"),
      entries(Stratum.RUnresolved, 400, "d"),
      entries(Stratum.RDetReject, 50, "g")
    ).flatten
    val supplemental = Vector(
      entries(Stratum.RSameWork, 40, "s"),
      entries(Stratum.RCrossAccept, 36, "x"),
      entries(Stratum.RCrossReject, 3, "y"),
      entries(Stratum.RCrossLlmBand, 9, "z")
    ).flatten
    val before = ReviewQueue.select(legacy)
    val after  = ReviewQueue.select(legacy ++ supplemental)
    assertEquals(after.selected.filterNot(_.stratum.supplemental), before.selected)
    assertEquals(after.backfill, before.backfill)
    // Supplemental strata take their quota only, never backfill; an empty one takes nothing.
    assertEquals(after.taken(Stratum.RSameWork), Stratum.RSameWork.quota)
    assertEquals(after.taken(Stratum.RCrossAccept), Stratum.RCrossAccept.quota)
    assertEquals(after.taken(Stratum.RCrossReject), 3)
    assertEquals(after.taken(Stratum.RCrossUnresolved), 0)
    assertEquals(after.backfill.keySet.exists(_.supplemental), false)
    assertEquals(ReviewQueue.weight(after, Stratum.RCrossAccept), Some(36.0 / 6.0))
    assertEquals(ReviewQueue.weight(after, Stratum.RCrossUnresolved), None)
  }

  private val R = MatchEntityType.AuthorMention
  private val W = MatchEntityType.Work

  private def s(
      t: MatchEntityType,
      o: MatchOutcome,
      p: MatchPath,
      b: ScoreBand,
      l: SourceType = SourceType.Dblp,
      r: SourceType = SourceType.Dblp,
      rules: Vector[String] = Vector.empty,
      collision: Boolean = false
  ): Stratum =
    ReviewQueue.stratumOf(DecisionSummary(t, o, p, b, l, r, rules), collision)

  test("queue v2 strata: identifier disagreements with matching evidence get their own stratum") {
    val X = MatchPath.ExactId
    assertEquals(s(R, MatchOutcome.Rejected, X, ScoreBand.Accept), Stratum.RIdDisagree)
    assertEquals(s(R, MatchOutcome.Rejected, X, ScoreBand.LlmAdjudication), Stratum.RIdDisagree)
    assertEquals(s(R, MatchOutcome.Rejected, X, ScoreBand.Unresolved), Stratum.RExactReject)
    assertEquals(s(R, MatchOutcome.Rejected, X, ScoreBand.Reject), Stratum.RExactReject)
    assertEquals(s(W, MatchOutcome.Rejected, X, ScoreBand.Accept), Stratum.WIdDisagree)
    assertEquals(s(R, MatchOutcome.Conflict, X, ScoreBand.Accept), Stratum.RConflict)
    assertEquals(Stratum.RIdDisagree.code, "R_ID_DISAGREE_HIGH_SCORE")
  }

  test("queue v4 precedence: conflict, then same-work rule, then cross-source, then v3 rules") {
    import MatchOutcome.*
    import MatchPath.*
    val SW  = Vector(MatchPolicy.Rules.SameWork)
    val ID  = Vector("EXACT_ID_DISAGREEMENT:ORCID") ++ SW
    val OA  = SourceType.OpenAlex
    val CR  = SourceType.Crossref
    val DB  = SourceType.Dblp
    val OR  = SourceType.Orcid
    val DET = DeterministicBibliographic
    val PR  = Probabilistic
    val LLM = ScoreBand.LlmAdjudication
    val ACC = ScoreBand.Accept
    val REJ = ScoreBand.Reject
    val UNR = ScoreBand.Unresolved
    // Conflict wins over every other rule, cross-source or not.
    assertEquals(s(R, Conflict, ExactId, ACC, OA, CR, SW), Stratum.RConflict)
    // The same-work rule deciding the pair wins over the source rule.
    assertEquals(s(R, Rejected, DET, REJ, rules = SW), Stratum.RSameWork)
    assertEquals(s(R, Rejected, DET, LLM, OA, OA, SW), Stratum.RSameWork)
    // The rule listed on an exact-ID decision does not move it: v3 rows keep their strata.
    assertEquals(s(R, Rejected, ExactId, LLM, rules = ID), Stratum.RIdDisagree)
    // Cross-source pairs, by outcome and band, on any path.
    assertEquals(s(R, Accepted, PR, ACC, OA, CR), Stratum.RCrossAccept)
    assertEquals(s(R, Accepted, ExactId, REJ, DB, OA), Stratum.RCrossAccept)
    assertEquals(s(R, Rejected, ExactId, LLM, CR, DB), Stratum.RCrossReject)
    assertEquals(s(R, Unresolved, PR, LLM, OA, CR), Stratum.RCrossLlmBand)
    assertEquals(s(R, Unresolved, PR, UNR, CR, CR), Stratum.RCrossUnresolved)
    assertEquals(s(R, Unresolved, PR, LLM, OA, DB, collision = true), Stratum.RCrossLlmBand)
    // ORCID and DBLP pairs keep the v3 rules; works are never cross-source strata.
    assertEquals(s(R, Accepted, PR, ACC, OR, DB), Stratum.RProbAccept)
    assertEquals(s(W, Rejected, PR, REJ, OA, CR), Stratum.WProbReject)
    assertEquals(s(R, Unresolved, PR, LLM, collision = true), Stratum.RNameCollision)
    assertEquals(ReviewQueue.Version, "er-review-queue-v4")
    assertEquals(ReviewQueueMain.QueueFile, "review-queue-v4.tsv")
    assertEquals(ReviewQueueMain.LabelingFile, "review-queue-v4.labeling.tsv")
    assertEquals(ReviewQueueMain.ProvenanceFile, "review-queue-v4.provenance.json")
  }

  test("no backfill when the quotas already reach the minimum") {
    val all = Stratum.values.toVector.flatMap(s => entries(s, 100, s.code))
    val sel = ReviewQueue.select(all)
    assertEquals(sel.selected.size, Stratum.values.map(_.quota).sum)
    assertEquals(sel.backfill, Map.empty[Stratum, Int])
    assert(sel.selected.size >= ReviewQueue.MinRows && sel.selected.size <= 350)
  }

  test("TSV cells cannot break rows or start a spreadsheet formula") {
    assertEquals(ReviewQueue.cell("a\tb\nc\rd"), "a b c d")
    assertEquals(ReviewQueue.cell("=HYPERLINK(1)"), "'=HYPERLINK(1)")
    assertEquals(ReviewQueue.cell("@x"), "'@x")
    assertEquals(ReviewQueue.cell(null), "")
    assertEquals(ReviewQueue.fmt(0.1), "0.100000")
  }

  test("an existing queue with human labels or notes is never overwritten") {
    val header                             = ReviewQueue.Columns.mkString("\t")
    def line(label: String, notes: String) =
      (ReviewQueue.Columns.dropRight(2).map(_ => "x") ++ Vector(label, notes)).mkString("\t")
    assert(ReviewQueue.checkNoLabels(s"$header\n${line("", "")}\n").isRight)
    assert(ReviewQueue.checkNoLabels(s"$header\n${line("same", "")}\n").isLeft)
    assert(ReviewQueue.checkNoLabels(s"$header\n${line("", "checked ORCID")}\n").isLeft)
    assert(ReviewQueue.checkNoLabels("").isRight)
  }

  test("the labelling copy has only evidence columns, ordered by pair ID") {
    val forbidden = Vector(
      "provisional_outcome",
      "score",
      "score_band",
      "match_path",
      "rules_fired",
      "reason_codes",
      "features",
      "stratum"
    )
    val copyColumns = ReviewQueue.LabelingColumns.toSet
    forbidden.foreach(c => assert(!copyColumns.contains(c), c))
    ReviewQueue.LabelingExcluded.foreach(c => assert(!copyColumns.contains(c), c))
    assertEquals(copyColumns ++ ReviewQueue.LabelingExcluded.toSet, ReviewQueue.Columns.toSet)
    def full(pid: String, stratum: String): Vector[String] =
      ReviewQueue.Columns.map {
        case "pair_id"   => pid
        case "stratum"   => stratum
        case "left_name" => s"name-$pid"
        case _           => ""
      }
    // Queue order is stratum order; the copy must not keep it.
    val rows = Vector(full("erp:c", "R_A"), full("erp:a", "W_B"), full("erp:b", "R_X"))
    val copy = ReviewQueue.labelingRows(rows)
    val name = ReviewQueue.LabelingColumns.indexOf("left_name")
    assertEquals(copy.map(_.head), Vector("erp:a", "erp:b", "erp:c"))
    assertEquals(copy.head(name), "name-erp:a")
    assert(copy.forall(_.size == ReviewQueue.LabelingColumns.size))
  }

  // ---- end-to-end generation over a small synthetic run root in the system temporary directory

  test("generation is deterministic, read-only on the run root, and leaves every label empty") {
    val root = RunRootFixture.create()
    try
      val before = RunRootFixture.listing(root)
      val g1     = ReviewQueueMain.generate(root, PolicyFixtures.Cfg).fold(e => fail(e), identity)
      val g2     = ReviewQueueMain.generate(root, PolicyFixtures.Cfg).fold(e => fail(e), identity)
      assertEquals(RunRootFixture.listing(root), before)
      assertEquals(g1.tsv, g2.tsv)
      assertEquals(g1.labelingTsv, g2.labelingTsv)
      assertEquals(g1.provenance, g2.provenance)

      val lines = g1.tsv.split("\n").toVector
      assertEquals(lines.head.split("\t", -1).toVector, ReviewQueue.Columns)
      val rows = lines.tail.map(_.split("\t", -1).toVector)
      assert(rows.nonEmpty)
      assertEquals(rows.size, g1.rows)
      val col = ReviewQueue.Columns.zipWithIndex.toMap
      rows.foreach { r =>
        assertEquals(r.size, ReviewQueue.Columns.size)
        assertEquals(r(col(ReviewQueue.LabelColumn)), "")
        assertEquals(r(col(ReviewQueue.NotesColumn)), "")
        assertEquals(r(col("split")), SplitRule.assign(r(col("pair_id"))).wire)
        assert(
          r(col("left_source_record_id")).nonEmpty && r(col("right_source_record_id")).nonEmpty
        )
      }
      val strata = rows.map(r => r(col("stratum"))).toSet
      // The shared ORCID pair and the work pairs are present. Under er-v3 the DBLP homonym pairs
      // are no longer a deterministic reject (that stratum came only from DBLP_HOMONYM_DISTINCT).
      assert(strata.contains(Stratum.RExactAccept.code), strata.toString)
      assert(!strata.contains(Stratum.RDetReject.code), strata.toString)
      val codes = rows.map(r => r(col("reason_codes"))).mkString(" ")
      assert(!codes.contains("DBLP_HOMONYM_DISTINCT"), codes)
      assert(!codes.contains("DBLP_PERSON_KEY_EQUAL"), codes)
      assert(rows.exists(r => r(col("entity_type")) == "WORK"))

      // The labelling copy: same rows, by pair ID, evidence equal, no decision column.
      val copyLines = g1.labelingTsv.split("\n").toVector
      assertEquals(copyLines.head.split("\t", -1).toVector, ReviewQueue.LabelingColumns)
      val copy = copyLines.tail.map(_.split("\t", -1).toVector)
      assertEquals(copy.size, rows.size)
      assertEquals(copy.map(_.head), rows.map(_(col("pair_id"))).sorted)
      val byId = rows.map(r => r(col("pair_id")) -> r).toMap
      copy.foreach { c =>
        ReviewQueue.LabelingColumns.zipWithIndex.foreach { (name, i) =>
          assertEquals(c(i), byId(c.head)(col(name)), name)
        }
      }
      assert(LabelJoin.join(g1.tsv, g1.labelingTsv, g1.provenance).isRight)

      val prov = ujson.read(g1.provenance)
      assertEquals(prov("input")("runId").str, RunRootFixture.RunIdV)
      assertEquals(prov("queueSha256").str, StableHash.contentHash(g1.tsv))
      assertEquals(prov("labelingSha256").str, StableHash.contentHash(g1.labelingTsv))
      assertEquals(prov("labelingFile").str, "review-queue-v4.labeling.tsv")
      assertEquals(prov("splitRuleVersion").str, SplitRule.Version)
      assertEquals(prov("rows").num.toInt, rows.size)
      assertEquals(prov("policyVersion").str, "er-v3")
      assertEquals(prov("scoringPolicyVersion").str, "er-v3")
      assertEquals(prov("supersedes").str, "er-review-queue-v3")
      assertEquals(
        prov("lineage").arr.map(_.str).toVector,
        Vector("er-review-queue-v1", "er-review-queue-v2", "er-review-queue-v3")
      )
      assertEquals(prov("featureSets")("supplementary").str, "sfx-v3")

      // Every empty stratum is listed with its reason; the backfill is recorded.
      val listed  = prov("strata").arr.toVector
      val empty   = prov("emptyStrata").arr.map(_("stratum").str).toSet
      val zero    = listed.filter(_("available").num == 0).map(_("stratum").str).toSet
      val reasons = prov("emptyStrata").arr.map(_("reason").str)
      assertEquals(empty, zero)
      assert(reasons.forall(_.nonEmpty))
      val added = listed.map(_("backfill").num.toInt).sum
      assertEquals(prov("backfill")("rowsAdded").num.toInt, added)
      listed.foreach { s =>
        if s("selected").num > 0 then
          assertEquals(s("weight").num, s("available").num / s("selected").num)
        else assertEquals(s("weight"), ujson.Null)
      }
      assert(!g1.provenance.contains(root.toString), "absolute paths must not enter the provenance")
    finally RunRootFixture.deleteTree(root)
  }

  test("generation records the diff against an earlier queue by pair ID") {
    val root = RunRootFixture.create()
    val cfg  = PolicyFixtures.Cfg
    try
      val g    = ReviewQueueMain.generate(root, cfg).fold(e => fail(e), identity)
      val rows = g.tsv.split("\n").toVector.tail.map(_.split("\t", -1).toVector)
      val pi   = ReviewQueue.Columns.indexOf("pair_id")
      val si   = ReviewQueue.Columns.indexOf("stratum")

      // An earlier queue: one row in another stratum, one row unknown now, one row missing.
      val moved    = rows(1).updated(si, "R_OLD_STRATUM")
      val gone     = rows.head.updated(pi, "erp:gone")
      val prevRows = (moved +: rows.drop(2)) :+ gone
      val prev     = Some("review-queue-v3.tsv" -> ReviewQueue.render(prevRows))
      val again    = ReviewQueueMain.generate(root, cfg, prev).fold(e => fail(e), identity)

      val d = again.diff.get
      assertEquals(d.previousFile, "review-queue-v3.tsv")
      assertEquals(d.shared.size, rows.size - 1)
      assertEquals(d.added.map(_._1), Vector(rows.head(pi)))
      assertEquals(d.dropped, Vector("erp:gone" -> rows.head(si)))
      assertEquals(d.moved, Vector((rows(1)(pi), "R_OLD_STRATUM", rows(1)(si))))
      assertEquals(again.tsv, g.tsv)
    finally RunRootFixture.deleteTree(root)
  }

  // ---- refusal to regenerate an existing or frozen version, in temporary directories only

  private def bytes(dir: Path): Vector[(String, Vector[Byte])] =
    val files = ReviewQueueMain.outputFiles(dir).filter(Files.exists(_))
    files.map(p => p.getFileName.toString -> Files.readAllBytes(p).toVector)

  private def put(p: Path, text: String): Unit =
    Files.write(p, text.getBytes(StandardCharsets.UTF_8))

  private def textOf(p: Path): String = Files.readString(p, StandardCharsets.UTF_8)

  private def generated(root: Path): ReviewQueueMain.Generated =
    ReviewQueueMain.generate(root, PolicyFixtures.Cfg).fold(e => fail(e), identity)

  test("existing output files are not overwritten without --allow-overwrite-unlabelled") {
    val root = RunRootFixture.create()
    val out  = Files.createTempDirectory("er-queue-out-")
    val one  = Files.createTempDirectory("er-queue-one-")
    try
      val g = generated(root)

      def write(flag: Boolean) = ReviewQueueMain.writeOutputs(out, g, flag)

      assertEquals(write(false), Right(()))
      assertEquals(bytes(out).map(_._1).size, 3)
      // Make the existing copy differ, so an overwrite would be visible.
      val labeling = out.resolve(ReviewQueueMain.LabelingFile)
      put(labeling, g.labelingTsv + "\n")
      val before = bytes(out)
      val res    = write(false)
      assert(res.left.exists(_.contains(ReviewQueueMain.AllowOverwriteFlag)), res.toString)
      assertEquals(bytes(out), before)
      // Any one existing output file is enough to refuse.
      put(one.resolve(ReviewQueueMain.ProvenanceFile), "")
      assert(ReviewQueueMain.checkWritable(one, allowOverwriteUnlabelled = false).isLeft)
      assert(ReviewQueueMain.checkWritable(one, allowOverwriteUnlabelled = true).isRight)
      // With the flag, unlabelled files of an unfrozen version are replaced.
      assertEquals(write(true), Right(()))
      assertEquals(textOf(labeling), g.labelingTsv)
      // The flag never allows overwriting human labels.
      val fl     = ReviewQueue.Columns.indexOf(ReviewQueue.LabelColumn)
      val queue  = out.resolve(ReviewQueueMain.QueueFile)
      val rows   = g.tsv.split("\n").toVector.tail.map(_.split("\t", -1).toVector)
      val marked = ReviewQueue.render(rows.updated(0, rows(0).updated(fl, "same")))
      put(queue, marked)
      assert(write(true).isLeft)
      assertEquals(textOf(queue), marked)
      // The flag is parsed from the command line.
      val base = Vector("--run-root", "r", "--out-dir", "o")
      val flag = base :+ ReviewQueueMain.AllowOverwriteFlag
      assertEquals(ReviewQueueMain.parseArgs(base).map(_.allowOverwriteUnlabelled), Right(false))
      assertEquals(ReviewQueueMain.parseArgs(flag).map(_.allowOverwriteUnlabelled), Right(true))
    finally
      RunRootFixture.deleteTree(one)
      RunRootFixture.deleteTree(out)
      RunRootFixture.deleteTree(root)
  }

  test("a frozen version is never written, even with --allow-overwrite-unlabelled") {
    val root  = RunRootFixture.create()
    val out   = Files.createTempDirectory("er-queue-frozen-")
    val empty = Files.createTempDirectory("er-queue-marker-")
    try
      val g = generated(root)
      assertEquals(ReviewQueueMain.writeOutputs(out, g, false), Right(()))
      assertEquals(ReviewQueueMain.FrozenFile, "review-queue-v4.frozen")
      put(out.resolve(ReviewQueueMain.FrozenFile), "frozen\n")
      val before = bytes(out)
      Vector(false, true).foreach { flag =>
        val res = ReviewQueueMain.writeOutputs(out, g, flag)
        assert(res.left.exists(_.contains("frozen")), s"$flag: $res")
      }
      assertEquals(bytes(out), before)
      // The marker alone refuses, even with no queue file present.
      put(empty.resolve(ReviewQueueMain.FrozenFile), "")
      assert(ReviewQueueMain.writeOutputs(empty, g, true).isLeft)
      assertEquals(bytes(empty), Vector.empty)
    finally
      RunRootFixture.deleteTree(empty)
      RunRootFixture.deleteTree(out)
      RunRootFixture.deleteTree(root)
  }

  test("generation refuses a configuration for another policy version") {
    val root = RunRootFixture.create()
    try
      assert(
        ReviewQueueMain.generate(root, PolicyFixtures.Cfg.copy(policyVersion = "er-v9")).isLeft
      )
    finally RunRootFixture.deleteTree(root)
  }
