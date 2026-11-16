package scholarchain.hadoop.dblp

import java.io.InputStream
import org.apache.hadoop.fs.{FSDataInputStream, Path}
import org.apache.hadoop.io.{BytesWritable, LongWritable}
import org.apache.hadoop.io.compress.CompressionCodecFactory
import org.apache.hadoop.mapreduce.{InputSplit, JobContext, RecordReader, TaskAttemptContext}
import org.apache.hadoop.mapreduce.lib.input.{FileInputFormat, FileSplit}
import scholarchain.core.config.HadoopConfig

/**
 * Input format for DBLP XML dumps: key = byte offset of the record's start tag, value = the raw
 * bytes of one complete record (start tag through end tag). Uncompressed files are split; each
 * split reads exactly the records whose start tag begins inside it (see [[DblpRecordScanner]]).
 * Compressed files (for example the `.xml.gz` dump) are never split, so the comment look-back of
 * [[DblpSplitScanner]] applies only to uncompressed input. Every XML comment is ignored; its length
 * is bounded by the job setting [[DblpRecordScanner.CommentWindowKey]] (default
 * [[DblpRecordScanner.DefaultCommentWindow]] bytes) for compressed and uncompressed input alike.
 *
 * The scanner recognizes every DBLP DTD record element ([[HadoopConfig.KnownDblpRecordTypes]]), not
 * only the configured subset, so record boundaries never depend on configuration; the mapper
 * applies the configured `hadoop.dblp.record-types` filter and counts what it skips.
 */
class DblpInputFormat extends FileInputFormat[LongWritable, BytesWritable]:
  override protected def isSplitable(context: JobContext, file: Path): Boolean =
    new CompressionCodecFactory(context.getConfiguration).getCodec(file) == null

  override def createRecordReader(
      split: InputSplit,
      context: TaskAttemptContext
  ): RecordReader[LongWritable, BytesWritable] = new DblpRecordReader

class DblpRecordReader extends RecordReader[LongWritable, BytesWritable]:
  private var scanner: DblpRecordScanner = scala.compiletime.uninitialized
  private var stream: InputStream        = scala.compiletime.uninitialized
  private var start                      = 0L
  private var end                        = 0L
  private val key                        = new LongWritable()
  private val value                      = new BytesWritable()

  override def initialize(split: InputSplit, context: TaskAttemptContext): Unit =
    val fileSplit              = split.asInstanceOf[FileSplit]
    val conf                   = context.getConfiguration
    val path                   = fileSplit.getPath
    val fs                     = path.getFileSystem(conf)
    val raw: FSDataInputStream = fs.open(path)
    val codec                  = Option(new CompressionCodecFactory(conf).getCodec(path))
    val window                 = DblpRecordScanner.commentWindow(conf)
    val types                  = HadoopConfig.KnownDblpRecordTypes
    codec match
      case Some(c) =>
        // Compressed input (for example .xml.gz) is never split: one scanner from byte 0.
        start = 0L
        end = Long.MaxValue
        stream = new java.io.BufferedInputStream(c.createInputStream(raw), 1 << 16)
        scanner = new DblpRecordScanner(stream, start, end, types, window)
      case None =>
        start = fileSplit.getStart
        end = start + fileSplit.getLength
        val length                                     = fs.getFileStatus(path).getLen
        def readRange(from: Long, n: Int): Array[Byte] =
          val bytes = new Array[Byte](n)
          raw.readFully(from, bytes)
          bytes
        def streamAt(at: Long): InputStream =
          raw.seek(at)
          stream = new java.io.BufferedInputStream(raw, 1 << 16)
          stream
        scanner = DblpSplitScanner.open(start, end, length, types, window, readRange, streamAt)

  override def nextKeyValue(): Boolean =
    scanner.next() match
      case Some(r) =>
        key.set(r.offset)
        value.set(r.bytes, 0, r.bytes.length)
        true
      case None => false

  override def getCurrentKey: LongWritable    = key
  override def getCurrentValue: BytesWritable = value

  override def getProgress: Float =
    if end == Long.MaxValue || end <= start then 0.0f
    else math.min(1.0f, (scanner.position - start).toFloat / (end - start).toFloat)

  override def close(): Unit = if stream != null then stream.close()
