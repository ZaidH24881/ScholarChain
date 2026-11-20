package scholarchain.core

// Phase 6 additions (work order 04): wire enums of the Spark export contracts.

/**
 * Kind of a [[SemanticSummary]]. `requiresWindow` is true for kinds whose subject only exists
 * inside one graph window (researcher profiles are per-window aggregates, and community and path
 * results are per window); `WORK` and `TOPIC` summaries may omit the window.
 *
 * Subject IDs per kind (checked by the validator):
 *   - `RESEARCHER_PROFILE`: exactly one [[ResearcherId]];
 *   - `COMMUNITY`: exactly one [[CommunityId]];
 *   - `COLLABORATION_PATH`: exactly two distinct researcher IDs, source then target;
 *   - `WORK`: exactly one [[WorkId]];
 *   - `TOPIC`: exactly one [[NamespacedId]] (for example `openalex:T123`).
 */
enum SummaryKind(val wire: String, val requiresWindow: Boolean) extends WireEnum:
  case ResearcherProfile extends SummaryKind("RESEARCHER_PROFILE", true)
  case Community         extends SummaryKind("COMMUNITY", true)
  case CollaborationPath extends SummaryKind("COLLABORATION_PATH", true)
  case Work              extends SummaryKind("WORK", false)
  case Topic             extends SummaryKind("TOPIC", false)

object SummaryKind extends WireEnumCompanion[SummaryKind]("SummaryKind"):
  def all: Seq[SummaryKind] = values.toSeq

/**
 * Outcome of one bounded shortest-path search ([[PathResult]]). Each status is an exact fact
 * relative to the recorded bounds:
 *
 *   - `FOUND`: a shortest path of `pathLength <= maxDepth` hops exists and is stored (length 0 when
 *     source equals target).
 *   - `DIFFERENT_COMPONENT`: the endpoints are in different connected components of the window, so
 *     no path exists at any length.
 *   - `NO_PATH_WITHIN_BOUND`: the endpoints are in one component, and the search proved that no
 *     path of at most `maxDepth` hops exists (the target is farther away).
 *   - `FRONTIER_CAP`: the search stopped because its frontier exceeded `frontierCap` vertices
 *     before reaching the target; whether a path within `maxDepth` exists is unknown.
 *   - `ENDPOINT_NOT_IN_WINDOW`: an endpoint has no dated work in the window, so it is not a vertex
 *     of the window's graph.
 *
 * There is deliberately no status for a search that exhausted a component without reaching a target
 * in the same component: that contradicts the component table, is an invariant failure of the
 * producing job, and is never exported. Mapping of the current Spark job 5 columns (`status`,
 * `boundReason`): `FOUND` -> `FOUND`; `NO_PATH_WITHIN_BOUND` with `MAX_DEPTH` ->
 * `NO_PATH_WITHIN_BOUND`; `NO_PATH_WITHIN_BOUND` with `FRONTIER_CAP` -> `FRONTIER_CAP`;
 * `DIFFERENT_COMPONENT` and `ENDPOINT_NOT_IN_WINDOW` unchanged; `NO_PATH` (`EXHAUSTED`) -> not
 * exported.
 */
enum PathStatus(val wire: String) extends WireEnum:
  case Found               extends PathStatus("FOUND")
  case DifferentComponent  extends PathStatus("DIFFERENT_COMPONENT")
  case NoPathWithinBound   extends PathStatus("NO_PATH_WITHIN_BOUND")
  case FrontierCap         extends PathStatus("FRONTIER_CAP")
  case EndpointNotInWindow extends PathStatus("ENDPOINT_NOT_IN_WINDOW")

object PathStatus extends WireEnumCompanion[PathStatus]("PathStatus"):
  def all: Seq[PathStatus] = values.toSeq

/**
 * The store a [[LoadManifest]] targets. Physical locations come from configuration at load time.
 */
enum LoadTarget(val wire: String) extends WireEnum:
  case Neptune   extends LoadTarget("NEPTUNE")
  case DynamoDb  extends LoadTarget("DYNAMODB")
  case S3Vectors extends LoadTarget("S3_VECTORS")
  case S3        extends LoadTarget("S3")

object LoadTarget extends WireEnumCompanion[LoadTarget]("LoadTarget"):
  def all: Seq[LoadTarget] = values.toSeq

/**
 * Load status of one producing run across the serving stores (Phase 11, work order 23, human ruling
 * 3). Added additively; no existing wire value changed.
 *
 *   - `LOADING`: at least one store's load has not finished.
 *   - `COMPLETE`: every serving store finished, and every store's loaded row count equals the
 *     expected count of the run's `load-manifest-v3.1` manifests ([[StoreCounts]]). Only a COMPLETE
 *     run may be served.
 *   - `INCOMPLETE`: every load finished (or stopped), and at least one store's loaded count differs
 *     from its expected count, or a load failed. Never served.
 */
enum LoadRunStatus(val wire: String) extends WireEnum:
  case Loading    extends LoadRunStatus("LOADING")
  case Complete   extends LoadRunStatus("COMPLETE")
  case Incomplete extends LoadRunStatus("INCOMPLETE")

object LoadRunStatus extends WireEnumCompanion[LoadRunStatus]("LoadRunStatus"):
  def all: Seq[LoadRunStatus] = values.toSeq

  /**
   * The status of a run whose loads have all finished: `COMPLETE` exactly when `loaded` equals
   * `expected` for every serving store ([[StoreCounts.mismatches]] is empty), else `INCOMPLETE`.
   */
  def afterLoad(expected: StoreCounts, loaded: StoreCounts): LoadRunStatus =
    if expected.mismatches(loaded).isEmpty then Complete else Incomplete

/**
 * File format of one exported table. `CSV_NEPTUNE_OPENCYPHER` is the Neptune bulk-loader openCypher
 * CSV format; it is used by, and only by, `NEPTUNE` manifests.
 */
enum FileFormat(val wire: String) extends WireEnum:
  case Parquet              extends FileFormat("PARQUET")
  case CsvNeptuneOpenCypher extends FileFormat("CSV_NEPTUNE_OPENCYPHER")
  case JsonLines            extends FileFormat("JSONL")

object FileFormat extends WireEnumCompanion[FileFormat]("FileFormat"):
  def all: Seq[FileFormat] = values.toSeq

/** Whether a Neptune load file holds nodes or edges. */
enum GraphElementRole(val wire: String) extends WireEnum:
  case Node extends GraphElementRole("NODE")
  case Edge extends GraphElementRole("EDGE")

object GraphElementRole extends WireEnumCompanion[GraphElementRole]("GraphElementRole"):
  def all: Seq[GraphElementRole] = values.toSeq
