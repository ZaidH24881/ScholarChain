package scholarchain.spark

import java.util.concurrent.{ConcurrentHashMap, ConcurrentLinkedQueue}
import java.util.concurrent.atomic.AtomicLong
import org.apache.spark.SparkFirehoseListener
import org.apache.spark.scheduler.{
  SparkListenerEvent,
  SparkListenerJobEnd,
  SparkListenerJobStart,
  SparkListenerStageCompleted,
  SparkListenerStageSubmitted
}
import org.apache.spark.sql.SparkSession
import scala.jdk.CollectionConverters.*

/**
 * Spark job, stage, and shuffle statistics of one run, captured programmatically with a listener
 * (`SparkFirehoseListener`, Spark's Java-friendly listener base class), never by scraping logs.
 *
 * '''Logical jobs.''' The driver tags every Spark job with the pipeline step that started it
 * (`job1` to `job11`, plus `inputs` and `checks`) through the Spark local property
 * [[LogicalJobKey]] ([[RunStatistics.enter]]). Spark copies local properties into each job's start
 * event, so the listener attributes every Spark job and its stages to one logical job.
 *
 * Counted between [[RunStatistics.start]] and [[RunStatistics.stop]]:
 *   - jobs started and ended; stages submitted and completed, and completed stages that failed;
 *   - shuffle bytes read (`shuffleReadMetrics.totalBytesRead`) and written
 *     (`shuffleWriteMetrics.bytesWritten`), and records likewise, summed over completed stages, in
 *     total and per logical job;
 *   - the "stage DAG" of every logical job: its Spark job IDs and, per Spark job, the stages from
 *     the job-start event with their names, task counts, and parent stage IDs, and whether the
 *     stage ran (stages whose shuffle output already existed are listed but skipped by Spark).
 *
 * Thread safety: Spark delivers listener events on its listener-bus thread while the driver thread
 * reads the totals at the end, so every counter is an `AtomicLong` and every collection a
 * concurrent queue or map (the only shared mutable state; written by the bus thread only).
 *
 * Event delivery is asynchronous. [[RunStatistics.stop]] waits, at most the configured drain
 * timeout, until the listener has seen as many job ends as job starts, and records whether it got
 * there (`drained`). Statistics of a session shared with other work (for example the test session)
 * include any concurrent job; the job runs alone in its own session on EMR.
 */
final class RunStatistics private (spark: SparkSession):
  import RunStatistics.*

  private val jobsStarted     = new AtomicLong
  private val jobsEnded       = new AtomicLong
  private val stagesSubmitted = new AtomicLong
  private val stagesCompleted = new AtomicLong
  private val stagesFailed    = new AtomicLong
  private val shuffleRead     = new AtomicLong
  private val shuffleWrite    = new AtomicLong
  private val shuffleReadRec  = new AtomicLong
  private val shuffleWriteRec = new AtomicLong

  private val jobs       = new ConcurrentLinkedQueue[JobRecord]()
  private val stageOwner = new ConcurrentHashMap[Int, String]()
  private val executed   = ConcurrentHashMap.newKeySet[Int]()
  private val perLogical = new ConcurrentHashMap[String, Array[AtomicLong]]()
  private def counters(l: String): Array[AtomicLong] =
    perLogical.computeIfAbsent(l, _ => Array.fill(4)(new AtomicLong))

  private val listener = new SparkFirehoseListener:
    override def onEvent(event: SparkListenerEvent): Unit = event match
      case e: SparkListenerJobStart =>
        jobsStarted.incrementAndGet()
        val logical = Option(e.properties)
          .flatMap(p => Option(p.getProperty(LogicalJobKey)))
          .getOrElse(Unassigned)
        val stages = e.stageInfos.toVector
          .map(s => StageRecord(s.stageId, s.name, s.numTasks, s.parentIds.toVector.sorted))
          .sortBy(_.stageId)
        stages.foreach(s => stageOwner.putIfAbsent(s.stageId, logical))
        jobs.add(JobRecord(e.jobId, logical, stages))
      case _: SparkListenerJobEnd         => jobsEnded.incrementAndGet()
      case _: SparkListenerStageSubmitted => stagesSubmitted.incrementAndGet()
      case e: SparkListenerStageCompleted =>
        stagesCompleted.incrementAndGet()
        val info = e.stageInfo
        executed.add(info.stageId)
        if info.failureReason.isDefined then stagesFailed.incrementAndGet()
        val m = info.taskMetrics
        if m != null then
          val r  = m.shuffleReadMetrics
          val w  = m.shuffleWriteMetrics
          val cs = counters(Option(stageOwner.get(info.stageId)).getOrElse(Unassigned))
          shuffleRead.addAndGet(r.totalBytesRead)
          shuffleReadRec.addAndGet(r.recordsRead)
          shuffleWrite.addAndGet(w.bytesWritten)
          shuffleWriteRec.addAndGet(w.recordsWritten)
          cs(0).addAndGet(r.totalBytesRead)
          cs(1).addAndGet(r.recordsRead)
          cs(2).addAndGet(w.bytesWritten)
          cs(3).addAndGet(w.recordsWritten)
      case _ => ()

  private def register(): this.type =
    spark.sparkContext.addSparkListener(listener)
    this

  /**
   * Wait (bounded) for the bus to catch up, detach the listener, and return `(totals, stage DAGs)`:
   * the totals with one entry per logical job (Spark job and stage counts, shuffle totals), and the
   * per-logical-job stage DAGs (written to their own file, as they hold one entry per stage).
   */
  def stop(drainTimeoutMs: Int): (ujson.Obj, ujson.Obj) =
    val deadline = System.nanoTime() + drainTimeoutMs.toLong * 1000000L
    // Bounded wait: polls every 20 ms until the deadline.
    while jobsEnded.get() < jobsStarted.get() && System.nanoTime() < deadline do Thread.sleep(20)
    val drained = jobsEnded.get() == jobsStarted.get()
    spark.sparkContext.removeSparkListener(listener)
    def n(a: AtomicLong): ujson.Value = ujson.Num(a.get().toDouble)
    val all                           = jobs.asScala.toVector.sortBy(_.jobId)
    val byLogic                       = all.groupBy(_.logical).toVector.sortBy(_._1)
    val perJob                        = byLogic.map { (logical, js) =>
      val stageIds = js.flatMap(_.stages.map(_.stageId)).distinct
      val cs = Option(perLogical.get(logical)).map(_.map(_.get())).getOrElse(Array.fill(4)(0L))
      logical -> ujson.Obj(
        "sparkJobs"           -> js.size,
        "firstSparkJobId"     -> js.head.jobId,
        "lastSparkJobId"      -> js.last.jobId,
        "stages"              -> stageIds.size,
        "stagesRun"           -> stageIds.count(executed.contains),
        "shuffleReadBytes"    -> ujson.Num(cs(0).toDouble),
        "shuffleReadRecords"  -> ujson.Num(cs(1).toDouble),
        "shuffleWriteBytes"   -> ujson.Num(cs(2).toDouble),
        "shuffleWriteRecords" -> ujson.Num(cs(3).toDouble)
      )
    }
    val totals = ujson.Obj(
      "source"              -> "SparkFirehoseListener",
      "drained"             -> drained,
      "jobsStarted"         -> n(jobsStarted),
      "jobsEnded"           -> n(jobsEnded),
      "stagesSubmitted"     -> n(stagesSubmitted),
      "stagesCompleted"     -> n(stagesCompleted),
      "stagesFailed"        -> n(stagesFailed),
      "shuffleReadBytes"    -> n(shuffleRead),
      "shuffleWriteBytes"   -> n(shuffleWrite),
      "shuffleReadRecords"  -> n(shuffleReadRec),
      "shuffleWriteRecords" -> n(shuffleWriteRec),
      "perLogicalJob"       -> ujson.Obj.from(perJob)
    )
    val dags = ujson.Obj(
      "schemaVersion" -> StageDagVersion,
      "drained"       -> drained,
      "logicalJobs"   -> ujson.Obj.from(byLogic.map { (logical, js) =>
        logical -> ujson.Obj(
          "sparkJobIds" -> ujson.Arr.from(js.map(j => ujson.Num(j.jobId.toDouble))),
          "sparkJobs"   -> ujson.Arr.from(js.map { j =>
            ujson.Obj(
              "jobId"  -> j.jobId,
              "stages" -> ujson.Arr.from(j.stages.map { s =>
                ujson.Obj(
                  "stageId"   -> s.stageId,
                  "name"      -> s.name,
                  "numTasks"  -> s.numTasks,
                  "parentIds" -> ujson.Arr.from(s.parentIds.map(p => ujson.Num(p.toDouble))),
                  "ran"       -> executed.contains(s.stageId)
                )
              })
            )
          })
        )
      })
    )
    (totals, dags)

object RunStatistics:

  /** Spark local property naming the logical pipeline job of the driver thread's Spark jobs. */
  val LogicalJobKey: String = "scholarchain.logicalJob"

  /** Logical job of Spark jobs started without a tag. */
  val Unassigned: String = "unassigned"

  /** Schema version of the stage DAG file. */
  val StageDagVersion: String = "spark-stage-dags-v1"

  final case class StageRecord(stageId: Int, name: String, numTasks: Int, parentIds: Vector[Int])
  final case class JobRecord(jobId: Int, logical: String, stages: Vector[StageRecord])

  /** Attach a fresh listener to the session's SparkContext. */
  def start(spark: SparkSession): RunStatistics = new RunStatistics(spark).register()

  /** Tag the driver thread's next Spark jobs with the logical job `name`. */
  def enter(spark: SparkSession, name: String): Unit =
    spark.sparkContext.setLocalProperty(LogicalJobKey, name)
