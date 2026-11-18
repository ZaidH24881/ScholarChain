package scholarchain.core

import upickle.default.{ReadWriter, macroRW}
import upickle.implicits.allowUnknownKeys
import JsonSupport.given
import Checks.*

// ---------------------------------------------------------------------------------------------
// Phase 6 additions (work order 04): graph-analytics, canonical-work, and semantic-summary records
// exported by Spark and read by storage and rag. Wire rules are those of `JsonSupport`; every case
// class is strict (`@allowUnknownKeys(false)`). Codecs and validators live in each companion.
//
// Common rules: every record is derived by ScholarChain, so `provenance.policyVersion` is required
// (the Spark record policy version, which is also hashed into coauthor edge IDs). Window-scoped
// records carry `window` (inclusive year bounds); the window name is a partition column of the
// exported table, recorded in the load manifest, not a record field. Spark extension columns (for
// example `windowName`) are dropped by the exporter.
// ---------------------------------------------------------------------------------------------

private[core] object ExportChecks:
  private val Token = "^\\S+$".r

  /** A non-blank token without white space. */
  def token(path: String, s: String): Errs =
    if s == null || s.trim.isEmpty then nonBlank(path, s)
    else
      check(
        Token.matches(s),
        path,
        ValidationCode.MalformedValue,
        s"$path must not contain white space"
      )

  def tokens(path: String, v: Seq[String]): Errs =
    v.zipWithIndex.flatMap((s, i) => token(s"$path[$i]", s)).toVector

  def policy(p: Provenance): String = p.policyVersion.getOrElse("")

  def positive(path: String, n: Long): Errs =
    check(n >= 1, path, ValidationCode.OutOfRange, s"$path must be >= 1, was $n")

  def unitOpt(path: String, d: Option[Double]): Errs = d.fold(ok)(unitInterval(path, _))

  def nonBlankMap(path: String, m: Map[String, String]): Errs =
    m.toSeq.sortBy(_._1).flatMap((k, v) => nonBlank(path, k) ++ nonBlank(at(path, k), v)).toVector

  /** A strictly increasing (so distinct) sequence in ordinal order. */
  def strictlySorted(path: String, v: Seq[String]): Errs =
    check(
      v.sliding(2).forall {
        case Seq(x, y) => x.compareTo(y) < 0
        case _         => true
      },
      path,
      ValidationCode.Duplicate,
      s"$path must be distinct and in ordinal order"
    )

import ExportChecks.*

/**
 * One connected component of one window's coauthorship graph (Spark job 4).
 *
 * @param componentId
 *   [[ComponentId]]: `component:` + the smallest member researcher ID
 * @param componentSize
 *   number of member researchers (>= 1; a singleton has no coauthor edge in the window)
 */
@allowUnknownKeys(false)
final case class ComponentRecord(
    schemaVersion: String,
    componentId: String,
    window: YearWindow,
    componentSize: Long,
    provenance: Provenance
) extends Versioned

object ComponentRecord:
  given ReadWriter[ComponentRecord] = JsonSupport.versioned(RecordKind.Component, macroRW)

  given Validator[ComponentRecord] = (c, p) =>
    schema(p, RecordKind.Component, c.schemaVersion) ++
      provenance(p, c.provenance, c.schemaVersion, requirePolicy = true) ++
      id(at(p, "componentId"), c.componentId, ComponentId.validate) ++
      window(at(p, "window"), c.window) ++
      positive(at(p, "componentSize"), c.componentSize)

/**
 * The community of one researcher in one window (Spark job 6). Columns of the Spark
 * `communities/membership` table, without `windowName`.
 *
 * @param communityId
 *   [[CommunityId]]
 * @param communitySize
 *   number of members of the community (>= 1)
 */
@allowUnknownKeys(false)
final case class CommunityMembership(
    schemaVersion: String,
    researcherId: String,
    window: YearWindow,
    communityId: String,
    communitySize: Long,
    provenance: Provenance
) extends Versioned

object CommunityMembership:
  given ReadWriter[CommunityMembership] =
    JsonSupport.versioned(RecordKind.CommunityMembership, macroRW)

  given Validator[CommunityMembership] = (m, p) =>
    val anchorErrs = CommunityId.anchor(m.communityId).toOption.fold(ok) { a =>
      consistent(
        a.compareTo(m.researcherId) <= 0,
        at(p, "communityId"),
        s"community anchor '$a' must be the smallest member ID, but member '${m.researcherId}' " +
          "sorts before it"
      )
    }
    val singletonErrs =
      if m.communitySize == 1L && CommunityId.anchor(m.communityId).isRight then
        consistent(
          m.communityId == CommunityId.prefix + m.researcherId,
          at(p, "communityId"),
          "the community of a singleton is named after its only member"
        )
      else ok
    schema(p, RecordKind.CommunityMembership, m.schemaVersion) ++
      provenance(p, m.provenance, m.schemaVersion, requirePolicy = true) ++
      id(at(p, "researcherId"), m.researcherId, ResearcherId.validate) ++
      window(at(p, "window"), m.window) ++
      id(at(p, "communityId"), m.communityId, CommunityId.validate) ++
      positive(at(p, "communitySize"), m.communitySize) ++ anchorErrs ++ singletonErrs

/**
 * One community of one window (Spark job 6) with the method that produced it.
 *
 * @param communitySize
 *   number of members (>= 1)
 * @param internalEdges
 *   coauthor edges with both endpoints in the community; at most `size * (size - 1) / 2`
 * @param internalWeight
 *   their summed weight
 * @param degreeSum
 *   summed (unweighted) degree of the members: every internal edge counts twice and every
 *   cross-community edge once, so `degreeSum >= 2 * internalEdges`
 * @param weightedDegreeSum
 *   summed weighted degree of the members
 * @param algorithm
 *   method name, for example `weighted-label-propagation`
 * @param algorithmParameters
 *   the method's parameters as strings (for example `maxIterations`, `minChangeFraction`); keys and
 *   values non-blank. Values come from the run specification, never from this contract.
 * @param iterations
 *   rounds run (>= 1)
 * @param converged
 *   true only when the method stopped by its convergence rule, not by an iteration cap. A community
 *   of a non-converged run is still exported, with `converged = false`, so consumers can qualify
 *   claims about it.
 */
@allowUnknownKeys(false)
final case class CommunityRecord(
    schemaVersion: String,
    communityId: String,
    window: YearWindow,
    communitySize: Long,
    internalEdges: Long,
    internalWeight: Double,
    degreeSum: Long,
    weightedDegreeSum: Double,
    algorithm: String,
    algorithmParameters: Map[String, String],
    iterations: Int,
    converged: Boolean,
    provenance: Provenance
) extends Versioned

object CommunityRecord:
  given ReadWriter[CommunityRecord] = JsonSupport.versioned(RecordKind.Community, macroRW)

  given Validator[CommunityRecord] = (c, p) =>
    val maxInternal = BigInt(c.communitySize) * BigInt(c.communitySize - 1) / 2
    schema(p, RecordKind.Community, c.schemaVersion) ++
      provenance(p, c.provenance, c.schemaVersion, requirePolicy = true) ++
      id(at(p, "communityId"), c.communityId, CommunityId.validate) ++
      window(at(p, "window"), c.window) ++
      positive(at(p, "communitySize"), c.communitySize) ++
      nonNegative(at(p, "internalEdges"), c.internalEdges) ++
      finiteNonNegative(at(p, "internalWeight"), c.internalWeight) ++
      nonNegative(at(p, "degreeSum"), c.degreeSum) ++
      finiteNonNegative(at(p, "weightedDegreeSum"), c.weightedDegreeSum) ++
      consistent(
        c.communitySize < 1 || BigInt(c.internalEdges) <= maxInternal,
        at(p, "internalEdges"),
        s"internalEdges ${c.internalEdges} exceeds size * (size - 1) / 2 = $maxInternal"
      ) ++
      consistent(
        BigInt(c.degreeSum) >= BigInt(c.internalEdges) * 2,
        at(p, "degreeSum"),
        s"degreeSum ${c.degreeSum} must be at least 2 * internalEdges"
      ) ++
      consistent(
        c.internalEdges > 0 || c.internalWeight == 0.0,
        at(p, "internalWeight"),
        "internalWeight must be 0 without internal edges"
      ) ++
      nonBlank(at(p, "algorithm"), c.algorithm) ++
      nonBlankMap(at(p, "algorithmParameters"), c.algorithmParameters) ++
      check(
        c.iterations >= 1,
        at(p, "iterations"),
        ValidationCode.OutOfRange,
        s"iterations must be >= 1, was ${c.iterations}"
      )

/**
 * A coauthor edge whose endpoints are in different communities of its window (Spark job 6).
 * `researcherA < researcherB`; `communityA` and `communityB` are the communities of `researcherA`
 * and `researcherB` and differ. `edgeId` is the [[CoauthorEdgeId]] of the pair, window, and
 * `provenance.policyVersion`, so it names the window's [[CoauthorEdge]].
 */
@allowUnknownKeys(false)
final case class CrossCommunityEdge(
    schemaVersion: String,
    edgeId: String,
    researcherA: String,
    researcherB: String,
    window: YearWindow,
    communityA: String,
    communityB: String,
    weight: Double,
    provenance: Provenance
) extends Versioned

object CrossCommunityEdge:
  given ReadWriter[CrossCommunityEdge] =
    JsonSupport.versioned(RecordKind.CrossCommunityEdge, macroRW)

  given Validator[CrossCommunityEdge] = (e, p) =>
    schema(p, RecordKind.CrossCommunityEdge, e.schemaVersion) ++
      provenance(p, e.provenance, e.schemaVersion, requirePolicy = true) ++
      pair(p, "researcherA", "researcherB", e.researcherA, e.researcherB) ++
      window(at(p, "window"), e.window) ++
      id(at(p, "communityA"), e.communityA, CommunityId.validate) ++
      id(at(p, "communityB"), e.communityB, CommunityId.validate) ++
      consistent(
        e.communityA != e.communityB,
        at(p, "communityB"),
        "a cross-community edge joins two different communities"
      ) ++
      finiteNonNegative(at(p, "weight"), e.weight) ++
      id(at(p, "edgeId"), e.edgeId, CoauthorEdgeId.validate) ++
      derivedId(
        at(p, "edgeId"),
        e.edgeId,
        CoauthorEdgeId.derive(e.researcherA, e.researcherB, e.window, policy(e.provenance))
      )

/**
 * Community-relative bridge measures of one researcher in one window (Spark job 7), computed
 * exactly from the community membership. Coreness stays in [[ResearcherMetrics]].
 *
 * @param degree
 *   `k_i`: incident coauthor edges (distinct coauthors in the window)
 * @param weightedDegree
 *   `s_i`: their summed weight
 * @param crossCommunityDegree
 *   incident edges whose other endpoint is in another community (`<= degree`)
 * @param crossCommunityWeight
 *   their summed weight
 * @param distinctNeighbourCommunities
 *   distinct communities, other than the researcher's own, that contain a neighbour (`<=
 *   crossCommunityDegree`, and 0 exactly when `crossCommunityDegree` is 0)
 * @param participationCoefficient
 *   unweighted `P_i = 1 - sum over c of (k_ic / k_i)^2`, own community included, in `[0, 1]`;
 *   present exactly when `degree > 0`, and 0 when every neighbour is in the own community
 * @param weightedParticipationCoefficient
 *   the same with `s_ic / s_i`; present exactly when `weightedDegree > 0`. The two coefficients are
 *   separate fields and are never combined.
 */
@allowUnknownKeys(false)
final case class ResearcherBridge(
    schemaVersion: String,
    researcherId: String,
    window: YearWindow,
    communityId: String,
    degree: Long,
    weightedDegree: Double,
    crossCommunityDegree: Long,
    crossCommunityWeight: Double,
    distinctNeighbourCommunities: Long,
    participationCoefficient: Option[Double],
    weightedParticipationCoefficient: Option[Double],
    provenance: Provenance
) extends Versioned

object ResearcherBridge:
  given ReadWriter[ResearcherBridge] = JsonSupport.versioned(RecordKind.ResearcherBridge, macroRW)

  given Validator[ResearcherBridge] = (b, p) =>
    schema(p, RecordKind.ResearcherBridge, b.schemaVersion) ++
      provenance(p, b.provenance, b.schemaVersion, requirePolicy = true) ++
      id(at(p, "researcherId"), b.researcherId, ResearcherId.validate) ++
      window(at(p, "window"), b.window) ++
      id(at(p, "communityId"), b.communityId, CommunityId.validate) ++
      nonNegative(at(p, "degree"), b.degree) ++
      finiteNonNegative(at(p, "weightedDegree"), b.weightedDegree) ++
      nonNegative(at(p, "crossCommunityDegree"), b.crossCommunityDegree) ++
      finiteNonNegative(at(p, "crossCommunityWeight"), b.crossCommunityWeight) ++
      nonNegative(at(p, "distinctNeighbourCommunities"), b.distinctNeighbourCommunities) ++
      consistent(
        b.crossCommunityDegree <= b.degree,
        at(p, "crossCommunityDegree"),
        "crossCommunityDegree cannot exceed degree"
      ) ++
      consistent(
        b.distinctNeighbourCommunities <= b.crossCommunityDegree,
        at(p, "distinctNeighbourCommunities"),
        "distinctNeighbourCommunities cannot exceed crossCommunityDegree"
      ) ++
      consistent(
        (b.distinctNeighbourCommunities == 0L) == (b.crossCommunityDegree == 0L),
        at(p, "distinctNeighbourCommunities"),
        "distinctNeighbourCommunities is 0 exactly when crossCommunityDegree is 0"
      ) ++
      consistent(
        b.degree > 0L || (b.weightedDegree == 0.0 && b.crossCommunityWeight == 0.0),
        at(p, "weightedDegree"),
        "a researcher without edges has zero weighted and cross-community weight"
      ) ++
      unitOpt(at(p, "participationCoefficient"), b.participationCoefficient) ++
      unitOpt(at(p, "weightedParticipationCoefficient"), b.weightedParticipationCoefficient) ++
      consistent(
        b.participationCoefficient.isDefined == (b.degree > 0L),
        at(p, "participationCoefficient"),
        "participationCoefficient is present exactly when degree > 0"
      ) ++
      consistent(
        b.weightedParticipationCoefficient.isDefined == (b.weightedDegree > 0.0),
        at(p, "weightedParticipationCoefficient"),
        "weightedParticipationCoefficient is present exactly when weightedDegree > 0"
      ) ++
      consistent(
        b.crossCommunityDegree > 0L || b.participationCoefficient.forall(_ == 0.0),
        at(p, "participationCoefficient"),
        "participationCoefficient must be 0 when every neighbour is in the own community"
      )

/**
 * Result of one bounded shortest-path search for one directed pair in one window (Spark job 5).
 *
 * @param pathResultId
 *   [[PathResultId]] over source, target, window, `maxDepth`, `frontierCap`, and
 *   `provenance.policyVersion`
 * @param pairId
 *   label of the requested pair, for example a benchmark pair ID (`sampled-largest-component-000`)
 * @param selectionReason
 *   why the pair was evaluated, for example `SAMPLED_LARGEST_COMPONENT` or `CONFIGURED`
 * @param status
 *   see [[PathStatus]]
 * @param pathLength
 *   hops of the found path; present exactly when `status` is `FOUND`, in `[0, maxDepth]`, and 0
 *   exactly when source equals target
 * @param researcherIds
 *   the path's researchers in order, from source to target: `pathLength + 1` distinct IDs when
 *   found, empty otherwise
 * @param hopEdgeIds
 *   the [[CoauthorEdgeId]] of each hop in order: `pathLength` IDs when found, empty otherwise. Hop
 *   `i` (1-based) joins `researcherIds(i - 1)` and `researcherIds(i)`; see [[PathHopEvidence]].
 * @param searchDepth
 *   BFS depth reached, when a search ran (in `[0, maxDepth]`); absent when a pre-check decided the
 *   status
 * @param maxDepth
 *   hop bound of the search (>= 1); from the run specification
 * @param frontierCap
 *   frontier bound of the search (>= 1); from the run specification
 */
@allowUnknownKeys(false)
final case class PathResult(
    schemaVersion: String,
    pathResultId: String,
    pairId: String,
    selectionReason: String,
    sourceResearcherId: String,
    targetResearcherId: String,
    window: YearWindow,
    status: PathStatus,
    pathLength: Option[Int],
    researcherIds: Vector[String],
    hopEdgeIds: Vector[String],
    searchDepth: Option[Int],
    maxDepth: Int,
    frontierCap: Long,
    provenance: Provenance
) extends Versioned

object PathResult:
  given ReadWriter[PathResult] = JsonSupport.versioned(RecordKind.PathResult, macroRW)

  given Validator[PathResult] = (r, p) =>
    val self      = r.sourceResearcherId == r.targetResearcherId
    val shapeErrs = r.status match
      case PathStatus.Found =>
        r.pathLength match
          case None =>
            Vector(
              ValidationError(
                at(p, "pathLength"),
                ValidationCode.Inconsistent,
                "a FOUND path needs a pathLength"
              )
            )
          case Some(n) =>
            check(
              n >= 0 && n <= r.maxDepth,
              at(p, "pathLength"),
              ValidationCode.OutOfRange,
              s"pathLength must be in [0, maxDepth = ${r.maxDepth}], was $n"
            ) ++
              consistent(
                (n == 0) == self,
                at(p, "pathLength"),
                "pathLength is 0 exactly when source equals target"
              ) ++
              consistent(
                r.researcherIds.size == n + 1,
                at(p, "researcherIds"),
                s"a path of length $n lists ${n + 1} researchers, not ${r.researcherIds.size}"
              ) ++
              consistent(
                r.hopEdgeIds.size == n,
                at(p, "hopEdgeIds"),
                s"a path of length $n has $n hop edges, not ${r.hopEdgeIds.size}"
              ) ++
              consistent(
                r.researcherIds.headOption.contains(r.sourceResearcherId) &&
                  r.researcherIds.lastOption.contains(r.targetResearcherId),
                at(p, "researcherIds"),
                "the path must start at the source and end at the target"
              ) ++
              distinct(at(p, "researcherIds"), r.researcherIds)
      case other =>
        consistent(
          r.pathLength.isEmpty,
          at(p, "pathLength"),
          s"pathLength must be absent for ${other.wire}"
        ) ++
          consistent(
            r.researcherIds.isEmpty && r.hopEdgeIds.isEmpty,
            at(p, "researcherIds"),
            s"a ${other.wire} result lists no path"
          ) ++
          check(
            !self,
            at(p, "targetResearcherId"),
            ValidationCode.SelfPair,
            s"a self-pair is always FOUND with length 0, never ${other.wire}"
          )
    schema(p, RecordKind.PathResult, r.schemaVersion) ++
      provenance(p, r.provenance, r.schemaVersion, requirePolicy = true) ++
      nonBlank(at(p, "pairId"), r.pairId) ++
      nonBlank(at(p, "selectionReason"), r.selectionReason) ++
      id(at(p, "sourceResearcherId"), r.sourceResearcherId, ResearcherId.validate) ++
      id(at(p, "targetResearcherId"), r.targetResearcherId, ResearcherId.validate) ++
      window(at(p, "window"), r.window) ++
      check(
        r.maxDepth >= 1,
        at(p, "maxDepth"),
        ValidationCode.OutOfRange,
        s"maxDepth must be >= 1, was ${r.maxDepth}"
      ) ++
      positive(at(p, "frontierCap"), r.frontierCap) ++
      r.searchDepth.fold(ok)(d =>
        check(
          d >= 0 && d <= r.maxDepth,
          at(p, "searchDepth"),
          ValidationCode.OutOfRange,
          s"searchDepth must be in [0, maxDepth], was $d"
        )
      ) ++
      ids(at(p, "researcherIds"), r.researcherIds, ResearcherId.validate) ++
      ids(at(p, "hopEdgeIds"), r.hopEdgeIds, CoauthorEdgeId.validate) ++ shapeErrs ++
      id(at(p, "pathResultId"), r.pathResultId, PathResultId.validate) ++
      derivedId(
        at(p, "pathResultId"),
        r.pathResultId,
        PathResultId.derive(
          r.sourceResearcherId,
          r.targetResearcherId,
          r.window,
          r.maxDepth,
          r.frontierCap,
          policy(r.provenance)
        )
      )

/**
 * Evidence of one hop of a found path (Spark job 5 `paths/path-hops`).
 *
 * @param pathResultId
 *   the [[PathResult]] the hop belongs to
 * @param hopIndex
 *   1-based: hop `i` joins `researcherIds(i - 1)` (`fromResearcherId`) and `researcherIds(i)`
 *   (`toResearcherId`) of the result
 * @param edgeId
 *   the [[CoauthorEdgeId]] of the hop's unordered pair, the window, and `provenance.policyVersion`
 * @param jointPublicationCount
 *   the edge's joint publications (>= 1)
 * @param supportingWorkIds
 *   the edge's representative work IDs (non-empty, at most `jointPublicationCount`)
 * @param pairWorkPointer
 *   pointer to the full supporting-work list of the pair (the edge's `provenance.sourceRecordId`)
 */
@allowUnknownKeys(false)
final case class PathHopEvidence(
    schemaVersion: String,
    pathResultId: String,
    hopIndex: Int,
    fromResearcherId: String,
    toResearcherId: String,
    window: YearWindow,
    edgeId: String,
    jointPublicationCount: Long,
    supportingWorkIds: Vector[String],
    pairWorkPointer: String,
    provenance: Provenance
) extends Versioned

object PathHopEvidence:
  given ReadWriter[PathHopEvidence] = JsonSupport.versioned(RecordKind.PathHop, macroRW)

  given Validator[PathHopEvidence] = (h, p) =>
    schema(p, RecordKind.PathHop, h.schemaVersion) ++
      provenance(p, h.provenance, h.schemaVersion, requirePolicy = true) ++
      id(at(p, "pathResultId"), h.pathResultId, PathResultId.validate) ++
      check(
        h.hopIndex >= 1,
        at(p, "hopIndex"),
        ValidationCode.OutOfRange,
        s"hopIndex is 1-based, was ${h.hopIndex}"
      ) ++
      id(at(p, "fromResearcherId"), h.fromResearcherId, ResearcherId.validate) ++
      id(at(p, "toResearcherId"), h.toResearcherId, ResearcherId.validate) ++
      check(
        h.fromResearcherId != h.toResearcherId,
        at(p, "toResearcherId"),
        ValidationCode.SelfPair,
        "a hop joins two different researchers"
      ) ++
      window(at(p, "window"), h.window) ++
      positive(at(p, "jointPublicationCount"), h.jointPublicationCount) ++
      nonEmpty(at(p, "supportingWorkIds"), h.supportingWorkIds) ++
      ids(at(p, "supportingWorkIds"), h.supportingWorkIds, WorkId.validate) ++
      distinct(at(p, "supportingWorkIds"), h.supportingWorkIds) ++
      consistent(
        h.supportingWorkIds.size <= h.jointPublicationCount,
        at(p, "supportingWorkIds"),
        "more supporting works than joint publications"
      ) ++
      nonBlank(at(p, "pairWorkPointer"), h.pairWorkPointer) ++
      id(at(p, "edgeId"), h.edgeId, CoauthorEdgeId.validate) ++
      (if h.fromResearcherId == h.toResearcherId then ok
       else
         derivedId(
           at(p, "edgeId"),
           h.edgeId,
           CoauthorEdgeId
             .derive(h.fromResearcherId, h.toResearcherId, h.window, policy(h.provenance))
         ))

/**
 * Cross-record check of one [[PathResult]] against its [[PathHopEvidence]] rows. Each record is
 * validated on its own by its validator; this checks that they agree: a `FOUND` result of length
 * `n` has exactly the hops `1..n`, each in the result's window, whose endpoints follow
 * `researcherIds` and whose edge IDs follow `hopEdgeIds`; any other result has no hops. Hops of
 * other results are reported, not ignored.
 */
object PathEvidence:
  def errors(result: PathResult, hops: Seq[PathHopEvidence]): Vector[ValidationError] =
    val n       = if result.status == PathStatus.Found then result.pathLength.getOrElse(0) else 0
    val sorted  = hops.sortBy(_.hopIndex).toVector
    val foreign = sorted.zipWithIndex.flatMap { (h, i) =>
      consistent(
        h.pathResultId == result.pathResultId,
        s"hops[$i].pathResultId",
        s"hop belongs to '${h.pathResultId}', not '${result.pathResultId}'"
      ) ++
        consistent(h.window == result.window, s"hops[$i].window", "hop window differs from result")
    }
    val countErr = consistent(
      sorted.map(_.hopIndex) == (1 to n).toVector,
      "hops",
      s"a path of length $n needs hops 1..$n, found indices ${sorted.map(_.hopIndex).mkString(",")}"
    )
    val chainErrs =
      if countErr.nonEmpty || result.researcherIds.size != n + 1 || result.hopEdgeIds.size != n
      then ok
      else
        sorted.zipWithIndex.flatMap { (h, i) =>
          consistent(
            h.fromResearcherId == result.researcherIds(i) &&
              h.toResearcherId == result.researcherIds(i + 1),
            s"hops[$i]",
            s"hop ${h.hopIndex} must join '${result.researcherIds(i)}' and " +
              s"'${result.researcherIds(i + 1)}'"
          ) ++
            consistent(
              h.edgeId == result.hopEdgeIds(i),
              s"hops[$i].edgeId",
              s"hop ${h.hopIndex} edge must be '${result.hopEdgeIds(i)}'"
            )
        }
    foreign ++ countErr ++ chainErrs

/**
 * Rendered text about one subject, for later embedding (S3 Vectors) and retrieval as semantic
 * context.
 *
 * @param summaryId
 *   [[SemanticSummaryId]] over kind, subject IDs, window, and template version
 * @param subjectIds
 *   per [[SummaryKind]]
 * @param window
 *   required for kinds with `requiresWindow`; optional for `WORK` and `TOPIC`
 * @param templateVersion
 *   version token `<family>-v<n>` of the rendering template (see [[PolicyVersion.validateToken]])
 * @param text
 *   the rendered text: non-blank and at most [[SemanticSummary.MaxTextCodePoints]] Unicode code
 *   points. Retrieved text is untrusted data, never instructions.
 * @param contentHash
 *   `StableHash.contentHash(text)`; `provenance.contentHash` must hold the same value
 * @param evidenceIds
 *   the IDs the text was rendered from (record IDs, coauthor edge IDs, path result IDs, metric row
 *   keys such as `researcher-metrics/<window>/<researcher>`): non-empty, distinct, no white space
 *
 * '''No free-form numeric claims.''' Every number in `text` must be copied from a field of a record
 * named in `evidenceIds`; the template renders numbers only from those fields. The contract cannot
 * check this (it does not see the evidence records), so it is enforced by the producer's tests,
 * which render each template from fixture records and assert that every number in the text appears
 * in a cited record. Deterministic graph facts are never taken from this text: consumers answer
 * them from the graph and metric stores.
 */
@allowUnknownKeys(false)
final case class SemanticSummary(
    schemaVersion: String,
    summaryId: String,
    summaryKind: SummaryKind,
    subjectIds: Vector[String],
    window: Option[YearWindow],
    templateVersion: String,
    text: String,
    contentHash: String,
    evidenceIds: Vector[String],
    provenance: Provenance
) extends Versioned

object SemanticSummary:
  /**
   * Contract limit on `text`, in Unicode code points (a surrogate pair counts once): 4096. It is a
   * validation limit, not an operating value, sized well below the input limit of common embedding
   * models. A producer that needs a tighter bound applies its configured value with [[checkText]].
   */
  val MaxTextCodePoints: Int = 4096

  given ReadWriter[SemanticSummary] = JsonSupport.versioned(RecordKind.SemanticSummary, macroRW)

  /** The text bound under a caller-supplied (configured) maximum, at most [[MaxTextCodePoints]]. */
  def checkText(s: SemanticSummary, maxCodePoints: Int): Vector[ValidationError] =
    excerptBound("text", Option(s.text), math.min(maxCodePoints, MaxTextCodePoints))

  private def subjectErrs(s: SemanticSummary, p: String): Errs =
    val path                                                       = at(p, "subjectIds")
    def exactly(n: Int, v: String => Either[String, String]): Errs =
      check(
        s.subjectIds.size == n,
        path,
        ValidationCode.Inconsistent,
        s"a ${s.summaryKind.wire} summary has exactly $n subject ID(s), not ${s.subjectIds.size}"
      ) ++ ids(path, s.subjectIds, v)
    s.summaryKind match
      case SummaryKind.ResearcherProfile => exactly(1, ResearcherId.validate)
      case SummaryKind.Community         => exactly(1, CommunityId.validate)
      case SummaryKind.CollaborationPath =>
        exactly(2, ResearcherId.validate) ++
          check(
            s.subjectIds.distinct.size == s.subjectIds.size,
            path,
            ValidationCode.SelfPair,
            "a collaboration path summary names two different researchers"
          )
      case SummaryKind.Work  => exactly(1, WorkId.validate)
      case SummaryKind.Topic => exactly(1, NamespacedId.validate)

  given Validator[SemanticSummary] = (s, p) =>
    val textErrs =
      if s.text == null || s.text.trim.isEmpty then nonBlank(at(p, "text"), s.text)
      else
        excerptBound(at(p, "text"), Some(s.text), MaxTextCodePoints) ++
          check(
            s.contentHash == StableHash.contentHash(s.text),
            at(p, "contentHash"),
            ValidationCode.ContentHashMismatch,
            "contentHash must be the SHA-256 of text"
          )
    val templateErrs =
      if s.templateVersion == null || s.templateVersion.trim.isEmpty then
        nonBlank(at(p, "templateVersion"), s.templateVersion)
      else
        PolicyVersion
          .validateToken(s.templateVersion)
          .fold(
            msg =>
              Vector(ValidationError(at(p, "templateVersion"), ValidationCode.MalformedValue, msg)),
            _ => ok
          )
    val nullInput = s.subjectIds.contains(null) || s.templateVersion == null
    schema(p, RecordKind.SemanticSummary, s.schemaVersion) ++
      provenance(p, s.provenance, s.schemaVersion, requirePolicy = true, requireHash = true) ++
      subjectErrs(s, p) ++
      (if s.summaryKind.requiresWindow then
         check(
           s.window.isDefined,
           at(p, "window"),
           ValidationCode.Inconsistent,
           s"a ${s.summaryKind.wire} summary needs a window"
         )
       else ok) ++
      s.window.fold(ok)(window(at(p, "window"), _)) ++
      templateErrs ++ textErrs ++
      check(
        StableHash.isContentHash(s.contentHash),
        at(p, "contentHash"),
        ValidationCode.MalformedHash,
        s"contentHash must be sha256:<64 lower-case hex>, was '${s.contentHash}'"
      ) ++
      consistent(
        s.provenance.contentHash.forall(_ == s.contentHash),
        at(p, "provenance.contentHash"),
        "provenance.contentHash must equal contentHash"
      ) ++
      nonEmpty(at(p, "evidenceIds"), s.evidenceIds) ++
      tokens(at(p, "evidenceIds"), s.evidenceIds) ++
      distinct(at(p, "evidenceIds"), s.evidenceIds) ++
      id(at(p, "summaryId"), s.summaryId, SemanticSummaryId.validate) ++
      (if nullInput then ok
       else
         derivedId(
           at(p, "summaryId"),
           s.summaryId,
           Right(SemanticSummaryId.derive(s.summaryKind, s.subjectIds, s.window, s.templateVersion))
         ))

/** One source record of a [[CanonicalWork]]. */
@allowUnknownKeys(false)
final case class WorkSourceRef(source: SourceType, sourceRecordId: String)

object WorkSourceRef:
  given ReadWriter[WorkSourceRef] = macroRW

/**
 * A resolved work: the cluster of source work records that entity resolution accepted as one work
 * (Spark job 1, `canonical-work-v1`).
 *
 * @param workId
 *   the canonical work ID, chosen from `memberWorkIds` by [[WorkId]] precedence: the smallest
 *   `doi:` ID, else the smallest `arxiv:`, else the smallest source-native ID
 *   ([[CanonicalWork.preferred]])
 * @param title
 *   title of the representative source record; `provenance.contentHash` is its SHA-256
 * @param year
 *   earliest year of the member records (`yearConflict` marks members that disagree)
 * @param doi
 *   the representative's normalized DOI; when present, `doi:<doi>` is a member work ID
 * @param arxivId
 *   the representative's normalized arXiv ID; when present and `doi` is absent, `arxiv:<id>` is a
 *   member work ID
 * @param memberWorkIds
 *   the cluster's work IDs, distinct and in ordinal order; contains `workId`
 * @param sourceRecords
 *   the cluster's source records, distinct and sorted by `(source wire string, sourceRecordId)`;
 *   `provenance.sourceDataset` and `provenance.sourceRecordId` name the representative among them
 * @param sourceRecordCount
 *   `sourceRecords.size`
 */
@allowUnknownKeys(false)
final case class CanonicalWork(
    schemaVersion: String,
    workId: String,
    title: String,
    normalizedTitle: String,
    year: Option[Int],
    venueId: Option[String],
    doi: Option[String],
    arxivId: Option[String],
    memberWorkIds: Vector[String],
    sourceRecords: Vector[WorkSourceRef],
    sourceRecordCount: Int,
    yearConflict: Boolean,
    provenance: Provenance
) extends Versioned

object CanonicalWork:
  given ReadWriter[CanonicalWork] = JsonSupport.versioned(RecordKind.CanonicalWork, macroRW)

  private def rank(id: String): Int =
    if id.startsWith("doi:") then 0 else if id.startsWith("arxiv:") then 1 else 2

  /** The canonical work ID of a cluster under [[WorkId]] precedence. */
  def preferred(memberWorkIds: Seq[String]): Option[String] =
    memberWorkIds.minByOption(id => (rank(id), id))

  given Validator[CanonicalWork] = (w, p) =>
    val refKeys   = w.sourceRecords.map(r => s"${r.source.wire}\u0000${r.sourceRecordId}")
    val refSorted = w.sourceRecords
      .map(r => (r.source.wire, r.sourceRecordId))
      .sliding(2)
      .forall {
        case Seq((s1, i1), (s2, i2)) => s1.compareTo(s2) < 0 || (s1 == s2 && i1.compareTo(i2) < 0)
        case _                       => true
      }
    val hashErrs =
      if w.title == null then ok
      else
        w.provenance.contentHash.fold(ok)(h =>
          check(
            h == StableHash.contentHash(w.title),
            at(p, "provenance.contentHash"),
            ValidationCode.ContentHashMismatch,
            "provenance.contentHash must be the SHA-256 of title"
          )
        )
    schema(p, RecordKind.CanonicalWork, w.schemaVersion) ++
      provenance(p, w.provenance, w.schemaVersion, requirePolicy = true, requireHash = true) ++
      hashErrs ++
      id(at(p, "workId"), w.workId, WorkId.validate) ++
      nonBlank(at(p, "title"), w.title) ++
      nonBlank(at(p, "normalizedTitle"), w.normalizedTitle) ++
      w.year.fold(ok)(y =>
        check(y >= 0, at(p, "year"), ValidationCode.OutOfRange, s"year must be >= 0, was $y")
      ) ++
      w.venueId.fold(ok)(id(at(p, "venueId"), _, NamespacedId.validate)) ++
      w.doi.fold(ok)(d =>
        consistent(Doi.normalize(d) == Right(d), at(p, "doi"), s"doi '$d' is not normalized") ++
          consistent(
            w.memberWorkIds.contains(s"doi:$d"),
            at(p, "doi"),
            s"doi:$d must be a member work ID"
          )
      ) ++
      w.arxivId.fold(ok)(a =>
        consistent(
          ArxivId.normalize(a) == Right(a),
          at(p, "arxivId"),
          s"arxivId '$a' not normalized"
        ) ++
          consistent(
            w.doi.isDefined || w.memberWorkIds.contains(s"arxiv:$a"),
            at(p, "arxivId"),
            s"arxiv:$a must be a member work ID"
          )
      ) ++
      nonEmpty(at(p, "memberWorkIds"), w.memberWorkIds) ++
      ids(at(p, "memberWorkIds"), w.memberWorkIds, WorkId.validate) ++
      strictlySorted(at(p, "memberWorkIds"), w.memberWorkIds) ++
      consistent(
        w.memberWorkIds.isEmpty || preferred(w.memberWorkIds).contains(w.workId),
        at(p, "workId"),
        s"workId must be the preferred member work ID ${preferred(w.memberWorkIds).getOrElse("")}"
      ) ++
      nonEmpty(at(p, "sourceRecords"), w.sourceRecords) ++
      w.sourceRecords.zipWithIndex.flatMap((r, i) =>
        nonBlank(at(p, s"sourceRecords[$i].sourceRecordId"), r.sourceRecordId)
      ) ++
      check(
        refSorted,
        at(p, "sourceRecords"),
        ValidationCode.Duplicate,
        "sourceRecords must be distinct and sorted by (source, sourceRecordId)"
      ) ++
      consistent(
        w.sourceRecordCount == w.sourceRecords.size,
        at(p, "sourceRecordCount"),
        s"sourceRecordCount ${w.sourceRecordCount} must equal sourceRecords size " +
          w.sourceRecords.size
      ) ++
      consistent(
        refKeys.contains(s"${w.provenance.sourceDataset.wire}\u0000${w.provenance.sourceRecordId}"),
        at(p, "provenance.sourceRecordId"),
        "provenance must name the representative, one of sourceRecords"
      )
