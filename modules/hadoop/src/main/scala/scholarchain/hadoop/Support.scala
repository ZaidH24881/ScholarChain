package scholarchain.hadoop

import java.io.{BufferedReader, InputStreamReader}
import java.nio.charset.StandardCharsets
import java.util.zip.CRC32
import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.{FileSystem, Path}
import org.apache.hadoop.io.{NullWritable, Text}
import org.apache.hadoop.io.compress.CompressionCodecFactory
import org.apache.hadoop.mapreduce.{Partitioner, TaskInputOutputContext}
import org.apache.hadoop.mapreduce.lib.output.MultipleOutputs
import upickle.default.{Reader, Writer}
import scholarchain.core.Json

/**
 * JSON helpers for records that the pipeline itself wrote: a decode failure is a bug, so it throws.
 */
object Codec:
  def encode[A: Writer](a: A): String = Json.encode(a)

  def decode[A: Reader](json: String, what: String): A =
    Json
      .decode[A](json)
      .fold(
        msg =>
          throw new IllegalStateException(s"cannot decode $what written by an earlier job: $msg"),
        identity
      )

/**
 * Explicit, deterministic partition strategy for every job: CRC-32 of the UTF-8 map-output key
 * modulo the reducer count. It depends only on the key bytes, never on JVM hash seeds or host.
 */
class StablePartitioner extends Partitioner[Text, Text]:
  def getPartition(key: Text, value: Text, numPartitions: Int): Int =
    StablePartitioner.partition(key, numPartitions)

object StablePartitioner:
  def partition(key: Text, numPartitions: Int): Int =
    val crc = new CRC32()
    crc.update(key.getBytes, 0, key.getLength)
    (crc.getValue % numPartitions.toLong).toInt

/**
 * Named-output writer of one task. Every record file is a JSON Lines file written through the
 * single named output [[RecordOutput.Named]] under
 * `<job output>/<relative directory>/part-[mr]-NNNNN`.
 */
final class RecordOutput(ctx: TaskInputOutputContext[?, ?, ?, ?]):
  private val mos = new MultipleOutputs[NullWritable, Text](
    ctx.asInstanceOf[TaskInputOutputContext[?, ?, NullWritable, Text]]
  )
  private val text = new Text()

  def write(directory: String, line: String): Unit =
    text.set(line)
    mos.write(RecordOutput.Named, NullWritable.get, text, s"$directory/part")
    ctx.getCounter(RecordOutput.CounterGroup, directory).increment(1L)

  def close(): Unit = mos.close()

object RecordOutput:
  val Named: String = "records"

  /** Counter group with one counter per output directory: the number of records written there. */
  val CounterGroup: String = "scholarchain.outputs"

/** Output directory names, shared by the jobs that write and the jobs that read them. */
object Dirs:
  val Works: String            = "works"
  val Mentions: String         = "author-mentions"
  val LinkObservations: String = "identifier-observations"
  val VenueObs: String         = "venue-observations"
  val InstitutionObs: String   = "institution-observations"
  val TopicObs: String         = "topic-observations"
  val WorkTopicLinks: String   = "work-topic-links"
  val Rejects: String          = "rejects/reject-v1"
  val IdentifierLinks: String  = "identifier-links"
  val JoinKeys: String         = "identifier-join-keys"
  val Conflicts: String        = "identifier-conflicts"
  val CandidateBlocks: String  = "candidate-blocks"
  val MatchCandidates: String  = "match-candidates"
  val MentionTeams: String     = "mention-teams"
  val AuthorPapers: String     = "author-papers"
  val MentionPairs: String     = "mention-pair-candidates"
  val OversizeTeams: String    = "oversize-teams"
  val Stats: String            = "stats"

/** Reads the JSON Lines record files of one output directory, decompressing by file extension. */
object OutputFiles:
  def list(fs: FileSystem, dir: Path): Vector[Path] =
    if !fs.exists(dir) then Vector.empty
    else
      fs.listStatus(dir)
        .toVector
        .filter(s =>
          s.isFile && !s.getPath.getName.startsWith("_") && !s.getPath.getName.startsWith(".")
        )
        .map(_.getPath)
        .sortBy(_.getName)

  def readLines(conf: Configuration, dir: Path): Vector[String] =
    val fs      = dir.getFileSystem(conf)
    val factory = new CompressionCodecFactory(conf)
    list(fs, dir).flatMap { p =>
      val raw   = fs.open(p)
      val codec = Option(factory.getCodec(p))
      val in    = codec.fold[java.io.InputStream](raw)(_.createInputStream(raw))
      val r     = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))
      try Iterator.continually(r.readLine()).takeWhile(_ != null).toVector
      finally r.close()
    }

  /** Every directory below `root` (inclusive) that holds at least one record file. */
  def recordDirs(fs: FileSystem, root: Path): Vector[Path] =
    if !fs.exists(root) then Vector.empty
    else
      val here     = if list(fs, root).nonEmpty then Vector(root) else Vector.empty
      val children =
        fs.listStatus(root).toVector.filter(_.isDirectory).map(_.getPath).sortBy(_.toString)
      here ++ children.flatMap(recordDirs(fs, _))
