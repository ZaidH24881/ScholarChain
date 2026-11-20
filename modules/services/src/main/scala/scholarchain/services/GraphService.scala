package scholarchain.services

import java.nio.charset.StandardCharsets
import java.util.Base64
import scala.util.control.NonFatal
import scholarchain.core.{EdgeType, ResearcherId, StableHash, YearWindow}
import scholarchain.core.config.GraphServiceConfig
import scholarchain.rag.runtime.RuntimeReads
import scholarchain.storage.{
  CoauthorLink,
  Neighbourhood,
  NeighbourhoodItem,
  NeighbourhoodReads,
  NeighbourhoodRequest,
  StorageError,
  WorkNode
}

// ---------------------------------------------------------------------------------------------
// GET /v1/graph/nodes/{nodeId} and /neighbors. The node and the active graph run come from the
// rag `RuntimeReads` port; the neighborhood is the storage `NeighbourhoodReads` read (the bounded
// walk, its order, de-duplication, and truncation live in storage). This service keeps only
// parsing, bounds validation, the cursor, the guard, and response mapping. The neighborhood is
// bounded in depth (`services.graph.max-depth`), edge types (`services.graph.allowed-edge-types`),
// page size (`services.graph.max-page-size`), total results (`retrieval.graph-limit`), point reads
// per request (`retrieval.max-lookups-per-call`), and time (`services.graph.timeout-ms`, enforced
// by the graph port's guard). Pages are cut from the storage order with an opaque cursor that
// names the offset and a hash of the request and the active graph run, so a cursor of another
// request or of an earlier run is refused.
//
// Phase 11 rulings 3 and 4: the routes serve only the agreed COMPLETE run. The neighbourhood
// resolves the run through `RuntimeReads.servingRun`, and every storage read is scoped to a
// COMPLETE run; a fail-closed storage error (`NO_ACTIVE_RUN`, `RUN_NOT_COMPLETE`,
// `RUN_MISMATCH`) becomes 503 with that code (`DownstreamError.of`), never partial data.
// ---------------------------------------------------------------------------------------------

final case class NeighborQuery(
    nodeId: String,
    windowName: String,
    window: YearWindow,
    depth: Int,
    edgeTypes: Vector[EdgeType],
    pageSize: Int,
    offset: Int,
    cursorHash: Option[String]
)

// The bounds of one neighborhood expansion, from configuration.
final case class GraphBounds(
    service: GraphServiceConfig,
    fanout: Int,
    resultLimit: Int,
    lookupLimit: Int
)

final class GraphService(
    reads: RuntimeReads,
    hoods: NeighbourhoodReads,
    guard: Guard,
    bounds: GraphBounds,
    windows: Vector[(String, YearWindow)],
    defaultWindow: String
):
  private val cfg = bounds.service

  private def bad(code: ErrorCode, msg: String, param: String, extra: (String, ujson.Value)*) =
    ApiError(code, msg, Some(ujson.Obj.from(("parameter" -> ujson.Str(param)) +: extra.toVector)))

  private def intParam(r: ApiRequest, name: String, default: Int, lo: Int, hi: Int) =
    r.param(name) match
      case None    => Right(default)
      case Some(s) =>
        s.trim.toIntOption match
          case None    => Left(bad(ErrorCode.InvalidParameter, s"$name must be an integer", name))
          case Some(v) =>
            val range = Vector("min" -> ujson.Num(lo), "max" -> ujson.Num(hi))
            Either.cond(
              v >= lo && v <= hi,
              v,
              bad(ErrorCode.BoundExceeded, s"$name is out of bounds", name, range*)
            )

  private def windowOf(r: ApiRequest): Either[ApiError, (String, YearWindow)] =
    val name = r.param("window").getOrElse(defaultWindow)
    windows
      .find(_._1 == name)
      .toRight(bad(ErrorCode.InvalidParameter, "window is not a configured window", "window"))

  private def edgeTypesOf(r: ApiRequest): Either[ApiError, Vector[EdgeType]] =
    r.param("edgeTypes") match
      case None    => Right(cfg.allowedEdgeTypes)
      case Some(s) =>
        val names = s.split(',').toVector.map(_.trim).filter(_.nonEmpty).distinct
        val known = names.map(n => EdgeType.fromWire(n).toOption)
        if names.isEmpty || known.exists(_.isEmpty) then
          Left(bad(ErrorCode.InvalidParameter, "unknown edge type", "edgeTypes"))
        else
          val ts      = known.flatten
          val allowed = ujson.Arr.from(cfg.allowedEdgeTypes.map(t => ujson.Str(t.wire)))
          val ok      = ts.forall(cfg.allowedEdgeTypes.contains)
          Either.cond(
            ok,
            ts,
            bad(
              ErrorCode.BoundExceeded,
              "edge type is not allowed",
              "edgeTypes",
              "allowed" -> allowed
            )
          )

  def parse(nodeId: String, r: ApiRequest): Either[ApiError, NeighborQuery] =
    for
      w     <- windowOf(r)
      depth <- intParam(r, "depth", 1, 1, cfg.maxDepth)
      ets   <- edgeTypesOf(r)
      size  <- intParam(r, "pageSize", cfg.defaultPageSize, 1, cfg.maxPageSize)
      cur   <- r
        .param("cursor")
        .fold(Right((0, None)))(c => Cursor.decode(c).map((o, h) => (o, Some(h))))
    yield NeighborQuery(nodeId, w._1, w._2, depth, ets.sortBy(_.wire), size, cur._1, cur._2)

  private def read[A](f: => scholarchain.rag.runtime.Read[A]): Either[DownstreamError, A] =
    try f.left.map(DownstreamError.of("graph", _))
    catch case NonFatal(e) => Left(DownstreamError.Final("graph", e.getClass.getSimpleName))

  def node(nodeId: String): Either[ApiError, ujson.Obj] =
    guard.call(() => read(reads.researcher(nodeId))).left.map(_.apiError).flatMap {
      case None =>
        Left(ApiError(ErrorCode.NodeNotFound, "no such node", Some(ujson.Obj("nodeId" -> nodeId))))
      case Some(n) =>
        Right(
          ujson.Obj(
            "apiVersion"   -> "v1",
            "nodeId"       -> n.researcherId,
            "nodeType"     -> "RESEARCHER",
            "label"        -> n.name.fold[ujson.Value](ujson.Null)(ujson.Str(_)),
            "mentionCount" -> n.mentionCount
              .fold[ujson.Value](ujson.Null)(m => ujson.Num(m.toDouble)),
            "links" -> ujson.Obj("neighbors" -> Links.neighbors(n.researcherId))
          )
        )
    }

  private def coauthorItem(depth: Int, from: String, l: CoauthorLink): ujson.Obj =
    ujson.Obj(
      "edgeType" -> EdgeType.CoauthoredWith.wire,
      "depth"    -> depth.toDouble,
      "fromId"   -> from,
      "toId"     -> l.researcherId,
      "node"     -> ujson.Obj(
        "nodeId"   -> l.researcherId,
        "nodeType" -> "RESEARCHER",
        "label"    -> l.name.fold[ujson.Value](ujson.Null)(ujson.Str(_))
      ),
      "edge" -> ujson.Obj(
        "graphEdgeId"            -> l.graphEdgeId,
        "coauthorEdgeId"         -> l.coauthorEdgeId,
        "jointPublicationCount"  -> l.jointPublicationCount.toDouble,
        "weight"                 -> l.weight,
        "firstCollaborationYear" -> l.firstCollaborationYear.toDouble,
        "lastCollaborationYear"  -> l.lastCollaborationYear.toDouble
      )
    )

  private def workItem(depth: Int, from: String, w: WorkNode): ujson.Obj =
    def opt(s: Option[String]): ujson.Value = s.fold[ujson.Value](ujson.Null)(ujson.Str(_))
    ujson.Obj(
      "edgeType" -> EdgeType.Authored.wire,
      "depth"    -> depth.toDouble,
      "fromId"   -> from,
      "toId"     -> w.workId,
      "node"     -> ujson.Obj(
        "nodeId"   -> w.workId,
        "nodeType" -> "WORK",
        "label"    -> opt(w.title),
        "year"     -> w.year.fold[ujson.Value](ujson.Null)(y => ujson.Num(y.toDouble)),
        "doi"      -> opt(w.doi)
      ),
      "edge" -> ujson.Null
    )

  private def itemJson(i: NeighbourhoodItem): ujson.Obj = i match
    case NeighbourhoodItem.Coauthor(d, from, l, _) => coauthorItem(d, from, l)
    case NeighbourhoodItem.Authored(d, from, w)    => workItem(d, from, w)

  // The storage request: the parsed query plus the configured fanout, result, and lookup bounds.
  private def requestOf(q: NeighborQuery): NeighbourhoodRequest =
    NeighbourhoodRequest(
      q.nodeId,
      q.window,
      q.depth,
      q.edgeTypes.toSet,
      bounds.fanout,
      bounds.resultLimit,
      bounds.lookupLimit
    )

  // A storage `OutOfBounds` refusal is a caller-bound error, not a dependency failure: it leaves
  // the guard as a value (no retry, no breaker failure) and becomes 400 BOUND_EXCEEDED. A node ID
  // that is not a researcher ID names no researcher node: 404, as before, without a storage call.
  private def neighbourhood(
      q: NeighborQuery
  ): Either[DownstreamError, Either[ApiError, Option[Neighbourhood]]] =
    if ResearcherId.validate(q.nodeId).isLeft then Right(Right(None))
    else
      try
        hoods.neighbourhood(requestOf(q)) match
          case Left(StorageError.OutOfBounds(p, _)) =>
            val msg = "the neighborhood request is outside the storage bounds"
            val d   = Some(ujson.Obj("parameter" -> p))
            Right(Left(ApiError(ErrorCode.BoundExceeded, msg, d)))
          case Left(e)  => Left(DownstreamError.of("graph", e))
          case Right(n) => Right(Right(n))
      catch case NonFatal(e) => Left(DownstreamError.Final("graph", e.getClass.getSimpleName))

  private def requestHash(q: NeighborQuery, runId: String): String =
    val parts =
      Vector(q.nodeId, q.windowName, q.depth.toString, q.edgeTypes.map(_.wire).mkString(","), runId)
    StableHash.contentHash(parts.mkString("\u0000")).takeRight(16)

  private def notFound(nodeId: String): ApiError =
    ApiError(ErrorCode.NodeNotFound, "no such node", Some(ujson.Obj("nodeId" -> nodeId)))

  def neighbors(nodeId: String, r: ApiRequest): Either[ApiError, ujson.Obj] =
    val call = (q: NeighborQuery) =>
      guard.call { () =>
        for
          run <- read(reads.servingRun)
          out <- neighbourhood(q)
        yield out.map(_.map(n => (run, n.items.map(itemJson), n.truncated)))
      }
    for
      q     <- parse(nodeId, r)
      res   <- call(q).left.map(_.apiError)
      found <- res
      got   <- found.toRight(notFound(nodeId))
      items = got._2
      cut   = got._3
      hash  = requestHash(q, got._1)
      _ <- Either.cond(
        q.cursorHash.forall(_ == hash) && q.offset <= items.size,
        (),
        ApiError(ErrorCode.InvalidCursor, "the cursor does not belong to this request or graph run")
      )
    yield
      val page = items.slice(q.offset, q.offset + q.pageSize)
      val end  = q.offset + page.size
      val next = if end < items.size then ujson.Str(Cursor.encode(end, hash)) else ujson.Null
      ujson.Obj(
        "apiVersion" -> "v1",
        "nodeId"     -> q.nodeId,
        "window"     -> q.windowName,
        "depth"      -> q.depth.toDouble,
        "edgeTypes"  -> ujson.Arr.from(q.edgeTypes.map(t => ujson.Str(t.wire))),
        "items"      -> ujson.Arr.from(page),
        "page"       -> ujson.Obj(
          "pageSize"   -> q.pageSize.toDouble,
          "returned"   -> page.size.toDouble,
          "total"      -> items.size.toDouble,
          "truncated"  -> cut,
          "nextCursor" -> next
        )
      )

// The opaque page cursor: base64url of `{"v":1,"o":offset,"h":requestHash}`.
object Cursor:
  private val MaxChars = 512

  def encode(offset: Int, hash: String): String =
    val js = ujson.write(ujson.Obj("v" -> 1, "o" -> offset.toDouble, "h" -> hash))
    Base64.getUrlEncoder.withoutPadding.encodeToString(js.getBytes(StandardCharsets.UTF_8))

  def decode(s: String): Either[ApiError, (Int, String)] =
    val bad = ApiError(ErrorCode.InvalidCursor, "the cursor is malformed")
    if s.length > MaxChars then Left(bad)
    else
      try
        val js = ujson.read(new String(Base64.getUrlDecoder.decode(s), StandardCharsets.UTF_8))
        val v  = js("v").num.toInt
        val o  = js("o").num
        val h  = js("h").str
        if v == 1 && o >= 0 && o.isWhole && o <= Int.MaxValue then Right((o.toInt, h))
        else Left(bad)
      catch case NonFatal(_) => Left(bad)
