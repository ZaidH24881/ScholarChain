package scholarchain.entityresolution.review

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

  test("labels and notes are joined back by pair ID, in the full queue's row order") {
    val once     = label(copyRows, "erp:0001", "same", "checked profile")
    val labelled = label(once, "erp:0003", "different")
    val out      = LabelJoin.join(full, text(labelled.reverse)).fold(e => fail(e), identity)
    val rows     = out.split("\n").toVector.tail.map(_.split("\t", -1).toVector)
    val col      = ReviewQueue.Columns.zipWithIndex.toMap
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
    assert(LabelJoin.join(full, text(unknown)).left.exists(_.contains("unknown pair_id")))
    assert(LabelJoin.join(full, text(copyRows.tail)).left.exists(_.contains("missing")))
    val dup = copyRows :+ copyRows.head
    assert(LabelJoin.join(full, text(dup)).left.exists(_.contains("duplicate pair_id")))
  }

  test("any change to an evidence cell is refused") {
    val fixed    = ReviewQueue.Editable + "pair_id"
    val evidence = ReviewQueue.LabelingColumns.filterNot(fixed.contains)
    assertEquals(evidence.size, ReviewQueue.LabelingColumns.size - 3)
    evidence.foreach { c =>
      val edited = copyRows.updated(1, copyRows(1).updated(ci(c), "edited"))
      val res    = LabelJoin.join(full, text(edited))
      assert(res.left.exists(_.contains(s"column $c")), s"$c: $res")
    }
  }

  test("bad labels, wrong headers, and an already labelled queue are refused") {
    assert(LabelJoin.join(full, text(label(copyRows, "erp:0002", "maybe"))).isLeft)
    val wrongHeader = ReviewQueue.render(fullRows)
    assert(LabelJoin.join(full, wrongHeader).left.exists(_.contains("labelling copy header")))
    val fl           = ReviewQueue.Columns.indexOf(ReviewQueue.LabelColumn)
    val labelledFull = ReviewQueue.render(fullRows.map(_.updated(fl, "same")))
    assert(LabelJoin.join(labelledFull, text(copyRows)).left.exists(_.contains("already")))
    val short = text(copyRows).replace("\tTitle of erp:0001", "")
    assert(LabelJoin.join(full, short).isLeft)
  }
