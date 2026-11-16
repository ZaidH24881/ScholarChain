package scholarchain.tests.adversarial

import org.apache.hadoop.mapreduce.lib.input.{FileInputFormat, TextInputFormat}
import scala.concurrent.duration.*
import scholarchain.core.*
import scholarchain.core.config.OversizeBlockPolicy
import scholarchain.entityresolution.ResearcherBlocking
import scholarchain.hadoop.*
import scholarchain.hadoop.jobs.*
import scholarchain.tests.adversarial.Adv.*

/**
 * Work order 10, case 5: a very common name whose block exceeds `hadoop.blocking.max-block-size`,
 * through the real J04 `BlockingMapper` and `BlockingReducer` under LocalJobRunner.
 */
class CommonNameBlockingAdversarialSuite extends munit.FunSuite:
  override val munitTimeout: Duration = 15.minutes

  private val N   = 25
  private val Max = 4
  private val h   = hadoopConfig(s"hadoop.blocking.max-block-size = $Max")

  /** Spellings that all fold to surname `wang`, given name `wei`. */
  private val Variants =
    Vector("Wei Wang", "Wang, Wei", "WEI WANG", "Wéi Wáng", "Ｗｅｉ Ｗａｎｇ", "Wei  Wang", "Wang , Wei")

  private lazy val ws: Vector[WorkRecord] =
    (1 to N).toVector.map(i =>
      crossrefWork(
        s"10.5555/adv.cn$i",
        s"Alpha$i Beta$i Gamma$i",
        Seq(Variants(i % Variants.size)),
        Some(2000 + i),
        settings(h)
      )
    )

  private def runBlocking(files: Seq[(String, Seq[WorkRecord])]): (Steps, JobReport) =
    val dir = tempDir("common-name")
    files.foreach((name, part) => writeWorks(dir, name, part))
    val s = steps(h)
    (s, s.steps.blocking(Seq(hpath(dir))))

  private lazy val forward  = runBlocking(Seq("works.jsonl" -> ws))
  private lazy val shuffled = runBlocking(
    Seq(
      "w1.jsonl" -> ws.reverse.take(9),
      "w2.jsonl" -> ws.reverse.slice(9, 17).reverse,
      "w3.jsonl" -> ws.reverse.drop(17)
    )
  )

  private val Parents = Vector(
    s"${ResearcherBlocking.KeySetVersion}:sfi:wang|w",
    s"${ResearcherBlocking.KeySetVersion}:tok:wang|wei"
  )

  test("every sub-block of an oversize common-name block holds at most max-block-size members") {
    val (s, j) = forward
    val blocks = s.records[CandidateBlock](JobSpecs.Blocking, Dirs.CandidateBlocks)
    assert(blocks.nonEmpty)
    blocks.foreach(b =>
      assert(b.members.size >= 2 && b.members.size <= Max, (b.blockKey, b.members.size))
    )
    val mentionIds = ws.map(_.authors.head.mentionId).sorted
    Parents.foreach { parent =>
      val subs = blocks.filter(_.parentKey == parent).sortBy(_.index)
      assertEquals(subs.size, 7, parent)
      assert(subs.forall(b => b.count == 7 && b.parentMemberCount == N), parent)
      assertEquals(subs.map(_.members.size), Vector(4, 4, 4, 4, 3, 3, 3), parent)
      assertEquals(subs.map(_.blockKey), (1 to 7).map(i => s"$parent#$i/7").toVector, parent)
      // Contiguous runs of the ordinally sorted member IDs: membership depends only on the member set.
      val expected = Vector(0, 4, 8, 12, 16, 19, 22, 25)
        .sliding(2)
        .map(p => mentionIds.slice(p(0), p(1)))
        .toVector
      assertEquals(subs.map(_.members.map(_.memberId)), expected, parent)
      assertEquals(subs.flatMap(_.members.map(_.memberId)).sorted, mentionIds, parent)
    }
  }

  test("OVERSIZE_BLOCKS and the uncompared pairs across sub-blocks are counted exactly") {
    val (s, j) = forward
    assertEquals(j.pipeline(Counters.OversizeBlocks), 2L)
    val compared = 4 * pairs(4) + 3 * pairs(3)
    assertEquals(compared, 33L)
    assertEquals(j.detail("UNCOMPARED_PAIRS_ACROSS_SUB_BLOCKS"), 2 * (pairs(N) - compared))
    assertEquals(j.detail("COMPARED_PAIRS"), 2 * compared)
    assertEquals(j.detail("SUB_BLOCKS_FROM_SPLITS"), 14L)
    assertEquals(j.pipeline(Counters.Accepted), 14L)
    assertEquals(j.pipeline(Counters.Input), N.toLong)
    val stats = s.records[StatRecord](JobSpecs.Blocking, Dirs.Stats)
    assertEquals(stats.filter(_.stat == StatRecord.MaxBlockBeforeSplit).map(_.value).max, N.toLong)
    assertEquals(stats.filter(_.stat == StatRecord.MaxBlockAfterSplit).map(_.value).max, Max.toLong)
  }

  test("sub-block membership and counters do not depend on input order or file layout") {
    val (a, ja) = forward
    val (b, jb) = shuffled
    assertEquals(
      b.lines(JobSpecs.Blocking, Dirs.CandidateBlocks).sorted,
      a.lines(JobSpecs.Blocking, Dirs.CandidateBlocks).sorted
    )
    assertEquals(scholarchainCounters(jb), scholarchainCounters(ja))
  }

  test("TRUNCATE is refused: PipelineSteps fails fast and the real J04 job fails without output") {
    val t = hadoopConfig(
      s"hadoop.blocking.max-block-size = $Max\nhadoop.blocking.oversize-policy = TRUNCATE"
    )
    assertEquals(t.blocking.oversizePolicy, OversizeBlockPolicy.Truncate)
    val e = intercept[PipelineFailure](steps(t))
    assert(e.getMessage.contains("UNSUPPORTED_OVERSIZE_POLICY"), e.getMessage)
    // The job itself, wired as the pipeline wires it, with the TRUNCATE settings in its configuration.
    val in = tempDir("truncate-in")
    writeWorks(in, "works.jsonl", ws)
    val out = hpath(tempDir("truncate-out").resolve("j04"))
    val job = JobSupport.newJob(localConf(), JobSpecs.Blocking, settings(t), out)
    job.setInputFormatClass(classOf[TextInputFormat])
    job.setMapperClass(classOf[BlockingMapper])
    job.setReducerClass(classOf[BlockingReducer])
    FileInputFormat.addInputPath(job, hpath(in))
    assert(!job.waitForCompletion(false), "J04 completed under TRUNCATE")
    assertEquals(
      OutputFiles.readLines(localConf(), new org.apache.hadoop.fs.Path(out, Dirs.CandidateBlocks)),
      Vector.empty
    )
  }
