package scholarchain.hadoop

import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.mapreduce.lib.input.FileInputFormat
import scala.concurrent.duration.*
import scholarchain.core.*
import scholarchain.core.config.HadoopConfig
import scholarchain.hadoop.TestSupport.*
import scholarchain.hadoop.dblp.*
import scholarchain.hadoop.jobs.JobSpecs

/**
 * CDATA sections in DBLP input are character data, never markup (XML 1.0): a record start tag
 * inside one never starts a record, and a record end tag inside one never ends a record. This holds
 * inside records, outside records, and across split boundaries, with the same bounded look-back as
 * comments.
 */
class DblpCdataSuite extends munit.FunSuite:
  override val munitTimeout: Duration = 15.minutes

  private val types = HadoopConfig.KnownDblpRecordTypes

  private def rec(key: String, title: String, tpe: String = "article") =
    s"""<$tpe mdate="2026-01-01" key="$key"><author>Ada Lovelace</author><title>$title</title><year>2020</year><journal>J. C.</journal></$tpe>"""

  private val phantomTitle =
    """x <article mdate="2026-01-01" key="journals/c/Phantom1"><author>Eve Phantom</author><title>Phantom</title><year>2020</year></article>"""

  private val cutTitle = "Ends </article> early"

  /**
   * A whole phantom record in a CDATA title; a record end tag in a CDATA title; a phantom record in
   * a CDATA section between records; a comment opener in a CDATA title; and a CDATA opener in a
   * comment.
   */
  private val doc: String =
    Seq(
      """<?xml version="1.0" encoding="UTF-8"?>""",
      "<dblp>",
      rec("journals/c/Host1", s"<![CDATA[$phantomTitle]]>"),
      """<![CDATA[ <inproceedings mdate="2026-01-01" key="conf/c/Ghost1"><author>G</author><title>G</title><year>2020</year></inproceedings> ]]>""",
      rec("journals/c/Cut1", s"<![CDATA[$cutTitle]]>"),
      rec("journals/c/Mixed1", "<![CDATA[a <!-- b]]> tail"),
      rec("journals/c/After1", "Record after the CDATA comment opener"),
      rec("journals/c/After2", "Second record after the CDATA comment opener"),
      """<!-- <![CDATA[ -->""",
      rec("journals/c/Last1", "Last record"),
      "</dblp>",
      ""
    ).mkString("\n")

  private val bytes    = doc.getBytes(StandardCharsets.UTF_8)
  private val expected =
    Vector(
      "journals/c/Host1",
      "journals/c/Cut1",
      "journals/c/Mixed1",
      "journals/c/After1",
      "journals/c/After2",
      "journals/c/Last1"
    )

  private def keyOf(r: ScannedRecord): String =
    "key=\"([^\"]+)\"".r
      .findFirstMatchIn(new String(r.bytes, StandardCharsets.UTF_8))
      .get
      .group(1)

  private def scanSplit(
      b: Array[Byte],
      start: Long,
      end: Long,
      window: Int = DblpRecordScanner.DefaultCommentWindow
  ): Vector[ScannedRecord] =
    val sc = DblpSplitScanner.open(
      start,
      end,
      b.length.toLong,
      types,
      window,
      (from, n) => java.util.Arrays.copyOfRange(b, from.toInt, from.toInt + n),
      at => new ByteArrayInputStream(b, at.toInt, b.length - at.toInt)
    )
    Iterator.continually(sc.next()).takeWhile(_.isDefined).flatten.toVector

  private def shape(rs: Vector[ScannedRecord]) = rs.map(r => (r.offset, r.bytes.toVector))

  private def text(r: ScannedRecord) = new String(r.bytes, StandardCharsets.UTF_8)

  private lazy val parser = new DblpRecordParser(
    DblpEntities.fromDtd(
      new String(sampleBytes("dblp/dblp-2023-06-28.dtd"), StandardCharsets.ISO_8859_1)
    )
  )

  /** Small enough that later splits use the multi-reading look-back, larger than every section. */
  private val smallWindow = 200

  test("a record inside a CDATA section is never a record of its own") {
    val rs = scanSplit(bytes, 0L, Long.MaxValue)
    assertEquals(rs.map(keyOf), expected)
    assert(rs.forall(_.terminated))
    val host = rs.head
    assert(text(host).contains("journals/c/Phantom1") && text(host).endsWith("</article>"))
    val parsed = parser.parse(text(host)).fold(fail(_), identity)
    assertEquals(parsed.key, Some("journals/c/Host1"))
    assertEquals(parsed.title, Some(phantomTitle))
    assertEquals(parsed.year, Some("2020"))
    assertEquals(parsed.authors.map(_.name), Vector("Ada Lovelace"))
  }

  test("a record end tag inside a CDATA section never cuts the record") {
    val cut = scanSplit(bytes, 0L, Long.MaxValue).find(keyOf(_) == "journals/c/Cut1").get
    assert(cut.terminated)
    assert(text(cut).endsWith("<journal>J. C.</journal></article>"), text(cut))
    val parsed = parser.parse(text(cut)).fold(fail(_), identity)
    assertEquals(parsed.title, Some(cutTitle))
    assertEquals(parsed.year, Some("2020"))
  }

  test("a comment opener inside CDATA and a CDATA opener inside a comment hide nothing") {
    val rs = scanSplit(bytes, 0L, Long.MaxValue)
    val m  = rs.find(keyOf(_) == "journals/c/Mixed1").get
    assert(m.terminated)
    assertEquals(parser.parse(text(m)).map(_.title), Right(Some("a <!-- b tail")))
    assert(rs.map(keyOf).containsSlice(Seq("journals/c/After1", "journals/c/After2")))
    assertEquals(
      rs.last.offset,
      doc.indexOf("""<article mdate="2026-01-01" key="journals/c/Last1"""").toLong
    )
  }

  test("every two-way split position gives every record exactly once and no CDATA record") {
    val whole = shape(scanSplit(bytes, 0L, Long.MaxValue))
    Seq(DblpRecordScanner.DefaultCommentWindow, smallWindow).foreach { w =>
      (1 until bytes.length).foreach { s =>
        val got =
          scanSplit(bytes, 0L, s.toLong, w) ++ scanSplit(bytes, s.toLong, bytes.length.toLong, w)
        assertEquals(shape(got), whole, s"split at $s, window $w")
      }
    }
  }

  test("every split size gives every record exactly once and no CDATA record") {
    val whole = shape(scanSplit(bytes, 0L, Long.MaxValue))
    Seq(DblpRecordScanner.DefaultCommentWindow, smallWindow).foreach { w =>
      (1 to bytes.length).foreach { size =>
        val got = (0 until bytes.length by size).toVector.flatMap { s =>
          scanSplit(bytes, s.toLong, math.min(bytes.length, s + size).toLong, w)
        }
        assertEquals(shape(got), whole, s"split size $size, window $w")
      }
    }
  }

  test("look-back: inside the CDATA opener, the body, and the closer is inside; after it is not") {
    val b = "ab<![CDATA[ x ]]>cd".getBytes(StandardCharsets.US_ASCII)
    // Offsets: '<' at 2, opener 2..10, closer 14..16, 'c' at 17.
    def at(s: Int) = SectionLookback.openSectionAt(b, 0L, s.toLong)
    assertEquals(at(1), None)
    assertEquals(at(2), None, "a split starting at '<' reads the opener itself")
    (3 to 16).foreach(s =>
      assertEquals(at(s), Some(OpenSection(2L, SkippedSection.Cdata)), s"start $s")
    )
    assertEquals(at(17), None)
    // Openers of the other kind inside a section are text.
    val c = "<!-- <![CDATA[ -->ab".getBytes(StandardCharsets.US_ASCII)
    assertEquals(SectionLookback.openSectionAt(c, 0L, 18L), None)
    assertEquals(
      SectionLookback.openSectionAt(c, 0L, 10L),
      Some(OpenSection(0L, SkippedSection.Comment))
    )
    val d = "<![CDATA[ <!-- ]]>ab".getBytes(StandardCharsets.US_ASCII)
    assertEquals(SectionLookback.openSectionAt(d, 0L, 18L), None)
    assertEquals(
      SectionLookback.openSectionAt(d, 0L, 12L),
      Some(OpenSection(0L, SkippedSection.Cdata))
    )
  }

  test("look-back: a window that starts inside a CDATA section is read in every possible state") {
    // The window starts inside a CDATA section opened before it. Read as outside, the comment
    // opener in the CDATA text would hold the start; read as inside CDATA, nothing does.
    val w = "x <!-- ]]> abc".getBytes(StandardCharsets.US_ASCII)
    // No closer for the comment reading within the bound, and the window reaches the bound: only
    // the CDATA reading is possible.
    val long = w ++ ("y" * 40).getBytes(StandardCharsets.US_ASCII)
    assertEquals(SectionLookback.openSectionAt(long, 100L, 112L, commentWindow = 16), None)
    // The input ends before the bound: both readings are possible and they disagree, so the
    // look-back fails instead of guessing.
    intercept[DblpSectionLookbackAmbiguousException](
      SectionLookback.openSectionAt(w, 100L, 112L, commentWindow = 16)
    )
  }

  test(
    "a CDATA section longer than the comment window fails the scan instead of being guessed at"
  ) {
    val long = rec("journals/c/A1", "<![CDATA[" + ("x" * 60) + "]]>")
    intercept[DblpCommentTooLongException](
      scanSplit(long.getBytes(StandardCharsets.UTF_8), 0L, Long.MaxValue, window = 32)
    )
    val outside = "<![CDATA[" + ("y" * 60) + "]]>" + rec("journals/c/B1", "B")
    intercept[DblpCommentTooLongException](
      scanSplit(outside.getBytes(StandardCharsets.UTF_8), 0L, Long.MaxValue, window = 32)
    )
    // Exactly as long as the window is fine: 9 + 20 + 3 = 32 bytes.
    val exact = "<![CDATA[" + ("z" * 20) + "]]>" + rec("journals/c/D1", "D")
    assertEquals(
      scanSplit(exact.getBytes(StandardCharsets.UTF_8), 0L, Long.MaxValue, window = 32).map(keyOf),
      Vector("journals/c/D1")
    )
  }

  // ------------------------------------------------------------------ J01 under LocalJobRunner

  private def runJ01(extra: Map[String, String]): (PipelineRun, JobReport, Configuration) =
    val dir  = tempDir("dblp-cdata-job")
    val file = dir.resolve("cdata.xml")
    Files.write(file, bytes)
    val conf = LocalRepo.localConf(tempDir("dblp-cdata-scratch"))
    extra.foreach((k, v) => conf.set(k, v))
    val run =
      givenRun(LocalRepo.hpath(tempDir("dblp-cdata-out")), Some(dir.toString), hadoopConfig())
    val steps = PipelineSteps(conf, run, Some(LocalRepo.hpath(sample("dblp/dblp-2023-06-28.dtd"))))
    (run, steps.dblpExtract(Seq(LocalRepo.hpath(file))), conf)

  private def works(run: PipelineRun, conf: Configuration): Map[String, WorkRecord] =
    OutputFiles
      .readLines(conf, run.dir(JobSpecs.DblpExtract, Dirs.Works))
      .map(Codec.decode[WorkRecord](_, "work"))
      .map(w => w.sourceRecordId -> w)
      .toMap

  test("J01: split boundaries inside CDATA sections never emit a phantom work or cut a record") {
    val phantom = doc.indexOf("""<article mdate="2026-01-01" key="journals/c/Phantom1"""")
    val ghost   = doc.indexOf("""<inproceedings mdate="2026-01-01" key="conf/c/Ghost1"""")
    val cutEnd  = doc.indexOf("</article> early")
    val sizes   = Seq(phantom, ghost, cutEnd)
    sizes.distinct.foreach { size =>
      val (run, j, conf) = runJ01(Map(FileInputFormat.SPLIT_MAXSIZE -> size.toString))
      val clue           = s"split.maxsize=$size, map tasks=${j.mapTasks}"
      assert(j.mapTasks >= 2, clue)
      val ws = works(run, conf)
      assertEquals(ws.keySet, expected.toSet, clue)
      assertEquals(ws.get("journals/c/Host1").map(_.title), Some(phantomTitle), clue)
      assertEquals(ws.get("journals/c/Cut1").map(_.title), Some(cutTitle), clue)
      assertEquals(j.pipeline(Counters.Input), expected.size.toLong, clue)
      assertEquals(j.pipeline(Counters.Rejected), 0L, clue)
    }
  }
