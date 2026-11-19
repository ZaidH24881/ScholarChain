package scholarchain.storage

import scholarchain.core.*

// ---------------------------------------------------------------------------------------------
// Bounded graph neighbourhood (Phase 10, work order 05; review-04 major M2). The breadth-first
// walk that `GraphService.expand` ran in services now lives here, behind the storage port
// [[NeighbourhoodReads]], with the same ordering, de-duplication, and budget and truncation
// accounting. Each hop is one `bounded-neighbourhood` template query (parameterized, run-scoped,
// window-filtered, cut to the per-node fanout); every bound is a caller argument that services
// takes from configuration, and storage refuses an argument outside its own configured range with
// `StorageError.OutOfBounds` before any read.
// ---------------------------------------------------------------------------------------------

/**
 * A bounded neighbourhood request. Every bound comes from the caller (services takes them from
 * configuration) and is validated against [[NeighbourhoodLimits]].
 *
 * @param nodeId
 *   the start researcher (a core researcher ID)
 * @param window
 *   the year window of every coauthor edge and work
 * @param depth
 *   the number of hops, in `[1, retrieval.max-path-depth]`
 * @param edgeTypes
 *   the edge types to follow, a non-empty subset of [[NeighbourhoodEdgeTypes.Allowed]]
 * @param fanout
 *   the most coauthor links and the most works read per visited node, in `[1,
 *   min(retrieval.graph-limit, retrieval.max-lookups-per-call)]` (each link's evidence record is
 *   one point read)
 * @param resultLimit
 *   the most items returned, in `[1, retrieval.graph-limit]`
 * @param lookupLimit
 *   the lookup budget, in `[1, retrieval.max-lookups-per-call]`: the start-node read costs 1 and
 *   each visited node one per selected edge type
 */
final case class NeighbourhoodRequest(
    nodeId: String,
    window: YearWindow,
    depth: Int,
    edgeTypes: Set[EdgeType],
    fanout: Int,
    resultLimit: Int,
    lookupLimit: Int
)

/** The upper bounds a [[NeighbourhoodReads]] implementation accepts (from its configuration). */
final case class NeighbourhoodLimits(
    maxDepth: Int,
    maxFanout: Int,
    maxResults: Int,
    maxLookups: Int
)

/** One item of a neighbourhood: an edge from `fromId`, found at hop `depth`, and its far node. */
enum NeighbourhoodItem:
  /** A `COAUTHORED_WITH` edge with its coauthor-edge evidence record. */
  case Coauthor(depth: Int, fromId: String, link: CoauthorLink, evidence: CoauthorEdge)

  /** An `AUTHORED` edge to a work of the window. */
  case Authored(depth: Int, fromId: String, work: WorkNode)

  def depth: Int
  def fromId: String

  def edgeType: EdgeType = this match
    case _: Coauthor => EdgeType.CoauthoredWith
    case _: Authored => EdgeType.Authored

  def toId: String = this match
    case c: Coauthor => c.link.researcherId
    case a: Authored => a.work.workId

/**
 * The neighbourhood of `nodeId`, in a deterministic order: by depth; within a depth by source node
 * (ascending); within a source, coauthor items by (researcher ID, graph edge ID) and then works by
 * work ID. Each undirected coauthor edge appears once, at its first discovery; each researcher is
 * expanded at most once. `truncated` is true when the result cap, the lookup budget, or a node's
 * fanout cut the result. `lookups` is the budget spent.
 */
final case class Neighbourhood(
    nodeId: String,
    items: Vector[NeighbourhoodItem],
    truncated: Boolean,
    lookups: Int
):
  /** The distinct far nodes of the items, in item order. */
  def nodeIds: Vector[String] = items.map(_.toId).distinct

/** One hop from a researcher as the store returns it: links with evidence, and works. */
final case class NeighbourhoodHop(links: Vector[EvidencedLink], works: Vector[WorkNode])

/**
 * The bounded neighbourhood read. `Right(None)` when the start node does not exist in the active
 * run; `Left(StorageError.OutOfBounds)` when an argument is outside [[NeighbourhoodLimits]]. Never
 * throws.
 */
trait NeighbourhoodReads:
  def neighbourhood(request: NeighbourhoodRequest): Either[StorageError, Option[Neighbourhood]]

object Neighbourhoods:
  private def within(name: String, v: Int, max: Int): Either[StorageError, Int] =
    Either.cond(
      v >= 1 && v <= max,
      v,
      StorageError.OutOfBounds(name, s"must be in [1, $max], was $v")
    )

  /** The request when every argument is inside `limits`, else the first violation. */
  def validate(
      r: NeighbourhoodRequest,
      limits: NeighbourhoodLimits
  ): Either[StorageError, NeighbourhoodRequest] =
    for
      req <- Option(r).toRight(StorageError.Invalid("a neighbourhood request is required"))
      _   <- Option(req.nodeId)
        .toRight("researcher ID is missing")
        .flatMap(ResearcherId.validate)
        .left
        .map(m => StorageError.Invalid(s"nodeId: $m"))
      _ <- Option(req.window)
        .toRight("window is missing")
        .flatMap(w => WindowKey.windowError(w).toLeft(w))
        .left
        .map(m => StorageError.Invalid(s"window: $m"))
      _ <- within("depth", req.depth, limits.maxDepth)
      _ <- Either.cond(
        Option(req.edgeTypes).exists(ts =>
          ts.nonEmpty && ts.forall(NeighbourhoodEdgeTypes.Allowed.contains)
        ),
        (),
        StorageError.OutOfBounds(
          "edgeTypes",
          s"must be a non-empty subset of ${NeighbourhoodEdgeTypes.Allowed.map(_.wire).mkString(", ")}"
        )
      )
      _ <- within("fanout", req.fanout, limits.maxFanout)
      _ <- within("resultLimit", req.resultLimit, limits.maxResults)
      _ <- within("lookupLimit", req.lookupLimit, limits.maxLookups)
    yield req

  /**
   * The breadth-first walk of a validated request. `exists` reads the start node (1 lookup);
   * `hop(id)` reads one node's hop (one lookup per selected edge type). Semantics, carried over
   * from `GraphService.expand`:
   *   - levels 1 to `depth`; each level visits its frontier in ascending ID order;
   *   - a visit keeps the coauthor links whose graph edge was not seen before (sorted by researcher
   *     ID, then graph edge ID) and every work (sorted by work ID); their far researchers not seen
   *     before form the next frontier;
   *   - the result is cut at `resultLimit` items;
   *   - `truncated` is set when the result cap cut items, when the cap or the budget is reached
   *     with nodes left to visit, or when a visit returned `fanout` links or works (more may
   *     exist).
   *
   * One change (a defect of `expand`): a visit is made only when its whole cost fits the remaining
   * budget, so `lookups` never exceeds `lookupLimit` (before, a visit could start one lookup below
   * the budget and spend two).
   */
  def walk(
      r: NeighbourhoodRequest,
      exists: String => Either[StorageError, Boolean],
      hop: String => Either[StorageError, NeighbourhoodHop]
  ): Either[StorageError, Option[Neighbourhood]] =
    final case class Acc(
        items: Vector[NeighbourhoodItem],
        seenEdges: Set[String],
        seenNodes: Set[String],
        lookups: Int,
        cut: Boolean
    )
    val coauthors = r.edgeTypes.contains(EdgeType.CoauthoredWith)
    val authored  = r.edgeTypes.contains(EdgeType.Authored)
    val cost      = (if coauthors then 1 else 0) + (if authored then 1 else 0)

    def full(a: Acc): Boolean =
      a.items.size >= r.resultLimit || a.lookups >= r.lookupLimit

    def visit(depth: Int)(
        acc: Either[StorageError, (Acc, Vector[String])],
        from: String
    ): Either[StorageError, (Acc, Vector[String])] =
      acc.flatMap { (a, next) =>
        if full(a) || a.lookups + cost > r.lookupLimit then Right((a.copy(cut = true), next))
        else
          hop(from).map { h =>
            val links = if coauthors then h.links else Vector.empty
            val works = if authored then h.works else Vector.empty
            val ls    = links.sortBy(l => (l.link.researcherId, l.link.graphEdgeId))
            val fresh = ls.filterNot(l => a.seenEdges(l.link.graphEdgeId))
            val ws    = works.sortBy(_.workId)
            val items =
              fresh.map(l => NeighbourhoodItem.Coauthor(depth, from, l.link, l.evidence)) ++
                ws.map(NeighbourhoodItem.Authored(depth, from, _))
            val room    = r.resultLimit - a.items.size
            val newNode = fresh.map(_.link.researcherId).filterNot(a.seenNodes).distinct
            val cut     =
              a.cut || items.size > room || links.size >= r.fanout || works.size >= r.fanout
            val acc2 = Acc(
              a.items ++ items.take(room),
              a.seenEdges ++ fresh.map(_.link.graphEdgeId),
              a.seenNodes ++ newNode,
              a.lookups + cost,
              cut
            )
            (acc2, next ++ newNode)
          }
      }

    @scala.annotation.tailrec
    def level(d: Int, frontier: Vector[String], a: Acc): Either[StorageError, Acc] =
      if frontier.isEmpty || d > r.depth then Right(a)
      else if full(a) then Right(a.copy(cut = true))
      else
        val start: Either[StorageError, (Acc, Vector[String])] = Right((a, Vector.empty))
        frontier.sorted.foldLeft(start)(visit(d)) match
          case Left(e)          => Left(e)
          case Right((a2, nxt)) => level(d + 1, nxt.distinct, a2)

    exists(r.nodeId).flatMap {
      case false => Right(None)
      case true  =>
        level(1, Vector(r.nodeId), Acc(Vector.empty, Set.empty, Set(r.nodeId), 1, false))
          .map(a => Some(Neighbourhood(r.nodeId, a.items, a.cut, a.lookups)))
    }

  /**
   * The evidence of a hop's links: every link must have a coauthor-edge record whose endpoints are
   * the link's endpoints and whose window is the link's window (every `COAUTHORED_WITH` edge traces
   * to its supporting work evidence).
   */
  def evidenced(
      from: String,
      links: Vector[CoauthorLink],
      records: Map[String, CoauthorEdge]
  ): Either[StorageError, Vector[EvidencedLink]] =
    links.foldLeft[Either[StorageError, Vector[EvidencedLink]]](Right(Vector.empty)) { (acc, l) =>
      acc.flatMap(v =>
        records.get(l.coauthorEdgeId) match
          case None =>
            Left(StorageError.Invalid(s"edge ${l.graphEdgeId} has no coauthor-edge record"))
          case Some(e)
              if Set(e.researcherA, e.researcherB) != Set(from, l.researcherId) ||
                e.window != l.window =>
            Left(
              StorageError.Invalid(
                s"coauthor-edge ${e.edgeId} disagrees with edge ${l.graphEdgeId}"
              )
            )
          case Some(e) => Right(v :+ EvidencedLink(l, e))
      )
    }
