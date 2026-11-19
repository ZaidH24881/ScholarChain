# Phase 10, work order 05 report (storage-engineer), recorded by the orchestrator

STATUS: BLOCKED-ON. BLOCKED-ON OWNER: orchestrator (full sbt check pending). No refusals.

## Port and signature (for WO 06)
Storage has no `RuntimeReads` trait (that is rag's). New storage trait `NeighbourhoodReads`, implemented by `CollaborationReads` (reachable through `LocalRuntime.collaboration`); fake `scholarchain.storage.fake.InMemoryNeighbourhoods(researchers, hops, limits)` with `.faults` (op "neighbourhood") and `.requests`.

```scala
trait NeighbourhoodReads:
  def neighbourhood(request: NeighbourhoodRequest): Either[StorageError, Option[Neighbourhood]]
final case class NeighbourhoodRequest(nodeId: String, window: YearWindow, depth: Int,
    edgeTypes: Set[EdgeType], fanout: Int, resultLimit: Int, lookupLimit: Int)
final case class NeighbourhoodLimits(maxDepth: Int, maxFanout: Int, maxResults: Int, maxLookups: Int)
final case class Neighbourhood(nodeId: String, items: Vector[NeighbourhoodItem], truncated: Boolean, lookups: Int)
enum NeighbourhoodItem:
  case Coauthor(depth: Int, fromId: String, link: CoauthorLink, evidence: CoauthorEdge)
  case Authored(depth: Int, fromId: String, work: WorkNode)
StorageError.OutOfBounds(parameter: String, detail: String)  // final, not retryable
```
`Right(None)`: unknown node or another run. `OutOfBounds` names depth, edgeTypes, fanout, resultLimit, or lookupLimit. Bad nodeId/window/null → `StorageError.Invalid`. Today's values: fanout = graph-limit, resultLimit = graph-limit, lookupLimit = maxLookupsPerCall. Limits from config: maxDepth = retrieval.max-path-depth; maxFanout = min(graph-limit, max-lookups-per-call); maxResults = graph-limit; maxLookups = max-lookups-per-call.

## Template
`bounded-neighbourhood` (`CypherTemplate.BoundedNeighbourhood`): one hop from one researcher; two `UNION ALL` branches (COAUTHORED_WITH, AUTHORED), each with its own ORDER BY and `LIMIT $limit`; constant text; edge types as list parameter `$edgeTypes` against an allowlist; parameters researcherId, runId, windowStartYear, windowEndYear, edgeTypes, limit; every match scoped by runId. Depth is enforced by the storage walk.

## Semantics
`expand` semantics kept (level order, sorted frontier, link and work order, dedup of edges and nodes, result cap, truncation). Defect D1 fixed: the old budget check allowed a two-edge-type visit at `lookupLimit - 1` to overshoot; a visit now runs only if its whole cost fits. Added: each link's evidence must exist and agree with endpoints and window.

## Files
Created: `storage/Neighbourhood.scala`, `storage/fake/InMemoryNeighbourhoods.scala`, test `NeighbourhoodSuite.scala`, test resources `opencypher/bounded-neighbourhood.cypher` and `.parameters.json`. Modified: `OpenCypher.scala`, `RuntimeReads.scala`, `StorageError.scala`, `local/LocalGraph.scala`, test `OpenCypherSuite.scala`.

## Tests
`sbt -batch storage/test`: Total 185, Failed 0, Passed 184, Skipped 1 (NeighbourhoodSuite 11/11, OpenCypherSuite 8/8). `scalafmtCheckAll`: success after `fmt` (5 files reformatted from the shell).

## Risks
1. Neptune support for per-branch ORDER BY/LIMIT inside UNION ALL and list `IN` parameters is unverified (aws-docs MCP not connected); needs a bounded AwsLive check in Phase 14+.
2. rag and services not compiled by the agent (additive changes).
3. A walk can make up to depth × frontier hop queries plus evidence reads, bounded by the lookup budget, result cap, and the services guard timeout.
