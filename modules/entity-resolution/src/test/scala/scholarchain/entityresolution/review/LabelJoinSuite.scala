package scholarchain.entityresolution.review

import scholarchain.core.StableHash

/**
 * SYNTHETIC FIXTURE LABELS. Every label in this suite is invented inside the test to exercise the
 * join. None of them is a gold label, and none comes from or goes to a gold file.
 */
class LabelJoinSuite extends munit.FunSuite:

  private def fullRow(pid: String, stratum: String): Vector[String] =
    val known = Map(
      "pair_id"             -> pid,
      "split"               -> SplitRule.assign(pid).wire,
      "stratum"             -> stratum,
      "left_name"           -> s"Yi Wang ($pid)",
      "right_title"         -> s"Title of $pid",
      "provisional_outcome" -> "UNRESOLVED",
      "label"               -> "",
      "notes"               -> ""
    )
    ReviewQueue.Columns.map(c => known.getOrElse(c, s"$c-x"))

  private val fullRows = Vector(
    fullRow("erp:0003", "R_CONFLICT"),
    fullRow("erp:0001", "R_PROBABILISTIC_LLM_BAND"),
    fullRow("erp:0002", "W_PROBABILISTIC_REJECT")
  )

  private val full = ReviewQueue.render(fullRows)

  private val ci = ReviewQueue.LabelingColumns.zipWithIndex.toMap

  private val li = ci(ReviewQueue.LabelColumn)

  private val ni = ci(ReviewQueue.NotesColumn)

  private def copyRows: Vector[Vector[String]] = ReviewQueue.labelingRows(fullRows)

  private def text(rows: Vector[Vector[String]]): String =
    (ReviewQueue.LabelingColumns +: rows).map(_.mkString("\t")).mkString("", "\n", "\n")

  private def label(rows: Vector[Vector[String]], pid: String, l: String, n: String = "") =
    rows.map { r =>
      val mine = r(ci("pair_id")) == pid
      if mine then r.updated(li, l).updated(ni, n) else r
    }

  private def provenance(queue: String, labeling: String): String =
    ujson.write(
      ujson.Obj(
        "queueSha256"    -> StableHash.contentHash(queue),
        "labelingSha256" -> StableHash.contentHash(labeling)
      )
    )

  /** The provenance of the synthetic queue: the checksums of `full` and its unlabelled copy. */
  private val prov = provenance(full, text(copyRows))

  private def join(f: String, l: String): Either[String, String] = LabelJoin.join(f, l, prov)

  private def labelled: Vector[Vector[String]] =
    label(label(copyRows, "erp:0001", "same", "checked profile"), "erp:0003", "different")

  test("labels and notes are joined back by pair ID, in the full queue's row order") {
    // The copy is in pair-ID order, the queue in stratum order: the merge goes by pair ID.
    assertNotEquals(copyRows.map(_.head), fullRows.map(_.head))
    val out  = join(full, text(labelled)).fold(e => fail(e), identity)
    val rows = out.split("\n").toVector.tail.map(_.split("\t", -1).toVector)
    val col  = ReviewQueue.Columns.zipWithIndex.toMap
    assertEquals(rows.map(_(col("pair_id"))), fullRows.map(_(col("pair_id"))))
    assertEquals(
      rows.map(r => (r(col(ReviewQueue.LabelColumn)), r(col(ReviewQueue.NotesColumn)))),
      Vector(("different", ""), ("same", "checked profile"), ("", ""))
    )
    // Every other cell is the full queue's, including the columns the copy does not carry.
    rows.zip(fullRows).foreach { (r, f) =>
      ReviewQueue.Columns.filterNot(ReviewQueue.Editable.contains).foreach { c =>
        assertEquals(r(col(c)), f(col(c)), c)
      }
    }
  }

  test("unknown, missing, and duplicate pair IDs are refused") {
    val unknown = copyRows :+ copyRows.head.updated(ci("pair_id"), "erp:9999")
    assert(join(full, text(unknown)).left.exists(_.contains("unknown pair_id")))
    assert(join(full, text(copyRows.tail)).left.exists(_.contains("missing")))
    val dup = copyRows :+ copyRows.head
    assert(join(full, text(dup)).left.exists(_.contains("duplicate pair_id")))
  }

  test("any change to an evidence cell is refused") {
    val fixed    = ReviewQueue.Editable + "pair_id"
    val evidence = ReviewQueue.LabelingColumns.filterNot(fixed.contains)
    assertEquals(evidence.size, ReviewQueue.LabelingColumns.size - 3)
    evidence.foreach { c =>
      val edited = copyRows.updated(1, copyRows(1).updated(ci(c), "edited"))
      val res    = join(full, text(edited))
      assert(res.left.exists(_.contains(s"column $c")), s"$c: $res")
    }
  }

  test("bad labels, wrong headers, and an already labelled queue are refused") {
    assert(join(full, text(label(copyRows, "erp:0002", "maybe"))).isLeft)
    val wrongHeader = ReviewQueue.render(fullRows)
    assert(join(full, wrongHeader).left.exists(_.contains("labelling copy header")))
    val fl           = ReviewQueue.Columns.indexOf(ReviewQueue.LabelColumn)
    val labelledFull = ReviewQueue.render(fullRows.map(_.updated(fl, "same")))
    assert(join(labelledFull, text(copyRows)).left.exists(_.contains("already")))
    val short = text(copyRows).replace("\tTitle of erp:0001", "")
    assert(join(full, short).isLeft)
  }

  // ---- checksum verification against the provenance (work order 24, finding 3)

  test("checksums: a copy changed only in label and notes cells matches labelingSha256") {
    val l = text(labelled)
    assertNotEquals(StableHash.contentHash(l), StableHash.contentHash(text(copyRows)))
    assertEquals(LabelJoin.clearedLabels(l), text(copyRows))
    assertEquals(LabelJoin.verifyChecksums(full, l, prov), Right(()))
    assert(join(full, l).isRight)
    // The unlabelled copy itself also verifies.
    assertEquals(LabelJoin.verifyChecksums(full, text(copyRows), prov), Right(()))
  }

  test("checksums: a tampered full queue is refused") {
    // A cell outside the copy: every structural check passes, only the checksum sees it.
    val si       = ReviewQueue.Columns.indexOf("score")
    val tampered = ReviewQueue.render(fullRows.updated(0, fullRows(0).updated(si, "0.999999")))
    val res      = join(tampered, text(labelled))
    assert(res.left.exists(_.contains("queueSha256")), res.toString)
    // The same evidence edit made consistently in both files is refused too.
    val ti   = ReviewQueue.Columns.indexOf("right_title")
    val both = fullRows.updated(1, fullRows(1).updated(ti, "edited"))
    val res2 = join(ReviewQueue.render(both), text(ReviewQueue.labelingRows(both)))
    assert(res2.left.exists(_.contains("queueSha256")), res2.toString)
  }

  test("checksums: a tampered evidence cell in the labelled copy is refused") {
    // An evidence edit in the copy, checked by the checksum alone.
    val edited = labelled.map { r =>
      if r(ci("pair_id")) == "erp:0002" then r.updated(ci("left_name"), "Yi Wang 0002") else r
    }
    val res = LabelJoin.verifyChecksums(full, text(edited), prov)
    assert(res.left.exists(_.contains("labelingSha256")), res.toString)
    assert(join(full, text(edited)).isLeft)
    // The queue was edited to agree with the tampered copy, and its new hash recorded: only the
    // labelling copy checksum still holds the generated evidence.
    val pi  = ReviewQueue.Columns.indexOf("pair_id")
    val ni2 = ReviewQueue.Columns.indexOf("left_name")

    def renamed(r: Vector[String]): Vector[String] =
      if r(pi) == "erp:0002" then r.updated(ni2, "Yi Wang 0002") else r
    val agreeFull = ReviewQueue.render(fullRows.map(renamed))
    val forged    = provenance(agreeFull, text(copyRows))
    val res2      = LabelJoin.join(agreeFull, text(edited), forged)
    assert(res2.left.exists(_.contains("labelingSha256")), res2.toString)
    // A blank line or reordered rows also change the copy's bytes and are refused.
    val blank = text(labelled).replace("\nerp:0002", "\n\nerp:0002")
    assert(join(full, blank).left.exists(_.contains("labelingSha256")))
    assert(join(full, text(labelled.reverse)).left.exists(_.contains("labelingSha256")))
  }

  test("checksums: a provenance without valid checksums is refused") {
    assert(LabelJoin.join(full, text(labelled), "{}").left.exists(_.contains("queueSha256")))
    assert(LabelJoin.join(full, text(labelled), "not json").isLeft)
    val bad = ujson.write(ujson.Obj("queueSha256" -> "abc", "labelingSha256" -> "def"))
    assert(LabelJoin.join(full, text(labelled), bad).isLeft)
  }
