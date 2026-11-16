package scholarchain.hadoop

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path as JPath}
import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import scala.concurrent.duration.*
import scholarchain.core.*
import scholarchain.core.config.HadoopConfig
import scholarchain.hadoop.TestSupport.*
import scholarchain.hadoop.blocking.Blocking
import scholarchain.hadoop.jobs.JobSpecs
import scholarchain.hadoop.normalize.{AuthorInput, RecordBuilders}

/**
 * Exclusive outcome accounting: in every job J01 to J07 each input record gets exactly one of
 * ACCEPTED, DUPLICATE, CONFLICT, REJECTED, OUT_OF_SCOPE, and the five sum to `INPUT_RECORDS`. Each
 * job runs through LocalJobRunner over inputs that exercise every outcome it can give.
 */
class OutcomeAccountingSuite extends munit.FunSuite:
  override val munitTimeout: Duration = 15.minutes

  import Counters.Outcome.*

  private final case class Run(run: PipelineRun, steps: PipelineSteps, conf: Configuration):
    def lines(spec: jobs.JobSpec, dir: String): Vector[String] =
      OutputFiles.readLines(conf, run.dir(spec, dir))

  private def newRun(
      h: HadoopConfig = hadoopConfig(),
      inputRoot: Option[JPath] = None,
      dtd: Option[Path] = None
  ): Run =
    val run  = givenRun(LocalRepo.hpath(tempDir("outcomes-out")), inputRoot.map(_.toString), h)
    val conf = LocalRepo.localConf(tempDir("outcomes-scratch"))
    Run(run, PipelineSteps(conf, run, dtd), conf)

  private def write(dir: JPath, name: String, lines: Seq[String]): JPath =
    val f = dir.resolve(name)
    Files.writeString(f, lines.mkString("", "\n", "\n"), StandardCharsets.UTF_8)
    f

  /** The outcome counters are exactly `expected` (others zero) and sum to `INPUT_RECORDS`. */
  private def assertOutcomes(j: JobReport, expected: Map[String, Long]): Unit =
    val clue =
      s"${j.spec.name}: " + Counters.Outcome.All.map(n => s"$n=${j.outcome(n)}").mkString(" ")
    Counters.Outcome.All.foreach(n => assertEquals(j.outcome(n), expected.getOrElse(n, 0L), clue))
    assertEquals(j.outcomeTotal, j.pipeline(Counters.Input), clue)

  private val dtd = LocalRepo.hpath(sample("dblp/dblp-2023-06-28.dtd"))

  private def article(key: String, title: String, tpe: String = "article") =
    s"""<$tpe mdate="2026-01-01" key="$key"><author>Ada Lovelace</author><title>$title</title><year>2020</year><journal>J. T.</journal></$tpe>"""

  private def dblpDoc(records: Seq[String]): String =
    ("""<?xml version="1.0" encoding="UTF-8"?>""" +: "<dblp>" +: records :+ "</dblp>")
      .mkString("\n")

  test("J01: accepted, duplicate, conflict, rejected, and out-of-scope records sum to the input") {
    val dir  = tempDir("outcomes-j01")
    val file = dir.resolve("dblp.xml")
    Files.writeString(
      file,
      dblpDoc(
        Seq(
          article("journals/t/K1", "Kept one"),
          article("journals/t/K1", "Kept one"),
          article("journals/t/K2", "Alpha"),
          article("journals/t/K2", "Beta"),
          article("journals/t/K2", "Beta"),
          """<article mdate="2026-01-01" key="journals/t/Bad1"><author>A B</author><title>Bad <i>nesting</title><year>2020</year></article>""",
          article("reference/t/Ic1", "A chapter", tpe = "incollection"),
          """<www mdate="2026-01-01" key="homepages/t/P1"><author>Person One</author><title>Home Page</title></www>"""
        )
      ),
      StandardCharsets.UTF_8
    )
    val r = newRun(inputRoot = Some(dir), dtd = Some(dtd))
    val j = r.steps.dblpExtract(Seq(LocalRepo.hpath(file)))
    assertEquals(j.pipeline(Counters.Input), 8L)
    assertOutcomes(
      j,
      Map(Accepted -> 2L, Duplicate -> 2L, Conflict -> 1L, Rejected -> 1L, OutOfScope -> 2L)
    )
    // The pipeline counters keep their meaning: the conflicting copy is also rejected, once.
    assertEquals(j.pipeline(Counters.Accepted), 2L)
    assertEquals(j.pipeline(Counters.Duplicate), 2L)
    assertEquals(j.pipeline(Counters.Conflict), 1L)
    assertEquals(j.pipeline(Counters.Rejected), 2L)
    val rejects =
      r.lines(JobSpecs.DblpExtract, Dirs.Rejects).map(Codec.decode[RejectRecord](_, "reject"))
    assertEquals(
      rejects.map(x => (x.sourceRecordId, x.reasonCode)).sorted,
      Vector(
        (Some("journals/t/Bad1"), RejectReason.MalformedXml),
        (Some("journals/t/K2"), RejectReason.ConflictingDuplicate)
      )
    )
    val works = r.lines(JobSpecs.DblpExtract, Dirs.Works).map(Codec.decode[WorkRecord](_, "work"))
    assertEquals(
      works.map(w => (w.sourceRecordId, w.title)).sorted,
      Vector(("journals/t/K1", "Kept one"), ("journals/t/K2", "Alpha"))
    )
  }

  test("J01: a selected www person record is out of scope") {
    val dir  = tempDir("outcomes-j01-www")
    val file = dir.resolve("dblp.xml")
    Files.writeString(
      file,
      dblpDoc(
        Seq(
          article("journals/t/W1", "A work"),
          """<www mdate="2026-01-01" key="homepages/t/P1"><author>Person One</author><title>Home Page</title></www>"""
        )
      ),
      StandardCharsets.UTF_8
    )
    val h = hadoopConfig("""hadoop.dblp.record-types = ["article", "www"]""")
    val r = newRun(h = h, inputRoot = Some(dir), dtd = Some(dtd))
    val j = r.steps.dblpExtract(Seq(LocalRepo.hpath(file)))
    assertEquals(j.detail("DBLP_PERSON_RECORD_SKIPPED"), 1L)
    assertOutcomes(j, Map(Accepted -> 1L, OutOfScope -> 1L))
  }

  test("J02: Crossref {A, B, B} plus a malformed line: every input record gets one outcome") {
    val dir = tempDir("outcomes-j02")
    val rec = (t: String) =>
      s"""{"DOI":"10.5555/t.d1","title":["$t"],"author":[{"given":"Ada","family":"Lovelace"}],"issued":{"date-parts":[[2021]]}}"""
    val f1 = write(dir, "c1.jsonl", Seq(rec("Alpha title"), rec("Beta title"), "{broken json"))
    val f2 = write(dir, "c2.jsonl", Seq(rec("Beta title")))
    val r  = newRun(inputRoot = Some(dir))
    val j  = r.steps.sourceNormalize(
      PipelineInputs(
        Vector.empty,
        LocalRepo.hpath(f1),
        Vector.empty,
        Vector.empty,
        Vector(LocalRepo.hpath(f1), LocalRepo.hpath(f2)),
        Vector.empty
      )
    )
    assertEquals(j.pipeline(Counters.Input), 4L)
    assertOutcomes(j, Map(Accepted -> 1L, Duplicate -> 1L, Conflict -> 1L, Rejected -> 1L))
    // One reject for the losing payload B (not one per copy of it), one for the malformed line.
    assertEquals(j.pipeline(Counters.Rejected), 2L)
    assertEquals(j.pipeline(Counters.Duplicate), 1L)
    assertEquals(j.pipeline(Counters.Conflict), 1L)
    val rejects =
      r.lines(JobSpecs.SourceNormalize, Dirs.Rejects).map(Codec.decode[RejectRecord](_, "reject"))
    assertEquals(
      rejects.map(_.reasonCode).sorted,
      Vector(RejectReason.ConflictingDuplicate, RejectReason.MalformedJson)
    )
    // The rejected copy of B is the ordinally first one: file c1.
    assert(
      rejects.exists(x =>
        x.reasonCode == RejectReason.ConflictingDuplicate && x.inputPath == "c1.jsonl"
      ),
      rejects
    )
  }

  private val b = RecordBuilders(settings())

  private def link(raw: String): IdentifierLink =
    b.link(
      SourceType.Dblp,
      "conf/t/Y20",
      LinkSubjectType.Work,
      "dblp:conf/t/Y20",
      IdentifierKind.Doi,
      raw,
      raw,
      IdentifierDerivation.SourceField
    ).fold(fail(_), identity)

  test("J03: each identifier observation is accepted or collapsed as a duplicate") {
    val dir           = tempDir("outcomes-j03")
    val (u, l, other) =
      (link("https://doi.org/10.1234/X"), link("https://dx.doi.org/10.1234/x"), link("10.1234/y"))
    write(dir, "part-m-00000", Seq(u, l, u, other).map(Codec.encode(_)))
    val r = newRun()
    val j = r.steps.identifierExtract(Seq(LocalRepo.hpath(dir)))
    assertEquals(j.pipeline(Counters.Input), 4L)
    assertOutcomes(j, Map(Accepted -> 2L, Duplicate -> 2L))
  }

  private def work(
      source: SourceType,
      id: String,
      title: String,
      authors: Seq[String],
      doi: Option[String]
  ): WorkRecord =
    b.work(
      source,
      id,
      title,
      Some(2021),
      None,
      doi,
      None,
      authors.toVector.map(n => AuthorInput(n, b.normalizedName(n), Vector.empty, Vector.empty)),
      None
    ).fold(f => fail(f.toString), identity)

  private val w1 = work(
    SourceType.Crossref,
    "10.5555/t.w1",
    "Graph mining at scale",
    Seq("Ada Lovelace", "Alan Turing"),
    Some("10.5555/t.w1")
  )
  private val w2 = work(
    SourceType.Crossref,
    "10.5555/t.w2",
    "Graph mining at scale revisited",
    Seq("Ada Lovelace", "Grace Hopper"),
    Some("10.5555/t.w2")
  )

  /** Same source record as `w1`, with a different team. */
  private val w1Conflict = work(
    SourceType.Crossref,
    "10.5555/t.w1",
    "Graph mining at scale",
    Seq("Ada Lovelace", "Alan Turing", "Grace Hopper"),
    Some("10.5555/t.w1")
  )

  /** No significant title token, no identifier, no authors: no blocking key at all. */
  private val keyless = work(SourceType.Dblp, "journals/t/Keyless1", "A", Seq.empty, None)

  test("J04: a work with no blocking key is out of scope; every other work is accepted") {
    assert(Blocking.emissions(keyless).pairs.isEmpty, "fixture: the keyless work has a key")
    val dir = tempDir("outcomes-j04")
    write(dir, "part-r-00000", Seq(w1, w2, keyless).map(Codec.encode(_)))
    val r = newRun()
    val j = r.steps.blocking(Seq(LocalRepo.hpath(dir)))
    assertEquals(j.pipeline(Counters.Input), 3L)
    assert(j.pipeline(Counters.MissingKey) >= 1L)
    assertOutcomes(j, Map(Accepted -> 2L, OutOfScope -> 1L))
  }

  test(
    "J05: a block whose pairs all join one entity ID is out of scope; other blocks are accepted"
  ) {
    val dir = tempDir("outcomes-j05-works")
    write(dir, "part-r-00000", Seq(w1, w2).map(Codec.encode(_)))
    val r = newRun()
    r.steps.blocking(Seq(LocalRepo.hpath(dir)))
    val blocks = r
      .lines(JobSpecs.Blocking, Dirs.CandidateBlocks)
      .map(Codec.decode[CandidateBlock](_, "block"))
    assert(blocks.nonEmpty, "fixture: J04 gave no candidate block")
    val same =
      blocks.head.copy(members = Vector(blocks.head.members.head, blocks.head.members.head))
    val extra = tempDir("outcomes-j05-extra")
    write(extra, "part-r-00000", Seq(Codec.encode(same)))
    val j = r.steps.candidateFeatures(
      Seq(r.run.dir(JobSpecs.Blocking, Dirs.CandidateBlocks), LocalRepo.hpath(extra))
    )
    val real = blocks.count(x => x.members.map(_.entityId).distinct.size > 1).toLong
    assertEquals(j.pipeline(Counters.Input), blocks.size.toLong + 1L)
    assertOutcomes(j, Map(Accepted -> real, OutOfScope -> (blocks.size.toLong + 1L - real)))
  }

  test("J06: each work's team is accepted, a duplicate, or a conflict") {
    val dir = tempDir("outcomes-j06")
    write(dir, "part-r-00000", Seq(w1, w2, w1, w1Conflict).map(Codec.encode(_)))
    val r = newRun()
    val j = r.steps.teamExpansion(Seq(LocalRepo.hpath(dir)))
    assertEquals(j.pipeline(Counters.Input), 4L)
    assertOutcomes(j, Map(Accepted -> 2L, Duplicate -> 1L, Conflict -> 1L))
  }

  test("J07: each exported line is accepted, a duplicate, or a conflict (entities by name)") {
    val root   = tempDir("outcomes-j07")
    val works  = Files.createDirectories(root.resolve(Dirs.Works))
    val venues = Files.createDirectories(root.resolve(Dirs.VenueObs))
    write(works, "part-r-00000", Seq(w1, w1, w1Conflict, w2).map(Codec.encode(_)))
    val v = b
      .venue(SourceType.Dblp, "journals/t/V1", "dblp-venue:journals/t", "J. T.", Some("journal"))
      .getOrElse(fail("fixture: invalid venue"))
    val renamed = v.copy(name = "Journal of T")
    val retyped = v.copy(venueType = Some("conference"))
    write(venues, "part-r-00000", Seq(v, v, renamed, retyped).map(Codec.encode(_)))
    val r = newRun()
    val j = r.steps.exportRecords(Seq(LocalRepo.hpath(works), LocalRepo.hpath(venues)))
    assertEquals(j.pipeline(Counters.Input), 8L)
    // works: w1 kept, w1 copy duplicate, w1Conflict conflict, w2 kept.
    // venues: one kept, the exact copy and the same-name observation duplicates, the renamed one a conflict.
    assertOutcomes(j, Map(Accepted -> 3L, Duplicate -> 3L, Conflict -> 2L))
  }
