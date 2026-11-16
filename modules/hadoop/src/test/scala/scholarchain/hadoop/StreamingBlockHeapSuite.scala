package scholarchain.hadoop

import java.io.{BufferedWriter, File}
import java.lang.management.ManagementFactory
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path as JPath}
import java.util.concurrent.TimeUnit
import scala.concurrent.duration.*
import scala.jdk.CollectionConverters.*
import scholarchain.core.*
import scholarchain.hadoop.TestSupport.*
import scholarchain.hadoop.blocking.Blocking
import scholarchain.hadoop.normalize.{AuthorInput, RecordBuilders}

/**
 * The fixed-heap probe: runs J04 (blocking) through LocalJobRunner in its own JVM, started by
 * [[StreamingBlockHeapSuite]] with a small `-Xmx`, over a works file the suite wrote.
 *
 * Arguments: `<works dir> <output root> <scratch dir> <max-block-size>`. Prints one line
 * `HEAP-PROBE-OK <OVERSIZE_BLOCKS> <ACCEPTED_RECORDS> <max before split> <max after split>` and
 * exits 0 when the job succeeded; any failure (including `OutOfMemoryError`, through
 * `-XX:+ExitOnOutOfMemoryError`) exits non-zero.
 */
object BlockHeapProbe:
  def main(args: Array[String]): Unit =
    val (worksDir, outRoot, scratch, maxBlock) = args.toList match
      case w :: o :: s :: m :: Nil => (JPath.of(w), JPath.of(o), JPath.of(s), m.toInt)
      case _                       =>
        System.err.println("usage: BlockHeapProbe <works> <out> <scratch> <max-block-size>")
        sys.exit(2)
    val h    = hadoopConfig(s"hadoop.blocking.max-block-size = $maxBlock")
    val run  = givenRun(LocalRepo.hpath(outRoot), None, h)
    val conf = LocalRepo.localConf(scratch)
    // Hadoop's own buffers are sized for the small heap; the record data is not.
    conf.setInt("mapreduce.task.io.sort.mb", 4)
    conf.setFloat("mapreduce.reduce.shuffle.input.buffer.percent", 0.2f)
    val j = PipelineSteps(conf, run, None).blocking(Seq(LocalRepo.hpath(worksDir)))
    def stat(name: String): Long =
      j.stats.filter(_.stat == name).map(_.value).maxOption.getOrElse(-1L)
    println(
      s"HEAP-PROBE-OK ${j.pipeline(Counters.OversizeBlocks)} ${j.pipeline(Counters.Accepted)} " +
        s"${stat(StatRecord.MaxBlockBeforeSplit)} ${stat(StatRecord.MaxBlockAfterSplit)}"
    )
    System.out.flush()
    sys.exit(0)

/**
 * Reducer memory bound (rulings-10 item 3): one synthetic common-name block whose member records
 * alone are larger than the whole heap of the JVM that blocks it.
 *
 * Every synthetic work has one author `W. Wang` and a one-token title with no year, venue, or
 * identifier, so it has no work key and exactly two researcher keys (`sfi` and `tok`): two blocks
 * of [[StreamingBlockHeapSuite.Members]] members each. The mention's `normalizedName` (never used
 * for keys when `rawName` parses) is padded, so the encoded members of one block exceed the probe's
 * `-Xmx` ([[StreamingBlockHeapSuite.Heap]]). A reducer that materializes the values of one key (as
 * the pre-repair `Values.sorted` did) cannot hold them; the streaming reducer holds one sub-block.
 */
class StreamingBlockHeapSuite extends munit.FunSuite:
  import StreamingBlockHeapSuite.*

  override val munitTimeout: Duration = 12.minutes

  private val b = RecordBuilders(settings())

  private def work(i: Int): WorkRecord =
    b.work(
      SourceType.Dblp,
      s"journals/heap/W$i",
      s"Q$i",
      None,
      None,
      None,
      None,
      Vector(AuthorInput("W. Wang", "w wang " + ("p" * Padding), Vector.empty, Vector.empty)),
      None
    ).fold(f => fail(f.toString), identity)

  test(
    "J04 streams a common-name block whose encoded members exceed the task heap (-Xmx64m)"
  ) {
    val sample = work(0)
    val e      = Blocking.emissions(sample)
    assertEquals(e.pairs.size, 2, "fixture: each work must give exactly two mention keys")
    assert(e.pairs.forall(_._1 == MatchEntityType.AuthorMention), e.pairs)
    val memberBytes = Codec.encode(e.pairs.head._3).getBytes(StandardCharsets.UTF_8).length.toLong
    val blockBytes  = memberBytes * Members
    assert(
      blockBytes > HeapBytes,
      s"fixture: one block holds $blockBytes bytes of encoded members, not more than the heap"
    )

    val in                = tempDir("heap-works")
    val w: BufferedWriter =
      Files.newBufferedWriter(in.resolve("part-r-00000"), StandardCharsets.UTF_8)
    try
      (0 until Members).foreach { i =>
        w.write(Codec.encode(work(i)))
        w.write('\n')
      }
    finally w.close()

    val out     = tempDir("heap-out")
    val scratch = tempDir("heap-scratch")
    val log     = tempDir("heap-log").resolve("probe.log")
    val java    = JPath.of(sys.props("java.home"), "bin", "java").toString
    val opens   =
      ManagementFactory.getRuntimeMXBean.getInputArguments.asScala.filter(_.startsWith("--add-"))
    val cmd = Vector(java) ++ opens ++ Vector(
      s"-Xmx$Heap",
      "-XX:+ExitOnOutOfMemoryError",
      "-cp",
      sys.props("java.class.path"),
      "scholarchain.hadoop.BlockHeapProbe",
      in.toString,
      out.toString,
      scratch.toString,
      MaxBlockSize.toString
    )
    val pb = new ProcessBuilder(cmd.asJava)
    pb.directory(new File(sys.props("user.dir")))
    pb.redirectErrorStream(true)
    pb.redirectOutput(log.toFile)
    val p        = pb.start()
    val finished = p.waitFor(10, TimeUnit.MINUTES)
    if !finished then p.destroyForcibly()
    val text = Files.readString(log, StandardCharsets.UTF_8)
    assert(finished, "probe did not finish in 10 minutes")
    assertEquals(p.exitValue, 0, s"probe failed under -Xmx$Heap:\n${text.takeRight(6000)}")
    val line = text.linesIterator.find(_.startsWith("HEAP-PROBE-OK ")).getOrElse(fail(text))
    val nums = line.stripPrefix("HEAP-PROBE-OK ").split(' ').map(_.toLong).toVector
    val k    = (Members + MaxBlockSize - 1) / MaxBlockSize
    // Two oversize blocks, each split into k sub-blocks of at most MaxBlockSize members.
    assertEquals(nums(0), 2L, line)
    assertEquals(nums(1), 2L * k, line)
    assertEquals(nums(2), Members.toLong, line)
    assert(nums(3) <= MaxBlockSize.toLong && nums(3) >= MaxBlockSize.toLong - 1, line)
  }

object StreamingBlockHeapSuite:
  val Members: Int      = 60000
  val Padding: Int      = 1200
  val MaxBlockSize: Int = 50
  val Heap: String      = "64m"
  val HeapBytes: Long   = 64L * 1024 * 1024
