package scholarchain.tests.adversarial

import java.nio.file.Path as JPath
import java.text.Normalizer
import scala.concurrent.duration.*
import scholarchain.core.*
import scholarchain.hadoop.*
import scholarchain.tests.adversarial.Adv.*

/**
 * Work order 10, case 7: the whole J01 to J07 pipeline over one adversarial input (malformed XML,
 * duplicates and conflicts, Unicode, missing fields, a common name, and a large team) run twice
 * gives the same logical output and counters.
 */
class DeterminismAdversarialSuite extends munit.FunSuite:
  override val munitTimeout: Duration = 30.minutes

  private val SplitMax = "mapreduce.input.fileinputformat.split.maxsize"

  private lazy val input: (JPath, PipelineInputs) =
    val dir   = tempDir("determinism-in")
    val nfd   = Normalizer.normalize("José Müller", Normalizer.Form.NFD)
    val team  = (1 to 40).map(i => s"Member$i Teamwork")
    val dblpA = dblpDoc(
      Seq(
        article("journals/adv/D1", "Determinism one", authors = Seq("Wei Wang", "José Müller")),
        """<article mdate="2026-01-01" key="journals/adv/Broken"><author>A B</author><title>Unclosed""",
        article("journals/adv/D2", "Determinism two", authors = Seq("Wang, Wei", nfd)),
        article("journals/adv/D3", "Determinism three", authors = team),
        article("journals/adv/Conf", "Alpha version"),
        article("journals/adv/NoTitleD", "   "),
        article("journals/adv/D1", "Determinism one", authors = Seq("Wei Wang", "José Müller"))
      ).mkString("\n")
    )
    val dblpB = dblpDoc(
      Seq(
        article("journals/adv/Conf", "Beta version"),
        article("journals/adv/D4", "Gr&ouml;&szlig;e undeclared"),
        article("journals/adv/D5", "Fourth &amp; fifth", authors = Seq("ＷＥＩ ＷＡＮＧ", "Ada Lovelace"))
      ).mkString("\n")
    )
    val cr = (doi: String, t: String, as: Seq[(String, String)]) =>
      val authors = as.map((g, f) => s"""{"given":"$g","family":"$f"}""").mkString(",")
      s"""{"DOI":"$doi","title":["$t"],"author":[$authors],"issued":{"date-parts":[[2022]]}}"""
    val crossref = Seq(
      cr("10.5555/adv.det1", "Determinism one", Seq("Wei" -> "Wang", "Jose" -> "Muller")),
      cr("10.5555/adv.det2", "Crossref conflict A", Seq("Ann" -> "One")),
      cr("10.5555/adv.det2", "Crossref conflict B", Seq("Ann" -> "One")),
      cr("10.5555/adv.det3", "Same copy", Seq("Bob" -> "Two", "Wei" -> "Wang")),
      cr("10.5555/adv.det3", "Same copy", Seq("Bob" -> "Two", "Wei" -> "Wang")),
      """{"title":["no doi"]}""",
      "{broken json"
    )
    val a   = write(dir, "dblp-a.xml", dblpA)
    val b   = write(dir, "dblp-b.xml", dblpB)
    val c   = write(dir, "crossref.jsonl", crossref.mkString("", "\n", "\n"))
    val dtd = writeDtd(dir)
    (
      dir,
      PipelineInputs(
        Vector(hpath(a), hpath(b)),
        hpath(dtd),
        Vector.empty,
        Vector.empty,
        Vector(hpath(c)),
        Vector.empty
      )
    )

  private final case class Outcome(report: PipelineReport, records: Map[String, Vector[String]])

  private def runOnce(inputs: PipelineInputs, extra: Map[String, String] = Map.empty): Outcome =
    val (dir, _) = input
    val h        = hadoopConfig(
      "hadoop.blocking.max-block-size = 2\nhadoop.teams.oversize-team-threshold = 10"
    )
    val run    = pipelineRun(h, Some(dir))
    val conf   = localConf(extra)
    val report = HadoopPipeline.run(conf, run, inputs)
    Outcome(report, everything(run, conf))

  private lazy val first  = runOnce(input._2)
  private lazy val second = runOnce(input._2)

  private def counters(r: PipelineReport): Vector[(String, Vector[CounterValue])] =
    r.jobs.map(j => j.spec.name -> scholarchainCounters(j))

  test(
    "the adversarial input exercises rejects, duplicates, conflicts, oversize blocks, and oversize teams"
  ) {
    val all = first.report.jobs.map(j => j.spec.name -> j).toMap
    assert(
      all("j01-dblp-extract").pipeline(Counters.Rejected) >= 3,
      all("j01-dblp-extract").counters
    )
    assert(all("j01-dblp-extract").pipeline(Counters.Duplicate) >= 1)
    assert(all("j01-dblp-extract").pipeline(Counters.Conflict) >= 1)
    assert(all("j02-source-normalize").pipeline(Counters.Rejected) >= 3)
    assert(all("j04-blocking").pipeline(Counters.OversizeBlocks) >= 1)
    assert(all("j06-team-expansion").pipeline(Counters.OversizeTeams) >= 1)
    assert(all("j06-team-expansion").pipeline(Counters.EmittedPairs) >= pairs(40))
  }

  test(
    "two runs over the same adversarial input give identical records in every output directory and identical counters"
  ) {
    val (r1, r2) = (first.report, second.report)
    val (a, b)   = (first.records, second.records)
    assertEquals(a.keySet, b.keySet)
    assert(a.keySet.exists(_.startsWith("j07-export/")), a.keySet)
    assert(a.keySet.exists(_.contains("rejects/reject-v1")), a.keySet)
    a.keys.toSeq.sorted.foreach(k => assertEquals(b(k), a(k), k))
    assertEquals(counters(r2), counters(r1))
    assertEquals(
      r2.jobs.flatMap(_.stats).sortBy(s => (s.stat, s.ref)),
      r1.jobs.flatMap(_.stats).sortBy(s => (s.stat, s.ref))
    )
  }

  test("reversed file order and small DBLP splits give the same logical output and counters") {
    val (_, in) = input
    val r1      = first.report
    val third   = runOnce(
      in.copy(dblpXml = in.dblpXml.reverse, crossrefWorks = in.crossrefWorks.reverse),
      Map(SplitMax -> "301")
    )
    val r3 = third.report
    assert(
      r3.jobs.head.mapTasks > r1.jobs.head.mapTasks,
      (r3.jobs.head.mapTasks, r1.jobs.head.mapTasks)
    )
    val (a, c) = (first.records, third.records)
    assertEquals(c.keySet, a.keySet)
    a.keys.toSeq.sorted.foreach(k => assertEquals(c(k), a(k), k))
    assertEquals(counters(r3), counters(r1))
  }
