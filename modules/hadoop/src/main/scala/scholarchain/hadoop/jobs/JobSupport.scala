package scholarchain.hadoop.jobs

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.{BytesWritable, LongWritable, NullWritable, Text}
import org.apache.hadoop.io.compress.CompressionCodec
import org.apache.hadoop.mapreduce.{InputSplit, Job, JobContext, RecordReader, TaskAttemptContext}
import org.apache.hadoop.mapreduce.lib.input.{FileInputFormat, FileSplit}
import org.apache.hadoop.mapreduce.lib.output.{
  FileOutputFormat,
  LazyOutputFormat,
  MultipleOutputs,
  TextOutputFormat
}
import scholarchain.hadoop.*

/**
 * One job of the pipeline graph.
 *
 * @param order
 *   position in the job graph
 * @param name
 *   output directory and display name, for example `j01-dblp-extract`
 * @param configKey
 *   key in `hadoop.reducers` that sets this job's reducer count
 * @param stage
 *   stage name written to reject records
 * @param compressOutput
 *   true for intermediate outputs read only by later Hadoop jobs
 */
final case class JobSpec(
    order: Int,
    name: String,
    configKey: String,
    stage: String,
    compressOutput: Boolean
)

object JobSpecs:
  val DblpExtract     = JobSpec(1, "j01-dblp-extract", "dblp-extract", Stage.DblpExtract, true)
  val SourceNormalize =
    JobSpec(2, "j02-source-normalize", "source-normalize", Stage.SourceNormalize, true)
  val IdentifierExtract =
    JobSpec(3, "j03-identifier-extract", "identifier-extract", "J03-IdentifierExtractJob", true)
  val Blocking          = JobSpec(4, "j04-blocking", "blocking", "J04-BlockingJob", true)
  val CandidateFeatures =
    JobSpec(5, "j05-candidate-features", "candidate-features", "J05-CandidateFeaturesJob", true)
  val TeamExpansion =
    JobSpec(6, "j06-team-expansion", "team-expansion", "J06-TeamExpansionJob", true)
  val Export = JobSpec(7, "j07-export", "export", "J07-ExportJob", false)

  val All: Vector[JobSpec] =
    Vector(
      DblpExtract,
      SourceNormalize,
      IdentifierExtract,
      Blocking,
      CandidateFeatures,
      TeamExpansion,
      Export
    )

/** Job-configuration key holding the stage name, read by reducers shared between jobs. */
object JobKeys:
  val Stage: String = "scholarchain.job.stage"

object JobSupport:

  /**
   * A job with the pipeline's fixed operational settings: the stable partitioner, the configured
   * reducer count, compressed map output with the configured codec, compressed intermediate job
   * output, no speculative execution, record files written through one named output, and no empty
   * default part files.
   */
  def newJob(base: Configuration, spec: JobSpec, settings: TaskSettings, output: Path): Job =
    val conf = new Configuration(base)
    TaskSettings.write(conf, settings)
    val codec = Codecs.codecClass(settings.hadoop.intermediateCompressionCodec)
    conf.setBoolean("mapreduce.map.output.compress", true)
    conf.setClass("mapreduce.map.output.compress.codec", codec, classOf[CompressionCodec])
    conf.setBoolean("mapreduce.map.speculative", false)
    conf.setBoolean("mapreduce.reduce.speculative", false)
    conf.set(JobKeys.Stage, spec.stage)
    val job = Job.getInstance(conf, s"scholarchain ${spec.name} ${settings.runId}")
    job.setJarByClass(classOf[StablePartitioner])
    job.setMapOutputKeyClass(classOf[Text])
    job.setMapOutputValueClass(classOf[Text])
    job.setOutputKeyClass(classOf[NullWritable])
    job.setOutputValueClass(classOf[Text])
    job.setPartitionerClass(classOf[StablePartitioner])
    job.setNumReduceTasks(settings.hadoop.reducersFor(spec.configKey))
    LazyOutputFormat.setOutputFormatClass(job, classOf[TextOutputFormat[?, ?]])
    MultipleOutputs.addNamedOutput(
      job,
      RecordOutput.Named,
      classOf[TextOutputFormat[?, ?]],
      classOf[NullWritable],
      classOf[Text]
    )
    FileOutputFormat.setOutputPath(job, output)
    if spec.compressOutput then
      FileOutputFormat.setCompressOutput(job, true)
      FileOutputFormat.setOutputCompressorClass(job, codec)
    job

/**
 * Reads each file as one record (key = 0, value = the file's bytes). Used for ORCID record
 * summaries, which are one XML document per file; files are never split.
 */
class WholeFileInputFormat extends FileInputFormat[LongWritable, BytesWritable]:
  override protected def isSplitable(context: JobContext, file: Path): Boolean = false

  override def createRecordReader(
      split: InputSplit,
      context: TaskAttemptContext
  ): RecordReader[LongWritable, BytesWritable] = new WholeFileRecordReader

class WholeFileRecordReader extends RecordReader[LongWritable, BytesWritable]:
  private var split: FileSplit    = scala.compiletime.uninitialized
  private var conf: Configuration = scala.compiletime.uninitialized
  private var done                = false
  private val key                 = new LongWritable(0L)
  private val value               = new BytesWritable()

  override def initialize(s: InputSplit, context: TaskAttemptContext): Unit =
    split = s.asInstanceOf[FileSplit]
    conf = context.getConfiguration

  override def nextKeyValue(): Boolean =
    if done then false
    else
      val path = split.getPath
      val in   = path.getFileSystem(conf).open(path)
      try
        val bytes = in.readAllBytes()
        value.set(bytes, 0, bytes.length)
      finally in.close()
      done = true
      true

  override def getCurrentKey: LongWritable    = key
  override def getCurrentValue: BytesWritable = value
  override def getProgress: Float             = if done then 1.0f else 0.0f
  override def close(): Unit                  = ()
