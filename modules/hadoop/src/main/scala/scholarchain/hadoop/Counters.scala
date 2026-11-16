package scholarchain.hadoop

import org.apache.hadoop.mapreduce.TaskInputOutputContext

/**
 * Hadoop counter names. The standard group [[Counters.Pipeline]] holds the ten counters every job
 * reports (initialized to zero in each task's `setup`, so they appear even when nothing happened).
 * [[Counters.Detail]] holds job-specific detail counters, and [[Counters.RejectReasons]] holds one
 * counter per `<stage>.<reasonCode>`.
 *
 * [[Counters.Outcomes]] holds the exclusive outcome counters of [[Counters.Outcome]]: every input
 * record of a job (the records its mappers count as `INPUT_RECORDS`) gets exactly one of ACCEPTED,
 * DUPLICATE, CONFLICT, REJECTED, or OUT_OF_SCOPE, so in every job
 * `ACCEPTED + DUPLICATE + CONFLICT + REJECTED + OUT_OF_SCOPE = INPUT_RECORDS`. The pipeline
 * counters keep their own meaning (for example a conflicting copy in J01 and J02 counts as both
 * `CONFLICT_RECORDS` and `REJECTED_RECORDS`, but only as outcome CONFLICT).
 *
 * Counted input unit and outcome identity per job:
 *
 * | Job | Input unit (`INPUT_RECORDS`)                                   | Outcomes                                                                                                                                                                                                                                                                                                                                                   |
 * |:----|:---------------------------------------------------------------|:-----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
 * | J01 | one DBLP record cut by the scanner                             | ACCEPTED: the kept copy of a DBLP key; DUPLICATE: a copy identical to an earlier copy of its key; CONFLICT: the first copy of each further distinct payload of a key (rejected as `CONFLICTING_DUPLICATE`); REJECTED: malformed or invalid record (map-side reject); OUT_OF_SCOPE: record type not in `hadoop.dblp.record-types`, or a `www` person record |
 * | J02 | one non-blank JSON line (OpenAlex, Crossref) or one ORCID file | as J01, without OUT_OF_SCOPE                                                                                                                                                                                                                                                                                                                               |
 * | J03 | one identifier observation                                     | ACCEPTED: the observation kept for its link ID; DUPLICATE: an observation collapsed into it (identifier conflicts stay `CONFLICT_RECORDS` reports and do not change an observation's outcome)                                                                                                                                                              |
 * | J04 | one work                                                       | ACCEPTED: the work or one of its mentions got at least one blocking key; OUT_OF_SCOPE: no blocking key at all (also `MISSING_KEY`)                                                                                                                                                                                                                         |
 * | J05 | one candidate block                                            | ACCEPTED: the block gave at least one pair observation; OUT_OF_SCOPE: every pair in it joined two members with the same entity ID                                                                                                                                                                                                                          |
 * | J06 | one work (decided at its mention-team key)                     | ACCEPTED: the kept team; DUPLICATE: an identical copy; CONFLICT: the first copy of each further distinct team                                                                                                                                                                                                                                              |
 * | J07 | one record line                                                | ACCEPTED: the record kept for its export key; venues, institutions, topics: CONFLICT for an observation whose name differs from the kept one, else DUPLICATE; other types: CONFLICT for the first copy of each further distinct record, DUPLICATE for repeated copies                                                                                      |
 */
object Counters:
  val Pipeline: String      = "scholarchain.pipeline"
  val Detail: String        = "scholarchain.detail"
  val RejectReasons: String = "scholarchain.rejects"
  val Outcomes: String      = "scholarchain.outcomes"

  /** The exclusive outcome counter names of group [[Counters.Outcomes]]. */
  object Outcome:
    val Accepted: String   = "ACCEPTED"
    val Duplicate: String  = "DUPLICATE"
    val Conflict: String   = "CONFLICT"
    val Rejected: String   = "REJECTED"
    val OutOfScope: String = "OUT_OF_SCOPE"

    val All: Vector[String] = Vector(Accepted, Duplicate, Conflict, Rejected, OutOfScope)

  val Input: String          = "INPUT_RECORDS"
  val Accepted: String       = "ACCEPTED_RECORDS"
  val Rejected: String       = "REJECTED_RECORDS"
  val Duplicate: String      = "DUPLICATE_RECORDS"
  val Conflict: String       = "CONFLICT_RECORDS"
  val OversizeBlocks: String = "OVERSIZE_BLOCKS"
  val OversizeTeams: String  = "OVERSIZE_TEAMS"
  val EmittedPairs: String   = "EMITTED_PAIRS"
  val MissingKey: String     = "MISSING_KEY"
  val SchemaFailures: String = "SCHEMA_FAILURES"

  val Standard: Vector[String] = Vector(
    Input,
    Accepted,
    Rejected,
    Duplicate,
    Conflict,
    OversizeBlocks,
    OversizeTeams,
    EmittedPairs,
    MissingKey,
    SchemaFailures
  )

/** Where counter increments go: Hadoop counters in tasks, a map in unit tests. */
trait CounterSink:
  def inc(group: String, name: String, n: Long = 1L): Unit
  def pipeline(name: String, n: Long = 1L): Unit = inc(Counters.Pipeline, name, n)
  def detail(name: String, n: Long = 1L): Unit   = inc(Counters.Detail, name, n)

  /** One exclusive outcome (a name of [[Counters.Outcome]]) for `n` input records. */
  def outcome(name: String, n: Long = 1L): Unit = inc(Counters.Outcomes, name, n)

/** Counter sink over a task context. Hadoop aggregates task counters; nothing is shared. */
final class HadoopCounterSink(ctx: TaskInputOutputContext[?, ?, ?, ?]) extends CounterSink:
  def inc(group: String, name: String, n: Long): Unit = ctx.getCounter(group, name).increment(n)

  /** Register the standard and outcome counters with value zero. */
  def init(): Unit =
    Counters.Standard.foreach(n => inc(Counters.Pipeline, n, 0L))
    Counters.Outcome.All.foreach(n => inc(Counters.Outcomes, n, 0L))

/** In-memory counters for unit tests and pure functions. */
final class MapCounterSink extends CounterSink:
  private val values = scala.collection.mutable.TreeMap.empty[(String, String), Long]
  def inc(group: String, name: String, n: Long): Unit =
    values.update((group, name), values.getOrElse((group, name), 0L) + n)
  def get(group: String, name: String): Long = values.getOrElse((group, name), 0L)
  def pipelineValue(name: String): Long      = get(Counters.Pipeline, name)
  def detailValue(name: String): Long        = get(Counters.Detail, name)
  def outcomeValue(name: String): Long       = get(Counters.Outcomes, name)
  def snapshot: Map[(String, String), Long]  = values.toMap
