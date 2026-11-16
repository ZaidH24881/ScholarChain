package scholarchain.tests.adversarial

import java.nio.file.Files
import scala.concurrent.duration.*
import scholarchain.core.*
import scholarchain.hadoop.*
import scholarchain.hadoop.jobs.JobSpecs
import scholarchain.hadoop.normalize.{RecordBuilders, RecordGate}
import scholarchain.tests.adversarial.Adv.*

/**
 * Work order 10, case 3: missing key, title, authors, and year through the real J01 and J02 jobs,
 * and a blank `sourceRecordId` through the production reject path.
 */
class MissingFieldsAdversarialSuite extends munit.FunSuite:
  override val munitTimeout: Duration = 15.minutes

  private def reasons(rs: Vector[RejectRecord]): Map[String, Int] =
    rs.groupBy(_.reasonCode).view.mapValues(_.size).toMap

  test(
    "J01: missing or unusable key, title, year, and author give exactly one reject each; optional gaps are accepted"
  ) {
    val dir                               = tempDir("missing-j01")
    def rec(attrs: String, inner: String) =
      s"""<article mdate="2026-01-01"$attrs>$inner</article>"""
    val a    = "<author>Ada Lovelace</author>"
    val body = Seq(
      rec("", s"$a<title>No key at all</title><year>2020</year>"),
      rec(""" key="   """", s"$a<title>Blank key</title><year>2020</year>"),
      rec(""" key="nokey"""", s"$a<title>Malformed key</title><year>2020</year>"),
      rec(""" key="journals/adv/NoTitle"""", s"$a<year>2020</year>"),
      rec(""" key="journals/adv/EmptyTitle"""", s"$a<title>   </title><year>2020</year>"),
      rec(""" key="journals/adv/PunctTitle"""", s"$a<title>?! -- ...</title><year>2020</year>"),
      rec(""" key="journals/adv/BadYear"""", s"$a<title>Bad year</title><year>20x0</year>"),
      rec(""" key="journals/adv/NegYear"""", s"$a<title>Negative year</title><year>-5</year>"),
      rec(
        """ key="journals/adv/EmptyAuthor"""",
        "<author>  </author><title>Empty author</title><year>2020</year>"
      ),
      rec(""" key="journals/adv/NoAuthors"""", "<title>No authors</title><year>2020</year>"),
      rec(""" key="journals/adv/NoYear"""", s"$a<title>No year</title>"),
      rec(
        """ key="journals/adv/Clean"""",
        s"$a<author>Charles Babbage</author><title>Clean</title><year>2020</year>"
      )
    ).mkString("\n")
    val file  = write(dir, "missing.xml", dblpDoc(body))
    val bytes = Files.readAllBytes(file)
    val h     = hadoopConfig()
    val s     = steps(h, Some(writeDtd(dir)), inputRoot = Some(dir))
    val j     = s.steps.dblpExtract(Seq(hpath(file)))
    val ws    = works(s, JobSpecs.DblpExtract).map(w => w.sourceRecordId -> w).toMap
    assertEquals(
      ws.keySet,
      Set("journals/adv/NoAuthors", "journals/adv/NoYear", "journals/adv/Clean")
    )
    assertEquals(ws("journals/adv/NoAuthors").authors, Vector.empty)
    assertEquals(ws("journals/adv/NoYear").year, None)
    val rejects = s.rejects(JobSpecs.DblpExtract)
    assertEquals(
      reasons(rejects),
      Map(
        RejectReason.MissingKey        -> 2,
        RejectReason.MalformedKey      -> 1,
        RejectReason.MissingTitle      -> 3,
        RejectReason.MalformedYear     -> 2,
        RejectReason.InvalidAuthorName -> 1
      )
    )
    assertEquals(j.pipeline(Counters.Input), 12L)
    assertEquals(j.pipeline(Counters.Rejected), 9L)
    assertEquals(j.pipeline(Counters.MissingKey), 2L)
    assertEquals(j.pipeline(Counters.Accepted), 3L)
    assertEquals(j.pipeline(Counters.SchemaFailures), 0L)
    assertEquals(j.detail("WORK_WITHOUT_AUTHORS"), 1L)
    reasons(rejects).foreach { (reason, n) =>
      assertEquals(
        j.counter(Counters.RejectReasons, s"${Stage.DblpExtract}.$reason"),
        n.toLong,
        reason
      )
    }
    given Validator[RejectRecord] = Validator.rejectRecord(h.rejects)
    rejects.foreach(r => Validation.validate(r).fold(e => fail(e.toString), _ => ()))
    // Keyless rejects are located by recorded input path and byte offset of their start tag.
    val keyless = rejects.filter(_.reasonCode == RejectReason.MissingKey).sortBy(_.byteOffset)
    assertEquals(keyless.map(_.sourceRecordId), Vector(None, None))
    val text            = new String(bytes, java.nio.charset.StandardCharsets.UTF_8)
    val expectedOffsets = Vector(
      text.indexOf("""<article mdate="2026-01-01"><author>"""),
      text.indexOf("""<article mdate="2026-01-01" key="   ">""")
    ).map(_.toLong)
    assertEquals(keyless.map(_.byteOffset.get), expectedOffsets)
    assertEquals(
      keyless.map(_.provenance.sourceRecordId),
      expectedOffsets.map(o => s"missing.xml@$o")
    )
    // J06 on the accepted works: the authorless work is a team without pairs, nothing is dropped.
    val j6 = s.steps.teamExpansion(Seq(s.run.dir(JobSpecs.DblpExtract, Dirs.Works)))
    assertEquals(j6.pipeline(Counters.EmittedPairs), 1L)
    assertEquals(j6.detail("TEAMS"), 3L)
    assertEquals(j6.detail("TEAMS_WITHOUT_PAIRS"), 2L)
  }

  test(
    "J02 Crossref: missing, blank, or malformed DOI, missing title, nameless author, and non-object lines"
  ) {
    val dir   = tempDir("missing-j02")
    val auth  = """"author":[{"given":"Ada","family":"Lovelace"}]"""
    val year  = """"issued":{"date-parts":[[2021]]}"""
    val lines = Seq(
      s"""{"title":["No DOI"],$auth,$year}""",
      s"""{"DOI":"   ","title":["Blank DOI"],$auth,$year}""",
      s"""{"DOI":null,"title":["Null DOI"],$auth,$year}""",
      s"""{"DOI":"not-a-doi","title":["Bad DOI"],$auth,$year}""",
      s"""{"DOI":"10.5555/adv.m1",$auth,$year}""",
      s"""{"DOI":"10.5555/adv.m2","title":[],$auth,$year}""",
      s"""{"DOI":"10.5555/adv.m3","title":["Nameless author"],"author":[{"given":"Ada","family":"Lovelace"},{"affiliation":[]}],$year}""",
      s"""{"DOI":"10.5555/adv.m4","title":["No year"],$auth}""",
      s"""{"DOI":"10.5555/adv.m5","title":["No authors"],$year}""",
      "null",
      "[1,2,3]",
      "   "
    )
    val file = write(dir, "crossref.jsonl", lines.mkString("", "\n", "\n"))
    val s    = steps(inputRoot = Some(dir))
    val j    = s.steps.sourceNormalize(
      PipelineInputs(
        Vector.empty,
        hpath(file),
        Vector.empty,
        Vector.empty,
        Vector(hpath(file)),
        Vector.empty
      )
    )
    val ws = works(s, JobSpecs.SourceNormalize).map(w => w.sourceRecordId -> w).toMap
    assertEquals(ws.keySet, Set("10.5555/adv.m4", "10.5555/adv.m5"))
    assertEquals(ws("10.5555/adv.m4").year, None)
    assertEquals(ws("10.5555/adv.m5").authors, Vector.empty)
    assertEquals(
      reasons(s.rejects(JobSpecs.SourceNormalize)),
      Map(
        RejectReason.MissingKey        -> 3,
        RejectReason.MalformedKey      -> 1,
        RejectReason.MissingTitle      -> 2,
        RejectReason.InvalidAuthorName -> 1,
        RejectReason.UnsupportedRecord -> 2
      )
    )
    // The blank line is not a record.
    assertEquals(j.pipeline(Counters.Input), 11L)
    assertEquals(j.pipeline(Counters.Rejected), 9L)
    assertEquals(j.pipeline(Counters.MissingKey), 3L)
    assertEquals(j.pipeline(Counters.Accepted), 2L)
  }

  test(
    "a blank sourceRecordId yields two validation errors but exactly one reject and one REJECTED_RECORDS"
  ) {
    val st = settings()
    val b  = RecordBuilders(st)
    val w  = b
      .work(
        SourceType.Crossref,
        "10.5555/adv.blank",
        "A Title",
        Some(2020),
        None,
        Some("10.5555/adv.blank"),
        None,
        Vector.empty,
        None
      )
      .fold(f => fail(f.toString), identity)
    val blankId =
      w.copy(sourceRecordId = "  ", provenance = w.provenance.copy(sourceRecordId = "  "))
    val blank =
      blankId.copy(provenance =
        blankId.provenance.copy(contentHash = Some(WorkContentHash.compute(blankId)))
      )
    val errors = Validation.validate(blank).left.toOption.getOrElse(fail("blank ID validated"))
    assertEquals(errors.size, 2, errors.mkString("\n"))
    val failure = RecordGate.admit(blank, Some(blank.sourceRecordId)).left.toOption.get
    assertEquals(failure.reason, RejectReason.SchemaValidation)
    assertEquals(failure.sourceRecordId, None)
    val counters = new MapCounterSink
    val written  = Vector.newBuilder[RejectRecord]
    val sink     = new RejectSink(
      new RejectFactory(st, Stage.SourceNormalize),
      Stage.SourceNormalize,
      counters,
      written += _
    )
    sink.reject(
      SourceType.Crossref,
      RawInput.utf8("in/works.jsonl", Some(7L), """{"DOI":"  "}"""),
      failure
    )
    val out = written.result()
    assertEquals(out.size, 1)
    assertEquals(counters.pipelineValue(Counters.Rejected), 1L)
    assertEquals(counters.pipelineValue(Counters.SchemaFailures), 1L)
    assertEquals(counters.pipelineValue(Counters.MissingKey), 0L)
    assertEquals(
      counters
        .get(Counters.RejectReasons, s"${Stage.SourceNormalize}.${RejectReason.SchemaValidation}"),
      1L
    )
    assertEquals(out.head.sourceRecordId, None)
    assertEquals(out.head.provenance.sourceRecordId, "in/works.jsonl@7")
    assert(out.head.detail.exists(_.startsWith("2 validation error(s)")), out.head.detail)
    given Validator[RejectRecord] = Validator.rejectRecord(st.hadoop.rejects)
    Validation.validate(out.head).fold(e => fail(e.toString), _ => ())
  }
