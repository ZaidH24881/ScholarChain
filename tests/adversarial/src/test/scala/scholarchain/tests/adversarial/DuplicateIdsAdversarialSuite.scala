package scholarchain.tests.adversarial

import java.nio.file.Path as JPath
import scala.concurrent.duration.*
import scholarchain.core.*
import scholarchain.hadoop.*
import scholarchain.hadoop.jobs.JobSpecs
import scholarchain.hadoop.normalize.RecordBuilders
import scholarchain.tests.adversarial.Adv.*

/**
 * Work order 10, case 4: identical and conflicting duplicate IDs across files and splits (J01,
 * J02), and same-record identifier links arriving in both orders (J03).
 */
class DuplicateIdsAdversarialSuite extends munit.FunSuite:
  override val munitTimeout: Duration = 15.minutes

  private val SplitMax = "mapreduce.input.fileinputformat.split.maxsize"

  private def pad(i: Int) = article(s"journals/adv/Pad$i", s"Padding record $i " + ("text " * 30))

  private def dblpFiles(dir: JPath): (JPath, JPath) =
    val dup = article("journals/adv/Dup1", "Identical duplicate")
    val a   = write(
      dir,
      "a.xml",
      dblpDoc(
        Seq(
          dup,
          pad(1),
          article("journals/adv/Conf1", "Alpha conflict"),
          pad(2),
          article("journals/adv/Mix1", "Alpha mixed"),
          pad(3),
          dup,
          article("journals/adv/Mix1", "Alpha mixed")
        ).mkString("\n")
      )
    )
    val b = write(
      dir,
      "b.xml",
      dblpDoc(
        Seq(
          article("journals/adv/Mix1", "Beta mixed"),
          pad(4),
          dup,
          article("journals/adv/Conf1", "Beta conflict")
        ).mkString("\n")
      )
    )
    (a, b)

  test(
    "J01: identical and conflicting duplicates across files and splits; one work per key, the ordinally smallest kept"
  ) {
    val dir    = tempDir("dup-j01")
    val (a, b) = dblpFiles(dir)
    val runs   = for
      order <- Seq(Seq(a, b), Seq(b, a))
      split <- Seq(None, Some(180L), Some(333L))
    yield
      val s = steps(
        dtd = Some(writeDtd(dir)),
        extra = split.map(v => SplitMax -> v.toString).toMap,
        inputRoot = Some(dir)
      )
      val j = s.steps.dblpExtract(order.map(hpath))
      (s"order=${order.map(_.getFileName)} split=$split", s, j)
    runs.foreach { (clue, s, j) =>
      val ws = works(s, JobSpecs.DblpExtract)
      assertEquals(ws.map(_.sourceRecordId).sorted.distinct, ws.map(_.sourceRecordId).sorted, clue)
      val byKey = ws.map(w => w.sourceRecordId -> w.title).toMap
      assertEquals(byKey("journals/adv/Dup1"), "Identical duplicate", clue)
      assertEquals(byKey("journals/adv/Conf1"), "Alpha conflict", clue)
      assertEquals(byKey("journals/adv/Mix1"), "Alpha mixed", clue)
      assertEquals(ws.size, 3 + 4, clue)
      // Dup1: 3 identical copies (2 duplicates). Mix1: 2 identical + 1 differing (1 duplicate, 1 conflict).
      // Conf1: 2 differing copies (1 conflict).
      assertEquals(j.pipeline(Counters.Input), 12L, clue)
      assertEquals(j.pipeline(Counters.Duplicate), 3L, clue)
      assertEquals(j.pipeline(Counters.Conflict), 2L, clue)
      assertEquals(j.pipeline(Counters.Accepted), 7L, clue)
      val rejects = s.rejects(JobSpecs.DblpExtract)
      assertEquals(
        rejects.map(r => (r.sourceRecordId.get, r.reasonCode)).sorted,
        Vector(
          ("journals/adv/Conf1", RejectReason.ConflictingDuplicate),
          ("journals/adv/Mix1", RejectReason.ConflictingDuplicate)
        ),
        clue
      )
      assertEquals(j.pipeline(Counters.Rejected), 2L, clue)
      // Each reject records the losing copy: file b, with its own byte offset.
      assert(
        rejects.forall(r => r.inputPath == "b.xml" && r.excerpt.exists(_.contains("Beta"))),
        clue
      )
      assertEquals(
        j.pipeline(Counters.Input),
        j.pipeline(Counters.Accepted) + j.pipeline(Counters.Rejected) + j.pipeline(
          Counters.Duplicate
        ),
        clue
      )
    }
    // Same logical output whatever the file order or split size.
    val (_, s0, j0) = runs.head
    runs.tail.foreach { (clue, s, j) =>
      assertEquals(
        s.lines(JobSpecs.DblpExtract, Dirs.Works).sorted,
        s0.lines(JobSpecs.DblpExtract, Dirs.Works).sorted,
        clue
      )
      assertEquals(
        s.lines(JobSpecs.DblpExtract, Dirs.Rejects).sorted,
        s0.lines(JobSpecs.DblpExtract, Dirs.Rejects).sorted,
        clue
      )
      assertEquals(scholarchainCounters(j), scholarchainCounters(j0), clue)
    }
  }

  test(
    "J02 Crossref: a differing copy that is itself duplicated is counted once per input record"
  ) {
    val dir = tempDir("dup-j02")
    val rec = (t: String) =>
      s"""{"DOI":"10.5555/adv.d1","title":["$t"],"author":[{"given":"Ada","family":"Lovelace"}],"issued":{"date-parts":[[2021]]}}"""
    val f1 =
      write(dir, "c1.jsonl", Seq(rec("Alpha title"), rec("Beta title")).mkString("", "\n", "\n"))
    val f2 = write(dir, "c2.jsonl", Seq(rec("Beta title")).mkString("", "\n", "\n"))
    val s  = steps(inputRoot = Some(dir))
    val j  = s.steps.sourceNormalize(
      PipelineInputs(
        Vector.empty,
        hpath(f1),
        Vector.empty,
        Vector.empty,
        Vector(hpath(f1), hpath(f2)),
        Vector.empty
      )
    )
    val ws = works(s, JobSpecs.SourceNormalize)
    assertEquals(
      ws.map(w => (w.sourceRecordId, w.title)),
      Vector(("10.5555/adv.d1", "Alpha title"))
    )
    assertEquals(j.pipeline(Counters.Input), 3L)
    assertEquals(j.pipeline(Counters.Accepted), 1L)
    assertEquals(
      j.pipeline(Counters.Accepted) + j.pipeline(Counters.Rejected) + j.pipeline(
        Counters.Duplicate
      ),
      3L,
      s"accepted=${j.pipeline(Counters.Accepted)} rejected=${j.pipeline(Counters.Rejected)} duplicate=${j.pipeline(Counters.Duplicate)} conflict=${j.pipeline(Counters.Conflict)}"
    )
    assertEquals(s.rejects(JobSpecs.SourceNormalize).size.toLong, j.pipeline(Counters.Rejected))
  }

  test("J02 Crossref: DOIs that differ only in resolver prefix or case are one record ID") {
    val dir = tempDir("dup-j02-doi")
    val rec = (doi: String) =>
      s"""{"DOI":"$doi","title":["Same work"],"author":[{"given":"Ada","family":"Lovelace"}],"issued":{"date-parts":[[2021]]}}"""
    val f = write(
      dir,
      "c.jsonl",
      Seq(
        rec("10.5555/ADV.Case1"),
        rec("https://doi.org/10.5555/adv.case1"),
        rec("10.5555/adv.case1")
      ).mkString("", "\n", "\n")
    )
    val s = steps(inputRoot = Some(dir))
    val j = s.steps.sourceNormalize(
      PipelineInputs(
        Vector.empty,
        hpath(f),
        Vector.empty,
        Vector.empty,
        Vector(hpath(f)),
        Vector.empty
      )
    )
    val ws = works(s, JobSpecs.SourceNormalize)
    assertEquals(ws.map(_.sourceRecordId), Vector("10.5555/adv.case1"))
    assertEquals(ws.head.workId, "doi:10.5555/adv.case1")
    assertEquals(j.pipeline(Counters.Input), 3L)
    assertEquals(j.pipeline(Counters.Accepted), 1L)
  }

  // --- J03 same-record identifier links -----------------------------------------------------

  test(
    "J01 + J03: two ee spellings of one DOI on one record collapse to one link with the smallest rawValue, in both orders"
  ) {
    val dir  = tempDir("dup-j03")
    val ees  = Seq("https://dx.doi.org/10.1234/adv.x", "https://doi.org/10.1234/ADV.X")
    val outs = Seq(ees, ees.reverse).map { order =>
      val extra = order.map(u => s"<ee>$u</ee>").mkString
      val f     = write(
        dir,
        s"ee-${order.head.length}.xml",
        dblpDoc(article("journals/adv/Ee1", "Two DOI spellings", extra = extra))
      )
      val s = steps(dtd = Some(writeDtd(dir)), inputRoot = Some(dir))
      s.steps.dblpExtract(Seq(hpath(f)))
      val j3 =
        s.steps.identifierExtract(Seq(s.run.dir(JobSpecs.DblpExtract, Dirs.LinkObservations)))
      (s, j3)
    }
    outs.foreach { (s, j3) =>
      val links = s.records[IdentifierLink](JobSpecs.IdentifierExtract, Dirs.IdentifierLinks)
      val dois  = links.filter(_.kind == IdentifierKind.Doi)
      assertEquals(dois.map(_.rawValue), Vector("https://doi.org/10.1234/ADV.X"))
      assertEquals(dois.head.normalizedValue, "10.1234/adv.x")
      assertEquals(links.map(_.linkId).distinct.size, links.size)
      assertEquals(j3.pipeline(Counters.Duplicate), 1L)
      assertEquals(j3.detail("SAME_RECORD_DUPLICATES_COLLAPSED"), 1L)
      assertEquals(j3.pipeline(Counters.Input), links.size.toLong + 1L)
    }
    assertEquals(
      outs(0)._1.lines(JobSpecs.IdentifierExtract, Dirs.IdentifierLinks).sorted,
      outs(1)._1.lines(JobSpecs.IdentifierExtract, Dirs.IdentifierLinks).sorted
    )
  }

  test(
    "J03: link observations split over files and splits, in every arrival order, give one link and an exact duplicate count"
  ) {
    val b  = RecordBuilders(settings())
    val mk = (raw: String) =>
      b.link(
        SourceType.Crossref,
        "10.5555/adv.l1",
        LinkSubjectType.Work,
        "doi:10.5555/adv.l1",
        IdentifierKind.Doi,
        raw,
        raw,
        IdentifierDerivation.SourceField
      ).fold(fail(_), identity)
    val forms = Vector(
      "https://doi.org/10.5555/ADV.L1",
      "10.5555/adv.l1",
      "doi:10.5555/Adv.L1",
      "https://dx.doi.org/10.5555/adv.l1"
    )
    val links = forms.map(mk)
    assertEquals(links.map(_.linkId).distinct.size, 1, "fixture: all forms share one link ID")
    val smallest = forms.min
    val outputs  =
      Seq(links, links.reverse, Vector(links(2), links(0), links(3), links(1))).zipWithIndex.map {
        (order, n) =>
          val dir = tempDir(s"j03-order-$n")
          // Each observation in its own file, plus one exact copy of the first, so files and splits differ.
          order.zipWithIndex.foreach((l, i) => write(dir, f"part-m-$i%05d", Codec.encode(l) + "\n"))
          write(dir, "part-m-00099", Codec.encode(order.head) + "\n")
          val s   = steps()
          val j   = s.steps.identifierExtract(Seq(hpath(dir)))
          val out = s.records[IdentifierLink](JobSpecs.IdentifierExtract, Dirs.IdentifierLinks)
          assertEquals(out.map(_.rawValue), Vector(smallest), s"order $n")
          assertEquals(j.pipeline(Counters.Input), 5L, s"order $n")
          assertEquals(j.pipeline(Counters.Duplicate), 4L, s"order $n")
          assertEquals(j.detail("SAME_RECORD_DUPLICATES_COLLAPSED"), 4L, s"order $n")
          assertEquals(j.pipeline(Counters.Conflict), 0L, s"order $n")
          s.lines(JobSpecs.IdentifierExtract, Dirs.IdentifierLinks)
      }
    assert(outputs.forall(_ == outputs.head))
  }
