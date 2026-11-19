# Phase 10, work order 04 report (code-reviewer), recorded by the orchestrator

VERDICT: REQUEST_CHANGES. Read-only; ran nothing; relied on check-02-evidence.txt.

## Majors
- **M1. Caller constraints accepted but never applied.** `QueryService.scala:86-101, :184`; `Ports.scala:32-36`; `Composition.scala:247-253`; `Views.scala:48-63, :71`. `WorkflowPort.run` has no constraint parameter; `windowName` and `operation` are compared with the plan only after the run, and top-level `status` comes only from `r.abstention`, so a violated constraint still returns 200 `ANSWERED` (possibly `VERIFIED`). Failure input: `{"question":"What is the collaboration profile of Ada Lovelace?","constraints":{"operation":"SHORTEST_PATH"}}`; `QueryApiSuite.scala:128-132` asserts `constraints.violations == ["operation"]` but not the status. Owner: service-engineer (reject, or never return ANSWERED on violation); rag-engineer long term (constraints into the planner).
- **M2. Neighbourhood traversal in services.** `GraphService.scala:167-231` (`expand`): BFS frontier, dedup, ordering, lookup budget, truncation — retrieval logic in `modules/services`, against CLAUDE.md. Owner: storage-engineer or rag-engineer for a bounded neighbourhood read; then service-engineer.

## Minors
1. `Auth.scala:69-82`: secret refresh under the object lock; after TTL a failing refresh does not update `loadedAt`, so every request (and `/readyz`) waits serially on Secrets Manager.
2. `Ports.scala:118-123, :184-191`: a full ExpiringMap evicts the soonest-expiring entry, which can be an in-progress reservation or running job; O(n) scan per insert; `MaxRecords` 10000 hardcoded.
3. `QueryService.scala:291-299, :318`; `Ports.scala:166, :173-174`: query records keyed by `queryIdOf(sessionId, question)` and evidence by global ID; `finished(jobId)` does not check `record.jobId == jobId`, so two jobs with the same session and question share a record.
4. `QueryService.scala:405-416`: no guaranteed release of a reservation if `run`/`respond` throws → 409 IN_PROGRESS for 24 h (no concrete trigger found).
5. `Composition.scala:154`: readiness calls `reads.graphRunId` without guard or timeout.
6. `QueryService.scala:404, :408-411`: a replayed 504 body carries the first request's requestId/traceId while headers carry new ones.
7. `Composition.scala:40-49`; `Main.scala:106-107`: in-memory per-process stores; separate roles 404 until Phase 14 DynamoDB adapters.

## Verified sound
Every required test exists and asserts behaviour; constant-time digest comparison, uniform 401, fail-closed startup, Secrets Manager errors report class name only, health/readiness show fixed names; explain allowlist with no claim or model text; graph bounds and cursor binding; core config additive (74 = 41 + 4 + 26 + 3) with no ARN or env value echoed; ownership, ledger, and module graph.

## Reviewer risks
Undertow/xnio/Java-WebSocket have no vulnerability review; the image has no runtime paths or `prompts/`, so a container is live but never ready until Phase 14 wiring; `WireLogGuard` is not applied to the Secrets Manager client.
