package scholarchain.spark

import org.apache.spark.sql.DataFrame
import org.apache.spark.storage.StorageLevel

/**
 * The tables one algorithm call persisted, so the caller can release them once the call's outputs
 * have been written (or checkpointed). Spark's cache manager keeps a persisted plan until it is
 * unpersisted, and every later query of the session is matched against the cached plans, so tables
 * that are never released slow down the rest of the run.
 *
 * Mutable, but local to one call on the driver thread; never shared between threads or tasks.
 */
final class Persisted:
  private var frames = List.empty[DataFrame]

  /** Persist `df` (memory and disk) and remember it. */
  def keep(df: DataFrame): DataFrame =
    val p = df.persist(StorageLevel.MEMORY_AND_DISK)
    frames = p :: frames
    p

  /** Unpersist every remembered table (non-blocking). Safe to call more than once. */
  def release(): Unit =
    frames.foreach(_.unpersist())
    frames = Nil
