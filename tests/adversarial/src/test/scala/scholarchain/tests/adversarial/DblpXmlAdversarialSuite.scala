package scholarchain.tests.adversarial

import com.sun.net.httpserver.HttpServer
import java.net.{InetAddress, InetSocketAddress}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path as JPath}
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration.*
import scholarchain.core.*
import scholarchain.core.config.HadoopConfig
import scholarchain.hadoop.*
import scholarchain.hadoop.jobs.JobSpecs
import scholarchain.tests.adversarial.Adv.*

/**
 * Work order 10, case 1: malformed and adversarial DBLP XML through the real J01 mapper and reducer
 * (`DblpInputFormat`, `DblpRecordMapper`, `NormalizedRecordReducer`) under LocalJobRunner.
 */
class DblpXmlAdversarialSuite extends munit.FunSuite:
  override val munitTimeout: Duration = 15.minutes

  private val SplitMax = "mapreduce.input.fileinputformat.split.maxsize"

  private def runJ01(
      dir: JPath,
      files: Seq[JPath],
      extra: Map[String, String] = Map.empty,
      dtdExtra: String = "",
      h: HadoopConfig = hadoopConfig()
  ): (Steps, JobReport) =
    val dtd = writeDtd(dir, dtdExtra)
    val s   = steps(h, Some(dtd), extra, Some(dir))
    (s, s.steps.dblpExtract(files.map(hpath)))

  private def byKey(s: Steps): Map[String, WorkRecord] =
    val ws = works(s, JobSpecs.DblpExtract)
    assertEquals(ws.map(_.sourceRecordId).distinct.size, ws.size, "one work per DBLP key")
    ws.map(w => w.sourceRecordId -> w).toMap

  private def indexOf(hay: Array[Byte], needle: String): Long =
    val n = needle.getBytes(StandardCharsets.UTF_8)
    val i = (0 to hay.length - n.length).indexWhere(i =>
      java.util.Arrays.equals(hay, i, i + n.length, n, 0, n.length)
    )
    assert(i >= 0, s"marker not found: $needle")
    i.toLong

  private def validReject(h: HadoopConfig)(r: RejectRecord): Unit =
    given Validator[RejectRecord] = Validator.rejectRecord(h.rejects)
    Validation.validate(r).fold(e => fail(s"reject ${r.rejectId} invalid: $e"), _ => ())

  test(
    "unclosed, truncated, mismatched, nested, and stray tags: bad records rejected once, good ones intact"
  ) {
    val dir  = tempDir("dblp-malformed")
    val body = Seq(
      article("journals/adv/Ok1", "First clean record"),
      """<article mdate="2026-01-01" key="journals/adv/Unclosed1"><author>Ada Lovelace</author><title>Never closed</title><year>2020</year>""",
      article("journals/adv/Ok2", "Second clean record"),
      """stray text &amp; </article> </inproceedings> <notarecord>x</notarecord> <articles>no</articles>""",
      article(
        "journals/adv/Stray1",
        "Title <i>with</i> <foo>unknown</foo> markup",
        extra = """<bogus attr="1"/><cdrom>x</cdrom>"""
      ),
      article("journals/adv/Mismatch1", "Bad <i>nesting"),
      """<article mdate="2026-01-01" key="journals/adv/Outer1"><author>Ada Lovelace</author><title>Outer</title>""" +
        article("conf/adv/Inner1", "Inner record", tpe = "inproceedings") +
        "<year>2020</year></article>",
      """<!-- <article mdate="2026-01-01" key="journals/adv/Commented1"><author>X Y</author><title>Commented out</title><year>2020</year></article> -->""",
      article("journals/adv/Ok3", "Third clean record")
    ).mkString("\n")
    val text =
      dblpDoc(body).stripSuffix("</dblp>\n") +
        """<article mdate="2026-01-01" key="journals/adv/Trunc1"><author>Ada Lov"""
    val file   = write(dir, "malformed.xml", text)
    val bytes  = Files.readAllBytes(file)
    val h      = hadoopConfig()
    val (s, j) = runJ01(dir, Seq(file), h = h)
    val ws     = byKey(s)
    val good   = Map(
      "journals/adv/Ok1"    -> "First clean record",
      "journals/adv/Ok2"    -> "Second clean record",
      "journals/adv/Ok3"    -> "Third clean record",
      "journals/adv/Stray1" -> "Title with unknown markup"
    )
    good.foreach { (k, t) =>
      assert(ws.contains(k), s"$k missing; works: ${ws.keys.toSeq.sorted}")
      assertEquals(ws(k).title, t, k)
      assertEquals(ws(k).authors.map(_.rawName), Vector("Ada Lovelace"), k)
      assertEquals(ws(k).year, Some(2020), k)
    }
    val bad = Vector(
      "journals/adv/Mismatch1",
      "journals/adv/Outer1",
      "journals/adv/Trunc1",
      "journals/adv/Unclosed1"
    )
    assert(bad.forall(k => !ws.contains(k)), s"malformed records became works: ${ws.keys}")
    assert(!ws.contains("journals/adv/Commented1"), "a commented-out record became a work")
    val rejects = s.rejects(JobSpecs.DblpExtract)
    assertEquals(rejects.flatMap(_.sourceRecordId).sorted, bad)
    assert(rejects.forall(_.reasonCode == RejectReason.MalformedXml), rejects.map(_.reasonCode))
    assertEquals(j.pipeline(Counters.Rejected), 4L)
    assertEquals(
      j.counter(Counters.RejectReasons, s"${Stage.DblpExtract}.${RejectReason.MalformedXml}"),
      4L
    )
    assertEquals(j.pipeline(Counters.Accepted), ws.size.toLong)
    rejects.foreach(validReject(h))
    // Every reject points at the start tag of its own record.
    rejects.foreach { r =>
      val k = r.sourceRecordId.get
      assertEquals(
        r.byteOffset,
        Some(indexOf(bytes, s"""<article mdate="2026-01-01" key="$k"""")),
        k
      )
    }
  }

  test(
    "a comment inside a record that holds a record-like element neither splits the record nor creates a phantom work"
  ) {
    val dir  = tempDir("dblp-comment")
    val body = Seq(
      """<article mdate="2026-01-01" key="journals/adv/Host1"><author>Ada Lovelace</author><title>Host record</title><!-- <inproceedings mdate="2026-01-01" key="conf/adv/Phantom1"><author>Eve Phantom</author><title>Phantom</title><year>2020</year></inproceedings> --><year>2020</year><journal>J. Adv.</journal></article>""",
      article("journals/adv/After1", "Record after the host")
    ).mkString("\n")
    val (s, j) = runJ01(dir, Seq(write(dir, "comment.xml", dblpDoc(body))))
    val ws     = byKey(s)
    assert(!ws.contains("conf/adv/Phantom1"), s"commented-out text became a work: ${ws.keys}")
    assertEquals(ws.keySet, Set("journals/adv/Host1", "journals/adv/After1"))
    assertEquals(ws("journals/adv/Host1").title, "Host record")
    assertEquals(j.pipeline(Counters.Rejected), 0L)
  }

  test(
    "declared DTD entities, character references, and predefined entities resolve; an undeclared entity is a reject"
  ) {
    val dir  = tempDir("dblp-entities")
    val body = Seq(
      article(
        "journals/adv/Ent1",
        "M&ouml;bius &amp; Gr&#252;n &#x00E9;t&#233; &lt;b&gt;",
        authors = Seq("J&ouml;rg M&uuml;ller", "Ren&eacute; Ch&#xE4;r")
      ),
      article("journals/adv/Ent2", "Undeclared &nbspx; entity"),
      article("journals/adv/Ent3", "Clean after the undeclared one")
    ).mkString("\n")
    val (s, j) = runJ01(dir, Seq(write(dir, "entities.xml", dblpDoc(body))))
    val ws     = byKey(s)
    assertEquals(ws.keySet, Set("journals/adv/Ent1", "journals/adv/Ent3"))
    assertEquals(ws("journals/adv/Ent1").title, "Möbius & Grün été <b>")
    assertEquals(ws("journals/adv/Ent1").authors.map(_.rawName), Vector("Jörg Müller", "René Chär"))
    assertEquals(
      ws("journals/adv/Ent1").authors.map(_.normalizedName),
      Vector("jorg muller", "rene char")
    )
    val rejects = s.rejects(JobSpecs.DblpExtract)
    assertEquals(
      rejects.map(r => (r.sourceRecordId, r.reasonCode)),
      Vector((Some("journals/adv/Ent2"), RejectReason.MalformedXml))
    )
    assertEquals(j.pipeline(Counters.Rejected), 1L)
  }

  test(
    "external entities and DOCTYPEs (file and URL, DTD, document, and inline) are never resolved"
  ) {
    val dir    = tempDir("dblp-xxe")
    val canary = s"CANARY-${java.util.UUID.randomUUID()}"
    val secret = write(dir, "secret.txt", canary)
    val hits   = new AtomicInteger(0)
    val server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress, 0), 0)
    server.createContext(
      "/",
      ex =>
        hits.incrementAndGet()
        val b = s"""<!ENTITY leaked "$canary">$canary""".getBytes(StandardCharsets.UTF_8)
        ex.sendResponseHeaders(200, b.length.toLong)
        ex.getResponseBody.write(b)
        ex.close()
    )
    server.start()
    try
      val port     = server.getAddress.getPort
      val url      = s"http://127.0.0.1:$port"
      val fileUrl  = secret.toUri.toString
      val dtdExtra =
        s"""<!ENTITY xxefile SYSTEM "$fileUrl">
           |<!ENTITY xxehttp SYSTEM "$url/dtd-general">
           |<!ENTITY xxepublic PUBLIC "-//ADV//X" "$url/dtd-public">
           |<!ENTITY % xxepe SYSTEM "$url/dtd-param">
           |%xxepe;
           |""".stripMargin
      val doctype =
        s"""<!DOCTYPE dblp SYSTEM "$url/doc-dtd" [
           |  <!ENTITY docfile SYSTEM "$fileUrl">
           |  <!ENTITY dochttp SYSTEM "$url/doc-general">
           |  <!ENTITY % docpe SYSTEM "$url/doc-param">
           |  %docpe;
           |]>""".stripMargin
      val body = Seq(
        article("journals/adv/X1", "A &xxefile; B"),
        article("journals/adv/X2", "A &xxehttp; B"),
        article("journals/adv/X3", "A &xxepublic; B"),
        article("journals/adv/X4", "A &docfile; B"),
        article("journals/adv/X5", "A &dochttp; B"),
        s"""<article mdate="2026-01-01" key="journals/adv/X6"><!DOCTYPE x SYSTEM "$url/inline-dtd" [<!ENTITY y SYSTEM "$url/inline">]><author>Ada Lovelace</author><title>A &y; B</title><year>2020</year></article>""",
        article("journals/adv/XOk", "Clean record next to the attacks")
      ).mkString("\n")
      val (s, j) =
        runJ01(
          dir,
          Seq(write(dir, "xxe.xml", dblpDoc(body, doctype = doctype))),
          dtdExtra = dtdExtra
        )
      assertEquals(hits.get, 0, "the parser fetched an external entity or DTD over HTTP")
      val all = s.everything
      all.foreach((d, ls) =>
        assert(!ls.exists(_.contains(canary)), s"external content leaked into $d")
      )
      val ws = byKey(s)
      assertEquals(ws.keySet, Set("journals/adv/XOk"))
      assertEquals(
        s.rejects(JobSpecs.DblpExtract).flatMap(_.sourceRecordId).sorted,
        Vector(1, 2, 3, 4, 5, 6).map(i => s"journals/adv/X$i")
      )
      assertEquals(j.pipeline(Counters.Rejected), 6L)
    finally server.stop(0)
  }

  test("billion-laughs entity expansion is bounded: the record is rejected and the job finishes") {
    val dir  = tempDir("dblp-lol")
    val lols = (1 to 9)
      .map(i => s"""<!ENTITY lol$i "${s"&lol${i - 1};" * 10}">""")
      .mkString("\n")
    val dtdExtra = s"""<!ENTITY lol0 "lol">\n$lols\n"""
    val body     = Seq(
      article("journals/adv/Lol1", "Laughs &lol9; end"),
      article("journals/adv/Lol2", "A few &lol2; is fine"),
      article("journals/adv/LolOk", "Clean record after the bomb")
    ).mkString("\n")
    val started = System.nanoTime()
    val (s, j)  = runJ01(dir, Seq(write(dir, "lol.xml", dblpDoc(body))), dtdExtra = dtdExtra)
    val elapsed = (System.nanoTime() - started).nanos
    assert(elapsed < 180.seconds, s"J01 took $elapsed")
    val ws = byKey(s)
    assertEquals(ws.keySet, Set("journals/adv/Lol2", "journals/adv/LolOk"))
    assertEquals(ws("journals/adv/Lol2").title, s"A few ${"lol" * 100} is fine")
    assertEquals(
      s.rejects(JobSpecs.DblpExtract).map(r => (r.sourceRecordId, r.reasonCode)),
      Vector((Some("journals/adv/Lol1"), RejectReason.MalformedXml))
    )
    assertEquals(j.pipeline(Counters.Rejected), 1L)
  }

  // --- split boundaries -----------------------------------------------------------------------

  /** Records with multiline titles, entities, multi-byte text, and non-selected record types. */
  private def boundaryFixture: (String, Map[String, (String, Int)], Vector[String]) =
    val records = (1 to 24).toVector.map { i =>
      val key   = if i % 3 == 0 then s"conf/adv/B$i" else s"journals/adv/B$i"
      val tpe   = if i % 3 == 0 then "inproceedings" else "article"
      val title = i % 4 match
        case 0 => (s"Multiline\n   title\n\tnumber $i", s"Multiline title number $i")
        case 1 => (s"Gr&ouml;&szlig;e $i &lt;article key=&quot;x&quot;&gt; text", "")
        case 2 => (s"Ünïcödé — 名前 $i", s"Ünïcödé — 名前 $i")
        case _ =>
          (
            s"Plain ${"long " * (i * 3)}title $i",
            s"Plain ${"long " * (i * 3)}title $i".replaceAll("\\s+", " ")
          )
      val authors = (1 to (i % 5 + 1)).map(a => s"Author$a Name$i")
      (key, tpe, title, authors)
    }
    // Case 1 titles use &szlig;, which the minimal DTD does not declare: those records are rejects.
    val expected = records.collect {
      case (key, _, (_, t), authors) if t.nonEmpty => key -> (t, authors.size)
    }.toMap
    val rejected = records.collect { case (key, _, (_, ""), _) => key }.sorted
    val filler   = Seq(
      """<www mdate="2026-01-01" key="homepages/adv/P1"><author>Person One</author><title>Home Page</title></www>""",
      """<book mdate="2026-01-01" key="books/adv/Bk1"><author>Book Author</author><title>Filtered book</title><year>2001</year></book>""",
      """<incollection mdate="2026-01-01" key="reference/adv/Ic1"><author>Ic Author</author><title>Filtered chapter</title><year>2002</year></incollection>"""
    )
    val body = records
      .map((key, tpe, title, authors) => article(key, title._1, authors = authors, tpe = tpe))
      .zipWithIndex
      .flatMap((r, i) => if i % 7 == 3 then Seq(r, filler(i % 3)) else Seq(r))
      .mkString("\n  ")
    (dblpDoc(body), expected, rejected)

  test(
    "records straddling split boundaries are read exactly once and never cut, under many small split sizes"
  ) {
    val dir                        = tempDir("dblp-splits")
    val (text, expected, rejected) = boundaryFixture
    val file                       = write(dir, "boundaries.xml", text)
    val second                     =
      write(dir, "second.xml", dblpDoc(article("journals/adv/Second1", "Second file record")))
    val bytes                  = Files.readAllBytes(file)
    def start(k: String): Long =
      indexOf(bytes, s"""key="$k"""") - """<article mdate="2026-01-01" """.length
    def endTag(k: String): Long =
      val s   = start(k).toInt
      val tag = "</article>".getBytes(StandardCharsets.US_ASCII)
      ((s until bytes.length)
        .find(i => java.util.Arrays.equals(bytes, i, i + tag.length, tag, 0, tag.length))
        .get)
        .toLong
    // Anchors sit in the first quarter of the fixture so that every anchor-derived split size cuts
    // the file at least four times: the start tag of a multi-byte record (B2), the end tag of a
    // multiline record followed by a filtered record (B4), and the start tag of a reject (B5).
    val anchors = Seq(start("journals/adv/B2"), endTag("journals/adv/B4"), start("journals/adv/B5"))
    val sizes   = (anchors
      .flatMap(a => Seq(a - 1, a, a + 1, a + 4)) ++ Seq(37L, 97L, 211L, 509L)).distinct.sorted
    assert(
      bytes.length > 4 * anchors.max,
      s"fixture too small for the anchors $anchors: ${bytes.length}"
    )
    val all = expected + ("journals/adv/Second1" -> ("Second file record", 1))
    def shape(s: Steps): Map[String, (String, Int)] =
      byKey(s).view.mapValues(w => (w.title, w.authors.size)).toMap
    val (s0, j0) = runJ01(dir, Seq(file, second))
    val baseline = s0.lines(JobSpecs.DblpExtract, Dirs.Works).sorted
    assertEquals(shape(s0), all)
    // 24 boundary records + 3 filtered + 1 in the second file.
    assertEquals(j0.pipeline(Counters.Input), 28L)
    sizes.foreach { size =>
      val (s, j) = runJ01(dir, Seq(file, second), extra = Map(SplitMax -> size.toString))
      val clue   = s"split.maxsize=$size, map tasks=${j.mapTasks}"
      assert(j.mapTasks >= 3, clue)
      assertEquals(shape(s), all, clue)
      assertEquals(j.pipeline(Counters.Input), 28L, clue)
      assertEquals(j.pipeline(Counters.Duplicate), 0L, clue)
      assertEquals(j.pipeline(Counters.Conflict), 0L, clue)
      assertEquals(j.detail("DBLP_FILTERED_BY_RECORD_TYPE"), 3L, clue)
      assertEquals(s.rejects(JobSpecs.DblpExtract).flatMap(_.sourceRecordId).sorted, rejected, clue)
      assertEquals(s.lines(JobSpecs.DblpExtract, Dirs.Works).sorted, baseline, clue)
    }
  }

  test("a commented-out record is not extracted when a split boundary falls inside the comment") {
    val dir  = tempDir("dblp-split-comment")
    val body = Seq(
      article("journals/adv/C0", "Before the comment " + ("pad " * 40)),
      """<!-- removed: <article mdate="2026-01-01" key="journals/adv/Ghost1"><author>Ghost Writer</author><title>Ghost</title><year>2020</year></article> -->""",
      article("journals/adv/C1", "After the comment " + ("pad " * 40))
    ).mkString("\n")
    val file  = write(dir, "split-comment.xml", dblpDoc(body))
    val bytes = Files.readAllBytes(file)
    val ghost = indexOf(bytes, """<article mdate="2026-01-01" key="journals/adv/Ghost1"""")
    val open  = indexOf(bytes, "<!-- removed")
    // Boundaries between the comment opener and the commented start tag.
    Seq(ghost, ghost - 1, open + 4).foreach { size =>
      val (s, _) = runJ01(dir, Seq(file), extra = Map(SplitMax -> size.toString))
      assertEquals(
        byKey(s).keySet,
        Set("journals/adv/C0", "journals/adv/C1"),
        s"split.maxsize=$size"
      )
    }
  }

  test("empty, header-only, and partial-start-tag files yield no records and no failures") {
    val dir   = tempDir("dblp-empty")
    val files = Seq(
      write(dir, "empty.xml", ""),
      write(dir, "header.xml", """<?xml version="1.0" encoding="UTF-8"?>"""),
      write(dir, "partial.xml", dblpDoc("").stripSuffix("</dblp>\n") + "<artic"),
      write(dir, "partial2.xml", dblpDoc("").stripSuffix("</dblp>\n") + "<article")
    )
    val (s, j) = runJ01(dir, files)
    assertEquals(works(s, JobSpecs.DblpExtract), Vector.empty)
    assertEquals(j.pipeline(Counters.Accepted), 0L)
    // The bare "<article" at end of input is not a start tag (no terminator), so nothing is read.
    assertEquals(j.pipeline(Counters.Input), 0L)
    assertEquals(j.pipeline(Counters.Rejected), 0L)
  }
