package scholarchain.spark

import org.apache.spark.sql.DataFrame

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
