package scholarchain.spark

import scholarchain.core.{PolicyVersion, YearWindow}
import scholarchain.core.config.NamedWindow
import upickle.default.{ReadWriter, macroRW}
import upickle.implicits.allowUnknownKeys

/**
 * One configured year window. Inclusion rule: a canonical work belongs to the window when its year
 * `y` satisfies `startYear <= y <= endYear` (both bounds inclusive). A work with no year belongs to
 * no window. `name` is used in output paths (`windowName=<name>`), so it is restricted to
 * `[a-z0-9][a-z0-9-]*`.
 */
@allowUnknownKeys(false)
final case class WindowSpec(name: String, startYear: Int, endYear: Int):
  def window: YearWindow       = YearWindow(startYear, endYear)
  def namedWindow: NamedWindow = NamedWindow(name, window)

object WindowSpec:
  given ReadWriter[WindowSpec] = macroRW

/**
 * One configured benchmark pair of researcher IDs (order as given; the path runs source to target).
 */
@allowUnknownKeys(false)
final case class BenchmarkPair(source: String, target: String)

object BenchmarkPair:
  given ReadWriter[BenchmarkPair] = macroRW

/**
 * Job 5 configuration: benchmark shortest paths and the sampled path-length estimator.
 *
 * @param maxDepth
 *   BFS depth bound of the benchmark paths (hops); a pair farther apart is `NO_PATH_WITHIN_BOUND`
 * @param frontierCap
 *   largest BFS frontier (vertices at one depth) a benchmark pair may expand; a pair whose frontier
 *   exceeds it stops and is reported `NO_PATH_WITHIN_BOUND` with bound `FRONTIER_CAP`
 * @param selectionWindow
 *   the window whose components the benchmark selection rule samples from (the slice uses
 *   `all-years`); the selected pairs are then evaluated in every window
 * @param configuredPairs
 *   explicit benchmark pairs, evaluated in addition to the sampled ones
 * @param sampledPairs
 *   pairs sampled inside the largest component of the selection window
 * @param crossComponentPairs
 *   pairs with one endpoint in the largest component and one outside it
 * @param sameResearcherPairs
 *   pairs whose source equals the target
 * @param seed
 *   sampling seed of the benchmark selection and of the estimator's sources
 * @param estimatorSourcesPerComponent
 *   K: BFS sources sampled per component by the path-length estimator
 * @param estimatorMinComponentSize
 *   components smaller than this are not estimated
 * @param estimatorMaxComponents
 *   at most this many components per window are estimated (largest first)
 * @param estimatorMaxDepth
 *   BFS depth bound of the estimator; distances beyond it are counted as unreached (truncation)
 */
@allowUnknownKeys(false)
final case class PathSpec(
    maxDepth: Int,
    frontierCap: Long,
    selectionWindow: String,
    configuredPairs: Vector[BenchmarkPair],
    sampledPairs: Int,
    crossComponentPairs: Int,
    sameResearcherPairs: Int,
    seed: Long,
    estimatorSourcesPerComponent: Int,
    estimatorMinComponentSize: Int,
    estimatorMaxComponents: Int,
    estimatorMaxDepth: Int
)

object PathSpec:
  given ReadWriter[PathSpec] = macroRW

/**
 * Job 6 configuration (label propagation, see [[CommunityDetection]]).
 *
 * @param maxIterations
 *   iteration cap (evaluation rounds); a safety bound, the schedule itself terminates
 * @param minChangeFraction
 *   the loop stops when, in every window, no vertex is unstable (would change its label) or the
 *   fraction of unstable vertices falls below this value (0 = stop only at a fixed point)
 * @param seed
 *   seed of the semi-synchronous update schedule (the per-round vertex keys)
 */
@allowUnknownKeys(false)
final case class CommunitySpec(maxIterations: Int, minChangeFraction: Double, seed: Long)

object CommunitySpec:
  given ReadWriter[CommunitySpec] = macroRW

/**
 * Job 9 configuration (temporal analysis, see [[TemporalAnalysis]]).
 *
 * @param baselineWindow
 *   the window every other window is also compared with (normally `all-years`)
 * @param yearlySnapshotStartYear
 *   first year of the yearly snapshots; one window `year-<y>` (`[y, y]`) per year is added to the
 *   run's windows, so every job computes it
 * @param yearlySnapshotEndYear
 *   last year of the yearly snapshots (inclusive)
 */
@allowUnknownKeys(false)
final case class TemporalSpec(
    baselineWindow: String,
    yearlySnapshotStartYear: Int,
    yearlySnapshotEndYear: Int
)

object TemporalSpec:
  given ReadWriter[TemporalSpec] = macroRW

  val YearlyPrefix: String = "year-"

/**
 * Job 10 configuration (semantic summaries, see [[SemanticSummaries]]). Every limit bounds the
 * number of rendered summaries or the length of one summary.
 *
 * @param windows
 *   windows whose researcher profiles, communities, and paths are summarized
 * @param researcherProfileLimit
 *   per window, researcher profiles of the largest component (by publication count, then ID)
 * @param communityLimit
 *   per window, the largest communities (by size, then ID)
 * @param pathLimit
 *   per window, found benchmark paths with at least one hop (by pair ID)
 * @param workLimit
 *   work summaries (largest resolved team first, then the most recent, then work ID)
 * @param topicLimit
 *   topic summaries (most linked works first, then topic ID)
 * @param listLimit
 *   most works, members, or authors named in one summary
 * @param titleMaxCodePoints
 *   source titles are cut to this many code points after sanitizing
 * @param nameMaxCodePoints
 *   names (researchers, venues, topics) are cut to this many code points after sanitizing
 * @param maxTextCodePoints
 *   configured bound of a summary text (at most `SemanticSummary.MaxTextCodePoints`)
 */
@allowUnknownKeys(false)
final case class SummarySpec(
    windows: Vector[String],
    researcherProfileLimit: Int,
    communityLimit: Int,
    pathLimit: Int,
    workLimit: Int,
    topicLimit: Int,
    listLimit: Int,
    titleMaxCodePoints: Int,
    nameMaxCodePoints: Int,
    maxTextCodePoints: Int
)

object SummarySpec:
  given ReadWriter[SummarySpec] = macroRW

/**
 * What happens to a researcher (or work) cluster that the `ACCEPTED` decisions put together but
 * that also contains a pair with a `REJECTED` or `CONFLICT` decision.
 *
 *   - `ISOLATE`: every member of the violating cluster becomes its own canonical entity (no merge
 *     is forced against a negative decision); the violation is recorded with resolution `ISOLATED`.
 *   - `KEEP_AND_FLAG`: the cluster stays merged as the accepted decisions say; the violation is
 *     recorded with resolution `KEPT`.
 *
 * Neither choice is silent: every violating pair is written to the `integrity-violations` table and
 * counted in the run summary.
 */
enum ViolationPolicy(val wire: String):
  case Isolate     extends ViolationPolicy("ISOLATE")
  case KeepAndFlag extends ViolationPolicy("KEEP_AND_FLAG")

  /** The resolution written to violation rows under this policy. */
  def resolution: String = this match
    case Isolate     => "ISOLATED"
    case KeepAndFlag => "KEPT"

object ViolationPolicy:
  def fromWire(s: String): Either[String, ViolationPolicy] =
    values
      .find(_.wire == s)
      .toRight(s"violationPolicy must be one of ISOLATE, KEEP_AND_FLAG, was '$s'")

/**
 * The run specification: everything an operator configures for one Spark graph run. It is the
 * configuration input of [[SparkGraphJob]]; the job resolves it (input hashes, upstream manifests,
 * build identity) into the run manifest it writes next to its outputs. No value here has a Scala
 * default, so every run states its configuration in its manifest.
 *
 * Paths may be local paths, `file:` URIs, or `s3a://` URIs. Relative local paths are resolved by
 * the caller (the local runner resolves them against the repository root) before the job runs.
 *
 * @param specVersion
 *   must be [[RunSpec.SpecVersion]]
 * @param jobName
 *   job name recorded in the core `RunManifest`
 * @param nonce
 *   caller-supplied run label; distinguishes deliberate re-runs of identical inputs and config
 * @param hadoopRunRoot
 *   the Hadoop run root (`.../run_id=<id>/dataset_snapshot=<tag>`) holding `_run-manifest.json` and
 *   `j07-export/`
 * @param decisionRoot
 *   the entity-resolution decision export root holding `_decision-manifest.json`,
 *   `researcher-decisions/`, and `work-decisions/`
 * @param outputRoot
 *   the run writes below `<outputRoot>/run_id=<run ID>/`
 * @param checkpointDir
 *   reliable checkpoint directory for iterative algorithms; the run uses `<dir>/<run ID>`
 * @param graphPolicyVersion
 *   graph policy token (`<family>-v<n>`), the base of the record policy version
 * @param windows
 *   at least one window; names unique
 * @param shufflePartitions
 *   `spark.sql.shuffle.partitions` for the run
 * @param outputPartitions
 *   number of files per written table (per window partition for windowed tables)
 * @param adaptiveExecution
 *   `spark.sql.adaptive.enabled` for the run
 * @param clusterMaxIterations
 *   iteration cap of the entity-cluster connected components (researchers and works)
 * @param componentMaxIterations
 *   iteration cap of the coauthorship connected components
 * @param checkpointInterval
 *   reliable checkpoint every this many iterations of an iterative algorithm (1 = every iteration)
 * @param representativeWorkIdCap
 *   maximum `representativeWorkIds` per coauthor edge
 * @param maximumTeamWorkIdCap
 *   maximum `maximumTeamWorkIds` per researcher and window
 * @param validationSampleSize
 *   rows per output table converted to core records and validated with the core validators on the
 *   driver (bounded)
 * @param violationPolicy
 *   [[ViolationPolicy]] wire value
 * @param overwrite
 *   must be `false` (review m6): the job never deletes or replaces run output and refuses to start
 *   when its run directory exists, complete or incomplete; `true` is a spec error. A new run needs
 *   a new output root. The field stays so that existing specs and run manifests still decode.
 * @param paths
 *   job 5 configuration ([[PathSpec]])
 * @param communities
 *   job 6 configuration ([[CommunitySpec]])
 * @param corenessMaxIterations
 *   iteration cap (peeling rounds) of job 8
 * @param listenerDrainTimeoutMs
 *   how long the job waits at the end for the Spark listener bus to deliver the last job's events
 *   before it writes the Spark stage and shuffle statistics (bounded)
 * @param temporal
 *   job 9 configuration ([[TemporalSpec]]); its yearly snapshots extend `windows`
 * @param summaries
 *   job 10 configuration ([[SummarySpec]])
 */
@allowUnknownKeys(false)
final case class RunSpec(
    specVersion: String,
    jobName: String,
    nonce: String,
    hadoopRunRoot: String,
    decisionRoot: String,
    outputRoot: String,
    checkpointDir: String,
    graphPolicyVersion: String,
    windows: Vector[WindowSpec],
    shufflePartitions: Int,
    outputPartitions: Int,
    adaptiveExecution: Boolean,
    clusterMaxIterations: Int,
    componentMaxIterations: Int,
    checkpointInterval: Int,
    representativeWorkIdCap: Int,
    maximumTeamWorkIdCap: Int,
    validationSampleSize: Int,
    violationPolicy: String,
    overwrite: Boolean,
    paths: PathSpec,
    communities: CommunitySpec,
    corenessMaxIterations: Int,
    listenerDrainTimeoutMs: Int,
    temporal: TemporalSpec,
    summaries: SummarySpec
):
  def policy: ViolationPolicy =
    ViolationPolicy
      .fromWire(violationPolicy)
      .fold(m => throw new IllegalArgumentException(m), identity)

  /** The yearly snapshot windows `year-<y>` = `[y, y]` of [[TemporalSpec]], in year order. */
  def yearlyWindows: Vector[WindowSpec] =
    (temporal.yearlySnapshotStartYear to temporal.yearlySnapshotEndYear).toVector
      .map(y => WindowSpec(s"${TemporalSpec.YearlyPrefix}$y", y, y))

  /**
   * The windows every job computes: the configured `windows`, then the yearly snapshots. The run
   * uses this spec internally ([[RunSpec.expanded]]); the manifest keeps the configured spec.
   */
  def allWindows: Vector[WindowSpec] = windows ++ yearlyWindows

  /**
   * The configuration values that determine the logical output, as run-manifest parameters. Paths
   * are deliberately excluded: moving inputs or outputs does not change the run ID, while input
   * content does (input hashes are recorded separately). Execution-only settings that change no
   * output (`listenerDrainTimeoutMs`, `overwrite`) are excluded too; they are still recorded in the
   * written manifest's `spec`.
   */
  def parameters: Map[String, String] =
    Map(
      "spark.spec-version"   -> specVersion,
      "graph.policy-version" -> graphPolicyVersion,
      "graph.windows"        -> windows
        .map(w => s"${w.name}:${w.startYear}-${w.endYear}")
        .mkString(","),
      "spark.shuffle-partitions"         -> shufflePartitions.toString,
      "spark.output-partitions"          -> outputPartitions.toString,
      "spark.adaptive-execution"         -> adaptiveExecution.toString,
      "spark.cluster-max-iterations"     -> clusterMaxIterations.toString,
      "spark.component-max-iterations"   -> componentMaxIterations.toString,
      "spark.checkpoint-interval"        -> checkpointInterval.toString,
      "graph.representative-work-id-cap" -> representativeWorkIdCap.toString,
      "graph.maximum-team-work-id-cap"   -> maximumTeamWorkIdCap.toString,
      "spark.validation-sample-size"     -> validationSampleSize.toString,
      "resolution.violation-policy"      -> violationPolicy,
      "paths.max-depth"                  -> paths.maxDepth.toString,
      "paths.frontier-cap"               -> paths.frontierCap.toString,
      "paths.selection-window"           -> paths.selectionWindow,
      "paths.configured-pairs"           -> paths.configuredPairs
        .map(p => s"${p.source}>${p.target}")
        .mkString(","),
      "paths.sampled-pairs"                   -> paths.sampledPairs.toString,
      "paths.cross-component-pairs"           -> paths.crossComponentPairs.toString,
      "paths.same-researcher-pairs"           -> paths.sameResearcherPairs.toString,
      "paths.seed"                            -> paths.seed.toString,
      "paths.estimator-sources-per-component" -> paths.estimatorSourcesPerComponent.toString,
      "paths.estimator-min-component-size"    -> paths.estimatorMinComponentSize.toString,
      "paths.estimator-max-components"        -> paths.estimatorMaxComponents.toString,
      "paths.estimator-max-depth"             -> paths.estimatorMaxDepth.toString,
      "communities.max-iterations"            -> communities.maxIterations.toString,
      "communities.min-change-fraction"       -> communities.minChangeFraction.toString,
      "communities.seed"                      -> communities.seed.toString,
      "coreness.max-iterations"               -> corenessMaxIterations.toString,
      "temporal.baseline-window"              -> temporal.baselineWindow,
      "temporal.yearly-snapshots"             ->
        s"${temporal.yearlySnapshotStartYear}-${temporal.yearlySnapshotEndYear}",
      "summaries.windows"                  -> summaries.windows.mkString(","),
      "summaries.researcher-profile-limit" -> summaries.researcherProfileLimit.toString,
      "summaries.community-limit"          -> summaries.communityLimit.toString,
      "summaries.path-limit"               -> summaries.pathLimit.toString,
      "summaries.work-limit"               -> summaries.workLimit.toString,
      "summaries.topic-limit"              -> summaries.topicLimit.toString,
      "summaries.list-limit"               -> summaries.listLimit.toString,
      "summaries.title-max-code-points"    -> summaries.titleMaxCodePoints.toString,
      "summaries.name-max-code-points"     -> summaries.nameMaxCodePoints.toString,
      "summaries.max-text-code-points"     -> summaries.maxTextCodePoints.toString
    )

object RunSpec:
  val SpecVersion: String = "spark-run-spec-v2"

  /** The spec the jobs run with: `windows` replaced by [[RunSpec.allWindows]]. */
  def expanded(s: RunSpec): RunSpec = s.copy(windows = s.allWindows)

  given ReadWriter[RunSpec] = macroRW

  private val WindowName = "^[a-z0-9][a-z0-9-]*$".r

  /** Every problem of a spec; empty when the spec is valid. */
  def errors(s: RunSpec): Vector[String] =
    val b                                        = Vector.newBuilder[String]
    def req(cond: Boolean, msg: => String): Unit = if !cond then b += msg
    def positive(n: Int, name: String): Unit     = req(n >= 1, s"$name must be >= 1, was $n")
    req(s.specVersion == SpecVersion, s"specVersion must be $SpecVersion, was '${s.specVersion}'")
    Seq(
      "jobName"       -> s.jobName,
      "nonce"         -> s.nonce,
      "hadoopRunRoot" -> s.hadoopRunRoot,
      "decisionRoot"  -> s.decisionRoot,
      "outputRoot"    -> s.outputRoot,
      "checkpointDir" -> s.checkpointDir
    ).foreach((k, v) => req(v != null && v.trim.nonEmpty, s"$k must not be blank"))
    PolicyVersion
      .validateToken(s.graphPolicyVersion)
      .left
      .foreach(m => b += s"graphPolicyVersion: $m")
    req(
      !s.overwrite,
      "overwrite must be false: the job never deletes or replaces run output; use a new " +
        "outputRoot for a new run"
    )
    req(s.windows.nonEmpty, "windows must define at least one window")
    req(s.windows.map(_.name).distinct.size == s.windows.size, "window names must be unique")
    s.windows.foreach { w =>
      req(WindowName.matches(w.name), s"window name '${w.name}' must match [a-z0-9][a-z0-9-]*")
      req(w.startYear <= w.endYear, s"window '${w.name}' start ${w.startYear} > end ${w.endYear}")
    }
    positive(s.shufflePartitions, "shufflePartitions")
    positive(s.outputPartitions, "outputPartitions")
    positive(s.clusterMaxIterations, "clusterMaxIterations")
    positive(s.componentMaxIterations, "componentMaxIterations")
    positive(s.checkpointInterval, "checkpointInterval")
    positive(s.representativeWorkIdCap, "representativeWorkIdCap")
    positive(s.maximumTeamWorkIdCap, "maximumTeamWorkIdCap")
    req(s.validationSampleSize >= 0, s"validationSampleSize must be >= 0")
    ViolationPolicy.fromWire(s.violationPolicy).left.foreach(b += _)
    val p = s.paths
    positive(p.maxDepth, "paths.maxDepth")
    req(p.frontierCap >= 1L, s"paths.frontierCap must be >= 1, was ${p.frontierCap}")
    req(
      s.windows.exists(_.name == p.selectionWindow),
      s"paths.selectionWindow '${p.selectionWindow}' is not a configured window"
    )
    p.configuredPairs.foreach(bp =>
      req(
        bp.source.trim.nonEmpty && bp.target.trim.nonEmpty,
        "paths.configuredPairs entries must name a source and a target"
      )
    )
    Seq(
      "paths.sampledPairs"        -> p.sampledPairs,
      "paths.crossComponentPairs" -> p.crossComponentPairs,
      "paths.sameResearcherPairs" -> p.sameResearcherPairs
    ).foreach((k, v) => req(v >= 0, s"$k must be >= 0, was $v"))
    positive(p.estimatorSourcesPerComponent, "paths.estimatorSourcesPerComponent")
    positive(p.estimatorMinComponentSize, "paths.estimatorMinComponentSize")
    req(p.estimatorMaxComponents >= 0, "paths.estimatorMaxComponents must be >= 0")
    positive(p.estimatorMaxDepth, "paths.estimatorMaxDepth")
    positive(s.communities.maxIterations, "communities.maxIterations")
    req(
      s.communities.minChangeFraction >= 0.0 && s.communities.minChangeFraction < 1.0,
      s"communities.minChangeFraction must be in [0, 1), was ${s.communities.minChangeFraction}"
    )
    positive(s.corenessMaxIterations, "corenessMaxIterations")
    req(s.listenerDrainTimeoutMs >= 0, "listenerDrainTimeoutMs must be >= 0")
    val t = s.temporal
    req(
      s.windows.exists(_.name == t.baselineWindow),
      s"temporal.baselineWindow '${t.baselineWindow}' is not a configured window"
    )
    req(
      t.yearlySnapshotStartYear <= t.yearlySnapshotEndYear,
      s"temporal yearly snapshots start ${t.yearlySnapshotStartYear} > end " +
        t.yearlySnapshotEndYear
    )
    req(
      !s.windows.exists(_.name.startsWith(TemporalSpec.YearlyPrefix)),
      s"configured window names must not start with '${TemporalSpec.YearlyPrefix}' (yearly snapshots)"
    )
    val all = s.allWindows.map(_.name).toSet
    val m   = s.summaries
    req(m.windows.nonEmpty, "summaries.windows must name at least one window")
    m.windows.foreach(w => req(all.contains(w), s"summaries.windows '$w' is not a window"))
    Seq(
      "summaries.researcherProfileLimit" -> m.researcherProfileLimit,
      "summaries.communityLimit"         -> m.communityLimit,
      "summaries.pathLimit"              -> m.pathLimit,
      "summaries.workLimit"              -> m.workLimit,
      "summaries.topicLimit"             -> m.topicLimit
    ).foreach((k, v) => req(v >= 0, s"$k must be >= 0, was $v"))
    positive(m.listLimit, "summaries.listLimit")
    positive(m.titleMaxCodePoints, "summaries.titleMaxCodePoints")
    positive(m.nameMaxCodePoints, "summaries.nameMaxCodePoints")
    req(
      m.maxTextCodePoints >= 1 &&
        m.maxTextCodePoints <= scholarchain.core.SemanticSummary.MaxTextCodePoints,
      s"summaries.maxTextCodePoints must be in [1, " +
        s"${scholarchain.core.SemanticSummary.MaxTextCodePoints}], was ${m.maxTextCodePoints}"
    )
    b.result()

  def validated(s: RunSpec): Either[Vector[String], RunSpec] =
    val e = errors(s)
    if e.isEmpty then Right(s) else Left(e)
