# Phase 10, work order 06 report (service-engineer), recorded by the orchestrator

STATUS: BLOCKED-ON. BLOCKED-ON OWNER: orchestrator (full sbt check pending; ruling on Risk 1). No refusals.

## M1
A violated `windowName` or `operation` constraint (sync POST and GET /v1/jobs/{jobId}/result) now returns 200:
`status "ABSTAINED"`, `verificationStatus null`, `abstention {code "CONSTRAINT_NOT_SATISFIED", explanation (states the workflow ran), violations, executed true}`, `answer null`, `evidenceIds []`, `constraints {requested, satisfied false, violations}`, links. Takes precedence over rag abstentions; explain unchanged (shows the plan); evidence items still stored. Satisfied or absent constraints unchanged.

## M2
`GraphService.expand` (old lines 167-231, 65 lines: BFS, ordering, dedup, cap, budget, truncation, start-node check) removed. Replaced by `itemJson`, `requestOf` (fanout = retrieval.graph-limit, resultLimit = retrieval.graph-limit, lookupLimit = rc.reads.maxLookupsPerCall) and a call to `NeighbourhoodReads.neighbourhood`. Storage `OutOfBounds(parameter)` → 400 BOUND_EXCEEDED with `{"parameter": name}` (detail not echoed; not retried; not counted by the breaker). A path ID failing `ResearcherId.validate` → 404 without a storage call. Production wiring `Some(rt.collaboration)`.

## Files
Modified under modules/services/: main `Views.scala`, `GraphService.scala`, `Composition.scala`, `Main.scala`; test `ServicesTestSupport.scala`, `GraphApiSuite.scala` (+1), `QueryApiSuite.scala` (+1).

## Tests
`sbt -batch services/test`: Total 40, Failed 0, Passed 40 (QueryApi 13, GraphApi 7, Ops 6, Auth 5, Resilience 4, ExplainEvidence 4, Lifecycle 1). `scalafmtCheckAll`: success (one `services/Test/scalafmt` run from the shell).

## Risks
1. **Default production neighbour requests are refused.** fanout = graph-limit (100) exceeds storage's `maxFanout` = min(graph-limit, max-lookups-per-call) = 50, so every production request fails validation (`fanout`), now as 400 BOUND_EXCEEDED (before WO 05/06: 502 through `directCoauthors`). Test fixtures use maxFanout = graph-limit, so tests do not show it.
2. Services reads limits from the core runtime config; storage's limits come from the rag config; drift causes more refusals.
3. Truncation near the lookup budget differs slightly from the old `expand` (storage fix D1).
