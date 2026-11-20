package scholarchain.spark

import org.apache.hadoop.fs.Path
import org.apache.spark.sql.{DataFrame, SparkSession}

/**
 * Reliable checkpoints for iterative loops that do not inherit size estimates.
 *
 * `Dataset.checkpoint` keeps the estimated statistics of the plan it cut
 * (`LogicalRDD.fromDataset`). Without column statistics, Spark estimates an inner join's size as
 * the product of its children's sizes. In a loop whose state is joined with itself (or with a table
 * built from it) every round, the inherited estimate is therefore raised to a power each round: its
 * number of digits grows exponentially, and computing it (`BigInt` multiplication inside
 * `SizeInBytesOnlyStatsPlanVisitor`) soon takes longer than the job. On the Phase 6 slice, label
 * propagation spent minutes in that multiplication by round 14 (work order 03 report).
 *
 * [[reliable]] checkpoints as usual (to the configured checkpoint directory) and then rebuilds the
 * DataFrame from the checkpointed rows with the Java `createDataFrame(JavaRDD[Row], schema)`. The
 * result reads the same checkpoint files, but its plan is a fresh relation with Spark's default
 * size estimate, so estimates stay bounded per round. The data and its lineage cut are unchanged.
 */
object Checkpoints:

  /** Reliable, eager checkpoint of `df` whose plan carries no inherited size estimate. */
  def reliable(df: DataFrame): DataFrame =
    val c = df.checkpoint(true)
    c.sparkSession.createDataFrame(c.javaRDD, c.schema)

  /**
   * The outcome of removing one attempt's checkpoint directory.
   *
   * @param attemptDir
   *   the directory `SparkContext.setCheckpointDir` created for this attempt
   * @param removed
   *   true when the directory no longer exists
   * @param error
   *   why it could not be removed (then it is left for the cleanup inventory)
   */
  final case class Removal(attemptDir: String, removed: Boolean, error: Option[String]):
    def json: ujson.Obj =
      ujson.Obj(
        "attemptDir" -> attemptDir,
        "removed"    -> removed,
        "error"      -> error.fold(ujson.Null: ujson.Value)(ujson.Str(_))
      )

  /**
   * Checkpoint cleanup of one run attempt (Phase 11, B03-12).
   *
   * `setCheckpointDir(<checkpointDir>/<run ID>)` creates a fresh, randomly named (UUID)
   * subdirectory for every call, so the attempt directory holds only this attempt's checkpoint
   * files: no other attempt, run, or output ever reads or writes it. Checkpoints are scratch data
   * for cutting loop lineage; every table the run keeps is written to Parquet and read back from
   * there, so after the run's last Spark action nothing reads them. The cleanup therefore removes
   * exactly the attempt directory and nothing else: never `<checkpointDir>/<run ID>` (a concurrent
   * attempt of the same run may own a sibling), never the run directory, and never a write-once
   * output. A directory that is not a direct child of `<checkpointDir>/<run ID>` is refused.
   *
   * [[remove]] runs once on the success path after the last Spark action, before the run summary,
   * which records the result (`checkpoints`); [[bestEffort]] runs when the run fails, and when the
   * run did not reach [[remove]]. A failed removal never fails the run: it is recorded in the
   * summary (success path) for the cleanup inventory.
   *
   * @param runCheckpointRoot
   *   `<checkpointDir>/<run ID>` as given to `setCheckpointDir`
   * @param attemptDir
   *   the directory `SparkContext.getCheckpointDir` returned right after `setCheckpointDir`
   */
  final class AttemptCleanup(spark: SparkSession, runCheckpointRoot: String, attemptDir: String):
    // Driver-local, single-threaded state of one run attempt.
    private var result: Option[Removal] = None

    /** Remove the attempt directory once; later calls return the first result. */
    def remove(): Removal =
      result.getOrElse {
        val r = delete()
        result = Some(r)
        r
      }

    /** [[remove]] on a failure path: never throws. */
    def bestEffort(): Unit =
      try remove().removed
      catch case scala.util.control.NonFatal(_) => false
      ()

    private def delete(): Removal =
      try
        val conf   = spark.sparkContext.hadoopConfiguration
        val dir    = new Path(attemptDir)
        val fs     = dir.getFileSystem(conf)
        val parent = fs.makeQualified(new Path(runCheckpointRoot.stripSuffix("/")))
        val target = fs.makeQualified(dir)
        if target.getParent != parent then
          Removal(
            attemptDir,
            false,
            Some(s"not a direct child of $runCheckpointRoot; left in place")
          )
        else
          // A missing directory (nothing was checkpointed, or an earlier call removed it) counts as
          // removed.
          val gone = !fs.exists(target) || fs.delete(target, true) || !fs.exists(target)
          Removal(attemptDir, gone, if gone then None else Some("delete returned but it exists"))
      catch
        case scala.util.control.NonFatal(e) =>
          Removal(attemptDir, false, Some(s"${e.getClass.getName}: ${e.getMessage}"))

  /**
   * Set the run's checkpoint directory `<checkpointDir>/<run ID>` and return the cleanup of the
   * attempt subdirectory Spark created for it.
   */
  def forRun(spark: SparkSession, runCheckpointRoot: String): AttemptCleanup =
    spark.sparkContext.setCheckpointDir(runCheckpointRoot)
    val attempt = spark.sparkContext.getCheckpointDir.getOrElse(
      throw new IllegalStateException(s"no checkpoint directory after setting $runCheckpointRoot")
    )
    new AttemptCleanup(spark, runCheckpointRoot, attempt)
