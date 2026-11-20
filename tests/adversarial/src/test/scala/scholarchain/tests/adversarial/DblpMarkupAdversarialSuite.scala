package scholarchain.tests.adversarial

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import scala.concurrent.duration.*
import scholarchain.core.*
import scholarchain.hadoop.*
import scholarchain.hadoop.dblp.{DblpEntities, DblpRecordParser}
import scholarchain.hadoop.jobs.JobSpecs
import scholarchain.tests.adversarial.Adv.*

/**
 * Phase 11 work order 01, category 1: malformed and truncated DBLP XML not covered by
 * `DblpXmlAdversarialSuite` (work order 10): CDATA sections, end tags with white space, a file cut
 * inside a multi-byte character, a comment left open at the end of a file, and attribute-level
 * well-formedness errors. The record parser is called directly; whole files go through the real J01
 * job (`DblpInputFormat`, `DblpRecordMapper`, `NormalizedRecordReducer`) under LocalJobRunner.
 */
class DblpMarkupAdversarialSuite extends munit.FunSuite:
  override val munitTimeout: Duration = 15.minutes

  private val parser = DblpRecordParser(DblpEntities.fromDtd(dtdText()))

  // ---- record parser ------------------------------------------------------------------------------

  test("1. parser: a CDATA title keeps its literal text, markup characters included") {
    val r = parser.parse(
      """<article mdate="2026-01-01" key="journals/adv/P1"><author>Ada Lovelace</author><title><![CDATA[A <b> & C]]></title><year>2020</year></article>"""
    )
    assertEquals(r.map(_.title), Right(Some("A <b> & C")))
  }

  test(
    "1. parser: duplicate or unquoted attributes and two record elements are XML errors, not records"
  ) {
    val bad = Seq(
      """<article mdate="2026-01-01" key="journals/adv/A" key="journals/adv/B"><title>T</title></article>""",
      """<article mdate=2026-01-01 key="journals/adv/A"><title>T</title></article>""",
      """<article key="journals/adv/A"><title>T</title></article><article key="journals/adv/B"><title>U</title></article>""",
      """<article key="journals/adv/A"><title>T</article></title>""",
      """<article key="journals/adv/A"><title>T</title>"""
    )
    bad.foreach(x => assert(parser.parse(x).isLeft, s"accepted: $x -> ${parser.parse(x)}"))
  }

  // ---- whole files through J01 -----------------------------------------------------------------------

  private lazy val run: (Steps, JobReport, Map[String, Array[Byte]]) =
    val dir   = tempDir("dblp-markup")
    val cdata = dblpDoc(
      Seq(
        article("journals/adv/Cdata1", "<![CDATA[A <b> & C]]>"),
        // The CDATA text of the host holds a complete record. It is character data, never a record.
        """<article mdate="2026-01-01" key="journals/adv/CdataHost"><author>Ada Lovelace</author><title><![CDATA[x <article mdate="2026-01-01" key="journals/adv/Phantom1"><author>Eve Phantom</author><title>Phantom</title><year>2020</year></article>]]></title><year>2020</year><journal>J. Adv.</journal></article>""",
        article("journals/adv/AfterCdata", "Clean after CDATA")
      ).mkString("\n")
    )
    val spaced = dblpDoc(
      Seq(
        """<article mdate="2026-01-01" key="journals/adv/SpaceEnd"><author>Ada Lovelace</author><title>Spaced end tag</title><year>2020</year><journal>J. Adv.</journal></article >""",
        article("journals/adv/AfterSpace", "Clean after spaced end tag")
      ).mkString("\n")
    )
    // A clean record, then a record cut after the first byte of the two-byte UTF-8 encoding of 'é'.
    val head =
      dblpDoc(article("journals/adv/BeforeCut", "Clean before the cut")).stripSuffix("</dblp>\n")
    val cutRecord =
      """<article mdate="2026-01-01" key="journals/adv/Cut1"><author>Ada Lovelace</author><title>Caf"""
    val cutBytes    = (head + cutRecord).getBytes(StandardCharsets.UTF_8) ++ Array(0xc3.toByte)
    val openComment =
      dblpDoc(article("journals/adv/BeforeComment", "Clean before the open comment"))
        .stripSuffix("</dblp>\n") +
        """<!-- never closed <article mdate="2026-01-01" key="journals/adv/InComment"><author>Ghost</author><title>Ghost</title><year>2020</year></article>"""
    val files = Map(
      "cdata.xml"   -> cdata.getBytes(StandardCharsets.UTF_8),
      "spaced.xml"  -> spaced.getBytes(StandardCharsets.UTF_8),
      "cut.xml"     -> cutBytes,
      "comment.xml" -> openComment.getBytes(StandardCharsets.UTF_8)
    )
    val paths = files.toSeq.sortBy(_._1).map((n, b) => Files.write(dir.resolve(n), b))
    val s     = steps(dtd = Some(writeDtd(dir)), inputRoot = Some(dir))
    (s, s.steps.dblpExtract(paths.map(hpath)), files)

  private def worksByKey: Map[String, WorkRecord] =
    works(run._1, JobSpecs.DblpExtract).map(w => w.sourceRecordId -> w).toMap

  private def rejectsByKey: Map[String, RejectRecord] =
    run._1.rejects(JobSpecs.DblpExtract).flatMap(r => r.sourceRecordId.map(_ -> r)).toMap

  test("1. J01: a CDATA title is extracted with its literal text") {
    assertEquals(worksByKey.get("journals/adv/Cdata1").map(_.title), Some("A <b> & C"))
    assertEquals(worksByKey.get("journals/adv/AfterCdata").map(_.title), Some("Clean after CDATA"))
  }

  test("1. J01: a record written inside a CDATA section never becomes a work of its own") {
    val ws = worksByKey
    assert(
      !ws.contains("journals/adv/Phantom1"),
      s"CDATA text became the work journals/adv/Phantom1 (title '${ws.get("journals/adv/Phantom1").map(_.title)}'); " +
        s"host outcome: work=${ws.contains("journals/adv/CdataHost")}, reject=${rejectsByKey.get("journals/adv/CdataHost").map(_.reasonCode)}"
    )
    // The host itself is either one work or one reject, never both and never lost.
    assert(ws.contains("journals/adv/CdataHost") != rejectsByKey.contains("journals/adv/CdataHost"))
  }

  test("1. J01: an end tag with white space is valid XML and never swallows the next record") {
    // `</article >` is a well-formed end tag (XML 1.0, production ETag). The scanner does not see it
    // as the end marker, so it stops at the next start tag; the bytes it hands the parser are still
    // the complete record, which must be accepted, and the record after it must be read intact.
    assertEquals(
      worksByKey.get("journals/adv/SpaceEnd").map(_.title),
      Some("Spaced end tag")
    )
    assert(!rejectsByKey.contains("journals/adv/SpaceEnd"))
    assertEquals(
      worksByKey.get("journals/adv/AfterSpace").map(_.title),
      Some("Clean after spaced end tag")
    )
  }

  test(
    "1. J01: a file cut inside a multi-byte character rejects only the cut record, with a valid reject"
  ) {
    val h = hadoopConfig()
    assertEquals(
      worksByKey.get("journals/adv/BeforeCut").map(_.title),
      Some("Clean before the cut")
    )
    val r = rejectsByKey.get("journals/adv/Cut1")
    assertEquals(r.map(_.reasonCode), Some(RejectReason.MalformedXml))
    given Validator[RejectRecord] = Validator.rejectRecord(h.rejects)
    r.foreach(x => Validation.validate(x).fold(e => fail(s"invalid reject: $e"), _ => ()))
    // The excerpt is well-formed text: the dangling byte never becomes an unpaired surrogate.
    assert(r.flatMap(_.excerpt).forall(t => !t.exists(Character.isSurrogate)), r.flatMap(_.excerpt))
    val offset = new String(run._3("cut.xml"), StandardCharsets.ISO_8859_1)
      .indexOf("""<article mdate="2026-01-01" key="journals/adv/Cut1"""")
    assertEquals(r.flatMap(_.byteOffset), Some(offset.toLong))
  }

  test("1. J01: a comment left open at the end of a file hides the record inside it") {
    assertEquals(
      worksByKey.get("journals/adv/BeforeComment").map(_.title),
      Some("Clean before the open comment")
    )
    assert(!worksByKey.contains("journals/adv/InComment"))
    assert(!rejectsByKey.contains("journals/adv/InComment"))
  }

  test("1. J01: counters balance: every input record is exactly one accepted work or one reject") {
    val (_, j, _) = run
    val ws        = worksByKey
    val rs        = run._1.rejects(JobSpecs.DblpExtract)
    assertEquals(j.pipeline(Counters.Accepted), ws.size.toLong)
    assertEquals(j.pipeline(Counters.Rejected), rs.size.toLong)
    assertEquals(
      j.pipeline(Counters.Input),
      j.pipeline(Counters.Accepted) + j.pipeline(Counters.Rejected)
    )
    assert(
      rs.forall(_.reasonCode == RejectReason.MalformedXml),
      rs.map(r => (r.sourceRecordId, r.reasonCode))
    )
  }
