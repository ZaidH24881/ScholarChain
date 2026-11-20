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
 * XML comments in DBLP input are ignored entirely: inside records, outside records, and across
 * split boundaries, with a bounded look-back for splits that start inside a comment.
 */
class DblpCommentSuite extends munit.FunSuite:
  override val munitTimeout: Duration = 15.minutes

  private val types = HadoopConfig.KnownDblpRecordTypes

  private def rec(key: String, title: String, extra: String = "", tpe: String = "article") =
    s"""<$tpe mdate="2026-01-01" key="$key"><author>Ada Lovelace</author><title>$title</title>$extra<year>2020</year><journal>J. T.</journal></$tpe>"""

  /** Comments inside a record, around records, empty, adjacent, and `-->` in plain text. */
  private val doc: String =
    Seq(
      """<?xml version="1.0" encoding="UTF-8"?>""",
      "<dblp>",
      rec(
        "journals/t/Host1",
        "Host record",
        extra =
          """<!-- <inproceedings mdate="2026-01-01" key="conf/t/Phantom1"><author>Eve Phantom</author><title>Phantom</title><year>2020</year></inproceedings> -->"""
      ),
      """<!-- removed: <article mdate="2026-01-01" key="journals/t/Ghost1"><author>Ghost Writer</author><title>Ghost</title><year>2020</year></article> -->""",
      rec("journals/t/Next1", "Record after the comment"),
      """<!----><!-- adjacent -->""" + rec("journals/t/Adj1", "Adjacent record"),
      rec("journals/t/Arrow1", "Arrows --> in plain text"),
      """<!-- <www mdate="2026-01-01" key="homepages/t/GhostPerson"><author>X</author><title>Home Page</title></www> -->""",
      rec("journals/t/Last1", "Last record"),
      "</dblp>",
      ""
    ).mkString("\n")

  private val bytes    = doc.getBytes(StandardCharsets.UTF_8)
  private val expected =
    Vector(
      "journals/t/Host1",
      "journals/t/Next1",
      "journals/t/Adj1",
      "journals/t/Arrow1",
      "journals/t/Last1"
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

  private lazy val parser = new DblpRecordParser(
    DblpEntities.fromDtd(
      new String(sampleBytes("dblp/dblp-2023-06-28.dtd"), StandardCharsets.ISO_8859_1)
    )
  )

  test("a comment inside a record is part of the record and never starts or cuts one") {
    val rs = scanSplit(bytes, 0L, Long.MaxValue)
    assertEquals(rs.map(keyOf), expected)
    assert(rs.forall(_.terminated))
    val host = rs.head
    val text = new String(host.bytes, StandardCharsets.UTF_8)
    assert(text.contains("conf/t/Phantom1") && text.endsWith("</article>"), text)
    val parsed = parser.parse(text).fold(fail(_), identity)
    assertEquals(parsed.key, Some("journals/t/Host1"))
    assertEquals(parsed.title, Some("Host record"))
    assertEquals(parsed.year, Some("2020"))
    assertEquals(parsed.authors.map(_.name), Vector("Ada Lovelace"))
  }

  test("every two-way split position gives every record exactly once and no commented record") {
    val whole = shape(scanSplit(bytes, 0L, Long.MaxValue))
    (1 until bytes.length).foreach { s =>
      val got =
        scanSplit(bytes, 0L, s.toLong) ++ scanSplit(bytes, s.toLong, bytes.length.toLong)
      assertEquals(shape(got), whole, s"split at $s")
    }
  }

  test("every split size gives every record exactly once and no commented record") {
    val whole = shape(scanSplit(bytes, 0L, Long.MaxValue))
    (1 to bytes.length).foreach { size =>
      val got = (0 until bytes.length by size).toVector.flatMap { s =>
        scanSplit(bytes, s.toLong, math.min(bytes.length, s + size).toLong)
      }
      assertEquals(shape(got), whole, s"split size $size")
    }
  }

  test(
    "look-back: inside the opener, the body, and the closer is inside; after the closer is not"
  ) {
    val b = "ab<!-- x -->cd".getBytes(StandardCharsets.US_ASCII)
    // Offsets: '<' at 2, opener 2..5, closer 9..11, 'c' at 12.
    def at(s: Int) = SectionLookback.openSectionAt(b, 0L, s.toLong).map(_.at)
    assertEquals(at(1), None)
    assertEquals(at(2), None, "a split starting at '<' reads the opener itself")
    (3 to 11).foreach(s => assertEquals(at(s), Some(2L), s"start $s"))
    assertEquals(
      SectionLookback.openSectionAt(b, 0L, 5L).map(_.kind),
      Some(SkippedSection.Comment)
    )
    assertEquals(at(12), None)
    assertEquals(at(13), None)
    // The window may begin after the file start: offsets stay absolute.
    assertEquals(SectionLookback.openSectionAt(b.drop(1), 1L, 7L).map(_.at), Some(2L))
    // No boundary in the window: outside.
    assertEquals(SectionLookback.openSectionAt("abcdef".getBytes, 100L, 103L), None)
  }

  test("a comment longer than the comment window fails the scan instead of being guessed at") {
    val long = rec("journals/t/A1", "A") + "<!-- " + ("x" * 60) + " -->" + rec("journals/t/B1", "B")
    val lb   = long.getBytes(StandardCharsets.UTF_8)
    intercept[DblpCommentTooLongException](scanSplit(lb, 0L, Long.MaxValue, window = 32))
    // Inside a record as well.
    val inRec = rec("journals/t/C1", "C", extra = "<!-- " + ("y" * 60) + " -->")
    intercept[DblpCommentTooLongException](
      scanSplit(inRec.getBytes(StandardCharsets.UTF_8), 0L, Long.MaxValue, window = 32)
    )
    // A comment exactly as long as the window is fine: 5 + 23 + 4 = 32 bytes.
    val exact = "<!-- " + ("z" * 23) + " -->" + rec("journals/t/D1", "D")
    assertEquals(exact.indexOf("-->") + 3, 32)
    assertEquals(
      scanSplit(exact.getBytes(StandardCharsets.UTF_8), 0L, Long.MaxValue, window = 32).map(keyOf),
      Vector("journals/t/D1")
    )
  }

  test("the comment window setting has a 1 MiB default and is range-checked") {
    assertEquals(DblpRecordScanner.commentWindow(new Configuration(false)), 1 << 20)
    val c = new Configuration(false)
    c.setInt(DblpRecordScanner.CommentWindowKey, 4)
    intercept[IllegalArgumentException](DblpRecordScanner.commentWindow(c))
    c.setInt(DblpRecordScanner.CommentWindowKey, 4096)
    assertEquals(DblpRecordScanner.commentWindow(c), 4096)
  }

  // ------------------------------------------------------------------ J01 under LocalJobRunner

  private def prepareJ01(
      extra: Map[String, String],
      content: Array[Byte] = bytes
  ): (PipelineRun, PipelineSteps, Configuration, org.apache.hadoop.fs.Path) =
    val dir  = tempDir("dblp-comment-job")
    val file = dir.resolve("comments.xml")
    Files.write(file, content)
    val conf = LocalRepo.localConf(tempDir("dblp-comment-scratch"))
    extra.foreach((k, v) => conf.set(k, v))
    val run =
      givenRun(LocalRepo.hpath(tempDir("dblp-comment-out")), Some(dir.toString), hadoopConfig())
    val steps = PipelineSteps(conf, run, Some(LocalRepo.hpath(sample("dblp/dblp-2023-06-28.dtd"))))
    (run, steps, conf, LocalRepo.hpath(file))

  private def runJ01(extra: Map[String, String]): (PipelineRun, JobReport, Configuration) =
    val (run, steps, conf, file) = prepareJ01(extra)
    (run, steps.dblpExtract(Seq(file)), conf)

  private def workKeys(run: PipelineRun, conf: Configuration): Vector[String] =
    OutputFiles
      .readLines(conf, run.dir(JobSpecs.DblpExtract, Dirs.Works))
      .map(Codec.decode[WorkRecord](_, "work").sourceRecordId)
      .sorted

  test("J01: split boundaries inside comments never emit a commented-out record") {
    val ghost   = doc.indexOf("""<article mdate="2026-01-01" key="journals/t/Ghost1"""")
    val opener  = doc.indexOf("<!-- removed")
    val phantom = doc.indexOf("""<inproceedings mdate="2026-01-01" key="conf/t/Phantom1"""")
    val sizes   = Seq(opener + 1, opener + 2, opener + 4, ghost - 1, ghost, phantom - 2, phantom)
    sizes.distinct.foreach { size =>
      val (run, j, conf) = runJ01(Map(FileInputFormat.SPLIT_MAXSIZE -> size.toString))
      val clue           = s"split.maxsize=$size, map tasks=${j.mapTasks}"
      assert(j.mapTasks >= 2, clue)
      assertEquals(workKeys(run, conf), expected.sorted, clue)
      assertEquals(j.pipeline(Counters.Input), expected.size.toLong, clue)
      assertEquals(j.pipeline(Counters.Rejected), 0L, clue)
    }
  }

  test("J01: a comment longer than the window fails the job, so no record is written") {
    // Splits of 100 bytes start inside the comment more than 64 bytes after its opener, where the
    // look-back cannot see the opener; the task that reads the opener fails the job.
    val (run, steps, conf, file) = prepareJ01(
      Map(DblpRecordScanner.CommentWindowKey -> "64", FileInputFormat.SPLIT_MAXSIZE -> "100")
    )
    val e = intercept[PipelineFailure](steps.dblpExtract(Seq(file)))
    assert(e.getMessage.contains(JobSpecs.DblpExtract.name), e.getMessage)
    assertEquals(workKeys(run, conf), Vector.empty)
  }
